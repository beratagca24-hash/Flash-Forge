#!/usr/bin/env bash
# Scene 1 through the API: login, campaign, reservation, order, payment result. The same requests as the UI sends.
set -euo pipefail
# shellcheck source-path=SCRIPTDIR source=../lib.sh
source "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

begin_scene "Sahne 1: Normal akış (API)"
set_scenario SUCCEED
STOCK=10
create_sale "Normal akış" "$STOCK" 2
say "Hazır: stok $STOCK, müşteri giriş yaptı, kampanya yayında."

step "Müşteri kampanyayı açar"
expect 200 customer GET "/campaigns/$CAMPAIGN_ID"
say "Kampanya durumu $(json_field effectiveStatus), fiyat $(json_field unitPrice) yerine $(json_field salePrice) $(json_field currency)"
check "Kampanya aktif" "$(json_field effectiveStatus)" = ACTIVE

step "1 adet rezerve eder"
KEY="$(new_key)"
expect 201 customer POST /reservations "$RESERVATION" "$KEY"
RESERVATION_ID="$(json_field reservationId)"
say "201: rezervasyon $(json_field status), $(json_field expiresAt) anına kadar geçerli"
read_stock
say "Stok: eldeki $ON_HAND, ayrılan $RESERVED"
check "Rezervasyon 1 adet ayırdı" "$RESERVED" = 1

step "Aynı istek yanlışlıkla ikinci kez gider (aynı Idempotency-Key)"
expect 201 customer POST /reservations "$RESERVATION" "$KEY"
if is_replayed; then REPLAYED=true; else REPLAYED=yok; fi
say "201, Idempotent-Replayed: $REPLAYED"
check "Tekrar, saklanan yanıtı aldı" "$REPLAYED" = true
check "Tekrar aynı rezervasyonu döndürdü" "$(json_field reservationId)" = "$RESERVATION_ID"

step "Siparişi verir; ödeme arka planda yürür"
expect 201 customer POST /orders "{\"reservationId\":\"$RESERVATION_ID\"}" "$(new_key)"
ORDER_ID="$(json_field orderId)"
say "201: sipariş $(json_field orderNumber), $(json_field totalAmount) $(json_field currency), ödeme $(json_field paymentStatus)"
for _ in {1..40}; do
  expect 200 customer GET "/orders/$ORDER_ID"
  if [[ $(json_field paymentStatus) != PENDING ]]; then break; fi
  sleep 0.5
done
say "Sipariş $(json_field status), ödeme $(json_field paymentStatus)"
check "Sipariş onaylandı" "$(json_field status)" = CONFIRMED
check "Ödeme alındı" "$(json_field paymentStatus)" = SUCCEEDED

read_stock
say "Stok: eldeki $ON_HAND, ayrılan $RESERVED"
check "Eldeki stok tam 1 azaldı" "$ON_HAND" = $((STOCK - 1))
check "Ayrılan stok kalmadı" "$RESERVED" = 0
check_invariants 1 1
end_campaign
end_scene
