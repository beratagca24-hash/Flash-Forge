# shellcheck shell=bash
# Shared by demo.sh and the scenes (DOC-004): the stack, HTTP requests as the browser sends them, sample data and the
# result table.
export MSYS_NO_PATHCONV=1 # Git Bash on Windows: keep container paths as they are
export LC_ALL=C.UTF-8     # ${#text} counts characters, not bytes

# Git Bash: a Windows-style path (C:/...), which bash, docker and curl all understand.
absolute() { cd "$1" && { pwd -W 2>/dev/null || pwd; }; }
DEMO_DIR="$(absolute "$(dirname "${BASH_SOURCE[0]}")")"
REPO_DIR="$(absolute "$DEMO_DIR/..")"
ENV_FILE="$DEMO_DIR/.env.demo"
PORT="${DEMO_PORT:-18083}"
UI_PORT="${DEMO_UI_PORT:-4183}"
UI_URL="http://localhost:$UI_PORT"
API="http://127.0.0.1:$PORT/api/v1"
COMPOSE=(docker compose -p flashforge-demo -f "$REPO_DIR/tests/e2e/compose.e2e.yaml" -f "$DEMO_DIR/compose.demo.yaml")

CUSTOMER_EMAIL=customer@flashforge.local
ADMIN_EMAIL=admin@flashforge.local
CUSTOMER_ACCOUNTS=500 # customers of the overselling scene

say() { printf '%s\n' "$*"; }
step() { printf '\n> %s\n' "$*"; }
fail() { printf 'HATA: %s\n' "$*" >&2; exit 1; }
now_ms() { date +%s%3N; }
seconds() { awk -v ms="$1" 'BEGIN { printf "%.1f", ms / 1000 }'; }
random_secret() { head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n'; }
new_key() { cat /proc/sys/kernel/random/uuid 2>/dev/null || random_secret; }

# --- stack -----------------------------------------------------------------------------------------------------------

load_env() {
  [[ -f $ENV_FILE ]] || fail "Demo yığını çalışmıyor. Önce: bash demo/demo.sh up"
  set -a
  # shellcheck source=/dev/null
  source "$ENV_FILE"
  set +a
  export E2E_APP_PORT="$PORT" DEMO_UI_PORT="$UI_PORT"
}

credentials() {
  say "Müşteri: $CUSTOMER_EMAIL  $E2E_CUSTOMER_PASSWORD"
  say "Admin:   $ADMIN_EMAIL  $E2E_ADMIN_PASSWORD"
}

psql_demo() { "${COMPOSE[@]}" exec -T postgres psql -X -q -At -v ON_ERROR_STOP=1 -U flashforge -d flashforge "$@"; }

stack_ready() {
  [[ $(curl -s -m 5 "http://127.0.0.1:$PORT/actuator/health" || true) == *'"UP"'* ]] \
    && psql_demo -c 'SELECT 1 FROM flashforge.users LIMIT 1' >/dev/null 2>&1
}

database_stop() {
  "${COMPOSE[@]}" exec -T postgres sh -c 'touch /tmp/outage && gosu postgres pg_ctl stop -s -m fast'
}
database_start() { "${COMPOSE[@]}" exec -T postgres rm -f /tmp/outage; }

require_stack() {
  load_env
  if stack_ready; then return; fi
  # A scene that was killed may have left PostgreSQL stopped.
  database_start >/dev/null 2>&1 || true
  for _ in {1..20}; do
    if stack_ready; then return; fi
    sleep 1
  done
  fail "Demo yığını yanıt vermiyor. Yeniden kurun: bash demo/demo.sh down && bash demo/demo.sh up"
}

# --- HTTP ------------------------------------------------------------------------------------------------------------

# request <session> <method> <path> [json body] [Idempotency-Key]
# Prints the status code (000 = no answer); the body and the headers are left in $WORK. Bodies and the CSRF token do
# not go through the command line, where other processes could read them.
request() {
  local jar="$WORK/$1.cookies" token="$WORK/$1.token" method=$2 path=$3 body=${4:-} key=${5:-}
  local args=(-s -m 15 -o "$WORK/body" -D "$WORK/headers" -w '%{http_code}' -X "$method" -b "$jar" -c "$jar")
  : >"$WORK/body"
  : >"$WORK/headers"
  if [[ $method != GET ]]; then
    awk '$6 == "XSRF-TOKEN" { print "X-XSRF-TOKEN: " $7 }' "$jar" >"$token"
    args+=(-H "@$token")
  fi
  if [[ -n $body ]]; then args+=(-H 'Content-Type: application/json' --data-binary @-); fi
  if [[ -n $key ]]; then args+=(-H "Idempotency-Key: $key"); fi
  printf '%s' "$body" | curl "${args[@]}" "$API$path" || true
}

# expect <status> <request arguments...>
expect() {
  local expected=$1 actual
  shift
  actual="$(request "$@")"
  [[ $actual == "$expected" ]] || fail "$2 $3: $expected beklendi, $actual geldi: $(cat "$WORK/body")"
}

# First value of a field in the last response body.
json_field() {
  { grep -o "\"$1\":\(\"[^\"]*\"\|[^],}]*\)" "$WORK/body" || true; } | sed -n '1{s/^[^:]*://;s/^"//;s/"$//;p;}'
}

is_replayed() { grep -qi '^idempotent-replayed: true' "$WORK/headers"; }

login() {
  : >"$WORK/$1.cookies"
  expect 204 "$1" GET /auth/csrf
  expect 200 "$1" POST /auth/login "{\"email\":\"$2\",\"password\":\"$3\"}"
  expect 204 "$1" GET /auth/csrf # the login invalidates the first token
}

# --- sample data through the Admin API -------------------------------------------------------------------------------

# create_product <name> <unit price> <stock>: sets PRODUCT_ID
create_product() {
  local sku
  sku="DEMO-$(date +%y%m%d-%H%M%S)-$(random_secret | cut -c 1-4)"
  expect 201 admin POST /admin/products \
    "{\"sku\":\"$sku\",\"name\":\"$1\",\"description\":\"Demo ürünü\",\"unitPrice\":\"$2\",\"currency\":\"TRY\"}"
  PRODUCT_ID="$(json_field id)"
  expect 200 admin POST "/admin/inventory/$PRODUCT_ID/adjustments" "{\"delta\":$3,\"reason\":\"Demo stoğu\"}" "$(new_key)"
}

# create_campaign <name>: a draft that is open from now on for three hours; sets CAMPAIGN_ID
create_campaign() {
  expect 201 admin POST /admin/campaigns "{\"name\":\"$1\",\"startsAt\":\"$(date -u -d '-1 minute' +%FT%TZ)\",\"endsAt\":\"$(date -u -d '+3 hours' +%FT%TZ)\"}"
  CAMPAIGN_ID="$(json_field id)"
}

# add_offer <sale price> <maximum per customer>: puts PRODUCT_ID into CAMPAIGN_ID
add_offer() {
  expect 200 admin PUT "/admin/campaigns/$CAMPAIGN_ID/products/$PRODUCT_ID" \
    "{\"salePrice\":\"$1\",\"maxQuantityPerCustomer\":$2}"
}

publish_campaign() { expect 200 admin POST "/admin/campaigns/$CAMPAIGN_ID/publish"; }

# create_sale <name> <stock> <maximum per customer>: an active campaign with one product, only for this run
create_sale() {
  create_product "$1 ürünü" 1299.90 "$2"
  create_campaign "$1 $(date +%H:%M:%S)"
  add_offer 899.90 "$3"
  publish_campaign
  RESERVATION="{\"campaignId\":\"$CAMPAIGN_ID\",\"items\":[{\"productId\":\"$PRODUCT_ID\",\"quantity\":1}]}"
}

# Keeps the campaigns of finished scenes out of the storefront.
end_campaign() { expect 200 admin POST "/admin/campaigns/$CAMPAIGN_ID/end"; }

set_scenario() {
  expect 200 admin PUT /admin/simulator/default-scenario "{\"scenario\":\"$1\"}"
  if [[ $1 == SUCCEED ]]; then SCENARIO_CHANGED=0; else SCENARIO_CHANGED=1; fi
}

# Sets ON_HAND and RESERVED from the Admin API, and SOLD (units of confirmed reservations) and HELD (units of open
# ones) counted independently from the reservations in the database.
read_stock() {
  local counted
  expect 200 admin GET "/admin/inventory?productId=$PRODUCT_ID"
  ON_HAND="$(json_field onHand)"
  RESERVED="$(json_field reserved)"
  counted="$(psql_demo -F' ' -v product_id="$PRODUCT_ID" <<'SQL'
SELECT coalesce(sum(ri.quantity) FILTER (WHERE r.status = 'CONFIRMED'), 0),
       coalesce(sum(ri.quantity) FILTER (WHERE r.status IN ('ACTIVE', 'PAYMENT_PENDING')), 0)
  FROM flashforge.reservations r JOIN flashforge.reservation_items ri ON ri.reservation_id = r.id
 WHERE ri.product_id = :'product_id';
SQL
  )"
  read -r SOLD HELD <<<"$counted"
}

# --- result table ----------------------------------------------------------------------------------------------------

CHECKS=()
FAILURES=0

add_result() { # <PASS|FAIL> <description> <detail>
  if [[ $1 != PASS ]]; then FAILURES=$((FAILURES + 1)); fi
  CHECKS+=("$1|$2|$3")
}

# check <description> <actual> <operator of test: =, -le, -ge> <expected>
check() {
  local sign=$3 result=FAIL
  case $3 in -le) sign='<=' ;; -ge) sign='>=' ;; esac
  if test "$2" "$3" "$4"; then result=PASS; fi
  add_result "$result" "$1" "$2 $sign $4"
}

# check_invariants <reservations> <units> [requests without an answer]: the benchmark's checks of the whole database,
# and the number of reservations that the clients of CAMPAIGN_ID saw.
check_invariants() {
  local rows name ok detail label
  rows="$(psql_demo -F'|' -v campaign_id="$CAMPAIGN_ID" -v created_count="$1" -v created_quantity="$2" \
    -v unknown_count="${3:-0}" <"$REPO_DIR/tests/performance/sql/invariants.sql")"
  # Eight checks; fewer rows would mean that some of them were not made.
  check "Çalışan veritabanı kontrolü sayısı" "$(grep -c '|' <<<"$rows" || true)" = 8
  while IFS='|' read -r name ok detail; do
    case $name in
      stock_bounds) label="Hiçbir üründe stok negatif veya aşılmış değil" ;;
      reserved_equals_holding_reservations) label="Ayrılan stok = açık rezervasyonların toplamı" ;;
      quota_equals_holding_reservations) label="Müşteri kotası = müşterinin rezervasyonları" ;;
      customer_limit_respected) label="Müşteri başına sınır aşılmadı" ;;
      idempotency_one_record_per_reservation) label="Her anahtar tek rezervasyon üretti" ;;
      one_created_event_per_reservation) label="Rezervasyon başına tek ReservationCreated" ;;
      one_expired_event_per_expiry) label="Süre dolumu başına tek ReservationExpired" ;;
      k6_created_matches_database)
        label="İstemcinin gördüğü başarı = veritabanı"
        detail="$1 = ${detail%% *}"
        ;;
      *) label=$name ;;
    esac
    case $name in k6_created_matches_database | '') ;; *) if [[ $ok == t ]]; then detail=''; fi ;; esac
    if [[ $ok == t ]]; then add_result PASS "$label" "$detail"; else add_result FAIL "$label" "$detail"; fi
  done <<<"$rows"
}

# --- scene -----------------------------------------------------------------------------------------------------------

SCENARIO_CHANGED=0
DATABASE_STOPPED=0

# Leaves the stack as the next scene needs it, whatever happened: PostgreSQL running, payments succeeding.
cleanup() {
  local status=$?
  trap - EXIT
  set +e
  if [[ $DATABASE_STOPPED == 1 ]]; then
    say "PostgreSQL yeniden başlatılıyor..."
    (require_stack) || status=1
  fi
  if [[ $SCENARIO_CHANGED == 1 ]]; then
    if (set_scenario SUCCEED); then
      say "Simülatör senaryosu SUCCEED değerine döndürüldü."
    else
      say "UYARI: Simülatör senaryosu geri alınamadı. Çalıştırın: bash demo/demo.sh scenario SUCCEED" >&2
      status=1
    fi
  fi
  rm -rf "$WORK"
  exit "$status"
}

open_sessions() {
  WORK="$(absolute "$(mktemp -d)")"
  trap cleanup EXIT
  trap 'exit 130' INT TERM
  login admin "$ADMIN_EMAIL" "$E2E_ADMIN_PASSWORD"
  login customer "$CUSTOMER_EMAIL" "$E2E_CUSTOMER_PASSWORD"
}

begin_scene() {
  SECONDS=0
  printf '\n=== %s ===\n' "$1"
  require_stack
  open_sessions
}

end_scene() {
  local row result label detail
  printf '\n%s\n' "Kontroller"
  for row in "${CHECKS[@]}"; do
    IFS='|' read -r result label detail <<<"$row"
    printf '  [%s] %s%*s %s\n' "$result" "$label" $((${#label} < 50 ? 50 - ${#label} : 0)) '' "$detail"
  done
  if [[ $FAILURES -gt 0 ]]; then
    printf '\nSONUÇ: FAIL (%s kontrol başarısız, %s sn)\n' "$FAILURES" "$SECONDS"
    exit 1
  fi
  printf '\nSONUÇ: PASS (%s kontrol, %s sn)\n' "${#CHECKS[@]}" "$SECONDS"
}
