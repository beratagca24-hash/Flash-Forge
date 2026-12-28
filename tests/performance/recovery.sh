#!/usr/bin/env bash
# PL-005: measures how long the application needs to serve customers again after two failures, against the same
# isolated, throw-away stack as run.sh (Compose project "flashforge-perf", own volume, app on 127.0.0.1:18080).
# The development stack and its database are never touched.
#
#   tests/performance/recovery.sh
#
# Failure 1 (database outage): PostgreSQL is stopped for OUTAGE_SECONDS while customers keep sending requests. Every
#   answer in that time must be 503 SERVICE_BUSY with Retry-After. Measured from `docker compose start postgres`.
# Failure 2 (application crash): the application container is killed with SIGKILL. Measured from
#   `docker compose start app`.
#
# After each failure two instants are recorded: the first successful read (GET /products) and the first successful
# write, which repeats the reservation that failed, with the same Idempotency-Key. At the end every key must have
# produced exactly one reservation and the database invariants of sql/invariants.sql must hold.
#
# Options (environment): ROUNDS (5), OUTAGE_SECONDS (10), REQUEST_TIMEOUT (15) in seconds, TRACE=1 prints the duration
# of every request, BUILD=1 rebuilds the image, KEEP_STACK=1 keeps the stack.
# Results go to tests/performance/results/ (git-ignored). Exit code 1 if a check fails.
set -euo pipefail
export MSYS_NO_PATHCONV=1

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && { pwd -W 2>/dev/null || pwd; })"
PROJECT=flashforge-perf
COMPOSE=(docker compose -p "$PROJECT" -f "$DIR/compose.perf.yaml")
RESULTS="$DIR/results"
mkdir -p "$RESULTS"

ROUNDS="${ROUNDS:-5}"
OUTAGE_SECONDS="${OUTAGE_SECONDS:-10}"
RECOVERY_LIMIT_SECONDS=180
export PERF_APP_IMAGE="${PERF_APP_IMAGE:-flashforge-perf:local}"
API="http://127.0.0.1:${PERF_APP_PORT:-18080}/api/v1"

random_secret() { head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n'; }
now_ms() { date +%s%3N; }
fail() { echo "FAILED: $*" >&2; exit 1; }

export PERF_DB_PASSWORD
PERF_DB_PASSWORD="$(random_secret)"
CUSTOMER_PASSWORD="$(random_secret)"
ADMIN_PASSWORD="$(random_secret)"
# A path that the Windows curl of Git Bash understands too.
WORK="$(cd "$(mktemp -d)" && { pwd -W 2>/dev/null || pwd; })"

# shellcheck disable=SC2329 # invoked by the EXIT trap
cleanup() {
  rm -rf "$WORK"
  if [[ ${KEEP_STACK:-0} != 1 ]]; then
    "${COMPOSE[@]}" --profile k6 down -v --remove-orphans >/dev/null 2>&1 || true
  fi
}
trap cleanup EXIT

psql_perf() { "${COMPOSE[@]}" exec -T postgres psql -X -q -U flashforge -d flashforge "$@"; }

# request <session> <method> <path> [json body] [Idempotency-Key]
# Prints the status code; the body and the headers are left in $WORK/body and $WORK/headers. 000 = no answer.
request() {
  local jar="$WORK/$1.cookies" method=$2 path=$3 body=${4:-} key=${5:-}
  local args=(-s -o "$WORK/body" -D "$WORK/headers" -w '%{http_code}' -m "${REQUEST_TIMEOUT:-15}" -X "$method" -b "$jar" -c "$jar")
  if [[ $method != GET ]]; then
    args+=(-H "X-XSRF-TOKEN: $(awk '$6 == "XSRF-TOKEN" { print $7 }' "$jar" 2>/dev/null || true)")
  fi
  if [[ -n $body ]]; then args+=(-H 'Content-Type: application/json' --data-binary "$body"); fi
  if [[ -n $key ]]; then args+=(-H "Idempotency-Key: $key"); fi
  local start code=0
  start=$(now_ms)
  curl "${args[@]}" "$API$path" || code=$?
  # The exit code tells a timeout (28) from a refused (7), broken (52, 56) or cut-off (18) answer. While wait_for polls
  # a service that is still starting, only the timeout is news.
  if ((code != 0)) && [[ ${POLLING:-0} != 1 || $code == 28 || ${TRACE:-0} == 1 ]]; then
    echo "no complete answer: $method $path, curl exit $code after $(($(now_ms) - start)) ms" >&2
  fi
  if [[ ${TRACE:-0} == 1 ]]; then echo "trace $method $path $(($(now_ms) - start)) ms" >&2; fi
}

expect() {
  local expected=$1 actual
  shift
  actual="$(request "$@")"
  [[ $actual == "$expected" ]] || fail "$2 $3 returned $actual instead of $expected: $(cat "$WORK/body")"
}

json_field() { sed -n "s/.*\"$1\":\"\([^\"]*\)\".*/\1/p" "$WORK/body" | head -n 1; }

login() {
  local session=$1 email=$2 password=$3
  : >"$WORK/$session.cookies"
  expect 204 "$session" GET /auth/csrf
  expect 200 "$session" POST /auth/login "{\"email\":\"$email\",\"password\":\"$password\"}"
  expect 204 "$session" GET /auth/csrf
}

new_key() { cat /proc/sys/kernel/random/uuid 2>/dev/null || random_secret; }

# wait_for <expected status> <start in ms> <request arguments...>: prints the milliseconds since start.
wait_for() {
  local expected=$1 start=$2 status
  shift 2
  while true; do
    status="$(POLLING=1 request "$@")"
    if [[ $status == "$expected" ]]; then
      echo $(($(now_ms) - start))
      return
    fi
    if (($(now_ms) - start > RECOVERY_LIMIT_SECONDS * 1000)); then
      fail "$2 $3 still returned $status after $RECOVERY_LIMIT_SECONDS s"
    fi
    sleep 0.1
  done
}

statistics() {
  tr ' ' '\n' <<<"$1" | grep . | sort -n | awk '{ v[NR] = $1 }
    END { printf "min=%.1f s median=%.1f s max=%.1f s (n=%d)", v[1] / 1000, v[int((NR + 1) / 2)] / 1000, v[NR] / 1000, NR }'
}

RUN_ID="$(date +%Y%m%d-%H%M%S)"
LOG="$RESULTS/$RUN_ID-recovery-run.log"
exec > >(tee "$LOG") 2>&1

echo "=== FlashForge recovery measurement: run=$RUN_ID rounds=$ROUNDS outage=${OUTAGE_SECONDS}s"
echo "commit=$(git -C "$DIR" rev-parse --short HEAD 2>/dev/null || echo unknown)"
"${COMPOSE[@]}" --profile k6 down -v --remove-orphans >/dev/null 2>&1 || true
if [[ ${BUILD:-0} == 1 ]] || ! docker image inspect "$PERF_APP_IMAGE" >/dev/null 2>&1; then
  "${COMPOSE[@]}" build -q app
fi
echo "image id: $(docker image inspect "$PERF_APP_IMAGE" --format '{{.Id}}')"
"${COMPOSE[@]}" up -d --wait postgres app >/dev/null 2>&1

{
  printf '\\set customer_count 1\n\\set customer_password %s\n\\set admin_password %s\n' \
    "$CUSTOMER_PASSWORD" "$ADMIN_PASSWORD"
  cat "$DIR/sql/seed-users.sql"
} | psql_perf >/dev/null

login admin perf-admin@flashforge.local "$ADMIN_PASSWORD"
login customer perf-customer-00001@flashforge.local "$CUSTOMER_PASSWORD"

expect 201 admin POST /admin/products \
  "{\"sku\":\"RECOVERY-$RUN_ID\",\"name\":\"Recovery $RUN_ID\",\"unitPrice\":\"100.00\",\"currency\":\"TRY\"}"
PRODUCT_ID="$(json_field id)"
expect 200 admin POST "/admin/inventory/$PRODUCT_ID/adjustments" \
  '{"delta":1000,"reason":"PL-005 recovery measurement"}' "$(new_key)"
STARTS_AT="$(date -u -d '-1 minute' +%Y-%m-%dT%H:%M:%SZ)"
ENDS_AT="$(date -u -d '+6 hours' +%Y-%m-%dT%H:%M:%SZ)"
expect 201 admin POST /admin/campaigns \
  "{\"name\":\"Recovery $RUN_ID\",\"startsAt\":\"$STARTS_AT\",\"endsAt\":\"$ENDS_AT\"}"
CAMPAIGN_ID="$(json_field id)"
expect 200 admin PUT "/admin/campaigns/$CAMPAIGN_ID/products/$PRODUCT_ID" '{"salePrice":"80.00"}'
expect 200 admin POST "/admin/campaigns/$CAMPAIGN_ID/publish"
RESERVATION="{\"campaignId\":\"$CAMPAIGN_ID\",\"items\":[{\"productId\":\"$PRODUCT_ID\",\"quantity\":1}]}"

# One reservation before the failures, so that the first round does not measure a cold application.
CREATED=1
expect 201 customer POST /reservations "$RESERVATION" "$(new_key)"

DB_READ='' DB_WRITE='' APP_READ='' APP_WRITE='' OUTAGE_ANSWERS=0
for round in $(seq 1 "$ROUNDS"); do
  # --- failure 1: database outage
  key="$(new_key)"
  "${COMPOSE[@]}" stop postgres >/dev/null 2>&1
  outage_end=$(($(now_ms) + OUTAGE_SECONDS * 1000))
  while (($(now_ms) < outage_end)); do
    expect 503 customer POST /reservations "$RESERVATION" "$key"
    grep -qi '^retry-after: 1' "$WORK/headers" || fail "503 without Retry-After: 1"
    [[ $(json_field code) == SERVICE_BUSY ]] || fail "503 without SERVICE_BUSY: $(cat "$WORK/body")"
    OUTAGE_ANSWERS=$((OUTAGE_ANSWERS + 1))
  done
  start=$(now_ms)
  "${COMPOSE[@]}" start postgres >/dev/null 2>&1 &
  db_read=$(wait_for 200 "$start" customer GET '/products?page=0&size=1')
  db_write=$(wait_for 201 "$start" customer POST /reservations "$RESERVATION" "$key")
  wait
  CREATED=$((CREATED + 1))

  # --- failure 2: application crash
  key="$(new_key)"
  "${COMPOSE[@]}" kill -s SIGKILL app >/dev/null 2>&1
  [[ $(request customer POST /reservations "$RESERVATION" "$key") == 000 ]] || fail "the killed application answered"
  start=$(now_ms)
  "${COMPOSE[@]}" start app >/dev/null 2>&1 &
  app_read=$(wait_for 200 "$start" customer GET '/products?page=0&size=1')
  app_write=$(wait_for 201 "$start" customer POST /reservations "$RESERVATION" "$key")
  wait
  CREATED=$((CREATED + 1))

  echo "round $round: database outage read=${db_read} ms write=${db_write} ms | application crash read=${app_read} ms write=${app_write} ms"
  DB_READ+=" $db_read" DB_WRITE+=" $db_write" APP_READ+=" $app_read" APP_WRITE+=" $app_write"
done

echo "--- requests during the outages: $OUTAGE_ANSWERS, all 503 SERVICE_BUSY with Retry-After: 1"
echo "--- recovery after a database outage, from 'start postgres'"
echo "first successful read:                 $(statistics "$DB_READ")"
echo "same reservation key succeeds:         $(statistics "$DB_WRITE")"
echo "--- recovery after an application crash, from 'start app'"
echo "first successful read:                 $(statistics "$APP_READ")"
echo "same reservation key succeeds:         $(statistics "$APP_WRITE")"

echo "--- invariants (campaign $CAMPAIGN_ID)"
INVARIANTS="$(psql_perf -At -F'|' -v campaign_id="$CAMPAIGN_ID" -v created_count="$CREATED" \
  -v created_quantity="$CREATED" -v unknown_count=0 <"$DIR/sql/invariants.sql")"
awk -F'|' '{ printf "%-42s %s  %s\n", $1, ($2 == "t" ? "OK  " : "FAIL"), $3 }' <<<"$INVARIANTS"
if awk -F'|' '$2 != "t" { bad = 1 } END { exit !bad }' <<<"$INVARIANTS"; then
  fail "a database invariant does not hold"
fi
echo "PASSED"
