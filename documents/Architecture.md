# FlashForge — System Architecture

**Doküman durumu:** Uygulanan mimari (28.12.2026'da kodla karşılaştırıldı)
**Sürüm:** 0.5
**Son güncelleme:** 28.12.2026 (DOC-002: modül listesi, paketler, sınıf, ayar ve metrik adları kodla karşılaştırıldı); 21.12.2026 (v0.4: PENDING kurtarma aşamaları, `authorization_started_at`, deadline öncesi `NOT_FOUND` → aynı ID ile `authorize`, tek kayıt lease modeli)

> **Karar durumu:** ADR-006–ADR-012 21.12.2026 tarihinde kullanıcı tarafından onaylandı (**ACCEPTED**). §14'teki değerler de 21.12.2026'da onaylandı (PL-004). §13 alarm eşikleri **PROPOSED** olarak kalır.

## 1. Mimari hedefler

- Sınırlı stok üzerinde eşzamanlı rezervasyonlarda veri tutarlılığı.
- Sipariş, rezervasyon ve ödeme durumlarının açık yaşam döngüsü.
- Idempotent komut işleme.
- İş verisi ile olay kaydı arasında atomik ilişki.
- Worker hatalarında kurtarılabilir asenkron işlem.
- İlk sürümde anlaşılabilir ve test edilebilir tek deployable backend.
- Ölçülebilir performans ve gözlemlenebilir hata akışları.

## 2. Mimari karar

**Modular Monolith** kullanılacaktır (ADR-002).

- Backend tek bir Spring Boot uygulaması olarak derlenir ve dağıtılır.
- Modüller paket ve sorumluluk sınırlarıyla birbirinden ayrılır.
- Bu yaklaşım, mikroservislerin getirdiği ağ, dağıtık transaction, service discovery ve işletim karmaşıklığını ilk sürümde eklemeden domain ve veri tutarlılığı problemlerine odaklanmayı sağlar.
- Modüler tasarım, ileride bağımsız servis ayırmayı imkânsız kılmayacak şekilde uygulanır. Ancak erken aşamada servis ayırmak hedef değildir.

## 3. Üst seviye sistem görünümü

```mermaid
flowchart TD
    Customer[Storefront] --> FE[React Frontend]
    Admin[Admin Dashboard] --> FE
    FE -->|same-origin, session cookie + CSRF| API[Spring Boot REST API]
    API --> APP[Application Use Cases]
    APP --> MOD[Domain Modules]
    MOD -->|HTTP pool| DB[(PostgreSQL - flashforge schema)]
    WORKER[Background Workers - ayrı scheduler + worker pool] --> DB
    WORKER -->|PaymentGateway, timeout 3 sn| SIM[Payment Simulator]
    SIM -->|simulator pool| SIMDB[(PostgreSQL - payment_simulator schema)]
    API --> OBS[Metrics / Logs / Traces]
    WORKER --> OBS
```

## 4. Backend modülleri

| Modül | Sorumluluk | Örnek use case |
|---|---|---|
| Catalog | Ürün bilgisi ve ürün durumu | Ürün oluşturma ve görüntüleme |
| Campaign | Kampanya zaman aralığı, kampanya fiyatı, müşteri limiti | Aktif kampanyayı görüntüleme |
| Inventory | Satılabilir stok ve ayrılmış stok | Stok görüntüleme, düzeltme |
| Reservation | Geçici stok ayırma, onaylama ve serbest bırakma | Rezervasyon başlatma, süresinin dolması |
| Order | Sipariş ve sipariş kalemlerinin yaşam döngüsü | Sipariş oluşturma ve görüntüleme |
| Payment | Ödeme denemesi, mutabakat, `PaymentGateway` arayüzü | Ödeme başlatma, mutabakat |
| Outbox | Aynı transaction'da olay kaydı ve olay yaşam döngüsü | Olayı işleme kuyruğuna alma |
| Identity / Access | Kullanıcı kayıtları, oturum, principal, sahiplik ve rol kontrolü (ADR-012) | Giriş yapma, Admin yetkilendirme |
| Operations | Audit log (`AuditLog` arayüzü) ve operasyon özeti. Yönetim listeleri ve overdue işlemleri kendi modüllerindedir (aşağıda) | Admin işleminin audit kaydını yazma |

- **Admin liste sorgularının yeri (OPS-001, 23.12.2026):** Operations modülü "yönetim sorguları"nın sahibidir, ama listeler başka modüllerin tablolarını okur. Modül sınırını korumak için (`ProjectRules.md` §2) her liste kendi tablolarının modülündedir: `inventory`, `reservation`, `order`, `payment` ve `outbox` modüllerinin `api` paketlerinde `Admin*Controller`, `application` paketlerinde `*Queries`, `infrastructure` paketlerinde `*ListRepository`. Ortak sayfalama, allowlist ve SQL parçası kuralları `shared.query`'dedir. Stok listesi ürün adını catalog modülünün `ProductCatalog.labels` arayüzünden alır. Operations modülü audit log'u tutmaya devam eder; overdue işlemleri (OPS-005) oraya eklenecektir.
- **Overdue işlemlerinin yeri (OPS-005, 23.12.2026):** Yukarıdaki "oraya eklenecektir" notu uygulanmadı; aynı modül sınırı ilkesi seçildi. Manuel mutabakat `payment_attempts`'a yazar ve `PaymentReconciler`'ın claim/işleme yolunu kullanır; overdue listesi ve gauge'ları aynı tabloyu okur. Bu yüzden `payment` modülündedir: `payment.api.AdminPaymentController` (`POST .../reconcile`), `payment.application.ManualReconciliation`, `payment.application.PaymentGauges`. Audit kaydı operations modülünün `AuditLog` arayüzüyle yazılır (OUT-005 ve INV-003 ile aynı).
- **Operasyon özetinin yeri (28.12.2026):** `GET /admin/operations/summary` operations modülündedir, ama başka modülün tablosunu okumaz. Operations `StatusCounts` ve `OverduePayments` arayüzlerini tanımlar; her modül kendi tablosunu sayan uygulamayı verir. Diğer modüller audit log için zaten operations'a bağımlıdır; ters yönde bir çağrı modül döngüsü oluştururdu.

**Payment simulator** (`paymentsimulator`) bir domain modülü değildir. Harici bir ödeme sağlayıcısının test amaçlı karşılığıdır (ADR-008):

- Kendi şemasını ve bağlantı havuzunu kullanır.
- Çekirdek modüller simülatöre yalnızca `PaymentGateway` arayüzü üzerinden erişir.

## 5. Katmanlar ve bağımlılık kuralları

```text
backend/src/main/java/.../flashforge/
├── catalog/        (api, application, domain, infrastructure)
├── campaign/
├── inventory/
├── reservation/
├── order/
├── payment/
├── outbox/
├── identity/
├── operations/
├── paymentsimulator/   (test double; çekirdeğe yalnızca PaymentGateway ile bağlı)
└── shared/
```

- `api`: REST controller'lar ve API DTO'ları.
- `application`: Use case'ler, transaction sınırları ve orchestration.
- `domain`: İş kuralları, değer nesneleri ve durum geçişleri.
- `infrastructure`: JDBC/JPA repository implementasyonları ve dış adapter'lar. JPA ile JDBC arasındaki sınır §9.3'tedir.
- Bir modülün infrastructure ayrıntıları başka modüllere sızdırılmaz.
- `shared` yalnızca gerçekten ortak ve kararlı kavramları içerir (`@CommandTransaction`, `IdempotentCommandExecutor`, `TransientDbRetryExecutor` vb.).

## 6. Temel işlem akışları

### 6.0 Birleşik durum makinesi

Bu tablo `reservations`, `orders` ve `payment_attempts` durumlarının **tek yetkili kaynağıdır** (ADR-006).

**Okuma kuralları:**

- Tablodaki her satır **tek bir DB transaction'ıdır**. Satırdaki varlık durumları, stok bakiyesi, kota ve Outbox kaydı birlikte commit veya rollback edilir.
- `q` = rezervasyondaki ürün miktarı.
- `DB saati` = PostgreSQL sunucu saati (ADR-009). Kilitlenmiş bir satır üzerindeki kararlar `clock_timestamp()` ile, tarama ve claim sorguları `statement_timestamp()` ile verilir.

| # | Tetikleyici | Koşul (guard) | Reservation | Order | Payment attempt | Inventory / kota | Outbox |
|---|---|---|---|---|---|---|---|
| T1 | `POST /reservations` | Kampanya rezervasyona açık (§6.11), ürün kampanyada ve `ACTIVE`, `1 ≤ q ≤ max-quantity`, `available ≥ q`, (CAM-003) kota yeterli | — → `ACTIVE` | — | — | `reserved += q`; kota `+= q` | `ReservationCreated` |
| T2 | `POST /orders` | Rezervasyon principal'a ait; kilit alındıktan sonra `status = 'ACTIVE' AND expires_at > clock_timestamp()` | `ACTIVE` → `PAYMENT_PENDING` | — → `PENDING_PAYMENT` | — → `PENDING` | — | `OrderCreated` |
| T3 | Expiry worker | `ACTIVE` ve `expires_at <= DB saati` | `ACTIVE` → `EXPIRED` | — | — | `reserved -= q`; kota `-= q` | `ReservationExpired` |
| T4 | Kesin `SUCCEEDED` (handler, mutabakat veya void cevabı `ALREADY_SUCCEEDED`) | Attempt ∈ {`PENDING`, `UNKNOWN`} | `PAYMENT_PENDING` → `CONFIRMED` | `PENDING_PAYMENT` → `CONFIRMED` | → `SUCCEEDED` | `on_hand -= q`, `reserved -= q`; kota değişmez | `PaymentSucceeded` |
| T5 | Kesin `FAILED` (handler, mutabakat veya void cevabı `ALREADY_FAILED`) | Attempt ∈ {`PENDING`, `UNKNOWN`} | `PAYMENT_PENDING` → `RELEASED` | `PENDING_PAYMENT` → `PAYMENT_FAILED` | → `FAILED` | `reserved -= q`; kota `-= q` | `PaymentFailed` |
| T6 | Handler: `authorize` timeout, cevap kaybı veya `PENDING` cevabı | Attempt `PENDING` | değişmez | değişmez | `PENDING` → `UNKNOWN`; `reconcile_deadline_at = clock + 15 dk`; `next_reconcile_at = clock + jitter(30 sn)` | — | `PaymentOutcomeUnknown` (`reason = AUTHORIZE_TIMEOUT`) |
| T6' | Stale PENDING recovery worker | Attempt `PENDING` **ve `authorization_started_at IS NOT NULL`** ve `authorization_started_at <= DB saati − 5 dk` (gönderilmemiş attempt'lere dokunulmaz, §6.5) | değişmez | değişmez | `PENDING` → `UNKNOWN`; `reconcile_deadline_at = clock + 15 dk`; `next_reconcile_at = clock` | — | `PaymentOutcomeUnknown` (`reason = STALE_PENDING`) |
| T7 | Simülatörden `VOIDED` cevabı (void veya geç gelen authorize) | Attempt ∈ {`PENDING`, `UNKNOWN`} | `PAYMENT_PENDING` → `RELEASED` | `PENDING_PAYMENT` → `PAYMENT_FAILED` | → `VOIDED` | `reserved -= q`; kota `-= q` | `PaymentVoided` |
| R1 | Mutabakatta kesin sonuç yok (durum geçişi değildir) | Attempt `UNKNOWN` ve `locked_by = :leaseToken` | — | — | `reconcile_attempts += 1`, `next_reconcile_at` yeniden hesaplanır (§6.6), lease bırakılır | — | — |
| D0 | Handler gönderim kaydı (durum geçişi değildir; §6.3) | Attempt `PENDING` ve outbox lease'i geçerli | — | — | `authorization_started_at = COALESCE(authorization_started_at, clock)`, `authorize_request_count += 1` | — | Olayın lease'i yenilenir |

**Terminal durumlar:**

- Reservation: `CONFIRMED`, `EXPIRED`, `RELEASED`.
- Order: `CONFIRMED`, `PAYMENT_FAILED`.
- Payment attempt: `SUCCEEDED`, `FAILED`, `VOIDED`.

**`FAILED` ile `VOIDED` arasındaki fark:**

- `FAILED`: Simülatör yetkilendirmeyi reddetti.
- `VOIDED`: FlashForge yetkilendirmeyi iptal etti ve simülatör bunu onayladı. Para çekilmemiştir.

Müşteri açısından iki durumun sonucu aynıdır: sipariş `PAYMENT_FAILED` olur.

Tabloda olmayan hiçbir geçiş geçerli değildir. Kalıcı bir `MANUAL_REVIEW` durumu yoktur; "overdue" durumu sorguyla türetilir (§6.10).

**Varlıklar arası invariant'lar** (her commit sonunda geçerlidir):

1. Reservation `PAYMENT_PENDING` ⇔ Order `PENDING_PAYMENT` ⇔ Attempt ∈ {`PENDING`, `UNKNOWN`}.
2. Reservation `CONFIRMED` ⇔ Order `CONFIRMED` ⇔ Attempt `SUCCEEDED`.
3. Reservation `RELEASED` ⇔ Order `PAYMENT_FAILED` ⇔ Attempt ∈ {`FAILED`, `VOIDED`}.
4. Reservation `ACTIVE` veya `EXPIRED` ise bağlı bir order yoktur.
5. Her ürün için `inventory.reserved_quantity` = durumu {`ACTIVE`, `PAYMENT_PENDING`} olan rezervasyonların `q` toplamıdır.
6. (CAM-003) `customer_campaign_quotas.held_quantity` = ilgili müşterinin {`ACTIVE`, `PAYMENT_PENDING`, `CONFIRMED`} rezervasyonlarının `q` toplamıdır.

**Uygulama kuralları:**

1. Her geçiş koşullu bir UPDATE'tir: `WHERE id = :id AND status IN (<kaynak durumlar>)`.
2. Etkilenen satır `0` ise geçiş uygulanmaz; stok, kota ve Outbox'a hiçbir şey yazılmaz.
   - Komut endpoint'lerinde bu durum `409` döndürür.
   - Worker ve handler'larda no-op sayılır.
3. Transaction'ın ilk koşullu UPDATE'i (kapı) `1` satır etkilediyse, diğer varlıkların güncellemeleri de `1` satır etkilemek zorundadır. Aksi hâlde invariant ihlali vardır: exception fırlatılır ve rollback yapılır.
4. MVP'de her siparişin tek ödeme denemesi vardır (`attempt_number = 1`). `PAYMENT_FAILED` sonrasında müşteri yeni bir rezervasyon oluşturur. Aynı attempt için yapılan her `authorize` isteği (ilk gönderim, outbox yeniden teslimi, mutabakattaki yeniden gönderim) **aynı `paymentAttemptId`, tutar ve para birimini** taşır; yeni bir attempt ID'si hiçbir zaman üretilmez.
4a. `status = 'UNKNOWN'` veya terminal bir attempt'te `authorization_started_at` doludur (DB `CHECK`, `DatabaseDesign.md` §3.9). Hiç gönderilmemiş bir attempt yalnızca `PENDING` olabilir.
5. Refund ve sipariş iptali MVP kapsamı dışındadır.

### 6.1 Rezervasyon oluşturma (T1)

```mermaid
sequenceDiagram
    participant C as Customer
    participant API as Reservation API
    participant APP as Reservation Use Case
    participant DB as PostgreSQL
    C->>API: POST /reservations + Idempotency-Key (session + CSRF)
    API->>APP: Validate (quantity 1..5, integer) and execute
    APP->>DB: BEGIN (READ COMMITTED)
    APP->>DB: INSERT idempotency record ON CONFLICT DO NOTHING
    APP->>DB: Read campaign/product guard (no lock)
    APP->>DB: (CAM-003) conditional quota upsert
    APP->>DB: Conditional inventory update (single product)
    APP->>DB: Insert reservation (expires_at = clock_timestamp() + ttl) and item
    APP->>DB: Insert ReservationCreated outbox
    APP->>DB: Complete idempotency record (status + body)
    APP->>DB: COMMIT
    API-->>C: 201 Created + Location + reservation
```

- **Tek ürün kuralı:** MVP'de bir rezervasyon tam olarak bir ürün içerir. Transaction yalnızca tek bir `inventory` satırını kilitler.
- **Miktar:** JSON integer, `1 ≤ quantity ≤ flashforge.reservation.max-quantity` (varsayılan 5). Bu sınır müşteri limitinden (CAM-003) bağımsızdır; iki kural da ayrı ayrı uygulanır.
- **Kampanya koşulu kilitsizdir.** Kampanya satırı kilitlenmez. Kampanya, T1 sırasında sona ererse (admin ile erken bitirme veya `ends_at` geçmesi), o andaki T1 rezervasyonu tamamlayabilir. Bu sınır toleransı bilinçli olarak kabul edilmiştir; stok invariant'ını etkilemez.
- **Fiyat snapshot'ı:** Geçerli kampanya `sale_price` değeri ve ürünün para birimi `reservation_items`'a yazılır. Sonraki fiyat değişiklikleri mevcut rezervasyonu etkilemez.
- **Hata durumu:** Bir iş hatası (`CAMPAIGN_NOT_FOUND`, `PRODUCT_NOT_FOUND`, `CAMPAIGN_NOT_ACTIVE`, `PRODUCT_NOT_IN_CAMPAIGN`, `INSUFFICIENT_STOCK`, `CUSTOMER_LIMIT_EXCEEDED`; sıra: `ApiSpecification.md` §4.5) bir `RuntimeException`'dır. Transaction'ı tamamen geri alır ve idempotency kaydı bırakmaz (ADR-007, ADR-011).

### 6.2 Sipariş oluşturma (T2)

Tek transaction'da şu adımlar yapılır (ADR-009):

1. Idempotency kaydı claim edilir (ADR-007).
2. Rezervasyon satırı **kilitlenir ve sahipliği doğrulanır**:
   ```sql
   SELECT status, expires_at FROM reservations
   WHERE id = :reservationId AND customer_id = :principalId
   FOR UPDATE;
   ```
   Satır yoksa (hiç yoksa veya başka bir müşteriye aitse) `404 RESERVATION_NOT_FOUND` döner.
3. Kilit alındıktan sonra koşullu geçiş yapılır. Satır artık bu transaction'da kilitli olduğu için bu ifade beklemez ve `clock_timestamp()` güncel zamanı verir:
   ```sql
   UPDATE reservations
   SET status = 'PAYMENT_PENDING', updated_at = clock_timestamp()
   WHERE id = :reservationId
     AND status = 'ACTIVE'
     AND expires_at > clock_timestamp();
   ```
   Etkilenen satır `0` ise:
   - 2. adımda okunan durum `ACTIVE` değilse → `409 RESERVATION_NOT_ACTIVE`;
   - aksi hâlde → `409 RESERVATION_EXPIRED`.
   Her iki durumda da rollback yapılır.
4. `orders` (`PENDING_PAYMENT`, `customer_id = :principalId`), `order_items` ve `payment_attempts` (`PENDING`, `attempt_number = 1`, `correlation_id`) kayıtları eklenir. `orders.reservation_id UNIQUE` kısıtı ikinci bir güvencedir.
5. `OrderCreated` Outbox kaydı eklenir.
6. Idempotency kaydı tamamlanır ve commit edilir. Yanıt: `201 Created` + `Location: /api/v1/orders/{id}`.

**Neden önce kilit alınıyor?**

- Zaman değeri (`:now` veya `now()`) kilit beklemesinden **önce** okunursa, rezervasyonun süresi beklerken dolmuş olsa bile geçiş başarılı olur.
- WHERE içindeki `clock_timestamp()` da tek başına yeterli değildir. Kilidi tutan transaction satırı değiştirmeden bırakırsa PostgreSQL koşulu yeniden değerlendirmez.
- Bu nedenle karar, kilit **alındıktan sonra** ayrı bir ifadede verilir.
- Bu davranış deterministik bir testle doğrulanır (`TestingStrategy.md` §3.4, test L-07).

**Expiry ile yarış:**

- Expiry worker yalnızca `ACTIVE` rezervasyonları işler ve satırları `SKIP LOCKED` ile alır.
- T2 kilidi tutarken worker o satırı atlar.
- T2 commit ettikten sonra rezervasyon `PAYMENT_PENDING` olur; worker'ın koşullu UPDATE'i `0` satır etkiler.
- Worker kilidi önce aldıysa, T2'nin `FOR UPDATE` ifadesi bekler, ardından güncel durumu (`EXPIRED`) görür ve `409 RESERVATION_NOT_ACTIVE` döner.

**Uygulama (ORD-001, ORD-002; varsayımlar 22.12.2026, belge bu noktaları tanımlamıyordu):**

- **Modüller.** `order.application.OrderCreation` use case'tir ve `IdempotentCommandExecutor` (kapsam `CREATE_ORDER`) içinde çalışır. Rezervasyon kısmı (2. ve 3. adım) `reservation.application.ReservationTransitions.startPayment`'tadır. Ödeme denemesi, bu görevle açılan `payment` modülünün `payment.application.PaymentAttempts.createPending` metoduyla yazılır; `payment_attempts`'e başka modül yazmaz. Rezervasyon, deneme ve Outbox yazımları `Propagation.MANDATORY` ile çağıranın transaction'ına katılır; transaction yoksa hata verir.
- **2. adım** yalnızca `status`'u okur: `SELECT status FROM reservations WHERE id = :id AND customer_id = :principalId FOR UPDATE`. Süre kararı 3. adımdaki koşullu UPDATE'tedir (`status IN ('ACTIVE') AND expires_at > clock_timestamp()`). UPDATE `reservation_items` ile join yapar ve ürün, miktar ve fiyat snapshot'ını `RETURNING` ile döndürür (T3 kapısıyla aynı kalıp, §6.4). T2 stoka dokunmaz.
- **Order numarası** `order_number_seq`'ten INSERT içinde üretilir (`DatabaseDesign.md` §3.7, `V15`).
- **Modül bağımlılığı.** `order` modülü `reservation` ve `payment` modüllerinin `application` katmanını kullanır. `GET /reservations/{id}` yanıtındaki `orderId` için `reservation` modülü kendi arayüzünü (`ReservationOrderLookup`) tanımlar, `order` modülü bunu uygular. Böylece modüller arasında döngü oluşmaz.
- **Sorgular.** `GET /orders/{id}` siparişi (`order`) ve deneme durumunu (`payment`) iki ayrı okumayla alır. `GET /reservations/{id}` de rezervasyonu ve sipariş ID'sini iki okumayla alır. İkisi de salt okunur bir REPEATABLE READ transaction'ında çalışır; böylece yanıt tek bir snapshot'ı gösterir. Salt okunur snapshot kilit beklemez ve serialization hatası almaz. Komut transaction'ları READ COMMITTED kalır (§9.2, ADR-011).
- **Deterministik testler** (`OrderLockWaitIT`): L-07 ve L-08'in yanında yarışın iki sırası da test edilir. (a) Gerçek T3, rezervasyonu expire etmiş ama henüz commit etmemişken T2 bekler, sonra `409 RESERVATION_NOT_ACTIVE` alır. (b) T2 koşullu geçişi yapmıştır ve ürün satırındaki bir kilitte (`order_items` FK kontrolü) bekletilir; rezervasyonun süresi DB saatinde dolar; expiry worker satırı `SKIP LOCKED` ile atlar ve `0` kayıt işler; T2 `201` ile commit eder. HTTP isteğinin bağlantısına istek başına `application_name` verilemediği için bekleyen oturum `pg_stat_activity.query` metniyle tanınır.

### 6.3 Ödeme başlatma (`OrderCreated` handler: T4, T5, T6, T7)

Ödeme, HTTP isteği içinde başlatılmaz. Outbox worker'ındaki `PaymentInitiationHandler` başlatır. Lease modeli ADR-010'dadır.

1. Outbox worker **tek bir** olayı claim eder (lease token alır, §6.8).
2. **Gönderim transaction'ı (D0).** Handler, dış çağrıdan hemen önce kısa bir transaction açar. Bu adım hem "ödeme çağrısı başlatıldı" kaydını yazar hem de lease'i token kontrolüyle yeniler (ADR-010 §3):
   ```sql
   BEGIN;
   UPDATE payment_attempts
   SET authorization_started_at = COALESCE(authorization_started_at, clock_timestamp()),
       authorize_request_count  = authorize_request_count + 1,
       updated_at = clock_timestamp()
   WHERE id = :paymentAttemptId AND status = 'PENDING';
   -- 0 satır: attempt PENDING değil (daha önce işlenmiş, T6' ile kurtarılmış veya geç gelmiş).
   --          authorize ÇAĞRILMAZ; olay PROCESSED yapılır (lease token koşuluyla) ve iş biter.
   UPDATE outbox_events
   SET locked_until = clock_timestamp() + :lease, updated_at = clock_timestamp()
   WHERE id = :eventId AND locked_by = :leaseToken AND locked_until > clock_timestamp();
   -- 0 satır: lease kaybedilmiş veya süresi dolmuş → ROLLBACK; authorize ÇAĞRILMAZ.
   COMMIT;
   ```
   Kilit sırası `payment_attempts → outbox_events` (§8) korunur.
3. Handler, **DB transaction'ı açmadan**, `PaymentGateway.authorize(paymentAttemptId, amount, currency)` çağrısını yapar (timeout 3 sn, `X-Correlation-ID` ile).
4. Sonuç tek bir transaction'da uygulanır: önce attempt kapısı (`status = 'PENDING'`), ardından aynı transaction'da olay `PROCESSED` yapılır (`WHERE id = :eventId AND locked_by = :leaseToken`). Bu UPDATE `0` satır etkilerse lease kaybedilmiştir; iş geçişi dahil transaction geri alınır ve sonuç atılır (`flashforge_worker_lease_lost_total` artar).

| `authorize` sonucu | Uygulanan geçiş | Olay |
|---|---|---|
| `SUCCEEDED` | T4 | `PROCESSED` |
| `FAILED` | T5 | `PROCESSED` |
| `VOIDED` (tombstone; authorize geç ulaştı) | T7 | `PROCESSED` |
| `PENDING`, timeout veya cevap kaybı (istek gönderilmiş olabilir) | T6 | `PROCESSED` |
| Bağlantı kurulamadı (istek kesinlikle gönderilmedi) | — (attempt `PENDING` kalır; `authorization_started_at` dolu kalır) | `RETRY_SCHEDULED` veya `DEAD_LETTER` (lease token koşuluyla, lease temizlenir) |
| `INVALID_REQUEST` (tutar uyuşmazlığı; programlama hatası) | — | `DEAD_LETTER` + alarm |

- Kapı `0` satır etkilerse, ör. attempt T6' ile `UNKNOWN` olmuşsa, iş geçişi no-op olur ve olay yine `PROCESSED` işaretlenir. Simülatördeki etki (varsa) mutabakatın `query` çağrısıyla bulunur.
- Worker simülatör çağrısı ile sonuç transaction'ı arasında çökerse, lease süresi dolunca olay yeniden claim edilir. Attempt hâlâ `PENDING` ise D0 tekrar çalışır (`authorization_started_at` değişmez, `authorize_request_count` artar) ve `authorize` aynı `paymentAttemptId` ile tekrar çağrılır. Simülatör kayıtlı sonucu döndürür (ADR-008), bu yüzden çift ödeme oluşmaz.
- Olay `DEAD_LETTER` durumuna düşerse:
  - D0 en az bir kez commit edildiyse (`authorization_started_at` dolu) 5 dakika sonra T6' attempt'i `UNKNOWN` yapar ve mutabakat başlar (§6.5).
  - D0 hiç commit edilmediyse attempt gönderilmemiştir ve otomatik olarak kurtarılmaz ya da void edilmez; "gönderilmemiş ödeme" alarmı üretilir ve Admin replay (OUT-005) ile ilerletilir (§6.5, §13).
- **Uygulama notu (PAY-002, 22.12.2026; varsayımlar işaretlidir):**
  - Sınıflar: `payment.application.PaymentInitiationHandler` (handler), `PaymentAttemptTransitions` (D0 kaydı ve T4–T7'nin attempt kısmı; hepsi `Propagation.MANDATORY`), `PaymentGateway` (port) ve `PaymentRequestNotSentException` / `PaymentOutcomeUnknownException`. Siparişe ve rezervasyona etki için `payment` modülü `OrderPaymentTransitions` arayüzünü tanımlar, `order` modülü uygular (`OrderPaymentOutcomes`: sipariş `PENDING_PAYMENT` → `CONFIRMED`/`PAYMENT_FAILED`, ardından `ReservationTransitions.confirmSale` / `releaseAfterPayment` ve `InventoryService.sell` / `release`). Böylece `order → payment` bağımlılığı tersine dönmez (ORD-002'deki `ReservationOrderLookup` ile aynı yöntem).
  - **Handler kapısı yalnızca `PENDING` (varsayım).** §6.0 tablosunda T4/T5/T7'nin kaynak durumu `PENDING, UNKNOWN`'dır; ancak bu adımın 4. maddesi ve §6.5.2 handler kapısını `status = 'PENDING'` olarak tanımlar. `UNKNOWN` kaydı mutabakatındır ve onun lease token'ıyla yazılır (P-06). Handler bu yüzden yalnızca `PENDING`'den geçirir; `UNKNOWN`'dan T4/T5/T7 PAY-003'tedir.
  - Kapıdan sonraki her UPDATE (sipariş, rezervasyon, stok) tam `1` satır etkilemezse `IllegalStateException` fırlatılır ve transaction geri alınır (§6.0 kural 3); olay retry'a girer.
  - D0 ve sonuç transaction'ı `TransientDbRetryExecutor` ile sarılır (READ COMMITTED); deadlock gibi geçici bir DB hatası ikinci bir `authorize` maliyeti doğurmaz. Olay olarak `PROCESSED` yazımı hep son yazımdır.
  - T6'nın `reconcile_deadline_at = clock + 15 dk`, `next_reconcile_at = clock + jitter(30 sn)` değerleri DB saatiyle yazılır; jitter faktörü uygulamada üretilir (`ReconciliationSchedule`, U(0,8; 1,2)). Ayarlar: `flashforge.payment.gateway.timeout` (3 sn), `flashforge.payment.reconciliation.{deadline,initial-delay,jitter}` (15 dk, 30 sn, 0,2; `initial-delay × 2 ≤ deadline` başlangıçta kontrol edilir).
  - CAM-003 (22.12.2026): T5 ve T7'nin kota iadesi `ReservationTransitions.releaseAfterPayment` içinde, rezervasyon kapısından sonra ve stoktan önce yapılır (`campaign.application.CustomerCampaignQuotas.release`); T4'te kota değişmez.

### 6.4 Rezervasyonun süresinin dolması (T3)

Expiry worker her rezervasyonu **kendi transaction'ında** işler (ADR-010 §1):

```sql
BEGIN;
SELECT r.id, ri.product_id, ri.quantity, r.campaign_id, r.customer_id
FROM reservations r JOIN reservation_items ri ON ri.reservation_id = r.id
WHERE r.status = 'ACTIVE' AND r.expires_at <= statement_timestamp()
ORDER BY r.expires_at
LIMIT 1
FOR UPDATE OF r SKIP LOCKED;

UPDATE reservations SET status = 'EXPIRED', updated_at = clock_timestamp()
WHERE id = :id AND status = 'ACTIVE';
-- 1 satır: (CAM-003) kota -= q; inventory reserved -= q; ReservationExpired outbox
COMMIT;
```

- Satır kilidi commit'e kadar tutulur. Başka bir worker veya T2 aynı satırı alamaz.
- Döngü, bir poll'da en fazla 100 kayıt işler (`flashforge.reservation.expiry.batch-size`). Poll aralığı 1 saniyedir.
- Taramada `statement_timestamp()` kullanılır; değer en fazla ifade süresi kadar eskidir. Bu gecikme muhtemelen birkaç milisaniyedir ve yalnızca expire işlemini geciktirir, yani güvenli yöndedir.
- **Uygulama (RES-003, RES-004; varsayımlar 22.12.2026, belge bu noktaları tanımlamıyordu):**
  - **T3 kapısı** `reservation.application.ReservationTransitions.expire` içindedir: `UPDATE reservations r SET status = 'EXPIRED' ... FROM reservation_items ri WHERE r.id = :id AND ri.reservation_id = r.id AND r.status IN ('ACTIVE') AND r.expires_at <= clock_timestamp() RETURNING ri.product_id, ri.quantity`. Yukarıdaki SQL'den farkı: kapı §6.0'daki T3 koşulunun zaman kısmını da (`expires_at <= DB saati`) taşır; satır kilitli olduğu için `clock_timestamp()` kullanılır (ADR-009 §2). Worker yolunda bu koşul tarama tarafından zaten sağlanmıştır; kapı, T3'ün worker dışından çağrıldığı durumda da (ör. testler) süresi dolmamış bir rezervasyonun expire edilmesini engeller.
  - Tarama yalnızca `r.id`'yi seçer ve `reservation_items` ile join yapmaz (`FOR UPDATE SKIP LOCKED` yalnızca `reservations` satırını kilitler); ürün ve miktar kapı UPDATE'inin `RETURNING`'inden gelir.
  - Stok serbest bırakma `InventoryService.release` ile koşullu UPDATE'tir (`reserved_quantity >= q`). Kapıdan sonra `1` satır etkilemezse exception fırlatılır ve rezervasyon değişikliği dahil her şey geri alınır (§6.0 kural 3). CAM-003'ün kota azaltması (`CustomerCampaignQuotas.release`, `held_quantity >= q` koşullu UPDATE) kapı ile stok arasındadır; o da `1` satır etkilemek zorundadır.
  - Kayıt transaction'ı `TransientDbRetryExecutor` ile çalışır (`40P01`, `40001`, `55P03` için en fazla 3 deneme). Yine başarısız olan kayıt loglanır ve **o poll'un geri kalanında** taramadan çıkarılır (`AND id NOT IN (:failed)`); böylece en eski kayıt sürekli hata verse de diğerleri işlenir. Sonraki poll onu yeniden dener. Hata henüz bir kayıt claim edilmeden oluştuysa (ör. bağlantı yok) poll biter. Poll başına 100 sınırı başarısız denemeleri de sayar.
  - Her kayıt ayrı bir iş birimidir: worker yeni bir correlation ID üretip MDC'ye koyar; `ReservationExpired` olayının `correlation_id`'si budur. İş bitince MDC'den silinir (ADR-010 §5).
  - Zamanlama: `shared.worker.PeriodicWorker`, `workerTaskScheduler` üzerinde sabit gecikmeyle (bir poll bitince 1 sn sonra yenisi). Ayarlar `flashforge.reservation.expiry.{enabled,interval,batch-size}` (varsayılan `true`, `1s`, `100`); geçersiz değerde uygulama başlamaz. `test` profilinde zamanlama kapalıdır; testler `runOnce()`'ı worker thread'inde kendileri çağırır (`TestingStrategy.md` §4).

### 6.5 Takılı PENDING kurtarma (T6')

**Revizyon 21.12.2026:** Önceki tasarımda T6' `created_at` değerine bakıyordu. Bu yüzden outbox birikmesi 5 dakikayı aşınca hiç gönderilmemiş ödemeler `UNKNOWN` yapılıp sonunda void edilebiliyordu. Artık T6' yalnızca gönderimi başlamış (D0 commit edilmiş) attempt'leri ele alır.

#### 6.5.1 Ödeme denemesinin aşamaları

`payment_attempts` kaydından okunabilen aşamalar:

| Aşama | DB'deki işaret | İlerleten | T6' kapsamında mı? | Otomatik void olabilir mi? |
|---|---|---|---|---|
| **A0 — Gönderilmedi** (attempt oluştu, `OrderCreated` henüz işlenmedi veya D0'a ulaşmadı) | `status = 'PENDING' AND authorization_started_at IS NULL` | Outbox worker (`OrderCreated`) | **Hayır**, yaşı ne olursa olsun | **Hayır** |
| **A1 — Gönderim başladı** (D0 commit edildi, çağrı sürüyor) | `PENDING`, `authorization_started_at` dolu, olay `PROCESSING` ve lease geçerli | Handler | Hayır: çağrı ≤ 3 sn, lease 30 sn, eşik 5 dk | Hayır |
| **A2 — Gönderildi, sonuç alınamadı, handler ayakta** | Handler timeout/cevap kaybı aldı → T6 → `UNKNOWN` | Mutabakat (§6.6) | — | Yalnızca deadline'dan sonra |
| **A3 — Gönderildi, handler çöktü** | `PENDING`, `authorization_started_at` dolu, olayın lease'i doldu | Önce outbox yeniden teslimi (D0 + aynı ID ile `authorize`); olay 5 dk içinde sonuçlanmazsa T6' | **Evet** (`authorization_started_at` ≥ 5 dk) | Yalnızca `UNKNOWN` deadline'ından sonra |
| **A4 — Simülatörde kayıt var, cevap kayboldu** | FlashForge'da A2 veya A3 gibi görünür | Aynı ID ile `authorize` veya `query` kayıtlı sonucu döndürür | A3 ise evet | Hayır, kayıtlı sonuç uygulanır (T4/T5/T7) |

A2, A3 ve A4 FlashForge'un kendi verisinden ayırt edilemez. Ayrım yalnızca simülatörden öğrenilir; bu yüzden kurtarma her zaman simülatöre sorarak ilerler.

#### 6.5.2 T6' sorgusu

Recovery worker (PAY-004) her 30 saniyede bir çalışır. Expiry worker ile aynı tek-transaction modelini kullanır:

```sql
SELECT id FROM payment_attempts
WHERE status = 'PENDING'
  AND authorization_started_at IS NOT NULL
  AND authorization_started_at <= statement_timestamp() - :staleThreshold   -- 5 dk
ORDER BY authorization_started_at
LIMIT 1
FOR UPDATE SKIP LOCKED;

UPDATE payment_attempts
SET status = 'UNKNOWN',
    reconcile_deadline_at = clock_timestamp() + :deadline,     -- 15 dk
    next_reconcile_at = clock_timestamp(),
    updated_at = clock_timestamp()
WHERE id = :id AND status = 'PENDING' AND authorization_started_at IS NOT NULL;
-- 1 satır: PaymentOutcomeUnknown (reason = STALE_PENDING) outbox
```

**Kapsanan senaryolar:**

- Gönderim başladıktan sonra `OrderCreated` olayı dead-letter oldu (simülatöre bağlantı sürekli kurulamadı veya cevap hiç gelmedi).
- Handler çağrıdan sonra çöktü ve olay 5 dakika içinde yeniden işlenemedi.

**Kapsanmayan (bilinçli):** Outbox birikmesi. A0'daki attempt'ler T6' tarafından hiçbir zaman ele alınmaz.

**Yarış güvenliği:**

1. T6' ile D0 aynı satırı kilitler. T6' önce commit ederse D0'ın `status = 'PENDING'` kapısı `0` satır etkiler ve handler `authorize` çağırmaz.
2. Bir yeniden teslim D0'ı commit ettikten hemen sonra T6' çalışırsa (ilk gönderim 5 dk önceyse) çağrı havadadır; handler'ın sonuç kapısı `0` satır etkiler, olay `PROCESSED` olur ve simülatördeki etki mutabakatın `query` çağrısıyla bulunur. Çift ödeme oluşmaz, çünkü tüm istekler aynı ID'yi taşır.
3. Ağda gecikmiş bir `authorize`, void'den sonra simülatöre ulaşırsa `VOIDED` tombstone onu reddeder (ADR-008).

**Uygulama (PAY-004; varsayımlar 22.12.2026, belge bu noktaları tanımlamıyordu):**

- **Bileşenler:** `payment.application.StalePendingRecoveryWorker.runOnce` (tur) ve `PaymentAttemptTransitions.recoverNextStalePending` (tek kayıt, kendi transaction'ı: yukarıdaki `SELECT ... FOR UPDATE SKIP LOCKED` + T6'). T6' handler'ın T6'sı ile aynı yazımı kullanır (`markUnknown`; ilk kontrol gecikmesi `0`, `reason = STALE_PENDING`); bu ortak yazıma `authorization_started_at IS NOT NULL` koşulu eklendi. Handler T6'yı yalnızca D0'dan sonra yaptığı için onun davranışı değişmez.
- **Tur:** En fazla `batch-size` (100) kayıt, her biri ayrı transaction'da (`TransientDbRetryExecutor` ile). Bir kaydın transaction'ı hata verirse kayıt bu turda bir daha seçilmez (`AND id NOT IN (...)`), tur diğerleriyle devam eder. Kaydın `correlation_id` değeri (yoksa yeni ID) işlenirken MDC'dedir. `flashforge_payment_stale_pending_recovered_total` commit'ten sonra artar.
- **`flashforge_payment_not_dispatched_oldest_age_seconds` (varsayım):** Gauge'u T6' worker'ı her turun sonunda yeniler (A0 attempt'lerin en eskisinin `created_at` yaşı, saniye; yoksa `0`). Değer en fazla bir tur (30 sn) eskidir. Dışa açılması OPS-002'dedir. **Güncelleme (OPS-002, 23.12.2026):** `/actuator/metrics` üzerinden yalnızca `ADMIN` oturumuyla okunur (§13).
- **Ayarlar:** `flashforge.payment.stale-pending-threshold` (`5m`), `flashforge.payment.stale-pending-recovery.{enabled,interval,batch-size}` (`true`, `30s`, `100`). Geçersiz değerde uygulama başlamaz; `test` profilinde zamanlama kapalıdır.

#### 6.5.3 Outbox birikmesi ve gönderilmemiş ödemeler (A0)

- A0'daki bir attempt **otomatik olarak `UNKNOWN` yapılmaz ve void edilmez**. Birikme eridiğinde ödeme normal şekilde denenir; bu yüzden birikme yüzünden satış kaybı oluşmaz.
- Bedeli: Birikme sürdükçe stok `PAYMENT_PENDING` rezervasyonda tutulur. Bu, satış kaybından daha az zararlı kabul edilmiştir.
- A0'ın süresiz kalabileceği tek durum, `OrderCreated` olayının D0'a ulaşmadan `DEAD_LETTER` olmasıdır (ör. handler'ın D0 öncesinde sürekli hata vermesi). Bu durumda:
  - `flashforge_payment_not_dispatched_oldest_age_seconds` alarmı (§13) ve dead-letter alarmı üretilir;
  - Admin, olayı OUT-005 replay ile yeniden kuyruğa alır. Admin attempt'i elle `FAILED` yapamaz veya stoğu elle bırakamaz (§6.10 sınırları değişmez).
- Alarm eşikleri outbox gecikme alarmıyla uyumludur: outbox gecikmesi > 120 sn uyarı, gönderilmemiş attempt > 300 sn kritik.

### 6.6 Mutabakat worker'ı (PAY-003: T4, T5, T7, R1)

**Claim** (ADR-010 §2), her 5 saniyede bir. Her ifade **tek bir** kayıt sahiplenir. Worker bir turda kayıt kalmayana veya `max-per-poll` (20) sınırına kadar claim → işle → yaz döngüsünü tekrarlar:

```sql
UPDATE payment_attempts
SET locked_by = :leaseToken, locked_at = clock_timestamp(),
    locked_until = clock_timestamp() + :lease, updated_at = clock_timestamp()
WHERE id = (
  SELECT id FROM payment_attempts
  WHERE status = 'UNKNOWN'
    AND next_reconcile_at <= statement_timestamp()
    AND (locked_until IS NULL OR locked_until < statement_timestamp())
  ORDER BY next_reconcile_at
  LIMIT 1
  FOR UPDATE SKIP LOCKED)
RETURNING id, amount, currency, reconcile_attempts, reconcile_deadline_at,
          (clock_timestamp() >= reconcile_deadline_at) AS deadline_passed;
```

**İşleme** (transaction dışında). Her dış çağrıdan hemen önce lease, token kontrolüyle yenilenir (ADR-010 §3). Yenileme `0` satır etkilerse kayıt bırakılır ve çağrı yapılmaz:

```sql
UPDATE payment_attempts SET locked_until = clock_timestamp() + :lease
WHERE id = :id AND status = 'UNKNOWN'
  AND locked_by = :leaseToken AND locked_until > clock_timestamp();
```

- `deadline_passed = false` → `query`.
  - Cevap `NOT_FOUND` ise: lease yenilenir (aynı ifadede `authorize_request_count = authorize_request_count + 1`) ve **aynı `paymentAttemptId`, tutar ve para birimiyle `authorize` yeniden gönderilir**. Gerekçe §6.6.1'de.
- `deadline_passed = true` → `void`.

**Sonuç transaction'ı** (eşleme tablosu §6.7). İlk UPDATE her zaman `WHERE id = :id AND status = 'UNKNOWN' AND locked_by = :leaseToken` koşulunu taşır. Terminal geçişler lease alanlarını temizler. `0` satır → sonuç atılır, transaction geri alınır, `flashforge_worker_lease_lost_total` artar.

| Çağrı | Cevap | Geçiş |
|---|---|---|
| `query` | `SUCCEEDED` / `FAILED` | T4 / T5 |
| `query` | `VOIDED` | T7 (başka bir worker void etmişse) |
| `query` | `PENDING` veya timeout | R1 |
| `query` → `NOT_FOUND` → `authorize` | `SUCCEEDED` / `FAILED` / `VOIDED` | T4 / T5 / T7 |
| `query` → `NOT_FOUND` → `authorize` | `PENDING` (`HOLD`) veya timeout | R1 |
| `query` → `NOT_FOUND` → `authorize` | `INVALID_REQUEST` (olmamalı; programlama hatası) | R1 + `last_reconcile_error` + kritik alarm |
| `void` | `VOIDED` | T7 |
| `void` | `ALREADY_SUCCEEDED` | T4 |
| `void` | `ALREADY_FAILED` | T5 |
| `void` | Timeout veya hata | R1 |

#### 6.6.1 Deadline öncesi `NOT_FOUND`: neden yeniden `authorize`?

- `NOT_FOUND`, simülatörün isteği **henüz** görmediğini gösterir; ödemenin başarısız olduğunu kanıtlamaz. İstek kaybolmuş, ağda gecikiyor veya hiç gönderilmemiş olabilir.
- Deadline öncesinde void etmek gereksiz satış kaybı olur. Yalnızca `query` ile beklemek de belirsizliği deadline'a kadar uzatır.
- Aynı ID ile `authorize`, sonucu hemen belirlenmiş hâle getirir:
  1. Simülatörde `payment_attempt_id` birincil anahtardır ve `authorize`, `INSERT ... ON CONFLICT DO NOTHING` ile çalışır. Aynı ID için en fazla bir ödeme kaydı oluşur.
  2. Ağda gecikmiş orijinal istek sonradan gelirse mevcut kayda çarpar ve kayıtlı sonucu alır; ikinci ödeme oluşmaz.
  3. Farklı tutar veya para birimi `INVALID_REQUEST` ile reddedilir ve durum değişmez.
  4. FlashForge her sipariş için tek attempt tutar (`UNIQUE (order_id, attempt_number)`) ve attempt ID'sini yeniden üretmez.
  5. `authorize` ile `void` aynı anda gelirse simülatör satır kilidi tek kazanan belirler (ADR-008). Mutabakat ve manuel tetikleme aynı lease'i paylaştığı için FlashForge tarafında aynı attempt için eşzamanlı ikinci bir çağrı da yapılmaz.
- **Deadline sonrası** `NOT_FOUND` için yeniden `authorize` yapılmaz; doğrudan `void` uygulanır. `void` bir `VOIDED` tombstone oluşturur ve geç gelen her `authorize` `VOIDED` alır.

**R1 zamanlaması:**

Gecikme saf bir fonksiyonla hesaplanır:

`delay(k) = min(initial-delay × multiplier^k, max-delay) × U(1 − jitter, 1 + jitter)`

Burada `k`, güncellemeden sonraki `reconcile_attempts` değeridir.

```sql
UPDATE payment_attempts
SET reconcile_attempts = reconcile_attempts + 1,
    next_reconcile_at = CASE
        WHEN clock_timestamp() < reconcile_deadline_at
          THEN LEAST(clock_timestamp() + :delay, reconcile_deadline_at)
        ELSE clock_timestamp() + :voidRetryDelay          -- jitter(5 dk)
    END,
    last_reconcile_error = :error,
    locked_by = NULL, locked_at = NULL, locked_until = NULL, updated_at = clock_timestamp()
WHERE id = :id AND status = 'UNKNOWN' AND locked_by = :leaseToken;
```

`0` satır dönerse lease kaybedilmiştir; transaction geri alınır.

**Nominal zaman çizelgesi** (T6 ile başlayan, jitter'sız): `UNKNOWN` +0:30 query → +1:30 → +3:30 → +7:30 → +12:30 → **+15:00 void** → (kesin sonuç yoksa) her 5 dakikada bir void.

- `LEAST(...)` ifadesi, deadline'ın jitter nedeniyle aşılmasını engeller.
- Gerçek void zamanı en fazla poll aralığı (5 sn) ve claim gecikmesi kadar kayar.
- **Void retry'larında üst sınır yoktur.** Deneme sayısına ulaşmak hiçbir zaman stoğu serbest bırakma sebebi değildir.

**Deadline, stok tutma süresinin üst sınırı değildir.** Simülatör erişilebilir olduğu sürece stok en fazla şu kadar ayrılmış kalır:

`reservation TTL + outbox gecikmesi (A0) + ödeme işleme süresi + (T6' ise 5 dk) + 15 dk + bir void turu`

Outbox gecikmesinin bir üst sınırı yoktur. Bu bilinçli bir tercihtir: Gönderilmemiş ödeme void edilmez (§6.5.3).

Simülatöre ulaşılamıyorsa bir üst sınır yoktur. Bu durumdaki kayıtlar overdue olarak izlenir (§6.10).

**Varsayılan konfigürasyon (ACCEPTED — ADR-006, ADR-010):**

| Ayar | Değer |
|---|---|
| `flashforge.payment.reconciliation.deadline` | 15 dk (`UNKNOWN` başlangıcından itibaren) |
| `flashforge.payment.reconciliation.initial-delay` | 30 sn |
| `flashforge.payment.reconciliation.backoff-multiplier` | 2 |
| `flashforge.payment.reconciliation.max-delay` | 5 dk |
| `flashforge.payment.reconciliation.jitter` | 0.2 (±%20) |
| `flashforge.payment.reconciliation.void-retry-interval` | 5 dk (±%20 jitter) |
| `flashforge.payment.stale-pending-threshold` | 5 dk |
| `flashforge.payment.gateway.timeout` | 3 sn |
| `flashforge.worker.lease` | 30 sn |
| `flashforge.payment.reconciliation.max-per-poll` | 20 (tek kayıt claim döngüsünün tur başına üst sınırı) |

**Uygulama (PAY-003; varsayımlar 22.12.2026, belge bu noktaları tanımlamıyordu):**

- **Bileşenler:** `payment.application.PaymentReconciler` (`runOnce` turu; `claimNext` ve `reconcile(ClaimedAttempt)` ayrı da çağrılabilir; OPS-005'in manuel tetiklemesi kendi tek kayıt claim'inden sonra `reconcile(ClaimedAttempt)`'i kullanır, §6.10), `ReconciliationSchedule.retryDelay(k)` / `voidRetryDelay()` (saf fonksiyon, enjekte rastgelelik), `PaymentAttemptTransitions`'ın lease'li `succeed` / `fail` / `markVoided` aşırı yüklemeleri. SQL'ler `PaymentAttemptRepository`'dedir: `claimNextDue` (yukarıdaki claim; `RETURNING`'e `correlation_id` ve `locked_by` eklendi), `renewLease` (yeniden `authorize` öncesinde aynı ifadede `authorize_request_count + 1`), `reschedule` (R1 SQL'i), `markTerminalLeased` (T4/T5/T7; `status = 'UNKNOWN' AND locked_by = :leaseToken`, üç lease alanını aynı ifadede temizler).
- **Sonuç yazımı başarısız olursa (varsayım):** Sonuç transaction'ı lease kaybı dışında bir hatayla (ör. geçici DB hatası, `TransientDbRetryExecutor` denemeleri tükendi) geri alınırsa kayıt R1 ile yeniden zamanlanır (`last_reconcile_error = "recording <sonuç> failed: ..."`). R1 de başarısız olursa kayıt lease'li kalır ve lease dolunca yeniden claim edilir. Kesin sonuç bir sonraki kontrolde simülatörden yeniden okunur.
- **Lease kaybı (varsayım):** Dış çağrı öncesi yenilemenin `0` satır etkilemesi de `flashforge_worker_lease_lost_total{worker="reconciliation"}` sayacını artırır (kayıt bırakılır, çağrı yapılmaz). Yeniden `authorize` için `flashforge_payment_reauthorize_total` artar.
- **`INVALID_REQUEST`:** R1 + `last_reconcile_error`; "kritik alarm" şimdilik `CRITICAL` önekli bir ERROR logudur (metrik/alarm OPS-002'de).
- **`last_reconcile_error`:** `<işlem>: <Exception tipi>: <mesaj>` veya cevap açıklaması (ör. `query answered PENDING`), en fazla 500 karakter (kolon `VARCHAR(500)`); veritabanı hatalarında yalnızca tip ve SQLSTATE (`shared.error.FailureDescriptions`, outbox'ın `last_error`'ı ile aynı kural).
- **Zamanlama ve ayarlar:** `PeriodicWorker` tek döngü, `flashforge.payment.reconciliation.{enabled,interval,max-per-poll}` (`true`, `5s`, `20`). Lease kuralı reconciler oluşturulurken `requireCovers(gateway.timeout, "payment reconciliation")` ile kontrol edilir (O-17). Kayıt işlenirken `correlation_id` (yoksa yeni ID) MDC'dedir.
- Overdue gauge'ları (§6.10) OPS-005'tedir; R-08 overdue sorgusunu doğrudan doğrular. **Güncelleme (OPS-005, 23.12.2026):** Gauge'lar `PaymentGauges`'tadır (§13).

### 6.7 Ödeme simülatörü sözleşmesi ve eşleme (PAY-001, ADR-008)

Simülatör, her `paymentAttemptId` için tek bir satır tutar. Her işlem o satır üzerinde tek bir atomik SQL ifadesidir. Durumlar: `PENDING`, `SUCCEEDED`, `FAILED`, `VOIDED`. `NOT_FOUND` yalnızca bir sorgu sonucudur.

| Mevcut durum | `authorize(id, amount, currency)` | `query(id)` | `void(id)` | `resolve(id, outcome)` (yalnızca test, `HOLD`) |
|---|---|---|---|---|
| `NOT_FOUND` | Senaryoya göre kayıt oluşur → `SUCCEEDED` / `FAILED` / `PENDING` | `NOT_FOUND` | `VOIDED` tombstone oluşur → `VOIDED` | — |
| `PENDING` | `PENDING` | `PENDING` | → `VOIDED` | → `SUCCEEDED` / `FAILED` |
| `SUCCEEDED` | `SUCCEEDED` | `SUCCEEDED` | `ALREADY_SUCCEEDED` | etkisiz |
| `FAILED` | `FAILED` (aynı `failure_code`) | `FAILED` | `ALREADY_FAILED` | etkisiz |
| `VOIDED` | `VOIDED` (reddedilir) | `VOIDED` | `VOIDED` | etkisiz |

- **Atomiklik:** `authorize` → tek ifade `INSERT ... ON CONFLICT (payment_attempt_id) DO UPDATE SET authorize_calls = simulated_payments.authorize_calls + 1 RETURNING *` (çakışma kolu yalnızca gözlem sayacını artırır, kararı değiştirmez; ADR-008 §5a). Aynı ID ile tekrarlanan `authorize` hiçbir zaman ikinci bir ödeme kaydı oluşturmaz. `void` → `INSERT ... VOIDED ON CONFLICT DO UPDATE SET status = 'VOIDED' WHERE status = 'PENDING'`, ardından okuma. `authorize` ile `void` yarışında satır kilidi işlemleri sıraya koyar ve tek bir kazanan olur.
- **Tutar uyuşmazlığı:** Aynı ID farklı tutar veya para birimiyle gelirse `INVALID_REQUEST` döner ve durum değişmez.
- **Eşleme (çekirdek):**
  - `SUCCEEDED` / `ALREADY_SUCCEEDED` → T4.
  - `FAILED` / `ALREADY_FAILED` → T5.
  - `VOIDED` → T7.
  - `PENDING` veya timeout → T6 (handler'da) veya R1 (mutabakatta).
  - `NOT_FOUND` (yalnızca `query` cevabı) → deadline öncesi aynı ID ile `authorize`, deadline sonrası `void` (§6.6.1). `NOT_FOUND` hiçbir zaman tek başına T5 veya T7 sebebi değildir.
- **Chaos decorator** (yalnızca test profili): `DROP_REQUEST`, `DELAY_REQUEST`, `DROP_RESPONSE`.
- **Uygulama notu (PAY-001, 22.12.2026; varsayımlar işaretlidir):**
  - Paket `com.flashforge.paymentsimulator`: `PaymentSimulator` (sunucu tarafı; her işlem tek SQL, yalnızca `simulatorDataSource` havuzu ve `payment_simulator` şeması), `SimulatorPaymentGateway` (çekirdeğin `PaymentGateway`'i; "istemci"), `ChaosPaymentGateway` (`@Profile("test")`, `@Primary`), `PaymentSimulatorProperties`.
  - Tutar veya para birimi uyuşmazlığında `ON CONFLICT DO UPDATE ... WHERE` kolu satırı değiştirmez; `authorize_calls` da artmaz (yanıt `INVALID_REQUEST`).
  - Senaryo: `scenario_overrides` satırı varsa o, yoksa `flashforge.payment.simulator.default-scenario` (`SUCCEED`). `FAIL` senaryosu kod vermezse `failure_code = flashforge.payment.simulator.default-failure-code` (`CARD_DECLINED`) yazılır (varsayım; `DatabaseDesign.md` §3.16).
  - **İstemci zaman aşımı ve sınıflandırma (varsayım):** Çağrı istemcinin kendi küçük thread havuzunda (`client-threads` 4, kuyruk `client-queue-capacity` 64) çalışır; çağıran en fazla `flashforge.payment.gateway.timeout` (3 sn) bekler. İstek hiç başlamadıysa (kuyruk dolu veya süre dolduğunda hâlâ kuyrukta; başlamamış istek artık başlamaz) → `PaymentRequestNotSentException` → outbox retry (O-12). İstek başladı ama süresinde cevap vermediyse veya simülatörde hata oluştuysa → `PaymentOutcomeUnknownException` → T6. Belirsiz bir hata hiçbir zaman "gönderilmedi" sayılmaz.
  - `X-Correlation-ID` karşılığı: çağıranın MDC'deki correlation ID'si istek thread'inin MDC'sine konur ve iş bitince silinir (O-11).
  - `PUT /admin/simulator/default-scenario` (`ApiSpecification.md` §5) PAY-001'de uygulanmamıştı; 27.12.2026'da eklendi (`SimulatorScenarioController`; yalnızca `demo` ve `test` profillerinde, `prod` ile birlikte açılmaz). Varsayılan senaryo ayrıca konfigürasyonla ve testlerde `PaymentSimulator.setDefaultScenario` ile değişir.

### 6.8 Outbox worker (OUT-002, OUT-003)

**Claim** (ADR-010), her 500 ms'de bir. Her ifade **tek bir** olay sahiplenir. Worker thread'i bir turda olay kalmayana veya `max-per-poll` (50) sınırına kadar claim → işle → yaz döngüsünü tekrarlar:

```sql
UPDATE outbox_events
SET status = 'PROCESSING', locked_by = :leaseToken,
    locked_at = clock_timestamp(),
    locked_until = clock_timestamp() + :lease,
    attempt_count = attempt_count + 1, updated_at = clock_timestamp()
WHERE id = (
  SELECT id FROM outbox_events
  WHERE status IN ('PENDING', 'RETRY_SCHEDULED', 'PROCESSING')  -- OR'un ima ettiği koşul; ix_outbox_events_claimable için (DB-011)
    AND ((status IN ('PENDING', 'RETRY_SCHEDULED') AND next_attempt_at <= statement_timestamp())
      OR (status = 'PROCESSING' AND locked_until < statement_timestamp()))
  ORDER BY next_attempt_at
  LIMIT 1
  FOR UPDATE SKIP LOCKED)
RETURNING *;
```

- **Lease yenileme:** Dış çağrı yapan handler (yalnızca `PaymentInitiationHandler`), çağrıdan hemen önce lease'i D0 transaction'ında token kontrolüyle yeniler (§6.3). Dış çağrı yapmayan handler'lar yenileme yapmaz.

- **Kapsam:** Lease'i dolmuş `PROCESSING` kayıtlar (worker çökmesi) tekrar claim edilir.
- **Başarılı handler:** Olay, iş geçişiyle **aynı transaction'da** `PROCESSED` yapılır (`AND locked_by = :leaseToken`).
- **Handler'ı olmayan olay tipleri** (§6.9) doğrudan `PROCESSED` işaretlenir. Bu olaylar Admin olay geçmişi ve ileride broker yayını (ADV-002) içindir.
- **Geçici hata:** Ayrı bir transaction'da `status = 'RETRY_SCHEDULED'` yapılır:
  - `next_attempt_at = clock + jitter(min(10 sn × 2^(attempt_count−1), 5 dk))`;
  - `last_error` yazılır; lease bırakılır (`AND locked_by = :leaseToken`).
- **Dead letter:**
  - `attempt_count ≥ 10` iken hata alınırsa veya claim anında `attempt_count > 10` ise (tekrar tekrar çöken olay) olay `DEAD_LETTER` olur ve alarm üretilir.
  - Admin replay (OUT-005) kaydı `PENDING` durumuna alır, `attempt_count = 0` yapar ve audit log yazar.
- **Batch yoktur (revizyon 21.12.2026).** Önceki "batch 5 + kalan lease kontrolü + işlenmeyenleri bırak" kuralı kaldırıldı. Tek kayıt claim edildiği için başka kayıtlar bir worker'ın lease'i altında beklemez ve bırakma / `attempt_count − 1` mantığı gerekmez (ADR-010 §3).
- **Lease kaybı:** `PROCESSED` veya `RETRY_SCHEDULED` yazımı `locked_by = :leaseToken` koşulunu taşır. `0` satır → transaction geri alınır, sonuç atılır, `flashforge_worker_lease_lost_total` artar. Kaydı yeni sahibi işler.
- **Teslim garantisi:** En az bir kez (at-least-once). Handler'lar idempotenttir; idempotency olay ID'sine değil, §6.9'daki iş anahtarına dayanır. Exactly-once iddiası yapılmaz.
- **Sıralama:** Olay sırası garanti edilmez. MVP'deki tek handler sıraya bağlı değildir.
- **Correlation ID:** Olaydaki `correlation_id` değeri MDC'ye konur ve simülatör çağrısına geçirilir.
- **Uygulama (OUT-002 – OUT-004; varsayımlar 22.12.2026, belge bu noktaları tanımlamıyordu):**
  - **Bileşenler** (`outbox.application`): `OutboxDispatcher.runOnce` (tur), `OutboxEventHandler` (handler sözleşmesi), `OutboxEventHandlerRegistry` (tipe göre handler; aynı tipe ikinci handler → uygulama başlamaz), `OutboxEventCompletion` (`markProcessed`, `renewLease`; ikisi de `Propagation.MANDATORY`), `OutboxRetryPolicy`, `ClaimedOutboxEvent`. SQL'ler `outbox.infrastructure.OutboxEventRepository`'dedir.
  - **Claim** yukarıdaki SQL'dir; tek fark `AND event_type IN (:dispatchable)` koşuludur. Lease token `<instanceId>:<uuid>` biçimindedir (`shared.worker.LeaseTokens`; instance ID = `HOSTNAME`/`COMPUTERNAME`'den en fazla 40 güvenli karakter + 8 karakterlik rastgele ek). Claim ifadesi transaction dışında tek ifade olarak çalışır ve `TransientDbRetryExecutor` ile sarılır. Claim hata verirse (ör. bağlantı yok) tur biter.
  - **Handler'ı olmayan ama katalogda handler'ı tanımlı olay tipleri:** Katalogda handler'ı olan bir tipin (MVP'de yalnızca `OrderCreated`, PAY-002) handler'ı kayıtlı değilse o tipin olayları **claim edilmez**; `PENDING`, `attempt_count = 0` kalır ve başlangıçta bir uyarı loglanır. Böylece `OrderCreated` ne yanlışlıkla `PROCESSED` yapılır ne de retry ile `DEAD_LETTER`'a düşer; PAY-002'nin handler'ı kaydedildiğinde birikmiş olaylar normal claim döngüsüyle işlenir. "Handler'ı olmayan olay tipleri `PROCESSED`" kuralı yalnızca katalogda handler'ı "Yok" olan tiplere uygulanır (O-09). Katalogdaki bu bilgi kodda `OutboxEventType.handlerRequired()`'dır. PAY-002'den (22.12.2026) beri `OrderCreated` handler'ı kayıtlıdır; bu kural yalnızca handler'ı kaydedilmemiş bir dağıtım için geçerlidir.
  - **Handler sözleşmesi:** `handle(event)` worker thread'inde, transaction dışında ve olayın correlation ID'si MDC'deyken çağrılır. Handler iş etkisini ve `OutboxEventCompletion.markProcessed(event)`'i **aynı** transaction'da, `markProcessed` son yazım olacak şekilde yapar (§8 kilit sırası). `markProcessed` `0` satır etkilerse `OutboxLeaseLostException` fırlatır ve iş etkisi dahil transaction geri alınır. Handler commit edilmiş bir `markProcessed` olmadan dönerse bu geçici hata sayılır. Dış çağrı yapan handler çağrıdan hemen önce `renewLease`'i kısa bir transaction'da (D0 ile birlikte) çağırır; `0` satır → `OutboxLeaseLostException`, çağrı yapılmaz. Dış çağrı yapan handler çağrı timeout'unu `externalCallTimeout()` ile bildirir.
  - **Idempotency:** Lease token, aynı claim'in iki sahibinin birden commit etmesini engeller (yalnızca güncel token'ın `markProcessed`'i satırı değiştirir). Yeniden teslimde (çökme, lease kaybı, replay) handler etkisini §6.9'daki iş anahtarına bağlı koşullu geçişle uygular; kapı `0` satır etkilerse başka bir şey yazmadan olayı yine `PROCESSED` yapar.
  - **Hata ayrımı (OUT-004):** `NonRetryableOutboxEventException` = kalıcı hata → hemen `DEAD_LETTER` (ör. §6.3'teki `INVALID_REQUEST`). Diğer bütün exception'lar geçici sayılır → `RETRY_SCHEDULED`; deneme `attempt_count ≥ 10` ise `DEAD_LETTER`. Claim sonrasında `attempt_count > 10` ise handler çalıştırılmadan `DEAD_LETTER`. Bir gateway hatasının "istek gönderilmedi" (retry) veya timeout (T6) olarak sınıflandırılması handler'ın işidir (PAY-002, O-12).
  - **Backoff:** `next_attempt_at = clock_timestamp() + delay`; `delay = jitter(min(10 sn × 2^(attempt_count−1), 5 dk))`, jitter `[0,8; 1,2]` aralığında düzgün dağılımlı çarpan. Gecikme Java'da saf fonksiyonla hesaplanır (rastgelelik enjekte edilir) ve SQL'e milisaniye olarak verilir; zaman DB saatinden gelir.
  - **`last_error`:** `<Exception tipi>: <mesaj>`, kontrol karakterleri boşluk, en fazla 1000 karakter (code point). Veritabanı hatalarında mesaj yazılmaz, yalnızca tip ve SQLSTATE yazılır, çünkü PostgreSQL mesajı satır değerlerini ("Failing row contains ...") içerebilir. Handler exception mesajlarına secret veya kişisel veri koymaz. Başarılı tamamlama `last_error`'ı silmez (son hatanın kaydı kalır).
  - **Hata yazımları** (`RETRY_SCHEDULED`, `DEAD_LETTER`) ayrı, tek ifadelik ve token koşulludur; `0` satır → lease kaybı. Hata yazımı da başarısız olursa olay lease'li kalır ve lease dolunca yeniden claim edilir. Bir olayın hatası turu durdurmaz.
  - **Metrikler:** `flashforge_worker_lease_lost_total{worker="outbox"}` ve `flashforge_outbox_dead_letter_total` sayaçları artırılır; dışa açılmaları (Prometheus) OPS-002'dedir. **Güncelleme (OPS-002, 23.12.2026):** `/actuator/metrics` ile `ADMIN`'e açıldı; Prometheus formatı OPS-003'e kaldı (§13).
  - **Zamanlama ve ayarlar:** `shared.worker.PeriodicWorker` `workerTaskScheduler` üzerinde `threads` (2) bağımsız sabit gecikmeli döngü çalıştırır (§9.5 "Lease (2 thread)"). Ayarlar: `flashforge.outbox.dispatcher.{enabled,interval,max-per-poll,threads}` (`true`, `500ms`, `50`, `2`; `threads` 1–4), `flashforge.outbox.retry.{max-attempts,initial-delay,max-delay,jitter}` (`10`, `10s`, `5m`, `0.2`), `flashforge.worker.{lease,statement-timeout}` (`30s`, `15s`). Geçersiz değerde uygulama başlamaz; `test` profilinde zamanlama kapalıdır.
  - **Lease/timeout kuralı (ADR-010 §3, O-17):** `lease ≥ çağrı timeout'u + worker statement_timeout + 5 sn`. Dış çağrısı olmayan worker için çağrı timeout'u `0` alınır (`WorkerLeaseProperties` kurulurken kontrol edilir); dış çağrı yapan her outbox handler'ı için `externalCallTimeout()` ile başlangıçta kontrol edilir. PAY-002'nin handler'ı burada `flashforge.payment.gateway.timeout` değerini döndürür; PAY-003 aynı `WorkerLeaseProperties.requireCovers` kontrolünü kullanır. Worker havuzunun `statement_timeout`'u tek kaynaktan gelir: `connection-init-sql` değeri `${flashforge.worker.statement-timeout}`'tur.
- **Uygulama (OUT-005; varsayımlar 22.12.2026, belge bu noktaları tanımlamıyordu):**
  - `POST /api/v1/admin/events/{eventId}/replay` (`outbox.api.AdminOutboxEventController` → `outbox.application.OutboxReplay`): tek transaction'da olay satırı kilitlenir (`SELECT ... FOR UPDATE`), `UPDATE ... SET status = 'PENDING', attempt_count = 0, next_attempt_at = clock_timestamp(), last_error = NULL WHERE id = :id AND status = 'DEAD_LETTER'` çalışır ve audit kaydı yazılır. Eşzamanlı replay'lerden yalnızca biri satırı değiştirir; diğerleri ve `DEAD_LETTER` olmayan her olay `409 EVENT_NOT_REPLAYABLE` alır, audit yazılmaz.
  - **`last_error` silinir (varsayım):** Replay sonrasında görünen hata her zaman replay'den sonraki bir denemeye aittir. Önceki hata, deneme sayısı ve olay tipi audit kaydının `metadata`'sında saklanır (`OUTBOX_EVENT_REPLAYED`, `entity_type = OUTBOX_EVENT`; `{eventType, previousAttemptCount, previousLastError}`).
  - Replay edilen olay yeni bir olay gibi işlenir; handler'ın iş anahtarı kapısı ikinci etkiyi engeller (ör. attempt'i artık `PENDING` olmayan `OrderCreated` `authorize` göndermeden `PROCESSED` olur; mutabakatın lease'ine dokunulmaz).

### 6.9 Olay kataloğu

Bu tablo, Outbox'a yazılan olay tiplerinin tek yetkili listesidir. Yeni bir olay tipi önce buraya eklenir.

| Olay | `aggregate_type` / `aggregate_id` | Üreten geçiş | İşleyen (MVP) | Handler etkisi | Handler idempotency anahtarı | Payload (özet) |
|---|---|---|---|---|---|---|
| `ReservationCreated` | `RESERVATION` / reservationId | T1 | Yok | — | — | `reservationId`, `campaignId`, `productId`, `quantity`, `expiresAt` |
| `ReservationExpired` | `RESERVATION` / reservationId | T3 | Yok | — | — | `reservationId`, `productId`, `quantity` |
| `OrderCreated` | `ORDER` / orderId | T2 | `PaymentInitiationHandler` | `authorize` çağrısı; T4, T5, T6 veya T7 | `paymentAttemptId` (attempt `PENDING` değilse no-op) | `orderId`, `reservationId`, `paymentAttemptId`, `amount`, `currency` |
| `PaymentSucceeded` | `PAYMENT` / paymentAttemptId | T4 | Yok | — | — | `orderId`, `paymentAttemptId` |
| `PaymentFailed` | `PAYMENT` / paymentAttemptId | T5 | Yok | — | — | `orderId`, `paymentAttemptId`, `failureCode` |
| `PaymentVoided` | `PAYMENT` / paymentAttemptId | T7 | Yok | — | — | `orderId`, `paymentAttemptId` |
| `PaymentOutcomeUnknown` | `PAYMENT` / paymentAttemptId | T6, T6' | Yok (takibi mutabakat worker'ı yapar) | — | — | `orderId`, `paymentAttemptId`, `reason` (`AUTHORIZE_TIMEOUT` / `STALE_PENDING`), `reconcileDeadlineAt` |
| `InventoryAdjusted` | `INVENTORY` / productId | Admin düzeltme | Yok | — | — | `productId`, `delta`, `reason`, `actorUserId` |

- `aggregate_type` değerleri: `RESERVATION`, `ORDER`, `PAYMENT`, `INVENTORY`.
- `aggregate_id` polimorfiktir; bu yüzden foreign key tanımlanmaz.
- Payload'larda kişisel veri, secret veya ödeme bilgisi bulunmaz. Payload şeması `schema_version` ile sürümlenir.
- **Yazım kuralları (varsayım, OUT-001, 22.12.2026):** Belgede açık olmayan noktalar şöyle uygulandı:
  - Olaylar yalnızca `outbox.application.OutboxWriter` ile yazılır. Writer kendi transaction'ını açmaz (`Propagation.MANDATORY`); iş transaction'ı yoksa hata verir.
  - Katalog kodda `OutboxEventType` enum'udur. `aggregate_type` olay tipinden türetilir; tüm tiplerin ilk `schema_version` değeri `1`'dir.
  - Payload bir JSON nesnesidir. Alan adları tablodaki "Payload (özet)" sütunuyla **birebir** aynıdır; eksik, fazla veya `null` alan reddedilir. Böylece kişisel veri payload'a sızamaz. Alan kümesi değişirse `schema_version` artırılır.
  - Değer biçimi API ile aynıdır: ID'ler UUID string, zamanlar ISO-8601 UTC string (`expiresAt`), miktarlar JSON integer.

### 6.10 Overdue ödemeler ve manuel mutabakat (OPS-005)

**Tanım:**

- **Overdue** = `status = 'UNKNOWN' AND reconcile_deadline_at < clock_timestamp()`.
- Bu, kalıcı bir durum değildir; bir sorgudur. Worker bu kayıtlar için void denemeye devam eder.

**Manuel tetikleme: `POST /api/v1/admin/payments/{paymentAttemptId}/reconcile`**

- **Yetki:** `ADMIN` rolü ve CSRF token'ı gerekir.
- **Kilitlenme ve kontrol:** Kayıt, worker ile aynı lease alanları ve aynı token kuralıyla claim edilir (`locked_by`, `locked_at`, `locked_until`): `WHERE id = :id AND status = 'UNKNOWN' AND (locked_until IS NULL OR locked_until < clock_timestamp())`. Aynı transaction'da audit log `PAYMENT_RECONCILE_TRIGGERED` yazılır. `0` satır dönerse:
  - kayıt yoksa → `404 PAYMENT_NOT_FOUND`;
  - durum `UNKNOWN` değilse → `409 PAYMENT_NOT_RECONCILABLE`;
  - lease başkasındaysa → `409 RECONCILIATION_IN_PROGRESS`.
- **Çağrı:** Deadline geçmemişse `query` (`NOT_FOUND` → aynı ID ile `authorize`), geçmişse `void`. Her çağrıdan önce token kontrollü lease yenilemesi yapılır. Sonuç §6.6'daki tabloya göre uygulanır.
- **Yanıt:** `200 OK` ve `{ paymentAttemptId, outcome: SUCCEEDED | FAILED | VOIDED | STILL_UNKNOWN, nextReconcileAt }`.
- **Sınırlar:** Admin ödemeyi elle `FAILED` yapamaz, stoğu elle serbest bırakamaz ve deadline'ı değiştiremez.
- Tekrarlanan tetikleme güvenlidir; bu yüzden `Idempotency-Key` gerekmez.

**Sorgu:** `GET /api/v1/admin/payments?status=UNKNOWN&overdue=true` overdue listesini döndürür.

**Metrik ve alarm politikası** için bkz. §13.

**Uygulama (OPS-005; varsayımlar 23.12.2026, belge bu noktaları tanımlamıyordu):**

- **Bileşenler:** `payment.application.ManualReconciliation.trigger` → claim transaction'ı (`PaymentAttemptRepository.claimById` + audit) → `PaymentReconciler.reconcile(ClaimedAttempt)`. Durum mantığı tekrarlanmaz: lease yenileme, `query` / `NOT_FOUND` → aynı ID ile `authorize` / `void`, sonuç eşlemesi (§6.6) ve R1 worker'ınkiyle aynı koddur.
- **Claim:** Yukarıdaki SQL'dir; lease süresi worker'ınki (`flashforge.worker.lease`, 30 sn), token `LeaseTokens.next()`. Worker claim'inden farkı `SKIP LOCKED` olmamasıdır: satır o anda kilitliyse (worker'ın claim ifadesi veya bir sonuç transaction'ı) HTTP havuzunun `lock_timeout`'u (2 sn) kadar beklenir ve koşul en son commit edilmiş satırda yeniden değerlendirilir (EPQ). Claim `TransientDbRetryExecutor` ile sarılır; dış çağrılar yeniden denenmez. `next_reconcile_at` henüz gelmemiş olsa da claim yapılır ("hemen tetikler").
- **`0` satır nedenleri** aynı transaction'da kaydın durumu okunarak ayrılır: kayıt yok → `404`; `UNKNOWN` değil → `409 PAYMENT_NOT_RECONCILABLE`; aksi hâlde lease başkasında → `409 RECONCILIATION_IN_PROGRESS`. Hiçbirinde audit yazılmaz.
- **Audit:** `PAYMENT_RECONCILE_TRIGGERED`, `entity_type = PAYMENT_ATTEMPT`, `entity_id = paymentAttemptId`, `metadata = { deadlinePassed, reconcileAttempts }` (claim anındaki değerler; sonuç audit'te değil, attempt'in kendisinde ve logdadır). Correlation ID isteğinkidir; simülatör çağrıları da onu taşır (worker'dan farkı: attempt'in saklı correlation ID'si yerine Admin isteğinin ID'si).
- **Yanıt eşlemesi:** `SUCCEEDED` / `FAILED` / `VOIDED` → `nextReconcileAt = null`. `STILL_UNKNOWN` (R1) → `nextReconcileAt = GREATEST(next_reconcile_at, locked_until)`, yani worker'ın kaydı yeniden alabileceği en erken an. Sonuç yazımı ve R1 de başarısız olursa (`NOT_RECORDED`, kayıt lease'li kalır) yine `STILL_UNKNOWN` döner; `nextReconcileAt` lease'in bitişidir. İşlem sırasında lease başka bir claim'e geçerse (`LEASE_LOST`, yalnızca 30 sn'lik lease dolarsa olabilir) `409 RECONCILIATION_IN_PROGRESS` döner; o noktadan sonra hiçbir şey yazılmamıştır.
- **Thread ve havuz:** Tetikleme HTTP thread'inde ve HTTP havuzunda çalışır; istek en fazla iki simülatör çağrısı (`query` + `authorize`, her biri ≤ 3 sn) kadar sürer. Lease kuralı (ADR-010 §3) HTTP havuzunun `statement_timeout`'u (5 sn) worker'ınkinden (15 sn) kısa olduğu için de sağlanır.
- **Overdue listesi:** `GET /admin/payments?overdue=true` koşulu `status = 'UNKNOWN' AND reconcile_deadline_at < :overdueAt`'tir; `:overdueAt`, listenin salt okunur REPEATABLE READ transaction'ının başında bir kez okunan `clock_timestamp()`'tir (`DatabaseClock`). Böylece sayfa ve `totalElements` hangi kaydın overdue olduğunda anlaşır; deadline'ı tam bu ana eşit olan kayıt overdue değildir. Tek değer `true`'dur (`ApiSpecification.md` §5.5).

### 6.11 Kampanya ve rezervasyon kuralları

**Kampanyasız satış MVP kapsamı dışındadır.** Her rezervasyonun bir kampanyası vardır (`reservations.campaign_id NOT NULL`). Ayrı bir stok mekanizması yoktur: Kampanyanın satılabilir stoğu ürünün `inventory` bakiyesidir. Zamanı çakışan kampanyalar bu bakiyeyi paylaşır.

**Kampanya durumları:**

- Saklanan durumlar: `DRAFT`, `PUBLISHED`, `ENDED`.
- API'nin gösterdiği etkin durum (`effectiveStatus`) bunlardan türetilir: `DRAFT`, `SCHEDULED` (yayında ve başlamadı), `ACTIVE` (yayında ve zaman aralığında), `ENDED` (saklanan durum `ENDED` veya `ends_at` geçmiş).
- Bu sayede kampanya durumunu zamana göre değiştiren ayrı bir worker gerekmez.

**T1 koşulu:**

```sql
c.status = 'PUBLISHED'
AND c.starts_at <= clock_timestamp()
AND clock_timestamp() < c.ends_at
```

Ek olarak ürün `ACTIVE` olmalı ve `campaign_products` tablosunda bulunmalıdır.

**Kampanya fiyatı:**

- `0 < sale_price <= products.unit_price`.
- Kural iki yazma yolunda da uygulanır: kampanya ürünü yazımı ve ürün fiyatı güncellemesi (sona ermemiş `DRAFT`/`PUBLISHED` kampanyalar için). İki yol da ürün satırını kilitler; böylece eşzamanlı yazımlar kuralı delemez (`DatabaseDesign.md` §3.3).

**Erken bitirme:**

- Admin `PUBLISHED → ENDED` geçişini yapabilir. Bu geçiş yeni rezervasyonları engeller.
- Kampanya iptali (`CANCELLED`) MVP kapsamı dışındadır.

**Kampanya sona erdikten sonra:**

- Mevcut `ACTIVE` rezervasyonlar TTL bitene kadar siparişe dönüştürülebilir. T2'de kampanya durumu kontrol edilmez.
- **Gerekçe:** Müşteri, ayrılmış ürünü kampanya fiyatıyla almaya başlamıştır. Stok invariant'ı etkilenmez.

**TTL:**

- `flashforge.reservation.ttl` varsayılan 10 dakikadır; izin verilen aralık 1–30 dakikadır.
- Değer bu aralığın dışındaysa uygulama başlatılmaz (fail-fast).

**Miktar:**

- `flashforge.reservation.max-quantity` varsayılan 5'tir.
- DB kısıtı: `quantity >= 1`. Üst sınır konfigüre edilebilir olduğu için DB'de değil, uygulamada denetlenir.

**Müşteri limiti:**

- `max_quantity_per_customer`: `NULL` = limit yok; dolu ise `> 0`.
- `flashforge.campaign.customer-limit.enabled = false` olduğu sürece Admin API dolu bir değeri `400 VALIDATION_FAILED` ile reddeder. CAM-003 ile (22.12.2026) varsayılan `true` yapıldı; T1 saklanmış limitleri bayraktan bağımsız uygular.
- Uygulama (CAM-003): `campaign.application.CustomerCampaignQuotas` (`hold` T1'de, `release` T3/T5/T7'de; ikisi de `Propagation.MANDATORY`). Limit `NULL` olsa da kota satırı tutulur (varsayım, `DatabaseDesign.md` §3.13); böylece invariant 6 bütün müşteriler için kesin eşitliktir. Limit kontrolü stoktan önce gelir (`ApiSpecification.md` §4.5).

## 7. Frontend mimarisi

Tek bir React + TypeScript uygulamasında iki ayrı route/layout alanı bulunur:

- **Storefront:** Müşterinin ürün, kampanya ve satın alma deneyimi.
- **Admin Dashboard:** Ürün, kampanya, stok, rezervasyon, sipariş, overdue ödeme ve operasyon izleme.

Frontend ayrıntıları `FrontendArchitecture.md` içindedir. Backend güvenlik ve iş kuralları frontend kontrolüne bırakılmaz.

## 8. Transaction sınırları ve kilit sırası

| Use case (§6.0) | Tek transaction içinde | Kilitlenen mevcut satırlar (sırayla) |
|---|---|---|
| T1 rezervasyon | Idempotency claim, (CAM-003) kota upsert, koşullu stok, reservation + item insert, outbox insert, idempotency tamamlama | `idempotency_records` → `customer_campaign_quotas` → `inventory` |
| T2 sipariş | Idempotency claim, rezervasyon `FOR UPDATE`, koşullu geçiş, order + item + attempt insert, outbox insert, idempotency tamamlama | `idempotency_records` → `reservations` |
| T3 expiry | Rezervasyon `FOR UPDATE SKIP LOCKED`, koşullu geçiş, kota, stok, outbox | `reservations` → `customer_campaign_quotas` → `inventory` |
| T4 başarılı (handler/mutabakat) | Attempt kapısı, order, reservation, stok, outbox insert, (handler) olay `PROCESSED` | `payment_attempts` → `orders` → `reservations` → `inventory` → `outbox_events` |
| T5 / T7 başarısız / void | Attempt kapısı, order, reservation, kota, stok, outbox insert, (handler) olay `PROCESSED` | `payment_attempts` → `orders` → `reservations` → `customer_campaign_quotas` → `inventory` → `outbox_events` |
| T6 / T6' belirsiz | Attempt kapısı (T6' ise `FOR UPDATE SKIP LOCKED`), outbox insert, (T6) olay `PROCESSED` | `payment_attempts` → `outbox_events` |
| D0 gönderim kaydı (handler) | Attempt `authorization_started_at` / `authorize_request_count` UPDATE, olay lease yenileme (token kontrollü) | `payment_attempts` → `outbox_events` |
| R1 yeniden zamanlama | Lease kontrollü UPDATE | `payment_attempts` |
| Lease claim (mutabakat / outbox) | Tek ifadelik, tek kayıtlık `UPDATE ... WHERE id = (SELECT ... LIMIT 1 FOR UPDATE SKIP LOCKED)` | Tek tablo |
| Lease yenileme (mutabakat, dış çağrı öncesi) | Token ve süre kontrollü tek UPDATE | `payment_attempts` |
| Manuel mutabakat claim | Lease claim + audit insert | `payment_attempts` |
| Admin stok düzeltme | Idempotency claim, koşullu inventory UPDATE, audit insert, outbox insert, idempotency tamamlama | `idempotency_records` → `inventory` |
| Idempotency cleanup | `DELETE ... WHERE id IN (SELECT ... FOR UPDATE SKIP LOCKED LIMIT 1000)` | `idempotency_records` |

Simülatör çağrısı gibi ağ işlemleri hiçbir zaman açık bir transaction içinde yapılmaz. Her satırın gerçek uygulaması integration testle doğrulanır.

- **Uygulama (INV-003, 23.12.2026):** `inventory.application.InventoryAdjustment`, `IdempotentCommandExecutor` içinde: claim → `UPDATE inventory SET on_hand_quantity = on_hand_quantity + :delta ... WHERE product_id = :productId AND on_hand_quantity + :delta >= reserved_quantity RETURNING ...` → `InventoryAdjusted` olayı → `INVENTORY_ADJUSTED` audit kaydı → yanıt. Olay ve audit yeni satırlardır; aralarındaki sıra global kuralı izler (`outbox_events` → `audit_logs`). `0` satır dönerse ürünün varlığı ayrıca kontrol edilir: yoksa `404 PRODUCT_NOT_FOUND`, varsa `409 INVENTORY_ADJUSTMENT_CONFLICT`; ikisi de claim dahil her şeyi geri alır. Rezervasyonun tuttuğu satırı bekleyen düzeltme, kilit bırakıldıktan sonra koşulu commit edilmiş satırda yeniden değerlendirir (EPQ); `InventoryAdjustmentConcurrencyIT` bunu `pg_stat_activity` ile bekleme doğrulanarak test eder.

**Global kilit sırası kuralı:** Bir transaction birden fazla tabloda **mevcut** satır kilitliyorsa, kilitler her zaman şu sırayla alınır:

`idempotency_records` → `payment_attempts` → `orders` → `reservations` → `customer_campaign_quotas` → `inventory` → `outbox_events` → (`audit_logs` ve diğer yeni satır insert'leri)

**Kuralın uygulanması:**

- Yukarıdaki tablodaki her transaction bu sıranın bir alt dizisini izler. Döngüsel bekleme, yani deadlock, oluşamaz.
- **Yeni satır insert'leri** (order, attempt, outbox, audit) başka transaction'ların beklediği bir kilit oluşturmaz.
  - İstisna: Unique çakışmalar. `orders.reservation_id` çakışması yalnızca aynı rezervasyon için olabilir, ama rezervasyon kilidi bu durumu önceden sıraya koyar.
  - `idempotency_records` insert'i aynı anahtar için bekler. Her transaction bu tabloyu ilk sırada kilitlediği için döngü oluşmaz.
- **FK kontrolleri** referans verilen satırda `FOR KEY SHARE` kilidi alır. Bu kilit, anahtar dışı kolonları değiştiren UPDATE'lerle (`FOR NO KEY UPDATE`) çakışmaz.
- **Tek ürün kuralı** sayesinde her transaction en fazla bir `inventory` satırı ve bir kota satırı kilitler.
- **Çok ürünlü rezervasyon** ileride eklenirse aynı tablodaki satırlar `product_id` sırasıyla kilitlenmelidir.
- **Güvenlik ağı:** `40P01` (deadlock) yine de oluşursa transaction bütünüyle tekrar denenir (§9.4).

## 9. Veritabanı çalışma politikası (ADR-009, ADR-011)

### 9.1 Zaman kaynağı

- Durum kararları ve kalıcı zaman damgaları PostgreSQL sunucu saatinden gelir.
- Kilitli satır kararları `clock_timestamp()`, tarama ve claim sorguları `statement_timestamp()` kullanır.
- `now()` kullanılmaz.
- Uygulama `Clock`'u yalnızca log, metrik ve saf hesaplamalar için kullanılır.

### 9.2 İzolasyon ve rollback

- Kritik transaction'lar READ COMMITTED kullanır. Tasarım üç davranışa dayanır:
  - koşullu UPDATE'in kilit beklemesinden sonra yeniden değerlendirilmesi (EPQ);
  - `ON CONFLICT`'in çakışan transaction'ı bekledikten sonra yeni snapshot ile okuma yapması;
  - `FOR UPDATE`'in en son commit edilmiş satırı döndürmesi.
- `@CommandTransaction` = `@Transactional(isolation = READ_COMMITTED, rollbackFor = Exception.class)`.
- İş hataları `RuntimeException`'dır ve hepsi rollback'e yol açar.
- **Admin listeleri (OPS-001, 23.12.2026):** Sayfa ve toplam iki ayrı okumadır (stok listesinde catalog'dan ürün etiketleri de); ADR-011 Ek'teki salt okunur `REPEATABLE READ` snapshot'ı kullanılır, böylece `totalElements` aynı anda okunan sayfayla tutarlıdır. Salt okunur snapshot kilit beklemez ve `40001` vermez; komutlar READ COMMITTED kalır.

### 9.3 JPA ve JDBC sınırı

- **Yalnızca JDBC ile yazılan tablolar:** `inventory`, `reservations`, `reservation_items`, `orders`, `order_items`, `payment_attempts`, `customer_campaign_quotas`, `idempotency_records`, `outbox_events`, `audit_logs`, `payment_simulator.*`.
- **JPA ile yazılabilen tablolar:** `products`, `campaigns`, `campaign_products`, `users`.
- Bir tabloya iki yoldan yazılmaz.
- Aynı transaction'da JPA yazımından sonra JDBC kullanılacaksa önce `flush()` çağrılır.
- `ddl-auto=validate`, `open-in-view=false`.

### 9.4 Havuzlar, zaman aşımları ve retry

| Havuz | Boyut | `connectionTimeout` | `lock_timeout` | `statement_timeout` |
|---|---|---|---|---|
| HTTP | 20 | 3 sn | 2 sn | 5 sn |
| Worker | 4 | 5 sn | 5 sn | 15 sn |
| Simülatör | 2 | 2 sn | — | 2 sn |

- Her havuzda `idle_in_transaction_session_timeout` 30 sn'dir.
- **Cevap vermeyen veritabanı:** Sunucudaki sınırlar donmuş bir veritabanında işlemez. Bu yüzden ağ beklemesi de sınırlıdır: `socketTimeout` HTTP 7 sn, worker 20 sn, simülatör 5 sn; `connectTimeout` 3 / 5 / 2 sn (ADR-011 Ek 28.12.2026).
- **Havuz ve atomiklik:** Bir transaction'daki tüm JDBC ve JPA işlemleri aynı havuzun aynı bağlantısını kullanır. Worker transaction'ları worker havuzunda, repository'ler değiştirilmeden çalışır (D-11).
- **Retry'a uygun hatalar:** `40P01`, `40001`, `55P03`. Transaction'ın tamamı en fazla 3 kez denenir; bekleme 50 ms × 2^n'dir ve full jitter uygulanır. Retry, transaction sınırının **dışında** yapılır.
- **Retry yapılmayan hatalar:** Havuz zaman aşımı ve `57014`.
- **Retry tükenirse:** `503 SERVICE_BUSY` ve `Retry-After: 1` döner.
- **Neden güvenli:** Retry edilen transaction'ların dış yan etkisi yoktur. Stok veya ödeme etkisi iki kez uygulanamaz.

**Uygulama (BE-006):**

- Havuzlar `flashforge.datasource.{http,worker,simulator}` altında yapılandırılır; oturum zaman aşımları `connection-init-sql` ile her yeni bağlantıda ayarlanır. Simülatör havuzunda da `idle_in_transaction_session_timeout = 30s` vardır (bu bölümdeki "her havuzda" kuralı).
- Uygulama kodu, `JdbcClient`, transaction manager ve Flyway birincil `DataSource`'u kullanır. Bu, `shared.persistence.PoolRoutingDataSource`'tur: bağlantıyı alan thread worker scheduler thread'iyse worker havuzunu, değilse HTTP havuzunu seçer. Transaction bağlantısını başlarken alıp sonuna kadar tuttuğu için bir transaction'ın tüm ifadeleri aynı havuzun aynı bağlantısında çalışır; repository'ler havuzu bilmez (D-11). Worker'ın başka bir thread'e verdiği iş HTTP havuzunu kullanır.
- Worker scheduler (`workerTaskScheduler`, 4 thread) tipine göre enjekte edilmez; worker'lar onu adıyla kullanır. Böylece Spring Boot'un genel uygulama executor'ı yerinde kalır.
- Simülatör havuzunu yalnızca `paymentsimulator` modülü kullanır; o modülün transaction manager'ı ve şeması PAY-001 ve DB-013 ile gelir. JPA eklendiğinde (CAT-001) JPA transaction manager'ı aynı yönlendirici `DataSource` üzerinde kurulur.
- Flyway HTTP havuzuyla çalışır; bu nedenle tek bir migration ifadesi 5 sn `statement_timeout` ve 2 sn `lock_timeout` sınırına tabidir.
- `TransientDbRetryExecutor` aktif bir transaction içinde çağrılırsa reddeder. Her yeniden deneme `flashforge_db_transient_retry_total{sqlstate}` metriğini artırır. `ApiExceptionHandler`; havuz zaman aşımını, `57014`'ü ve denemeleri tükenen geçici hataları `503 SERVICE_BUSY` + `Retry-After: 1` olarak döndürür.

### 9.5 Worker eşzamanlılık bütçesi

Worker'lar ayrı bir `ThreadPoolTaskScheduler` (4 thread) ve worker havuzu (4 bağlantı) kullanır.

| Worker | Poll aralığı | Claim başına kayıt / tur başına üst sınır | Model |
|---|---|---|---|
| Outbox | 500 ms | 1 / 50 | Lease (2 thread); dış çağrı öncesi token kontrollü yenileme |
| Expiry (T3) | 1 sn | 1 / 100 (kayıt başına bir transaction) | `SKIP LOCKED`, tek transaction |
| Stale PENDING (T6') | 30 sn | 1 / 100 | `SKIP LOCKED`, tek transaction |
| Mutabakat | 5 sn | 1 / 20 | Lease; her dış çağrı öncesi token kontrollü yenileme |
| Idempotency cleanup | 5 dk | 1000 | `SKIP LOCKED` delete |
| Gauge yenileme (OPS-002) | 15 sn | — (bean başına bir aggregate sorgu) | Kilitsiz okuma; değer bellekte tutulur |

Lease kullanan worker'larda batch claim yoktur (ADR-010 §3). Throughput tur başına üst sınır ve thread sayısıyla ayarlanır; lease süresi kayıt sayısından bağımsızdır.

**Uygulama (RES-004, OPS-006; varsayımlar 22.12.2026):**

- Her worker `shared.worker.PeriodicWorker` ile `workerTaskScheduler`'a sabit gecikmeli (bir tur bitince aralık kadar sonra) olarak kaydedilir; turlar üst üste binmez. Hata veren tur loglanır, sonraki tur yine çalışır. Ayarlarda `enabled` alanı vardır; `test` profilinde iki worker da kapalıdır.
- **Idempotency cleanup (OPS-006):** `shared.idempotency.IdempotencyCleanupWorker`. Bir tur, §8'deki tek ifadelik `DELETE`'i (`expires_at < statement_timestamp()`, `LIMIT 1000`, `FOR UPDATE SKIP LOCKED`) bir grup `1000`'den az kayıt silene kadar tekrarlar. Her grup kendi transaction'ıdır (transaction dışında tek ifade) ve kendi yeni correlation ID'siyle loglanır (ADR-010 §5). Ayarlar `flashforge.idempotency.cleanup.{enabled,interval,batch-size}` (varsayılan `true`, `5m`, `1000`). "Tur başına üst sınır" bu worker için grup boyutu olarak yorumlandı; tur sayısı sınırlanmadı, çünkü silinen kayıtlar yeniden oluşmaz ve tur kendiliğinden biter.
- §13'teki `flashforge_reservation_expired_total` metriği bu görevlerde eklenmedi; OPS-002'ye bırakıldı. **Güncelleme (OPS-002, 23.12.2026):** `ReservationExpiryWorker` her commit edilmiş T3'ten sonra artırır.
- **Gauge yenileme (OPS-002, 23.12.2026):** `shared.metrics.GaugeRefreshWorker`, veritabanından okunan gauge'ları (`DatabaseGauges` bean'leri: `PaymentGauges`, `OutboxGauges`) `workerTaskScheduler`'da 15 sn'de bir yeniler; tur başına bean başına tek indeksli aggregate sorgu, kilit yok. Ayarlar `flashforge.metrics.gauge-refresh.{enabled,interval}` (`true`, `15s`); `test` profilinde kapalıdır. Bütçe tablosuna eklenen tek iştir; worker havuzundan turda en fazla bir bağlantıyı milisaniyeler için kullanır.
- **Outbox dispatcher (OUT-002 – OUT-004):** `PeriodicWorker`'a `parallelism` eklendi; outbox 2 bağımsız döngüyle çalışır (her döngünün turları üst üste binmez, iki döngü aynı anda çalışabilir). Ayrıntılar §6.8 uygulama notundadır.

## 10. Hata ve kurtarma yaklaşımı

- DB transaction'ı başarısız olursa ilgili tüm DB değişiklikleri geri alınır. İdempotency kaydı da buna dahildir.
- Aynı idempotency key ile tekrar gelen istek, önceki başarılı sonuçla ilişkilendirilir (ADR-007).
- Lease'i dolan worker kaydı yeniden claim edilir. Fencing token, eski sahibin geç yazmasını engeller (ADR-010).
- Retry yalnızca geçici hatalarda uygulanır. Kalıcı iş ve validation hataları otomatik olarak tekrar denenmez.
- **Belirsiz ödeme sonucu kesinleşmeden stok serbest bırakılmaz.** Mutabakatın 15 dakikalık bir deadline'ı vardır; deadline'da void gönderilir. Void başarısız olursa süresiz tekrar denenir ve kayıt overdue olarak izlenir (§6.6, §6.10).
- Gönderimi başlamış ama takılı kalmış `PENDING` ödeme 5 dakika sonra T6' ile kurtarılır. Hiç gönderilmemiş ödeme otomatik olarak kurtarılmaz veya void edilmez; alarm ve OUT-005 replay ile ilerletilir (§6.5).
- Her operasyonel hata, correlation ID ve ilgili aggregate/entity ID ile izlenebilir.
- **API hata biçimi (BE-003):** Katalog yalnızca `shared.error.ErrorCode` içinde tanımlıdır ve testle `ApiSpecification.md` §7'ye eşitliği doğrulanır. İş hataları `BusinessException` ile fırlatılır; mesajı istemciye döndüğü için hassas veri içermez. Spring MVC hataları `ApiExceptionHandler`, MVC dışında kalanlar (ör. filtre hatası) `ApiErrorController` ile aynı biçimde döner. `503 SERVICE_BUSY` eşlemesi `BE-006`'dadır.
- **Correlation ID (BE-005):** `shared.correlation.CorrelationIdFilter` her HTTP isteğinde ID'yi belirler (`ApiSpecification.md` §2), yanıt header'ına ve SLF4J MDC'ye (`correlationId`) koyar, istek bitince MDC'den siler. MDC thread'e bağlıdır; başka thread'e otomatik taşınmaz. Worker'lar kayıttaki `correlation_id` değerini `CorrelationId.resolve` ile çözüp MDC'ye kendileri koyar ve işi bitirince siler (ADR-010 §5).
- **Phase 2 sınırı:** Outbox dispatcher'ı (OUT-002, OUT-003) Phase 2'de yoktur. `ReservationCreated` ve `ReservationExpired` olayları `PENDING` kalır ve birikir; hiçbir kod onları `PROCESSED` yapmaz. Dispatcher geldiğinde birikme §6.8'deki claim döngüsüyle işlenir. Bu nedenle Phase 2 production-ready değildir.
  - **22.12.2026 (OUT-002 – OUT-004):** Dispatcher eklendi; handler'ı olmayan tiplerin olayları `PROCESSED` yapılır. `OrderCreated`, handler'ı (PAY-002) kaydedilene kadar claim edilmez ve `PENDING` kalır (§6.8 uygulama notu).
  - **22.12.2026 (PAY-001, PAY-002):** `OrderCreated` handler'ı kaydedildi; birikmiş ve yeni `OrderCreated` olayları claim edilir ve ödeme başlatılır. Başlangıçtaki "handler'ı olmayan tip" uyarısı artık loglanmaz. `UNKNOWN` attempt'ler mutabakat (PAY-003) gelene kadar `UNKNOWN` kalır ve stokları rezerve kalır.

## 11. Ölçekleme yaklaşımı

- Yatay ölçekleme, uygulamanın birden fazla instance'ı ile yapılır. Üç instance'ın tek PostgreSQL'de doğru çalıştığı, ikisi iş ortasında öldürülerek sınandı (ADV-003, 29.12.2026; `TestingStrategy.md` §8). Hız kazancı ölçülmedi.
- Worker'ların farklı instance'larda güvenle çalışması `SKIP LOCKED`, lease ve durum kapılarıyla sağlanır. Lider seçimi gerekmez.
- Bağlantı bütçesi instance başına 26'dır. PostgreSQL `max_connections` buna göre ayarlanır.
- Performans darboğazı ölçülmeden Redis veya Kafka eklenmez. PostgreSQL ana doğruluk kaynağı olarak kalır.

## 12. Güvenlik ve güven sınırları (ADR-012)

- **Uygulama (SEC-003):** `identity.api.AuthController` `/api/v1/auth/{csrf,login,logout,me}` endpoint'lerini sunar. Girişte oturum ID'si ve CSRF token'ı yenilenir; istemci ardından `auth/csrf`'i yeniden çağırır. Oturumdaki principal adı kullanıcı ID'sidir (`principal_name` 100 karakterdir), parola hash'i oturuma yazılmaz. Başka modüller kimliği `identity.application.CurrentUser`'dan alır. `enabled = false` yapılan kullanıcının açık oturumu süresi dolana kadar geçerli kalır.
- **Actuator (OPS-002, 23.12.2026; OPS-003, 24.12.2026):** `health`, `metrics` ve (OPS-003'ten beri) `prometheus` açıktır. Ana portta `/actuator/prometheus` da `ADMIN` ister. Prometheus scrape'i yalnızca ayrı scrape dinleyicisinde (`flashforge.metrics.scrape.*`, varsayılan `127.0.0.1:8081`, Compose'ta yayınlanmaz) oturumsuz geçer: o port yalnızca `GET /actuator/prometheus` yanıtlar, diğer her şeye gövdesiz `404` döner. Bu istek kendi security chain'ine düşer (CSRF ve oturum yok) ve isteğin geldiği soketin portuyla eşlenir (ADR-013). Aşağıdaki OPS-002 kuralları ana port için aynen geçerlidir.
- **Actuator kuralları (OPS-002):** Yalnızca `health` ve `metrics` açıktı. `/actuator/health` herkese açıktır ve detay göstermez (`show-details: never`); `/actuator` altındaki diğer her yol, `metrics` dahil, `ADMIN` oturumu ister (anonim `401`, `CUSTOMER` `403`). Kural "health dışındaki her şey"dir; ileride açılan bir endpoint kazara herkese açık olmaz ve anonim istemci hangi endpoint'lerin var olduğunu öğrenemez (açılmamış endpoint'ler yalnızca Admin'e `404` döner).
- **Uygulama (SEC-002):** `identity.infrastructure.SecurityConfiguration`. `/api/**` altında varsayılan kimlik zorunludur; yalnızca `GET` ürün, kampanya ve `auth/csrf` ile `POST auth/login` açıktır, `/api/v1/admin/**` `ADMIN` ister. Bütün controller'lar `/api/v1` altında olmalıdır. CSRF `csrf.spa()` ile yapılandırılır (`XSRF-TOKEN` cookie → `X-XSRF-TOKEN` header). `401`/`403` yanıtları ortak hata biçimiyle döner. Oturum cookie'si `HttpOnly`, `SameSite=Lax`; `prod` profilinde `Secure`.
- **API dokümanı (BE-004, 24.12.2026):** `/v3/api-docs` ve Swagger UI security chain'de `/api` ve `/actuator` dışında kaldığı için kuralsız geçer; bu yüzden varsayılan ve `prod` yapılandırmasında hiç yoktur (`404`). Yalnızca `api-docs` (yerel) ve `test` profilleri açar; `prod` ile birlikte açılırsa uygulama başlamaz. Dokümandaki erişim kuralları gerçek security chain'e sorularak üretilir (`shared.openapi`, `ApiSpecification.md` §9).
- Kimlik doğrulama: Spring Session JDBC + `HttpOnly` / `SameSite=Lax` (production'da `Secure`) oturum cookie'si.
- CSRF: `CookieCsrfTokenRepository` (`XSRF-TOKEN` cookie → `X-XSRF-TOKEN` header).
- Frontend ile API aynı origin'den sunulur; CORS yapılandırması gerekmez.
- Roller: `CUSTOMER`, `ADMIN`. Admin endpoint'leri `ROLE_ADMIN` gerektirir.
- **Principal kaynağı:** Müşteri kimliği yalnızca `SecurityContext`'ten alınır. İstemciden gelen `customerId` değerine güvenilmez; API'de böyle bir alan yoktur.
- **Sahiplik:** Müşteri sorguları `customer_id = :principalId` koşuluyla çalışır. Kayıt kullanıcıya ait değilse `404` döner.
- Storefront'tan gelen fiyat, indirim veya stok hesabına güvenilmez; backend bunları kendi kayıtlarından hesaplar.
- Payment simulator dış dünyaya gerçek ödeme isteği göndermez.
- Secret ve hassas veri loglanmaz.
- **Trace verisi (OPS-004, ADR-013):** Span'lerde parola, oturum ID'si, CSRF token'ı, cookie, istek gövdesi ve kişisel veri (müşteri ID'si dahil) bulunmaz. Span öznitelikleri: HTTP için Boot'un varsayılanları (metot, URI şablonu, durum, yol), iş span'leri için `outcome`, olay tipi ve kayıt ID'leri (rezervasyon, olay, attempt), her span için `flashforge.correlation_id`. Gelen `traceparent` devam ettirilir; giden çağrı yoktur. `TracingIT` sızıntı olmadığını oturum cookie'si, CSRF token'ı, parola ve istek gövdesiyle karşılaştırarak test eder.

## 13. Gözlemlenebilirlik: zorunlu metrikler ve alarmlar (OPS-001, OPS-002, OPS-005)

| Metrik | Tip | Alarm (PROPOSED) |
|---|---|---|
| `flashforge_payment_reconciliation_overdue` | Gauge (overdue sayısı) | > 0, 10 dk boyunca → warning |
| `flashforge_payment_reconciliation_overdue_oldest_age_seconds` | Gauge | > 3600 → critical |
| `flashforge_payment_stale_pending_recovered_total` | Counter | 15 dk içinde artış → warning (outbox veya handler sorunu) |
| `flashforge_outbox_oldest_pending_age_seconds` | Gauge | > 120 → warning; > 240 → critical |
| `flashforge_payment_not_dispatched_oldest_age_seconds` | Gauge (en eski A0 attempt'in yaşı, §6.5.3) | > 120 → warning; > 300 → critical (otomatik void olmadığı için insan devreye alınır) |
| `flashforge_payment_reauthorize_total` | Counter (mutabakatta `NOT_FOUND` → aynı ID ile `authorize`) | Bilgi amaçlı; normal yükte ~0 |
| `flashforge_outbox_dead_letter_total` | Counter | Artış → warning |
| `flashforge_worker_lease_lost_total` | Counter | Sürekli artış → lease/timeout ayarı incelenir |
| `flashforge_db_transient_retry_total{sqlstate}` | Counter | Bilgi amaçlı |
| `flashforge_http_service_busy_total` | Counter | Yük testinde izlenir |
| `flashforge_reservation_expired_total`, `flashforge_inventory_reserved{product}` | Counter / Gauge | Bilgi amaçlı |

Alarm eşikleri ilk benchmark'tan sonra gözden geçirilir (PERF raporu).

**Uygulama (OPS-002, OPS-005; kararlar ve varsayımlar 23.12.2026):**

- **Erişim kararı:** Metrikler Micrometer meter'ları olarak kodda kaydedilir ve `/actuator/metrics` (JSON) ile okunur; bu endpoint mevcut security chain'de `ADMIN` oturumu ister (§12). Seçilmeyen seçenekler: ayrı management portu (ikinci bir dinleyici ve ağ kuralı gerektirir, testi zorlaşır, güvenlik yine ağa bağlı kalır); `/actuator/prometheus` (`micrometer-registry-prometheus` bağımlılığı gerekir ve Prometheus `ProjectTechnology.md` §7'de DEFERRED'dır). **Yeni bağımlılık eklenmedi**; Micrometer Actuator ile zaten geliyordu. Prometheus scrape'i (oturumsuz istemci) OPS-003'te kullanıcı onayıyla eklenecektir; o zaman scrape yolu için ayrı bir kimlik doğrulama veya ayrı port kararı verilmelidir.
- **İsimler:** Micrometer adı noktalıdır, Prometheus adı alt çizgili ve sayaçlarda `_total` eklidir (ör. `flashforge.outbox.dead.letter` ↔ `flashforge_outbox_dead_letter_total`; `...age.seconds` gauge'ları `seconds` birimiyle kaydedilir). Sayaçlar başlangıçta `0` ile kaydedilir (`db.transient.retry` üç retry SQLSTATE'i ve `worker.lease.lost` iki worker etiketi için); böylece hiç olay olmamış bir metrik de listede görünür.
- **Gauge yenileme stratejisi:** Veritabanından okunan gauge'lar istek thread'inde sorgu çalıştırmaz. Değerler bellekte tutulur (`shared.metrics.CachedGauge`) ve `GaugeRefreshWorker` tarafından worker scheduler'da, worker havuzuyla 15 sn'de bir yenilenir (§9.5). Gerekçe: scrape veya Admin isteği sırasında yavaşlayan bir veritabanı HTTP havuzunun (20) bağlantılarını tutamaz ve metrik isteği beklemez. Bedeli: değer en fazla 15 sn + bir sorgu eskidir; alarm eşikleri dakikalarla ifade edildiği için yeterlidir. Yenileme hata verirse gauge son değerini korur ve uyarı loglanır. `flashforge_payment_not_dispatched_oldest_age_seconds` PAY-004'teki gibi T6' worker'ının her turunun sonunda (30 sn) yenilenmeye devam eder.
- **Sorgular:** Overdue sayısı ve en eski yaş tek ifadedir: `count(*)` ve `statement_timestamp() - min(reconcile_deadline_at)`, `WHERE status = 'UNKNOWN' AND reconcile_deadline_at < statement_timestamp()` (`ix_payment_attempts_unknown_deadline`; tarama olduğu için `statement_timestamp()`, §9.1). **`..._overdue_oldest_age_seconds` = en eski overdue kaydın deadline'ının üzerinden geçen süre (varsayım)**; `UNKNOWN` başlangıcından değil. Outbox yaşı: `statement_timestamp() - min(next_attempt_at)`, `WHERE status IN ('PENDING', 'RETRY_SCHEDULED') AND next_attempt_at <= statement_timestamp()` (`ix_outbox_events_due`'nun ilk girdisi). **`flashforge_outbox_oldest_pending_age_seconds` = vadesi gelmiş en eski olayın vadesinden beri dispatcher'ı bekleme süresi (varsayım)**; yeni bir olay için yaşıdır, `RETRY_SCHEDULED` bir olay için retry zamanından beri geçen süredir; `DEAD_LETTER` ve `PROCESSED` sayılmaz (dead letter için ayrı sayaç vardır).
- **Kaynakları:** `stale_pending_recovered` (T6' commit'inden sonra), `reauthorize` ve `worker_lease_lost{worker="reconciliation"}` (mutabakat, manuel tetikleme dahil), `worker_lease_lost{worker="outbox"}` ve `outbox_dead_letter` (dispatcher), `db_transient_retry{sqlstate}` (`TransientDbRetryExecutor`, her yeniden denemede), `http_service_busy` (`ApiExceptionHandler`, her `503 SERVICE_BUSY` yanıtında), `reservation_expired` (her commit edilmiş T3).
- **`flashforge_inventory_reserved{product}` eklenmedi:** Ürün başına bir zaman serisi demektir ve ürün sayısının üst sınırı yoktur (sınırsız kardinalite). Ürün bazında ayrılmış stok `GET /admin/inventory` ile okunur; toplam bir gauge gerekirse OPS-003'te değerlendirilir. HTTP istek sayısı ve gecikmesi, iki havuzun kullanımı ve JVM metrikleri Spring Boot/Micrometer'ın hazır meter'larıdır (`http.server.requests`, `hikaricp.*`, `jvm.*`) ve aynı endpoint'ten okunur.
- **Alarm kuralları (PROPOSED; 24.12.2026'dan beri `infrastructure/observability/prometheus/alerts.yml` dosyasında, OPS-003; tablo aynı kuralların özetidir):**

| Alarm | İfade (PromQL) | Süre | Önem |
|---|---|---|---|
| Overdue ödeme var | `flashforge_payment_reconciliation_overdue > 0` | 10 dk | warning |
| Overdue ödeme çok eski | `flashforge_payment_reconciliation_overdue_oldest_age_seconds > 3600` | — | critical |
| Stale PENDING kurtarıldı | `increase(flashforge_payment_stale_pending_recovered_total[15m]) > 0` | — | warning |
| Outbox gecikmesi | `flashforge_outbox_oldest_pending_age_seconds > 120` / `> 240` | 1 dk | warning / critical |
| Gönderilmemiş ödeme | `flashforge_payment_not_dispatched_oldest_age_seconds > 120` / `> 300` | — | warning / critical |
| Dead letter | `increase(flashforge_outbox_dead_letter_total[5m]) > 0` | — | warning |
| Lease kaybı sürekli (eşik varsayım) | `increase(flashforge_worker_lease_lost_total[15m]) > 5` | 15 dk | warning |

Gauge'lar en fazla 15–30 sn eski olduğu için kısa `for` süreleri anlamlı değildir. Eşikler ilk benchmark'tan sonra gözden geçirilir.

**Uygulama (OPS-003, OPS-004; kararlar 24.12.2026, ADR-013):**

- **Scrape:** `micrometer-registry-prometheus` eklendi (Boot BOM). Prometheus uygulamayı ayrı scrape dinleyicisinden (`app:8081`, Compose ağı) 15 sn'de bir okur (§12). OPS-002'deki "ayrı port seçilmedi" kararı yalnızca `/actuator/metrics` için geçerliydi; Boot'un tüm actuator'ı taşıyan `management.server.port`'u yine kullanılmadı, onun yerine yalnızca scrape için ikinci bir connector açıldı.
- **İş metrikleri Micrometer `Observation` ile:** Bir observation hem span hem timer'dır. `outcome` sabit bir kümeden gelir. Kayıt ID'leri yalnızca span özniteliğidir; metrik etiketlerinde müşteri, ürün, rezervasyon veya istek ID'si yoktur (`MetricsScrapeIT` scrape çıktısında bunu arar). Her timer'a Micrometer `error` etiketini ekler (`none` veya exception sınıfı). İş kuralı reddi (`BusinessException`) span hatası sayılmaz.

| Prometheus adı | Kaynak | Etiketler |
|---|---|---|
| `flashforge_reservation_create_seconds_count` | `ReservationController`, retry'lar dahil istek başına bir | `outcome` = `created`, `replayed`, `insufficient_stock`, `limit_exceeded`, `campaign_not_active`, `refused`, `busy`, `error` |
| `flashforge_order_create_seconds_count` | `OrderController` | `outcome` = `created`, `replayed`, `reservation_expired`, `reservation_not_active`, `refused`, `busy`, `error` |
| `flashforge_inventory_reserve_seconds_count` | `InventoryService.reserve` | `outcome` = `reserved`, `insufficient_stock`, `refused`, `busy`, `error` |
| `flashforge_reservation_expiry_seconds_count` | `ReservationExpiryWorker`, birim başına | `outcome` = `expired`, `unchanged`, `none_due`, `failed` |
| `flashforge_reservation_expiry_runs_total` | `ReservationExpiryWorker`, tur başına | `result` = `success`, `failure` (bir rezervasyon bitirilemediyse veya tur hatayla durduysa) |
| `flashforge_outbox_dispatch_seconds_count` | `OutboxDispatcher`, olay başına | `event_type` (katalog, §6.9), `outcome` = `processed`, `retry_scheduled`, `dead_letter`, `lease_lost`, `not_recorded` |
| `flashforge_payment_reconciliation_seconds_count` | `PaymentReconciler.reconcile`, attempt başına | `phase` = `query`, `void`; `outcome` = `succeeded`, `failed`, `voided`, `still_unknown`, `lease_lost`, `not_recorded`, `error` |
| `http_server_requests_seconds_*` | Boot | `method`, `uri` (şablon), `status`, `outcome`, `exception`; sabit kovalar 5 ms – 10 sn (`management.metrics.distribution.slo`) |
| `hikaricp_connections_{active,idle,pending,max}`, `hikaricp_connections_timeout_total` | Boot | `pool` = `flashforge-http`, `flashforge-worker`, `flashforge-simulator` (ADR-011) |
| `jvm_*`, `process_*` | Boot | — |

- **`/actuator/**` gözlemlenmez:** Scrape ve health istekleri `http_server_requests` ve trace üretmez (`ObservationPredicate`).
- **Dashboard:** `infrastructure/observability/grafana/dashboards/flashforge-backend.json` (Grafana'ya dosyadan provision edilir, UI'dan değiştirilmez). İçerik: istek hızı, p50/p95/p99, 4xx/5xx, `503 SERVICE_BUSY`, rezervasyon/sipariş/stok sonuçları, üç havuz (aktif, boşta, bekleyen, timeout), worker'lar (expiry, outbox, mutabakat, lease kaybı), overdue ödeme sayısı ve yaşı, outbox en eski bekleyen yaşı ve dead letter, JVM heap/GC/thread.
- **Tracing (OPS-004):** Micrometer Tracing + OpenTelemetry bridge + OTLP/HTTP exporter. Propagation yalnızca W3C. İş span'leri `reservation create` → `inventory reserve`, `order create`, `outbox dispatch`, `payment reconciliation`, `reservation expiry`. Worker birimleri kendi trace'ini başlatır; `outcome=none_due` span'leri export edilmez. Spring Security span'leri kapalıdır. JDBC span'i yoktur (ADR-013 §5). Log deseni: `[correlationId] [traceId,spanId]`.
- **Correlation ID ↔ trace ID:** Correlation ID iş/istek kimliğidir (BE-005); olaylarda ve kayıtlarda saklanır, worker birimine taşınır. Trace ID yalnızca bir trace'in span'lerini bağlar. Bir istek ile ondan doğan worker trace'leri Tempo'da `flashforge.correlation_id` özniteliğiyle bulunur (ör. TraceQL `{span.flashforge.correlation_id="..."}`). Correlation ID baggage olarak yayılmaz.
- **Yapılandırma:** `FLASHFORGE_TRACING_EXPORT_ENABLED` (varsayılan `false`), `FLASHFORGE_TRACING_OTLP_ENDPOINT` (varsayılan `http://localhost:4318/v1/traces`), `FLASHFORGE_TRACING_SAMPLING_PROBABILITY` (varsayılan `0.1`). Compose'taki app container'ı Tempo'ya `1.0` ile gönderir. Export arka planda batch'lerle yapılır; collector çalışmıyorsa log'a hata yazılır, istek etkilenmez (24.12.2026'da Tempo durdurularak denendi).

## 14. Kabul edilen değerler ve alternatifleri

> 21.12.2026: Bir ADR'nin kapsamındaki satırlar (kimlik doğrulama, CSRF, idempotency saklama, stale PENDING, `NOT_FOUND`, lease, mutabakat deadline, void retry, `VOIDED`, manuel operasyon, event handler modeli) **ACCEPTED**'tır. ADR'ye bağlı olmayan satırlar (rezervasyon TTL, `POST /orders` yanıtı, rezervasyon miktarı, kampanyasız satış, kampanya durumu, müşteri başına limit) da kullanıcı tarafından onaylandı (**ACCEPTED**, PL-004). Müşteri başına limit Phase 3'te uygulanacaktır (CAM-003).

| Konu | Kabul edilen | Alternatifler | Ödünleşim |
|---|---|---|---|
| Rezervasyon TTL | 10 dk (izinli aralık 1–30) | 5 dk; 15 dk | Kısa TTL stoğu hızlı geri kazandırır ama ödeme adımına baskı yapar; uzun TTL stoğu kilitler |
| Kimlik doğrulama | Spring Session JDBC + HttpOnly cookie (ADR-012) | JWT bearer; bellek içi oturum | JWT iptal ve XSS riski taşır; bellek içi oturum çok instance'ta çalışmaz |
| CSRF | `CookieCsrfTokenRepository` | Synchronizer token (form); yalnızca SameSite | SPA için uygun; yalnızca SameSite eski tarayıcılarda yetersiz |
| `POST /orders` yanıtı | `201 Created` + `Location` | `202 Accepted` | Sipariş kaydı oluşmuştur; ödemenin asenkron olduğunu `paymentStatus` alanı gösterir |
| Idempotency saklama süresi | 24 saat | 1 saat; 7 gün | Uzun süre tabloyu büyütür; kısa süre geç retry'ı korumasız bırakır |
| Stale PENDING eşiği | 5 dk, `authorization_started_at`'tan itibaren; yalnızca gönderimi başlamış attempt'ler | 2 dk; 15 dk; `created_at`'tan ölçmek (önceki tasarım) | `created_at` outbox birikmesinde gönderilmemiş ödemeleri void'e götürür; `authorization_started_at` bunu önler ama A0 için alarm + manuel replay gerektirir |
| Deadline öncesi `NOT_FOUND` | Aynı ID ile yeniden `authorize` | Yalnızca `query` ile beklemek; hemen `void` | Bekleme belirsizliği deadline'a kadar uzatır; hemen void gereksiz satış kaybıdır; yeniden `authorize` simülatör idempotency'sine dayanır |
| Lease modeli | Tek kayıt claim + dış çağrı öncesi token kontrollü senkron yenileme; lease 30 sn | Küçük batch + yenileme; heartbeat thread'i | Batch kayıtları başka worker'ın lease'i altında bekletir; heartbeat ayrı thread ve takılı çağrıyı canlı gösterme riski getirir (ADR-010) |
| Mutabakat deadline | 15 dk | 5 dk; 60 dk | Kısa deadline geç onaylanan ödemeleri kaçırır; uzun deadline stoğu tutar |
| Void retry | 5 dk ± %20, süresiz | Sabit 1 dk; üst sınır + manuel | Süresiz retry stok güvenliğini korur; overdue alarmı insanı devreye alır |
| Rezervasyon miktarı | En fazla 5 (konfigüre edilebilir) | 1; 10 | Büyük değer, sıcak üründe az kişiye çok stok verir |
| Kampanyasız satış | MVP dışı | Ayrı stok yolu | İkinci stok mekanizması invariant'ı karmaşıklaştırır |
| Ödeme `VOIDED` durumu | Ayrı terminal durum | `FAILED` + `failure_code` | Ayrı durum denetimde netlik sağlar; ama durum sayısı artar |
| Manuel operasyon | Yalnızca mutabakatı tetikleme | Zorla `FAILED`; stok serbest bırakma | Zorlama kanıtsız karar verir ve satılmış stoğu serbest bırakabilir |
| Kampanya durumu | Saklanan `DRAFT` / `PUBLISHED` / `ENDED` + türetilmiş etkin durum | Zamanla durum değiştiren worker | Türetme ek worker ve yarış gerektirmez |
| Event handler modeli | Uygulama içi handler; katalog §6.9 | Broker (ADV-002) | Ölçüm öncesi ek altyapı gerekmez |
| Müşteri başına limit | Kota tablosu + atomik upsert (CAM-003) | Rezervasyon sayımı | Sayım yöntemi eşzamanlı isteklerde limiti aşar |
| Kafka / Redis | DEFERRED | — | Ölçüm sonrası ADR ile değerlendirilir |

## 15. Karar kayıtları (ADR)

| ADR | Konu | Durum |
|---|---|---|
| ADR-001 | Backend: Java + Spring Boot | Accepted (başlangıç kararı) |
| ADR-002 | Modular Monolith | Accepted |
| ADR-003 | Stok doğruluğunda PostgreSQL tek otorite | Accepted |
| ADR-004 | Frontend stack ve iki arayüz | Accepted (başlangıç kararı) |
| ADR-005 | Broker öncesi PostgreSQL Outbox | Accepted for MVP |
| ADR-006 | Birleşik durum makinesi, mutabakat ve takılı ödeme kurtarma | Accepted (21.12.2026) |
| ADR-007 | Idempotency kaydının semantiği | Accepted (21.12.2026) |
| ADR-008 | Ödeme simülatörünün atomik durum makinesi | Accepted (21.12.2026) |
| ADR-009 | Durum kararlarında zaman kaynağı: PostgreSQL sunucu saati | Accepted (21.12.2026) |
| ADR-010 | Worker sahiplenme ve lease modeli | Accepted (21.12.2026) |
| ADR-011 | Persistence sınırları ve veritabanı çalışma politikası | Accepted (21.12.2026) |
| ADR-012 | Kimlik doğrulama: Spring Session JDBC + HttpOnly cookie | Accepted (21.12.2026) |
| ADR-013 | Gözlemlenebilirlik: ayrı scrape dinleyicisi, Micrometer Tracing, yerel Prometheus/Grafana/Tempo | Accepted (24.12.2026) |

> ADR-001–005'in durumu dosyalarındaki ifadeye göre listelenmiştir. Bu revizyonda bu ADR'lerin durumu değiştirilmemiştir.
