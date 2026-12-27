#!/usr/bin/env bash
# Data for the UI scene: three products with stock in one active campaign, and the customers of the overselling scene.
set -euo pipefail
# shellcheck source-path=SCRIPTDIR source=../lib.sh
source "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"

begin_scene "Hazırlık"
set_scenario SUCCEED

if [[ $(psql_demo -c "SELECT count(*) FROM flashforge.users WHERE email LIKE 'perf-customer-%'") == 0 ]]; then
  # The benchmark's seed. It also creates an administrator, which the demo does not use: its password is thrown away.
  {
    printf '\\set customer_count %s\n\\set customer_password %s\n\\set admin_password %s\n' \
      "$CUSTOMER_ACCOUNTS" "$E2E_CUSTOMER_PASSWORD" "$(random_secret)"
    cat "$REPO_DIR/tests/performance/sql/seed-users.sql"
  } | psql_demo >/dev/null
  say "Aşırı talep sahnesi için $CUSTOMER_ACCOUNTS müşteri hesabı oluşturuldu."
fi

create_campaign "Yıl Sonu Flaş Satışı"
while IFS='|' read -r name price sale stock; do
  create_product "$name" "$price" "$stock"
  add_offer "$sale" 2
  say "Ürün: $name, $price TL yerine $sale TL, stok $stock"
done <<'PRODUCTS'
Kablosuz Kulaklık|1299.90|899.90|25
Akıllı Saat|3499.00|2799.00|10
Mekanik Klavye|2199.50|1649.50|15
PRODUCTS
publish_campaign

say ""
say "Kampanya: http://localhost:$UI_PORT/campaigns/$CAMPAIGN_ID"
say "Arayüzü açmak için (ikinci terminal): bash demo/demo.sh ui"
say "Giriş: $CUSTOMER_EMAIL (parola: bash demo/demo.sh credentials)"
