# FlashForge — Testing Strategy

**Doküman durumu:** Taslak / Planlama
**Sürüm:** 0.5 (21.12.2026: C-07 – C-13, L-12, A-09, D-11, O-18 eklendi; C-03, C-05 ve §9 güncellendi. v0.4: R-14 – R-17, P-08 – P-11, O-14 – O-17 eklendi; R-03, P-01 – P-05 güncellendi; O-13 kaldırıldı)
**Son güncelleme:** 21.12.2026

> Test kimlikleri (`I-01`, `L-07` vb.) görev kabul kriterlerinde ve `ProjectToDoList.md`'de bu belgeye referans vermek için kullanılır. ADR-006–ADR-012'ye dayanan beklentiler 21.12.2026 itibarıyla **ACCEPTED**'tır.

## 1. Test hedefleri

FlashForge testlerinin asıl amacı, endpoint'lerin cevap verdiğini göstermek değildir. Stok, rezervasyon, sipariş ve ödeme akışlarının eşzamanlılık ve hata koşullarında da iş kurallarını koruduğunu kanıtlamaktır.

**Öncelik sırası:**

1. Veri tutarlılığı ve overselling olmaması.
2. Idempotency ve tekrarlanan isteklerin güvenli yönetimi.
3. Rezervasyon, sipariş ve ödeme durum geçişlerinin doğruluğu.
4. Transaction rollback ve Outbox atomikliği.
5. Worker lease, retry ve crash recovery.
6. API sözleşmesi, kimlik ve sahiplik kontrolü.
7. Yük ve performans davranışı.
8. Frontend kullanıcı akışları.

## 2. Test piramidi

| Seviye | Araç | Ne doğrulanır? |
|---|---|---|
| Unit | JUnit 5, Mockito | Domain kuralları, backoff/jitter hesabı, validator'lar |
| Repository / integration | Spring Boot Test + Testcontainers PostgreSQL | SQL, transaction, constraint, kilit, migration |
| API integration | MockMvc veya Spring test client + PostgreSQL | HTTP sözleşmesi, validation, hata eşlemesi, auth, CSRF |
| Concurrency | JUnit + gerçek PostgreSQL + bariyer/latch | Eşzamanlı rezervasyon, yarışlar, invariant'lar |
| Worker / fault | Integration test + chaos decorator + test hook'ları | Lease, retry, çökme sonrası kurtarma, idempotent handler |
| Load | k6 | Throughput, latency, hata oranı, doygunluk |
| Frontend component | Vitest + React Testing Library | Form ve UI durumları |
| E2E | Playwright | Storefront ve Admin uçtan uca akışları |

## 3. Kritik iş invariant testleri

### 3.1 Stok ve durum invariant'ları

Her concurrency, worker ve fault testinin sonunda şu koşullar doğrulanır:

- `on_hand_quantity >= 0`, `reserved_quantity >= 0`, `reserved_quantity <= on_hand_quantity`.
- Ürün bazında `reserved_quantity` = durumu {`ACTIVE`, `PAYMENT_PENDING`} olan rezervasyonların miktar toplamı.
- Kesinleşmiş satış miktarı, başlangıç stoğu ile net Admin düzeltmelerinin toplamını aşmaz.
- `Architecture.md` §6.0'daki varlıklar arası invariant'lar 1–6 sağlanır. Özellikle: `RELEASED` ⇔ `PAYMENT_FAILED` ⇔ {`FAILED`, `VOIDED`}.
- (CAM-003) `held_quantity` = {`ACTIVE`, `PAYMENT_PENDING`, `CONFIRMED`} rezervasyonların toplamı.
- Simülatörde `SUCCEEDED` olan her attempt çekirdekte de `SUCCEEDED`'dır. Simülatörde `VOIDED` olan hiçbir attempt çekirdekte `SUCCEEDED` değildir.

Bu kontroller ortak bir `InvariantAssertions` yardımcısıyla yapılır. DB CHECK kısıtları tek başına yeterli kabul edilmez.

### 3.2 Eşzamanlı overselling testi (TEST-003)

- Başlangıç stoğu kontrollü bir değerdir (ör. 100).
- Stoktan fazla talep üreten çok sayıda istek aynı bariyerden serbest bırakılır. İstekler farklı müşterilerden ve farklı idempotency anahtarlarıyla gelir.
- Başarılı rezervasyonların toplam miktarı 100'ü geçmez ve §3.1 invariant'ları korunur.
- Test gerçek PostgreSQL üzerinde çalışır. H2 veya mock repository yeterli değildir.

### 3.3 Idempotency testleri (ADR-007)

| ID | Senaryo | Beklenen |
|---|---|---|
| I-01 | Aynı anahtar + aynı body iki kez | Aynı `201`, `Idempotent-Replayed: true`; `Location` yeniden üretilmiş; tek rezervasyon |
| I-02 | Aynı anahtar + farklı body | `409 IDEMPOTENCY_KEY_REUSED`; iş etkisi yok |
| I-03 | Stok yokken istek → `409 INSUFFICIENT_STOCK` | `idempotency_records` tablosunda kayıt **yok**; stok ve Outbox değişmemiş (rollback kanıtı) |
| I-04 | I-03'ten sonra stok serbest kalır, aynı anahtar + aynı body | İstek **yeniden çalışır** ve `201` döner; tam olarak bir rezervasyon |
| I-05 | Commit öncesi beklenmeyen hata (test hook'u) | Kayıt yok; tekrar istek normal işlenir |
| I-06 | Eşzamanlı aynı anahtar + aynı body (bariyer) | Tam olarak bir iş etkisi; diğer istekler aynı yanıtı replay olarak alır |
| I-07 | Eşzamanlı aynı anahtar; ilk transaction rollback olur | İkinci istek normal işlenir |
| I-08 | Şema testi | `state` kolonu yok; unique `(scope, principal_id, idempotency_key)` var |
| I-09 | `Idempotency-Key` yok / 256 karakter / geçersiz karakter | `400 IDEMPOTENCY_KEY_MISSING` / `400 IDEMPOTENCY_KEY_INVALID` / `400 IDEMPOTENCY_KEY_INVALID` |
| I-10 | İki farklı kullanıcı aynı anahtarı kullanır | İki bağımsız iş etkisi; replay karışmaz |
| I-11 | **DB seviyesi:** Ham SQL ile, tamamlanmamış bir kayıt (yanıt alanları NULL) insert edilip commit edilir | Commit, deferred constraint trigger tarafından reddedilir |
| I-12 | **DB seviyesi:** Aynı transaction'da insert + tamamlama + commit | Commit başarılı (trigger satırın güncel hâlini görür) |
| I-13 | Cleanup: süresi dolmuş ve dolmamış kayıtlar | Yalnızca süresi dolmuş kayıtlar silinir; silinmeden önce süresi dolmuş kayıt hâlâ replay edilir |
| I-14 | `POST /orders` replay'i | Aynı `orderId`; ikinci bir order, attempt veya `OrderCreated` oluşmaz |
| I-15 | `503 SERVICE_BUSY` sonrası aynı anahtarla tekrar | Normal işlenir; tek iş etkisi |

**Kapsam eşlemesi (TEST-004, 23.12.2026).** Aşağıdaki sınıflar `backend/src/test/java/com/flashforge/` altındadır. Her senaryonun sahibi, onu ilk yazan görevin testidir; TEST-004 bu testleri tekrar yazmadı, her kimliğin gerçek bir testle karşılandığını doğruladı.

| ID | Test (sınıf#metot) |
|---|---|
| I-01 | `reservation/ReservationIT#i01TheSameRequestAgainIsReplayed` |
| I-02 | `reservation/ReservationIT#i02TheSameKeyWithDifferentContentIsRefused`; siparişte `order/OrderIT#theSameKeyForAnotherReservationIsRefused` |
| I-03, I-04 | `reservation/ReservationIT#i03i04AFailedRequestLeavesNoRecordAndRunsAgain` |
| I-05 | `reservation/ReservationIT#i05AnUnexpectedFailureBeforeCommitLeavesNoRecord` (tetikleyiciyle commit öncesi hata) |
| I-06 | `reservation/ReservationConcurrencyIT#i06ConcurrentRequestsWithTheSameKeyHaveOneEffect`; siparişte `order/OrderConcurrencyIT#concurrentRequestsWithTheSameKeyHaveOneEffect` |
| I-07 | `reservation/ReservationConcurrencyIT#i07WhenTheFirstRequestRollsBackTheWaitingOneIsProcessed` |
| I-08 | `persistence/IdempotencySchemaIT#i08ThereIsNoStateColumn`, `#i08AKeyIsUniquePerScopeAndPrincipal` |
| I-09 | `reservation/ReservationIT#i09RejectsAMissingOrMalformedIdempotencyKey`; `order/OrderIT#i09RejectsAMissingOrMalformedIdempotencyKey`; `shared/idempotency/IdempotencyKeyTest` (HTTP olmadan) |
| I-10 | `reservation/ReservationIT#i10TheSameKeyOfTwoCustomersDoesNotMix` |
| I-11 | `persistence/IdempotencySchemaIT#i11CommittingARecordWithoutAResponseIsRejected`, `#i11AStatusWithoutABodyIsRejectedToo` |
| I-12 | `persistence/IdempotencySchemaIT#i12CompletingTheRecordInTheSameTransactionCommits` |
| I-13 | `shared/idempotency/IdempotencyCleanupIT#i13OnlyExpiredRecordsAreDeletedAndAreReplayedUntilThen` |
| I-14 | `order/OrderIT#i14TheSameOrderRequestAgainIsReplayed` |
| I-15 | `reservation/ReservationIT#i15TheSameKeyAfterServiceBusyIsProcessedOnce` |

### 3.4 Rezervasyon ve sipariş yaşam döngüsü testleri

| ID | Senaryo | Beklenen |
|---|---|---|
| L-01 | Durum makinesi tablo testi | `Architecture.md` §6.0'daki her satır (T1–T7, T6', R1, D0) uygulanır. Her durumdan, tabloda olmayan her geçiş denenir: `0` satır etkilenir; stok, kota ve Outbox değişmez |
| L-02 | Süresi dolan rezervasyon | Yalnızca bir kez expire edilir; stok bir kez serbest kalır |
| L-03 | `PAYMENT_PENDING` rezervasyonun `expires_at` değeri geçmiş | Expiry worker dokunmaz |
| L-04 | Sipariş–expiry yarışı (bariyer, ≥ 200 tekrar) | Her denemede tek kazanan: ya `PAYMENT_PENDING` + order, ya `EXPIRED` + serbest stok |
| L-05 | `expires_at <= DB saati` olan `ACTIVE` rezervasyon için `POST /orders` | `409 RESERVATION_EXPIRED` |
| L-06 | Siparişe dönüşmüş rezervasyon için farklı anahtarla `POST /orders` | `409 RESERVATION_NOT_ACTIVE` |
| **L-07** | **Kilit beklemesi sırasında rezervasyonun süresi doluyor** (aşağıda) | `409 RESERVATION_EXPIRED`; order, attempt, outbox ve idempotency kaydı yok |
| L-08 | L-07'nin kontrol varyantı: kilit, süre dolmadan bırakılır | `201`; sipariş oluşur |
| L-09 | `GET /reservations/{id}` sipariş öncesi ve sonrası | Önce `orderId: null`, sonra sipariş ID'si |
| L-10 | Kampanya sona erdikten sonra mevcut `ACTIVE` rezervasyon | `POST /orders` başarılı (TTL içinde) |
| L-11 | Expiry worker eşzamanlı iki instance (aynı kayıtlar) | Her rezervasyon tek kez expire edilir (`SKIP LOCKED` + tek transaction) |
| L-12 | Expiry worker ile aynı üründe yeni rezervasyon yarışı (bariyer; stok tamamen dolu ve süresi dolmuş) | Her denemede tutarlı sonuç: yeni istek ya `201` ya `409 INSUFFICIENT_STOCK`; stok invariant'ları korunur, serbest bırakma bir kez |

**L-07 — Deterministik kilit beklemesi testi (ADR-009):**

1. Test fixture'ı DB saatine göre bir rezervasyon kurar: `expires_at = clock_timestamp() + interval '1 second'`.
2. **Bağlantı A** (testin kendi JDBC bağlantısı) `BEGIN; SELECT ... FROM reservations WHERE id = :id FOR UPDATE;` çalıştırır.
   - A satırı **değiştirmez**. Bu önemlidir: A satırı güncelleseydi PostgreSQL, B'nin WHERE koşulunu yeniden değerlendirirdi ve eski (hatalı) tasarım da testi geçerdi. Test yalnızca "satır kilitlendi ama değişmedi" durumunda iki tasarımı birbirinden ayırır.
3. **İstek B** (`POST /orders`) bir executor'da başlatılır.
4. Awaitility, B'nin kilit beklemesine girdiğini doğrular. B'nin oturumu `application_name` ile işaretlenir ve şu koşul beklenir:
   `SELECT wait_event_type = 'Lock' FROM pg_stat_activity WHERE application_name = :b`.
5. Awaitility, ayrı bir bağlantı üzerinden DB saatinin süreyi geçtiğini doğrular:
   `SELECT clock_timestamp() > expires_at FROM reservations WHERE id = :id`.
   Düz SELECT kilide takılmaz.
6. A `ROLLBACK` yapar.
7. **Beklenen:** B `409 RESERVATION_EXPIRED` alır. `orders`, `payment_attempts`, `outbox_events` (`OrderCreated`) ve `idempotency_records` tablolarında kayıt yoktur; rezervasyon `ACTIVE` kalır ve daha sonra expiry worker tarafından expire edilir.

**Test kuralları:**

- `Thread.sleep` kullanılmaz.
- Testin süresi 2 sn'lik `lock_timeout` değerini aşabileceği için, bu test profilinde HTTP havuzunun `lock_timeout` değeri 10 sn'ye çıkarılır.

**Kapsam eşlemesi (TEST-004, 23.12.2026).** L-01 tablo testi §6.0'daki her satırı, kaynak durumu dışındaki her durumdan dener (0 satır; stok, kota ve Outbox değişmez) ve satırın sahibi göreve göre ayrı sınıftadır.

| ID | Test (sınıf#metot) |
|---|---|
| L-01 (T1, T3) | `reservation/ReservationExpiryIT#l01T3FromAStateOutsideItsSourcesChangesNothing`, `#l01T3AppliesOnlyToADueActiveReservationAndOnlyOnce`; birim: `reservation/application/ReservationTransitionsTest` |
| L-01 (T2) | `order/OrderIT#l01NoOtherStateThanActiveCanBeOrdered` |
| L-01 (T4, T5, T6, T7, D0) | `payment/PaymentTransitionsIT#aTransitionFromANonSourceStatusChangesNothing` (20 kombinasyon) ve rollback testleri |
| L-01 (T4, T5, T7, R1 mutabakat; T6') | `payment/ReconciliationTransitionsIT#aLeasedTransitionOutsideItsGateChangesNothing` (24 kombinasyon), `#t6PrimeOutsideItsGateChangesNothing` |
| L-02 | `reservation/ReservationExpiryIT#l02o18AnExpiredReservationExpiresOnceAndReleasesItsStockOnce` |
| L-03 | `reservation/ReservationExpiryIT#l03APaymentPendingReservationIsNotTouched` |
| L-04 | `order/OrderConcurrencyIT#l04TheOrderAndTheExpiryNeverBothWin` (200 tekrar) |
| L-05 | `order/OrderIT#l05AnActiveReservationPastItsExpiryIsExpired` |
| L-06 | `order/OrderIT#l06AReservationBecomesAtMostOneOrder` |
| L-07 | `order/OrderLockWaitIT#l07TheReservationExpiresWhileTheOrderWaitsForItsLock` (`@RepeatedTest(50)`) |
| L-08 | `order/OrderLockWaitIT#l08TheOrderIsMadeWhenTheLockIsReleasedInTime` |
| L-09 | `reservation/ReservationQueryIT` (önce `orderId: null`), `order/OrderQueryIT#l09TheReservationShowsItsOrderOnceItExists` (sonra) |
| L-10 | `order/OrderIT#l10AnActiveReservationCanBeOrderedAfterTheCampaignEnded` |
| L-11 | `reservation/ReservationExpiryConcurrencyIT#l11TwoWorkersExpireEachReservationExactlyOnce` |
| L-12 | `reservation/ReservationExpiryConcurrencyIT#l12ExpiryRacingANewReservationForTheSameStockIsAlwaysConsistent` |

L-07 için TEST-004'te tekrar sayısı 20'den 50'ye çıkarıldı; 50 tekrarın tamamı geçti (23.12.2026).

### 3.4.1 Ödeme mutabakatı testleri (PAY-003)

Testler zamanı dondurmaz.

- Zaman alanları DB saatine göreli kurulur, ör. `reconcile_deadline_at = clock_timestamp() - interval '1 second'`.
- Worker'ın tek tur metodu (`runOnce()`) doğrudan çağrılır; scheduler beklenmez.
- Backoff ve jitter hesabı, rastgelelik kaynağı enjekte edilen saf fonksiyonda unit test ile doğrulanır.
- **Lease ve çökme testleri** (R-15 – R-17, O-14 – O-16, P-02, P-08 – P-11) gerçek PostgreSQL üzerinde (Testcontainers) çalışır:
  - Lease süresinin dolması beklenmez; `locked_until` ve `authorization_started_at` değerleri DB saatine göreli fixture ile geçmişe çekilir.
  - Worker'ın belirli bir noktada durması (D0 sonrası, `authorize` sonrası, sonuç transaction'ı öncesi) yalnızca test profilinde etkin bir test hook'u (`CountDownLatch` tabanlı) ile sağlanır.
  - İki worker'ın token'ları ayrı ayrı üretilir; gateway spy'ı çağrıyı hangi token'ın yaptığını kaydeder.
  - Simülatördeki tek kayıt kuralı `simulated_payments` satır sayısı ve `authorize_calls` ile doğrulanır.

| ID | Senaryo | Beklenen |
|---|---|---|
| R-01 | Handler'da `authorize` timeout'u | T6: `UNKNOWN`; `reconcile_deadline_at = başlangıç + 15 dk`; `next_reconcile_at ≈ başlangıç + 30 sn ± %20`; rezervasyon, sipariş ve stok değişmez |
| R-02 | Deadline öncesi `query` → `SUCCEEDED` / `FAILED` / `VOIDED` | T4 / T5 / T7 |
| R-03 | Deadline öncesi `query` → `PENDING` | R1: `reconcile_attempts + 1`; `next_reconcile_at ≤ reconcile_deadline_at`; stok tutulur. (Revizyon 21.12.2026: `NOT_FOUND` bu testten çıkarıldı, bkz. R-14) |
| R-04 | Backoff fonksiyonu (unit, jitter uç değerleri 0.8 ve 1.2) | Nominal 0:30, 1:30, 3:30, 7:30, 12:30 adımları; her adımda `LEAST` ile `≤ deadline` |
| R-05 | Deadline geçmiş, `void` → `VOIDED` | T7: attempt `VOIDED`, order `PAYMENT_FAILED`, rezervasyon `RELEASED`, `PaymentVoided` olayı; stok bir kez serbest |
| R-06 | Deadline geçmiş, `void` → `ALREADY_SUCCEEDED` | T4; stok serbest **bırakılmaz** |
| R-07 | Deadline geçmiş, `void` → `ALREADY_FAILED` | T5 |
| R-08 | Deadline geçmiş, simülatör 20 tur boyunca erişilemez | Attempt `UNKNOWN` kalır; stok tutulur; her turda `next_reconcile_at ≈ clock + 5 dk ± %20`; deneme sayısı stoğu **hiçbir zaman** serbest bırakmaz; overdue gauge > 0 |
| R-09 | İki mutabakat worker'ı aynı anda | Claim edilen kümeler ayrıktır; stok bir kez değişir |
| R-10 | Lease süresi dolar, ikinci worker kaydı alır, ilk worker geç gelip R1 yazar | İlk worker'ın R1 güncellemesi (`locked_by = eski token`) `0` satır etkiler ve geri alınır |
| R-11 | Manuel mutabakat: `UNKNOWN` + deadline geçmiş | `void` → `200 outcome = VOIDED`; audit log `PAYMENT_RECONCILE_TRIGGERED` |
| R-12 | Manuel mutabakat: attempt `SUCCEEDED` / lease'i başka worker'da / kayıt yok | `409 PAYMENT_NOT_RECONCILABLE` / `409 RECONCILIATION_IN_PROGRESS` / `404 PAYMENT_NOT_FOUND` |
| R-13 | Manuel mutabakat: `CUSTOMER` rolüyle veya CSRF olmadan | `403` |
| R-14 | **Deadline öncesi `NOT_FOUND` → yeniden `authorize`.** Attempt `UNKNOWN`, simülatörde kayıt yok (`DROP_REQUEST` ile ilk istek düşürülmüş), deadline gelecekte | Mutabakat `query` → `NOT_FOUND` → lease yenilenir → aynı ID / tutar / para birimiyle `authorize` → senaryoya göre T4 / T5; `authorize_request_count` 1 artar; `void` **çağrılmaz** (gateway spy); simülatörde tek satır. Senaryo `HOLD` ise R1 |
| R-15 | **Eski worker geç sonuç döndürür (mutabakat).** Worker A kaydı claim eder, `query` cevabından sonra test hook'unda bekletilir; `locked_until` DB'ye göreli olarak geçmişe çekilir; worker B kaydı claim eder, `query` → `SUCCEEDED` → T4 commit eder; A devam eder ve `FAILED` sonucunu yazmaya çalışır | A'nın T5 UPDATE'i (`locked_by = eski token`) `0` satır etkiler, transaction geri alınır; attempt `SUCCEEDED`, order `CONFIRMED`; tek `PaymentSucceeded` olayı; stok bir kez düşer; `flashforge_worker_lease_lost_total` 1 artar |
| R-16 | **Lease yenilemede token kontrolü (mutabakat).** (a) A claim eder; lease geçmişe çekilir; B claim eder; A dış çağrı öncesi yenileme dener. (b) A claim eder; lease geçmişe çekilir; kimse claim etmez; A yenileme dener | (a) Yenileme `0` satır; A **hiç dış çağrı yapmaz** (A'ya bağlı gateway spy: 0 çağrı); B'nin token'ı ve `locked_until` değeri değişmez. (b) Yenileme `0` satır (süresi dolmuş lease canlandırılmaz); A çağrı yapmaz; kayıt sonraki claim'e açıktır |
| R-17 | **Lease süresi dolunca yeniden sahiplenme (mutabakat).** A claim eder ve test hook'unda durur; `locked_until = clock_timestamp() − 1 sn` (fixture) | B'nin claim'i aynı kaydı döndürür; `locked_by` yeni token, `locked_at` ve `locked_until` yeni değerler; A'nın token'ı artık hiçbir yazımda geçerli değildir |

### 3.4.2 Müşteri başına limit testleri (CAM-003)

| ID | Senaryo | Beklenen |
|---|---|---|
| Q-01 | Limit `N`; aynı müşteriden toplamı `N`'yi aşan eşzamanlı istekler | Başarılı toplam ≤ `N`; fazlası `409 CUSTOMER_LIMIT_EXCEEDED` |
| Q-02 | Expire edilen veya `RELEASED` olan rezervasyon | Kota azalır; müşteri yeniden rezervasyon yapabilir |
| Q-03 | `CONFIRMED` rezervasyon | Kota azalmaz |
| Q-04 | Kota principal'dan belirlenir | Body'de `customerId` gönderilse bile yok sayılır |
| Q-05 | `max_quantity_per_customer` = 0 veya negatif | DB `CHECK` ve API `400` ile reddedilir |
| Q-06 | Özellik kapalıyken dolu limit | Admin API `400 VALIDATION_FAILED` |

### 3.4.3 Takılı PENDING ve geç ödeme testleri (PAY-004, F-04)

| ID | Senaryo | Beklenen |
|---|---|---|
| P-01 | **Gönderilmiş ama sonuçlanmamış, olay hâlâ yeniden deneniyor:** D0 commit edilmiş, `authorization_started_at` 5 dakikadan eski (DB'ye göreli fixture), olay `RETRY_SCHEDULED` (revizyon 21.12.2026) | T6' → `UNKNOWN` (`STALE_PENDING`). Olay sonra işlenince D0 kapısı `0` satır etkiler, handler `authorize` **çağırmaz** (gateway spy: 0 çağrı) ve olayı `PROCESSED` yapar. Mutabakat `query` → `NOT_FOUND` → deadline öncesi aynı ID ile `authorize` → T4/T5 (void yok) |
| P-02 | **Worker çökmesi:** Handler `authorize` (`SUCCEED`) çağrısından sonra, sonuç transaction'ından önce durur (test hook'u) | Lease dolar, olay yeniden claim edilir, D0 tekrar çalışır (`authorization_started_at` değişmez, `authorize_request_count = 2`), `authorize` aynı sonucu döner, tek T4; simülatörde tek kayıt (`authorize_calls = 2`) |
| P-03 | **Geç gelen authorize:** Attempt `UNKNOWN` ve `reconcile_deadline_at` geçmişte (fixture); chaos `DELAY_REQUEST` ile bir `authorize` bekletilir; bu sırada mutabakat `void` → tombstone → T7; ardından bekletilen `authorize` simülatöre ulaşır | Simülatör `VOIDED` döner; attempt `VOIDED`; stok bir kez serbest; simülatörde `SUCCEEDED` yok |
| P-04 | **Retry'ların tükenmesi:** `DROP_REQUEST` ile, D0 her denemede commit edilmişken olay `DEAD_LETTER` olur; ardından chaos kapatılır | T6' attempt'i `UNKNOWN` yapar; mutabakat `NOT_FOUND` → aynı ID ile `authorize` → T4/T5; attempt süresiz `PENDING` kalmaz |
| P-05 | 5 dakikadan genç `authorization_started_at` ile `PENDING` attempt | T6' dokunmaz |
| P-06 | Handler timeout'u alır ama attempt T6' ile zaten `UNKNOWN` olmuş | T6 kapısı `0` satır etkiler; olay `PROCESSED`; ikinci `PaymentOutcomeUnknown` olayı yok |
| P-07 | Handler `authorize` → `PENDING` (`HOLD` senaryosu) | T6; mutabakat `resolve` sonrasında T4/T5 uygular |
| P-08 | **Outbox birikmesi 5 dakikayı aşar, ödeme yanlışlıkla void edilmez.** Outbox worker durdurulur; T2 ile attempt oluşturulur; `created_at` ve olayın `next_attempt_at` değeri DB'ye göreli olarak 10 dk geriye çekilir (`authorization_started_at` NULL). T6' ve mutabakat `runOnce()` birkaç kez çağrılır; sonra outbox worker başlatılır | T6' ve mutabakat attempt'e **dokunmaz**: attempt `PENDING`, `PaymentOutcomeUnknown` yok, simülatöre `query` / `void` çağrısı yok (gateway spy: 0). `flashforge_payment_not_dispatched_oldest_age_seconds` ≥ 600. Outbox başlatılınca D0 → `authorize` tek kez → T4 (veya senaryoya göre T5). Stok tüm süre boyunca ayrılmış kalır, sonra bir kez kesinleşir |
| P-09 | **Aynı `paymentAttemptId` ile tekrarlanan `authorize` çift ödeme üretmez.** (a) Bariyerle aynı ID için 20 eşzamanlı `authorize` (aynı tutar). (b) Sırayla: handler isteği (`DROP_RESPONSE`), outbox yeniden teslimi, mutabakatın `NOT_FOUND` sonrası `authorize`'ı (ilk istek `DELAY_REQUEST` ile geciktirilmiş, mutabakattan sonra ulaşır). (c) Aynı ID, farklı tutar | (a) Simülatörde tek satır, `authorize_calls = 20`, bütün cevaplar aynı karar. (b) Tek satır; FlashForge'da tek T4 (veya T5); tek terminal olay; stok bir kez değişir; geciken orijinal istek kayıtlı kararı alır. (c) `INVALID_REQUEST`; satır değişmez |
| P-10 | **İstek gönderildikten sonra worker çöker, güvenli kurtarma.** Handler D0'ı commit eder ve `authorize` isteğini gönderir; test hook'u sonuç transaction'ından önce worker'ı durdurur. Varyantlar: (a) simülatör kaydı oluşturmuş (`SUCCEED`), olay yeniden teslim edilir; (b) simülatör kaydı oluşturmuş, olay `DEAD_LETTER`'a çekilir ve `authorization_started_at` 5 dk geriye alınır; (c) istek simülatöre ulaşmamış (`DROP_REQUEST`), olay `DEAD_LETTER`, `authorization_started_at` 5 dk geride, deadline gelecekte | (a) Yeniden teslim → aynı ID ile `authorize` → kayıtlı `SUCCEEDED` → tek T4. (b) T6' → `UNKNOWN` → `query` → `SUCCEEDED` → T4. (c) T6' → `UNKNOWN` → `query` → `NOT_FOUND` → aynı ID ile `authorize` → T4/T5; deadline öncesinde `void` çağrılmaz. Her varyantta simülatörde tek satır, FlashForge'da tek terminal geçiş, invariant 1–6 sağlanır |
| P-11 | **Dış çağrı timeout'u: payment ve outbox tutarlılığı.** (a) Handler'da `DROP_RESPONSE` (simülatör commit eder, istemci 3 sn'de timeout alır). (b) Handler'da `DROP_REQUEST` (bağlantı kurulamadı). (c) Mutabakatta `query` timeout'u | (a) Tek transaction'da: attempt `UNKNOWN` (T6), olay `PROCESSED`, tek `PaymentOutcomeUnknown`; rezervasyon `PAYMENT_PENDING`, order `PENDING_PAYMENT`, stok ayrılmış; lease alanları temiz. Sonraki `query` gerçek sonucu bulur. (b) Attempt `PENDING` ve `authorization_started_at` dolu; olay `RETRY_SCHEDULED`, `attempt_count` 1 artmış, `next_attempt_at` backoff'lu, lease alanları NULL; durum geçişi ve `PaymentOutcomeUnknown` yok. (c) R1; `next_reconcile_at ≤ reconcile_deadline_at`; lease alanları NULL; attempt `UNKNOWN` |

### 3.4.4 Ödeme simülatörü testleri (PAY-001, ADR-008)

| ID | Senaryo | Beklenen |
|---|---|---|
| S-01 | Geçiş matrisinin her hücresi (`Architecture.md` §6.7) | Cevap ve son durum matrisle aynı |
| S-02 | `authorize` iki kez (aynı ID, aynı tutar) | Aynı sonuç; tek satır |
| S-03 | Aynı ID, farklı tutar | `INVALID_REQUEST`; durum değişmez |
| S-04 | `void` iki kez | İkisi de `VOIDED` (veya ikisi de aynı `ALREADY_*`) |
| S-05 | `NOT_FOUND` üzerinde `void`, ardından `authorize` | Tombstone; `authorize` → `VOIDED` |
| S-06 | **`authorize`–`void` yarışı** (bariyer, ≥ 500 tekrar, `NOT_FOUND` ve `PENDING` başlangıçları) | Tek kazanan. Cevap çiftleri tutarlı: (`SUCCEEDED`, `ALREADY_SUCCEEDED`), (`FAILED`, `ALREADY_FAILED`), (`VOIDED`, `VOIDED`) veya (`PENDING`, `VOIDED`) |
| S-07 | `HOLD` + `resolve` ile `void` yarışı | Tek kazanan; kaybeden etkisiz |
| S-08 | Chaos `DROP_RESPONSE` | Simülatör commit eder; istemci timeout alır; sonraki `query` gerçek sonucu döner |

### 3.4.5 Rezervasyon girdisi ve kampanya testleri (F-13, F-14)

| ID | Senaryo | Beklenen |
|---|---|---|
| V-01 | `items` boş veya eksik | `400` |
| V-02 | Bir eleman, `quantity` 1 | `201` |
| V-03 | İki farklı ürün | `400` |
| V-04 | Aynı ürün iki eleman | `400` |
| V-05 | `quantity` 0 | `400` |
| V-06 | `quantity` −1 | `400` |
| V-07 | `quantity` 5 | `201` (yeterli stokla) |
| V-08 | `quantity` 6 | `400` |
| V-09 | `quantity` `1.5`, `1.0`, `"2"`, `null` | `400` |
| V-10 | DB seviyesi: `reservation_items.quantity = 0` | `CHECK` ihlali |
| C-01 | Kampanya `ENDED` (erken bitirilmiş) | `409 CAMPAIGN_NOT_ACTIVE` |
| C-02 | `starts_at` öncesi / `ends_at` sonrası | `409 CAMPAIGN_NOT_ACTIVE` |
| C-03 | Ürün kampanyada değil veya `ACTIVE` değil | `409 PRODUCT_NOT_IN_CAMPAIGN` |
| C-04 | `campaignId` olmadan istek | `400` (kampanyasız satış yok) |
| C-05 | `DRAFT` kampanya storefront'ta | `404 CAMPAIGN_NOT_FOUND` |
| C-06 | TTL konfigürasyonu 0 dk veya 31 dk | Uygulama başlamaz |
| C-07 | `POST /reservations` olmayan `campaignId` | `404 CAMPAIGN_NOT_FOUND` |
| C-08 | `POST /reservations` olmayan `productId` | `404 PRODUCT_NOT_FOUND` |
| C-09 | `POST /reservations` `DRAFT` kampanya | `404 CAMPAIGN_NOT_FOUND` |
| C-10 | `sale_price` 0 veya negatif | API `400`; DB `CHECK` ihlali |
| C-11 | `sale_price` > `unit_price`; `sale_price` = `unit_price` | İlki `400 VALIDATION_FAILED`; ikincisi kabul |
| C-12 | Ürün fiyatını, sona ermemiş kampanyadaki `sale_price` altına indirme (eşzamanlı yazım dahil) | `400 VALIDATION_FAILED`; `sale_price > unit_price` durumu hiç oluşmaz |
| C-13 | Rezervasyondan sonra kampanya fiyatı değişir | Mevcut `reservation_items.unit_price` ve `GET` yanıtı değişmez; yeni rezervasyon yeni fiyatı alır |

C-01 – C-04, C-06 – C-09 ve C-13 RES-001'de; C-05 CAM-004'te; C-10 – C-12 CAM-002'de doğrulanır. Negatif sonuçlarda stok, rezervasyon ve idempotency tablolarının değişmediği de kontrol edilir.

### 3.4.6 Kimlik ve sahiplik testleri (SEC-002, SEC-003)

| ID | Senaryo | Beklenen |
|---|---|---|
| A-01 | Oturum yokken korumalı endpoint | `401 AUTHENTICATION_REQUIRED` |
| A-02 | Müşteri A, müşteri B'nin rezervasyonunu veya siparişini okur | `404`; sipariş listesinde (`GET /orders`) satır ve toplam yalnızca A'nındır (`OrderListIT`) |
| A-03 | Müşteri A, B'nin rezervasyonuyla `POST /orders` | `404 RESERVATION_NOT_FOUND`; durum değişmez |
| A-04 | `CUSTOMER` rolüyle `/admin/*` | `403 ACCESS_DENIED` |
| A-05 | CSRF token'ı olmadan POST | `403 CSRF_TOKEN_INVALID` |
| A-06 | Giriş öncesi ve sonrası oturum ID'si | Değişir (session fixation koruması) |
| A-07 | Oturum cookie'si | `HttpOnly`, `SameSite=Lax`; production profilinde `Secure` |
| A-08 | Body'de `customerId` | Yok sayılır; kayıt principal'a yazılır |
| A-09 | Giriş (doğru ve hatalı parola), `/auth/me`, çıkış | `200` / `401 INVALID_CREDENTIALS`; çıkıştan sonra `401` |

Sorumlu görevler: A-01, A-04, A-05 SEC-002; A-06, A-07, A-09 SEC-003; A-02 RES-002 (rezervasyon) ve ORD-002 (sipariş); A-03 ORD-001; A-08 RES-001.

### 3.4.7 Veritabanı çalışma politikası testleri (ADR-011)

Sorumlu görevler: D-01, D-02, D-04 – D-07, D-11 BE-006; D-03 RES-001; D-08 CAT-001; D-09 RES-004. D-10 yeni transaction ekleyen her görevin code review'unda uygulanır.

| ID | Senaryo | Beklenen |
|---|---|---|
| D-01 | Komut transaction'ı içinde `SHOW transaction_isolation` | `read committed` |
| D-02 | `@CommandTransaction` içinde checked exception | Rollback (`rollbackFor = Exception.class`) |
| D-03 | `INSUFFICIENT_STOCK` | Idempotency kaydı dahil tüm değişiklikler geri alınır (I-03 ile aynı kanıt) |
| D-04 | Satır, `lock_timeout`'tan uzun süre kilitli tutulur | `55P03` → en fazla 3 deneme → `503 SERVICE_BUSY` + `Retry-After: 1`; yan etki yok; retry metriği artar |
| D-05 | Zorlanmış deadlock (iki transaction) | `40P01` → retry → etki tek kez uygulanır |
| D-06 | HTTP havuzu tükenir | Yaklaşık 3 sn içinde `503`; retry yok |
| D-07 | `statement_timeout` (`57014`) | `503`; retry yok |
| D-08 | JPA metamodel | JDBC'ye ayrılmış tablolara eşlenmiş bir entity yok |
| D-09 | HTTP havuzu doyurulmuşken expiry worker | Worker kendi havuzuyla ilerlemeye devam eder |
| D-10 | Kilit sırası denetimi (code review + statik liste) | §8'deki sıraya aykırı transaction yok |
| D-11 | Worker thread'inde birden fazla yazım yapan transaction, sonunda zorlanan hata | Tüm yazımlar geri alınır; hepsi worker havuzundaki aynı bağlantıda çalışmıştır |

### 3.5 Outbox ve worker testleri (OUT-001 – OUT-005)

| ID | Senaryo | Beklenen |
|---|---|---|
| O-01 | İş yazımı başarılı | Outbox kaydı aynı transaction'da |
| O-02 | İş transaction'ı rollback | Outbox kaydı yok |
| O-03 | İki worker eşzamanlı claim | Ayrık kümeler; çift iş etkisi yok |
| O-04 | Worker claim'den sonra çöker | Lease dolunca `PROCESSING` kayıt yeniden claim edilir; `attempt_count` artar |
| O-05 | Eski lease sahibi `PROCESSED` yazar | `0` satır → iş geçişi de geri alınır |
| O-06 | Sürekli çöken olay | `attempt_count > 10` → `DEAD_LETTER` + alarm metriği |
| O-07 | Geçici hata | `RETRY_SCHEDULED`; `next_attempt_at` backoff + jitter |
| O-08 | Admin replay (yalnızca `DEAD_LETTER`) | Yeniden işlenir; handler idempotent; audit log |
| O-09 | Handler'ı olmayan olay tipleri | `PROCESSED`. Katalogda handler'ı olan ama handler'ı henüz kayıtlı olmayan tip (`OrderCreated`, PAY-002 öncesi) claim edilmez, `PENDING` ve `attempt_count = 0` kalır (varsayım, 22.12.2026, `Architecture.md` §6.8). PAY-002'den beri uygulamada `OrderCreated` handler'ı kayıtlıdır; bekleme davranışı handler'sız kurulan bir dispatcher ile test edilir |
| O-10 | Katalog dışı `event_type` / `aggregate_type` | DB `CHECK` ihlali |
| O-11 | Correlation ID | HTTP isteği → outbox → handler log → simülatör çağrısı zincirinde aynı değer |
| O-18 | **Yazılan olay** (OUT-001, RES-004; revizyon 22.12.2026, OUT-002 – OUT-004): T1 ve T3 | Olay `PENDING`, `attempt_count = 0`, `processed_at` NULL olarak yazılır; isteğin veya worker turunun kendisi onu işlemez. Dispatcher `test` profilinde kapalı olduğu için bu testler yazılan durumu doğrular; işlenmesi O-09'dadır. (Phase 2 ifadesi "dispatcher yokken `PENDING` kalır" idi; dispatcher geldiği için bilinçli olarak değiştirildi) |
| O-12 | Bağlantı kurulamadı (istek hiç gönderilmedi) | Outbox retry. Timeout ise retry değil, T6. (OUT-004 outbox tarafını doğrular: handler'ın geçici hatası → `RETRY_SCHEDULED`; gateway hatasının sınıflandırılması PAY-002'dedir). PAY-002: istek başlamadan biten çağrı (kuyruk dolu veya süre dolduğunda hâlâ kuyrukta, chaos `DROP_REQUEST`) "gönderilmedi" sayılır; başlamış ama cevapsız çağrı ve simülatör hatası belirsiz sayılır (T6) |
| O-13 | ~~Kalan lease kısa iken batch~~ — **Kaldırıldı (21.12.2026).** Batch claim tasarımdan çıkarıldı (ADR-010 revizyonu). ID yeniden kullanılmaz | — |
| O-14 | **Lease süresi dolunca yeniden sahiplenme (outbox).** Worker A olayı claim eder ve D0'dan önce durur; `locked_until` DB'ye göreli olarak geçmişe çekilir | Worker B'nin claim'i aynı olayı döndürür: yeni `locked_by`, yeni `locked_at` / `locked_until`, `attempt_count` 1 artmış; claim tek kayıt döndürür (`LIMIT 1`) |
| O-15 | **Eski worker geç sonuç döndürür (outbox handler).** A, D0 + `authorize` sonrası sonuç transaction'ından önce bekletilir; lease geçmişe çekilir; B olayı claim eder, D0 + `authorize` (aynı ID) → T4 + `PROCESSED` commit eder; A devam eder | A'nın sonuç transaction'ında outbox UPDATE'i `0` satır etkiler ve T4 dahil her şey geri alınır (A'nın attempt kapısı da B commit ettiği için `0` satırdır); tek `PaymentSucceeded`, stok bir kez düşer; simülatörde tek satır (`authorize_calls = 2`); `flashforge_worker_lease_lost_total` artar |
| O-16 | **Lease yenilemede token kontrolü (outbox D0).** (a) A claim eder; lease geçmişe çekilir; B claim eder; A D0'ı çalıştırır. (b) Lease geçmişe çekilir, kimse claim etmez; A D0'ı çalıştırır | (a) D0'daki outbox UPDATE'i `0` satır → D0 tamamen geri alınır (`authorization_started_at` / `authorize_request_count` A tarafından değişmez); A **`authorize` çağırmaz**. (b) Aynı: `0` satır, çağrı yok; olay sonraki claim'e açık |
| O-17 | **Lease/timeout konfigürasyon kuralı.** `gateway.timeout + worker statement_timeout + 5 sn > lease` olacak şekilde konfigürasyon | Uygulama başlamaz; hata mesajı kuralı belirtir (ADR-010 §3) |

**Kapsam eşlemesi (TEST-005, 23.12.2026).** Hepsi gerçek PostgreSQL'de (Testcontainers) çalışır; O-04, O-05 ve O-14 `Thread.sleep` yerine DB'ye göreli lease fixture'ı kullanır.

| ID | Test (sınıf#metot) |
|---|---|
| O-01 | `outbox/OutboxWriterIT#o01TheEventIsCommittedWithTheBusinessChange` |
| O-02 | `outbox/OutboxWriterIT#o02TheEventIsRolledBackWithTheBusinessChange`; `reservation/ReservationIT#o02AFailureInTheTransactionRollsBackTheReservationAndItsEvent`; `order/OrderIT#aFailureInTheTransactionRollsBackTheWholeOrder` |
| O-03 | `outbox/OutboxDispatcherConcurrencyIT#o03ConcurrentDispatchersClaimDisjointSetsAndProduceEachEffectOnce`, `#o03ExactlyOneOfThreeConcurrentRoundsClaimsASingleEvent` |
| O-04 | `outbox/OutboxDispatcherIT#o04AnEventOfACrashedWorkerIsClaimedAgainAfterItsLeaseExpires` |
| O-05 | `outbox/OutboxDispatcherIT#o05TheCompletionOfAStaleOwnerRollsBackItsBusinessEffect`, `#o05ALateDispatcherDiscardsItsResult` |
| O-06 | `outbox/OutboxRetryIT#aFailureOfTheLastAttemptMovesTheEventToDeadLetter`, `#aClaimBeyondTheAttemptLimitDeadLettersWithoutRunningTheHandler` |
| O-07 | `outbox/OutboxRetryIT#o07ATemporaryFailureIsRetriedWithBackoffAndJitter` |
| O-08 | `outbox/OutboxReplayIT#o08ADeadLetteredOrderCreatedIsReplayedAndThenPaid` (+ çift replay ve eşzamanlı replay testleri) |
| O-09 | `outbox/OutboxDispatcherIT#o09EventsWithoutAHandlerAreProcessed`, `#anEventWhoseHandlerIsNotDeployedWaits` |
| O-10 | `persistence/OutboxSchemaIT#o10RejectsAnEventTypeOutsideTheCatalog`, `#o10RejectsAnAggregateTypeOutsideTheCatalog` |
| O-11 | `outbox/OutboxDispatcherIT#o11TheHandlerRunsWithTheCorrelationIdOfTheRequest`; `payment/PaymentInitiationIT#o11TheCorrelationIdOfTheOrderRequestReachesTheSimulator`; `paymentsimulator/PaymentGatewayIT` |
| O-12 | `outbox/OutboxRetryIT` (outbox tarafı), `payment/PaymentInitiationIT#o12ARequestThatWasNotSentIsRetriedAndTheRetryCompletesThePayment`, `paymentsimulator/SimulatorPaymentGatewayTest` |
| O-14 | `outbox/OutboxDispatcherIT#o14AnExpiredLeaseIsTakenOverWithANewToken` |
| O-17 | `outbox/application/OutboxConfigurationTest#o17...` (2 test), `outbox/application/PaymentHandlerLeaseRuleTest`, `payment/application/ReconciliationLeaseRuleTest` |
| O-15, O-16 | PAY-002: `payment/PaymentLeaseIT`; outbox tarafı `outbox/OutboxDispatcherIT#o16ALostOrExpiredLeaseIsNotRenewed` |
| O-18 | `reservation/ReservationIT#o01o18...`, `reservation/ReservationExpiryIT#l02o18...` |

## 4. Test ortamı kuralları

- Integration ve concurrency testlerinde Testcontainers ile gerçek PostgreSQL kullanılır. Sürüm, geliştirme ortamının major sürümüyle aynıdır.
- Her test kendi verisini üretir ve temizler; testler çalışma sırasına bağlı değildir.
- **`Thread.sleep` kullanılmaz.** Bariyer, latch ve Awaitility ile deterministik koordinasyon yapılır.
- **Zaman (ADR-009):** Kalıcı zaman kararları DB saatine dayanır. Testler zamanı dondurmak için uygulama `Clock`'unu kullanmaz.
  - Zaman alanları fixture'da DB saatine göreli kurulur.
  - Sınır geçişleri Awaitility ile DB saati sorgulanarak beklenir.
  - Backoff, jitter ve TTL hesabı gibi saf hesaplamalar unit test ile, enjekte edilen rastgelelik kaynağıyla doğrulanır.
- **Worker'lar** testlerde scheduler kapalı çalışır; `runOnce()` doğrudan çağrılır.
- **Ödeme simülatörü:** Deterministik senaryo (`scenario_overrides`) ve chaos decorator kullanılır.
- Gerçek kişisel veri, ödeme bilgisi veya production secret test verisi olarak kullanılmaz.

## 5. API testleri

Her endpoint için uygun kapsamda şunlar test edilir:

- Başarılı yanıt ve şema; `201` yanıtlarında `Location` header'ı.
- Eksik veya geçersiz alanlar.
- Kimliği doğrulanmamış erişim, yetkisiz erişim ve başkasına ait kayıt.
- CSRF.
- Kaydın bulunamaması.
- Geçersiz durum geçişi.
- Idempotency tekrarları.
- `ApiSpecification.md` §7 hata kataloğundaki her kodun en az bir testi.
- Correlation ID ve standart hata yanıtı.

## 6. Frontend testleri

### Storefront

- Giriş ve çıkış; CSRF token'ının alınması; oturum süresi dolunca giriş ekranına yönlendirme. **Uygulandı (FE-007, 27.12.2026):** `csrf.test.ts`, `auth.test.tsx`, `returnAddress.test.ts` (açık yönlendirme tablosu); `fetch` seviyesinde sahte backend (`frontend/tests/fakeBackend.ts`) CSRF kontrolünü taklit eder.
- Kampanyaların yüklenmesi ve boş durum.
- Ürün detayı.
- Stok yokken veya rezervasyon başarısız olduğunda durumun anlaşılır gösterilmesi.
- Rezervasyon oluşturma: Tekrar denemede aynı `Idempotency-Key` kullanılır ve aynı sonuç gösterilir.
- `503 SERVICE_BUSY` sonrası aynı anahtarla otomatik veya kullanıcı tetiklemeli tekrar.
- Sipariş ve ödeme durumları: `PENDING`, `UNKNOWN` ("Ödeme doğrulanıyor"), `SUCCEEDED`, `FAILED` / `VOIDED` ("Ödeme tamamlanamadı, ücret alınmadı").

### Admin Dashboard

- Ürün ve kampanya listeleri, filtreler; kampanya yayınlama ve bitirme.
- Stok görünümü ve yetkili stok düzeltme akışı.
- Rezervasyon ve sipariş listeleri; overdue ödeme listesi ve "Mutabakatı tetikle" aksiyonu.
- API hatası, loading, empty ve yetki reddi durumları.
- Yetkisiz kullanıcının Admin sayfalarına erişim denemesi; backend yetkilendirmesi ayrıca doğrulanır.

### Kapsam eşlemesi (TEST-006, 28.12.2026)

Dosyalar `frontend/src/features/` altındadır, aksi yazılmadıkça.

| Davranış | Testler |
|---|---|
| Loading, empty, error ve `503` sonrası kendiliğinden yükleme | `storefront/campaigns.test.tsx`, `storefront/products.test.tsx`, `admin/lists.test.tsx` (yedi listenin hepsi) |
| Rezervasyon formu doğrulaması | `checkout/reserve.test.tsx` (geçersiz adetler, limit, stok) |
| Aynı `Idempotency-Key` ile tekrar, çift tıklama | `checkout/reserve.test.tsx`, `checkout/purchase.test.tsx`, `shared/hooks/useIdempotentRequest.test.tsx` |
| `503` ve `Retry-After` | `shared/api/queryClient.test.ts`, `shared/hooks/useIdempotentRequest.test.tsx`, `checkout/purchase.test.tsx` |
| `UNKNOWN`, `FAILED`, `VOIDED` mesajları | `checkout/purchase.test.tsx` |
| Yönetim formları | `admin/products.test.tsx`, `admin/campaigns.test.tsx` |
| Liste filtreleri, sıralama, sayfalama | `admin/lists.test.tsx` |
| Olay replay'i ve mutabakat | `admin/operations.test.tsx` (başarı, her ret kodu, kayıp yanıt, çift tıklama) |
| Giriş, oturum bitişi, rol koruması | `auth/auth.test.tsx`, `auth/returnAddress.test.ts`, `shared/api/csrf.test.ts` |

## 7. Load ve benchmark planı

k6 ile farklı trafik profilleri ölçülür:

- **Baseline:** düşük ve sabit istek hızı.
- **Ramp-up:** istek hızının kademeli artırılması.
- **Flash sale spike:** kısa sürede yüksek eşzamanlılık.
- **Sustained load:** belirli bir süre boyunca kararlı yük.
- **Recovery:** kesinti sonrası toparlanma. Worker ve simülatör kesintileri §8'deki testlerle, veritabanı kesintisi ve uygulama çökmesi `tests/performance/recovery.sh` ile ölçülür.

**Kaydedilecek sonuçlar:**

- Throughput; p50, p95 ve p99 latency.
- HTTP hata oranı, iş kuralı reddi oranı ve `503 SERVICE_BUSY` oranı (ayrı ayrı).
- Başarılı rezervasyon miktarı ve overselling ihlali sayısı (0 olmalı).
- Bağlantı havuzu ölçümleri (HTTP ve worker havuzları ayrı): active, idle, pending.
- `lock_timeout` ve deadlock retry sayıları.
- Outbox birikmesi, en eski bekleyen olayın yaşı, retry sayısı.
- Stale PENDING kurtarma sayısı (normal yükte 0 olmalı).
- CPU, bellek ve container kaynak kullanımı.

Benchmark raporu ortam bilgisini her zaman içerir: CPU, RAM, OS, Docker, DB ayarları, havuz ayarları, test profili, veri seti ve commit SHA. Ölçüm yapılmadan RPS veya latency hedefi uydurulmaz. Havuz ve zaman aşımı değerleri (ADR-011) ilk ölçümden sonra gözden geçirilir.

**Uygulama (TEST-008, 25.12.2026):** Baseline, ramp-up, flash sale spike ve sustained senaryoları `tests/performance/` altındadır (k6 `grafana/k6:2.4.0`, izole `flashforge-perf` Compose projesi, tek komut: `bash tests/performance/run.sh <senaryo>`). Her koşu sonunda overselling, invariant 5 ve 6, idempotency ve outbox kontrolleri perf veritabanında çalışır. İlk ölçümler ve ortam bilgisi `PerformanceBaseline.md`'dedir. Throughput, p50/p95/p99, iş reddi ve `503` ayrı ayrı, HTTP/worker havuzları (active, pending, acquire), lock/deadlock retry sayıları, outbox birikmesi ve CPU/bellek raporlanır. Recovery profili TEST-009 kapsamında kalır; stale PENDING kurtarma sayısı sipariş/ödeme yüklenmediği için ölçülmedi.

**MVP hedefleri (PL-005, 27.12.2026, ACCEPTED):** Sayısal hedefler ve dayandıkları ölçümler `PerformanceBaseline.md` §9'dadır. `CHECK_TARGETS=1 bash tests/performance/run.sh baseline spike sustained` gecikme, `503` ve yük hedeflerini k6 eşiği olarak uygular (aşılırsa çıkış kodu ≠ 0); `bash tests/performance/recovery.sh` toparlanma süresini ölçer. İkisi de CI'da koşmaz: hedefler belirli bir ortam içindir ve paylaşılan bir CI makinesinde anlamlı değildir.

## 8. Chaos / fault injection senaryoları (TEST-009)

| Senaryo | Beklenen davranış | Test |
|---|---|---|
| DB transaction'ının ortasında exception | İlgili tüm DB değişiklikleri geri alınır | D-02, I-05 |
| API yanıtı kaybolur, istemci tekrar gönderir | Idempotency tek iş etkisi sağlar | I-01, I-14 |
| Worker olayı claim ettikten sonra kapanır | Lease sonrası yeniden claim | O-04, O-14, P-02, R-17 |
| Worker istek gönderildikten sonra çöker | Aynı ID ile yeniden gönderim veya T6' + mutabakat; tek terminal geçiş | P-10 |
| Eski lease sahibi geç sonuç yazar | Token koşulu `0` satır; yeni sahibin sonucu korunur | O-05, O-15, R-10, R-15 |
| Lease kaybedilmiş worker dış çağrıya başlamak ister | Token kontrollü yenileme `0` satır; çağrı yok | O-16, R-16 |
| `authorize` timeout | `UNKNOWN`; deadline'a kadar `query` (`NOT_FOUND` → aynı ID ile `authorize`), sonra `void`; payment ve outbox tutarlı | R-01 – R-08, R-14, P-11 |
| Aynı ID ile çoklu `authorize` | Simülatörde tek kayıt, tek karar | P-09, S-02 |
| `authorize` isteği gecikir, void önce uygulanır | Tombstone geç `authorize`'ı reddeder | P-03 |
| `OrderCreated` dead letter (gönderim başladıktan sonra) | T6' kurtarır | P-04 |
| Outbox birikmesi > 5 dk (gönderim başlamadan) | Otomatik `UNKNOWN` / void yok; birikme eriyince normal ödeme | P-08 |
| Sipariş ile expiry aynı anda | Tek kazanan | L-04, L-07 |
| Simülatör uzun süre erişilemez | Stok tutulur; overdue alarmı | R-08 |
| Sıcak satırda kilit zaman aşımı | Sınırlı retry → `503` | D-04 |
| Aynı rezervasyonu iki expiry worker'ı dener | Stok bir kez serbest | L-11 |
| Redis / Kafka devre dışı (ileride) | PostgreSQL doğruluğu korunur | — |

**Kapsam eşlemesi ve tekrar (TEST-009, 25.12.2026).** Hepsi Testcontainers'taki gerçek PostgreSQL'de çalışır; `Thread.sleep` yoktur (latch, test hook'u, DB saatine göreli fixture, `pg_stat_activity` beklemesi, açık koşullu Awaitility). "Build'de" sütunu, her `./mvnw verify` koşusunun senaryoyu kaç kez çalıştırdığını verir: `@RepeatedTest(Repetitions.CHAOS)` veya satırları `Repetitions.times(Repetitions.CHAOS, ...)` ile tekrarlanan parameterized test (`Repetitions.CHAOS = 20`, `support/Repetitions.java`). Böylece flaky bir senaryo şans eseri geçmez, build'i düşürür. Sınıflar `backend/src/test/java/com/flashforge/` altındadır.

| §8 senaryosu | ID | Test (sınıf#metot) | Build'de |
|---|---|---|---|
| DB transaction'ının ortasında exception | D-02 | `shared/transaction/DatabasePolicyIT#d02ACheckedExceptionRollsTheCommandBack` | 20 |
| | I-05 | `reservation/ReservationIT#i05AnUnexpectedFailureBeforeCommitLeavesNoRecord` (TEST-009: kota, tek idempotency kaydı ve tüm invariant kontrolleri eklendi) | 20 |
| | O-02 | `reservation/ReservationIT#o02AFailureInTheTransactionRollsBackTheReservationAndItsEvent` (outbox insert'ü ve son yazım olan idempotency tamamlaması; aynı eklemeler), `outbox/OutboxWriterIT#o02TheEventIsRolledBackWithTheBusinessChange` | 2 × 20, 20 |
| API yanıtı kaybolur, istemci tekrar gönderir | I-01, I-14 | `reservation/ReservationIT#i01TheSameRequestAgainIsReplayed`, `order/OrderIT#i14TheSameOrderRequestAgainIsReplayed` | 20, 20 |
| Worker olayı claim ettikten sonra kapanır | O-04, O-14 | `outbox/OutboxDispatcherIT#o04AnEventOfACrashedWorkerIsClaimedAgainAfterItsLeaseExpires`, `#o14AnExpiredLeaseIsTakenOverWithANewToken` | 20, 20 |
| | P-02 | `payment/PaymentLeaseIT#p02ACrashAfterAuthorizeIsRecoveredByRedeliveryWithoutASecondPayment` | 20 |
| | R-17 | `payment/ReconciliationLeaseIT#r17AnExpiredLeaseIsTakenOverAndTheOldTokenIsDeadEverywhere` | 20 |
| Worker istek gönderildikten sonra çöker | P-10 | (a) `payment/PaymentLeaseIT#p02...`; (b), (c) `payment/StalePendingRecoveryIT#p10ACrashAfterTheRequestIsRecoveredSafely` | 20; 2 × 20 |
| Eski lease sahibi geç sonuç yazar | O-05 | `outbox/OutboxDispatcherIT#o05TheCompletionOfAStaleOwnerRollsBackItsBusinessEffect`, `#o05ALateDispatcherDiscardsItsResult` | 20, 20 |
| | O-15 | `payment/PaymentLeaseIT#o15AnOldOwnersLateOutcomeIsDiscarded` | 20 |
| | R-10, R-15 | `payment/ReconciliationLeaseIT#r10AnOldOwnersLateRescheduleChangesNothing`, `#r15AnOldOwnersLateOutcomeIsDiscarded` | 20, 20 |
| Lease kaybedilmiş worker dış çağrıya başlamak ister | O-16 | `payment/PaymentLeaseIT#o16aARenewalWithALostTokenRollsD0BackAndSendsNothing`, `#o16bARenewalOfAnExpiredLeaseRollsD0BackAndTheNextClaimPays`; `outbox/OutboxDispatcherIT#o16ALostOrExpiredLeaseIsNotRenewed` | 20, 20, 20 |
| | R-16 | `payment/ReconciliationLeaseIT#r16aARenewalWithALostTokenMakesNoCall`, `#r16bARenewalOfAnExpiredLeaseMakesNoCallAndTheNextClaimReconciles` | 20, 20 |
| `authorize` timeout | R-01 – R-08, R-14 | `payment/ReconciliationIT#r01ATimeoutInTheHandlerMakesTheAttemptUnknownWithItsSchedule`, `#r02ADefiniteQueryAnswerIsApplied` (3 satır), `#r03AQueryAnsweredPendingIsRescheduled`, `#r04ADelayBeyondTheDeadlineIsCutToTheDeadline`, `#r05r06r07AfterTheDeadlineTheVoidAnswerIsApplied` (4 satır), `#r08AnUnreachableProviderNeverReleasesTheStock`, `#r14NotFoundBeforeTheDeadlineAuthorizesAgainWithTheSameId` (3 satır) | metot / satır başına 20 |
| | P-11 | (a) `payment/PaymentInitiationIT#p11aALostResponseMakesTheAttemptUnknownInsteadOfRetrying`, (b) `#o12ARequestThatWasNotSentIsRetriedAndTheRetryCompletesThePayment`, (c) `payment/ReconciliationIT#p11cAQueryTimeoutIsRescheduled` | 20, 20, 20 |
| Aynı ID ile çoklu `authorize` | P-09 | (a) `paymentsimulator/PaymentSimulatorIT#p09aConcurrentAuthorizesOfOneIdCreateOneRowAndOneDecision` (her turda 20 eşzamanlı istek), (b) `payment/LatePaymentRecoveryIT#p09bThreeRequestsWithTheSameIdMakeOnePayment`, (c) `paymentsimulator/PaymentSimulatorIT#s03AnotherAmountOrCurrencyIsAnInvalidRequestAndChangesNothing` | 20, 20, 20 |
| | S-02 | `paymentsimulator/PaymentSimulatorIT#s02ARepeatedAuthorizeReturnsTheFirstDecision` | 20 |
| `authorize` isteği gecikir, void önce uygulanır | P-03 | `payment/LatePaymentRecoveryIT#p03AnAuthorizeThatArrivesAfterTheVoidIsRefused` | 20 |
| `OrderCreated` dead letter | P-04 | `payment/StalePendingRecoveryIT#p04ADeadLetteredDispatchIsRecovered` (`SUCCEED`, `FAIL`) | 2 × 20 |
| Outbox birikmesi > 5 dk | P-08 | `payment/StalePendingRecoveryIT#p08AnOutboxBacklogIsNeverVoided` | 20 |
| Sipariş ile expiry aynı anda | L-04, L-07 | `order/OrderConcurrencyIT#l04TheOrderAndTheExpiryNeverBothWin`, `order/OrderLockWaitIT#l07TheReservationExpiresWhileTheOrderWaitsForItsLock` | 200, 50 (önceden) |
| Simülatör uzun süre erişilemez | R-08 | `payment/ReconciliationIT#r08AnUnreachableProviderNeverReleasesTheStock` (her koşuda 20 erişilemeyen tur) | 20 |
| Sıcak satırda kilit zaman aşımı | D-04 | `shared/transaction/DatabasePolicyIT#d04ALockHeldBeyondLockTimeoutIsRetriedThreeTimesThenReported503` | 1 (koşu başına ~6 sn); ayrı hedefli koşuda 20 (25.12.2026) |
| Aynı rezervasyonu iki expiry worker'ı dener | L-11 | `reservation/ReservationExpiryConcurrencyIT#l11TwoWorkersExpireEachReservationExactlyOnce` | 3; ayrı hedefli koşuda 20 (25.12.2026) |
| Redis / Kafka devre dışı (ileride) | — | MVP'de Redis ve Kafka yok; senaryo onlar eklendiğinde yazılır | — |

**Veritabanı kesintisi ve worker çökmesi (TEST-009, 25.12.2026).** Proje sahibinin hata listesi için eklenen senaryolar (`chaos/` paketi). Hata enjeksiyonu yalnızca test kodundadır (`support/DatabaseChaos.java`); ana kodda hook yoktur:

- **Kapı:** Seçilen yazımda (ör. `ReservationCreated` / `ReservationExpired` / `PaymentSucceeded` outbox insert'ü) testin tuttuğu advisory lock'u bekleyen bir trigger. Uygulamanın transaction'ı tam o satırda, önceki yazımları yapılmış olarak durur; önceki yazımlar `pg_locks` üzerinden doğrulanır, bekleme `pg_stat_activity` ile görülür.
- **Öldürme:** `pg_terminate_backend` oturumu kapatır; istemci PostgreSQL yeniden başlatılırken gönderilen `57P01`'i alır ve açık transaction geri alınır (süreç veya bağlantı ölümüyle aynı).
- **Kesinti:** `ALTER DATABASE ... ALLOW_CONNECTIONS false` (bakım veritabanı `postgres` üzerinden) + diğer bütün oturumların öldürülmesi; havuzlara önce soft eviction uygulanır, böylece kesinti boyunca her erişim yeni bağlantı ister ve havuzun bağlantı zaman aşımında düşer (Hikari'nin 500 ms'lik doğrulamasız ödünç penceresine bağlı zamanlama kalmaz). Kesinti bitince test, havuzların yeniden dolmasını bekler (kurtarma kanıtı).
- Toxiproxy kullanılmadı: aynı davranışlar (kesik bağlantı, kabul edilmeyen bağlantı, geri dönüş) yeni imaj ve bağımlılık olmadan, PostgreSQL'in kendi sinyalleriyle deterministik olarak üretiliyor.

| ID | Senaryo | Beklenen | Test (sınıf#metot) | Build'de |
|---|---|---|---|---|
| X-01 | Kesinti, bir rezervasyonu transaction'ının ortasında (stok, kota, rezervasyon, kalem ve idempotency yazılmış, outbox insert'ünde) keser; kesinti sürerken yeni istek gelir | İkisi de `503 SERVICE_BUSY` + `Retry-After: 1` (problem+json, correlation ID); hiçbir yazım commit edilmez; DB dönünce aynı anahtarlar birer kez `201` (replay değil); stok ve kota rezervasyon başına bir kez; invariant'lar | `chaos/DatabaseOutageIT#requestsDuringAnOutageFailCleanlyAndTheSameKeysWorkOnceTheDatabaseIsBack` | 20 |
| X-02 | Yalnızca isteğin kendi bağlantısı transaction ortasında (outbox insert'ünde) kopar, DB ayakta kalır | Transaction geri alınır, istemci `503 SERVICE_BUSY` + `Retry-After: 1` alır (kopan bağlantı, ADR-011 §5 Ek 26.12.2026; sunucuda tekrar denenmez); havuz ölü bağlantıyı atar; aynı anahtar bir kez `201` | `chaos/DatabaseOutageIT#aRequestWhoseConnectionIsKilledMidTransactionLeavesNothingAndItsKeyWorksAgain` | 20 |
| X-03 | Kesinti sırasında expiry, outbox, mutabakat ve T6' turları | Her tur etkisiz durur (claim yok, değişiklik yok; expiry turu `failure` sayılır); DB dönünce sonraki turlar işi bir kez yapar (rezervasyon expire, yeni sipariş ödenir, `UNKNOWN` attempt T4) | `chaos/DatabaseOutageIT#workerRoundsFailDuringAnOutageAndTheNextRoundsLoseNothing` | 20 |
| X-04 | Dispatcher `authorize` (`SUCCEEDED`) sonrasında DB'yi kaybeder | Sonuç ve hata kaydı yazılamaz, olay lease'i elinde kalır; lease dolana kadar kimse almaz; sonra yeniden claim → D0 → aynı ID → kayıtlı karar → tek T4 | `chaos/DatabaseOutageIT#aDispatchThatLosesTheDatabaseAfterAuthorizeIsTakenOverAfterItsLeaseAndPaysOnce` | 20 |
| X-05 | Mutabakat `query` (`SUCCEEDED`) sonrasında DB'yi kaybeder | T4 de R1 de yazılamaz, attempt lease'i elinde kalır; lease dolana kadar kimse almaz; sonra tek T4 | `chaos/DatabaseOutageIT#aReconciliationThatLosesTheDatabaseAfterItsQueryIsTakenOverAfterItsLeaseAndAppliesTheOutcomeOnce` | 20 |
| X-06 | Expiry worker'ı T3'ün ortasında ölür (`ReservationExpired` insert'ünde) | Birim tamamen geri alınır (`ACTIVE`, stok ve kota tutulu, olay yok, tur `failure`); yeniden başlayan worker bir kez serbest bırakır, sonraki tur bir şey bulmaz; tek `ReservationExpired` | `chaos/WorkerCrashIT#anExpiryWorkerKilledMidUnitLeavesNothingAndTheRestartedWorkerReleasesTheStockOnce` | 20 |
| X-07 | Ödeme handler'ı sonuç transaction'ında ölür (T4 yazılmış, `PaymentSucceeded` insert'ünde) | T4 tamamen geri alınır; olay ölü worker'ın lease'inde kalır, lease dolana kadar kimse almaz; sonra tek T4, simülatörde tek kayıt (`authorize_calls = 2`) | `chaos/WorkerCrashIT#aPaymentHandlerKilledInItsOutcomeTransactionIsTakenOverAfterItsLeaseAndPaysOnce` | 20 |
| X-08 | Veritabanı bağlantıları kapatmadan donar (`docker pause`); bir rezervasyon transaction'ının ortasında, bir istek de donma sırasında gelir | İkisi de donma sürerken `503 SERVICE_BUSY` + `Retry-After: 1` alır; sonra aynı anahtarlar birer kez `201` (replay değil); stok ve kota rezervasyon başına bir kez | `chaos/DatabaseFreezeIT#requestsAreAnsweredWhileTheDatabaseIsFrozenAndTheirKeysWorkAfterwards` | 1 (~10 sn); ayrı hedefli koşuda 10 (28.12.2026) |
| X-09 | Expiry turu T3'ün ortasındayken veritabanı donar | Tur donma sürerken `failure` ile biter (worker `socketTimeout` 20 sn); sonraki tur stoğu bir kez serbest bırakır | `chaos/DatabaseFreezeIT#aWorkerRoundEndsWhileTheDatabaseIsFrozenAndTheNextOneDoesItsWorkOnce` | 1 (~25 sn) |

`DatabaseFreezeIT` kendi container'ını dondurur (`support/DatabaseFreeze.java`). Container test bitince, hata olunca ve en geç 60 sn sonra bir zamanlayıcıyla yeniden çalıştırılır.

**Üç uygulama kopyası (ADV-003, 29.12.2026).** `tests/multi-instance/run.mjs` tek PostgreSQL'e bağlı üç backend container'ı açar ve ikisini iş ortasında `SIGKILL` ile öldürür. İstemciler yük dengeleyicinin arkasındaymış gibi davranır: yanıt gelmezse veya `503` dönerse aynı `Idempotency-Key` ile sıradaki kopyayı dener. CI'daki `multi-instance` job'ı her push'ta çalıştırır (yaklaşık 5 dk). Bir kaydın hangi kopyada olduğu lease token'ının başındaki host adından okunur.

| Tekrarlanan senaryo | Üç kopyayla nasıl sınanır | Beklenen |
|---|---|---|
| Şema kurulumu | Üç kopya boş veritabanında aynı anda açılır | Her migration bir kez uygulanır |
| Oturum (ADR-012) | Bir kopyada açılan oturum diğerlerinde kullanılır | Üçü de kabul eder |
| Idempotency (ADR-007) | Aynı anahtar üç kopyaya aynı anda gönderilir | Tek rezervasyon; iki yanıt replay |
| Müşteri limiti (CAM-003) | Bir müşteri, sınırı 1 olan ürünü üç kopyadan aynı anda, üç ayrı anahtarla ister | Tek rezervasyon, iki `CUSTOMER_LIMIT_EXCEEDED` |
| Fazla satış | 300 müşteri 100 adetlik stoğa aynı anda istek gönderir | Tam 100 rezervasyon, 200 `INSUFFICIENT_STOCK` |
| O-03 | 100 siparişin olaylarını üç dispatcher paylaşır | Ödeme başına tek sonuç olayı, sağlayıcıda tek kayıt, dead letter yok |
| O-14 | `app-2`, elinde geçerli bir outbox lease'i varken dondurulup öldürülür | Olayı başka kopya tamamlar; 100 sipariş `CONFIRMED`, stok 0/0 |
| R-09 | Sonucu belirsiz 24 ödemeyi mutabakat worker'ları paylaşır | Hepsi bir kez `VOIDED`; stok 24/0 |
| R-17 | `app-3`, elinde geçerli bir mutabakat lease'i varken dondurulup öldürülür | Ödemeyi başka kopya sonuçlandırır |
| L-11 | 84 rezervasyonun süresi, kalan iki kopyanın expiry worker'ları çalışırken dolar; 24'ünün siparişi ve sonucu belirsiz ödemesi vardır | Siparişsiz 60'ın stoğu bir kez döner, rezervasyon başına tek `ReservationExpired`; siparişli 24'ün stoğu ayrılmış kalır |

Sonda bekleyen olay ve sonuçsuz ödeme kalmadığı, ardından benchmark'ın sekiz veritabanı kontrolü (`tests/performance/sql/invariants.sql`) doğrulanır. Bu test doğruluğu sınar, hızı ölçmez. Expiry sırasında ölen bir worker burada sınanmaz; o durum X-06'dadır.

Rezervasyonun commit öncesi geri alınması I-05 / O-02'de, outbox yazımının iş transaction'ıyla tutarlılığı O-01 / O-02'de (`outbox/OutboxWriterIT`, 20'şer tekrar) doğrulanır. `DatabaseOutageIT` kendi Spring context'inde (kendi container'ı) çalışır: HTTP ve worker havuzlarının bağlantı zaman aşımı 250 ms (Hikari'nin kabul ettiği en küçük değer), HTTP havuzu 5 bağlantı (kesinti hızlı düşsün, havuz hızlı dolsun; sınıflandırma ve kurtarma bu değerlere bağlı değil).

**Bulunan hata ve düzeltme (TEST-009).** X-01 ilk koşuda, kesinti sırasında oturumlu her isteğin (public GET dahil) Tomcat'in HTML `500` sayfasını aldığını gösterdi: oturum okuması (Spring Session JDBC) filter zincirinde, Spring MVC'den önce başarısız oluyor, hata sayfasının dispatch'i oturumu tekrar okumaya çalışıp yine düşüyordu. ADR-011 §5 "Hikari bağlantı zaman aşımı → 503" der. Düzeltme: `shared/error/FilterDatabaseFailureFilter` (correlation filter'ından hemen sonra, oturum filter'ından önce) filter zincirindeki DB hatasını aynı `ApiExceptionHandler`'a verir: erişilemeyen DB `503 SERVICE_BUSY` + `Retry-After`, diğer DB hataları `500 INTERNAL_ERROR`, ikisi de problem+json; commit edilmiş yanıta dokunmaz. Regresyon: X-01 ve `shared/error/FilterDatabaseFailureFilterTest`. Transaction ortasında kopan bağlantı (`57P01`, `08xxx`) önce sınıflandırılmamıştı ve DB erişilebilir kaldığında `500 INTERNAL_ERROR` dönüyordu (X-02). Proje sahibinin 26.12.2026 kararıyla `503 SERVICE_BUSY` döner (ADR-011 §5 Ek); regresyon: X-02 ve `DatabaseFailuresTest`.

## 9. CI kalite kapıları

Önerilen CI sırası:

1. Format ve lint kontrolü.
2. Backend compile ve unit testler.
3. Backend integration testleri (PostgreSQL Testcontainer).
4. Frontend typecheck, lint ve unit/component testleri.
5. Production build.
6. E2E smoke test (ortam uygun olduğunda).
7. Dependency ve güvenlik taraması (araç ve eşikler ayrıca belirlenecek).

Kalıcı tek dal `main`'dir. Değişiklik önce geçici bir `ci/<konu>` dalında CI'dan geçer, sonra `main`'e fast-forward edilir (`ProjectRules.md` §8).

- Tam test ve build koşuları yerelde değil, GitHub Actions'ta yapılır (`AGENTS.md`, 29.12.2026).
- Her commit imzalıdır; force push yapılmaz.
- CI (ENV-006) her push'ta çalışır. Başarısız bir koşu yeni bir düzeltme commit'iyle giderilir.
- **Uygulama (ENV-006, 24.12.2026):** `.github/workflows/ci.yml` her `push`, `pull_request` ve elle tetiklemede çalışır; tek job `./mvnw -B clean verify` koşturur (adım 2 ve 3: Surefire unit, Failsafe + Testcontainers `postgres:18.7` integration). Yetki `contents: read`, secret gerekmez; action'lar commit SHA'sına sabitlenmiştir. Toplamlar çalışma sayfasının özetine yazılır, Surefire/Failsafe raporları 14 gün artifact olarak saklanır. İmaj yayını ayrı workflow'dadır (`publish-package.yml`). Adım 1, 4–7 o tarihte yoktu.
- **Güncelleme (ENV-006, 27.12.2026):** ayrı `frontend` job'ı Node 26 ile `npm ci`, `typecheck`, `lint`, `test` ve production `build` çalıştırır (adım 4, adım 5'in ve adım 1'in frontend kısmı). Backend lint/format ve güvenlik taraması (adım 7) henüz yoktur.
- **Güncelleme (TEST-007, 28.12.2026):** ayrı `e2e` job'ı backend imajını ve PostgreSQL'i izole bir Compose projesinde başlatır, `npm run test:e2e` ile 21 tarayıcı testini koşar (adım 6). Yerelde: `bash tests/e2e/stack.sh up`, `cd frontend && npx playwright install chromium && npm run test:e2e`, sonunda `bash tests/e2e/stack.sh down`.
- **Güncelleme (ADV-003, 29.12.2026):** ayrı `multi-instance` job'ı üç uygulama kopyasını tek veritabanında sınar (§8). `e2e` job'ı ayrıca `compose.yaml`'ı `app` profiliyle açar ve arayüzün yanıt verdiğini kontrol eder.

## 10. Çıkış kriterleri

MVP test aşamasının tamamlandığı söylenmeden önce şunların hepsi sağlanmalıdır. **Durum (28.12.2026): hepsi sağlandı**; kanıtlar `TestReport.md` ve §3–§8 eşleme tablolarındadır. D-10 bir test değil, kod incelemesi kuralıdır.

- [x] Stok ve durum invariant testleri geçer (§3.1).
- [x] Overselling concurrency testi gerçek PostgreSQL'de geçer (§3.2).
- [x] Idempotency testleri I-01 – I-15 geçer.
- [x] Yaşam döngüsü testleri L-01 – L-11 geçer; L-07 deterministik olarak (≥ 50 tekrar, flaky değil) geçer.
- [x] Mutabakat testleri R-01 – R-17 ve takılı PENDING testleri P-01 – P-11 geçer.
- [x] Simülatör testleri S-01 – S-08 geçer.
- [x] Girdi, kampanya, kimlik ve DB politikası testleri (V, C, A, D) geçer.
- [x] Outbox ve worker testleri O-01 – O-12 ve O-14 – O-17 geçer (O-13 kaldırıldı).
- [x] Lease ve kurtarma testleri (O-14 – O-16, R-15 – R-17, P-08 – P-11) Testcontainers üzerinde gerçek PostgreSQL ile, `Thread.sleep` olmadan (test hook + DB'ye göreli zaman fixture'ı + Awaitility) ≥ 20 tekrarda flaky olmadan geçer.
- [x] (CAM-003 uygulandıysa) Q-01 – Q-06 geçer.
- [x] Ana Storefront E2E akışı ve ana Admin akışları geçer.
- [x] En az bir tekrarlanabilir k6 benchmark raporu üretilir.
- [x] Test ve benchmark talimatları README veya dokümantasyonda bulunur.
