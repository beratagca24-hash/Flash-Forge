#!/usr/bin/env bash
# TEST-008: runs one k6 benchmark scenario (or all four) against an isolated, throw-away stack.
#
#   tests/performance/run.sh baseline|rampup|spike|sustained|all
#
# For every scenario: start the perf stack (own Compose project "flashforge-perf", own volume, app on
# 127.0.0.1:18080), seed the benchmark accounts with passwords generated for this run, warm the JVM up, run the
# scenario with pool sampling, sample PostgreSQL and container usage, check the database invariants, and tear
# the stack down with `down -v` (only this project's volume). The development stack and its database are never
# touched. Results go to tests/performance/results/ (git-ignored). Exit code 1 if a threshold or an invariant
# fails.
#
# Options (environment): KEEP_STACK=1 keeps the stack after the last scenario; BUILD=1 rebuilds the image;
# SKIP_WARMUP=1; CHECK_TARGETS=1 also fails the run when an MVP target is missed (PL-005,
# documents/PerformanceBaseline.md §9); CUSTOMER_COUNT (3000); any k6 variable of k6/flashforge.js (e.g.
# SPIKE_CUSTOMERS, RAMP_RATES, SUSTAINED_RATE, SUSTAINED_DURATION) is passed through.
set -euo pipefail
export MSYS_NO_PATHCONV=1 # Git Bash on Windows: keep container paths such as /scripts as they are

# Git Bash: a Windows-style path (C:/...), which both bash and the Windows docker/git binaries understand.
DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && { pwd -W 2>/dev/null || pwd; })"
PROJECT=flashforge-perf
COMPOSE=(docker compose -p "$PROJECT" -f "$DIR/compose.perf.yaml")
RESULTS="$DIR/results"
mkdir -p "$RESULTS"
chmod 777 "$RESULTS" 2>/dev/null || true # the k6 container does not run as the host user on Linux

SCENARIOS=("$@")
if [[ ${#SCENARIOS[@]} -eq 0 ]]; then
  echo "usage: $0 baseline|rampup|spike|sustained|all" >&2
  exit 2
fi
if [[ ${SCENARIOS[0]} == all ]]; then
  SCENARIOS=(baseline rampup spike sustained)
fi
for s in "${SCENARIOS[@]}"; do
  case $s in baseline|rampup|spike|sustained) ;; *) echo "unknown scenario: $s" >&2; exit 2 ;; esac
done

random_secret() { head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n'; }

export CUSTOMER_COUNT="${CUSTOMER_COUNT:-3000}"
export PERF_APP_IMAGE="${PERF_APP_IMAGE:-flashforge-perf:local}"
# k6 variables that are forwarded when set.
PASS_THROUGH=(REPLAY_RATIO MAX_ATTEMPTS BULK_STOCK LIMITED_MAX_PER_CUSTOMER SPIKE_CUSTOMERS SPIKE_STOCK
  SPIKE_GATE_SECONDS RAMP_RATES RAMP_STEP_SECONDS BASELINE_RATE BASELINE_DURATION SUSTAINED_RATE
  SUSTAINED_DURATION MAX_VUS POOL_SAMPLES_PER_SECOND CHECK_TARGETS)

psql_perf() { "${COMPOSE[@]}" exec -T postgres psql -X -q -U flashforge -d flashforge "$@"; }

# shellcheck disable=SC2329 # invoked by the EXIT trap
teardown() {
  if [[ ${KEEP_STACK:-0} != 1 ]]; then
    "${COMPOSE[@]}" --profile k6 down -v --remove-orphans >/dev/null 2>&1 || true
  fi
}
trap teardown EXIT

stop_samplers() {
  for pid in "${SAMPLER_PIDS[@]:-}"; do
    if [[ -n $pid ]]; then kill "$pid" 2>/dev/null || true; fi
  done
  wait 2>/dev/null || true
  SAMPLER_PIDS=()
}

start_samplers() {
  local base=$1
  SAMPLER_PIDS=()
  # PostgreSQL backends of the application by state, and backends waiting for a lock, every 2 s.
  (
    echo "epoch,active,idle_in_tx,idle,lock_waits,total"
    while true; do
      row=$(psql_perf -At -F, -c "SELECT count(*) FILTER (WHERE state = 'active'),
               count(*) FILTER (WHERE state LIKE 'idle in transaction%'), count(*) FILTER (WHERE state = 'idle'),
               count(*) FILTER (WHERE wait_event_type = 'Lock'), count(*)
             FROM pg_stat_activity WHERE datname = 'flashforge' AND pid <> pg_backend_pid()
               AND application_name <> 'psql'" 2>/dev/null || true)
      if [[ -n $row ]]; then echo "$(date +%s),$row"; fi
      sleep 2
    done
  ) >"$base-pg-activity.csv" &
  SAMPLER_PIDS+=($!)
  # CPU and memory of the app and postgres containers.
  (
    echo "epoch,container,cpu_percent,mem_usage"
    while true; do
      # shellcheck disable=SC2046 # one argument per container ID
      docker stats --no-stream --format '{{.Name}},{{.CPUPerc}},{{.MemUsage}}' \
        $("${COMPOSE[@]}" ps -q app postgres) 2>/dev/null | sed "s/^/$(date +%s),/" || true
      sleep 1
    done
  ) >"$base-docker-stats.csv" &
  SAMPLER_PIDS+=($!)
}

summarize_samplers() {
  local base=$1
  echo "--- PostgreSQL backends (2 s samples)"
  awk -F, 'NR > 1 { n++; if ($2 > a) a = $2; if ($5 > l) l = $5; if ($6 > t) t = $6; sa += $2 }
           END { if (n) printf "samples=%d active max=%d avg=%.1f | lock waits max=%d | backends max=%d\n", n, a, sa / n, l, t }' \
    "$base-pg-activity.csv"
  # A gap far above the 2 s interval means the host or the Docker VM stalled (e.g. sleep); such a run is not valid.
  awk -F, 'NR > 2 && $1 - prev > g { g = $1 - prev } NR > 1 { prev = $1 }
           END { printf "largest gap between samples: %d s%s\n", g, (g > 15 ? "  WARNING: STALL DETECTED, repeat the run" : "") }' \
    "$base-pg-activity.csv"
  echo "--- container usage (docker stats samples)"
  awk -F, 'NR > 1 { name = ($2 ~ /app/) ? "app" : "postgres"; cpu = $3; sub(/%/, "", cpu); cpu += 0; n[name]++; s[name] += cpu;
                    if (cpu > m[name]) m[name] = cpu; split($4, mem, " / "); if (mem[1] != "") last[name] = mem[1] }
           END { for (k in n) printf "%s: samples=%d cpu avg=%.0f%% max=%.0f%% (100%% = one core) mem last=%s\n", k, n[k], s[k] / n[k], m[k], last[k] }' \
    "$base-docker-stats.csv"
}

db_stats_delta() {
  local before=$1 after=$2
  echo "--- pg_stat_database delta (whole database, during the measured scenario)"
  paste -d'|' <(echo "$before" | tr '|' '\n') <(echo "$after" | tr '|' '\n') \
    | paste -d'|' <(printf '%s\n' xact_commit xact_rollback deadlocks tup_inserted tup_updated tup_deleted tup_fetched blks_read blks_hit temp_bytes conflicts) - \
    | awk -F'|' '{ printf "%s=%d ", $1, $3 - $2 } END { print "" }'
}

run_k6() {
  local scenario=$1 run_id=$2
  local args=(-e SCENARIO="$scenario" -e RUN_ID="$run_id" -e RESULTS_DIR=/results -e CUSTOMER_COUNT
    -e CUSTOMER_PASSWORD -e ADMIN_PASSWORD)
  for name in "${PASS_THROUGH[@]}"; do
    if [[ -n ${!name:-} ]]; then args+=(-e "$name"); fi
  done
  "${COMPOSE[@]}" --profile k6 run --rm --no-deps "${args[@]}" k6 run --quiet /scripts/flashforge.js
}

check_invariants() {
  local counts=$1 label=$2
  # shellcheck disable=SC1090
  source "$counts"
  echo "--- invariants after $label (campaign $CAMPAIGN_ID)"
  local out
  out=$(psql_perf -At -F'|' -v campaign_id="$CAMPAIGN_ID" -v created_count="$CREATED_COUNT" \
    -v created_quantity="$CREATED_QUANTITY" -v unknown_count="$UNKNOWN_COUNT" <"$DIR/sql/invariants.sql")
  echo "$out" | awk -F'|' '{ printf "%-42s %s  %s\n", $1, ($2 == "t" ? "OK  " : "FAIL"), $3 }'
  if echo "$out" | awk -F'|' '$2 != "t" { bad = 1 } END { exit !bad }'; then
    return 1
  fi
  if [[ ${SCENARIO:-} == spike ]]; then
    echo "spike: stock $SPIKE_STOCK, created units $CREATED_QUANTITY (sold out exactly: $([[ $CREATED_QUANTITY == "$SPIKE_STOCK" ]] && echo yes || echo no))"
  fi
}

FAILED=0
for scenario in "${SCENARIOS[@]}"; do
  RUN_ID="$(date +%Y%m%d-%H%M%S)"
  BASE="$RESULTS/$RUN_ID-$scenario"
  export PERF_DB_PASSWORD CUSTOMER_PASSWORD ADMIN_PASSWORD
  PERF_DB_PASSWORD="$(random_secret)"
  CUSTOMER_PASSWORD="$(random_secret)"
  ADMIN_PASSWORD="$(random_secret)"
  # Sustained runs longer than a short TTL, so the expiry worker (worker pool) runs under load as well.
  if [[ $scenario == sustained ]]; then
    export PERF_RESERVATION_TTL="${SUSTAINED_RESERVATION_TTL:-1m}"
  else
    export PERF_RESERVATION_TTL="${PERF_RESERVATION_TTL_DEFAULT:-10m}"
  fi

  {
    echo "=== FlashForge benchmark: scenario=$scenario run=$RUN_ID"
    echo "commit=$(git -C "$DIR" rev-parse --short HEAD 2>/dev/null || echo unknown)" \
      "dirty=$([[ -n $(git -C "$DIR" status --porcelain --untracked-files=no 2>/dev/null) ]] && echo yes || echo no)"
    echo "customers=$CUSTOMER_COUNT reservation_ttl=$PERF_RESERVATION_TTL image=$PERF_APP_IMAGE"
    for name in "${PASS_THROUGH[@]}"; do if [[ -n ${!name:-} ]]; then echo "$name=${!name}"; fi; done
  } | tee "$BASE-run.log"

  "${COMPOSE[@]}" --profile k6 down -v --remove-orphans >/dev/null 2>&1 || true
  if [[ ${BUILD:-0} == 1 ]] || ! docker image inspect "$PERF_APP_IMAGE" >/dev/null 2>&1; then
    "${COMPOSE[@]}" build app
  fi
  echo "image id: $(docker image inspect "$PERF_APP_IMAGE" --format '{{.Id}}')" | tee -a "$BASE-run.log"
  "${COMPOSE[@]}" up -d --wait postgres app

  {
    printf '\\set customer_count %s\n\\set customer_password %s\n\\set admin_password %s\n' \
      "$CUSTOMER_COUNT" "$CUSTOMER_PASSWORD" "$ADMIN_PASSWORD"
    cat "$DIR/sql/seed-users.sql"
  } | psql_perf | tee -a "$BASE-run.log"
  psql_perf -At -c "SELECT 'postgres ' || version()" \
    -c "SELECT name || '=' || setting || coalesce(unit, '') FROM pg_settings WHERE name IN ('max_connections', 'shared_buffers', 'work_mem', 'synchronous_commit', 'max_wal_size')" \
    | tee -a "$BASE-run.log"

  if [[ ${SKIP_WARMUP:-0} != 1 ]]; then
    echo "--- warm-up (30 s, own campaign, not part of the results)" | tee -a "$BASE-run.log"
    run_k6 warmup "$RUN_ID" >"$BASE-warmup-k6.log" 2>&1 || { echo "warm-up failed, see $BASE-warmup-k6.log"; FAILED=1; continue; }
  fi

  STATS_BEFORE=$(psql_perf -At -F'|' <"$DIR/sql/db-stats.sql")
  start_samplers "$BASE"
  set +e
  run_k6 "$scenario" "$RUN_ID" 2>&1 | tee "$BASE-k6.log"
  K6_EXIT=${PIPESTATUS[0]}
  set -e
  stop_samplers
  STATS_AFTER=$(psql_perf -At -F'|' <"$DIR/sql/db-stats.sql")
  echo "k6 exit code: $K6_EXIT (99 = a sanity threshold failed)" | tee -a "$BASE-run.log"
  if [[ $K6_EXIT -ne 0 ]]; then FAILED=1; fi

  {
    db_stats_delta "$STATS_BEFORE" "$STATS_AFTER"
    summarize_samplers "$BASE"
    # Let the outbox dispatcher catch up before the outbox checks (informational wait, at most 60 s).
    for _ in $(seq 1 30); do
      pending=$(psql_perf -At -c "SELECT count(*) FROM flashforge.outbox_events WHERE status IN ('PENDING', 'PROCESSING', 'RETRY_SCHEDULED')")
      if [[ $pending == 0 ]]; then break; fi
      sleep 2
    done
    echo "outbox events still pending after the run (+ wait): $pending"
    psql_perf -At -c "SELECT 'outbox: processed ' || count(*) FILTER (WHERE status = 'PROCESSED') || ', open '
        || count(*) FILTER (WHERE status <> 'PROCESSED') || ', oldest open event created '
        || coalesce(round(extract(epoch FROM clock_timestamp() - min(created_at) FILTER (WHERE status <> 'PROCESSED')))::text, '-')
        || ' s ago' FROM flashforge.outbox_events"
  } 2>&1 | tee -a "$BASE-run.log"

  set +e
  if [[ ${SKIP_WARMUP:-0} != 1 ]]; then
    ( check_invariants "$RESULTS/$RUN_ID-warmup-counts.env" warm-up ) 2>&1 | tee -a "$BASE-run.log"
    if [[ ${PIPESTATUS[0]} -ne 0 ]]; then FAILED=1; fi
  fi
  ( check_invariants "$BASE-counts.env" "$scenario" ) 2>&1 | tee -a "$BASE-run.log"
  if [[ ${PIPESTATUS[0]} -ne 0 ]]; then FAILED=1; fi
  set -e
  # shellcheck disable=SC1090
  source "$BASE-counts.env"
  psql_perf -v campaign_id="$CAMPAIGN_ID" <"$DIR/sql/db-report.sql" 2>&1 | tee -a "$BASE-run.log"
  "${COMPOSE[@]}" logs --no-color app >"$BASE-app.log" 2>&1 || true
  echo "app log: $(grep -c ' ERROR ' "$BASE-app.log" || true) ERROR lines, $(grep -c ' WARN ' "$BASE-app.log" || true) WARN lines" \
    | tee -a "$BASE-run.log"

  if [[ ${KEEP_STACK:-0} != 1 || $scenario != "${SCENARIOS[-1]}" ]]; then
    "${COMPOSE[@]}" --profile k6 down -v --remove-orphans >/dev/null
    echo "stack $PROJECT removed (down -v)" | tee -a "$BASE-run.log"
  fi
done

exit $FAILED
