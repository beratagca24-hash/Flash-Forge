#!/usr/bin/env bash
# Scene 3a: the payment provider does not answer (HOLD). Two orders become UNKNOWN and keep their stock. For the first
# one the provider finishes late and an administrator triggers the reconciliation; the second one is never answered,
# so the reconciliation worker voids it after the deadline (40 s in this stack, 15 min by default).
set -euo pipefail
# shellcheck source-path=SCRIPTDIR source=../lib.sh
source "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

DEADLINE_LIMIT_SECONDS=75 # deadline + worker interval + margin

# place_order: reserves one unit and orders it; sets ORDER_ID and PAYMENT_ID
place_order() {
  expect 201 customer POST /reservations "$RESERVATION" "$(new_key)"
  expect 201 customer POST /orders "{\"reservationId\":\"$(json_field reservationId)\"}" "$(new_key)"
  ORDER_ID="$(json_field orderId)"
  expect 200 admin GET "/admin/payments?orderId=$ORDER_ID"
  PAYMENT_ID="$(json_field paymentAttemptId)"
}

# wait_for_payment <order> <status> <seconds>: the order is the last response afterwards, whatever its status
wait_for_payment() {
  local end=$((SECONDS + $3))
  while true; do
    expect 200 customer GET "/orders/$1"
    if [[ $(json_field paymentStatus) == "$2" || $SECONDS -ge $end ]]; then return; fi
    sleep 0.5
  done
}

begin_scene "Sahne 3a: Sonucu belirsiz ödeme ve mutabakat"
STOCK=10
create_sale "Belirsiz ödeme" "$STOCK" 2

step "Ödeme sağlayıcısı yanıt vermiyor (simülatör: HOLD); iki sipariş verilir"
set_scenario HOLD
place_order
ORDER_A=$ORDER_ID PAYMENT_A=$PAYMENT_ID
place_order
ORDER_B=$ORDER_ID
for order in "$ORDER_A" "$ORDER_B"; do
  wait_for_payment "$order" UNKNOWN 15
  say "Sipariş $(json_field orderNumber): $(json_field status), ödeme $(json_field paymentStatus)"
  check "Sonuç belirsiz: ödeme UNKNOWN" "$(json_field paymentStatus)" = UNKNOWN
done
set_scenario SUCCEED # for new payments only; the two above stay undecided
read_stock
say "Stok: eldeki $ON_HAND, ayrılan $RESERVED. Kesin sonuç olmadan stok ne satılır ne bırakılır."
check "Belirsizken 2 adet ayrılmış kaldı" "$RESERVED" = 2

step "A siparişi: Admin mutabakatı tetikler, sağlayıcı hâlâ kararsız"
expect 200 admin POST "/admin/payments/$PAYMENT_A/reconcile"
say "Mutabakat sonucu: $(json_field outcome)"
check "Sistem tahmin yürütmedi" "$(json_field outcome)" = STILL_UNKNOWN

step "A siparişi: sağlayıcı ödemeyi geç tamamlar, Admin yeniden tetikler"
# The provider's own records (schema payment_simulator), as PaymentSimulator.resolve does it; there is no endpoint.
# The application's tables are not touched.
[[ $(psql_demo -v id="$PAYMENT_A" <<'SQL'
UPDATE payment_simulator.simulated_payments SET status = 'SUCCEEDED'
 WHERE payment_attempt_id = :'id' AND status = 'PENDING' RETURNING 'changed';
SQL
) == changed ]] || fail "Simülatör kaydı beklenen durumda değil."
expect 200 admin POST "/admin/payments/$PAYMENT_A/reconcile"
say "Mutabakat sonucu: $(json_field outcome)"
check "A: mutabakat ödemeyi buldu" "$(json_field outcome)" = SUCCEEDED
expect 200 customer GET "/orders/$ORDER_A"
say "Sipariş $(json_field orderNumber): $(json_field status)"
check "A: sipariş onaylandı" "$(json_field status)" = CONFIRMED
STATUS="$(request admin POST "/admin/payments/$PAYMENT_A/reconcile")"
say "Üçüncü tetikleme: $STATUS $(json_field code)"
check "A: tekrar tetikleme etkisiz" "$STATUS $(json_field code)" = "409 PAYMENT_NOT_RECONCILABLE"

step "B siparişi: sağlayıcı hiç yanıt vermez; worker son tarihten sonra ödemeyi iptal eder (yaklaşık 40 sn)"
wait_for_payment "$ORDER_B" VOIDED "$DEADLINE_LIMIT_SECONDS"
say "Sipariş $(json_field orderNumber): $(json_field status), ödeme $(json_field paymentStatus)"
check "B: ödeme iptal edildi" "$(json_field paymentStatus)" = VOIDED
check "B: sipariş kapandı" "$(json_field status)" = PAYMENT_FAILED

read_stock
say "Stok: eldeki $ON_HAND, ayrılan $RESERVED"
check "Yalnızca A'nın 1 adedi satıldı" "$ON_HAND" = $((STOCK - 1))
check "B'nin stoğu serbest kaldı" "$RESERVED" = 0
check_invariants 2 2
end_campaign
end_scene
