#!/usr/bin/env bash
# Scene 2: many different customers reserve the same product at the same instant; the stock is much smaller. Every
# customer has a session, a CSRF token and an Idempotency-Key of its own and may buy one unit.
set -euo pipefail
# shellcheck source-path=SCRIPTDIR source=../lib.sh
source "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

CUSTOMERS="${DEMO_CUSTOMERS:-300}"
STOCK="${DEMO_STOCK:-25}"
GATE_SECONDS=12
[[ $CUSTOMERS =~ ^[1-9][0-9]*$ && $STOCK =~ ^[1-9][0-9]*$ ]] || fail "DEMO_CUSTOMERS ve DEMO_STOCK pozitif tam sayı olmalı."
[[ $CUSTOMERS -le $CUSTOMER_ACCOUNTS && $STOCK -lt $CUSTOMERS ]] \
  || fail "Stok müşteri sayısından az, müşteri sayısı en fazla $CUSTOMER_ACCOUNTS olmalı."

begin_scene "Sahne 2: Aşırı talep (overselling denemesi)"
[[ $(psql_demo -c "SELECT count(*) FROM flashforge.users WHERE email LIKE 'perf-customer-%'") -ge $CUSTOMERS ]] \
  || fail "Müşteri hesapları yok. Önce: bash demo/demo.sh prepare"
create_sale "Aşırı talep" "$STOCK" 1
say "Stok $STOCK adet. $CUSTOMERS müşteri giriş yapıyor ve ortak başlangıç anını bekliyor (yaklaşık $GATE_SECONDS sn)..."

# ADMIN_PASSWORD: the benchmark script insists on a value, but this scene never logs in as an administrator.
if ! CUSTOMER_PASSWORD="$E2E_CUSTOMER_PASSWORD" "${COMPOSE[@]}" --profile k6 run --rm --no-deps -T \
  -e CUSTOMER_PASSWORD -e ADMIN_PASSWORD=unused -e SCENARIO=spike -e CUSTOMER_COUNT="$CUSTOMERS" \
  -e SPIKE_CUSTOMERS="$CUSTOMERS" -e SPIKE_GATE_SECONDS="$GATE_SECONDS" \
  -e CAMPAIGN_ID="$CAMPAIGN_ID" -e PRODUCT_ID="$PRODUCT_ID" \
  k6 run --quiet /demo/oversell.js </dev/null >"$WORK/k6.out" 2>"$WORK/k6.err"; then
  cat "$WORK/k6.err" >&2
  fail "Yük üreticisi başarısız oldu."
fi
result() { sed -n "s/^$1=//p" "$WORK/k6.out"; }
CREATED="$(result CREATED)"
SOLD_OUT="$(result SOLD_OUT)"
[[ -n $CREATED && -n $SOLD_OUT ]] || fail "Yük üreticisi sonuç vermedi: $(cat "$WORK/k6.err")"

step "$CUSTOMERS istek aynı anda gönderildi; son yanıt $(seconds "$(result BURST_MS)") sn sonra geldi"
say "201 Created:              $CREATED"
say "409 INSUFFICIENT_STOCK:   $SOLD_OUT"
say "Beklenmeyen veya yanıtsız: $(($(result UNEXPECTED) + $(result UNKNOWN)))"
if [[ $(result LATE) != 0 ]]; then say "Not: $(result LATE) müşteri başlangıç anına yetişemedi (makine yavaş); isteğini sonra gönderdi."; fi

read_stock
say "Stok: eldeki $ON_HAND, ayrılan $RESERVED"
check "Satılan + ayrılan adet stoğu aşmıyor" $((SOLD + HELD)) -le "$STOCK"
check "Stok kaydında ayrılan, eldekini aşmıyor" "$RESERVED" -le "$ON_HAND"
check "Stok tam olarak tükendi" $((SOLD + HELD)) = "$STOCK"
check "Kalan müşteriler 'stok yetersiz' aldı" "$SOLD_OUT" = $((CUSTOMERS - STOCK))
check "Beklenmeyen yanıt yok" "$(result UNEXPECTED)" = 0
check "Yanıtsız istek yok" "$(result UNKNOWN)" = 0
check_invariants "$CREATED" "$(result CREATED_QUANTITY)" "$(result UNKNOWN)"
end_campaign
end_scene
