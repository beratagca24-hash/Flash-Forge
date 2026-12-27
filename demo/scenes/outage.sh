#!/usr/bin/env bash
# Scene 3b: PostgreSQL stops while a customer reserves. The client repeats the request with the same Idempotency-Key, as
# Retry-After tells it, until PostgreSQL is back; exactly one reservation may exist afterwards.
set -euo pipefail
# shellcheck source-path=SCRIPTDIR source=../lib.sh
source "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

OUTAGE_SECONDS="${OUTAGE_SECONDS:-8}"
RECOVERY_LIMIT_SECONDS=30 # target T-17, documents/PerformanceBaseline.md
[[ $OUTAGE_SECONDS =~ ^[1-9][0-9]*$ ]] || fail "OUTAGE_SECONDS pozitif tam sayı olmalı."

begin_scene "Sahne 3b: Veritabanı kesintisi"
STOCK=5
create_sale "Kesinti" "$STOCK" 2
KEY="$(new_key)"

step "PostgreSQL durduruluyor; müşteri aynı anahtarla denemeyi sürdürür"
DATABASE_STOPPED=1
database_stop
start="$(now_ms)" restarted='' answers=0 correct=0
while true; do
  if [[ -z $restarted && $(($(now_ms) - start)) -ge $((OUTAGE_SECONDS * 1000)) ]]; then
    restarted="$(now_ms)"
    database_start
    say "  -- PostgreSQL yeniden başlatıldı --"
  fi
  status="$(request customer POST /reservations "$RESERVATION" "$KEY")"
  at="$(now_ms)"
  if [[ $status == 201 ]]; then
    say "  $(seconds $((at - start))) sn  201 rezervasyon oluştu"
    break
  fi
  retry_after="$(sed -n 's/^[Rr]etry-[Aa]fter: *\([0-9]*\).*/\1/p' "$WORK/headers")"
  say "  $(seconds $((at - start))) sn  $status $(json_field code), Retry-After: ${retry_after:-yok}"
  answers=$((answers + 1))
  if [[ "$status $(json_field code) $retry_after" == "503 SERVICE_BUSY 1" ]]; then correct=$((correct + 1)); fi
  if [[ -n $restarted && $((at - restarted)) -gt 60000 ]]; then fail "PostgreSQL döndükten 60 sn sonra hâlâ $status."; fi
  sleep "${retry_after:-1}"
done
[[ -n $restarted ]] || fail "İstek kesinti sırasında başarılı oldu; PostgreSQL durmamış."
DATABASE_STOPPED=0
RESERVATION_ID="$(json_field reservationId)"
say "Başlatmadan başarılı yanıta kadar: $(seconds $((at - restarted))) sn"
check "Kesintide yanıt alındı" "$answers" -ge 1
check "Kesintideki yanıtların hepsi 503 + Retry-After" "$correct" = "$answers"
check "Toparlanma süresi (ms)" $((at - restarted)) -le $((RECOVERY_LIMIT_SECONDS * 1000))

step "İstemci yanıtı kaçırmış olsaydı: aynı anahtar bir kez daha"
expect 201 customer POST /reservations "$RESERVATION" "$KEY"
if is_replayed; then REPLAYED=true; else REPLAYED=yok; fi
say "201, Idempotent-Replayed: $REPLAYED"
check "Tekrar, saklanan yanıtı aldı" "$REPLAYED" = true
check "Tekrar aynı rezervasyonu döndürdü" "$(json_field reservationId)" = "$RESERVATION_ID"

read_stock
say "Stok: eldeki $ON_HAND, ayrılan $RESERVED"
check "Bütün denemeler tek rezervasyon üretti" "$RESERVED" = 1
check "Eldeki stok korundu" "$ON_HAND" = "$STOCK"
check_invariants 1 1
end_campaign
end_scene
