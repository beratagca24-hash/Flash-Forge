# FlashForge — Database Design

**Doküman durumu:** Uygulanan şema (Flyway `V2`–`V17`; 28.12.2026'da gerçek şemayla karşılaştırıldı)
**Sürüm:** 0.6
**Son güncelleme:** 28.12.2026 (DOC-002: gerçek şemayla eşleştirme); 21.12.2026 (v0.4: `payment_attempts.authorization_started_at`, `authorize_request_count`; iki tabloda `locked_at`; T6' index'i); 22.12.2026: V12–V14 uygulama kararları (§3.7–§3.9, §3.16, §7.1)
**Primary database:** PostgreSQL

> Bu belge şemanın tasarımını ve gerekçesini anlatır; çalışan şemanın kaynağı `backend/src/main/resources/db/migration` altındaki Flyway migration'larıdır. **Karşılaştırma yöntemi (DOC-002):** `V2`–`V17` boş bir PostgreSQL 18.7'ye uygulandı; `information_schema.columns`, `pg_constraint` ve `pg_indexes` çıktısı buradaki tablolarla karşılaştırıldı. Kolon adları, tipleri ve nullable kuralları aynıydı; §4'te iki index ile Spring Session'ın silme kuralı eksikti, eklendi. ADR-006–ADR-012'ye dayanan kurallar 21.12.2026 itibarıyla **ACCEPTED**'tır.

## 1. Tasarım ilkeleri

1. **Tek doğruluk kaynağı:** PostgreSQL stok miktarının tek doğruluk kaynağıdır.
2. **Stok alanları:**
   - `on_hand_quantity`: satılabilir toplam miktar.
   - `reserved_quantity`: aktif rezervasyonlar ve sonucu bekleyen ödemeler için geçici olarak ayrılmış miktar.
3. **Kullanılabilir stok** `on_hand_quantity - reserved_quantity` olarak hesaplanır; ayrı bir kolon olarak saklanmaz.
4. **Stok sınırları:** `reserved_quantity` hiçbir zaman negatif olamaz ve `on_hand_quantity` değerini aşamaz.
5. **Stok ayırma** koşullu atomik SQL ile ve transaction içinde yapılır.
6. **Durum geçişleri** yalnızca bir kez uygulanabilir.
   - Geçerli durumlar ve geçişler `Architecture.md` §6.0'da tanımlıdır (ADR-006).
   - Her geçiş, `WHERE status IN (...)` koşullu UPDATE ile yapılır.
   - Durum kolonları, izinli değerleri sınırlayan bir `CHECK` kısıtı taşır.
7. **Tutarlar** `NUMERIC(12,2)` ve Java tarafında `BigDecimal` ile yönetilir; `float/double` kullanılmaz.
8. **Zaman alanları** `TIMESTAMPTZ` tipindedir.
   - Değerler **PostgreSQL sunucu saatinden** üretilir (ADR-009).
   - Kilitli satır üzerindeki kararlar ve yazılan zamanlar `clock_timestamp()` kullanır.
   - Tarama ve claim sorguları `statement_timestamp()` kullanır.
   - `now()` kullanılmaz.
9. **Kampanya stoğu (MVP):**
   - Kampanyalar ayrı bir stok kotası tutmaz. Bir flash sale'in satılabilir stoğu, ürünün `inventory` bakiyesidir.
   - Zamanı çakışan kampanyalar aynı bakiyeyi paylaşır.
   - Kampanyasız satış MVP kapsamı dışındadır; her rezervasyonun bir kampanyası vardır.
   - Kampanyaya ayrılmış kota ileri aşamadır (DEFERRED).
10. **Yazma yolu:**
    - `inventory`, `reservations`, `reservation_items`, `orders`, `order_items`, `payment_attempts`, `customer_campaign_quotas`, `idempotency_records`, `outbox_events` ve `audit_logs` tablolarına **yalnızca JDBC** ile yazılır.
    - `products`, `campaigns`, `campaign_products` ve `users` tablolarına JPA ile yazılabilir.
    - Bir tabloya iki yoldan yazılmaz (ADR-011).
11. **İzolasyon:** READ COMMITTED (ADR-011, `Architecture.md` §9.2).

## 2. Ana ilişkiler

```mermaid
erDiagram
    USERS ||--o{ RESERVATIONS : owns
    USERS ||--o{ ORDERS : owns
    USERS ||--o{ IDEMPOTENCY_RECORDS : scopes
    USERS ||--o{ AUDIT_LOGS : acts
    PRODUCTS ||--o{ CAMPAIGN_PRODUCTS : appears_in
    CAMPAIGNS ||--o{ CAMPAIGN_PRODUCTS : contains
    PRODUCTS ||--|| INVENTORY : has
    CAMPAIGNS ||--o{ RESERVATIONS : sells
    RESERVATIONS ||--|| RESERVATION_ITEMS : contains
    PRODUCTS ||--o{ RESERVATION_ITEMS : reserved
    RESERVATIONS ||--o| ORDERS : creates
    ORDERS ||--|{ ORDER_ITEMS : contains
    PRODUCTS ||--o{ ORDER_ITEMS : sold_as
    ORDERS ||--|| PAYMENT_ATTEMPTS : has
    USERS ||--o{ CUSTOMER_CAMPAIGN_QUOTAS : holds
```

**Diyagramda bilinçli olarak gösterilmeyenler:**

- `outbox_events` tablosunun `aggregate_id` alanı polimorfiktir ve hiçbir tabloya foreign key ile bağlanmaz (§3.11).
- `payment_simulator` şeması çekirdek tablolarla ilişkili değildir (§3.16).

## 3. Tablolar

### 3.1 `products`

| Alan | Tip | Kural |
|---|---|---|
| `id` | UUID PK | |
| `sku` | VARCHAR(64) UNIQUE NOT NULL | |
| `name` | VARCHAR(200) NOT NULL | |
| `description` | TEXT NULL | |
| `unit_price` | NUMERIC(12,2) NOT NULL | `CHECK (unit_price >= 0)` |
| `currency` | CHAR(3) NOT NULL | ISO 4217 |
| `status` | VARCHAR(16) NOT NULL | `CHECK (status IN ('ACTIVE','INACTIVE','ARCHIVED'))` |
| `created_at`, `updated_at` | TIMESTAMPTZ NOT NULL | |

Ürünler fiziksel olarak silinmez; geçmiş siparişleri korumak için pasifleştirilir.

### 3.2 `campaigns`

| Alan | Tip | Kural |
|---|---|---|
| `id` | UUID PK | |
| `name` | VARCHAR(200) NOT NULL | |
| `starts_at` | TIMESTAMPTZ NOT NULL | |
| `ends_at` | TIMESTAMPTZ NOT NULL | `CHECK (ends_at > starts_at)` |
| `status` | VARCHAR(16) NOT NULL | `CHECK (status IN ('DRAFT','PUBLISHED','ENDED'))` |
| `created_at`, `updated_at` | TIMESTAMPTZ NOT NULL | |

- **İzinli geçişler:**
  - `DRAFT → PUBLISHED`: yayınlama; en az bir kampanya ürünü gerekir.
  - `PUBLISHED → ENDED`: erken bitirme.
  - `DRAFT → ENDED`: taslağı kapatma.
- `CANCELLED` durumu ve kampanya iptali MVP kapsamı dışındadır.
- **Etkin durum** (`SCHEDULED` / `ACTIVE` / `ENDED`) saklanmaz; zaman aralığından türetilir (`Architecture.md` §6.11).
- **Rezervasyona açık olma koşulu:** `status = 'PUBLISHED' AND starts_at <= clock_timestamp() AND clock_timestamp() < ends_at`.

### 3.3 `campaign_products`

| Alan | Tip | Kural |
|---|---|---|
| `campaign_id` | UUID FK → campaigns NOT NULL | |
| `product_id` | UUID FK → products NOT NULL | |
| `sale_price` | NUMERIC(12,2) NOT NULL | `CHECK (sale_price > 0)` (`V10`; `V2`'de `>= 0` idi) |
| `max_quantity_per_customer` | INTEGER NULL | `CHECK (max_quantity_per_customer IS NULL OR max_quantity_per_customer > 0)` |
| `created_at` | TIMESTAMPTZ NOT NULL | |

- PK: `(campaign_id, product_id)`.
- `max_quantity_per_customer = NULL`, "limit yok" demektir.
- `flashforge.campaign.customer-limit.enabled = false` iken Admin API dolu bir değeri `400 VALIDATION_FAILED` ile reddeder. CAM-003 ile (22.12.2026) varsayılan değer `true` yapıldı; özellik kapatılsa bile T1, saklanmış limitleri uygulamaya devam eder (bayrak yalnızca Admin girişini denetler).
- Bu tabloda ayrı bir stok miktarı yoktur (bkz. §1, madde 9).
- **Fiyat kuralı (21.12.2026):** `0 < sale_price <= products.unit_price`.
  - `sale_price > 0`: uygulama doğrulaması ve DB `CHECK`. `V2` şu an `>= 0` zorlar; CAM-002 kısıtı yeni bir migration ile `> 0` yapar. `V2` değiştirilmez.
  - `sale_price <= unit_price`: iki tabloyu karşılaştırdığı için `CHECK` ile yazılamaz; MVP'de trigger kullanılmaz, uygulama doğrulaması yapılır. Kampanya ürünü yazımı ve ürün fiyatı güncellemesi, kontrolden önce ürün satırını `FOR UPDATE` ile kilitler.

### 3.4 `inventory`

| Alan | Tip | Kural |
|---|---|---|
| `product_id` | UUID PK, FK → products | |
| `on_hand_quantity` | BIGINT NOT NULL | `CHECK (on_hand_quantity >= 0)` |
| `reserved_quantity` | BIGINT NOT NULL DEFAULT 0 | `CHECK (reserved_quantity >= 0)`, `CHECK (reserved_quantity <= on_hand_quantity)` |
| `updated_at` | TIMESTAMPTZ NOT NULL | |

- Tabloda `version` kolonu **yoktur**. Tablo JDBC ile yazılır ve Hibernate optimistic locking kullanılmaz (ADR-011).
- **Atomik rezervasyon:**

```sql
UPDATE inventory
SET reserved_quantity = reserved_quantity + :quantity,
    updated_at = clock_timestamp()
WHERE product_id = :productId
  AND on_hand_quantity - reserved_quantity >= :quantity;
```

  Etkilenen satır `1` değilse stok yetersizdir (`INSUFFICIENT_STOCK`).
- **Satış kesinleşirse (T4):** `on_hand_quantity` ve `reserved_quantity` satılan miktar kadar azaltılır.
- **Serbest bırakmada (T3, T5, T7):** Yalnızca `reserved_quantity` azaltılır.
- **Admin düzeltmesi:**

```sql
UPDATE inventory
SET on_hand_quantity = on_hand_quantity + :delta,
    updated_at = clock_timestamp()
WHERE product_id = :productId
  AND on_hand_quantity + :delta >= reserved_quantity;
```

  `0` satır dönerse `409 INVENTORY_ADJUSTMENT_CONFLICT`.

### 3.5 `reservations`

| Alan | Tip | Kural |
|---|---|---|
| `id` | UUID PK | |
| `customer_id` | UUID FK → users NOT NULL | Kimliği doğrulanmış principal'dan alınır; istemciden asla alınmaz |
| `campaign_id` | UUID FK → campaigns NOT NULL | Kampanyasız satış MVP dışıdır |
| `status` | VARCHAR(20) NOT NULL | `CHECK (status IN ('ACTIVE','PAYMENT_PENDING','CONFIRMED','EXPIRED','RELEASED'))` |
| `expires_at` | TIMESTAMPTZ NOT NULL | `clock_timestamp() + ttl`; yalnızca `ACTIVE` durumunda anlamlıdır |
| `correlation_id` | VARCHAR(64) NULL | Oluşturan isteğin correlation ID'si |
| `created_at`, `updated_at` | TIMESTAMPTZ NOT NULL | |

- Geçişler `Architecture.md` §6.0'a göre yapılır.
- Ödeme sonucundaki belirsizlik rezervasyonda tutulmaz; `payment_attempts.status = 'UNKNOWN'` alanındadır.
- T2, satırı önce `FOR UPDATE` ile kilitler, sonra koşullu geçişi yapar (ADR-009).
- Bir rezervasyon için birden fazla sipariş oluşması iki katmanda engellenir: T2'nin koşullu geçişi ve `orders.reservation_id UNIQUE` kısıtı.

### 3.6 `reservation_items`

| Alan | Tip | Kural |
|---|---|---|
| `id` | UUID PK | |
| `reservation_id` | UUID FK → reservations NOT NULL | `UNIQUE` (MVP tek ürün) |
| `product_id` | UUID FK → products NOT NULL | |
| `quantity` | INTEGER NOT NULL | `CHECK (quantity >= 1)` |
| `unit_price` | NUMERIC(12,2) NOT NULL | Kampanya `sale_price` snapshot'ı; `CHECK (unit_price > 0)`; sonradan değişmez |
| `currency` | CHAR(3) NOT NULL | |

- Miktarın üst sınırı (`flashforge.reservation.max-quantity`, varsayılan 5) konfigüre edilebilir olduğu için uygulamada denetlenir. DB yalnızca alt sınırı (`>= 1`) zorlar.
- Çok ürünlü rezervasyon ileride eklenirse `UNIQUE (reservation_id)` kaldırılır ve `inventory` kilitleri `product_id` sırasıyla alınır.

### 3.7 `orders`

| Alan | Tip | Kural |
|---|---|---|
| `id` | UUID PK | |
| `order_number` | VARCHAR(32) UNIQUE NOT NULL | Kullanıcıya gösterilen numara |
| `reservation_id` | UUID UNIQUE FK → reservations NOT NULL | |
| `customer_id` | UUID FK → users NOT NULL | Rezervasyonun `customer_id` değeriyle aynıdır; `(reservation_id, customer_id)` bileşik FK'si ile zorlanır (`V12`) |
| `status` | VARCHAR(20) NOT NULL | `CHECK (status IN ('PENDING_PAYMENT','CONFIRMED','PAYMENT_FAILED'))` |
| `total_amount` | NUMERIC(12,2) NOT NULL | `CHECK (total_amount > 0)` (`V12`; satırlar `quantity >= 1` ve `unit_price > 0` olduğu için sıfır toplam her zaman hatadır) |
| `currency` | CHAR(3) NOT NULL | |
| `created_at`, `updated_at` | TIMESTAMPTZ NOT NULL | |

MVP'de sipariş iptali yoktur.

- **Sahiplik kısıtı (DB-006, 22.12.2026):** `fk_orders_reservation` = `FOREIGN KEY (reservation_id, customer_id) REFERENCES reservations (id, customer_id)`. Hedefi `V12`'nin `reservations` tablosuna eklediği `uq_reservations_id_customer UNIQUE (id, customer_id)` kısıtıdır. Başka müşterinin rezervasyonuna sipariş yazılamaz.
- ~~`order_number` üretimi ORD-001'e aittir; gerekirse sequence ayrı bir migration ile eklenir.~~ **Karar (ORD-001, 22.12.2026):** `order_number`, `V15`'teki `order_number_seq` (`BIGINT`, 1'den başlar, `NO CYCLE`, `OWNED BY orders.order_number`) ile T2'nin INSERT ifadesinde üretilir: `'FF-' || to_char(clock_timestamp() AT TIME ZONE 'UTC', 'YYYY') || '-' || lpad(n::text, greatest(6, length(n::text)), '0')`.
  - Sequence tüm yıllar için ortaktır ve yıl başında sıfırlanmaz. Benzersizliği numara tek başına sağlar; `uq_orders_order_number` son güvencedir.
  - `nextval` başka transaction'ı beklemez. Bu yüzden eşzamanlı siparişler bu adımda birbirini sıraya sokmaz ve aynı numara iki kez verilmez.
  - Numara en az 6 haneye tamamlanır; daha uzun numara kesilmez (`lpad`'in tek başına yaptığı gibi). En uzun değer 27 karakterdir (`VARCHAR(32)`'ye sığar).
  - Geri alınan transaction'ın aldığı numara kullanılmaz; numaralarda boşluk olabilir. Müşteriye gösterilen numaranın ardışık olması gerekmediği varsayıldı.
- `orders.total_amount = Σ order_items.line_total` ve para biriminin rezervasyon snapshot'ıyla aynı olması tablolar arası kurallardır; uygulamada (T2) sağlanır.

### 3.8 `order_items`

| Alan | Tip | Kural |
|---|---|---|
| `id` | UUID PK | |
| `order_id` | UUID FK → orders NOT NULL | |
| `product_id` | UUID FK → products NOT NULL | |
| `quantity` | INTEGER NOT NULL | `CHECK (quantity >= 1)` |
| `unit_price` | NUMERIC(12,2) NOT NULL | Rezervasyon snapshot'ından kopyalanır; `CHECK (unit_price > 0)` |
| `line_total` | NUMERIC(12,2) NOT NULL | `CHECK (line_total = unit_price * quantity)` (NUMERIC × INTEGER yuvarlamaz) |

### 3.9 `payment_attempts`

| Alan | Tip | Kural |
|---|---|---|
| `id` | UUID PK | Simülatörde idempotency anahtarı |
| `order_id` | UUID FK → orders NOT NULL | |
| `attempt_number` | INTEGER NOT NULL | `UNIQUE (order_id, attempt_number)`; MVP'de `1` |
| `provider` | VARCHAR(32) NOT NULL | MVP'de `SIMULATED` |
| `status` | VARCHAR(16) NOT NULL | `CHECK (status IN ('PENDING','UNKNOWN','SUCCEEDED','FAILED','VOIDED'))` |
| `amount` | NUMERIC(12,2) NOT NULL | |
| `currency` | CHAR(3) NOT NULL | |
| `failure_code` | VARCHAR(64) NULL | Yalnızca `FAILED` |
| `next_reconcile_at` | TIMESTAMPTZ NULL | `UNKNOWN` iken zorunlu |
| `reconcile_deadline_at` | TIMESTAMPTZ NULL | `UNKNOWN` iken zorunlu; `UNKNOWN` başlangıcı + 15 dk |
| `reconcile_attempts` | INTEGER NOT NULL DEFAULT 0 | |
| `last_reconcile_error` | VARCHAR(500) NULL | Secret içermez |
| `authorization_started_at` | TIMESTAMPTZ NULL | İlk gönderim kaydı (D0, `Architecture.md` §6.3). `NULL` = ödeme hiç gönderilmedi (A0). Bir kez yazılır, değişmez |
| `authorize_request_count` | INTEGER NOT NULL DEFAULT 0 | Aynı ID ile gönderilen `authorize` isteği sayısı (handler + yeniden teslim + mutabakat) |
| `locked_by` | VARCHAR(100) NULL | Lease sahiplik token'ı, claim başına benzersiz: `<instanceId>:<uuid>` (ADR-010) |
| `locked_at` | TIMESTAMPTZ NULL | Lease başlangıcı (claim anı, `clock_timestamp()`) |
| `locked_until` | TIMESTAMPTZ NULL | Lease sonu; yalnızca token sahibi yenileyebilir |
| `correlation_id` | VARCHAR(64) NULL | |
| `created_at`, `updated_at` | TIMESTAMPTZ NOT NULL | |

```sql
CHECK (status <> 'UNKNOWN' OR (next_reconcile_at IS NOT NULL AND reconcile_deadline_at IS NOT NULL))
CHECK ((locked_by IS NULL) = (locked_until IS NULL) AND (locked_by IS NULL) = (locked_at IS NULL))
CHECK (status <> 'FAILED' OR failure_code IS NOT NULL)
CHECK (status = 'PENDING' OR authorization_started_at IS NOT NULL)        -- gönderilmemiş attempt PENDING dışına çıkamaz
CHECK ((authorization_started_at IS NULL) = (authorize_request_count = 0))
```

**`V13`'te tasarıma eklenen kısıtlar (DB-007, 22.12.2026):**

```sql
CHECK ((status = 'FAILED') = (failure_code IS NOT NULL))   -- yukarıdaki tek yönlü kuralın yerine; "yalnızca FAILED" + "VOIDED'da NULL"
CHECK (locked_by IS NULL OR status = 'UNKNOWN')            -- lease yalnızca mutabakatta; terminal geçiş lease'i aynı ifadede temizler
CHECK (attempt_number >= 1)
CHECK (provider IN ('SIMULATED'))                          -- yeni sağlayıcı yeni migration ile
CHECK (amount > 0)
CHECK (currency ~ '^[A-Z]{3}$')
CHECK (authorize_request_count >= 0), CHECK (reconcile_attempts >= 0)
```

- Lease bırakılırken üç alan birlikte `NULL` yapılır (`locked_by`, `locked_at`, `locked_until`); yalnızca ikisini temizleyen bir UPDATE `ck_payment_attempts_lease_complete` ile reddedilir (`PaymentAttemptSchemaIT`).

- `VOIDED` durumunda `failure_code` NULL'dur.
- Terminal geçişler (T4, T5, T7) lease alanlarını temizler.
- `authorization_started_at` ile `authorize_request_count` handler'daki D0 transaction'ında yazılır. Mutabakattaki yeniden `authorize` yalnızca sayacı artırır (`Architecture.md` §6.6).
- Mutabakattaki tüm yazımlar `locked_by = :leaseToken` koşulunu taşır. Lease yenileme ayrıca `locked_until > clock_timestamp()` koşulunu taşır; süresi dolmuş bir lease hiçbir zaman yeniden canlandırılmaz.
- Gerçek kart bilgisi veya hassas ödeme verisi saklanmaz.

### 3.10 `idempotency_records`

| Alan | Tip | Kural |
|---|---|---|
| `id` | UUID PK | |
| `scope` | VARCHAR(64) NOT NULL | `CREATE_RESERVATION`, `CREATE_ORDER`, `ADJUST_INVENTORY` |
| `principal_id` | UUID FK → users NOT NULL | |
| `idempotency_key` | VARCHAR(255) NOT NULL | `CHECK (char_length(idempotency_key) BETWEEN 1 AND 255)` |
| `request_hash` | CHAR(64) NOT NULL | Kanonik request body'nin SHA-256 hex değeri (path parametreleri dahil) |
| `response_status` | SMALLINT NULL | INSERT anında NULL; commit anında dolu olmak zorunda |
| `response_body` | JSONB NULL | INSERT anında NULL; commit anında dolu olmak zorunda |
| `created_at` | TIMESTAMPTZ NOT NULL | |
| `expires_at` | TIMESTAMPTZ NOT NULL | `created_at + 24 saat` |

**Kısıtlar ve kurallar (ADR-007):**

- `UNIQUE (scope, principal_id, idempotency_key)`.
- **Claim:** `INSERT ... ON CONFLICT (scope, principal_id, idempotency_key) DO NOTHING`. Bu, iş transaction'ının ilk yazma işlemidir.
- **Tamamlama:** `UPDATE ... SET response_status, response_body WHERE id = :id`. Aynı transaction'da, commit'ten önce yapılır.
- **`state` kolonu yoktur.** Commit edilmiş bir kaydın varlığı, işlemin başarıyla tamamlandığı anlamına gelir.
- **Commit anı garantisi:**
  - **Uygulama katmanı:** Yalnızca `IdempotentCommandExecutor` şablonu bu tabloya yazar.
  - **Veritabanı katmanı:** Bir constraint trigger yanıt alanlarını commit anında denetler:

```sql
CREATE CONSTRAINT TRIGGER idempotency_response_required
AFTER INSERT ON idempotency_records
DEFERRABLE INITIALLY DEFERRED
FOR EACH ROW EXECUTE FUNCTION assert_idempotency_response_present();
-- Fonksiyon satırı NEW'den değil, id ile yeniden okur:
--   SELECT response_status, response_body FROM idempotency_records WHERE id = NEW.id;
-- Satır hâlâ mevcutsa ve alanlardan biri NULL ise exception fırlatır.
```

  Doğrulama noktası: Fonksiyonun commit anında satırın güncel hâlini gördüğü, DB-008'de integration testiyle kanıtlanır (`TestingStrategy.md` §3.3, I-11). Test başarısız olursa alternatif tasarım değerlendirilir: Yanıt sütunlarını NOT NULL yapıp kaydı sona insert etmek. Bu alternatifin ödünleşimi ADR-007'dedir.
- **Hata durumu:** İş hatası veya beklenmeyen hata olursa transaction geri alınır ve kayıt kalmaz.
- **Saklama süresi:** Kayıtlar 24 saat saklanır. Cleanup worker (OPS-006) süresi dolmuş kayıtları siler:
  `DELETE ... WHERE id IN (SELECT id ... WHERE expires_at < statement_timestamp() LIMIT 1000 FOR UPDATE SKIP LOCKED)`.
  Kayıt tabloda durduğu sürece replay edilir.

### 3.11 `outbox_events`

| Alan | Tip | Kural |
|---|---|---|
| `id` | UUID PK | Event ID |
| `aggregate_type` | VARCHAR(32) NOT NULL | `CHECK (aggregate_type IN ('RESERVATION','ORDER','PAYMENT','INVENTORY'))` |
| `aggregate_id` | UUID NOT NULL | Polimorfik; **FK yoktur** |
| `event_type` | VARCHAR(64) NOT NULL | `Architecture.md` §6.9'daki tiplerden biri (`CHECK` ile sınırlanır) |
| `schema_version` | INTEGER NOT NULL | |
| `payload` | JSONB NOT NULL | Kişisel veri, secret veya ödeme bilgisi içermez |
| `correlation_id` | VARCHAR(64) NULL | |
| `status` | VARCHAR(20) NOT NULL | `CHECK (status IN ('PENDING','PROCESSING','PROCESSED','RETRY_SCHEDULED','DEAD_LETTER'))` |
| `attempt_count` | INTEGER NOT NULL DEFAULT 0 | Claim anında artırılır |
| `next_attempt_at` | TIMESTAMPTZ NOT NULL | Insert'te `clock_timestamp()` |
| `locked_by` | VARCHAR(100) NULL | Lease sahiplik token'ı, claim başına benzersiz |
| `locked_at` | TIMESTAMPTZ NULL | Lease başlangıcı |
| `locked_until` | TIMESTAMPTZ NULL | Lease sonu |
| `created_at`, `updated_at` | TIMESTAMPTZ NOT NULL | |
| `processed_at` | TIMESTAMPTZ NULL | |
| `last_error` | VARCHAR(1000) NULL | Secret içermez |

```sql
CHECK (status <> 'PROCESSING' OR (locked_by IS NOT NULL AND locked_at IS NOT NULL AND locked_until IS NOT NULL))
CHECK ((locked_by IS NULL) = (locked_until IS NULL) AND (locked_by IS NULL) = (locked_at IS NULL))
CHECK (status <> 'PROCESSED' OR processed_at IS NOT NULL)
```

- `aggregate_version` kolonu kaldırılmıştır. MVP'deki handler'lar olay sırasına bağlı değildir (`Architecture.md` §6.8).
- Claim, completion ve retry SQL'leri `Architecture.md` §6.8'dedir.

### 3.12 `audit_logs`

| Alan | Tip | Kural |
|---|---|---|
| `id` | UUID PK | |
| `actor_user_id` | UUID FK → users NULL | NULL = sistem/worker |
| `action` | VARCHAR(64) NOT NULL | `INVENTORY_ADJUSTED`, `PAYMENT_RECONCILE_TRIGGERED`, `OUTBOX_EVENT_REPLAYED`, `CAMPAIGN_ENDED` vb. |
| `entity_type` | VARCHAR(32) NOT NULL | |
| `entity_id` | UUID NOT NULL | |
| `reason` | TEXT NULL | Stok düzeltmesinde zorunlu (uygulama kuralı) |
| `metadata` | JSONB NULL | Hassas olmayan ek bilgi |
| `correlation_id` | VARCHAR(64) NULL | |
| `created_at` | TIMESTAMPTZ NOT NULL | |

### 3.13 `customer_campaign_quotas` (CAM-003)

Bu tablo, müşteri başına kampanya limitini eşzamanlılığa karşı güvenli biçimde zorlar. "Önce say, sonra ekle" yöntemi eşzamanlı isteklerde limiti aştırır; bu da overselling ile aynı türden bir yarıştır.

| Alan | Tip | Kural |
|---|---|---|
| `campaign_id` | UUID FK → campaigns NOT NULL | |
| `product_id` | UUID FK → products NOT NULL | |
| `customer_id` | UUID FK → users NOT NULL | Principal'dan alınır |
| `held_quantity` | BIGINT NOT NULL | `CHECK (held_quantity >= 0)` |
| `updated_at` | TIMESTAMPTZ NOT NULL | |

PK: `(campaign_id, product_id, customer_id)`.

**T1 — kota inventory'den önce, aynı transaction'da güncellenir:**

```sql
INSERT INTO customer_campaign_quotas AS q (campaign_id, product_id, customer_id, held_quantity, updated_at)
VALUES (:campaignId, :productId, :customerId, :quantity, clock_timestamp())
ON CONFLICT (campaign_id, product_id, customer_id)
DO UPDATE SET held_quantity = q.held_quantity + EXCLUDED.held_quantity,
              updated_at = EXCLUDED.updated_at
WHERE q.held_quantity + EXCLUDED.held_quantity <= :limit;
```

- ~~Limit `NULL` ise kota satırı yazılmaz.~~ **CAM-003 uygulama kararı (22.12.2026, varsayım):** Limit `NULL` olsa da kota satırı yazılır ve güncellenir; yalnızca `WHERE` koşulu uygulanmaz (koşulsuz `held_quantity + q`). Gerekçe: Admin API limiti yayındaki kampanyada da değiştirebilir (`ApiSpecification.md` §5.3). Limitsizken satır tutulmasaydı, sonradan konan limit mevcut rezervasyonları saymazdı; bu rezervasyonların serbest bırakılması (T3/T5/T7) ya satır bulamaz ya da sonradan sayılan miktarı düşerdi. Kural 3 gereği bu durumda geçiş geri alınır ve rezervasyon stoğu tutarak takılı kalırdı; kural gevşetilseydi limit aşılabilirdi. Satırın her zaman tutulması invariant 6'yı (`Architecture.md` §6.0) bütün müşteriler için kesin eşitlik yapar. Maliyet: limitsiz üründe de T1 başına tek satırlık upsert (yalnızca aynı müşterinin istekleri birbirini bekler).
- `:quantity > :limit` ise istek bu SQL'den önce `409 CUSTOMER_LIMIT_EXCEEDED` ile reddedilir (INSERT kolu limiti denetlemez).
- `0` satır dönerse `409 CUSTOMER_LIMIT_EXCEEDED` döner ve transaction geri alınır.
- **T3, T5, T7:** Kota, stoğun serbest bırakıldığı transaction'da aynı miktar kadar azaltılır: `UPDATE ... SET held_quantity = held_quantity - :q WHERE <PK> AND held_quantity >= :q`. Kapıdan sonra `1` satır etkilemezse exception fırlatılır ve geçişin tamamı geri alınır (§6.0 kural 3). **T4'te kota değişmez**, çünkü satın alınan ürün limite sayılmaya devam eder.
- **Limit düşürülürse (varsayım, CAM-003):** Mevcut rezervasyonlar ve satın alımlar etkilenmez; `held_quantity + q > limit` olduğu sürece yeni rezervasyon reddedilir. Limit kaldırılırsa (`NULL`) satır tutulmaya devam eder.
- **Limit T1'de kilitsiz okunur:** Kampanya koşuluyla aynı sorguda okunur (`Architecture.md` §6.1). T1 sırasında değişen limit, o anki isteğe eski değerle uygulanabilir; kampanya bitişindeki sınır toleransıyla aynıdır.
- **Migration (`V16`):** Tablo oluşturulurken mevcut {`ACTIVE`, `PAYMENT_PENDING`, `CONFIRMED`} rezervasyonlardan satırlar doldurulur; böylece daha önce rezervasyon almış bir veritabanında da ilk serbest bırakma satırını bulur. `product_id` ve `customer_id` FK'leri için ayrı index eklenmedi: ürün ve kullanıcı satırları silinmez (yalnızca `RESTRICT` kontrolünde kullanılırdı). DB-011 kararı (24.12.2026): index eklenmedi (§4.1, Karar 4).

### 3.14 `users` (DB-012)

| Alan | Tip | Kural |
|---|---|---|
| `id` | UUID PK | |
| `email` | VARCHAR(254) NOT NULL | `UNIQUE (lower(email))` |
| `password_hash` | VARCHAR(255) NOT NULL | `DelegatingPasswordEncoder` formatı (`{bcrypt}...`) |
| `display_name` | VARCHAR(100) NOT NULL | |
| `role` | VARCHAR(16) NOT NULL | `CHECK (role IN ('CUSTOMER','ADMIN'))` |
| `enabled` | BOOLEAN NOT NULL DEFAULT true | |
| `created_at`, `updated_at` | TIMESTAMPTZ NOT NULL | |

- MVP'de müşteri kendi kendine kayıt olamaz. Demo hesapları seed mekanizmasıyla oluşturulur; seed migration'dan ayrıdır.
- Kullanıcılar fiziksel olarak silinmez; `enabled = false` yapılır.

### 3.15 Spring Session tabloları (DB-012)

- `spring_session` ve `spring_session_attributes` tabloları kullanılır.
- Şema, Spring Session JDBC'nin PostgreSQL betiğinden **kullanılan sürüme uygun olarak** Flyway migration'ına alınır.
- Spring Session'ın şemayı otomatik oluşturması (`initialize-schema`) kapatılır.
- Süresi dolan oturumlar Spring Session'ın kendi cleanup görevine bırakılır.

### 3.16 `payment_simulator.simulated_payments` (DB-013, ADR-008)

| Alan | Tip | Kural |
|---|---|---|
| `payment_attempt_id` | UUID PK | Çekirdek tabloya FK yoktur (ayrı sistem) |
| `status` | VARCHAR(16) NOT NULL | `CHECK (status IN ('PENDING','SUCCEEDED','FAILED','VOIDED'))` |
| `amount` | NUMERIC(12,2) NULL | Void tombstone'unda NULL |
| `currency` | CHAR(3) NULL | Void tombstone'unda NULL |
| `failure_code` | VARCHAR(64) NULL | Yalnızca `FAILED` |
| `authorize_calls` | INTEGER NOT NULL DEFAULT 0 | Bu ID için alınan `authorize` isteği sayısı; yalnızca gözlem/test içindir, kararı etkilemez (ADR-008 §5a). Tombstone'da 0 ile başlar |
| `created_at`, `updated_at` | TIMESTAMPTZ NOT NULL | |

- `authorize`: `INSERT ... ON CONFLICT (payment_attempt_id) DO UPDATE SET authorize_calls = simulated_payments.authorize_calls + 1 RETURNING *`. İlk insert'te `authorize_calls = 1`. Çakışma kolu durum ve tutar alanlarına dokunmaz.

**`payment_simulator.scenario_overrides`** (yalnızca test/demo):

| Alan | Tip | Kural |
|---|---|---|
| `payment_attempt_id` | UUID PK | |
| `outcome` | VARCHAR(16) NOT NULL | `SUCCEED`, `FAIL`, `HOLD` |
| `failure_code` | VARCHAR(64) NULL | |

Bu şemaya yalnızca simülatörün kendi bağlantı havuzu yazar. Atomik işlemlerin SQL'i `Architecture.md` §6.7'dedir.

**`V14` uygulama kararları (DB-013, 22.12.2026):**

- Şema migration içinde `CREATE SCHEMA IF NOT EXISTS payment_simulator` ile oluşturulur; `spring.flyway.schemas` listesine eklenmedi. Flyway bu listedeki şemaları yalnızca geçmiş tablosu olmayan veritabanında oluşturur; mevcut Compose veritabanında şema oluşmazdı. Flyway geçmiş tablosu `flashforge` şemasında kalır.
- `simulated_payments` kısıtları: `(amount IS NULL) = (currency IS NULL)`, `amount IS NOT NULL OR status = 'VOIDED'` (tombstone yalnızca `VOIDED`), `amount > 0`, para birimi biçimi, `(status = 'FAILED') = (failure_code IS NOT NULL)`, `authorize_calls >= 0`.
- `scenario_overrides` kısıtları: `outcome IN ('SUCCEED','FAIL','HOLD')`, `failure_code IS NULL OR outcome = 'FAIL'`. `FAIL` + `NULL` kod tasarımda serbest bırakıldığı için izinlidir; o durumda kaydedilecek kodu PAY-001 belirler. **PAY-001 kararı (22.12.2026, varsayım):** `FAIL` + `NULL` kodda `simulated_payments.failure_code = flashforge.payment.simulator.default-failure-code` (varsayılan `CARD_DECLINED`) yazılır; override yoksa ve varsayılan senaryo `FAIL` ise de aynı kod kullanılır.
- `updated_at` trigger'ı şemanın kendi `payment_simulator.set_updated_at()` fonksiyonunu kullanır; çekirdek şemaya FK veya ortak nesne bağımlılığı yoktur.

## 4. Index ve constraint'ler

| Index | Amaç |
|---|---|
| `products(sku)` UNIQUE | |
| `users(lower(email))` UNIQUE | Giriş |
| `campaign_products` PK `(campaign_id, product_id)` | |
| `reservations(expires_at) WHERE status = 'ACTIVE'` | Expiry taraması (T3) |
| `reservations(customer_id, created_at DESC)` | Müşteri rezervasyon listesi |
| `reservations(campaign_id)` | FK araması ve RESTRICT kontrolü (`V11`) |
| `reservation_items(reservation_id)` UNIQUE | MVP tek ürün |
| `reservation_items(product_id)` | FK araması ve RESTRICT kontrolü (`V11`) |
| `orders(order_number)` UNIQUE, `orders(reservation_id)` UNIQUE | |
| `orders(customer_id, created_at DESC)` | Müşteri sipariş listesi |
| `reservations(id, customer_id)` UNIQUE | `orders` sahiplik FK'sinin hedefi (`V12`) |
| `order_items(order_id)`, `order_items(product_id)` | FK aramaları ve RESTRICT kontrolleri (`V12`) |
| `payment_attempts(order_id, attempt_number)` UNIQUE | |
| `payment_attempts(next_reconcile_at) WHERE status = 'UNKNOWN'` | Mutabakat claim'i |
| `payment_attempts(reconcile_deadline_at) WHERE status = 'UNKNOWN'` | Overdue sorgusu ve metrik |
| `payment_attempts(authorization_started_at) WHERE status = 'PENDING' AND authorization_started_at IS NOT NULL` | Stale PENDING taraması (T6') |
| `payment_attempts(created_at) WHERE status = 'PENDING' AND authorization_started_at IS NULL` | Gönderilmemiş attempt metriği (`flashforge_payment_not_dispatched_oldest_age_seconds`) |
| `idempotency_records(scope, principal_id, idempotency_key)` UNIQUE | |
| `idempotency_records(expires_at)` | Cleanup |
| `outbox_events(next_attempt_at) WHERE status IN ('PENDING','RETRY_SCHEDULED')` | Outbox claim'i; `flashforge_outbox_oldest_pending_age_seconds` gauge'u (`min(next_attempt_at)`, OPS-002) |
| `outbox_events(locked_until) WHERE status = 'PROCESSING'` | Lease'i dolmuş kayıtların geri alınması (DB-011 sonrası claim planında kullanılmıyor; §4.1) |
| `outbox_events(next_attempt_at) WHERE status IN ('PENDING','RETRY_SCHEDULED','PROCESSING')` | Outbox claim'i, vade sırasıyla ilk uygun kayıtta durur (`V17`, DB-011, §4.1) |
| `outbox_events(aggregate_type, aggregate_id)` | Admin olay geçmişi |

- **FK silme politikası:** İş tablolarındaki tüm FK'ler `ON DELETE RESTRICT`'tir. Geçmiş kayıtlar silinmez. Tek istisna Spring Session'ın kendi şemasıdır: `spring_session_attributes`, oturumla birlikte silinir (`ON DELETE CASCADE`, `V4`).
- **Index tasarımının dayandığı kural:** Tarama sorguları `statement_timestamp()` kullanır. Bu fonksiyon volatile olmadığı için index koşulunda kullanılabilir. `clock_timestamp()` yalnızca kilitli tek satır kararlarında kullanılır.
- Index kararları DB-011'de `EXPLAIN (ANALYZE, BUFFERS)` ile doğrulandı (§4.1).
- **Admin listeleri (OPS-001, 23.12.2026):** `GET /admin/{inventory,reservations,orders,payments,events}` filtreleri (`status`, entity ID'leri, `created_at` aralığı) ve sıralamaları (`created_at`, `updated_at`, ...) için yeni index eklenmedi; mevcut index'ler (`customer_id, created_at DESC`, `outbox_events(aggregate_type, aggregate_id)`) bir kısmını karşılar. DB-011 ölçümü ve kararı §4.1'dedir; migration eklenmedi.

### 4.1 DB-011 — Kritik sorgu planları (24.12.2026)

**Ortam ve veri.** Geçici `postgres:18.7` container'ı; `V2`–`V16` Flyway sırasıyla uygulandı, sonra `V17`. Varsayılan PostgreSQL ayarları; veri yüklendikten sonra `VACUUM ANALYZE`. Dağılım "çoğu kayıt terminal, azı vadesi gelmiş" ilkesine göre kuruldu:

| Tablo | Satır | Dağılım |
|---|---|---|
| `reservations` / `reservation_items` | 200.000 / 200.000 | 2.000 `ACTIVE` (200'ü süresi dolmuş), 80.000 `EXPIRED`, 20.000 `RELEASED`, 1.000 `PAYMENT_PENDING`, 97.000 `CONFIRMED` |
| `orders` / `order_items` | 118.000 / 118.000 | |
| `payment_attempts` | 118.000 | 200 `UNKNOWN` (100'ü vadesi gelmiş ve overdue), 600 gönderilmiş `PENDING` (200'ü 5 dk'dan eski), 200 hiç gönderilmemiş `PENDING`, geri kalanı `SUCCEEDED`/`FAILED`/`VOIDED` |
| `idempotency_records` | 300.000 | Son ~24,2 saate yayılı; ~2.200'ünün saklama süresi dolmuş |
| `outbox_events` | 500.000 | 1.256 vadesi gelmiş `PENDING`/`RETRY_SCHEDULED`, 250 ileri tarihli `RETRY_SCHEDULED`, 50 `PROCESSING` (25'inin lease'i dolmuş), 500 `DEAD_LETTER`, geri kalanı `PROCESSED` |
| `customer_campaign_quotas` | 100.000 | |
| `users` / `products` / `campaigns` / `campaign_products` | 20.000 / 1.000 / 50 / 1.000 | |

Sorgular repository kodundaki SQL'in kendisidir (dokümandaki örnekler değil). Parametreler sabit değerle yazıldı; aşağıda "prepared statement" satırı JDBC'nin bağladığı parametrelerle aynı davranışı ayrıca doğrular.

**Sonuçlar:**

| Sorgu (kod) | Index | Plan düğümü ve koşul | Süre (execution) |
|---|---|---|---|
| Expiry taraması (`ReservationRepository.lockNextExpired`) | `ix_reservations_active_expires_at` | `Limit → LockRows → Index Scan`, `Index Cond: (expires_at <= statement_timestamp())`; exclusion listesi `Filter`'da | 0,10 ms, 5 buffer |
| T3 kapısı (`markExpired`) | `uq_reservations_id_customer`, `uq_reservation_items_reservation` | PK aramalı `Nested Loop`; `clock_timestamp()` yalnızca kilitli tek satırın `Filter`'ında | 1,0 ms |
| Mutabakat claim'i (`PaymentAttemptRepository.claimNextDue`) | `ix_payment_attempts_unknown_next_reconcile` | `Limit → LockRows → Index Scan`, `Index Cond: (next_reconcile_at <= statement_timestamp())`; lease koşulu `Filter`'da; dış `UPDATE` `pk_payment_attempts` | 0,38 ms |
| Stale PENDING taraması (`lockNextStalePending`, eşik 5 dk) | `ix_payment_attempts_stale_pending` | `Limit → LockRows → Index Scan`, `Index Cond: (authorization_started_at <= (statement_timestamp() - '00:05:00'))` | 0,04 ms |
| Outbox claim'i (`OutboxEventRepository.claimNext`) — **önce** | `ix_outbox_events_due` + `ix_outbox_events_leased` | `BitmapOr → Bitmap Heap Scan (1.281 satır) → Sort → LockRows → Limit` | 2,7 ms; 100.000 vadesi gelmiş olay birikiminde **81 ms** (`Sort Method: external merge`, diske taşma) |
| Outbox claim'i — **sonra** (`V17` + SQL'e `status IN (...)` koşulu) | `ix_outbox_events_claimable` | `Limit → LockRows → Index Scan` (vade sırasıyla, ilk uygun kayıtta durur), `Sort` yok | 0,38 ms; 100.000 birikimde **0,16 ms**; tek olay tipiyle 0,23 ms |
| Idempotency cleanup (`IdempotencyRecordRepository.deleteExpired`, batch 1.000) | `ix_idempotency_records_expires_at` | Aday seçimi `Index Scan`, `Index Cond: (expires_at < statement_timestamp())`; silme `Nested Loop` + `pk_idempotency_records` | 10 ms (1.000 satır) |
| Overdue özeti (`overdueSummary`) | `ix_payment_attempts_unknown_deadline` | `Index Only Scan`, `Index Cond: (reconcile_deadline_at < statement_timestamp())` | 0,05 ms |
| Outbox en eski vade gauge'u (`oldestDueAgeSeconds`) | `ix_outbox_events_due` | `Index Only Scan` + `Limit` (ilk giriş); `V17` sonrasında da aynı index | 0,04 ms |
| Gönderilmemiş attempt gauge'u (`oldestNotDispatchedAgeSeconds`) | `ix_payment_attempts_not_dispatched` | `Index Only Scan` + `Limit` | 0,03 ms |
| Kota upsert / release (`CustomerCampaignQuotaRepository`) | `pk_customer_campaign_quotas` | Upsert: `Conflict Arbiter Indexes: pk_customer_campaign_quotas`; release: `Index Scan`, üç kolon `Index Cond` | 0,4 / 0,06 ms |

**`statement_timestamp()` doğrulaması.** `pg_proc.provolatile`: `statement_timestamp` = `s` (STABLE), `now` = `s`, `clock_timestamp` = `v` (VOLATILE). Yukarıdaki bütün taramalarda karşılaştırma `Index Cond` olarak görünür; yani index yalnızca vadesi gelmiş aralığı okur. Karşı örnek: aynı expiry taraması `clock_timestamp()` ile yazıldığında koşul `Filter`'a düşer (index yalnızca sıralama için kullanılır, vadesi gelmiş kayıt yoksa bütün partial index okunur). Bu, §4'teki "tarama sorguları `statement_timestamp()` kullanır" kuralının gerekçesidir.

**Prepared statement (JDBC) davranışı.** Repository'ler `status`'ü parametre olarak bağlar (`status = :active`). Generic plan (`EXPLAIN (GENERIC_PLAN)`) partial index'i kullanamaz: `Seq Scan` + `Sort` (maliyet ~6.500). `plan_cache_mode = auto` (varsayılan) ile aynı prepared statement 8–11 kez çalıştırıldığında `pg_prepared_statements` dört sorgu için de `generic_plans = 0` gösterdi; custom plan her seferinde partial index'i kullandı, çünkü generic planın maliyeti custom planın yüzlerce katıdır. **Kural:** Uygulama veya veritabanı ayarında `plan_cache_mode = force_generic_plan` kullanılmamalıdır. Outbox claim'inde durumlar SQL içinde sabittir; generic plan da `ix_outbox_events_claimable`'ı kullanır.

**Karar 1 — `V17`: `ix_outbox_events_claimable`.** Claim koşulu iki dallı bir OR'dur (vadesi gelmiş `PENDING`/`RETRY_SCHEDULED` veya lease'i dolmuş `PROCESSING`). İki partial index her biri bir dalı kapsadığından tek index planı `BitmapOr` + bütün vadesi gelmiş olayların sıralanmasıydı: her claim tek olay aldığı için birikim N olayken boşaltma O(N²) iş yapar. Üç durumu kapsayan `(next_attempt_at)` partial index'i tek başına yetmedi: planner OR'dan `status IN ('PENDING','RETRY_SCHEDULED','PROCESSING')` öncülünü çıkaramıyor (index eklendiğinde de plan `BitmapOr` + `Sort` kaldı; `enable_bitmapscan = off` ile `Seq Scan`'e düştü). Bu yüzden claim SQL'ine sonucu değiştirmeyen `status IN ('PENDING','RETRY_SCHEDULED','PROCESSING') AND` koşulu eklendi; plan sıralı `Index Scan`'e döndü. Bedel: vadesi gelmiş olay hiç yokken claim bütün claimable girişleri (ileri tarihli retry'lar ve canlı `PROCESSING` kayıtlar) okur; ölçümde 1.550 girişte 3,0 ms (önceki plan 1,2 ms). Index boyutu ölçüm verisinde 56 kB; `PROCESSED` olaylar index'e girmez. `ix_outbox_events_due` gauge için kalır; `ix_outbox_events_leased` yeni planda kullanılmıyor, ancak üretimde `pg_stat_user_indexes.idx_scan` ile kullanılmadığı görülmeden kaldırılmaz.

**Karar 2 — diğer kritik sorgulara index eklenmedi.** Expiry, mutabakat claim'i, stale PENDING, cleanup, gauge'lar ve kota sorguları mevcut index'leri amaçlandığı gibi kullanıyor. Cleanup'ın dış `DELETE` tarafı maliyete göre seçilir: 30.000 satırlık tabloda planner `Hash Semi Join` + tablo taraması seçti (`CriticalQueryPlanIT` verisi), 300.000 satırda PK üzerinden `Nested Loop`. Küçük tabloda tarama ucuz olduğundan bu doğru bir maliyet kararıdır; aday seçimi her iki durumda da expiry index'indedir.

**Karar 3 — admin liste sıralamaları için index eklenmedi.** Varsayılan sıralı sayfalar (`created_at DESC, id`, limit 20) büyük tablolarda paralel `Seq Scan` + `top-N heapsort` ile okunur: `reservations` (join'li) 129 ms, `outbox_events` 131 ms, `orders` 20 ms, `payment_attempts` 29 ms, `inventory` 0,5 ms. Aynı istekteki `count(*)` index'ten bağımsız olarak tabloyu tarar (`reservations` 68 ms, `outbox_events` 29 ms); sıralama index'i yalnızca sayfa sorgusunu hızlandırırdı. Bu tablolar her durum geçişinde HOT olmayan update alır (durum kolonu partial index koşulunda), yani her yeni tam index her geçişte yazılır. Admin listeleri düşük frekanslı operatör ekranlarıdır; bu yazma maliyeti şimdilik gerekçelendirilemedi. Filtreli listeler mevcut index'leri kullanır: `status = 'ACTIVE'` 5,6 ms, `status = 'UNKNOWN'` ve overdue 0,2 ms (partial index'ler), olay geçmişi `aggregate` filtresi `ix_outbox_events_aggregate` ile 0,05 ms. `status = 'DEAD_LETTER'` filtresi `Seq Scan` (23 ms, 500.000 olay). Yeniden değerlendirme koşulu: `outbox_events` için saklama/arşiv kararı (şu an olaylar silinmez ve tablo sınırsız büyür) veya admin liste yanıt süresinin ölçülmüş bir hedefi aşması. O zamanki adaylar `outbox_events(created_at) WHERE status = 'DEAD_LETTER'` ve `(created_at DESC, id)` index'leridir.

**Karar 4 — index'siz FK'ler.** Katalogdan çıkarılan 18 FK'nin 13'ünde FK kolonlarıyla başlayan bir index var (`fk_orders_reservation` için `uq_orders_reservation (reservation_id)` yeterli). Kalan beşine index eklenmedi:

| FK | Gerekçe |
|---|---|
| `customer_campaign_quotas.product_id`, `.customer_id` | Ürün ve kullanıcı satırları silinmez (ürün `ARCHIVED`, kullanıcı `enabled = false`); kod tabanında bu tablolara `DELETE` yok, yani `RESTRICT` kontrolü hiç çalışmaz. Kota yalnızca tam PK ile okunur ve yazılır |
| `campaign_products.product_id` | Tek sorgu `CampaignOfferRepository.highestSalePriceInOpenCampaigns` (Admin ürün fiyatı güncellemesi): 1.000 satırda `Seq Scan` 0,5 ms. Tablo kampanya × ürün kadar küçüktür; ~10.000 satırı aşarsa yeniden değerlendirilir |
| `idempotency_records.principal_id` | Unique index `(scope, principal_id, idempotency_key)` ile başlamaz; ancak yalnızca `principal_id` ile okuyan sorgu yok ve kullanıcı silinmez |
| `audit_logs.actor_user_id` | Tablo yalnızca insert alır; okuyan sorgu yok, kullanıcı silinmez |

**Production rollout notu.** Flyway her migration'ı bir transaction içinde çalıştırır; `CREATE INDEX CONCURRENTLY` transaction içinde çalışmaz, bu yüzden `V17` düz `CREATE INDEX`'tir. Build süresince `outbox_events`'e yazma bekler (500.000 satırda ~0,1 s). Migration bağlantısı HTTP havuzunun oturum ayarlarını taşır (`lock_timeout = 2s`, `statement_timeout = 5s`): kilit alınamazsa migration hızlı başarısız olur ve yazanları kuyrukta bekletmez. Büyük bir production tablosunda index, `executeInTransaction=false` ile ayrı bir migration'da `CREATE INDEX CONCURRENTLY` olarak ve daha uzun bir `statement_timeout` ile oluşturulmalıdır; yarım kalan concurrent build `INVALID` index bırakır ve `DROP INDEX CONCURRENTLY` ile temizlenip yeniden denenir. Geri alma: `DROP INDEX ix_outbox_events_claimable;` veri kaybı olmadan geri alınabilir; claim SQL'indeki ek koşul index olmadan da doğrudur.

**Regresyon testi.** `CriticalQueryPlanIT` (10 test): ilgili tabloları 20.000–50.000 satırla doldurur, `ANALYZE` çalıştırır ve repository SQL'ini aynı parametre bağlamasıyla `EXPLAIN (FORMAT JSON)` ile okur. Index adını, sıralı claim'lerde `Sort` olmadığını ve büyük tabloda `Seq Scan` olmadığını doğrular; süreye bakmaz. Outbox claim'i 20.000 vadesi gelmiş olay birikimiyle ayrıca test edilir.

## 5. Transaction senaryoları (veritabanı açısından)

Tam liste ve kilit sırası `Architecture.md` §6.0 ve §8'dedir.

**T1 — Rezervasyon oluşturma:**

1. Idempotency claim yapılır. `0` satır dönerse mevcut kayıt okunur; replay edilir veya `409` döner.
2. Kampanya ve ürün koşulu okunur (kilit alınmaz).
3. (CAM-003) Kota upsert edilir.
4. Inventory koşullu UPDATE edilir.
5. Reservation (`expires_at = clock_timestamp() + ttl`) ve item eklenir.
6. Outbox kaydı eklenir.
7. Idempotency kaydı tamamlanır ve commit edilir.

**T2 — Sipariş oluşturma:**

1. Idempotency claim yapılır.
2. `SELECT ... FOR UPDATE` (sahiplik koşuluyla).
3. `UPDATE ... WHERE status = 'ACTIVE' AND expires_at > clock_timestamp()`.
4. Order, item ve attempt (`PENDING`) eklenir.
5. Outbox kaydı eklenir.
6. Idempotency kaydı tamamlanır ve commit edilir.

**T3 / T5 / T7 — Serbest bırakma:**

1. Kapı geçişi yapılır.
2. Kapı `1` satır etkilediyse kota (CAM-003) ve `reserved_quantity` azaltılır.
3. Outbox kaydı eklenir ve commit edilir.

**T4 — Satış:**

1. Attempt kapısı.
2. Order ve reservation `CONFIRMED` yapılır; ikisinin de `1` satır etkilemesi zorunludur.
3. `on_hand_quantity` ve `reserved_quantity` azaltılır.
4. Outbox kaydı eklenir ve commit edilir.

**Belirsiz sonuç:** Belirsiz bir ödeme sonucu `UNKNOWN` olarak saklanır. Rezervasyon; kesin bir sonuç, simülatörün `VOIDED` cevabı veya `ALREADY_*` cevabı gelmeden serbest bırakılmaz (ADR-006).

## 6. Açık veritabanı kararları

| Konu | Öneri | Durum |
|---|---|---|
| Kimlik modeli | `users` tablosu + Spring Session JDBC (ADR-012) | ACCEPTED |
| Rezervasyon TTL | 10 dk (aralık 1–30) | ACCEPTED (21.12.2026) |
| Idempotency saklama süresi | 24 saat (ADR-007) | ACCEPTED |
| Deferred constraint trigger | Commit anında yanıt alanı denetimi | ACCEPTED (ADR-007); DB-008 testiyle doğrulanacak |
| Çok depolu stok | MVP'de tek bakiye | DEFERRED |
| Outbox payload şeması evrimi | `schema_version` + geriye uyumlu alan ekleme | PROPOSED |
| Audit log saklama süresi | Belirlenmedi | TBD |
| Kampanya fiyatı | `0 < sale_price <= unit_price` (§3.3) | ACCEPTED (21.12.2026) |

## 7. Migration sırası ve kuralları

| Sıra | Migration içeriği | Görev |
|---|---|---|
| 1 | `users`, Spring Session tabloları | DB-012 |
| 2 | `products`, `campaigns`, `campaign_products` | DB-003 |
| 3 | `inventory` | DB-004 |
| 4 | `reservations`, `reservation_items` | DB-005 |
| 5 | `orders`, `order_items` | DB-006 |
| 6 | `payment_attempts` | DB-007 |
| 7 | `idempotency_records` + deferred constraint trigger | DB-008 |
| 8 | `outbox_events` | DB-009 |
| 9 | `audit_logs` | DB-010 |
| 10 | `payment_simulator` şeması | DB-013 |
| 11 | DB-011 sonucunda eklenen veya değiştirilen index'ler | DB-011 |
| 12 | `customer_campaign_quotas` | CAM-003 |

**Kurallar:**

- Sıra, FK bağımlılıklarını izler. Görev bağımlılıkları `ProjectToDoList.md` ile aynıdır.
- Tablodaki sıra, migration'ların mantıksal bağımlılık sırasıdır; Flyway sürüm numarası değildir. Sürüm numaraları önceden ayrılmaz: her yeni migration, o tarihte depodaki en yüksek sürümün devamı olan numarayı alır (`ProjectRules.md` §4). `outOfOrder` kapalıdır.
- Sonraki şema değişiklikleri yeni Flyway migration'larıyla yapılır; uygulanmış migration düzenlenmez.
- Migration'lar temiz bir PostgreSQL container'ında baştan sona test edilir.
- Seed/demo verisi (demo kullanıcıları dahil) migration'dan ayrı bir mekanizmayla yüklenir.
- Büyük tablo değişiklikleri ve kilit etkileri ayrıca değerlendirilir.

### 7.1 Uygulama durumu (24.12.2026)

| Flyway dosyası | İçerik | Durum |
|---|---|---|
| `V2__create_catalog_and_campaign_tables.sql` | `products`, `campaigns`, `campaign_products` | Uygulandı |
| `V3__create_inventory_table.sql` | `inventory` | Uygulandı |
| `V4__create_users_and_session_tables.sql` | `users`, `spring_session`, `spring_session_attributes` (Spring Session JDBC 4.2.0) | Testcontainers'ta doğrulandı |
| `V5__create_idempotency_records.sql` | `idempotency_records` + trigger | Testcontainers'ta doğrulandı |
| `V6__create_outbox_events.sql` | `outbox_events` | Testcontainers'ta doğrulandı |
| `V7__create_audit_logs.sql` | `audit_logs` | Testcontainers'ta doğrulandı |
| `V8__set_products_updated_at.sql` | `products.updated_at`'i DB saatiyle güncelleyen trigger (JPA bu kolonu yazmaz) | Testcontainers'ta doğrulandı |
| `V9__set_campaigns_updated_at.sql` | `campaigns.updated_at`'i DB saatiyle güncelleyen trigger (V8'deki `set_updated_at()` fonksiyonunu kullanır) | Testcontainers'ta doğrulandı |
| `V10__require_positive_sale_price.sql` | `campaign_products.sale_price` kısıtını `>= 0`'dan `> 0`'a çevirir (`ck_campaign_products_sale_price_positive`) | Testcontainers'ta doğrulandı |
| `V11__create_reservations.sql` | `reservations`, `reservation_items`; `updated_at` trigger'ı (V8 fonksiyonu) | Testcontainers'ta doğrulandı |
| `V12__create_orders.sql` | `orders`, `order_items`; `reservations`'a `uq_reservations_id_customer` (sahiplik FK'sinin hedefi); `updated_at` trigger'ı | Testcontainers'ta doğrulandı |
| `V13__create_payment_attempts.sql` | `payment_attempts`; dört partial index (mutabakat claim'i, overdue, T6', gönderilmemiş attempt); `updated_at` trigger'ı | Testcontainers'ta doğrulandı |
| `V14__create_payment_simulator_schema.sql` | `payment_simulator` şeması, `simulated_payments`, `scenario_overrides`; şemanın kendi `set_updated_at()` fonksiyonu | Testcontainers'ta doğrulandı |
| `V15__create_order_number_sequence.sql` | `order_number_seq` (`orders.order_number`'ın sayısal kısmı, §3.7; ORD-001) | Testcontainers'ta doğrulandı |
| `V16__create_customer_campaign_quotas.sql` | `customer_campaign_quotas` (§3.13; `ck_customer_campaign_quotas_held_quantity_non_negative`, üç FK `RESTRICT`); mevcut tutan rezervasyonlardan ilk doldurma (CAM-003) | Testcontainers'ta doğrulandı |
| `V17__add_outbox_claimable_index.sql` | `ix_outbox_events_claimable` (`outbox_events(next_attempt_at) WHERE status IN ('PENDING','RETRY_SCHEDULED','PROCESSING')`), outbox claim'i için (§4.1, DB-011) | Testcontainers'ta ve 500.000 olaylık geçici container'da doğrulandı |

**Demo seed (DB-012):** `demo` profili açıksa uygulama açılışta `customer@flashforge.local` ve `admin@flashforge.local` hesaplarını oluşturur. Parolalar `FLASHFORGE_DEMO_CUSTOMER_PASSWORD` ve `FLASHFORGE_DEMO_ADMIN_PASSWORD` değişkenlerinden okunur; var olan hesap değiştirilmez.

Testcontainers ve Docker Compose üzerindeki PostgreSQL 18.7'de doğrulandı.

- **Şema adı.** Tablolar `flashforge` şemasındadır. Flyway şemayı kendisi oluşturur (`spring.flyway.schemas`, `default-schema`). Uygulama bağlantıları da bu şemayı kullanır (Hikari `schema`).
- **Kısıt adları.** İsimlendirme `pk_`, `fk_`, `uq_`, `ck_`, `ix_` önekleriyle yapıldı; integration testler hataları kısıt adıyla doğrular.
- **Tasarıma eklenen tek kural.** Para birimi kolonu `currency ~ '^[A-Z]{3}$'` kontrolünü taşır (`ck_products_currency_iso4217`). Bu kural, §3.1'deki "ISO 4217" notunun biçim kısmını uygular. Geçerli kod listesi uygulama katmanında denetlenir.
- **Sürüm numaraları.** `V1` kullanılmadı ve ayrılmış değildir. DB-012'nin `users` ve Spring Session migration'ı `V4` veya o tarihte sıradaki en yüksek sürüm olacaktır. Bunun için mevcut veritabanlarının sıfırlanması gerekmez. `V2` dosyasının başındaki "Version 1 is reserved" yorumu geçersizdir; uygulanmış migration değiştirilmediği için (checksum) yerinde bırakıldı.
