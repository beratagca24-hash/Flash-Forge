# FlashForge — Project Development Log

**Doküman durumu:** Aktif günlük  
**Başlangıç tarihi:** 21.12.2026  
**Kayıt politikası:** Append-only (kayıtlar geçmişe dönük silinmez/değiştirilmez)

> Bu günlük, proje sürecindeki gerçek karar ve durum değişikliklerini kaydeder. Örnek veya henüz gerçekleşmemiş tamamlanma tarihleri yazılmaz. Görevlerin güncel durumu `ProjectToDoList.md` içinde tutulur; burası tarihsel değişiklik kaydıdır.

---

## 2026-12-21 — Planlama başlangıcı

### Proje yönü
- FlashForge, yüksek eşzamanlılıklı kampanya ve stok rezervasyon backend'i olarak tanımlandı.
- Backend kariyer hedefi doğrultusunda Java + Spring Boot tercih edildi.
- İlk mimari yaklaşım Modular Monolith olarak belirlendi.
- PostgreSQL stok doğruluğunun ana kaynağı olarak seçildi.
- Ödeme sağlayıcısı entegrasyonu yerine simüle edilmiş payment adapter kapsamı benimsendi.

### Frontend yönü
- Tek React uygulamasında iki ayrı arayüz kararlaştırıldı: Storefront ve Admin Dashboard.
- Frontend aday stack'i React + TypeScript + Vite + Tailwind CSS v4 olarak belirlendi.
- Sağlanan Shop tasarım dokümanı Storefront için görsel referans olarak değerlendirildi.
- Admin Dashboard için aynı token sistemini kontrollü kullanan, veri yoğunluğuna uygun ayrı tasarım yaklaşımı benimsendi.

### Dokümantasyon
- ProjectInfo, ProjectTechnology, ProjectToDoList, ProjectRules, ProjectLog, Architecture, DatabaseDesign, ApiSpecification ve TestingStrategy belgeleri planlandı.
- `FrontendArchitecture.md` ve `ProjectTechnology.md` ilk taslakları hazırlandı.
- Bu doküman seti gözden geçirme ve onay beklemektedir.

### Görev durumları
- Henüz hiçbir geliştirme görevi `DONE` olarak işaretlenmemiştir.
- `ProjectToDoList.md` içindeki görevler başlangıç durumu olarak `TODO` bırakılmıştır.

### Açık konular
- Authentication modeli (session/cookie veya token) kararlaştırılacak.
- Rezervasyon TTL ve kampanya başına müşteri limiti netleştirilecek.
- Frontend arayüz dili ve erişilebilirlik ayrıntıları netleştirilecek.
- Benchmark donanımı, senaryoları ve sayısal performans hedefleri belirlenecek.
- Sürüm aileleri geliştirme ortamı kurulurken yeniden uyumluluk kontrolünden geçirilecek.

---

## 2026-12-21 — Kodlama öncesi tasarım açıklarının kapatılması

### Kararlar
- **Rezervasyon–ödeme yarışı:** Sipariş oluşturma, rezervasyonu aynı transaction'da koşullu olarak `ACTIVE → PAYMENT_PENDING` durumuna geçirir. Expiry worker yalnızca `ACTIVE` kayıtları işler (ADR-006).
- **UNKNOWN kilidi:** Belirsiz ödeme için mutabakat üst süre sınırı (varsayılan 15 dk) belirlendi. Deadline'da simülatöre `void` gönderilir; stok kesin sonuç olmadan serbest bırakılmaz (ADR-006).
- **Durum makinesi:** Reservation, order ve payment attempt için birleşik geçiş tablosu (T1–T7) `Architecture.md` §6.0'a eklendi. Rezervasyondaki `PAYMENT_UNKNOWN` ve order'daki `CANCELLED` durumları kaldırıldı (ADR-006).
- **Kampanya stoğu:** MVP'de flash sale stoğu = ürün `inventory` bakiyesi. Invariant ürün seviyesinde yeniden tanımlandı.
- **Tek ürünlü rezervasyon:** MVP'de `items` tam olarak bir eleman içerir; `reservation_items(reservation_id)` UNIQUE. Tüm transaction'lar için kilit sırası kuralı eklendi.
- **Müşteri limiti:** Kota tablosu ve koşullu atomik upsert ile tasarlandı. Doğrulanmış kimliğe bağlı olduğu için SEC-002 sonrasına ertelendi (CAM-003).
- **Idempotency:** Yalnızca başarılı sonuç saklanır. İş hatası kayıt bırakmaz ve aynı key ile yeniden çalıştırılabilir. `state` / `IN_PROGRESS` kaldırıldı (ADR-007).
- **Olay kataloğu:** `Architecture.md` §6.5'e eklendi. `OrderCreated` handler'ı ödeme simülatörünü çağırır. Simülatör sözleşmesi (`authorize` / `query` / `void`, `paymentAttemptId` ile idempotent) tanımlandı.

### Görevler
- `CAM-003` eklendi (P1, bağımlılıklar: SEC-002, CAM-002, RES-001).
- `RES-002` ve `ORD-002` görevlerine `SEC-001` bağımlılığı eklendi.
- `PAY-002` görevine `OUT-003` bağımlılığı eklendi; görev başlığı OrderCreated handler'ını kapsayacak şekilde güncellendi.
- `BE-002` ve ADR-002 modül listesine Identity eklendi.
- DB-005, DB-006, DB-007, DB-008, CAM-002, RES-003, RES-004, ORD-001, PAY-001, PAY-003, OUT-003 ve TEST-004 kabul kriterleri yeni kararlarla eşlendi.
- Hiçbir görevin durumu değişmedi; tümü `TODO`.

### Açık konular
- Rezervasyon TTL varsayılanı, auth modeli (SEC-001), `POST /orders` HTTP status kodu ve idempotency retention süresi hâlâ açık.
- ADR-006 ve ADR-007 onay bekliyor (PL-004).

---

## 2026-12-21 — Teknik denetim bulgularının (F-01 – F-21) dokümantasyonda giderilmesi

Bu kayıt yalnızca dokümantasyon değişikliğidir. Kod, SQL migration, dependency veya Git işlemi yapılmamıştır.

### Düzeltme
- Önceki kayıtta ADR-006 ve ADR-007 "Accepted (onay bekliyor)" olarak işaretlenmişti; `Architecture.md` ve `ProjectInfo.md`'de bu kararlar "ACCEPTED" yazılmıştı. Bu, kullanıcı onayı olmadan verilmiş bir durumdu.
- Her iki ADR ve ilgili tablolar **PROPOSED** olarak düzeltildi.

### Belgeler
- **Yeni ADR'ler** (hepsi PROPOSED):
  - ADR-008: ödeme simülatörünün atomik durum makinesi.
  - ADR-009: zaman kaynağı olarak DB saati.
  - ADR-010: worker lease modeli.
  - ADR-011: persistence ve DB çalışma politikası.
  - ADR-012: session cookie authentication.
- **Yeniden yazılanlar:** ADR-006 ve ADR-007.
- **Yeniden yazılanlar (v0.3):** `Architecture.md`, `DatabaseDesign.md`, `ApiSpecification.md`, `TestingStrategy.md`, `ProjectToDoList.md`.
- **Hedefli güncellemeler:** `ProjectInfo.md` (v0.3), `ProjectTechnology.md` (v0.3), `ProjectRules.md` (v0.2), `FrontendArchitecture.md` (v0.2), ADR-005 (bölüm referansı).
- **Bölüm numarası değişikliği:** `Architecture.md` olay kataloğu §6.5'ten §6.9'a taşındı.

### Önerilen tasarım değişiklikleri (PROPOSED, onay bekliyor)
- **T2 sipariş oluşturma:** Önce `SELECT ... FOR UPDATE` + sahiplik kontrolü, sonra `clock_timestamp()` ile koşullu geçiş. Uygulama `Clock`'u kalıcı zaman kararlarından çıkarıldı.
- **Ödeme durumları:** Ödemeye `VOIDED` terminal durumu ve `PaymentVoided` olayı eklendi. T7 yalnızca onaylanmış void ile uygulanır.
- **Yeni geçişler:** T6' (stale PENDING kurtarma) ve R1 (yeniden zamanlama).
- **Mutabakat zamanlaması:** `LEAST(jitter, deadline)`. Deadline sonrası void her 5 dakikada bir, süresiz tekrar denenir. Overdue tanımı, manuel mutabakat endpoint'i, metrikler ve alarmlar eklendi.
- **Worker'lar:**
  - Expiry ve stale recovery: kayıt başına tek transaction + `SKIP LOCKED`.
  - Mutabakat ve outbox: kalıcı lease + fencing token; lease 30 sn, batch 5.
- **Kimlik:** `users` tablosu; `reservations` ve `orders` tablolarına `customer_id NOT NULL`; `customer_reference` kaldırıldı.
- **Idempotency:** Kapsam `(scope, principal_id, idempotency_key)`. Yanıt alanları nullable + deferred constraint trigger. 24 saat saklama ve cleanup.
- **Persistence:** READ COMMITTED açıkça belirtildi; `rollbackFor = Exception.class`; üç ayrı bağlantı havuzu; `lock_timeout` / `statement_timeout`; `40P01`, `40001` ve `55P03` için sınırlı retry → `503 SERVICE_BUSY`. JPA/JDBC tablo ayrımı yapıldı; `inventory.version` kaldırıldı.
- **Kampanya:** Kampanyasız satış MVP dışı; `campaign_id NOT NULL`. Kampanya durumları `DRAFT` / `PUBLISHED` / `ENDED`; etkin durum türetilir; `CANCELLED` kaldırıldı.
- **Rezervasyon:** Miktar en fazla 5 (konfigüre edilebilir); DB'de `quantity >= 1`.
- **Müşteri limiti:** `max_quantity_per_customer` için `NULL` veya `> 0` kontrolü.
- **API:** `POST /reservations` ve `POST /orders` için `201` + `Location`. `GET /reservations/{id}` yanıtına nullable `orderId` eklendi. Hata kataloğu genişletildi.
- **Global kilit sırası:** `idempotency_records` ve `outbox_events` eklendi; her transaction için kontrol edildi.

### Görevler
- **Yeni görevler:** `BE-006`, `DB-012`, `DB-013`, `SEC-003`, `PAY-004`, `OPS-005`, `OPS-006`, `FE-007`.
- **Bağımlılık düzeltmeleri:**
  - DB-004→DB-003, DB-005→DB-003, DB-006→DB-005, DB-007→DB-006.
  - ORD-001→DB-007 ve OUT-001; RES-004→OUT-001.
  - RES-001, RES-002, ORD-001, ORD-002, CAM-003 ve FE-004 → SEC-003.
- **Öncelik değişiklikleri:** SEC-002 P1→P0; DB-007 P1→P0.
- **Doğrulama:** Bağımlılık grafiği scriptle kontrol edildi. Sonuç: 85 görev, tanımsız bağımlılık yok, döngü yok, migration sırası ile tutarlı.
- Hiçbir görevin durumu değişmedi; tümü `TODO`.

### Açık konular
- ADR-006 – ADR-012 ve `Architecture.md` §14'teki önerilen değerler kullanıcı onayı bekliyor (PL-004, SEC-001).
- Deferred constraint trigger'ın satırın commit anındaki güncel hâlini gördüğü, DB-008'de integration testiyle doğrulanacak.
- Spring Security'nin SPA için önerdiği CSRF yapılandırması, SEC-002'de kullanılan sürümün resmi dokümantasyonuyla doğrulanacak.
- Audit log saklama süresi ve kampanya fiyatının normal fiyatı aşıp aşamayacağı hâlâ TBD.

---

## 2026-12-21 — Son hedefli tasarım düzeltmeleri: PENDING kurtarma ve worker lease

Yalnızca dokümantasyon değişikliği. Kod, SQL migration veya Git işlemi yapılmadı. Bütün kararlar **PROPOSED** durumunda kalır ve PL-004 kapsamında kullanıcı onayı bekler.

### Güncellenen belgeler
- `Architecture.md` (v0.4): §6.0 (T6' koşulu, D0 satırı, kural 4/4a), §6.3, §6.5 (A0–A4 aşamaları, T6' sorgusu, outbox birikmesi), §6.6 ve §6.6.1 (tek kayıt claim, lease yenileme, deadline öncesi `NOT_FOUND` → aynı ID ile `authorize`), §6.7, §6.8, §6.10, §8, §9.5, §10, §13, §14.
- `DatabaseDesign.md` (v0.4): `payment_attempts.authorization_started_at`, `authorize_request_count`, `locked_at` ve yeni `CHECK` kısıtları; `outbox_events.locked_at`; `simulated_payments.authorize_calls`; T6' ve gönderilmemiş attempt index'leri.
- `TestingStrategy.md` (v0.4): R-14 – R-17, P-08 – P-11 ve O-14 – O-17 eklendi; R-03, P-01 – P-05 ve L-01 güncellendi; O-13 kaldırıldı (ID yeniden kullanılmaz); chaos tablosu ve çıkış kriterleri güncellendi.
- `ProjectToDoList.md` (v0.4): DB-007, DB-009, DB-013, PAY-001 – PAY-004, OUT-002, OPS-005, TEST-005, TEST-009 ve ADV-003 kabul kriterleri güncellendi.
- `ProjectTechnology.md` (v0.4), `ProjectRules.md`, `ProjectInfo.md` (§9 tablosu), `ApiSpecification.md` (manuel mutabakat çağrısı): hedefli tutarlılık güncellemeleri.
- ADR-006, ADR-008 ve ADR-010 revize edildi; ADR-011'de kapsam satırı güncellendi. Hepsi PROPOSED kaldı. Yeni ADR açılmadı, çünkü değişiklikler henüz onaylanmamış mevcut ADR'lerin kapsamındadır.

### Önerilen tasarım değişiklikleri (PROPOSED)
- **PENDING kurtarma:** Handler, `authorize` öncesinde D0 gönderim transaction'ında `authorization_started_at` alanını yazar. T6' yalnızca bu alan dolu ve 5 dakikadan eskiyse çalışır. Gönderilmemiş ödemeler otomatik olarak `UNKNOWN` yapılmaz veya void edilmez; alarm ve OUT-005 replay ile ilerletilir. Böylece outbox birikmesi satış kaybına yol açmaz.
- **`NOT_FOUND`:** Deadline öncesinde aynı `paymentAttemptId`, tutar ve para birimiyle `authorize` yeniden gönderilir; deadline sonrasında `void` uygulanır. Çift ödeme simülatörün ID başına tek kayıt kuralıyla önlenir.
- **Worker lease:** Batch claim (5) kaldırıldı. Tek kayıt claim, `locked_at`, claim başına benzersiz token, yalnızca dış çağrı öncesinde token ve süre kontrollü senkron yenileme (heartbeat yok), tüm sonuç yazımlarında token koşulu ve çağrı başına `lease ≥ timeout + transaction bütçesi + pay` kuralı (3 + 15 + 5 = 23 sn ≤ 30 sn) getirildi.

### Görevler
- Yeni görev yok; bağımlılık değişikliği yok. Bağımlılık grafiği scriptle yeniden kontrol edildi: 85 görev, tanımsız bağımlılık yok, döngü yok, migration sırası tutarlı.
- Hiçbir görevin durumu değişmedi; tümü `TODO`.

### Açık konular
- Yeni alanlar ve kurallar PL-004 onayını bekler.
- A0 durumundaki ödemeler (outbox birikmesi) için stok tutma süresinin üst sınırı yoktur. Bu bilinçli bir ödünleşimdir ve alarmla izlenir.

---

## 2026-12-21 — ADR-006 – ADR-012 kullanıcı tarafından onaylandı

### Kararlar
- Kullanıcı ADR-006 – ADR-012'yi onayladı ("ADR'leri onaylıyorum"). Bu ADR'lerin durumu `PROPOSED` → `Accepted (21.12.2026 — kullanıcı onayı, PL-004)` yapıldı; "Onay bekleyen noktalar" bölümleri "Onaylanan noktalar" olarak yeniden adlandırıldı.
- Bu ADR'lere dayanan etiketler `Architecture.md`, `ApiSpecification.md`, `DatabaseDesign.md`, `FrontendArchitecture.md`, `ProjectInfo.md`, `ProjectRules.md`, `ProjectTechnology.md` ve `TestingStrategy.md` içinde `ACCEPTED` olarak güncellendi.
- Bir ADR'ye bağlı olmayan değerler **PROPOSED** olarak kaldı: rezervasyon TTL (10 dk), `POST /orders` yanıtı (`201` + `Location`), rezervasyon miktarı (en fazla 5), kampanyasız satışın MVP dışı olması, kampanya durum modeli, müşteri başına limit modeli, para formatı, pagination, simülatör senaryo endpoint'i, admin replay kuralı, §13 alarm eşikleri ve bazı araç seçimleri (Lucide, Prettier, Actuator, Micrometer).

### Görevler
- `PL-004` — Status: TODO → IN_PROGRESS. ADR'ler kabul edildi; `Architecture.md` §14'te ADR'ye bağlı olmayan satırların onayı bekleniyor.

### Diğer
- Belgelerin satır sonları LF olarak normalize edildi (içerik değişikliği yok).
- Dokümantasyon Git deposuna alınıp GitHub'a gönderildi (kullanıcı isteğiyle).

---

## 2026-12-21 — Phase 1: Backend temeli ve envanter eşzamanlılık motoru

Çalışma yerel `feature/backend-foundation-inventory` branch'inde yapıldı. Commit ve push yapılmadı.

### Görevler

**`TODO → DONE`**

- `ENV-002` — Maven Wrapper 3.3.4 (Maven 3.9.16) ve Java 25 kuruldu.
- `ENV-004` — `compose.yaml` hazırlandı: `postgres:18.7`, `pg_isready` healthcheck, `max_connections=50`; `.env.example` eklendi.
- `BE-001` — Spring Boot 4.2.1 iskeleti kuruldu; `/actuator/health` çalışıyor.
- `DB-002` — Flyway kuruldu; tablolar `flashforge` şemasında.
- `DB-003` — `V2` migration: `products`, `campaigns`, `campaign_products`.
- `DB-004` — `V3` migration: `inventory`.
- `INV-002` — Tek koşullu `UPDATE` ile atomik rezervasyon (`JdbcClient`, READ COMMITTED).
- `TEST-001` — surefire ile unit testler.
- `TEST-002` — failsafe ve Testcontainers (`postgres:18.7`), `InvariantAssertions`.

**`TODO → IN_PROGRESS`**

- `ENV-001` — `frontend/`, `infrastructure/` ve `tests/` henüz yok.
- `BE-006` — Yalnızca `@CommandTransaction` ve `BusinessException` var.
- `TEST-003` — Envanter seviyesi hazır; rezervasyon seviyesi RES-001'i bekliyor.

**Doğrulama**

- `./mvnw verify` → `BUILD SUCCESS`: 7 unit, 41 integration test; 0 hata, 0 atlanan.
- `InventoryConcurrencyIT`: 100 stok ve 1.000 eşzamanlı tekil istekte tam 100 başarılı, 900 yetersiz stok. Veritabanında `reserved = 100`. Test 5 tekrarın hepsinde geçti.
- Mutasyon kontrolü: rezervasyon geçici olarak atomik olmayan "oku, sonra yaz" biçimine çevrildiğinde aynı test 1.000 "başarılı" rezervasyon raporladı ve başarısız oldu. Değişiklik geri alındı.
- `docker compose up -d --wait`: container `healthy`, `max_connections` 50. Uygulama bu veritabanına karşı başladı, V2 ve V3 uygulandı, `/actuator/health` → `200 UP`, `/actuator/env` → `404`.

### Kararlar

- Envanter yalnızca JDBC ile yazılıyor (ADR-011). JPA bağımlılığı henüz eklenmedi; JPA ile yazılan ilk use case (CAT-001) ile gelecek.
- Flyway V1, DB-012 için boş bırakıldı (`DatabaseDesign.md` §7). V1 eklendiğinde yerel veritabanı sıfırlanacak (`docker compose down -v`).
- Yeni ADR gerekmedi. Kabul edilmiş ADR'ler değiştirilmedi.

### Engeller ve riskler

- Bazı `DONE` görevlerin planlama bağımlılıkları resmen kapanmadı: PL-001, PL-002 ve DB-001 (ER onayı). Bu görevler kullanıcının açık uygulama talimatıyla yapıldı.
- Spring Boot Actuator `ProjectTechnology.md` §7'de hâlâ `PROPOSED`. BE-001'in health kabul kriteri için kullanıldı.
- Hiçbir performans ölçümü yapılmadı. Test süreleri performans verisi değildir.

### Sonraki adımlar

- Kullanıcı onayı: PL-001, PL-002, DB-001 ve Actuator.
- Branch'in commit edilmesi ve gözden geçirilmesi (kullanıcı onayıyla).
- DB-012 (V1), CAT-001 ve RES-001.

---

## 2026-12-21 — Phase 1 onayı ve migration sürüm kuralı düzeltmesi

### Kararlar
- Flyway `V1` artık DB-012 için ayrılmıyor. Yeni migration'lar en yüksek sürümün devamını alır; DB-012 `V4` veya sonrası olacak. Yerel veritabanını sıfırlama gerekliliği kalktı. `DatabaseDesign.md` §7, `ProjectRules.md` §4 ve `ProjectToDoList.md` güncellendi. `V2`/`V3` dosyaları ve veritabanı geçmişi değiştirilmedi. Bu kayıt, bir önceki kayıttaki `V1` notunun yerine geçer.
- Kullanıcı Spring Boot Actuator'ı onayladı (`ProjectTechnology.md`: `ACCEPTED`); yalnızca `health` açık.

### Görevler
- `PL-001`, `PL-002`, `DB-001` — Status: TODO → DONE (kullanıcı onayı).

---

## 2026-12-21 — Phase 2 planlama onayı ve dokümantasyon düzeltmeleri

### Kararlar
- Kullanıcı onayladı: rezervasyon TTL 10 dk (aralık 1–30); rezervasyon başına en fazla 5 adet; kampanyasız satış MVP dışı; kampanya durumları `DRAFT`/`PUBLISHED`/`ENDED`; müşteri kotası Phase 3; `POST /reservations` ve `POST /orders` için `201 Created` + `Location`; tutarlar JSON string.
- Kampanya fiyatı: `0 < sale_price <= unit_price`; rezervasyonda snapshot. `sale_price > 0` `CHECK` değişikliği CAM-002'de yeni migration ile yapılacak.
- `POST /reservations` hata eşlemesine `CAMPAIGN_NOT_FOUND`, `PRODUCT_NOT_FOUND` ve `PRODUCT_NOT_IN_CAMPAIGN` ayrımı eklendi.
- Yeni ADR açılmadı; ADR dosyaları değiştirilmedi.

### Görevler
- `PL-004` — Status: IN_PROGRESS → DONE.
- `SEC-001` — Status: TODO → DONE (ADR-012 daha önce kabul edilmişti).
- `CAM-004` eklendi (frontend aşaması).
- `BE-006` kabul kriterleri ayrıldı; `CAT-001`, `CAM-001`, `CAM-002` `SEC-003`'e bağlandı; `CAM-001` → `DB-010`; `BE-003` → `BE-005`; `TEST-003` → `OUT-001`.
- Kriterlerden doğan döngüler giderildi: `SEC-003` artık rezervasyon veya sipariş gerektiren testleri beklemiyor.

### Diğer
- Belgeler: ProjectInfo, Architecture, DatabaseDesign, ApiSpecification, TestingStrategy, ProjectRules, ProjectToDoList.
- Düzeltme: Phase 1 sonrasındaki integration test sayısı 41 değil 48'dir (`ApplicationStartupIT`'ye eklenen 7 test); `./mvnw verify` ile 7 unit + 48 integration test geçti. Önceki kayıt değiştirilmedi.
- Kod, migration ve test sınıfı değiştirilmedi.

---

## 2026-12-21 — Phase 2 nihai karar kaydı ve uygulama planı

### Phase 2 planlama kararı
- Phase 2 planlaması tamamlandı ve kodlamaya geçme kararı verildi.
- Kritik görev bağımlılığı çelişkisi, tanımsız görev ID'si veya döngüsel bağımlılık kalmadı. 86 görev ID'si benzersiz.
- Phase 2 görevleri yalnızca `DONE` veya Phase 2 görevlerine bağlı.
- `BE-006`, `RES-*` ve `CAT-*` görevleri beklenmeden tamamlanabilir.
- Karar ve plan güncellemeleri 8 dokümana işlendi (ProjectInfo, ProjectRules, ProjectToDoList, ProjectLog, Architecture, DatabaseDesign, ApiSpecification, TestingStrategy). ADR dosyaları değiştirilmedi.

### Onaylanan iş kuralları ve kararlar
1. Rezervasyon TTL 10 dakika; yapılandırılabilir aralık 1–30 dakika.
2. Rezervasyon başına ürün miktarı üst sınırı 5.
3. Kampanyasız satış MVP kapsamında değil.
4. Kampanya durumları `DRAFT`, `PUBLISHED`, `ENDED`. Kampanya iptali MVP kapsamında değil.
5. Kampanya sona erse bile önceden oluşturulmuş `ACTIVE` rezervasyonlar kendi TTL süreleri boyunca geçerlidir.
6. Müşteri kampanya kotası Phase 3'e ertelendi. Kabul edilen tasarım: kota tablosu ve atomik upsert.
7. `POST /reservations` ve `POST /orders`: `201 Created` ve `Location` header'ı.
8. Para tutarları JSON içinde string olarak taşınır.
9. `DRAFT` kampanyaya rezervasyon isteği: `404 CAMPAIGN_NOT_FOUND`.
10. Pasif ürün: `409 PRODUCT_NOT_IN_CAMPAIGN`.
11. Ürünün normal fiyatı, aktif veya taslak kampanyada tanımlı `sale_price` değerinin altına düşürülemez.
12. Kampanya satış fiyatı pozitif olmalıdır. Mevcut `V2` migration'ı değiştirilmeden bu kısıt yeni bir migration ile uygulanacak (CAM-002).
13. `SEC-001`, kabul edilmiş ADR-012 doğrultusunda tamamlandı olarak işaretlendi.
14. Phase 2'de Outbox olayları `PENDING` kalır. Dispatcher Phase 2 kapsamında değildir. Bu nedenle Phase 2 tamamlandığında sistem production-ready olarak tanımlanmayacaktır.

### Phase 2 uygulama sırası
- A — Web temeli: `BE-005` → `BE-003` → `BE-002`
- B — Kimlik ve DB politikası: `DB-012` → `SEC-002` → `SEC-003`; ayrıca `BE-006`
- C — Altyapı tabloları: `DB-008`, `DB-009`, `DB-010`
- D — Katalog ve kampanya: `CAT-001` → `CAM-001` → `CAM-002`
- E — Rezervasyon çekirdeği: `DB-005` → `RES-001` → `OUT-001` → `TEST-003`
- F — Sorgu, süre dolumu ve temizlik: `RES-002`, `RES-003` → `RES-004`; ardından `OPS-006`

İlk kodlama görevi: **`BE-005` — Correlation ID altyapısı.**

### Phase 2 dışında kalanlar
| Konu | Erteleme nedeni ve bağımlılıklar |
|---|---|
| Müşteri kampanya kotası (`CAM-003`) | `SEC-003`, `CAM-002`, `RES-001`, `RES-004`, `PAY-002` ve `PAY-003`'e bağımlı; ödeme görevleri Phase 2'de yok |
| Sipariş akışı (`ORD-001`, `ORD-002`, `DB-006`, `DB-007`) | Phase 2 yalnızca rezervasyon motorunu kapsar. `ORD-001`, `RES-001`, `RES-003`, `DB-006`, `DB-007`, `DB-008`, `OUT-001` ve `SEC-003`'e bağımlı |
| Ödeme akışı (`DB-013`, `PAY-001` – `PAY-004`, `OPS-005`) | Sipariş akışına bağımlı; `PAY-002` ayrıca `OUT-003`'ü bekler |
| Outbox dispatcher (`OUT-002` – `OUT-005`) | Kapsam kararı: Phase 2'de yalnızca olay yazımı (`OUT-001`) var; olayları tüketen iş akışları Phase 3'te |
| İlgili testler (`TEST-004`, `TEST-005`) | Sipariş, ödeme ve dispatcher görevlerine bağımlı |

`CAM-004` ve `CAT-002` frontend aşamasına aittir.

### Mevcut proje durumu
- Phase 1 (backend temeli ve envanter eşzamanlılık motoru) tamamlandı ve testleri geçti.
- Son doğrulama: `./mvnw verify` başarılı, 7 unit + 48 integration test.
- Planlama güncellemelerinden önceki son commit: `main` üzerinde `6fd98db` (temiz çalışma ağacı). Bu kayıt ve doküman güncellemeleri onun üzerine commit edilir.
- Phase 2 henüz kodlanmadı. Sonraki çalışma `BE-005` ile başlar.

### Karar kaydı yazarlığı
- Kararları onaylayan: Kullanıcı
- Kararları dokümante eden: Claude Code
- Karar tarihi: 21.12.2026

---

## 2026-12-21 — Backend container imajı ve GHCR yayın workflow'u

### Yapılan
- `Dockerfile` (çok aşamalı, root olmayan kullanıcı), `.dockerignore` ve `.github/workflows/publish-package.yml` eklendi.
- `compose.yaml`'a `app` profili altında isteğe bağlı backend servisi eklendi; varsayılan `docker compose up` davranışı değişmedi.
- `README.md` dokümanlardaki iş kuralları, teknik kararlar ve paket kullanımıyla genişletildi.

### Doğrulama
- `docker compose --profile app up -d --wait --build`: imaj derlendi, `/actuator/health` `UP`, süreç `flashforge` kullanıcısıyla çalıştı.
- Workflow henüz GitHub'da çalıştırılmadı; imaj yayınlanmadı.

### Not
- Workflow yalnızca backend `verify` ve imaj yayınını kapsar. `ENV-006` (frontend dahil CI) `TODO` kalır.

---

## 2026-12-21 — BE-005: Correlation ID altyapısı (HTTP tarafı)

### Görevler
- `BE-005` — Status: TODO → IN_PROGRESS
  - Yapılan: `shared.correlation.CorrelationId` (header adı, MDC anahtarı, doğrulama/üretim) ve `CorrelationIdFilter` eklendi; `application.yaml` log satırlarına `[correlationId]` ekliyor.
  - Doğrulama: `./mvnw -B clean verify` başarılı; 26 unit + 54 integration testi, hata ve atlanan yok. Yeni testler: `CorrelationIdTest`, `CorrelationIdFilterTest`, `CorrelationIdIT`.
  - Açık: "worker'lar MDC'ye ID koyar" kriteri. Kodda henüz worker olmadığı için görev `DONE` yapılmadı.

### Kararlar
- Gelen `X-Correlation-ID` en fazla 64 karakter (`correlation_id` kolon genişliği) ve `A-Za-z0-9._-` olabilir. Uymayan değer için hata dönülmez, yeni UUID üretilir ve reddedilen değer loglanmaz (`ApiSpecification.md` §2).
- Filtre en yüksek önceliktedir ve error dispatch'te aynı ID'yi kullanır.
- İşlenmeyen hata filtrede ID ile bir kez loglanır, çünkü container'ın kendi logu MDC temizlendikten sonra yazılır. Query string ve header loglanmaz.
- Başka thread'lere otomatik context aktarımı yoktur.

### Sınırlar
- Hata gövdesine `correlationId` alanı `BE-003` kapsamındadır; bu görevde yalnızca header ve loglar vardır.

### Commit
- `feat(backend): implement correlation ID infrastructure`

---

## 2026-12-21 — BE-005 kapatıldı

### Görevler
- `BE-005` — Status: IN_PROGRESS → DONE
  - Doğrulama: `24c34b5` için `./mvnw -B clean verify` (26 unit + 54 integration) ve GitHub `publish-package` `verify` job'ı başarılı.

### Kararlar
- Kullanıcı onayıyla "worker'lar MDC'ye ID koyar" kriteri `BE-005`'ten çıkarılıp `OUT-002`, `RES-004`, `PAY-003`, `PAY-004` ve `OPS-006` kabul kriterlerine taşındı.

### Sonraki adımlar
- `BE-003` (ortak API hata formatı).

---

## 2026-12-21 — BE-003: Ortak API hata formatı

### Görevler
- `BE-003` — Status: TODO → DONE
  - Yapılan: `ErrorCode` (tek katalog), `Problems`, `ApiExceptionHandler`, `ApiErrorController`; `BusinessException` artık `ErrorCode` alıyor.
  - Doğrulama: `./mvnw -B clean verify`; 28 unit + 60 integration testi, hata ve atlanan yok. Yeni testler: `ErrorCodeTest`, `ApiErrorIT`.

### Kararlar
- Kataloğa, framework'ün ürettiği durumlar için `RESOURCE_NOT_FOUND` (404), `METHOD_NOT_ALLOWED` (405), `NOT_ACCEPTABLE` (406) ve `UNSUPPORTED_MEDIA_TYPE` (415) eklendi.
- Diğer 4xx framework hataları HTTP durumu korunarak `VALIDATION_FAILED`, 5xx hataları `INTERNAL_ERROR` olarak döner.

### Sınırlar
- Veritabanı zaman aşımı ve havuz hataları henüz `INTERNAL_ERROR` döner; `503 SERVICE_BUSY` ve `Retry-After` `BE-006` kapsamındadır.

### Sonraki adımlar
- `BE-002` (modüler paket yapısı).

---

## 2026-12-21 — BE-002: Modüler paket yapısı

### Görevler
- `BE-002` — Status: TODO → DONE
  - Yapılan: `catalog`, `campaign`, `inventory`, `reservation`, `identity`, `outbox`, `shared` paketlerine sorumluluk ve sınırı anlatan `package-info.java` eklendi.
  - Doğrulama: `./mvnw -B clean verify`; 28 unit + 60 integration testi.

### Sınırlar
- Paket sınırları belgelenmiştir; otomatik bir bağımlılık testiyle zorlanmaz.
- `order`, `payment`, `operations` ve `paymentsimulator` paketleri kendi görevlerinde açılır.

---

## 2026-12-21 — BE-006: Persistence ve veritabanı çalışma politikası

### Görevler
- `BE-006` — Status: IN_PROGRESS → DONE
  - Yapılan: `shared.persistence` (üç Hikari havuzu, `PoolRoutingDataSource`), `shared.worker` (4 thread'li `workerTaskScheduler`), `shared.transaction` (`TransientDbRetryExecutor`, `DatabaseFailures`); `ApiExceptionHandler` `503 SERVICE_BUSY` + `Retry-After: 1` döndürür.
  - Doğrulama: `./mvnw -B clean verify`; 47 unit + 72 integration testi, hata ve atlanan yok. D-01, D-02, D-04, D-05, D-07, D-11: `DatabasePolicyIT`; D-06: `HttpPoolExhaustionIT`; havuz ayarları: `ConnectionPoolsIT`; sınıflandırma ve retry: `DatabaseFailuresTest`, `TransientDbRetryExecutorTest`.
  - Elle kontrol: paketlenmiş uygulama Compose veritabanına karşı başladı (`spring.datasource.*` yolu), `/actuator/health` `UP`, PostgreSQL'de 26 bağlantı (20 + 4 + 2).

### Kararlar
- Worker transaction'larının worker havuzunu kullanması, bağlantıyı alan thread'e göre yönlendirmeyle sağlanır; repository'ler değişmedi (Architecture.md §9.4).
- Worker scheduler tipine göre enjekte edilmez; aksi hâlde Spring Boot'un `applicationTaskExecutor`'ı oluşmuyordu (test bunu yakaladı).
- Simülatör havuzuna `idle_in_transaction_session_timeout = 30s` eklendi (Architecture.md §9.4 "her havuzda"; ADR-011 tablosu yalnızca `statement_timeout`'u listeler, ADR değiştirilmedi).
- Retry metriği `flashforge_db_transient_retry_total{sqlstate}` eklendi (D-04). `flashforge_http_service_busy_total` OPS-002'ye bırakıldı.

### Sınırlar
- Simülatör havuzunun kullanıcısı, transaction manager'ı ve şeması PAY-001 ve DB-013 ile gelir.
- Flyway HTTP havuzunun 5 sn `statement_timeout` sınırına tabidir; uzun sürecek bir migration bu sınırı aşar.
- D-03, D-08, D-09 ilgili görevlerde (RES-001, CAT-001, RES-004) kalır.

---

## 2026-12-21 — DB-012: Users ve Spring Session tabloları

### Görevler
- `DB-012` — Status: TODO → DONE
  - Yapılan: `V4__create_users_and_session_tables.sql`; `spring-boot-starter-session-jdbc` ve `spring-security-crypto`; 30 dk boşta kalma süresi; `identity.infrastructure.DemoUserSeeder` (`demo` profili).
  - Doğrulama: `./mvnw -B clean verify` başarılı. Yeni testler: `IdentitySchemaIT`, `DemoProfileIT`; `ApplicationStartupIT` yeni migration ve tabloları bekler.

### Kararlar
- Oturum şeması, kullanılan sürümün (4.2.0) PostgreSQL betiğinden değiştirilmeden alındı.
- Demo seed, migration'dan ayrı olarak profil ile açılır; parolalar ortam değişkeninden gelir ve repoda tutulmaz.
- Seed `users` tablosuna JDBC ile yazar. ADR-011 bir tabloya iki yoldan yazılmamasını ister; `SEC-003` kullanıcı yazımı için JPA seçerse seed de JPA'ya taşınmalıdır.

### Sınırlar
- Oturum cookie'si, CSRF ve giriş akışı `SEC-002` ve `SEC-003` kapsamındadır; şu an hiçbir istek oturum açmaz.

---

## 2026-12-21 — SEC-002: Spring Security yapılandırması

### Görevler
- `SEC-002` — Status: TODO → DONE
  - Yapılan: `spring-boot-starter-security`; `SecurityConfiguration`; `401`/`403`/CSRF hatalarının `ApiExceptionHandler` üzerinden ortak biçimde dönmesi; `application-prod.yaml`.
  - Doğrulama: `./mvnw -B clean verify`; 47 unit + 89 integration testi. Yeni test: `SecurityIT`. `ApiErrorIT`'in durum değiştiren istekleri artık CSRF cookie ve header'ı gönderiyor.

### Kararlar
- SPA CSRF yapılandırması `csrf.spa()`; Spring Security 7.2.1 referans dokümanından doğrulandı.
- Varsayılan reddetme `/api/**` kapsamındadır; bunun dışında yalnızca actuator `health` ve `/error` vardır.
- Anonim istekler oturum oluşturmaz (`NullRequestCache`). Boot'un varsayılan kullanıcısı kapatıldı.

### Sınırlar
- `GET /auth/csrf`, giriş, çıkış ve A-06/A-07/A-09 `SEC-003` kapsamındadır. Referans dokümana göre token cookie'si giriş ve çıkışta silinir; istemci `/auth/csrf`'i yeniden çağırmalıdır.

### Commit
- `DB-012` ve `SEC-002` değişiklikleri henüz commit edilmedi (günde en fazla 3 commit kararı).

---

## 2026-12-22 — SEC-003: Kimlik ve sahiplik kontrolü

### Görevler
- `SEC-003` — Status: TODO → DONE
  - Yapılan: `AuthController`, `AuthenticatedUser`, `CurrentUser`, `UserAccountRepository`; giriş/çıkış için oturum ve CSRF stratejileri; sahiplik kuralı `ProjectRules.md` §3'e yazıldı.
  - Doğrulama: `./mvnw -B clean verify`; 47 unit + 95 integration testi. Yeni testler: `AuthenticationIT` (A-06, A-07, A-09), `ProductionCookieIT`.

### Kararlar
- Bilinmeyen e-posta, hatalı parola ve pasif hesap aynı `401 INVALID_CREDENTIALS` yanıtını alır.
- Oturumdaki principal adı e-posta değil kullanıcı ID'sidir.

### Sınırlar
- Henüz müşteriye ait tablo olmadığı için sahiplik kuralı uygulanacak sorgu yoktur; A-02, A-03, A-08 ilgili görevlerde doğrulanır.
- Pasifleştirilen kullanıcının açık oturumu boşta kalma süresi dolana kadar geçerlidir.
- Girişte hız sınırlama yoktur (`ApiSpecification.md` §3, MVP dışı risk).

---

## 2026-12-22 — DB-008: Idempotency kayıt tablosu

### Görevler
- `DB-008` — Status: TODO → DONE
  - Yapılan: `V5__create_idempotency_records.sql` (`uq_idempotency_records_key`, `expires_at` index'i, deferred constraint trigger).
  - Doğrulama: `./mvnw -B clean verify`; I-08, I-11, I-12 `IdempotencySchemaIT`'te. ADR-007'deki açık nokta doğrulandı: trigger satırın commit anındaki hâlini görür.

---

## 2026-12-22 — DB-009: Outbox event tablosu

### Görevler
- `DB-009` — Status: TODO → DONE
  - Yapılan: `V6__create_outbox_events.sql`; `aggregate_type`, `event_type`, `status`, lease ve `processed_at` kısıtları; polimorfik `aggregate_id` için FK yok.
  - Doğrulama: `./mvnw -B clean verify`; O-10 `OutboxSchemaIT`'te.

---

## 2026-12-22 — DB-010: Audit log tablosu

### Görevler
- `DB-010` — Status: TODO → DONE
  - Yapılan: `V7__create_audit_logs.sql` (`actor_user_id` nullable FK).
  - Doğrulama: `./mvnw -B clean verify`; `AuditLogSchemaIT`.

### Kararlar
- `action` listesi tasarımda açık uçlu olduğu için `CHECK` eklenmedi.

---

## 2026-12-22 — CAT-001: Ürün oluşturma ve güncelleme

### Görevler
- `CAT-001` — Status: TODO → DONE
  - Yapılan: `spring-boot-starter-data-jpa`; `catalog` modülü (`Product` entity, `ProductRepository`, `ProductAdministration`, `AdminProductController`); `InventoryService.openInventory`; `campaign.application.CampaignOffers`; `V8` trigger; `InvalidRequestException`.
  - Doğrulama: `./mvnw -B clean verify`; 47 unit + 142 integration testi. Yeni testler: `AdminProductIT` (A-04, A-05 dahil), `JpaMetamodelIT` (D-08). D-01, D-02, D-11 JPA transaction manager ile de geçti.

### Kararlar
- Ürün JPA ile, `inventory` satırı JDBC ile aynı transaction'da yazılır; JDBC'den önce `flush()` yapılır. JDBC hatasında ikisi de geri alınır (testte zorlanmış trigger hatasıyla kanıtlandı).
- İstek gövdeleri dokümanda yoktu; `ApiSpecification.md` §5.1'e yazıldı. Yeni hata kodu: `409 PRODUCT_SKU_ALREADY_EXISTS`.
- Yeni ürünün stoğu 0'dır; stok INV-003 düzeltmesiyle eklenir. `sku` ve `currency` değişmez.
- Fiyat kuralı sırasında ürün satırı `FOR UPDATE` ile kilitlenir. **CAM-002**, kampanya fiyatını yazarken aynı ürün satırını kilitlemelidir; aksi hâlde iki kontrol yarışabilir.
- Bean Validation eklenmedi; kurallar `Product` içinde.

### Bulunan hata
- Açık kampanyası olmayan ürünün fiyatı güncellenemiyordu (`max()` boş kümede `NULL` döndürür); test yakaladı, düzeltildi.

### Sınırlar
- `Location`, henüz uygulanmamış `GET /api/v1/products/{id}`'yi gösterir (§4.2).
- Demo seed `users` tablosuna hâlâ JDBC ile yazar; `users` için henüz JPA entity yok, ADR-011 ihlali yoktur.

---

## 2026-12-22 — CAM-001: Kampanya lifecycle

### Görevler
- `CAM-001` — Status: TODO → DONE
  - Yapılan: `Campaign` JPA entity (geçiş kuralları ve `effectiveStatus`), `CampaignRepository`, `CampaignAdministration`, `AdminCampaignController` (`POST`/`PATCH /admin/campaigns`, `/publish`, `/end`); `operations` modülü açıldı (`AuditLog`, `AuditLogRepository`, JDBC); `shared.time.DatabaseClock`; `V9` trigger (`campaigns.updated_at`).
  - Doğrulama: `./mvnw -B clean verify`; 52 unit + 157 integration testi. Yeni testler: `CampaignTest` (geçişler, etkin durum sınırları), `AdminCampaignIT` (geçersiz geçiş 409, ürünsüz yayın 409, SCHEDULED/ACTIVE/ENDED, audit kaydı ve correlation ID, audit hatasında geri alma, ADMIN ve CSRF).

### Kararlar
- Geçiş öncesi kampanya satırı `FOR UPDATE` ile kilitlenir; iki eşzamanlı geçiş sırayla çalışır, ikincisi 409 alır.
- `DRAFT → PUBLISHED` en az bir kampanya ürünü ister (`DatabaseDesign.md` §3.2); yoksa `409 CAMPAIGN_INVALID_TRANSITION`.
- Etkin durum yanıtta `clock_timestamp()` ile hesaplanır (ADR-009); `ends_at` geçmiş bir `PUBLISHED` kampanya `ENDED` görünür.
- Audit kaydı kampanya ile aynı transaction'da yazılır; JDBC'den önce `flush()` yapılır. Audit yazımı başarısız olursa kampanya değişmez (testte zorlanmış trigger hatasıyla kanıtlandı). Metadata yalnızca `previousStatus` içerir.
- `operations` paketi, BE-002'deki kurala göre audit log'a ilk ihtiyaç duyan bu görevde açıldı.
- İstek gövdeleri `ApiSpecification.md` §5.2'ye yazıldı.

### Sınırlar
- Storefront kampanya okuma API'leri (`GET /campaigns/...`) CAM-004'tedir. C-01, C-02 RES-001'de, C-05 CAM-004'te doğrulanır.

---

## 2026-12-22 — CAM-002: Kampanya ürün fiyatı ve limiti

### Görevler
- `CAM-002` — Status: TODO → DONE
  - Yapılan: `PUT /admin/campaigns/{campaignId}/products/{productId}` (ekler veya fiyatı ve limiti değiştirir); `CampaignOffer` (kurallar), `CampaignOfferAdministration`, `CampaignOfferRepository.put` (JDBC upsert); `catalog.application.ProductPrices.lockUnitPrice`; `V10` (`ck_campaign_products_sale_price_positive`); `flashforge.campaign.customer-limit.enabled: false`.
  - Doğrulama: `./mvnw -B clean verify`; 65 unit + 174 integration testi. Yeni testler: `CampaignOfferTest` (C-10/C-11 uygulama kısmı, Q-05, Q-06), `CampaignOfferIT` (C-10, C-11, Q-05 API, Q-06, bitmiş kampanya 409, 404'ler, ADMIN ve CSRF, C-12'nin iki eşzamanlı yönü). `SchemaConstraintsIT` yeni kısıt adıyla 0 ve negatif değeri test eder. `CampaignOfferIT` ayrıca 3 kez tekrar çalıştırıldı, hepsi geçti.

### Kararlar
- **Kilit sırası:** kampanya satırı, sonra ürün satırı (`FOR UPDATE`); fiyatlar ancak iki kilit alındıktan sonra karşılaştırılır. Ürün fiyatı güncellemesi (CAT-001) yalnızca ürün satırını kilitler, kampanya satırını kilitlemez; döngüsel bekleme oluşmaz.
- **C-12 kanıtı:** testte ayrı bir bağlantı ürün satırını kilitleyip fiyatı düşürür (veya kampanya fiyatı ekler); istek kilidi beklerken (`pg_stat_activity`) bağlantı commit eder; istek commit edilmiş değeri görüp `400` döner. İki yönde de `sale_price > unit_price` hiç oluşmaz.
- Kampanya fiyatı, kampanya bitene kadar (`ENDED` veya `ends_at` geçmiş) değiştirilebilir; `PUBLISHED` dahil (C-13 bunu öngörür). Bitmiş kampanyaya yazım `409 CAMPAIGN_INVALID_TRANSITION` (varsayım; doküman bu durumu tanımlamıyordu).
- Yanıt her zaman `200`'dür (ekleme ve değiştirme ayrılmaz); `salePrice` string'dir. Gövde `ApiSpecification.md` §5.3'te.
- `catalog` ve `campaign` modülleri artık birbirinin `application` katmanını kullanır (fiyat kuralı iki tabloyu karşılaştırır). Bean döngüsü yoktur: `ProductPrices` yalnızca `ProductRepository`'ye bağlıdır.
- Bir test beklentisi yanlıştı: oturumsuz `PUT`, CSRF filtresi kimlik kontrolünden önce çalıştığı için `401` değil `403` alır. Test, admin oturumu açıkken CSRF başlığı olmadan gönderilen isteği (`403 CSRF_TOKEN_INVALID`) sınayacak şekilde düzeltildi; oturumsuz erişim `SecurityIT`'te zaten test edilir.

### Sınırlar
- Kampanyadan ürün çıkarma endpoint'i yoktur (dokümanda tanımlı değil).
- Ürünün `INACTIVE` olması kampanyaya eklemeyi engellemez; satın alınabilirlik RES-001'de kontrol edilir.
- C-13 (fiyat snapshot'ı) RES-001'de doğrulanır.

---

## 2026-12-22 — Commit mesajları Türkçeye çevrildi

### Yapılan
- Proje sahibinin açık isteğiyle `main` geçmişindeki 15 commit'in mesajı Türkçeye çevrildi ve `--force-with-lease` ile push edildi. Bu, §7'deki "force push yapılmaz" kuralına proje sahibinin onayladığı tek seferlik bir istisnadır; kural yürürlüktedir.
- Dosya ağaçları, yazarlar ve tarihler korundu; her commit yeniden imzalandı. GitHub 15 commit'in tamamını `verified` gösterir. `8c77d69`'daki mevcut `Co-Authored-By` satırı korundu.
- Eski geçmiş yerel `backup/english-messages-2ec58f0` branch'inde durur.
- Kod değişmediği için `publish-package` tetiklenmedi (yol filtresi); GHCR'deki son imaj aynı ağacı içerir, etiketi eski SHA'yı gösterir.
- `ProjectRules.md` §7: commit açıklamaları bundan sonra Türkçe yazılır.

### SHA eşlemesi
Bu dosyadaki eski kayıtlar eski SHA'ları anar; karşılıkları:

| Eski | Yeni | Eski | Yeni |
|---|---|---|---|
| `78db398` | `60bb92d` | `5572d00` | `f2f3caa` |
| `8c77d69` | `f5ae21c` | `3d2df6c` | `bed2434` |
| `3a634e1` | `58ba612` | `ba9c5a4` | `6974626` |
| `6fd98db` | `b3e66b6` | `b624819` | `5c601fa` |
| `e4b1d61` | `6c87629` | `579a423` | `cf4fc33` |
| `1c75ae0` | `d42c738` | `aaf8fcf` | `abb7bae` |
| `658bbe5` | `c9c9e91` | `2ec58f0` | `80d4bab` |
| `24c34b5` | `7bb3f09` | | |

---

## 2026-12-22 — DB-005: Rezervasyon tabloları

### Görevler
- `DB-005` — Status: TODO → DONE
  - Yapılan: `V11__create_reservations.sql` (`reservations`, `reservation_items`).
  - Doğrulama: `./mvnw -q verify` (200 IT, 0 hata); `ReservationSchemaIT` (V-10, durum/FK/UNIQUE/fiyat/para birimi kısıtları, partial index).

### Kararlar
- `reservations.updated_at` V8'deki `set_updated_at()` trigger'ıyla DB saatinden güncellenir (ADR-009); yazımlar JDBC ile olsa da tek kaynak korunur.
- Tasarıma eklenenler: `reservation_items.currency` biçim kontrolü (`ck_reservation_items_currency_iso4217`, `products` ile aynı), `reservations(campaign_id)` ve `reservation_items(product_id)` FK index'leri (RESTRICT kontrolleri ve kampanya kotası sorguları için).
- Test temizliği (`PostgresIntegrationTest`) yeni tabloları da `TRUNCATE` eder.

---

## 2026-12-22 — RES-001: Rezervasyon oluşturma

### Görevler
- `RES-001` — Status: TODO → DONE
  - Yapılan: `POST /api/v1/reservations`. `reservation` modülü: `ReservationController`, `ReservationCreation`, `ReservationView`, `ReservationProperties` (`flashforge.reservation.ttl` 10 dk, `max-quantity` 5), `ReservationRequest`, `ReservationStatus`, `ReservationRepository` (JDBC). `shared.idempotency`: `IdempotentCommandExecutor`, `IdempotencyKey`, `IdempotentRequest`, `IdempotencyRecordRepository` (JDBC). `campaign.application.CampaignOffers.saleTerms`, `catalog.application.ProductCatalog`, `shared.json.JsonConfiguration`.
  - Doğrulama: `./mvnw -q verify`; 95 unit + 245 integration testi, 0 hata. Yeni testler: `ReservationIT` (V-01 – V-09, C-01 – C-04, C-07 – C-09, C-13, I-01 – I-05, I-09, I-10, I-15, D-03, A-08, koşulların sırası, CSRF ve oturum), `ReservationConcurrencyIT` (I-06, I-07; 10 müşteri, 20 stok, her istek iki kez: 120 eşzamanlı istek, 3 tekrar), `IdempotentCommandExecutorIT`, `ReservationPropertiesTest` (C-06), `ReservationRequestTest`, `IdempotencyKeyTest`.

### Kararlar
- Transaction'ı `IdempotentCommandExecutor` (`@CommandTransaction`) açar: claim → iş mantığı → yanıt kaydı → commit. Açık bir transaction'a katılmayı reddeder; böylece claim transaction'ın ilk yazımı ve ilk kilidi olur. Use case'in kendisi `@CommandTransaction` taşımaz; çağırdığı servisler (`InventoryService.reserve`) bu transaction'a katılır.
- Kilit sırası `idempotency_records` → `inventory` (`Architecture.md` §8). CAM-003'ün kota upsert'i ikisinin arasına girecek; yeri kodda işaretli. Kampanya ve ürün koşulu kilitsiz okunur. Kampanyanın açık olması SQL'de tek bir `clock_timestamp()` değeriyle hesaplanır (ADR-009).
- Saklanan yanıt API gövdesinin kendisidir (`ReservationView`). Replay'de aynı tipe okunur ve aynen döner; `Location` gövdedeki ID'den yeniden üretilir, `Idempotent-Replayed: true` eklenir.
- Request hash, doğrulanmış alanların kanonik JSON'unun SHA-256 değeridir. Validation claim'den önce yapılır. Boş header `IDEMPOTENCY_KEY_INVALID` döner. Bu üç nokta belgede yoktu; `ApiSpecification.md` §1.1'e varsayım olarak yazıldı.
- Modül sınırı: `reservation`, kampanya ve ürün bilgisini `CampaignOffers` ve `ProductCatalog` (application) üzerinden alır. Ürün okuması JDBC iledir; sıcak yolda yönetilen JPA entity oluşmaz. `SaleTerms` ve `ProductSummary` ilgili modülün `domain` paketindedir.
- Tamsayı alanlarında Jackson dönüşümleri (float, string, boş string, boolean) tüm API için kapatıldı (`ApiSpecification.md` §1, V-09). Para alanları string olarak okunmaya devam eder.
- TTL bir `Duration`'dır; kapalı aralık 1–30 dk. Aralık dışındaki değer özellik bağlamasını bozar ve uygulama başlamaz (C-06). `max-quantity` en az 1'dir.
- `InvariantAssertions`'a invariant 5 eklendi (`reserved_quantity` = `ACTIVE` + `PAYMENT_PENDING` rezervasyonların toplamı).

### Sınırlar
- `ReservationCreated` olayı OUT-001'de bağlanır; yeri kodda işaretli. I-03'ün Outbox kontrolü orada tamamlanır (şu an `outbox_events` boş kalır; testte doğrulandı).
- C-13'ün `GET` kısmı RES-002'dedir; burada saklanan item fiyatı ve replay yanıtı doğrulandı.
- C-06, uygulamanın kullandığı yapılandırma sınıfıyla `ApplicationContextRunner` üzerinde doğrulandı; tam uygulama ayrıca başlatılmadı.
- Endpoint yalnızca oturum ister; rol kısıtı yoktur (belge yalnızca oturum şartı koyar). `ADMIN` oturumu da rezervasyon yapabilir.
- Aynı anahtarla gelen eşzamanlı istek, ilk transaction'ı en fazla HTTP havuzunun `lock_timeout` süresi (2 sn) kadar bekler; sonra retry ve `503 SERVICE_BUSY`.

---

## 2026-12-22 — OUT-001: Outbox writer

### Görevler
- `OUT-001` — Status: TODO → DONE
  - Yapılan: `outbox` modülü: `application.OutboxWriter`, `domain.OutboxEventType` ve `domain.AggregateType` (`Architecture.md` §6.9 kataloğu), `infrastructure.OutboxEventRepository` (JDBC). `ReservationCreation` T1 transaction'ında, item insert'inden sonra ve idempotency yanıt kaydından önce `ReservationCreated` yazar (`ReservationCreatedPayload`: `reservationId`, `campaignId`, `productId`, `quantity`, `expiresAt`).
  - Doğrulama: `./mvnw -q verify`; 103 unit + 262 integration testi, 0 hata. Yeni testler: `OutboxWriterIT` (transaction dışında red, O-01, O-02, MDC'siz `NULL` correlation ID, kataloğun her tipi yazılabilir, kod kataloğu = DB `CHECK` listeleri), `OutboxWriterTest` (fazla, eksik veya `null` alan ve nesne olmayan payload reddi; hata mesajı payload değeri içermez). `ReservationIT`: O-01 + O-18 (`PENDING`, `attempt_count = 0`, kilit ve `processed_at` boş; 1,5 sn sonra da aynı; replay ikinci olay yazmaz; payload'da müşteri ID'si, e-posta ve fiyat yok), O-02 (olay insert'i veya sonraki idempotency tamamlaması trigger ile düşürülür → rezervasyon ve olay birlikte geri alınır), I-03'ün Outbox kısmı (başarısız istekte olay yok; aynı anahtarla tekrar → tek `PENDING` `ReservationCreated`, doğru aggregate, payload ve `correlation_id`). Olumsuz sonuç testleri artık `outbox_events`'in boş kaldığını da doğrular. `ReservationConcurrencyIT` olay sayısını ve yeni invariant'ı kontrol eder.

### Kararlar
- Writer `@Transactional(propagation = MANDATORY)`: kendi transaction'ını açmaz, iş transaction'ı yoksa `IllegalTransactionStateException` fırlatır. Bu yüzden olay hiçbir zaman iş verisinden bağımsız commit edilemez.
- Katalog doğrulaması: olay tipi enum'dur, `aggregate_type` tipten türetilir. Payload JSON nesnesinin alan adları katalogdakiyle birebir aynı olmalıdır ve hiçbiri `null` olamaz. Kişisel veri payload'a ancak katalog değiştirilerek girebilir. İlk `schema_version` tüm tipler için `1`'dir. Belgede açık olmadığı için `Architecture.md` §6.9'a varsayım olarak yazıldı.
- `correlation_id` MDC'den okunur (`CorrelationId.MDC_KEY`); MDC boşsa `NULL` olur (kolon nullable). `next_attempt_at` insert'te `clock_timestamp()` (ADR-009).
- Payload, API ile aynı `JsonMapper` ile serileştirilir: `expiresAt`, yanıttaki ve `reservations.expires_at`'teki değerle aynı ISO-8601 UTC string'dir.
- `InvariantAssertions.assertEveryReservationHasExactlyOneCreatedEvent`: her rezervasyonun tam bir `ReservationCreated` olayı vardır ve her olay var olan bir rezervasyona aittir. Bu kural T3 geldikten sonra da geçerli kalır.
- Test kimlikleri `TestingStrategy.md`'deki tanımlara göre kullanıldı: O-01 = olay iş yazımıyla aynı transaction'da commit edilir, O-02 = rollback'te olay yok.

### Sınırlar
- Dispatcher, claim, lease ve handler yoktur (OUT-002 – OUT-005). Olaylar `PENDING` birikir; hiçbir kod onları `PROCESSED` yapmaz (O-18).
- Diğer geçişler (T2 – T7, admin stok düzeltme) henüz yoktur; writer onlar için hazırdır, ancak yalnızca `ReservationCreated` bağlıdır.
- O-11'in uçtan uca zinciri (outbox → handler → simülatör) OUT-002/PAY-002 ile tamamlanır. Burada HTTP isteği → `outbox_events.correlation_id` kısmı doğrulandı.

---

## 2026-12-22 — TEST-003: Use-case seviyesinde overselling testi

### Görevler
- `TEST-003` — Status: IN_PROGRESS → DONE
  - Yapılan: `ReservationOversellingIT`. Gerçek yol kullanılır: HTTP, oturum, CSRF, `IdempotentCommandExecutor`, koşullu stok UPDATE, rezervasyon ve Outbox. 100 stok için 1.000 farklı müşteri, her biri kendi anahtarıyla tek bariyerden aynı anda bir adet ister. Destek: `TestData.createCustomers` (tek SQL ile toplu müşteri), `ApiClient.cookieHeader` / `csrfToken` (giriş yapılmış oturumlarla tek paylaşılan `HttpClient` kullanmak için).
  - Doğrulama: Yanıtlar: 100 `201`, 900 `409 INSUFFICIENT_STOCK`. Veritabanında 100 `ACTIVE` rezervasyon (100 farklı müşteri), item toplamı 100, `reserved_quantity = 100`, `on_hand = 100`, 100 `PENDING` `ReservationCreated` (`attempt_count = 0`), 100 idempotency kaydı (`201`). Başarılı yanıtlardaki ID'ler DB'deki rezervasyonlarla birebir aynıdır; her olayın `correlation_id` değeri kendi isteğininkidir. `InvariantAssertions` (stok sınırları, invariant 5, olay invariant'ı) geçti. Tam `./mvnw -q verify` içinde 1 koşu ve ayrıca 5 koşu yapıldı; 6 koşunun hepsi başarılı, her biri yaklaşık 8 sn (1.000 giriş dahil).

### Kararlar
- Test HTTP üzerinden çalışır; use case doğrudan çağrılmaz. Böylece oturum, CSRF, `TransientDbRetryExecutor` ve gerçek havuz boyutu (HTTP havuzu 20) da teste dahil olur.
- `503 SERVICE_BUSY` gelirse istemci, API sözleşmesine uygun olarak (`ApiSpecification.md` §7) `Retry-After` kadar bekler ve **aynı anahtarla** tekrar dener. Hiçbir koşuda `503` oluşmadı; tekrar sayısı loglanır.
- 1.000 bağlantı aynı anda açılınca Windows'ta işletim sisteminin accept backlog'u taşar. Taşan bağlantılar `ConnectException` ile reddedilir. Tomcat `accept-count: 1000` denendi, işe yaramadı ve geri alındı. Reddedilen bağlantıdaki istek sunucuya hiç ulaşmamıştır. İstemci 50–250 ms rastgele bekleyip aynı anahtarla tekrar bağlanır. Koşu başına 0–394 tekrar görüldü ve loglandı. Diğer tüm ağ hataları testi düşürür.
- Müşteri parolaları gerçek `{bcrypt}` hash'idir, ancak en düşük maliyetle (4) ve bir kez hesaplanır. 1.000 giriş bu sayede milisaniyeler sürer; giriş doğrulaması üretimdekiyle aynıdır.

### Sınırlar
- Reddedilen bağlantılar tekrarlandığı için bazı istekler (koşuya göre %0–40) ilk dalgadan 50–250 ms sonra gelir. İlk dalgada yine yüzlerce istek 20 bağlantı ve tek stok satırı için yarışır. Sonuç, her sıralamada geçerli olan invariant'larla doğrulanır.
- Test tek uygulama instance'ında çalışır; çok instance'lı senaryo ADV-003'tür. Yük ve gecikme ölçümü TEST-008 (k6) kapsamındadır.

---

## 2026-12-22 — Phase 2 F aşaması: RES-002, RES-003, RES-004, OPS-006

### Görevler
- `RES-002` — Status: TODO → DONE
  - Yapılan: `GET /api/v1/reservations/{id}`. `reservation.application.ReservationQueries`, `ReservationRepository.findOwned` (sahiplik koşulu sorgunun içinde), `reservation.domain.ReservationNotFoundException` (`404 RESERVATION_NOT_FOUND`). Gövde `POST` yanıtıyla aynı `ReservationView`'dur.
  - Doğrulama: `ReservationQueryIT` (7 test): L-09'un ilk yarısı (`orderId: null`, gövde `POST` gövdesiyle alan alan aynı), A-02'nin rezervasyon kısmı (başka müşteri ve `ADMIN` → `404`, olmayan kayıtla aynı yanıt), C-13'ün `GET` kısmı (kampanya ve ürün fiyatı değişse de snapshot döner), T3 sonrası güncel durum (`EXPIRED`), oturumsuz `401`, UUID olmayan ID `400`.
- `RES-003` — Status: TODO → DONE
  - Yapılan: `reservation.application.ReservationTransitions` (T3), `ReservationRepository.markExpired` (koşullu UPDATE kapısı) ve `lockNextExpired` (tarama), `InventoryService.release` + `InventoryRepository.tryRelease` (`tryReserve`'ün tersi, koşullu UPDATE).
  - Doğrulama: `ReservationExpiryIT`: L-01'in T1/T3 kısmı (T1 → `ACTIVE` + stok + `ReservationCreated`; `PAYMENT_PENDING`, `CONFIRMED`, `EXPIRED`, `RELEASED` ve süresi dolmamış `ACTIVE` için T3 → `0` satır, durum, stok ve Outbox değişmez; tekrarlanan T3 → `0` satır, ikinci olay ve ikinci serbest bırakma yok). `InventoryServiceTest` (+5) ve `InventoryServiceIT` (+2): `release`.
- `RES-004` — Status: TODO → DONE
  - Yapılan: `reservation.application.ReservationExpiryWorker`, `ReservationExpiryProperties` (`flashforge.reservation.expiry.{enabled,interval,batch-size}` = `true`, `1s`, `100`), `ReservationExpiryConfiguration`, `ReservationExpiredPayload`; `shared.worker.PeriodicWorker` (worker scheduler'ında sabit gecikmeli zamanlama, `SmartLifecycle`); `CorrelationId.generate`. `test` profilinde zamanlama kapalı.
  - Doğrulama: `ReservationExpiryIT` (10 test): L-02 (tek expire, stok bir kez serbest; ikinci tur `0`), L-03 (`PAYMENT_PENDING` + geçmiş `expires_at` → dokunulmaz, `updated_at` bile değişmez), O-18'in T3 kısmı (`ReservationExpired` `PENDING`, `attempt_count = 0`, kilit ve `processed_at` boş; payload yalnızca `reservationId`, `productId`, `quantity`), kayıt başına farklı yeni correlation ID ve sonrasında boş MDC, sürekli hata veren en eski kayıt diğer ikisini engellemez (trigger ile), D-09 (HTTP havuzunun 20 bağlantısı tutulurken worker 10 sn içinde bitirir). `ReservationExpiryConcurrencyIT`: L-11 (iki worker turu aynı 60 kayıt üzerinde bariyerle; her kayıt tek kez, 3 tekrar), L-12 (20 deneme; yeni istek `201` veya `409 INSUFFICIENT_STOCK`, eski rezervasyon tek kez expire, invariant'lar). `ScheduledWorkersIT` (zamanlama açıkken iki worker da kendiliğinden çalışır). `ReservationExpiryWorkerTest`, `ReservationExpiryPropertiesTest`, `PeriodicWorkerTest`. `InvariantAssertions.assertEveryExpiredReservationHasExactlyOneExpiredEvent` eklendi.
- `OPS-006` — Status: TODO → DONE
  - Yapılan: `shared.idempotency.IdempotencyCleanupWorker`, `IdempotencyCleanupProperties` (`flashforge.idempotency.cleanup.{enabled,interval,batch-size}` = `true`, `5m`, `1000`), `IdempotencyCleanupConfiguration`, `IdempotencyRecordRepository.deleteExpired`.
  - Doğrulama: `IdempotencyCleanupIT`: I-13 (süresi dolmuş kayıt silinmeden önce replay edilir; yalnızca o silinir; sonra aynı anahtar yeni rezervasyon oluşturur), 2.500 süresi dolmuş kayıt → 1000/1000/500 grup, her grup logunda farklı correlation ID, süresi dolmamış kayıtlar kalır, MDC sonra boş; başka transaction'ın kilitlediği kayıt beklenmeden atlanır ve sonraki turda silinir. `IdempotencyCleanupPropertiesTest`, `ScheduledWorkersIT`.
- Toplam doğrulama: `./mvnw -q verify`; 127 unit + 290 integration testi, 0 hata (başlangıç: 103 + 262; 290, rezervasyonun `CUSTOMER` rolüne kısıtlanması testini de içerir). Yeni worker ve eşzamanlılık testleri (`ReservationExpiryIT`, `ReservationExpiryConcurrencyIT`, `IdempotencyCleanupIT`, `ReservationQueryIT`, `PeriodicWorkerTest`, `ReservationExpiryWorkerTest`) 6 koşuda (1 hedefli, 2 tam `verify`, 3 ayrı tekrar), `ScheduledWorkersIT` 4 koşuda (3 ayrı, 1 tam `verify`) flaky olmadı. L-11'de iki tur her koşuda kayıtları paylaştı (30/30); L-12'de her koşuda iki sonuç da görüldü (18–19 × `201`, 1–2 × `409`).

### Kararlar
- T3 kapısı, §6.0'daki T3 koşulunun tamamıdır: `status IN ('ACTIVE') AND expires_at <= clock_timestamp()` (satır kilitli, ADR-009 §2). `UPDATE ... FROM reservation_items ... RETURNING` ürün ve miktarı tek ifadede döndürür; tarama yalnızca `reservations.id`'yi kilitler. `Architecture.md` §6.4'e varsayım olarak yazıldı.
- T3 transaction'ı: tarama (`statement_timestamp()`, `ORDER BY expires_at LIMIT 1 FOR UPDATE SKIP LOCKED`) → kapı → (CAM-003 kota yeri, kodda işaretli) → `InventoryService.release` → `OutboxWriter.append(ReservationExpired)`. Kilit sırası `reservations` → `inventory` (§8). Kapıdan sonra serbest bırakma `1` satır etkilemezse `IllegalStateException` ve tam rollback (§6.0 kural 3).
- Sürekli hata veren kayıt: worker, kaydı claim ettiği anda ID'sini öğrenir. Transaction (retry'lardan sonra) yine başarısızsa kayıt o poll'da taramadan çıkarılır; hata claim'den önceyse poll biter. Poll başına 100 sınırı başarısız denemeleri de sayar.
- Zamanlama `@EnableScheduling` ile değil, `shared.worker.PeriodicWorker` (`SmartLifecycle`) ile yapılır: worker'lar adıyla alınan `workerTaskScheduler`'da çalışır (worker havuzu, D-11), `enabled = false` ise hiç zamanlanmaz. `test` profili iki worker'ı da kapatır; testler `runOnce()`'ı `workerTaskScheduler.submit` ile worker thread'inde çağırır (`support.WorkerThread`). Böylece mevcut testler worker'dan etkilenmez.
- Correlation ID: expiry'de kayıt başına, cleanup'ta grup başına yeni bir ID (`CorrelationId.generate`) MDC'ye konur ve `finally`'de silinir. `ReservationExpired` olayının `correlation_id`'si bu ID'dir.
- Cleanup bir turda kısa grup gelene kadar `DELETE` gruplarını tekrarlar; her grup transaction dışında tek ifadedir. `IdempotencyRecordRepository` paket içi kalır; worker aynı pakettedir. `Architecture.md` §9.5'e varsayım olarak yazıldı.
- `GET` yanıtı: `200`, `POST` ile aynı gövde, durum okuma anından; `POST` replay'i saklanan ilk yanıtı döndürdüğü için replay'deki `status` eski kalabilir. UUID olmayan ID `400 VALIDATION_FAILED`. Rol kısıtı yok; `ADMIN` da başkasının rezervasyonu için `404` alır. `ApiSpecification.md` §4.6'ya varsayım olarak yazıldı.

### Sınırlar
- Yalnızca T1 ve T3 vardır. T2, T4 – T7, T6', R1, D0 ve L-01'in diğer kısımları Phase 3'tedir (ORD-001, PAY-002, PAY-003, PAY-004).
- CAM-003 kotası yoktur; T3'te kota azaltmasının yeri kodda işaretli. Invariant 6 bu yüzden test edilmedi.
- Dispatcher yoktur: `ReservationExpired` olayları da `PENDING` birikir (O-18).
- `orderId` Phase 2'de her zaman `null`'dır; L-09'un sipariş sonrası yarısı ve A-02'nin sipariş kısmı ORD-001/ORD-002'dedir.
- `flashforge_reservation_expired_total` metriği eklenmedi (OPS-002).
- L-11 tek uygulama instance'ında iki eşzamanlı worker turuyla yapıldı; çok instance'lı tekrar ADV-003'tür.

---

## 2026-12-22 — Rezervasyon oluşturma yalnızca CUSTOMER rolüne açıldı

### Kararlar
- Proje sahibi kararı (varsayım değildir): `POST /api/v1/reservations` yalnızca `CUSTOMER` rolüne açıktır. `ADMIN` oturumu `403 ACCESS_DENIED` alır; oturumsuz istek `401`, CSRF'siz istek `403 CSRF_TOKEN_INVALID` olarak kalır.
- Kural `SecurityConfiguration` içinde, genel `authenticated()` kuralından önce tanımlıdır; ret, idempotency claim'inden ve her yazımdan önce gerçekleşir.
- `GET /reservations/{id}` sahiplik kuralıyla kalır (başkasının rezervasyonu `404`).

### Doğrulama
- `ReservationIT.anAdminCannotCreateAReservation`: `403 ACCESS_DENIED`, hiçbir tabloya yazım yok, ardından müşteri isteği `201`. `ReservationIT` (40) ve `SecurityIT` (9) geçti; tam `./mvnw verify` sonucu aşağıdaki Phase 2 kapanış doğrulamasındadır.

---

## 2026-12-22 — Günlük commit sınırına proje sahibi istisnası

### Yapılan
- Proje sahibinin açık isteğiyle DB-008, DB-009 ve DB-010 imzalı commit'ler olarak `main`'e push edildi (`f6e4547`, `c86d64e`, `edebea6`). O gün 3 commit atılmıştı; bu, günde en fazla 3 commit kuralına proje sahibinin onayladığı tek seferlik bir istisnadır. Kural yürürlüktedir.
- Commit'ler, görevler bittiğinde alınan ve `verify`'dan geçmiş ağaç snapshot'larından oluşturuldu; çalışma ağacındaki diğer bitmiş görevler değişmedi.

---

## 2026-12-22 — Phase 3 A aşaması: DB-006, DB-007, DB-013 (şema)

### Görevler
- `DB-006` — Status: TODO → DONE
  - Yapılan: `V12__create_orders.sql` (`orders`, `order_items`; `reservations`'a `uq_reservations_id_customer`).
  - Doğrulama: `OrderSchemaIT` (35 test): durum seti, `uq_orders_reservation`, `uq_orders_order_number`, `fk_orders_reservation` (olmayan rezervasyon ve başka müşterinin rezervasyonu), RESTRICT silme, `total_amount > 0`, para birimi biçimi, `updated_at` trigger'ı, item miktar/fiyat/`line_total` kısıtları, item FK'leri, müşteri listesi index'i.
- `DB-007` — Status: TODO → DONE
  - Yapılan: `V13__create_payment_attempts.sql`.
  - Doğrulama: `PaymentAttemptSchemaIT` (43 test): beş durum, `UNIQUE (order_id, attempt_number)`, FK/RESTRICT, `attempt_number`, `provider`, tutar ve para birimi, `failure_code` (iki yönlü), `UNKNOWN` zamanlaması, lease bütünlüğü ve yalnızca `UNKNOWN`'da lease, gönderilmemiş attempt'in `PENDING` dışına çıkamaması, gönderim sayacı tutarlılığı, negatif sayaçlar, §6.3'teki D0 ifadesi (ilk zaman korunur, sayaç artar), terminal geçişte lease'in aynı ifadede temizlenmesi, dört partial index'in koşulları.
- `DB-013` — Status: TODO → DONE
  - Yapılan: `V14__create_payment_simulator_schema.sql` (`payment_simulator` şeması, `simulated_payments`, `scenario_overrides`, şemanın kendi `set_updated_at()` fonksiyonu).
  - Doğrulama: `PaymentSimulatorSchemaIT` (31 test, yazımlar simülatör havuzundan şemasız tablo adlarıyla): tablolar yalnızca `payment_simulator`'da, FK yok, trigger fonksiyonu kendi şemasında; durum seti (`NOT_FOUND` saklanamaz); §3.16'daki `authorize` upsert'i tek satır ve ilk kararı korur (`authorize_calls = 2`); §6.7'deki `void` tombstone oluşturur ve kesinleşmiş sonucu değiştirmez; tutar/para birimi/tombstone/`failure_code`/sayaç kısıtları; senaryo sonucu ve kodu.
- Ortak: `PostgresIntegrationTest` yeni beş tabloyu da `TRUNCATE` eder (simülatör tabloları şema adıyla). `ApplicationStartupIT` V12–V14'ü ve yeni çekirdek tabloları bekler.
- Toplam doğrulama: `./mvnw -q verify`; 127 unit + 399 integration testi, 0 hata (başlangıç: 127 + 290; +109 şema testi). İlk koşuda 1 test, test verisindeki 17 karakterlik bir durum değeri `VARCHAR(16)`'ya sığmadığı için `CHECK`'e ulaşmadan başarısız oldu; değer düzeltildi ve tam `verify` yeniden çalıştırıldı.

### Kararlar
- Tasarıma eklenenler (belge açık bıraktığı veya v0.5 sonrası kararlarla eski kaldığı için; `DatabaseDesign.md` §3.7–§3.9, §3.16'ya yazıldı):
  - `orders.customer_id = reservations.customer_id`, `(reservation_id, customer_id)` bileşik FK'si ile DB'de zorlanır. Bunun için `reservations`'a `UNIQUE (id, customer_id)` eklendi (T1 yazımında bir index daha; tablo henüz üretimde değil).
  - `orders.total_amount > 0` (§3.7'de `>= 0` yazıyordu; `sale_price > 0` ve `quantity >= 1` kararlarından sonra sıfır toplam yalnızca hata olabilir). `order_items.unit_price > 0` ve `line_total = unit_price * quantity`.
  - `payment_attempts`: `failure_code` kuralı iki yönlü (`FAILED` ⇔ kod var), lease yalnızca `UNKNOWN`'da, `attempt_number >= 1`, `provider IN ('SIMULATED')`, `amount > 0`, para birimi biçimi, sayaçlar negatif olamaz.
  - Simülatör: tutar ve para birimi birlikte; tutarsız satır yalnızca `VOIDED` tombstone; `failure_code` iki yönlü; `scenario_overrides.failure_code` yalnızca `FAIL` ile.
- `payment_simulator` şeması migration'da `CREATE SCHEMA IF NOT EXISTS` ile oluşturulur; `spring.flyway.schemas` değişmedi (Flyway listedeki şemaları yalnızca geçmiş tablosu olmayan veritabanında oluşturur; mevcut Compose veritabanı da yükseltilebilir). Simülatör, çekirdeğin `set_updated_at()` fonksiyonunu değil kendi kopyasını kullanır.
- `order_number` üretimi (sequence vb.) ORD-001'e bırakıldı; şema yalnızca `UNIQUE` ve `VARCHAR(32)` zorlar.

### Sınırlar
- Yalnızca şema; sipariş ve ödeme use case'leri (ORD-001, PAY-001 – PAY-004) yoktur.
- `Architecture.md` §6.6'daki R1 SQL'i lease'i bırakırken `locked_at`'i temizlemiyor; bu ifade `ck_payment_attempts_lease_complete` (§3.9'daki tasarım kısıtı) ile reddedilir (`PaymentAttemptSchemaIT.releasingALeaseClearsLockedAtToo`). PAY-003 üç alanı birlikte `NULL` yapmalıdır; `Architecture.md` düzeltmesi bu görevin kapsamı dışında; Orchestrator'a bildirildi.
- Index'lerin `EXPLAIN` ile doğrulanması DB-011'dedir.

---

## 2026-12-22 — Architecture §6.6 R1 SQL düzeltmesi

### Kararlar
- R1 yeniden zamanlama SQL'i lease'i bırakırken `locked_at`'i temizlemiyordu; bu, `ck_payment_attempts_lease_complete` kısıtını (§3.9, V13) ihlal eder (`PaymentAttemptSchemaIT.releasingALeaseClearsLockedAtToo`). SQL `locked_at = NULL` içerecek şekilde düzeltildi. Davranış değişikliği değil, belge hatası düzeltmesidir.

---

## 2026-12-22 — Phase 3 B aşaması: ORD-001, ORD-002 (sipariş)

### Görevler
- `ORD-001` — Status: TODO → DONE
  - Yapılan: `POST /api/v1/orders` (T2). Yeni `order` modülü: `OrderController`, `OrderCreation`, `OrderView`, `OrderCreatedPayload`, `OrderStatus`, `OrderRepository`. Yeni `payment` modülü: `PaymentAttempts.createPending`, `PaymentAttemptStatus`, `PaymentAttemptRepository`. `reservation` modülü: `ReservationTransitions.startPayment`, `ReservationRepository.lockOwned` / `markPaymentPending`, `ReservationNotActiveException`, `ReservationExpiredException`, `ReservedItem`. `IdempotencyScope.CREATE_ORDER`. `V15__create_order_number_sequence.sql`.
  - Doğrulama: `OrderIT` (25 test): tek siparişin bütün yazımları (order, item, `PENDING` attempt, `OrderCreated` payload'ı ve correlation ID, rezervasyon `PAYMENT_PENDING`, stok değişmez, idempotency kaydı); L-01'in T2 kısmı (`PAYMENT_PENDING`, `CONFIRMED`, `EXPIRED`, `RELEASED` → `409 RESERVATION_NOT_ACTIVE`, satır, `updated_at`, stok ve Outbox değişmez); L-05; L-06; L-10 (kampanya `ENDED` veya `ends_at` geçmiş); I-14; aynı anahtar farklı rezervasyon `409 IDEMPOTENCY_KEY_REUSED`; rezervasyon anahtarı siparişte kullanılabilir (ayrı kapsam); I-09; geçersiz body `400` ve yazım yok; body'deki `customerId` yok sayılır; A-03 (başka müşteri, olmayan kayıt ve `ADMIN` → `404`); CSRF/oturum; attempt, olay ve idempotency tamamlama adımında zorlanan hata → tam rollback, sonra aynı anahtar `201`; numaralar artar ve 6 haneyi geçince kesilmez. `OrderConcurrencyIT`: L-04 (200 deneme), aynı anahtarla 10 eşzamanlı istek (1 sipariş, 9 replay), farklı anahtarlarla 10 eşzamanlı istek (1 × `201`, 9 × `409 RESERVATION_NOT_ACTIVE`). `OrderLockWaitIT` (ayrı context, HTTP `lock_timeout` 10 sn): L-07 (`@RepeatedTest(20)`), L-08, T3 önce kilitlerse `409 RESERVATION_NOT_ACTIVE`, T2 önce kilitlerse expiry worker satırı atlar ve sipariş `201`. Unit: `ReservationTransitionsTest` (7), `OrderCreationTest` (2).
- `ORD-002` — Status: TODO → DONE
  - Yapılan: `GET /api/v1/orders/{id}`: `OrderQueries`, `OrderDetailsView`, `OrderNotFoundException`, `OrderRepository.findOwned`, `PaymentAttempts.currentStatus`. `GET /reservations/{id}` artık `orderId`'yi doldurur: `reservation.application.ReservationOrderLookup` arayüzü, `order.application.OrderIdsByReservation` uygular.
  - Doğrulama: `OrderQueryIT` (10 test): gövde (§4.7 alanları `POST` yanıtıyla aynı, `items` + `lineTotal`), `paymentStatus` `UNKNOWN`/`SUCCEEDED`/`FAILED`/`VOIDED` ve eşleşen sipariş durumu, A-02'nin sipariş kısmı (başka müşteri, olmayan kayıt ve `ADMIN` → `404 ORDER_NOT_FOUND`), UUID olmayan ID `400`, oturumsuz `401`, L-09 (sipariş öncesi `orderId: null`, sonrası sipariş ID'si ve `PAYMENT_PENDING`; rezervasyon replay'i ilk yanıtı döndürür).
- Ortak: `InvariantAssertions`'a §6.0 invariant 1–4 (`assertReservationOrderAndPaymentStatesAgree`) ve sipariş–rezervasyon–attempt–`OrderCreated` tutarlılığı (`assertEveryOrderMatchesItsReservationAttemptAndEvent`) eklendi; yeni testlerin hepsi bunları kullanır. `ApplicationStartupIT` V15'i bekler.
- Toplam doğrulama: `./mvnw -q verify`; 136 unit + 460 integration testi, 0 hata (başlangıç: 127 + 399). Tekrar kanıtı: L-07 4 koşuda (hedefli, tam `verify`, hedefli, tam `verify`) 80/80 geçti, tekrar başına yaklaşık 1,25 sn; L-04 4 koşuda 800 denemenin hepsinde tek kazanan oldu (koşu başına 101–111 sipariş, 89–99 expiry; dört sonuç yolu da görüldü: worker boşta + `201`, worker önce + `409 RESERVATION_NOT_ACTIVE`, T2 önce kilitleyip süre dolmuş + `409 RESERVATION_EXPIRED`, ikisi de değiştirmemiş + sonraki tur expire etti). Mutasyon kontrolü: T2 yalnızca koşullu UPDATE ile karar verecek şekilde (önce `FOR UPDATE` olmadan) geçici olarak değiştirildiğinde L-07 20/20 tekrarda `201` alıp başarısız oldu; kod geri alındı.

### Kararlar
- Modül sınırları: `payment_attempts`'e yalnızca yeni `payment` modülü yazar; `order` modülü `reservation` ve `payment` modüllerinin `application` katmanını kullanır. Rezervasyon okumasındaki `orderId` için döngü oluşmaması amacıyla `reservation` kendi arayüzünü tanımlar, `order` uygular. Rezervasyon, attempt ve Outbox yazımları `Propagation.MANDATORY`'dir.
- T2'nin 2. adımı yalnızca `status`'u okur; karar 3. adımdaki koşullu UPDATE'tir. `0` satırda okunan durum `ACTIVE` değilse `RESERVATION_NOT_ACTIVE`, aksi hâlde `RESERVATION_EXPIRED` (§4.7 sırası). UPDATE, ürün, miktar ve fiyat snapshot'ını `RETURNING` ile döndürür. T2 stoka dokunmaz. `Architecture.md` §6.2'ye yazıldı.
- `order_number`: tüm yıllar için ortak tek bir sequence (`V15`), INSERT içinde `FF-<DB saatinin UTC yılı>-<en az 6 hane>`. Kesilme yok, yıllık sıfırlama yok, rollback boşluk bırakabilir. `DatabaseDesign.md` §3.7 ve `ApiSpecification.md` §4.7'ye yazıldı.
- `POST /orders` için rol kuralı eklenmedi (belge yalnızca oturum istiyor); `ADMIN` sahiplik kuralıyla `404 RESERVATION_NOT_FOUND` alır. Rezervasyondaki `CUSTOMER` kısıtının siparişe de uygulanması proje sahibinin kararına bırakıldı.
- `GET /orders/{id}` gövdesi: §4.7 alanları + `items` (`productId`, `quantity`, `unitPrice`, `lineTotal`). `GET /orders/{id}` ve `GET /reservations/{id}` iki modülden iki okuma yaptığı için salt okunur REPEATABLE READ transaction'ında çalışır; komutlar READ COMMITTED kalır. `ApiSpecification.md` §4.6/§4.8 ve `Architecture.md` §6.2'ye varsayım olarak yazıldı.
- L-07: `TestingStrategy.md` §3.4'teki 10 sn `lock_timeout` yalnızca `OrderLockWaitIT`'te `@TestPropertySource` ile verildi (bu sınıf için ayrı bir Spring context ve container). Havuzdaki HTTP bağlantısına istek başına `application_name` verilemediği için bekleyen oturum `pg_stat_activity.query` metniyle tanınır. Test ayrıca B'nin rezervasyon süresi dolmadan beklemeye girdiğini doğrular.

### Sınırlar
- Ödeme yapılmaz: attempt `PENDING` kalır, `OrderCreated` olayı Outbox'ta `PENDING` birikir (dispatcher OUT-002+, handler PAY-002).
- L-01'in T4–T7, T6', R1 ve D0 kısımları PAY-002/PAY-003/PAY-004'tedir. Invariant 2 ve 3 bu aşamada yalnızca `OrderQueryIT`'te elle kurulan durumlarla kontrol edildi.
- CAM-003 kotası yoktur; T2'nin kotaya etkisi zaten yoktur (§6.0).
- `TestingStrategy.md` TEST-004 için L-07'yi 50 tekrarda ister; şimdilik suite'te 20 tekrar var, 4 koşuda toplam 80 tekrar geçti.

---

## 2026-12-22 — Phase 3 C aşaması: OUT-002, OUT-003, OUT-004 (Outbox dispatcher)

### Görevler
- `OUT-002` — Status: TODO → DONE
  - Yapılan: `outbox.application.OutboxDispatcher` (tur: claim → işle → yaz, en fazla `max-per-poll` = 50), `OutboxDispatcherConfiguration` (`PeriodicWorker`, 2 döngü × 500 ms), `OutboxDispatcherProperties`; `OutboxEventRepository`'ye `claimNext` (§6.8 SQL'i + `event_type` filtresi), `markProcessed`, `renewLease`, `scheduleRetry`, `markDeadLetter` (hepsi token koşullu). `shared.worker`: `LeaseTokens` (`<instanceId>:<uuid>`), `WorkerLeaseProperties` (`flashforge.worker.lease` 30 sn, `statement-timeout` 15 sn; ADR-010 §3 kuralı), `PeriodicWorker`'a `parallelism`. Worker havuzunun `statement_timeout`'u artık `${flashforge.worker.statement-timeout}`'tan gelir.
  - Doğrulama: `OutboxDispatcherIT` (15 test): tek kayıt claim + yeni token + 30 sn lease + `attempt_count` 1; yalnızca vadesi gelmiş olaylar; `max-per-poll`; `SKIP LOCKED` (kilitli olay atlanır, beklenmez); O-04; O-14; O-05 (doğrudan ve iki dispatcher'la, lease kaybı sayacı); O-16'nın outbox kısmı (süresi dolmuş lease canlandırılmaz, başkasının token'ı varken yenileme `0` satır ve transaction geri alınır); sahibin geçerli lease'i yenilemesi. `OutboxDispatcherConcurrencyIT` (O-03): 3 dispatcher bariyerle aynı anda, 300 olay (`@RepeatedTest(5)`) ve tek olay × 20 tur (`@RepeatedTest(5)`); ayrık kümeler, eşzamanlı çift işleme yok, olay başına tek iş etkisi. `OutboxConfigurationTest` (O-17 dahil 14 test), `PeriodicWorkerTest` (paralel döngüler), `ScheduledWorkersIT` (dispatcher kendi zamanlamasıyla olayları `PROCESSED` yapar), `ConnectionPoolsIT` (worker `statement_timeout` = `15s`).
- `OUT-003` — Status: TODO → DONE
  - Yapılan: `OutboxEventHandler` (sözleşme), `ClaimedOutboxEvent`, `OutboxEventCompletion` (`markProcessed`/`renewLease`, `MANDATORY`), `OutboxEventHandlerRegistry`, `OutboxHandlerConfiguration` (handler başına lease kuralı), `OutboxLeaseLostException`; `OutboxEventType.handlerRequired()` ve `ofEventName`.
  - Doğrulama: `OutboxDispatcherIT`: O-09 (katalogda handler'ı olmayan 7 tip `PROCESSED`, `OrderCreated` `PENDING`/`attempt_count = 0`), HTTP rezervasyonunun `ReservationCreated` olayı işlenir, O-11 (isteğin correlation ID'si handler sırasında MDC'de; olmayan olayda yeni ID; tur sonrası MDC boş), tamamlama iş transaction'ıyla birlikte geri alınır, transaction dışı `markProcessed`/`renewLease` reddedilir. `OutboxEventHandlerRegistryTest` (4).
- `OUT-004` — Status: TODO → DONE
  - Yapılan: `OutboxRetryPolicy`, `OutboxRetryProperties` (`flashforge.outbox.retry.*`), `NonRetryableOutboxEventException`, `OutboxErrors` (`last_error`), `flashforge_outbox_dead_letter_total` ve `flashforge_worker_lease_lost_total` sayaçları.
  - Doğrulama: `OutboxRetryIT` (8 test): O-07 (10 sn ± %20, aynı turda yeniden alınmaz, vadesi gelince 2. deneme `PROCESSED`); gecikme büyür ve 5 dk'da kesilir; 10. denemenin hatası → `DEAD_LETTER` + sayaç; claim'de 11. deneme → handler çalışmadan `DEAD_LETTER`; kalıcı hata → hemen `DEAD_LETTER`; tamamlamadan dönen handler → retry; `last_error` 1000 karakter ve DB satır değeri içermez; eski sahibin hata yazımı `0` satır. Unit: `OutboxRetryPolicyTest` (15; jitter uçları 0,8 ve 1,2), `OutboxErrorsTest` (3), `OutboxDispatcherTest` (4).
- O-18 bilinçli olarak revize edildi: `ReservationIT`, `ReservationExpiryIT` ve `ScheduledWorkersIT`'teki açıklamalar güncellendi; `ReservationIT`'teki `Thread.sleep(1_500)` kaldırıldı (dispatcher test profilinde kapalı olduğundan bir şey kanıtlamıyordu). Beklentiler değişmedi: olay `PENDING` yazılır; işlenmesi O-09'dadır.
- Toplam doğrulama: `./mvnw verify`; 178 unit + 493 integration testi, 0 hata (başlangıç: 136 + 460). Mutasyon kontrolü: claim'den `FOR UPDATE SKIP LOCKED` ve `markProcessed`'den token koşulu geçici olarak kaldırıldığında O-03 testlerinin 10/10 tekrarı ve O-05 başarısız oldu; kod geri alındı. Tekrar kanıtı: `OutboxDispatcherConcurrencyIT`, `OutboxDispatcherIT` ve `OutboxRetryIT` tam `verify` içinde 1 ve ayrı 5 koşuda (toplam 6) hep geçti, flaky olmadı. O-03 300 olay testi 6 × 5 = 30 tekrar (9.000 olay, çift etki 0, lease kaybı 0); tek olay testi 30 tekrar × 20 tur = 600 yarışta her seferinde tek claim. Concurrency sınıfı koşu başına yaklaşık 19–21 sn.

### Kararlar
- **`OrderCreated` handler'ı yokken claim edilmez (varsayım).** Belge "handler'ı olmayan olay tipleri `PROCESSED`" diyor, ama katalog `OrderCreated` için handler tanımlıyor. Placeholder bir handler olayı `PROCESSED` yapsaydı ödeme hiç başlamazdı; retry'a girseydi 10 denemede `DEAD_LETTER` olurdu. En güvenli seçenek olarak claim sorgusu yalnızca "dağıtılabilir" tipleri alır (`event_type IN (...)`); `OrderCreated` PAY-002'ye kadar `PENDING`, `attempt_count = 0` kalır ve başlangıçta uyarı loglanır. `Architecture.md` §6.8 ve `TestingStrategy.md` O-09'a yazıldı.
- **Handler sözleşmesi:** Handler transaction dışında çağrılır, kendi transaction'larını açar; iş etkisi ile `markProcessed` aynı transaction'dadır ve `markProcessed` son yazımdır. Dış çağrıdan önce `renewLease` (PAY-002'de D0 ile aynı transaction). Commit edilmiş tamamlama olmadan dönmek geçici hatadır.
- **Hata ayrımı:** Yalnızca `NonRetryableOutboxEventException` kalıcıdır; diğer her exception geçici sayılır ve en fazla 10 denemeyle sınırlıdır.
- **`last_error`:** DB hatalarında PostgreSQL mesajı yazılmaz (satır değerleri içerebilir), yalnızca exception tipi ve SQLSTATE. Başarılı tamamlama `last_error`'ı silmez.
- **Lease/timeout kuralı:** Dış çağrısı olmayan durum için `WorkerLeaseProperties` kurulurken (`lease ≥ statement_timeout + 5 sn`), dış çağrı yapan her handler için `externalCallTimeout()` ile başlangıçta kontrol edilir. Gateway timeout'u PAY-001/PAY-002'de handler'dan gelecek; bu aşamada `flashforge.payment.gateway.timeout` eklenmedi. Worker `statement_timeout`'u için tek kaynak `flashforge.worker.statement-timeout`'tur (PostgreSQL'in de okuyabildiği biçimde, ör. `15s`).
- **2 döngü:** §9.5'teki "Lease (2 thread)" `PeriodicWorker` `parallelism = 2` ile uygulandı (`flashforge.outbox.dispatcher.threads`, 1–4).
- Hata yazımları (`RETRY_SCHEDULED`, `DEAD_LETTER`) ve handler'sız tamamlama transaction dışında tek ifadedir (cleanup worker'daki gibi); token koşulu taşır.

### Sınırlar
- Dead Letter replay ve admin uçları OUT-005'tedir; O-06'nın alarm/replay kısmı ve O-08 orada doğrulanır. Metriklerin dışa açılması OPS-002'dedir.
- O-11'in simülatör çağrısı, O-12'nin gateway hata sınıflandırması, O-15 ve O-16'nın D0 kısmı PAY-002'dedir.
- `TestingStrategy.md` §10 lease testlerini ≥ 20 tekrarda ister; bu aşamada O-03 testleri koşu başına 5 tekrarla, 6 koşuda toplam 30 tekrar çalıştı. O-04, O-05, O-14 ve O-16 ise koşu başına 1 kez (toplam 6) çalıştı. Kalan tekrarlar TEST-005/TEST-009 kapsamındadır.
- Claim sorgusundaki `OR` iki farklı kısmi index'e dayanır; `EXPLAIN` ile değerlendirme DB-011'dedir.

---

## 2026-12-22 — Phase 3 D aşaması: PAY-001, PAY-002 (Ödeme)

### Görevler
- `PAY-001` — Status: TODO → DONE
  - Yapılan: Yeni `paymentsimulator` paketi: `PaymentSimulator` (`authorize`, `query`, `void`, `resolve`, senaryo override'ı; her işlem tek atomik SQL, yalnızca `simulatorDataSource` havuzu), `SimulatorPaymentGateway` (çekirdeğin gateway'i: kendi thread havuzu, 3 sn istemci timeout'u, "gönderilmedi" / "belirsiz" sınıflandırması, correlation ID aktarımı), `ChaosPaymentGateway` (test profili: `DROP_REQUEST`, `DELAY_REQUEST`, `DROP_RESPONSE`), `PaymentSimulatorProperties`, `PaymentSimulatorConfiguration`. `payment.application`: `PaymentGateway` portu, `PaymentRequestNotSentException`, `PaymentOutcomeUnknownException`, `PaymentProperties` (`flashforge.payment.gateway.timeout`, `flashforge.payment.reconciliation.*`).
  - Doğrulama: `PaymentSimulatorIT` (33 test): S-01 (24 satırlık durum × işlem matrisi), senaryolar, S-02, sonradan yazılan senaryonun etkisizliği, S-03/P-09 (c), S-04, S-05, S-06 (500 + 500 tur), S-07 (200 tur), P-09 (a) (aynı ID ile 20 eşzamanlı istek, tek satır ve tek karar). `PaymentGatewayIT` (6 test): uygulamanın gateway'i chaos decorator'üdür, S-08, `DROP_REQUEST`, `DELAY_REQUEST`, void sonrası geç gelen `authorize` → `VOIDED`, MDC'deki correlation ID simülatör thread'inde. Unit: `SimulatorPaymentGatewayTest` (7: cevap, başlamış istekte timeout → belirsiz, kuyrukta bekleyen istek → gönderilmedi ve hiç başlamaz, dolu kuyruk → gönderilmedi, simülatör hatası → belirsiz, MDC aktarımı ve temizliği, geçersiz timeout), `PaymentSimulatorPropertiesTest` (7), `PaymentPropertiesTest` (9).
- `PAY-002` — Status: TODO → DONE
  - Yapılan: `PaymentInitiationHandler` (`OrderCreated` handler'ı: D0 → transaction dışında `authorize` → tek transaction'da sonuç + `markProcessed`), `PaymentAttemptTransitions` (D0 kaydı, T4/T5/T6/T7'nin attempt kısmı, `PaymentSucceeded` / `PaymentFailed` / `PaymentVoided` / `PaymentOutcomeUnknown` olayları), `ReconciliationSchedule` (T6'nın ilk kontrol gecikmesi), `OrderPaymentTransitions` portu ve `order.application.OrderPaymentOutcomes`, `PaymentConfiguration`. Repository'lere `PaymentAttemptRepository.recordDispatch` / `markTerminal` / `markUnknown`, `OrderRepository.markStatus`, `ReservationRepository.markAfterPayment`, `InventoryRepository.trySell` eklendi; `ReservationTransitions.confirmSale` / `releaseAfterPayment`, `InventoryService.sell`. `ReservationRepository.ExpiredItem` → `HeldItem` olarak yeniden adlandırıldı.
  - Doğrulama: `PaymentInitiationIT` (13 test): handler kayıtlı ve bekleyen tip yok; T4 (sipariş `CONFIRMED`, rezervasyon `CONFIRMED`, `on_hand`/`reserved` düşer, olay payload'ı, simülatörde tutar); T5; T7 (önce tombstone); P-07 (handler kısmı: `HOLD` → `UNKNOWN`, deadline ≈ 15 dk, ilk kontrol 24–36 sn, stok rezerve kalır); P-11 (a) (`DROP_RESPONSE` → `UNKNOWN`, retry yok); O-12 / P-11 (b) (`DROP_REQUEST` → attempt `PENDING` ve `authorization_started_at` dolu, olay `RETRY_SCHEDULED` + backoff, lease temiz, `PaymentOutcomeUnknown` yok; retry T4'ü tamamlar, `authorize_request_count` 2, ödeme tek); `INVALID_REQUEST` → `DEAD_LETTER`, geçiş yok; `DELAY_REQUEST` (timeout'tan sonra gelen başarı attempt'i `UNKNOWN` bırakır, sonuç mutabakata kalır); sonuç sonrası yeniden teslim ikinci `authorize` göndermez; okunamayan payload ve olmayan attempt → `DEAD_LETTER`; O-11 tam zincir (HTTP sipariş isteğinin correlation ID'si simülatör logunda). `PaymentLeaseIT` (5): O-15, O-16 (a) ve (b) (D0 geri alınır, `authorize` gönderilmez; sonraki claim öder), P-02 / P-10 (a) (`authorize` sonrası çökme, yeniden teslim aynı kararı alır, ikinci ödeme yok), P-06. `PaymentTransitionsIT` (28): L-01'in T4/T5/T6/T7/D0 kısmı (`UNKNOWN`/`SUCCEEDED`/`FAILED`/`VOIDED` kaynaklarında `0` satır, yan etki yok), `PENDING` olmayan attempt için `authorize` gönderilmez, kural 3 (sipariş, rezervasyon veya stok `1` satır etkilemezse tam rollback), transaction dışında çalıştırma reddedilir. `PaymentConcurrencyIT` (`@RepeatedTest(5)`): 3 dispatcher döngüsü bariyerle aynı anda, 3 ürün × 15 sipariş, karışık senaryolar; her attempt'e tek D0, tek `authorize`, tek sonuç; stok ve invariant'lar tutar. `PaymentHandlerLeaseRuleTest` (O-17 gerçek handler ile: 10 sn çalışır, 11 sn veya 22 sn lease başlamaz), `ReconciliationScheduleTest` (7), `InventoryServiceIT`/`InventoryServiceTest` (`sell`), `ReservationTransitionsTest` (`confirmSale`, `releaseAfterPayment`). `InvariantAssertions`'a sonuç olayı tekliği, simülatörle uyum ve `assertAllStateInvariants` eklendi.
- `OutboxDispatcherIT`: O-09 testi ikiye ayrıldı; uygulamanın registry'sinde artık bekleyen tip yoktur, handler'ı kayıtlı olmayan tipin bekleme davranışı handler'sız bir dispatcher ile doğrulanır.
- Toplam doğrulama: `./mvnw verify`; 218 unit + 586 integration testi, 0 hata (başlangıç: 178 + 493). Tekrar kanıtı: `Payment*IT` (şema IT'leri dahil 180 test), `OutboxDispatcherIT` ve `SimulatorPaymentGatewayTest` 1 hedefli koşu, 1 tam `verify` ve ayrı 5 koşuda (toplam 7) hep geçti, flaky olmadı. `PaymentConcurrencyIT` 7 × 5 = 35 tekrar (1.575 sipariş; her attempt'e tek `authorize`, çift etki 0), S-06 7 × 1.000 = 7.000 yarış, S-07 7 × 200 = 1.400 yarış, P-09 (a) 7 × 20 eşzamanlı istek; her seferinde tek kazanan / tek karar. `PaymentConcurrencyIT` koşu başına yaklaşık 11–12 sn, `PaymentSimulatorIT` 13–15 sn.

### Kararlar
- **Handler kapısı yalnızca `PENDING` (varsayım).** §6.0'da T4/T5/T7'nin kaynağı `PENDING, UNKNOWN`'dır; §6.3 adım 4 ve §6.5.2 handler kapısını `PENDING` olarak tanımlar ve `UNKNOWN` kaydı mutabakatın lease'iyle yazılır (P-06). `UNKNOWN`'dan geçişler PAY-003'tedir. `Architecture.md` §6.3'e yazıldı.
- **Modül sınırı:** `payment` modülü `OrderPaymentTransitions` portunu tanımlar, `order` modülü uygular; sipariş, rezervasyon ve stok etkisi bu port üzerinden aynı transaction'da yapılır. Kilit sırası `payment_attempts → orders → reservations → inventory → outbox_events`.
- **Gateway sınıflandırması (varsayım):** İstek başlamadan biten çağrı "gönderilmedi" (outbox retry); başlamış ama cevapsız çağrı ve simülatör içindeki hata "belirsiz" (T6). Bir istek ya başlar ya da çağıran vazgeçer; ikisi aynı anda olamaz (tek atomik bayrak). `Architecture.md` §6.7'ye yazıldı.
- **Simülatör:** `INVALID_REQUEST` satırı değiştirmez ve `authorize_calls`'ı artırmaz. `FAIL` + `NULL` kodda `CARD_DECLINED` (`flashforge.payment.simulator.default-failure-code`) yazılır (`DatabaseDesign.md` §3.16). Chaos decorator ana kodda, yalnızca `test` profilinde `@Primary`'dir.
- **Ayarlar:** `flashforge.payment.gateway.timeout` (3 sn; O-17 handler'ın `externalCallTimeout()`'u ile kontrol edilir), `flashforge.payment.reconciliation.{deadline,initial-delay,jitter}` (15 dk, 30 sn, 0,2), `flashforge.payment.simulator.{default-scenario,default-failure-code,latency,client-threads,client-queue-capacity}`.
- D0 ve sonuç transaction'ları `TransientDbRetryExecutor` ile tekrar denenir; geçici DB hatası olayın tamamını retry'a sokmaz ve ikinci `authorize` gerektirmez.

### Sınırlar
- `UNKNOWN` attempt'lerin mutabakatı (PAY-003), takılı `PENDING` kurtarma / T6' (PAY-004) ve Dead Letter replay (OUT-005) yoktur: `UNKNOWN` attempt'lerin stoğu rezerve kalır. `PaymentLeaseIT`'teki P-06, T6' sonucunu SQL ile kurar.
- P-01, P-03, P-04, P-05, P-08, P-09 (b), P-10 (b), (c) ve P-11 (c) PAY-003/PAY-004 kapsamındadır; P-07'nin mutabakat kısmı PAY-003'tedir.
- CAM-003 kotası yoktur; T5 ve T7'nin kota iadesi için `ReservationTransitions.releaseAfterPayment`'ta yer bırakıldı.
- `PUT /admin/simulator/default-scenario` uygulanmadı (PAY-001 kabul kriterlerinde yok); `ApiSpecification.md` §5'e not düşüldü.
- `TestingStrategy.md` §10 lease testlerini ≥ 20 tekrarda ister; PAY-002 lease testleri (O-15, O-16, P-02) koşu başına 1 kez çalıştı. Kalan tekrarlar TEST-005/TEST-009 kapsamındadır.

---

## 2026-12-22 — Phase 3 E aşaması: PAY-003, OUT-005, PAY-004 (Kurtarma)

### Görevler
- `PAY-003` — Status: TODO → DONE
  - Yapılan: `PaymentReconciler` (claim → yenileme → `query` / `NOT_FOUND` sonrası aynı ID ile `authorize` / deadline sonrası `void` → T4, T5, T7 veya R1), `ClaimedAttempt`, `ReconciliationResult`, `PaymentWorkersConfiguration` (`paymentReconciliationSchedule`), `PaymentAttemptRepository.claimNextDue` / `renewLease` / `reschedule` / `markTerminalLeased`, `PaymentAttemptTransitions`'a lease'li `succeed` / `fail` / `markVoided`, `ReconciliationSchedule.retryDelay` / `voidRetryDelay`, `PaymentProperties.Reconciliation`'a `backoff-multiplier`, `max-delay`, `void-retry-interval`, `enabled`, `interval`, `max-per-poll`. Ortak hata metni `shared.error.FailureDescriptions`'a taşındı (`OutboxErrors` onu kullanır, API'si değişmedi).
  - Doğrulama: `ReconciliationIT` (20): R-01; R-02 (`SUCCEEDED`/`FAILED`/`VOIDED`, `void` yok); R-03; R-04 (`LEAST` ile deadline'a kesme); R-05/R-06/R-07 (4 sağlayıcı durumu, `query` yok); R-08 (20 tur ulaşılamayan sağlayıcı, her tur 4–6 dk, stok rezerve, overdue; sağlayıcı dönünce T7); R-14 (`SUCCEED`/`FAIL`/`HOLD`, `authorize_request_count` 2, tek simülatör satırı, sayaç +1); P-07'nin mutabakat kısmı; P-11 (c); `INVALID_REQUEST` → R1; MDC'de correlation ID; claim filtresi ve `max-per-poll`. `ReconciliationLeaseIT` (7): R-10, R-15 (eski sahibin T5'i `0` satır, tek `PaymentSucceeded`, sayaç +1), R-16 (a), (b) (spy: 0 çağrı), R-17, yeniden `authorize` öncesi yenileme, sonuç yazımı hatası → R1. `ReconciliationTransitionsIT` (33): L-01'in `UNKNOWN` kaynaklı kısmı (yanlış token, lease'siz, `PENDING`/`SUCCEEDED`/`FAILED`/`VOIDED` kaynaklarında `0` satır ve yan etki yok), T6' kaynak kontrolü, lease'li mutlu yol, transaction dışı çağrının reddi. `LatePaymentRecoveryIT` P-09 (b). `ReconciliationScheduleTest` (18; R-04 adımları 60/120/240/300 sn, jitter uçları 0,8/1,2, void 4–6 dk), `PaymentPropertiesTest` (19), `ReconciliationLeaseRuleTest` (2; O-17).
- `OUT-005` — Status: TODO → DONE
  - Yapılan: `outbox.api.AdminOutboxEventController`, `outbox.application.OutboxReplay`, `OutboxEventNotFoundException`, `OutboxEventNotReplayableException`, `OutboxEventRepository.lockForAdmin` / `replayDeadLetter`.
  - Doğrulama: `OutboxReplayIT` (12): O-08 (A0 `OrderCreated` replay → `200` gövde, olay `PENDING`/`attempt_count = 0`/`last_error = NULL`, audit kaydı aktör + metadata + correlation ID; dispatcher siparişi bir kez öder); sonucu olan attempt'in `OrderCreated` replay'i `authorize` göndermez; mutabakat lease'i sırasında replay lease'e dokunmaz ve sahibi kayda devam eder; handler'sız tip `PROCESSED`; `PENDING`/`PROCESSING`/`RETRY_SCHEDULED`/`PROCESSED` → `409`, satır değişmez, audit yok; ikinci replay `409`; 8 eşzamanlı replay → tek `200` ve tek audit; `404`, `400`; `401`, `403 ACCESS_DENIED`, `403 CSRF_TOKEN_INVALID`.
- `PAY-004` — Status: TODO → DONE
  - Yapılan: `StalePendingRecoveryWorker` (`stalePendingRecoverySchedule`), `PaymentAttemptTransitions.recoverNextStalePending` / `markUnknownAfterStalePending`, `PaymentAttemptRepository.lockNextStalePending` / `oldestNotDispatchedAgeSeconds`, `flashforge.payment.stale-pending-threshold` ve `flashforge.payment.stale-pending-recovery.*`.
  - Doğrulama: `StalePendingRecoveryIT` (10): T6' temel (`STALE_PENDING` olayı, `next_reconcile_at` hemen, sayaç); P-05; P-08 (A0'a dokunulmaz, gauge ≥ 600, sonra `0`); P-01; P-04 (iki senaryo); P-10 (b), (c); T6' kilidi tutarken D0 bekler ve `authorize` göndermez; D0 kilidi tutarken T6' kaydı atlar. `LatePaymentRecoveryIT` P-03 (void sonrası gelen `authorize` → `VOIDED`, stok bir kez serbest). `PaymentLeaseIT` P-06 artık SQL emülasyonu yerine gerçek T6' geçişini kullanır.
- Eşzamanlılık: `ReconciliationConcurrencyIT` (`@RepeatedTest(5)` × 2): (1) R-09, 4 reconciler aynı anda 40 `UNKNOWN` attempt üzerinde (5 sağlayıcı durumu): her attempt tek claim, tek `query`, yalnızca `NOT_FOUND` olanlara `authorize`, `void` yok, lease kaybı yok. (2) Dispatcher, iki reconciler ve T6' + dispatcher döngüsü aynı anda: taze siparişler, deadline öncesi/sonrası `UNKNOWN`, aynı anda yeniden teslim edilen takılı `PENDING`; sıralı boşaltmadan sonra her attempt tek beklenen son duruma ulaşır, attempt başına tek simülatör satırı ve tek sonuç olayı, bütün olaylar `PROCESSED`, invariant'lar tutar.
- `ScheduledWorkersIT`: iki yeni zamanlama açıkken çalışır.
- Toplam doğrulama: `./mvnw verify`; 241 unit + 680 integration testi, 0 hata (başlangıç: 218 + 586). Tekrar kanıtı: yeni eşzamanlılık, lease ve replay sınıfları (`ReconciliationConcurrencyIT`, `ReconciliationLeaseIT`, `StalePendingRecoveryIT`, `OutboxReplayIT`, `LatePaymentRecoveryIT`, `PaymentLeaseIT`) 1–2 hedefli koşu, 1 tam `verify` ve ayrı 5 koşuda (toplam 7) hep geçti, flaky olmadı (ilk hedefli koşudaki iki hata testin kendisindeydi: `Timestamp` tip dönüşümü ve T6' olayını da alan dispatcher turu sayısı; düzeltildi). `ReconciliationConcurrencyIT` 7 × 5 = 35 tekrar: R-09 1.400 attempt'te çift claim 0, lease kaybı 0; birleşik yarış 35 × 33 attempt'te her seferinde beklenen tek son durum. Sınıf koşu başına yaklaşık 19–27 sn.

### Kararlar
- **Sonuç yazımı başarısız olursa R1 (varsayım):** Sağlayıcının cevabı lease kaybı dışında bir hatayla yazılamazsa kayıt R1 ile yeniden zamanlanır; cevap bir sonraki kontrolde simülatörden yeniden okunur. `Architecture.md` §6.6.
- **Yenilemede lease kaybı da sayılır (varsayım):** Dış çağrı öncesi yenilemenin `0` satırı `flashforge_worker_lease_lost_total{worker="reconciliation"}`'i artırır.
- **T6' ortak yazımı:** T6' handler T6'sının `markUnknown` yazımını kullanır; bu yazıma `authorization_started_at IS NOT NULL` eklendi (A0 hiçbir yoldan `UNKNOWN` olamaz).
- **Gönderilmemiş ödeme gauge'u T6' worker'ı tarafından yenilenir (varsayım):** her tur sonunda, en fazla 30 sn eski. `Architecture.md` §6.5.2.
- **Replay `last_error`'ı siler (varsayım):** önceki hata, deneme sayısı ve tip audit metadata'sında saklanır. Yanıt gövdesi `{eventId, eventType, status, attemptCount, nextAttemptAt}`. `ApiSpecification.md` §5.4, `Architecture.md` §6.8.
- **Ayar adları:** `flashforge.payment.reconciliation.{backoff-multiplier,max-delay,void-retry-interval,enabled,interval,max-per-poll}`, `flashforge.payment.stale-pending-threshold`, `flashforge.payment.stale-pending-recovery.{enabled,interval,batch-size}`; `test` profilinde iki zamanlama kapalıdır.
- `PaymentReconciler.claimNext` / `reconcile(ClaimedAttempt)` ve `ReconciliationResult`, OPS-005'in manuel tetiklemesi için bırakıldı.

### Sınırlar
- Manuel mutabakat endpoint'i (R-11 – R-13), overdue gauge'ları ve overdue ekranı OPS-005'tedir; R-08 overdue sorgusunu doğrudan doğrular. `GET /admin/events` OPS-001'dedir.
- Sayaç ve gauge'lar kaydedilir ama dışa açılmaz (OPS-002). `INVALID_REQUEST` "kritik alarm"ı şimdilik `CRITICAL` önekli ERROR logudur.
- CAM-003 kotası yoktur; T5/T7 kota iadesi yeri değişmedi.
- `TestingStrategy.md` §10 lease testlerini ≥ 20 tekrarda ister; bu aşamada eşzamanlılık testleri koşu başına 5 tekrarla çalıştı (yukarıdaki tekrar kanıtı). Kalan tekrarlar TEST-005/TEST-009 kapsamındadır.

---

## 2026-12-22 — Phase 3 F aşaması: CAM-003 (Müşteri başına kampanya limiti)

### Görevler
- `CAM-003` — Status: TODO → DONE
  - Yapılan: `V16__create_customer_campaign_quotas.sql` (`customer_campaign_quotas`, PK `(campaign_id, product_id, customer_id)`, `held_quantity >= 0` kısıtı, üç FK `RESTRICT`; mevcut {`ACTIVE`, `PAYMENT_PENDING`, `CONFIRMED`} rezervasyonlardan ilk doldurma). `campaign.infrastructure.CustomerCampaignQuotaRepository`: `DatabaseDesign.md` §3.13'teki koşullu atomik upsert (`tryHold`) ve `held_quantity >= q` koşullu azaltma (`tryRelease`). `campaign.application.CustomerCampaignQuotas` (`hold`, `release`; ikisi de `Propagation.MANDATORY`), `campaign.domain.CustomerLimitExceededException` (`409 CUSTOMER_LIMIT_EXCEEDED`). `SaleTerms`'e `maxQuantityPerCustomer` eklendi (kampanya koşuluyla aynı kilitsiz sorguda okunur). `ReservationCreation` (T1): kota upsert'i kampanya/ürün koşullarından sonra, stoktan önce; müşteri yalnızca principal'dan. `ReservationTransitions`: T3 (`expire`, `expireNextDue`) ve T5/T7 (`releaseAfterPayment`) kapıdan sonra önce kotayı, sonra stoğu serbest bırakır; T4 (`confirmSale`) kotaya dokunmaz. `ReservationRepository.HeldItem`'a `customerId` ve `campaignId` eklendi (`markExpired` ve `markAfterPayment` `RETURNING`). `flashforge.campaign.customer-limit.enabled: true`.
  - Doğrulama: `CustomerLimitIT` (20 test): Q-01 sıralı (limite kadar kabul, aşan istek `409` ve hiçbir yazım yok), limitten büyük tek istek upsert'ten önce reddedilir ve satır oluşmaz, limit müşteri + kampanya + ürün başınadır; hata sırası (limit stoktan önce, kampanya/ürün koşullarından sonra); T1 rollback'i kotayı geri alır (stok yetersizliği ve trigger ile zorlanan hata); replay iki kez saymaz; Q-04 (body'deki `customerId` yok sayılır, kota ve ret principal'ındır); Q-02 T3 (expiry worker turu kotayı bir kez geri verir, müşteri yeniden rezervasyon yapar); limitsiz üründe satır tutulur, sonradan konan / düşürülen limit mevcut miktarı sayar, mevcut rezervasyonlar kalır, yenileri reddedilir; Q-01 eşzamanlı: aynı müşteriden 10 tekli istek aynı anda (`@RepeatedTest(5)`, her seferinde tam 3 başarı, 7 × `CUSTOMER_LIMIT_EXCEEDED`) ve karışık miktarlı 8 istek (`@RepeatedTest(5)`, başarılı toplam ≤ 3, kalan < reddedilen en küçük miktar); Q-01 deterministik: A kotayı alıp test bağlantısının tuttuğu inventory kilidini beklerken B, A'nın kota satırını bekler — A commit ederse B `409` alır, A stok yüzünden geri alınırsa B `201` alır. `CustomerLimitPaymentIT` (3): HTTP üzerinden T1 + T2, ardından dispatcher turu: Q-02 T5 (`FAIL`) ve T7 (önce void tombstone'u) kotayı geri verir ve müşteri limiti yeniden kullanır; Q-03 T4 kotayı korur, yeni istek `409`. `CampaignOfferIT`: Q-05 API (0 ve -1 → `400`), limitin yazılması, yayındaki kampanyada değiştirilmesi ve kaldırılması. Q-06: `CampaignOfferAdministrationTest` (özellik kapalıyken dolu limit `InvalidRequestException`, yazım yok) ve `CampaignOfferTest`. Unit: `CustomerCampaignQuotasTest` (8), `ReservationTransitionsTest` (T3/T5/T7 kota + stok sırası, T4 kotasız, reddedilen T3 hiçbir şey yazmaz, kota satırı tutmazsa stok değişmez).
  - Invariant 6: `InvariantAssertions.assertQuotaHeldMatchesHoldingReservations` (kota satırları ile tutan rezervasyonların tam dış birleşimi; satırsız tutma ihlaldir, rezervasyonsuz `0` satır serbesttir) `assertAllStateInvariants`'a eklendi; ayrıca invariant 5'in kontrol edildiği rezervasyon testlerine (`ReservationIT`, `ReservationConcurrencyIT`, `ReservationOversellingIT`, `ReservationExpiryIT`, `ReservationExpiryConcurrencyIT`) eklendi. SQL ile kurulan fixture'lar kotayı da yansıtır: `TestData.holdQuota` (`PaymentTestSupport.pendingOrder`, `ScheduledWorkersIT`), `ReservationExpiryIT` L-01 T3 testi (`EXPIRED`/`RELEASED` fixture'ında kota da düşürülür; reddedilen T3'ün kotayı değiştirmediği de doğrulanır). `PostgresIntegrationTest` TRUNCATE listesine ve `ApplicationStartupIT` sürüm/tablo listesine yeni tablo eklendi.
- Toplam doğrulama: `./mvnw verify`; 257 unit + 703 integration testi, 0 hata (başlangıç: 241 + 680). Tekrar kanıtı: `CustomerLimitIT`, `CustomerLimitPaymentIT` ve `CampaignOfferIT` 1 hedefli koşu, 2 tam `verify` ve ayrı 5 koşuda (toplam 8) çalıştı; ayrı 5 koşu `ReservationIT`, `ReservationConcurrencyIT`, `ReservationOversellingIT`, `ReservationExpiryIT`, `ReservationExpiryConcurrencyIT` ve `PaymentConcurrencyIT`'i de içerdi (koşu başına 104 test). Ayrı koşuların ilk dördünde yalnızca `ReservationExpiryIT` L-01 T3 testinin iki parametresi (`EXPIRED`, `RELEASED`) deterministik olarak kaldı: yeni eklenen invariant 6 kontrolü, durumu SQL ile değiştiren fixture'da kotanın düşürülmemesini yakaladı; fixture düzeltildi, 5. koşu ve son tam `verify` 0 hatayla geçti. Diğer 102 test 5 koşunun hepsinde geçti, flaky olmadı. Q-01 eşzamanlılık testleri 8 koşu × 5 = 40'ar tekrar (tekli istek testi 400 eşzamanlı istek, karışık miktar testi 320; limit aşımı 0); iki deterministik kilit testi 8'er koşu.

### Kararlar
- **Limit `NULL` iken de kota satırı tutulur (varsayım).** `DatabaseDesign.md` §3.13 "limit `NULL` ise satır yazılmaz" der; ancak Admin API limiti yayındaki kampanyada ekleyip kaldırabilir (`ApiSpecification.md` §5.3). Satır tutulmasaydı sonradan konan limit mevcut rezervasyonları saymaz, bunların serbest bırakılması satır bulamaz veya başka miktarı düşerdi; kural 3 gereği T3/T5/T7 geri alınır ve rezervasyon stoğu tutarak takılı kalırdı (kural gevşetilseydi limit aşılabilirdi). Limitsiz üründe upsert koşulsuzdur. Böylece invariant 6 bütün müşteriler için kesin eşitliktir ve kota azaltması her zaman `1` satır etkilemek zorundadır. `DatabaseDesign.md` §3.13'e yazıldı; Database Architect onayına sunulur.
- **Limit düşürülürse (varsayım):** Mevcut rezervasyonlar ve satın alımlar kalır; `held + q > limit` olduğu sürece yeni rezervasyon reddedilir. Limit kaldırılırsa satır tutulmaya devam eder.
- **Hata sırası:** `CUSTOMER_LIMIT_EXCEEDED`, `PRODUCT_NOT_IN_CAMPAIGN`'den sonra ve `INSUFFICIENT_STOCK`'tan önce gelir (kota satırı inventory'den önce kilitlenir). `ApiSpecification.md` §4.5 tablosuna 5. sıra olarak eklendi.
- **Özellik bayrağı yalnızca Admin girişini denetler:** `customer-limit.enabled = false` iken de T1 saklanmış limitleri uygular. Varsayılan `true`.
- **Limit T1'de kilitsiz okunur** (kampanya koşuluyla aynı sorgu); T1 sırasında değişen limit o isteğe eski değerle uygulanabilir. Kampanya bitişindeki sınır toleransıyla aynıdır.
- **Modül:** Kota `campaign` modülündedir (Architecture §4: "müşteri limiti"); `reservation` modülü yalnızca `CustomerCampaignQuotas` application servisini çağırır.
- **Index:** `product_id` ve `customer_id` FK'leri için index eklenmedi (ürün ve kullanıcı satırları silinmez); DB-011'de değerlendirilecek.

### Sınırlar
- Q-06'nın HTTP katmanı ayrı bir Spring context'i (özellik kapalı) gerektirdiği için IT olarak yazılmadı; use case (`CampaignOfferAdministrationTest`) ve domain (`CampaignOfferTest`) seviyesinde doğrulandı. `InvalidRequestException` → `400 VALIDATION_FAILED` eşlemesi Q-05 API testiyle aynıdır.
- Mutabakat yolundaki T5/T7 (PAY-003) aynı `ReservationTransitions.releaseAfterPayment`'ı kullanır; limitli ürünle ayrı bir mutabakat testi yazılmadı. Kota iadesi bu yolda mevcut `Reconciliation*IT` testleriyle dolaylı doğrulanır: fixture kotayı tutar, T5/T7 kotayı düşürür ve `assertAllStateInvariants` invariant 6'yı kontrol eder.
- `TestingStrategy.md` §10'daki yüksek tekrar sayıları ve TEST-004/TEST-005 paketleri sonraki görevdedir.

---

## 2026-12-22 — Birikmiş commit'lerin push'u ve paket (GHCR) doğrulaması

### Görevler
- Biriken 14 görev snapshot'ı (CAT-001 … CAM-003) görev başına bir imzalı commit olarak `main`'e gönderildi
  - Yapılan: `edebea6..425b87c`; proje sahibi isteğiyle commit tarihleri 23.12.2026 00:00 sonrası olarak yeniden imzalandı (içerik aynı, `--force-with-lease`); README rozetleri ve Paketler bölümü (tek paket, frontend paketi planlı) güncellendi; docs commit'i aynı push'a eklendi.
  - Doğrulama: `./mvnw -q verify` 703 integration + 257 unit test, 0 hata; çalışma ağacı ile `HEAD` farkı 0.
- GHCR paketi (`publish-package`) analizi
  - Yapılan: Dockerfile, compose ve `application.yaml` ortam değişkenleri güncel kodla uyumlu bulundu; imaj yerelde derlenip `docker compose --profile app` ile çalıştırıldı.
  - Doğrulama: Flyway V1–V16 uygulandı, uygulama 7 sn'de açıldı, `/actuator/health/liveness` `UP`. README'deki eski durum anlatımı (Phase 1, iş API'si yok, V10'a kadar migration) güncellendi.

### Kararlar
- Günlük 3 commit/push kuralı proje sahibinin açık talebiyle bu toplu push için es geçildi (22.12.2026).

### Sınırlar
- GHCR'daki yayınlanmış imaj, workflow bu push ile tamamlanana kadar eski sürümdür; sonucu GitHub Actions'ta izlenmelidir.

## 2026-12-23 — TEST-004 ve TEST-005 (Idempotency, durum geçişi ve Outbox test paketleri)

### Görevler
- `TEST-004` — Status: TODO → DONE
  - Yapılan: I-01 – I-15 ve L-01 – L-11 için kapsam matrisi çıkarıldı; hepsi RES-001..004, ORD-001/002, PAY-001..004 ve OUT-001..005 testleriyle zaten karşılanıyordu, mükerrer test yazılmadı. L-07 tekrar sayısı 20'den 50'ye çıkarıldı (`OrderLockWaitIT`). Eşleme tablosu `TestingStrategy.md` §3.3 ve §3.4'e eklendi.
  - Doğrulama: `OrderLockWaitIT` hedefli koşu 53 test (L-07 x50 + 3), 0 hata.
- `TEST-005` — Status: TODO → DONE
  - Yapılan: O-01 – O-12, O-14, O-17 için kapsam matrisi çıkarıldı; hepsi mevcut testlerle gerçek PostgreSQL'de karşılanıyor. Eşleme tablosu `TestingStrategy.md` §3.5'e eklendi. Yeni test yazılmadı.
- Doğrulama: `./mvnw -q verify` çıkış 0; 733 integration (failsafe) + 257 unit (surefire) test, 0 hata, 0 atlama.

### Kararlar
- Kapsam zaten tam olduğu için yalnızca L-07 tekrarı artırıldı; var olan testler zayıflatılmadı veya silinmedi. Production kodunda değişiklik yok.

### Sınırlar
- Eşleme, kimlik başına en az bir gerçek testi gösterir; L-01 satır × durum kapsamı birden fazla sınıfa yayılmıştır (tabloda listelendi). Kalıcı flaky taraması (CI'da yinelenen tam koşu) yapılmadı.

## 2026-12-23 — Phase 3G, 1. aşama: INV-001, INV-003, OPS-001 (stok görünümü, Admin stok düzeltme, Admin listeleri)

### Görevler
- `INV-001` — Status: TODO → DONE
  - Yapılan: `GET /api/v1/admin/inventory`; `available = on_hand - reserved`; ürün SKU/ad/durum etiketleri catalog modülünün `ProductCatalog.labels` arayüzünden; filtre `productId`, sıralama `updatedAt`/`onHand`/`reserved`/`available`.
- `INV-003` — Status: TODO → DONE
  - Yapılan: `POST /api/v1/admin/inventory/{productId}/adjustments`; `IdempotentCommandExecutor` (yeni kapsam `ADJUST_INVENTORY`) içinde koşullu atomik UPDATE (`on_hand + delta >= reserved`, `RETURNING`), `InventoryAdjusted` olayı ve `INVENTORY_ADJUSTED` audit kaydı tek transaction'da. Çakışma `409 INVENTORY_ADJUSTMENT_CONFLICT`, bilinmeyen ürün `404 PRODUCT_NOT_FOUND`; ikisi de hiçbir şey yazmaz.
  - Doğrulama: `AdminInventoryIT` (43 test), `InventoryAdjustmentConcurrencyIT` (yarış testi `@RepeatedTest(5)` + iki deterministik EPQ bekleme testi; hedefli koşuda 41 düzeltme denemesinin 33'ü başarılı, 8'i `409`, invariant'lar her koşuda sağlandı), `AdjustmentRequestTest`.
- `OPS-001` — Status: TODO → DONE
  - Yapılan: `GET /api/v1/admin/{reservations,orders,payments,events}` (+ stok listesi); ortak `shared.query` paketi (allowlist parametreler, offset sayfalama, sabit SQL parçaları); listeler kendi modüllerinde.
  - Doğrulama: `AdminListsIT` (hedefli koşuda 47 test, olay listesi eklendikten sonra `SecurityIT` ve `OutboxReplayIT` ile birlikte 79 test), `ListParametersTest`, `SqlConditionsTest`.
- Doğrulama: `./mvnw -q verify` çıkış 0; 841 integration (failsafe) + 305 unit (surefire) test, 0 hata, 0 atlama (başlangıç: 733 + 257).

### Kararlar
- Belgede açık kalan noktalar varsayımla kapatıldı ve `ApiSpecification.md` §5.5'e yazıldı: liste gövdeleri, filtre adları (`status`, entity ID'leri, `createdFrom` dahil / `createdTo` hariç), sıralama alanları (varsayılan `createdAt,desc`, stokta `updatedAt,desc`; eşitlikte birincil anahtar), bilinmeyen query parametresinin de `400` alması, düzeltme yanıtının `200` (yeni kaynak yok, `Location` yok) ve gövdesi, `delta` 0 olmayan 32 bit tamsayı, `reason` boşlukları atılmış 1–500 karakter, kanonik idempotency içeriği `{productId, delta, reason}`.
- Admin listeleri Operations modülünde değil, okudukları tabloların modülündedir (modül sınırı, `ProjectRules.md` §2); kural `Architecture.md` §4'e not edildi.
- Sayfa ve toplam aynı salt okunur REPEATABLE READ snapshot'ından okunur (ADR-011 Ek'in uygulaması; `Architecture.md` §9.2).
- `GET /admin/events`, `ApiSpecification.md` §5.4 onu OPS-001'e bağladığı için bu görevde eklendi.
- Olay ve audit insert'leri global kilit sırasını izler (`outbox_events` → `audit_logs`); `Architecture.md` §8'deki satır yalnızca insert'leri listeler.
- Migration eklenmedi; admin sorguları için index kararı DB-011'e bırakıldı (`DatabaseDesign.md` §4).

### Sınırlar
- `GET /admin/payments?overdue=true` ve `POST /admin/payments/{id}/reconcile` OPS-005'tedir; o zamana kadar `overdue` bilinmeyen parametre olarak `400` alır.
- Rezervasyon satırında `orderId`, sipariş satırında `paymentStatus` yoktur (N+1 önlemek için); ilgili listeler ID filtresiyle sorgulanır. Stok listesi ürün adına göre sıralanamaz.
- Tek ürün stok görünümü (`GET /admin/inventory/{productId}`) belgede tanımlı olmadığı için eklenmedi.
- Admin liste sorgularının planları ölçülmedi (DB-011).

## 2026-12-23 — Phase 3G, 2. aşama: OPS-002, OPS-005 (metrikler, overdue ödeme operasyonları)

### Görevler
- `OPS-002` — Status: TODO → DONE
  - Yapılan: `/actuator/metrics` açıldı; `/actuator` altında `health` dışındaki her yol `ADMIN` oturumu ister, `health` herkese açık ve detaysız. §13 sayaçları başlangıçta `0` ile kaydedilir; `flashforge_http_service_busy_total` ve `flashforge_reservation_expired_total` eklendi. DB'den okunan gauge'lar için `shared.metrics` (`CachedGauge`, `DatabaseGauges`, `GaugeRefreshWorker`; worker scheduler'da 15 sn) ve `OutboxGauges` (`flashforge_outbox_oldest_pending_age_seconds`).
  - Doğrulama: `OperationalMetricsIT` (anonim `401`, `CUSTOMER` `403`, Admin tüm §13 metriklerini okur, açılmamış endpoint'ler Admin'e `404`, health detaysız, outbox yaşı gauge'u ve expired sayacı endpoint üzerinden), `GaugeRefreshWorkerTest`, `DatabasePolicyIT` (D-04, D-07: service busy +1), `ReservationExpiryIT` (L-02: expired +1), `SecurityIT`, `ApplicationStartupIT`, `ScheduledWorkersIT`. Dead letter, stale recovered ve transient retry sayaçlarının hareketi mevcut `OutboxRetryIT`, `PaymentInitiationIT`, `StalePendingRecoveryIT`, `DatabasePolicyIT` testleriyle zaten doğrulanıyordu.
- `OPS-005` — Status: TODO → DONE
  - Yapılan: `GET /admin/payments?overdue=true`; `POST /admin/payments/{paymentAttemptId}/reconcile` (`ManualReconciliation`: tek kayıt claim + audit aynı transaction'da, sonra worker'ın `PaymentReconciler.reconcile` yolu); `PaymentGauges` (overdue sayısı ve en eski overdue yaşı); alarm kuralları `Architecture.md` §13'te PromQL tablosu.
  - Doğrulama: `ManualReconciliationIT` (R-11 void + audit, R-12 lease başkasında / `SUCCEEDED` ve `PENDING` / kayıt yok, R-13 `CUSTOMER`, anonim, CSRF yok, R-14 `NOT_FOUND` → aynı ID ile `authorize`, `FAILED`, `ALREADY_SUCCEEDED`, `STILL_UNKNOWN` + `nextReconcileAt`, süresi dolmuş worker lease'inin devralınması ve eski sahibin `LEASE_LOST`'u; worker ile yarış ×20 ve iki Admin yarışı ×5: her tekrarda tek sahip, simülatörde tek `authorize`, tek `PaymentSucceeded`, stok bir kez), `OverduePaymentsIT` (filtre, birleşik filtreler, DB saatine göre sınır, gauge'lar), `AdminListsIT`.
- Doğrulama: `./mvnw -q verify` çıkış 0; 902 integration (failsafe) + 309 unit (surefire) test, 0 hata, 0 atlama (başlangıç: 841 + 305).

### Kararlar
- **Metrik erişimi:** Ayrı management portu veya Prometheus endpoint'i yerine mevcut security chain'de `ADMIN`'e bağlı `/actuator/metrics`. Yeni bağımlılık yok; Prometheus (DEFERRED) ve oturumsuz scrape kimlik doğrulaması OPS-003'te kullanıcı onayıyla.
- **Gauge yenileme:** DB'den okunan gauge'lar bellekte tutulur ve worker havuzunda 15 sn'de bir yenilenir; metrik isteği hiçbir zaman sorgu çalıştırmaz, HTTP havuzundan bağlantı almaz.
- **Tanımlar (varsayım):** overdue en eski yaşı = deadline'dan beri geçen süre; outbox en eski bekleyen yaşı = vadesi gelmiş en eski `PENDING`/`RETRY_SCHEDULED` olayın `next_attempt_at`'ten beri beklemesi.
- `flashforge_inventory_reserved{product}` sınırsız kardinalite nedeniyle eklenmedi.
- OPS-005 kodu `payment` modülündedir (tabloyu yazan modül); `Architecture.md` §4'teki "operations'a eklenecektir" notu bu kararla güncellendi.
- `overdue` tek değer alır (`true`); `overdue=false` sessizce "filtre yok" anlamına gelmesin diye `400`'dür. Liste, sayfa ve toplamın aynı kayıtları overdue sayması için snapshot başında okunan tek bir DB saati anıyla karşılaştırır.
- Manuel tetiklemede `LEASE_LOST` → `409 RECONCILIATION_IN_PROGRESS`; sonuç yazılamazsa (`NOT_RECORDED`) `STILL_UNKNOWN`. Audit `entity_type = PAYMENT_ATTEMPT`.
- Anonim istemci artık açılmamış actuator endpoint'leri için `404` yerine `401` alır (deny-by-default); SEC-002'nin "actuator'da yalnızca health erişilebilir" kriteri herkese açık endpoint'ler için geçerliliğini korur.

### Sınırlar
- Prometheus formatı, dashboard'lar ve alarm kural dosyası OPS-003'tedir; alarm eşikleri PROPOSED.
- `GET /admin/operations/summary` OPS-005 kabul kriterlerinde olmadığı için eklenmedi.
- Manuel tetiklemenin `NOT_RECORDED` dalı (sonuç ve R1 yazımının ikisi de başarısız) testle tetiklenmedi.
- `ScheduledWorkersIT` gauge yenileme zamanlamasının yalnızca başladığını doğrular; değerlerin zamanlamayla değiştiği, diğer worker'lar aynı anda veriyi değiştirdiği için orada test edilmedi (değerler `OperationalMetricsIT` ve `OverduePaymentsIT`'te elle tetiklenen turlarla doğrulandı).

## 2026-12-24 — Phase 3G, 3. aşama: DB-011 (kritik sorgu planları)

### Görevler
- `DB-011` — Status: TODO → DONE
  - Yapılan: Repository kodundaki SQL'ler (expiry taraması ve T3 kapısı, mutabakat claim'i, stale PENDING taraması, outbox claim'i, idempotency cleanup, overdue / outbox en eski vade / gönderilmemiş attempt gauge'ları, kota upsert ve release, admin liste varsayılan sıralamaları ve sayımları, `campaign_products.product_id` sorgusu) geçici bir `postgres:18.7` container'ında, `V2`–`V16` uygulanmış ve ~1,7 M satırla doldurulmuş (çoğu kayıt terminal, azı vadesi gelmiş) veritabanında `EXPLAIN (ANALYZE, BUFFERS)` ile ölçüldü. Sonuç tablosu, veri hacmi ve kararlar `DatabaseDesign.md` §4.1'de.
  - `V17__add_outbox_claimable_index.sql`: `ix_outbox_events_claimable` (`outbox_events(next_attempt_at) WHERE status IN ('PENDING','RETRY_SCHEDULED','PROCESSING')`). `OutboxEventRepository.claimNext` SQL'ine sonucu değiştirmeyen `status IN ('PENDING','RETRY_SCHEDULED','PROCESSING') AND` öncülü eklendi.
  - Doğrulama: `CriticalQueryPlanIT` (10 test; tabloları 20.000–50.000 satırla doldurur, `ANALYZE` çalıştırır, repository SQL'ini aynı parametre bağlamasıyla `EXPLAIN (FORMAT JSON)` ile okur; index adını, sıralı claim'lerde `Sort` olmadığını ve büyük tabloda `Seq Scan` olmadığını doğrular), `OutboxSchemaIT` (yeni index), `ApplicationStartupIT` (`V17`), mevcut outbox testleri (`OutboxDispatcherIT`, `OutboxDispatcherConcurrencyIT`, `OutboxRetryIT`, `OutboxReplayIT`, `OutboxWriterIT`).

### Kararlar
- **Outbox claim'i:** İki partial index'e bölünmüş OR koşulu yüzünden plan `BitmapOr` + bütün vadesi gelmiş olayların sıralanmasıydı (1.256 olayda 2,7 ms; 100.000 olay birikiminde 81 ms, sort diske taştı). Tek başına yeni index yetmedi: planner OR'dan index öncülünü çıkaramıyor; SQL'deki açık öncülle plan sıralı `Index Scan`'e döndü (0,38 ms; birikimde 0,16 ms). Bedel: hiç vadesi gelmiş olay yokken claim bütün claimable girişleri okur (1.550 girişte 3,0 ms, önce 1,2 ms).
- `ix_outbox_events_due` gauge için kalır; `ix_outbox_events_leased` yeni planda kullanılmıyor, üretimde `idx_scan` ile kullanılmadığı görülmeden kaldırılmaz.
- **`statement_timestamp()`:** STABLE (`provolatile = 's'`); bütün taramalarda karşılaştırma `Index Cond`'dur. `clock_timestamp()` ile aynı tarama koşulu `Filter`'a düşürür.
- **Prepared statement:** `status` parametreli sorguların generic planı partial index'i kullanamaz (`Seq Scan`); `plan_cache_mode = auto` ile ölçülen dört sorguda `generic_plans = 0` kaldı. `force_generic_plan` kullanılmamalıdır (`DatabaseDesign.md` §4.1).
- **Diğer kritik sorgular:** Mevcut index'leri amaçlandığı gibi kullanıyor; index eklenmedi. Cleanup'ın dış `DELETE` tarafı maliyete göre küçük tabloda tarama, büyük tabloda PK üzerinden `Nested Loop` seçer.
- **Admin liste sıralamaları:** Index eklenmedi. Varsayılan sayfalar büyük tablolarda `Seq Scan` + `top-N heapsort` (rezervasyon 129 ms, olaylar 131 ms); aynı istekteki `count(*)` index'ten bağımsız olarak tabloyu tarar ve her durum geçişi HOT olmayan update olduğundan her tam index her geçişte yazılır. Yeniden değerlendirme koşulu: outbox saklama kararı veya ölçülmüş bir yanıt süresi hedefi.
- **Index'siz FK'ler:** `customer_campaign_quotas.product_id`/`.customer_id`, `campaign_products.product_id`, `idempotency_records.principal_id`, `audit_logs.actor_user_id` için index eklenmedi: üst satırlar hiç silinmez (kodda bu tablolara `DELETE` yok), bu kolonlarla okuyan tek sorgu 1.000 satırlık `campaign_products`'ta 0,5 ms.
- **Rollout:** `V17` Flyway transaction'ında düz `CREATE INDEX`'tir (500.000 satırda ~0,1 s yazma kilidi). Büyük production tablosunda `executeInTransaction=false` ile ayrı migration'da `CREATE INDEX CONCURRENTLY` kullanılmalıdır. Geri alma `DROP INDEX` ile veri kaybı olmadan yapılır.

### Sınırlar
- Ölçümler varsayılan PostgreSQL ayarlarıyla, tek oturumda yapıldı; eşzamanlı claim yükü altındaki gecikme ölçülmedi.
- `CriticalQueryPlanIT` repository SQL'inin kopyasını kullanır; repository'deki bir SQL değişikliği teste elle taşınmalıdır.
- `Architecture.md` §6.8'deki claim örneği yeni öncülü ve `event_type` filtresini göstermiyor; güncellenmesi Software Architect'e bırakıldı.

## 2026-12-24 — Storefront okuma API'leri ve OpenAPI: CAT-002, CAM-004, BE-004

### Görevler
- `CAT-002` — Status: TODO → DONE
  - Yapılan: `GET /api/v1/products` ve `GET /api/v1/products/{productId}` (`catalog.api.ProductController`, `catalog.application.ProductQueries`, `catalog.infrastructure.ProductListRepository`). Yalnızca `ACTIVE` ürünler; liste §6 sayfalaması (`size` ≤ 100), `sort` allowlist'i (`name` varsayılan, `unitPrice`, `createdAt`), `q` metin filtresi; sayfa + toplam salt okunur REPEATABLE READ snapshot'ında iki sorgu. `ListParameters.text` eklendi.
  - Doğrulama: `StorefrontProductIT` (25 test: aktif/pasif/arşiv görünürlüğü, pasifleştirme ve yeniden aktifleştirme, sayfalama, 100'lük sayfa ve `size=101`, sıralama, `q` ve joker kaçışı, allowlist `400`, detay alanları, pasif/arşiv/bilinmeyen `404`, UUID olmayan ID `400`, oturumlu müşteri), `ListParametersTest`.
- `CAM-004` — Status: TODO → DONE
  - Yapılan: `GET /api/v1/campaigns/active` ve `GET /api/v1/campaigns/{campaignId}` (`campaign.api.CampaignController`, `campaign.application.StorefrontCampaignQueries`, `campaign.infrastructure.StorefrontCampaignRepository`). Etkin durum kuralı `EffectiveStatus.of`'a taşındı (`Campaign.effectiveStatus` onu çağırır; davranış aynı). Ürün bilgisi catalog modülünün yeni `ProductCatalog.visibleListings` arayüzünden.
  - Doğrulama: `StorefrontCampaignIT` (19 test: C-05 anonim/müşteri/Admin için `404 CAMPAIGN_NOT_FOUND`, aktif liste yalnızca yayında ve aralıkta olanlar, `unitPrice`/`salePrice` ayrı string, pasif ürün teklifinin gizlenmesi, sayfalama/sıralama/allowlist, detayda `SCHEDULED`/`ACTIVE`/`ENDED`, bitmiş kampanyanın teklifleri, DB saatinde başlama ve bitiş (Awaitility), Admin publish/end akışının storefront'a yansıması), `CampaignTest`, `AdminCampaignIT`.
- `BE-004` — Status: TODO → DONE
  - Yapılan: springdoc-openapi 3.3.1 (`ProjectTechnology.md` §3, §5). `shared.openapi`: `OpenApiConfiguration`, `AccessDocumentation` (erişim kuralı gerçek security chain'e sorulur), `HandlerDocumentation` (`operationId`, liste parametreleri, hata kodları, `201` + `Location`, `Idempotency-Key`), `ProblemResponses`, `@ApiErrors`, `@ApiCreated`, `@ListQuery`. Controller'lara bu notasyonlar, istek DTO'larına `@Schema` doğrulama kuralları eklendi; aynı adlı iç DTO'lara ayrı şema adı verildi (`ReservationItem`, `OrderItem`, `StorefrontCampaignOffer`).
  - Doğrulama: `OpenApiDocumentIT` (15 test; `RequestMappingHandlerMapping` ile iki yönlü endpoint karşılaştırması dahil), `ProductionApiDocsIT` (5 test, `prod` profilinde `404`), `OpenApiConfigurationTest`.
- `SecurityIT.catalogReadsNeedNoSession` güncellendi: endpoint'ler yokken anonim isteğin `401` değil `404 RESOURCE_NOT_FOUND` aldığını doğruluyordu; artık var oldukları için anonim liste `200`, bilinmeyen ürün/kampanya `404 PRODUCT_NOT_FOUND` / `CAMPAIGN_NOT_FOUND` (hâlâ `401` değil) doğrulanıyor.
- Tam doğrulama: `./mvnw clean verify` — 313 unit + 976 integration testi, 0 hata, 0 atlanan (başlangıç: 309 + 912); `SecurityIT` düzeltmesinden önceki koşuda 1 hata (aşağıda).

### Kararlar
- **Storefront görünürlüğü:** Müşteri yalnızca `ACTIVE` ürünü görür; pasif/arşiv ürün listede yoktur, detayı ve kampanya teklifi `404`/gizlidir (rezerve edilemedikleri için, `Architecture.md` §6.11). Bitmiş kampanya detayı `200` + `ENDED` ile tekliflerini gösterir; rezervasyon kurallarında değişiklik yok.
- **Aktif kampanya listesi sayfalıdır** (§1 "liste endpoint'leri sayfalama kullanır"); varsayılan sıra `endsAt,asc`. Aktiflik, snapshot başında bir kez okunan DB saatiyle karşılaştırılır (OPS-005 overdue listesiyle aynı yöntem; ADR-009).
- **Modül sınırı:** Storefront okumaları tablonun sahibi modüldedir (catalog, campaign); campaign ürün bilgisini yalnızca `ProductCatalog` üzerinden alır. Bir sayfa için kampanya + teklif + ürün = üç sorgu (N+1 yok).
- **OpenAPI güvenlik sınırı:** Varsayılan ve `prod` yapılandırmasında kapalı (`404`); yalnızca `api-docs` (yerel) ve `test` profilleri açar; `prod` ile birlikte açılırsa uygulama başlamaz. ADMIN'e bağlamak yerine bu seçildi: Swagger UI'ı açmak için önce giriş gerektirmez ve production'da yüzey hiç oluşmaz. Actuator kuralları değişmedi.
- **Drift'e karşı:** Erişim kuralları `WebInvocationPrivilegeEvaluator` ile security chain'den, `sort` izinli değerleri `ListDefinition`'dan okunur; elle yazılmış ikinci şema yoktur.

### Sınırlar
- `api-docs` profiliyle uygulama yerelde ayrıca başlatılmadı; aynı springdoc ayarları `test` profilinde `OpenApiDocumentIT` ve Swagger UI testiyle doğrulandı (fark: Swagger UI'ın CSRF ayarı).
- Yanıt DTO'larında hangi alanların `null` olabileceği şemada işaretlenmedi; `ApiSpecification.md`'deki açıklamalar geçerli.
- `q` araması index'siz `ILIKE`'tır; katalog büyürse ölçülüp `pg_trgm` değerlendirilir.
- `Location` header'ı `POST /admin/campaigns` için `/api/v1/admin/campaigns/{id}` gösterir; bu yol için `GET` endpoint'i yoktur (CAM-001'den beri, bu görevlerde değiştirilmedi).

---

## 2026-12-24 — ENV-005 ve ENV-006: Git akışı ve bağımsız test CI'ı

### Görevler
- `ENV-006` — Status: TODO → IN_PROGRESS (backend kısmı tamam)
  - Yapılan: `.github/workflows/ci.yml` — her `push`, `pull_request` ve elle tetiklemede tek job `./mvnw -B clean verify`. `permissions: contents: read`, secret yok; `actions/checkout` v7.0.1, `actions/setup-java` v6.3.0, `actions/upload-artifact` v7.0.2 commit SHA'larına sabit; Maven cache; Surefire/Failsafe toplamları çalışma özetine, raporlar 14 günlük artifact'e. `publish-package.yml` değişmedi.
  - Doğrulama: commit `755f100`, Actions run 51627987859 `success`; CI loglarında `Container postgres:18.7 started`, `Tests run: 912, Failures: 0, Errors: 0, Skipped: 0`.
- `ENV-005` — Status: TODO → DONE
  - Yapılan: `ProjectRules.md` §8, `TestingStrategy.md` §9 ve ProjectToDoList tutarlılığı denetlendi; değişiklik gerekmedi.
  - Doğrulama: `main` üzerindeki tüm commit'ler imzalı (`%G?` = `G`).

### Kararlar
- ENV-006'nın frontend typecheck/build maddesi ENV-003'e kadar açık kalır; görev kısmi olduğu için `DONE` yapılmadı.
- Force push istisnaları (kayıt için): 22.12.2026 birikmiş commit'lerin tarihi 23.12.2026'ya çekildi; 23.12.2026 ayrı bir docs commit'i geçmişten kaldırıldı; 24.12.2026 24.12 tarihli imzasız üç commit aynı içerik ve tarihle imzalandı (`058c636`, `bdd98d1`, `4a36b19`). Üçü de proje sahibinin açık isteğiyle ve `--force-with-lease` ile yapıldı. Bundan sonra force push ve geçmiş yeniden yazma yapılmaz (24.12.2026 talimatı).
- Günlük 3 commit sınırı proje sahibi tarafından kaldırıldı (24.12.2026); her tamamlanan mantıksal görev ayrı imzalı commit olarak push edilir.

### Sınırlar
- ENV-001 açık: `infrastructure/` (OPS-003) ve `tests/` (TEST-008) gerçek içerikle eklenecek; `frontend/` ENV-003 ile gelir. Boş klasör açılmadı.

---

## 2026-12-24 — OPS-003 ve OPS-004: Prometheus/Grafana ve OpenTelemetry tracing

### Görevler
- `OPS-003` — Status: TODO → DONE (proje sahibinin onayıyla; Prometheus ve Grafana DEFERRED → ACCEPTED)
  - Yapılan: `micrometer-registry-prometheus`. Ayrı scrape dinleyicisi (`shared.observability.MetricsScrapeListener`, varsayılan `127.0.0.1:8081`) yalnızca `GET /actuator/prometheus` yanıtlar ve kendi security chain'ine sahiptir; ana porttaki actuator kuralları değişmedi. Observation timer'ları: rezervasyon, sipariş, stok ayırma, expiry birimi, outbox olayı, mutabakat; expiry turları için sayaç; `http.server.requests` için sabit gecikme kovaları. `infrastructure/observability/` altında Prometheus yapılandırması ve alarm kuralları, Grafana provisioning ve dashboard JSON'u. Compose `observability` profili, `.env.example`'a Grafana değişkenleri.
  - Doğrulama: `docker compose --profile app --profile observability up -d --build --wait`; Prometheus hedefi `up`, PromQL ile üç havuz ve iş metrikleri; Grafana veri kaynakları sağlıklı, 21 panel sorgusu `200`; varsayılan `docker compose up` yalnızca PostgreSQL. `MetricsScrapeIT`.
- `OPS-004` — Status: TODO → DONE (OpenTelemetry DEFERRED → ACCEPTED)
  - Yapılan: `spring-boot-starter-opentelemetry` (`micrometer-registry-otlp` dışlandı), W3C propagation, iş span'leri, worker birimi başına yeni trace, `none_due` span'lerinin export edilmemesi, log desenine `[traceId,spanId]`, `FLASHFORGE_TRACING_*` ayarları, Compose'ta Tempo.
  - Doğrulama: Tempo'da gönderilen `traceparent` ile istek trace'i ve kök worker trace'leri; Tempo durdurulunca uygulama çalışmaya devam etti. `TracingIT`. `./mvnw -q clean verify`: 993 integration + 313 unit test, 0 hata (başlangıç: 976 + 313).

### Kararlar
- **Scrape güvenliği (ADR-013):** Boot'un `management.server.port`'u bütün actuator'ı taşıyıp ana porttaki herkese açık health'i ve Admin'in `/actuator/metrics` erişimini kaldıracağı için kullanılmadı. Kimlik doğrulamalı scrape, sır dağıtımı gerektirdiği için seçilmedi. Seçilen: soket portuna göre eşlenen ikinci connector; kontrol ağ seviyesinde (loopback varsayılanı, Compose'ta yayınlanmaz).
- **Tek enstrümantasyon sistemi:** Micrometer Observation hem metrik hem span üretir; OpenTelemetry agent yok. JDBC span'leri eklenmedi (Boot BOM'da yönetilen modül yok).
- **Correlation ID iş kimliği olarak kaldı:** Span özniteliği `flashforge.correlation_id`; baggage olarak yayılmaz. Worker trace'leri istek trace'ine correlation ID ile bağlanır.
- **Tempo 2.10.11:** Tempo 3.x yerine 2.x bakım serisi seçildi; yerel tek-binary yapılandırması belgelidir. Grafana ile doğal entegre olduğu için Jaeger yerine Tempo seçildi.
- **Grafana parolası:** `${...:?}` Compose'ta profilden bağımsız uygulandığı için varsayılan `docker compose up`'ı bozuyordu; kontrol Grafana'nın entrypoint'ine taşındı.

### Sınırlar
- Production'da scrape portunun ağ kuralı ve sampling oranı dağıtımı yapanın sorumluluğundadır. Alertmanager kurulmadı; alarm eşikleri hâlâ PROPOSED.
- Yalnızca `--profile app` ile çalışırken trace export'u her batch'te log'a hata yazar (`FLASHFORGE_TRACING_EXPORT_ENABLED=false` ile kapatılır).
- Gerçek ortamda mutabakat span'i üretilmedi (`UNKNOWN` ödeme oluşmadı); `ReconciliationIT` ve birim testleri kapsıyor.
- **Açık iş:** Doğrulama mevcut `flashforge-postgres-data` volume'üne demo profiliyle yazdı: iki demo hesabı (parolaları geçici, bilinmiyor), bir ürün, bir kampanya, iki rezervasyon, bir sipariş ve ilgili olay/audit/idempotency satırları (hepsi 24.12.2026 18:26–18:29 UTC). Temizlik komutu auto mode tarafından engellendi; proje sahibinin onayı bekleniyor. Temizlenmezse `demo` profili bu hesapları olduğu gibi bırakır (`ON CONFLICT DO NOTHING`) ve `.env`'deki demo parolalarıyla giriş yapılamaz.

---

## 2026-12-25 — TEST-008: k6 benchmark senaryoları ve ilk performans baseline'ı

### Görevler
- `TEST-008` — Status: TODO → DONE
  - Yapılan: `tests/performance/` — `compose.perf.yaml` (ayrı Compose projesi `flashforge-perf`: kendi `postgres:18.7` container'ı ve volume'u, uygulama imajı depo `Dockerfile`'ından, portlar yalnızca `127.0.0.1:18080`, scrape dinleyicisi yalnızca perf ağında), `k6/flashforge.js` (baseline, ramp-up, spike, sustained ve warm-up; rezervasyon sonuçlarının sınıflandırılması, `503` sonrası aynı anahtarla retry, %5 replay kontrolü, saniyede 4 havuz örneği, sayaç farkları), `run.sh` (yığını kurar, her koşu için rastgele parolalarla 3.000 müşteri + Admin seed eder, warm-up, senaryo, `pg_stat_database` farkı, `pg_stat_activity` ve `docker stats` örnekleri, invariant kontrolü, `down -v`), `sql/` (seed, invariant'lar, rapor), README. Sonuçlar `tests/performance/results/` (git dışında). `.github/workflows/benchmark.yml`: yalnızca `workflow_dispatch`, secret yok. Rapor: `documents/PerformanceBaseline.md`; README, `documents/README.md` ve `TestingStrategy.md` §7'ye bağlantı.
  - Doğrulama (gerçek koşular, commit `b1133f1` imajı): baseline `20261224-221954` (10 it/sn × 2 dk; 41 istek/sn, rezervasyon p50/p95/p99 19/31/38 ms), ramp-up `20261225-104024` (25 → 400 it/sn; en yüksek ~577 istek/sn ve ~132 rezervasyon/sn, 100 it/sn'de rezervasyon p95 537 ms, 200 it/sn'de 2,7 sn; 20.301 iterasyon başlatılamadı), spike `20261225-110715` (2.000 farklı müşteri aynı anda, 500 stok: 500 `201`, 1.500 `INSUFFICIENT_STOCK`, burst 6,8 sn, rezervasyon p50 6,1 sn), sustained `20261225-111023` (50 it/sn × 5 dk, TTL 1 dk; 204 istek/sn, rezervasyon p95 48 ms, 9.058 expiry). Dört senaryoda `503` 0, havuz timeout 0, transient retry 0, deadlock 0, beklenmeyen durum kodu 0, replay uyuşmazlığı 0, uygulama logunda `ERROR`/`WARN` yok. Her koşudan sonra overselling, invariant 5 ve 6, müşteri limiti, idempotency (rezervasyon başına tek kayıt), outbox (rezervasyon/expiry başına tek olay) ve k6 `201` sayısı = DB kontrolleri geçti. `run.sh` shellcheck ve `benchmark.yml` actionlint temiz.

### Kararlar
- Sayısal hedef yok (PL-005 `TODO`); sonuçlar baseline olarak kaydedildi, k6 eşikleri yalnızca sözleşme kontrolüdür (beklenmeyen durum kodu, replay uyuşmazlığı, giriş hatası).
- Her senaryo boş bir perf veritabanıyla başlar ve 30 sn'lik ayrı bir warm-up kampanyasından sonra ölçülür; geliştirme yığını ve `.env` kullanılmaz.
- Hesaplar SQL ile seed edildi (pgcrypto yalnızca bcrypt hash'i için kurulup kaldırılır); ürün, stok, kampanya ve teklifler gerçek Admin API'siyle oluşturulur.
- Sustained'da rezervasyon TTL'i 1 dk'ya indirildi (yalnızca perf yığınında, ortam değişkeniyle) ki expiry worker'ı yük altında çalışsın. Sustained hızı (50 it/sn), ramp-up'ta gecikmenin düz kaldığı son basamaktır.
- Örnekler arasında 15 sn'den büyük boşluk koşuyu geçersiz sayar. İlk spike denemesinde (10:57) Docker VM'i ~6 dk durdu (boşluk 368 sn); o koşu atılıp tekrarlandı. 24.12.2026 akşamı ramp-up koşusu makine kapandığı için başlarken kesildi ve 25.12.2026'da baştan koşuldu.

### Engeller ve riskler
- Darboğaz sıcak `inventory` satırındaki kilit sırasıdır (CPU değil): 100 it/sn'den itibaren HTTP havuzu dolu, PostgreSQL'de 16–18 bağlantı satır kilidi bekliyor; okumalar da aynı havuzu kullandığı için saniyelere çıkıyor.
- `503 SERVICE_BUSY` oluşmadı çünkü Tomcat'in 200 thread'i havuz kuyruğunu 180'de sınırlıyor; aşırı yük `503` yerine gecikme olarak görünüyor. En uzun acquire (2,46 sn) 3 sn zaman aşımına yakın.
- Outbox dispatcher tepe yükte ve sustained'da olay üretiminin gerisinde kalıyor (sustained sonrası 2.413 açık olay, en eskisi 49 sn).
- Ölçümler tek dizüstü bilgisayarda (k6 + uygulama + DB aynı makinede) ve tek koşudur; sipariş/ödeme yüklenmedi.
- `benchmark.yml` GitHub Actions'ta henüz koşulmadı.

### Sonraki adımlar
- PL-005: hedefler bu baseline ile yazılabilir. DOC-003, TEST-009 ile birlikte. ADV-001 için ölçülmüş darboğaz artık mevcut (`PerformanceBaseline.md` §6). Havuz/Tomcat/outbox ayarları ve §13 alarm eşikleri proje sahibinin kararıyla gözden geçirilir.

## 2026-12-25 — TEST-009: Chaos ve fault injection senaryoları

### Görevler
- `TEST-009` — Status: TODO → DONE
  - Yapılan: `TestingStrategy.md` §8 tablosu satır satır testlere eşlendi ("Kapsam eşlemesi ve tekrar"); eksik test yoktu, tekrar eksikti. §8 senaryolarının mevcut testleri (D-02, I-01, I-05, I-14, O-02, O-04, O-05, O-14 – O-16, P-01 – P-04, P-08 – P-11, R-01 – R-08, R-10, R-14 – R-17, S-02; O-01 de) `@RepeatedTest(Repetitions.CHAOS)` oldu, parameterized olanların satırları (`R-02`, `R-05 – R-07`, `R-14`, `P-04`, `P-10`, `O-02`) `Repetitions.times(20, ...)` ile 20 kez üretilir (`support/Repetitions.java`). I-05 ve O-02 rollback testlerine müşteri kotası, tek idempotency kaydı ve tüm invariant kontrolleri eklendi. Yeni: `support/DatabaseChaos.java` (advisory-lock kapı trigger'ı + `pg_stat_activity` beklemesi + `pg_locks` ile yapılmış yazımların kanıtı; `pg_terminate_backend`; `ALLOW_CONNECTIONS false` + oturumların öldürülmesi), `chaos/ChaosTestSupport` (havuz soft eviction'ı, kesinti sonrası havuzların dolmasını bekleme, `ACTIVE` rezervasyon fixture'ı), `chaos/DatabaseOutageIT` (X-01 – X-05; kendi context'i: bağlantı zaman aşımları 250 ms, HTTP havuzu 5), `chaos/WorkerCrashIT` (X-06, X-07). Üretim kodu: `shared/error/FilterDatabaseFailureFilter` (+ `FilterDatabaseFailureFilterTest`, 5 unit test). `ApiSpecification.md` `SERVICE_BUSY` satırı güncellendi.
  - Doğrulama: tek başına tam `./mvnw -q clean verify` (exit 0): Surefire 318 test, Failsafe 2.083 test; 0 failure, 0 error, 0 skipped, 0 flake; bu koşuda her chaos senaryosu 20'şer kez geçti (`DatabaseOutageIT` 100/100, `WorkerCrashIT` 40/40). Yeni chaos sınıfları ayrıca hedefli koşularda: `WorkerCrashIT` 40/40, `DatabaseOutageIT` 4 senaryo × 20 = 80/80 (500 ms ayarıyla) ve 250 ms ayarıyla 100 koşudan 99'u (bkz. Engeller). D-04 ve L-11 geçici olarak `@RepeatedTest(20)` yapılıp hedefli koşuldu: 20/20 ve 20/20 (sonra eski hâline döndü).

### Kararlar
- **Toxiproxy eklenmedi.** Kesik bağlantı (`pg_terminate_backend` → `57P01`, PostgreSQL yeniden başlarken gönderilen sinyal), kabul edilmeyen bağlantı (`ALLOW_CONNECTIONS false`) ve geri dönüş yeni imaj/bağımlılık olmadan, deterministik üretiliyor; `ProjectTechnology.md` değişmedi. Enjeksiyon yalnızca test kodunda; ana kodda hook yok.
- **Tekrar build'in parçası.** §8 senaryoları her `verify`'da 20 kez koşar; flaky bir senaryo build'i düşürür. D-04 (~6 sn/koşu) ve L-11 (~4 sn/koşu) build süresi için 1 / 3 kez kalır, 20 tekrar kanıtı ayrı koşudadır.
- **Kesintide havuzlara soft eviction:** Hikari, son 500 ms içinde kullanılmış bağlantıyı doğrulamadan verir; kesinti anında hangi isteğin ölü bağlantıya (→ `500`), hangisinin yeni bağlantıya (→ `503`) düşeceği zamanlamaya bağlı kalıyordu. Test, kesintiden önce havuzların dolmasını, kesintide eviction'ı ve sonrasında yeniden dolmayı açık koşullarla bekler.
- **Bulunan hata ve düzeltme (`FilterDatabaseFailureFilter`):** DB kesintisinde oturum cookie'si taşıyan her istek (public GET dahil) Tomcat'in HTML `500` sayfasını alıyordu: Spring Session JDBC oturum okuması servlet filter zincirinde (MVC'den önce) `CannotCreateTransactionException` (Hikari `SQLTransientConnectionException`) ile düşüyor, hata sayfasının dispatch'i oturumu yeniden okumaya çalışıp yine düşüyordu. ADR-011 §5 bu durumu `503` olarak tanımlar. Filter (correlation filter'ından sonra, oturum filter'ından önce) zincirden kaçan ve neden zincirinde `DataAccessException`/`TransactionException` bulunan hatayı, yanıt commit edilmemişse, aynı `ApiExceptionHandler`'a verir. Normal istekler, MVC içinde ele alınan hatalar, DB dışı hatalar ve commit edilmiş yanıtlar değişmez.
- Transaction ortasında kopan bağlantı (`57P01`/`08xxx`, DB ayakta) ADR-011 §5'te sınıflandırılmamış; `500 INTERNAL_ERROR` olarak kaldı (X-02). `503` sayılması proje sahibine/mimariye bırakılan ayrı bir karardır.

### Engeller ve riskler
- 250 ms ayarlı hedefli `DatabaseOutageIT` koşusunda makine ~43 dk askıya alındı (bir tekrar 2.607 sn sürdü); üç tekrar sonra X-05'in "lease sürerken devralma yok" kontrolü bir kez düştü (lease tutuluyordu, `locked_by` doluydu, ama 1,7 sn içinde DB saatine göre 30 sn'lik lease dolmuş göründü). Lease yalnızca DB saatine bağlı olduğundan (ADR-009) bu, askıdan dönüşte Docker VM saatinin ileri atlamasıyla açıklanabilir; ortam kaynaklı sayıldı (kesin kanıt yok). Aynı senaryo diğer bütün koşularda ve tam `verify`'da geçti.
- Build süresi arttı: tam `verify`'da `DatabaseOutageIT` 190 sn, `WorkerCrashIT` 12 sn sürdü; Failsafe suite sürelerinin toplamı ~796 sn. Tekrarlanan mevcut senaryoların getirdiği ek süre önceki build'le karşılaştırılarak ölçülmedi.

### Sonraki adımlar
- Kopan bağlantının (`57P01`, `08xxx`) `503` olarak sınıflandırılması için ADR-011 §5 kararı. DOC-003 (benchmark raporu) artık TEST-009'u kullanabilir.

---

## 2026-12-26 — Kalan görevler brief'i: son doğrulama

### Görevler
- `ENV-001` — Status: IN_PROGRESS (değişmedi). `tests/performance/` TEST-008 ile eklendi; kabul kriterinden yalnızca `frontend/` eksik (ENV-003'e bağlı).
- Son doğrulama (brief §8), son kodla (`06bb516`):
  - `./mvnw -q clean verify` tek başına: Surefire 318, Failsafe 2.083 test; 0 failure, 0 error, 0 skipped, 0 flake.
  - GitHub Actions: `ci` run 51775872278 `success` (2.083 integration testi, Testcontainers `postgres:18.7`), `publish-package` run 51775872371 `success`.
  - Canlı compose (`--profile app --profile observability`, imaj güncel kaynaktan build edildi; yalnızca anonim, salt okunur istekler, DB'ye yazım yok): app `UP`; scrape listener 8081 host'a yayınlanmıyor; 8080'de `/actuator/prometheus` anonim `401`; prod profilde `/v3/api-docs` `404`. Prometheus target `flashforge` `up`, `http_server_requests` storefront isteklerini saydı, 15 `flashforge_*` metriği, 9 alarm kuralı `ok`. Grafana anonim `401`; Prometheus ve Tempo datasource'ları sağlıklı; `FlashForge backend` dashboard'unun 33 sorgusu hatasız, 26'sı veri döndü (boş olanlar bu doğrulamada çalışmayan rezervasyon/sipariş/outbox/ödeme akışları ve 5xx). Tempo'da `flashforge` servisinin HTTP trace'leri var; span attribute'ları method/uri/status/outcome/`http.url` ve `flashforge.correlation_id`, oturum, CSRF veya gövde yok. Grafana bu doğrulamada tek kullanımlık rastgele bir admin parolasıyla başlatıldı; parola hiçbir dosyaya yazılmadı. Stack `down` ile kapatıldı (volume'ler korundu).
  - k6 benchmark'ı TEST-008'de gerçek ortamda koşuldu (`PerformanceBaseline.md`); fault injection TEST-009 ile her build'de 20 tekrar.
  - API sözleşmesi: `OpenApiDocumentIT` belgeyi gerçek handler mapping'leriyle karşılaştırıyor (geçti). `ApiSpecification.md` endpoint listesi 27 controller endpoint'iyle karşılaştırıldı: fark yok; `PUT /admin/simulator/default-scenario` dokümanda "henüz uygulanmadı" olarak duruyor.

### Engeller ve riskler
- `.env`'de `FLASHFORGE_GRAFANA_ADMIN_PASSWORD` tanımlı değil; Grafana tasarım gereği başlamıyor. Kullanıcı kendi parolasını `.env`'ye yazmalı.
- Açık: ENV-001 ve ENV-006 frontend kısmı (ENV-003), PL-003/PL-005 kararları, `POST /admin/campaigns` `Location` başlığının var olmayan bir GET yolunu göstermesi, kopan bağlantının (X-02) `503` sayılıp sayılmayacağı.

---

## 2026-12-26 — Düzeltme: `POST /admin/campaigns` `Location` başlığı

### Görevler
- `CAM-001` — Status: DONE (değişmedi; hata düzeltmesi)
  - Hata: `POST /admin/campaigns` `201` yanıtında `Location: /api/v1/admin/campaigns/{id}` dönüyordu ama bu yolda GET yoktu (`405`/`404`). Storefront `GET /campaigns/{id}` taslağı `404` ile gizlediği (C-05) için `Location` oraya da yönlendirilemezdi; yeni kampanya her zaman `DRAFT` başlar.
  - Yapılan: `GET /api/v1/admin/campaigns/{campaignId}` (ADMIN; her durumda, `DRAFT` dahil; kilitsiz, salt okunur transaction; `effectiveStatus` DB saatinden; bilinmeyen kampanya `404 CAMPAIGN_NOT_FOUND`). `CampaignRepository.find`, `CampaignAdministration.find`. `ApiSpecification.md` §5 tablosu ve §5.2 güncellendi.
  - Testler: `AdminCampaignIT` (`Location`'a GET aynı gövdeyi döner; `DRAFT` → `PUBLISHED`/`ACTIVE` → `ENDED` okunur; bilinmeyen kampanya `404`; CUSTOMER `403 ACCESS_DENIED`, anonim `401 AUTHENTICATION_REQUIRED`). `OpenApiDocumentIT.creationsAnswer201WithALocationHeader` artık her `201` oluşturmanın `Location`'ının belgelenmiş bir GET operasyonuna gittiğini de doğrular, böylece aynı hata tekrar edemez.
  - Doğrulama: hedefli koşu (`AdminCampaignIT`, `OpenApiDocumentIT`, `SecurityIT`, `DatabasePolicyIT`, `StorefrontCampaignIT`) 86 test, 0 hata; tek başına tam `./mvnw -q clean verify` (exit 0): Surefire 318, Failsafe 2.085 test (önceki 2.083 + 2 yeni); 0 failure, 0 error, 0 skipped, 0 flake.

---

## 2026-12-27 — Karar ve düzeltme: kopan bağlantı `503 SERVICE_BUSY` (TEST-009 X-02)

### Görevler
- `TEST-009` — Status: DONE (değişmedi; açık kararın uygulanması)
  - Karar (proje sahibi, 26.12.2026): transaction ortasında kopan bağlantı (DB ayakta; öldürülen backend, kopan ağ yolu) `500 INTERNAL_ERROR` yerine `503 SERVICE_BUSY` + `Retry-After: 1` döner. ADR-011 §5 tablosuna satır ve "Ek (26.12.2026) — Kopan bağlantı `503`" eklendi.
  - Yapılan: `DatabaseFailures.isConnectionLost` (SQLSTATE sınıfı `08`, `57P01`, `57P02`, `57P03`; ayrıca Hikari'nin havuzdan attığı bağlantıda SQLSTATE'siz `Connection is closed`) `isServiceBusy`'nin parçası. `isRetryable` değişmedi: sunucu tekrar denemez, çünkü `COMMIT` sırasında kopan bağlantıda sonuç bilinmez; istemci aynı idempotency anahtarıyla tekrar dener.
  - Kök neden (ilk denemede X-02 20/20 hâlâ `500`): Hikari `57P01` sonrası bağlantıyı bozuk işaretleyip kapatıyor; Spring'in rollback'i kapalı bağlantıda SQLSTATE'siz `SQLException: Connection is closed` ile düşüyor ve Spring asıl `57P01`'i yalnızca loglayıp bu rollback hatasını fırlatıyor (`Application exception overridden by rollback exception`). Bu hata da kopan bağlantı sayıldı.
  - Testler: `DatabaseFailuresTest` (+14: `08000`, `08003`, `08006`, `57P01` – `57P03` meşgul ama retry değil; rollback'in kapalı bağlantı hatası; SQLSTATE'siz başka hata ve diğer durumlar kopan bağlantı değil). `DatabaseOutageIT` X-02 artık `503`, `Retry-After: 1`, problem+json ve correlation ID bekler.
  - Doğrulama: hedefli koşu `DatabaseOutageIT` 100/100, `WorkerCrashIT` 40/40, `DatabasePolicyIT` 26/26, `MetricsScrapeIT`, `TracingIT`, `HttpPoolExhaustionIT` geçti. Tek başına tam `./mvnw -q verify` (`target` önce silindi, exit 0): Surefire 332, Failsafe 2.085 test; 0 failure, 0 error, 0 skipped, 0 flake.
  - Dokümanlar: `ApiSpecification.md` (`SERVICE_BUSY` satırı; `503` sonrası istemci davranışı: `COMMIT` sırasında kopan bağlantıda anahtar replay eder, anahtarsız Admin yazmalarında önce durum okunur), `TestingStrategy.md` (X-02 satırı ve TEST-009 paragrafı).

### Engeller ve riskler
- Kapalı bağlantı tespiti HikariCP'nin mesajına (`Connection is closed`) dayanır; Hikari bu mesajı değiştirirse X-02 regresyon testi düşer.
- Doğrulama sırasında bir `clean` OneDrive kilidi yüzünden başarısız oldu ve eski rapor yeni sonuç gibi göründü; sonuçlar rapor zaman damgasıyla ve `target` silinerek tekrar alındı.

---

## 2026-12-27 — PL-003: tasarım referansları ve token kaynakları

### Görevler
- `PL-003` — Status: TODO → DONE
  - Yapılan: `documents/Design/README.md` eklendi: dosya rolleri, kaynak token (`tokens.json`) ile çalışma zamanı token'ı (`theme.css`) ayrımı, `variables.css`'in neden yüklenmediği, marka ve font kuralı.
  - Doğrulama: `DESIGN.md`, `theme.css`, `tokens.json`, `variables.css` `documents/Design/` altında. İki CSS dosyası betikle karşılaştırıldı: `theme.css`'teki 48 değişkenin tamamı `variables.css`'te aynı değerle var; `variables.css`'te fazladan 16 değişken var.

### Kararlar
- `FrontendArchitecture.md` §2.3 esas alındı: çalışma zamanı kaynağı `theme.css`, `tokens.json` referans, `variables.css` yüklenmez.
- `DESIGN.md` başka bir uygulamadan çıkarılmış stil referansıdır: değerleri kullanılır; marka adı, logo, wordmark, görsel ve ticari font (GT Standard, Shopify Sans) kullanılmaz. Font ikamesi `Inter, system-ui, ...`; font dosyası indirilmez.
- Varsayım: marka adlı token'lar (`shop-violet`, `gt-standard`, `shopify-sans`) çalışma zamanı temasında nötr adlarla yer alır (FE-002).

### Engeller ve riskler
- Yok.

### Sonraki adımlar
- ENV-003 (React/TypeScript/Vite ortamı).

---

## 2026-12-27 — ENV-003 ve ENV-001: React/TypeScript/Vite ortamı

### Görevler
- `ENV-003` — Status: TODO → DONE
  - Yapılan: `frontend/` oluşturuldu: Vite 8.4.6, React 19.3.1, TypeScript 7.1.2, Tailwind CSS 4.3.5, Vitest 5.1.2 + React Testing Library 16.3.3, ESLint 10.17.0. React Router 8.5.5 ve TanStack Query 5.108.10 kuruldu, FE-001'de kullanılacak. Sürümler `^` olmadan sabit; `package-lock.json` commit edildi. Script'ler: `dev`, `build`, `typecheck`, `lint`, `test`, `preview`.
  - Vite dev ve preview proxy'si: `/api` → `http://localhost:8080` (aynı origin, CORS yok; ADR-012).
  - Doğrulama (`frontend/` içinde, hepsi exit 0): `npm ci`; `npm run typecheck`; `npm run lint`; `npm test` (1 dosya, 1 test); `npm run build` (JS 218,46 kB, CSS 5,06 kB). `npx tsc --version` → 7.1.2. Geçici olarak eklenen tip hatası (`TS2322`) typecheck'i, geçici hook/promise hatası lint'i düşürdü; ikisi de geri alındı. Dev ve preview sunucusunda `/` `200` döndü; backend kapalıyken `/api/v1/campaigns` `502` ve logda `ECONNREFUSED` (istek proxy'den geçiyor).
  - `npm audit`: 0 açık (high/critical yok).
- `ENV-001` — Status: IN_PROGRESS → DONE: eksik olan tek klasör `frontend/` oluştu; `backend/`, `frontend/`, `documents/`, `infrastructure/`, `tests/` ve kök dosyalar mevcut.

### Kararlar
- npm'de sürüm aileleri 27.12.2026'da `npm view` ile doğrulandı. `@vitejs/plugin-react` için 6.4.0 yayımda, ancak kabul edilen 6.3.x ailesinde kalındı (6.3.1).
- **TypeScript 7.1 + ESLint:** `typescript-eslint` 8.77.0, TypeScript `<6.1.0` API'sini ister; canary sürümü de aynıdır. Microsoft'un TypeScript 7.0 duyurusunda önerdiği yan yana kurulum kullanıldı: `@typescript/native` = `typescript@7.1.2` (`tsc` budur), `typescript` = `@typescript/typescript6@6.0.2` (yalnızca ESLint'in kullandığı API). `--force` veya `--legacy-peer-deps` kullanılmadı. `typescript-eslint` TypeScript 7'yi destekleyince alias kaldırılır.
- **Lint aracı:** ESLint flat config + `typescript-eslint` (`recommendedTypeChecked`) + `eslint-plugin-react-hooks`. Gerekçe: ESLint belgede zaten ACCEPTED'tı ama eklentileri yazılmamıştı; tip bilgisi kullanan kurallar (ör. beklenmeyen promise) ve hook kuralları derleyicinin görmediği hataları yakalar.
- `typecheck` iki tsconfig'i ayrı kontrol eder (`tsconfig.json`: tarayıcı kodu ve testler; `tsconfig.node.json`: Vite yapılandırması); böylece Node tipleri tarayıcı koduna sızmaz.
- Varsayım: testler kodun yanındadır (`src/**/*.test.tsx`); `tests/` ortak kurulum ve modüller arası testler içindir.
- Varsayım: proxy'de `changeOrigin` kapalıdır; backend, production reverse proxy'sinde olduğu gibi tarayıcının `Host` değerini görür.

### Engeller ve riskler
- ESLint TypeScript 6 ile, `tsc` 7.1 ile ayrıştırır: yalnızca 7.x'e özgü bir sözdizimi lint'te hata verebilir.

### Sonraki adımlar
- FE-001 (uygulama iskeleti). CI'a frontend işi ENV-006 ile eklenecek.

---

## 2026-12-27 — FE-001: frontend uygulama iskeleti

### Görevler
- `FE-001` — Status: TODO → DONE
  - Yapılan: tek SPA içinde iki alan. `/` Storefront, `/admin` Admin (`/admin` → `/admin/dashboard`); ayrı layout'lar, iki alanda da 404 sayfası, teknik ayrıntı göstermeyen route hata sayfası, içeriğe geç bağlantısı, sayfa değişiminde odak ve başlık güncellemesi. Ana sayfalar bilerek boştur (ekranlar FE-003 ve FE-005'te).
  - API istemcisi (`src/shared/api/client.ts`): same-origin `fetch`, `credentials: 'same-origin'`, JSON, 10 sn timeout, iptal. `application/problem+json` → `ApiError` (`status`, `code`, `correlationId`, `retryAfterSeconds`); ağ hatası, timeout, iptal ve bozuk yanıt ayrı hata tipleridir. Yalnızca `/api/v1` altındaki göreli yollar kabul edilir. Para alanları string kalır (`DecimalString`).
  - `QueryClient`: mutation retry kapalı; sorgular yalnızca ağ hatası, timeout, `502`, `503`, `504` sonrası en fazla 2 kez tekrarlanır.
  - Doğrulama (`frontend/`, hepsi exit 0): `npm ci`, `typecheck`, `lint`, `npm test` (4 dosya, 59 test), `build` (JS 345,82 kB, gzip 108,42 kB). `npm run dev` ile `/`, `/admin`, `/admin/dashboard` ve bilinmeyen yollar `200`; headless Edge'de `/` ve `/admin` görüntülendi. `npm audit`: 0 açık.

### Kararlar
- Arayüz dili için varsayım: Türkçe (`FrontendArchitecture.md` §11'de öneri, kesin karar değil).
- Varsayım: 404 ve hata sayfaları iki alanda ortak olduğu için `src/app/pages/` altındadır. `storefront.css` ve `admin.css` kullanılacakları göreve kadar oluşturulmadı.
- Varsayım: `500 INTERNAL_ERROR` geçici sayılmaz ve otomatik tekrarlanmaz; `Retry-After` 30 sn'ye kadar beklenir.
- Yeni bağımlılık eklenmedi; testlerde `fetch` mock'u kullanılır (MSW yok).

### Engeller ve riskler
- `/admin` bu görevde korumasızdır (yalnızca boş sayfa); giriş ve rol koruması FE-007'de. API istemcisi bu görevde yalnızca mock ile test edildi, gerçek backend doğrulaması FE-007'de.

### Sonraki adımlar
- FE-002 (tema token'ları).

---

## 2026-12-27 — FE-002: tema token'ları tek kaynakta

### Görevler
- `FE-002` — Status: TODO → DONE
  - Yapılan: `documents/Design/theme.css`, `frontend/src/styles/theme.css`'e taşındı ve tek çalışma zamanı teması oldu. Üç katman: ortak temel token'lar, alan token'ları (`data-area="storefront|admin"`), semantic utility'ler. Admin için `success`, `warning`, `danger`, `info` eklendi. Mevcut layout ve sayfalar bu token'lara geçirildi.
  - Kanıt: `theme.test.ts` (`npm test` içinde) `@theme`, özel değişken ve ham renklerin yalnızca `theme.css`'te bulunduğunu, her token'ın blok başına bir kez tanımlandığını, `variables.css`'in import edilmediğini, marka/ticari font adı ve `@font-face` olmadığını, metin/zemin kontrastlarının WCAG AA'yı karşıladığını doğrular. Dört kural bilerek bozulup testin düştüğü görüldü, sonra geri alındı.
  - Build çıktısı: `frontend/dist` içinde `--surface-*`, `--card-padding`, `--font-weight-regular`, `--section-gap`, `shop`, `shopify`, `GT Standard`, `@font-face`, `variables.css` araması 0 sonuç; kontrol araması `--color-brand-violet:#5433eb` bir kez bulundu.
  - Doğrulama (`frontend/`, hepsi exit 0): `npm ci`, `typecheck`, `lint`, `npm test` (5 dosya, 91 test), `build` (CSS 11,80 kB, JS 346,89 kB). Headless Edge'de 375 ve 1280 px'te `/`, `/admin/dashboard` ve iki 404 sayfası: yatay taşma ve konsol hatası yok.

### Kararlar
- Kopya yerine **taşıma** seçildi: ikinci bir `theme.css` kalmadığı için iki tema dosyasını senkron tutma riski yok. `tokens.json`, `DESIGN.md` ve `variables.css` referans olarak `documents/Design/`'da; ad eşlemesi `documents/Design/README.md`'de.
- `--spacing-4: 4px` gibi token'lar taşınmadı: Tailwind'de `p-4`'ü sessizce 16px'ten 4px'e düşürürdü. Bütün tasarım aralıkları Tailwind'in 4px ölçeğine denk gelir.
- Referanstaki `#787574` gri, `#f2f4f5` zeminde yalnızca 4,14 kontrast verir; ikincil metin için `#665a54` (6,03) kullanıldı.
- Varsayım: durum renkleri referansta yok, erişilebilir değerler seçildi. Storefront başlık boyutu 28px, Admin 20px.
- `storefront.css` ve `admin.css` oluşturulmadı; alan token'ları tek kaynak için `theme.css`'te. `FrontendArchitecture.md` §4.3 ve §12 güncellendi.

### Engeller ve riskler
- Tailwind'in kendi renk/metin/radius/gölge adları kapalıdır; `text-sm` veya `rounded-md` gibi sınıflar hata vermeden etkisiz kalır.

### Sonraki adımlar
- FE-007 (giriş, oturum ve CSRF).

---

## 2026-12-27 — FE-007: giriş, oturum ve CSRF entegrasyonu

### Görevler
- `FE-007` — Status: TODO → DONE
  - **CSRF:** her POST/PUT/PATCH/DELETE'ten hemen önce güncel `XSRF-TOKEN` cookie'si okunur ve `X-XSRF-TOKEN` header'ında gönderilir; GET'lerde gönderilmez. Token yoksa önce `GET /auth/csrf` çağrılır; giriş ve çıkıştan sonra yenilenir. `403 CSRF_TOKEN_INVALID` → bir yenileme ve aynı isteğin bir tekrarı (body ve `Idempotency-Key` korunur); ikinci ret hata olarak gösterilir.
  - **Oturum:** `401 AUTHENTICATION_REQUIRED` kullanıcıyı ve önbellekteki bütün sorgu verisini temizler; korumalı sayfadaki kullanıcı `/login?returnTo=...` adresine gider, açık sayfalar yönlendirmez. `/auth/me`'nin `503` vermesi çıkış sayılmaz. Eski bir istekten geç gelen `401` yeni oturumu bitirmez.
  - **Dönüş adresi:** yalnızca uygulama içi path; mutlak adres, `//`, ters bölü, kontrol karakteri, kodlanmış varyantlar ve `/login` döngüsü reddedilir.
  - **Rol koruması:** `/admin/**` `ADMIN` ister; anonim kullanıcı girişe gider, `CUSTOMER` "erişim yok" sayfası görür. Yalnızca UX içindir; yetkiyi backend uygular.
  - **Ekranlar:** `/login`; iki layout'ta kullanıcı adı ve çıkış. Parola React state'ine, sorgu/mutation önbelleğine, storage'a, URL'e veya log'a yazılmaz. Çıkış başarısız olursa kullanıcı çıkmış gibi gösterilmez. Giriş ve çıkış diğer sekmelere içeriksiz bir `BroadcastChannel` mesajıyla bildirilir.
  - Doğrulama (`frontend/`, hepsi exit 0): `npm ci`, `typecheck`, `lint`, `npm test` (11 dosya, 252 test, atlanan yok), `build` (JS 368,42 kB, gzip 115,46 kB). `npm audit`: 0 açık.
  - **Bağımsız güvenlik incelemesi** (code-reviewer): 0 kritik, 0 yüksek, 2 orta, 5 düşük; yedisi de ele alındı. Kod düzeltmelerinin her biri için, düzeltme geri alındığında düşen bir test var. Orta: oturum kontrolü yenilenince giriş formunun silinmesi; devre dışı ama ekranda olan sorguların eski kullanıcının verisini göstermeye devam etmesi. Düşük: parola izi testinin nesne ve hata içini görmemesi; yanıtı kaybolan girişin fark edilmemesi; başka sekmede açılan oturum; yan yana iki pencere; sahte backend'in CSRF kontrolünün gevşek olması.
  - **Gerçek backend doğrulaması** (Compose `postgres:18.7`, `demo` profili, Vite proxy üzerinden):
    - curl: anonim `/auth/me` `401`; CSRF'siz giriş `403 CSRF_TOKEN_INVALID`; yanlış parola `401 INVALID_CREDENTIALS`; giriş `200`, `SESSION` cookie'si `HttpOnly; SameSite=Lax`, eski CSRF cookie'si siliniyor; `CUSTOMER` → admin API `403 ACCESS_DENIED`; çıkış `204`; geçersiz oturum cookie'si `401`.
    - Tarayıcı: production build'i `vite preview` ile headless Edge'de, bağımlılık eklemeden DevTools protokolüyle sürüldü; 21 kontrolün hepsi geçti (dönüş adresi, açık yönlendirme denemesi, bozulan CSRF header'ında tam iki deneme, erişim reddi, kaybolan oturum, iki sekmede giriş/çıkış, konsolda hata yok).

### Kararlar
- Giriş isteği bilerek TanStack mutation değildir: mutation önbelleği parolayı `variables` olarak tutardı.
- Kullanıcı değişince yalnızca kişisel olanlar değil bütün önbellek silinir; yeni eklenen bir sorgunun unutulması böylece veri sızdırmaz.
- Varsayım: dönüş adresi olmadan giriş yapan `ADMIN` `/admin/dashboard`'a, `CUSTOMER` `/`'a gider. `/admin` altına dönmek isteyen `CUSTOMER` `/`'a gönderilir.
- Varsayım: henüz yalnızca müşteriye açık bir sayfa yok; `CUSTOMER` koruması test route'larıyla sınandı, sahte sayfa eklenmedi.
- Yeni bağımlılık eklenmedi (`fetch` mock'u; MSW ve Playwright yok). Backend değişmedi.

### Engeller ve riskler
- CSRF doğrulaması cookie ile header'ı karşılaştırır (double submit); bu yüzden `403` tekrarı canlı ortamda ancak header yolda bozularak tetiklenebildi.
- **Kural:** ilk TanStack mutation eklendiğinde başarı işleyicisi yanıtı önbelleğe yazmamalı, yalnızca invalidate etmeli veya oturum numarasını karşılaştırmalı (`userData.ts`); bunu zorlayan bir test yok.
- Başka sekmede kullanıcı değişirken backend'e ulaşılamazsa sekme, sonraki başarılı kontrole veya `401`'e kadar eski kullanıcıyı gösterir.
- Oturum süresi dolunca giriş sayfasında ayrıca bir "oturum süresi doldu" mesajı yoktur.
- Doğrulamada geliştirme DB'sine iki demo kullanıcısı eklendi (öncesinde kullanıcı yoktu) ve sonunda yalnızca bu iki satır silindi; seeder mevcut hesabın parolasını değiştirmediği için kalsalardı sonradan verilen demo parolaları çalışmazdı. Kalan 5 oturum satırı 30 dakikada dolar ve Spring Session temizler. Compose `down` ile kapatıldı, volume korundu.

### Sonraki adımlar
- ENV-006 (CI'da frontend işi).

---

## 2026-12-27 — ENV-006: CI'da frontend job'ı

### Görevler
- `ENV-006` — Status: IN_PROGRESS → DONE
  - Yapılan: `.github/workflows/ci.yml`'a ayrı `frontend` job'ı eklendi: checkout, `actions/setup-node` v7.2.0 (commit SHA'sına sabit), Node 26, npm cache; `npm ci` → `typecheck` → `lint` → `test` → `build`. `permissions: contents: read` ve concurrency kuralı değişmedi, secret yok.
  - Kanıt: GitHub Actions `ci` run 52021463516 (`2c13089`) `success`: `frontend` `success` (27 sn; Node 26.15.0, 11 test dosyası, `npm ci` 0 açık), `backend` `success` (Surefire 332, Failsafe 2.085 test; 0 failure, 0 error, 0 skipped).
  - Bu oturumun önceki push'larının `ci` koşuları da `success`: 52014904107 (`685e5a5`), 52015404219 (`bf64770`), 52016140470 (`7f54a95`), 52016858133 (`107a5d4`), 52021373800 (`7f87704`).

### Kararlar
- Kabul kriterini kanıtlayan run ID'si ancak push'tan sonra oluştuğu için workflow ve bu durum kaydı iki ayrı commit'tir.

### Engeller ve riskler
- `publish-package.yml` action'ları hâlâ sürüm etiketiyle kullanır (SHA'ya sabit değil); bu görevin kapsamı dışında, değiştirilmedi.

### Sonraki adımlar
- Proje sahibinin kararı: PL-005 (MVP kabul kriterlerinin sayısallaştırılması) ve FE-003 (Storefront ekranları).

---

## 2026-12-27 — PL-005: MVP performans hedefleri

### Görevler
- `PL-005` — Status: TODO → DONE
  - Yapılan: 18 sayısal hedef `PerformanceBaseline.md` §9'a yazıldı; her birinin yanında ölçülen değer ve pay gerekçesi var. Ortam ve yük tanımı §2–§3'te zaten hazırdı. `ProjectInfo.md` §7 ve §9, `TestingStrategy.md` §7 ve `tests/performance/README.md` hedeflere bağlandı.
  - Toparlanma süresi hiç ölçülmemişti; hedef uydurmamak için `tests/performance/recovery.sh` yazıldı ve izole `flashforge-perf` yığınında koşuldu: 11 tur, kesintideki 109 yanıtın hepsi `503` + `Retry-After: 1`; DB kesintisinden sonra en fazla 17,9 sn, uygulama çökmesinden sonra en fazla 13,1 sn. Her turda aynı `Idempotency-Key` tek rezervasyon üretti ve 8 invariant geçti.
  - `run.sh`'a isteğe bağlı `CHECK_TARGETS=1` eklendi (hedefler k6 eşiği olur).
  - Doğrulama: `CHECK_TARGETS=1 bash tests/performance/run.sh baseline spike sustained` → çıkış kodu 0 (`20261227-192542`, `20261227-192851`, `20261227-193140`; imaj `eef6a4e`'den). Tüm API p95 25,2 / – / 37,2 ms, spike 500/500, overselling 0, `503` 0. `shellcheck` temiz.

### Kararlar
- Proje sahibinin genel onayıyla (27.12.2026), ölçümden türetildi; durum ACCEPTED.
- Hedefler yalnızca `PerformanceBaseline.md` §2'deki ortam içindir ve CI'da kontrol edilmez.
- Ölçülmeyen büyüklüklere hedef yazılmadı (sipariş/ödeme gecikmesi, 50 it/sn üzeri gecikme, saatler süren yük; §9.5).

### Engeller ve riskler
- `recovery.sh`'ın ilk denemesinde kesinti sırasındaki bir istek 15 sn içinde yanıt almadı. Sonraki 109 istekte tekrarlamadı (en yavaşı 3,3 sn); kök neden kanıtlanmadı, `PerformanceBaseline.md` §9.3'te kayıtlı.
- Outbox dispatcher'ı 50 it/sn'de hâlâ üretimin gerisinde kalıyor (60 sn sonra 2.363 açık olay); hedef (≤ 120 sn) karşılanıyor, ama uzun süren yükte büyüyebilir.

### Sonraki adımlar
- FE-003 (Storefront ekranları).

---

## 2026-12-27 — Simülatör senaryo endpoint'i ve enum düzeltmesi

### Görevler
- `TEST-007` ve `DOC-004` için ön hazırlık (durumları değişmedi)
  - Yapılan: `ApiSpecification.md` §5'te 22.12.2026'dan beri tanımlı olan `PUT /admin/simulator/default-scenario` uygulandı; yalnızca `demo` ve `test` profillerinde vardır, `prod` ile birlikte açılmaz. Tarayıcı testleri ve demo `FAILED`, `UNKNOWN` ve `VOIDED` sonuçlarını uygulamayı yeniden başlatmadan üretebilir.
  - Bulunan hata: Bu endpoint'in testi, Jackson'ın enum'larda sıra numarasını kabul ettiğini gösterdi (`{"scenario": 2}` → `HOLD`). Aynı açık `PATCH /admin/products/{id}` için de vardı: `{"status": 1}` ürünü sessizce `INACTIVE` yapardı. Ortak JSON ayarında kapatıldı; artık `400 VALIDATION_FAILED`.
  - Doğrulama: `backend/target` silindi, `./mvnw -q -B verify` → çıkış kodu 0; Surefire 332, Failsafe 2.110 test, 0 failure, 0 error, 0 skipped (`failsafe-summary.xml` 27.12.2026 20:29). Düzeltmeden önceki koşu aynı testin tek hatasıyla başarısızdı (2.103 test, 1 failure).

### Kararlar
- Endpoint yalnızca bellekteki varsayılanı değiştirir; yeniden başlatınca yapılandırma geçerli olur. Bilinen ödemelerin kararı değişmez.

### Engeller ve riskler
- `demo` profili açık bir ortamda herhangi bir `ADMIN` bütün yeni ödemelerin sonucunu değiştirebilir; bu profil gerçek kullanıcıya açılmaz.

### Sonraki adımlar
- FE-003.

---

## 2026-12-27 — FE-003: Storefront layout, ürün ve kampanya ekranları

### Görevler
- `FE-003` — Status: TODO → DONE
  - Yapılan: ana sayfa (aktif kampanyalar), kampanya detayı, ürün listesi (arama, sıralama, sayfalama) ve ürün detayı. Hepsi gerçek public endpoint'lere bağlı. Tasarım özeti, tasarım sistemi ve ekran tasarımları `documents/Design/` altında (`DesignBrief.md`, `DesignSystem.md`, `StorefrontScreens.md`).
  - Ortak parçalar: `QueryView` (yükleniyor, boş, hata, eski veri ve tekrar durumlarını her ekranda aynı gösterir), buton, form alanı, sayfalama, fiyat, tarih ve geri sayım bileşenleri. `503 SERVICE_BUSY` sonrası tekrar `Retry-After` kadar bekler.
  - İzole tarayıcı yığını: `tests/e2e/` (`flashforge-e2e`, `127.0.0.1:18081`, `demo` profili, her açılışta rastgele parola, bellekte PostgreSQL). `@playwright/test` 1.66.1 eklendi.
  - Doğrulama: `npm ci`, `typecheck`, `lint` (0 uyarı), `npm test` (18 dosya, 375 test), `build` → hepsi çıkış kodu 0. `npm run visual:capture` → 51 geçti, 153 PNG.
  - Görsel QA (`qa-expert`, 9 boyutlu rubrik; eşik: her boyut ≥ 4, ortalama ≥ 4,2, açık engelleyici veya yüksek bulgu yok):

    | Tur | Ortalama | Sonuç | Bulgular |
    |---|---|---|---|
    | 1 | 4,45 | Kaldı | UI-01 – UI-18 |
    | 2 | 4,76 | Kaldı | UI-19 (engelleyici: bildirim metni örtüyor), UI-20 (yüksek: yeni aramada eski sonuç), UI-21 – UI-24 |
    | 3 | 4,90 | Geçti | UI-25 (orta), UI-26 ve UI-27 (düşük) |

  - 3. turdaki üç bulgu da puanlamadan sonra düzeltildi ve görüntüler yenilendi; bu son düzeltme yeniden puanlanmadı.
  - Ekran görüntüleri: `frontend/screenshots/storefront/` (Git dışında; `npm run visual:capture` ile yeniden üretilir).

### Kararlar
- Arayüz dili Türkçe (`FrontendArchitecture.md` §11, ACCEPTED). Para yalnızca gösterilir, sayıya çevrilip hesaplanmaz; indirim yüzdesi aşağı yuvarlanır.
- Varsayım: kalan süre, tarayıcının saatine değil yanıtlardaki `Date` başlığına göre hesaplanır; böylece yanlış ayarlı bir cihaz saati kampanyayı erken bitirmez.
- Varsayım: sayfa boyutu kampanyalarda 9, ürünlerde 12.
- Ürün görseli alanı API'de yoktur; ürün adının baş harflerini taşıyan nötr yer tutucu kullanılır.
- Playwright `trace` kapalıdır: trace dosyaları ve HTML raporu giriş isteğindeki parolayı kaydeder.

### Engeller ve riskler
- Çok uzun ürün adı veya açıklaması yeni ürün detayı düzeninde görüntülenmedi.
- OneDrive, `node_modules` dosyalarını kısa süre kilitleyebiliyor: `npm ci` iki kez `EBUSY` ile düştü, tekrarında geçti.

### Sonraki adımlar
- FE-005 (Admin layout ve temel tablolar).

---

## 2026-12-28 — FE-005: Admin layout, liste ekranları ve temel yazma aksiyonları

### Görevler
- `FE-005` — Status: TODO → IN_PROGRESS
  - Yapılan: Admin menüsü ve genel bakış; ürün, stok, kampanya, rezervasyon, sipariş, ödeme ve olay listeleri. Filtre, sıralama ve sayfa adreste tutulur ve backend'in `ListDefinition` değerleriyle sınırlıdır. Yazma aksiyonları: ürün oluşturma ve güncelleme, stok düzeltme, kampanya oluşturma, düzenleme, yayınlama ve bitirme, kampanyaya ürün ekleme.
  - `Idempotency-Key` kuralları tek yerde: `shared/hooks/useIdempotentRequest.ts`. Ağ hatası, timeout ve `502`–`504` sonrası tekrar aynı anahtarı kullanır; yeni eylem yeni anahtar alır; çift tıklama ikinci istek üretmez. FE-004 de bunu kullanacak.
  - Doğrulama: `npm ci`, `typecheck`, `lint` (0 uyarı), `npm test` (25 dosya, 502 test), `build` → çıkış kodu 0. `visual:capture` 156/156 (Admin 105 durum, 315 PNG; `frontend/screenshots/admin/`, Git dışında).
  - Görsel QA (`qa-expert`, aynı rubrik): geçti. Engelleyici veya yüksek bulgu yok, her boyut ≥ 4; grup ortalamaları 4,22–4,56 (eşik 4,2).
  - Kalan: 14 orta ve 12 düşük bulgu. En önemlisi AD-01: "Yayınla", taslak formundaki kaydedilmemiş değişiklikleri uyarmadan yok sayıyor. Düzeltme ayrı commit'le gelecek; DONE o zaman yazılacak.

### Kararlar
- API'de olmayan veri gösterilmez. Admin için ürün ve kampanya listesi endpoint'i yoktur: ürünler `GET /products` ve `GET /admin/inventory` ile, kampanyalar aktif liste, kimlikle açma ve son açılanlar (tarayıcıda yalnızca kimlikler; oturum kapanınca silinir) ile bulunur. Ekran bunu açıkça söyler.
- Varsayım: Türkçe tutar girişinde nokta yalnızca binlik ayırıcıdır; `1299.90` belirsiz olduğu için reddedilir.

### Engeller ve riskler
- API boşlukları (açık madde): Admin ürün ve kampanya listesi, taslağın eklenmiş ürünlerinin okunması, satışta olmayan ürünün fiyat ve açıklaması, sipariş ve rezervasyonun kendi kimliğiyle filtrelenmesi.
- `VALIDATION_FAILED` hatalı alanı bildirmez; form hatayı en olası alana yazar.
- Kampanya oluşturma `Idempotency-Key` almaz: kayıp yanıttan sonra tekrar, ikinci bir taslak üretebilir. Form bunu söyler.

### Sonraki adımlar
- FE-005 görsel QA düzeltmeleri, FE-004, FE-006.

---

## 2026-12-28 — DOC-002: Architecture, Database ve API belgelerinin kodla eşleştirilmesi

### Görevler
- `DOC-002` — Status: TODO → DONE
  - Yöntem:
    - **API:** Uygulama geçici bir Compose yığınında `demo,api-docs` profilleriyle çalıştırıldı. `/v3/api-docs` çıktısındaki 29 operasyon (yol, erişim kuralı, parametreler, gövdeler, hata kodları) `ApiSpecification.md` ile karşılaştırıldı.
    - **Veritabanı:** Flyway `V2`–`V17` uygulanmış PostgreSQL 18.7'deki kolon, kısıt ve index listesi `DatabaseDesign.md` ile karşılaştırıldı.
    - **Mimari:** Modül ve paket listesi, ayar değerleri (`application.yaml`) ve yedi belgede adı geçen ayar, metrik, sınıf ve kolon adları kodda script'le arandı.
  - Bulunan ve düzeltilen farklar:
    - `GET /admin/operations/summary` belgede vardı, kodda yok. "Uygulanmadı" olarak işaretlendi; aynı sayılar liste toplamlarından okunuyor.
    - `DatabaseDesign.md` §4'te iki index (`reservations(campaign_id)`, `reservation_items(product_id)`) ve Spring Session FK'sinin `ON DELETE CASCADE` kuralı eksikti.
    - `Architecture.md` §4 Operations modülüne, başka modüllerde bulunan işleri yazıyordu; §6.7 artık var olan simülatör endpoint'ini "uygulanmadı" gösteriyordu.
    - Üç belgenin başlığı hâlâ "taslak" diyordu.
    - Kod: OpenAPI, mutabakat yanıtındaki `outcome` alanında istemciye hiç dönmeyen iki iç değeri gösteriyordu. Şema düzeltildi, `OpenApiDocumentIT`'e test eklendi; API davranışı değişmedi.
  - Doğrulama: `backend/target` silindi, `./mvnw -q -B verify` → çıkış kodu 0; Surefire 332, Failsafe 2.111 test, 0 failure, 0 error, 0 skipped (`failsafe-summary.xml` 28.12.2026 00:10).

### Kararlar
- `/admin/operations/summary` için kod yazılmadı: genel bakış ekranı onsuz çalışıyor ve hiçbir görev bu endpoint'i istemiyor.

### Engeller ve riskler
- Karşılaştırma ad, değer ve sözleşme düzeyindedir. Belgelerdeki davranış anlatımları tek tek yeniden sınanmadı; onların kanıtı `TestingStrategy.md`'deki testlerdir.

### Sonraki adımlar
- FE-005 düzeltmeleri, FE-004, FE-006.

---

## 2026-12-28 — FE-005: görsel QA bulgularının düzeltilmesi

### Görevler
- `FE-005` — Status: IN_PROGRESS → DONE
  - Yapılan: QA'nın 26 bulgusunun (AD-01 – AD-26) hepsi ele alındı. AD-01: taslak formunda kaydedilmemiş değişiklik varken "Yayınla" artık çalışmaz, nedenini söyler; yayınlama penceresi başlangıç ve bitişi gösterir.
  - Diğerleri: işlenmiş veya ölü olaylarda "Sonraki deneme" gösterilmez, tablo satırları sıklaştı, genel bakışta ilgi isteyen sayılar öne çıkıyor, yetkisiz kullanıcı hangi hesapla girdiğini görüyor ve değiştirebiliyor.
  - Doğrulama: Paralel yürüyen FE-004 dosyaları karışmasın diye commit içeriği ayrı bir klasöre çıkarıldı ve orada koşuldu: `typecheck`, `lint` (0 uyarı), `npm test` (25 dosya, 509 test), `build` → çıkış kodu 0. Admin ekran görüntüleri 106/106 (318 PNG).
  - Düzeltmelerden sonra ekranlar yeniden puanlanmadı; geçerli puan düzeltmelerden öncekidir (4,22–4,56, geçti). Yeni puanlama FE-006 ile birlikte yapılacak.

### Kararlar
- Playwright önizleme sunucusu `--bypass-lock` ile açılır: Vite proje başına tek önizlemeye izin verir, izole yığınlar ise ayrı port ve ayrı derleme klasörü kullanır.

### Engeller ve riskler
- Üretim derlemesinde bir JS parçası 500 kB sınırını aşıyor; Vite uyarı veriyor, derleme geçiyor.

### Sonraki adımlar
- FE-004, FE-006.

---

## 2026-12-28 — FE-004: rezervasyon ve sipariş akışı

### Görevler
- `FE-004` — Status: TODO → DONE
  - Yapılan: Kampanya sayfasında adet seçimi ve "Rezerve et"; `/reservations/:reservationId` (kalan süre, toplam, "Siparişi onayla"); `/orders/:orderId` (ödemenin durumu, sonuçlanınca duran sorgulama). İki sayfa da giriş ister ve girişten sonra geri döner.
  - Idempotency (§6.2): Her kullanıcı eyleminin bir UUID'si var. Ağ hatası, zaman aşımı ve `502`–`504` sonrası en fazla iki otomatik tekrar ve elle tekrar aynı anahtarla gider; `Retry-After` beklenir. `Idempotent-Replayed: true` başarı sayılır.
  - Bağımsız kod incelemesi (`code-reviewer`): 1 yüksek, 2 orta, 5 düşük bulgu; hepsi düzeltildi. Yüksek olan: sayfa yenilendikten sonra tekrarlanan istek reddedilirse form kilitleniyordu. Orta olanlar: bekleyen tekrar, aynı ürünü satan başka bir kampanyaya gidebiliyordu; başarıdan hemen sonraki tıklama ikinci rezervasyon açabiliyordu. Her düzeltmenin testi, düzeltme geri alınınca düştü.
  - Görsel QA (`qa-expert`, 129 ekran görüntüsü): geçti, ortalama 4,46, en düşük 4,22 (rezervasyon, 360 px). 16 orta/düşük bulgunun hepsi düzeltildi; sonrasında yeniden puanlanmadı. Görüntüler: `frontend/screenshots/checkout` (132 PNG), `frontend/screenshots/storefront` (153 PNG); Git dışında.
  - Doğrulama: Commit içeriği ayrı bir klasöre çıkarılıp koşuldu: `typecheck`, `lint` (0 uyarı), `npm test` (27 dosya, 613 test), `build` → çıkış kodu 0.

### Kararlar
- Varsayım: Sonucu bilinmeyen rezervasyonun anahtarı ve adedi `sessionStorage`'da 30 dakika tutulur (kullanıcı, kampanya ve ürün başına); kayıp bir rezervasyonu bulacak başka bir endpoint yoktur.
- Varsayım: Ödeme `PENDING` iken 2, 5, sonra 10 saniyede bir sorulur ve 3 dakika sonra "Yenile"ye bırakılır; `UNKNOWN` iken 15 saniyede bir sorulur. Gizli sekmede sorulmaz.
- Component testlerinde bekleme sınırı 1 saniyeden 4 saniyeye çıkarıldı (`tests/setup.ts`): dosyalar paralel koşarken bir dosyanın ilk ekranı ara sıra 1 saniyeyi aşıyordu.

### Engeller ve riskler
- Rezervasyon yanıtı kaybolur ve hemen ardından oturum biterse yeni girişte yeni anahtar üretilir; ikinci bir rezervasyon mümkündür. Etkisini müşteri limiti ve rezervasyonun 10 dakikalık süresi sınırlar (`FrontendArchitecture.md` §6.2).
- Müşterinin sipariş listesi için endpoint yok; sayfa, adresini kaydetmeyi önerir.

### Sonraki adımlar
- DOC-004, FE-006, TEST-006, TEST-007.

---

## 2026-12-28 — DOC-004: demo senaryosu ve sunum akışı

### Görevler
- `DOC-004` — Status: TODO → DONE
  - Yapılan: `demo/demo.sh` ve sahneleri; ayrı Compose projesi (`flashforge-demo`, `127.0.0.1:18083`), veritabanı bellekte, parolalar her kurulumda rastgele. Sunum rehberi `documents/DemoScenario.md`.
  - Sahneler: normal akış (arayüz ve API), 300 müşteri ile 25 stokluk aşırı talep, sonucu belirsiz ödeme ve mutabakat, veritabanı kesintisi. Her sahne sonunda PASS/FAIL tablosu basar; kontrol başarısızsa komut hata koduyla biter.
  - Doğrulama: `bash demo/demo.sh all` dört kez baştan sona koşuldu; her koşuda 68/68 kontrol, çıkış kodu 0. Aşırı talepte 25 `201` ve 275 `409 INSUFFICIENT_STOCK`; kesintide üç `503` + `Retry-After` ve yaklaşık 6,1–6,2 sn'de toparlanma. Üç kasıtlı bozmada ilgili kontrol FAIL verdi. Rehberdeki ekran metinleri FE-004'ün son koduyla karşılaştırıldı.

### Kararlar
- Kesinti sahnesi PostgreSQL container'ını değil, içindeki süreci durdurur: veritabanı bellektedir ve container durursa veri gider.
- "Sağlayıcı ödemeyi geç tamamlar" adımının endpoint'i yoktur; script simülatörün kendi şemasındaki kaydı değiştirir. Rehber bunu açıkça söyler.

### Engeller ve riskler
- Demo yığınında mutabakat süreleri kısaltılmıştır (son tarih 40 sn, varsayılan 15 dk).
- Arayüz sahnesi, projenin başka bir Vite önizlemesi açıkken başlamayabilir; çözümü rehberin §6'sındadır.

### Sonraki adımlar
- FE-006, TEST-006, TEST-007, DOC-003, DOC-001.

---

## 2026-12-28 — FE-006: olay ve ödeme operasyon ekranları

### Görevler
- `FE-006` — Status: TODO → DONE
  - Yapılan: Olay ve ödeme listelerine hazır görünümler ("Yeniden denenecek", "İşlenemeyen"; "Sonucu belirsiz", "Gecikmiş"). Satır ayrıntısı, durumun ne demek olduğunu ve ne yapılabileceğini yazar. İşlenemeyen olay için "Yeniden işle", sonucu belirsiz ödeme için "Mutabakatı tetikle"; ikisi de onay dialogu ister. Genel bakışa olay ve ödeme durumlarının sayıları eklendi (mevcut liste endpoint'lerinden).
  - Yazma kuralları: İstekler bir kez gönderilir, kendiliğinden tekrarlanmaz. Yanıt gelmezse ekran sonucun bilinmediğini söyler ve güncel duruma yönlendirir. Süresi geçmiş ödemede dialog açıkça iptal ister ("Ödemenin iptali istensin mi?", kırmızı "İptal iste").
  - Bağımsız kod incelemesi (`code-reviewer`): onay; 1 orta, 5 düşük bulgu, hepsi düzeltildi. Orta olan: bir işlemin sonuç satırı, sonraki işlemin sonucu sanılabiliyordu.
  - Görsel QA (`qa-expert`): geçti, engelleyici ve yüksek bulgu yok. Operasyon ekranları 1280/768/360'ta 4,44 / 4,22 / 4,44; yönetimin geri kalanı 4,44 / 4,33 / 4,44. Operasyon ekranlarının 8 orta bulgusu düzeltildi ve 25 durumun görüntüsü yeniden alındı; yeniden puanlanmadı. Görüntüler: `frontend/screenshots/operations` (75 PNG), Git dışında.
  - Doğrulama: Commit içeriği ayrı bir klasöre çıkarılıp koşuldu: `typecheck`, `lint` (0 uyarı), `npm test` (28 dosya, 654 test), `build` → çıkış kodu 0.

### Kararlar
- Varsayım: "Temel metrikler" için genel bakıştaki sayılar yeterli kabul edildi. Prometheus endpoint'i dışarıya açık değildir ve arayüz ona bağlanmaz.
- `Filtreler` paneli artık 1280 px'in altında kapalı gelir: açıkken 768 px'te listeyi ilk ekranın dışına itiyordu.
- Tarayıcı, art arda iki Esc ile dialogu sormadan kapatabilir. İstek sürerken böyle kapanan dialog yeniden açılır.

### Engeller ve riskler
- Genel bakış 18 sayıyı 18 istekle alır; bir `503` hepsini tekrarlatır. Sayılar 10 saniye önbellekte kalır. Tek bir özet endpoint'i daha ucuz olur.
- Açık kalan görsel bulgular: 768 px'te kısa tarih iki satıra bölünür ve stok satırları yüksektir (orta); kampanya sayfasının yükleme iskeleti ve 360 px'teki uzun listeler (düşük).

### Sonraki adımlar
- TEST-006, TEST-007, DOC-003, DOC-001.

---

## 2026-12-28 — TEST-006: frontend component testleri

### Görevler
- `TEST-006` — Status: TODO → DONE
  - Yapılan: Component testleri her ekranla birlikte yazıldı (FE-001 – FE-007). Bu görevde kabul kriterinin ve `TestingStrategy.md` §6'nın her satırı gerçek bir testle eşlendi (kapsam tablosu §6'da). Tek boşluk kapatıldı: `UNKNOWN` ödemede "yeniden sipariş vermeyin" uyarısı artık test ediliyor.
  - Doğrulama: `npm test` → 28 dosya, 654 test; 0 hata, 0 atlanan. Dağılım: yönetim 116, giriş ve oturum 113, API istemcisi 99, rezervasyon ve sipariş 80, para/tarih/saklama 67, Storefront 56, tema 49, idempotent istek 30, diğer 44.
  - Testler React Testing Library ile davranışı doğrular; snapshot testi yoktur.

### Kararlar
- Testler `fetch` seviyesinde sahte backend kullanır (`frontend/tests/fakeBackend.ts`): istemci, CSRF ve tekrar kodu gerçek kalır. Gerçek backend ile uyumu TEST-007 doğrular.

### Engeller ve riskler
- 28.12.2026'da `auth.test.tsx` içindeki bir test bir kez nedeni bulunmadan düştü. Sonraki bütün tam koşularda geçti.

### Sonraki adımlar
- TEST-007, DOC-003, DOC-001.

---

## 2026-12-28 — TEST-007: Playwright E2E ana akışları

### Görevler
- `TEST-007` — Status: TODO → IN_PROGRESS (yeni CI job'ının ilk koşusu bekleniyor)
  - Yapılan: `frontend/e2e/tests` altında 21 senaryo; production derlemesi, gerçek backend ve gerçek PostgreSQL'e karşı koşar (`tests/e2e/stack.sh`, ayrı Compose projesi).
  - Kapsam: girişten onaylanan siparişe satın alma; kaybolan yanıtta ve çift tıklamada tek kayıt; stok, limit, parola ve rol retleri; çıkış; satın almanın yönetim listelerinde bulunması; filtre ve sıralama; ürün, stok ve kampanya yönetimi; olay replay'i; reddedilen, sonucu belirsiz ve mutabakatla sonuçlanan ödeme.
  - Doğrulama: `npm run test:e2e` art arda üç kez, FE-006'nın son haliyle: 21/21 (45, 39 ve 40 sn), çıkış kodu 0. Boş yığında da 21/21. `skip`, `only`, otomatik tekrar ve sabit bekleme yok. Yedi kasıtlı bozmanın yedisini de ilgili test yakaladı.
  - CI: `ci.yml`'ye ayrı `e2e` job'ı; 15 dakika sınırı, `contents: read`, secret yok, action'lar commit SHA'sına sabit.

### Kararlar
- Her test kendi ürününü ve kampanyasını oluşturur; testler birbirine bağlı değildir ve paralel koşar. Ödeme testleri ayrı ve sıralıdır, çünkü simülatör ayarı bütün backend için tektir.
- İki durumun endpoint'i yoktur (tutulan ödemenin sonucu, denemesi biten olay). Testler bunları izole veritabanında SQL ile hazırlar.
- Başarısız testin dosyaları CI'da saklanmaz: Playwright, sayfadaki alanların değerlerini de yazar.

### Engeller ve riskler
- E2E'de olmayanlar: süresi geçen ödemenin iptali, rezervasyon süresinin dolması, telefon genişliği, Chromium dışındaki tarayıcılar. İlk ikisi backend integration testlerindedir.
- FE-006 kaydındaki görüntü sayısına ek: 25 durumdan `reconcile: voided`, buton metni değiştiği için ilk koşuda alınamadı. Senaryo düzeltildi, görüntü sonra alındı.

### Sonraki adımlar
- CI sonucu, DOC-003, DOC-001.

---

## 2026-12-28 — DOC-003: benchmark ve test raporu

### Görevler
- `TEST-007` — Status: IN_PROGRESS → DONE
  - Doğrulama: yeni `e2e` job'ı GitHub'da ilk koşusunda geçti (koşu 52178942841), ama 14 dk 16 sn sürdü; sınır 15 dakikadır.
  - Kök neden: `playwright install --with-deps`, testlere gerekmeyen yazı tiplerini yavaş bir Ubuntu aynasından indirdi (22 MB, 10 dk 16 sn). `8a19cf5` ile yalnızca başsız Chromium indirilir; sonraki koşu 3 dk 3 sn sürdü (52180791835), testler 21/21.
- `DOC-003` — Status: TODO → DONE
  - Yapılan: `documents/TestReport.md`: ortam, commit, benchmark senaryoları ve sonuçları, hata ve kesinti testleri, bütün otomatik test sayıları, CI koşuları, sınırlamalar ve tekrar çalıştırma komutları.
  - Sayılar: 332 backend unit, 2.111 backend integration, 654 frontend, 21 E2E; 0 hata, 0 atlanan. Backend sayıları 28.12.2026 00:10'daki tam `./mvnw verify` koşusundandır; backend kodu o tarihten beri değişmedi.

### Kararlar
- Benchmark yeniden koşulmadı: rezervasyon transaction'ı son ölçümden (27.12.2026, `eef6a4e`) sonra değişmedi. Rapor hangi ölçümün hangi commit'te yapıldığını yazar.

### Engeller ve riskler
- `e2e` job'ı, Chromium'un sistem kütüphaneleri için GitHub imajındaki Chrome'a güvenir. İmajdan Chrome çıkarılırsa testler tarayıcıyı açamaz ve job hemen düşer.
- Bütün performans sayıları tek bir dizüstü bilgisayardandır. Ramp-up bir kez koşuldu. `benchmark.yml` GitHub'da hiç çalıştırılmadı.

### Sonraki adımlar
- DOC-001.

---

## 2026-12-28 — DOC-001: README kurulum ve demo adımları

### Görevler
- `DOC-001` — Status: TODO → DONE
  - Yapılan: README'nin kurulum bölümü baştan yazıldı: gereksinimler, `.env`, veritabanı, backend ve ilk hesaplar, frontend, ilk satış, testler, gözlemlenebilirlik, yük testleri, kapatma. Durum, yol haritası, klasör ağacı ve test sayıları güncellendi.
  - Doğrulama: Adımlar temiz bir klonda (`7b042a4`), ayrı bir Compose projesiyle uygulandı; geliştirme volume'üne dokunulmadı. Veritabanı, `demo` profiliyle backend, `npm ci` ve geliştirme sunucusu açıldı. İlk satış, geliştirme sunucusunun `/api` proxy'si üzerinden API istekleriyle yapıldı: ürün, stok, kampanya, yayınlama, rezervasyon, sipariş; sonuç `CONFIRMED` / `SUCCEEDED`. Gözlemlenebilirlik profilinde Grafana dashboard'u, Prometheus hedefi ve Tempo'daki trace'ler görüldü.
  - Sınır: Arayüz adımları elle tıklanmadı; aynı adımları TEST-007'nin yönetim ve satın alma testleri tarayıcıda yapar.

### Kararlar
- İlk `ADMIN` hesabı için yeni kod gerekmedi: `demo` profili hesapları `.env`'deki parolalarla oluşturur ve parola boşsa backend başlamaz. Depoda varsayılan parola yoktur.

### Engeller ve riskler
- Frontend için yayınlanan bir imaj yoktur; arayüz kaynak koddan çalıştırılır.

### Sonraki adımlar
- MVP görevleri tamamlandı. Kapsam dışı kalanlar: ADV-001 – ADV-003.

---

## 2026-12-28 — MVP düzeltme turu: dal kararı

### Kararlar
- **Dal istisnası:** `ProjectRules.md` §8 yeni dal açmayı yasaklar. Proje sahibi 28.12.2026'da bu düzeltme turu için istisna verdi: iş `fix/mvp-polish` dalında (`6e522f1`'den) yapılır, `main`'e push edilmez, PR açılmaz. Kural sonraki işler için geçerlidir.

---

## 2026-12-28 — Çift rezervasyon düzeltmesi

### Görevler
- `FE-004` (düzeltme) — Status: DONE (değişmedi)
  - Sorun: Rezervasyon yanıtı kaybolur ve tekrar gönderilmeden oturum biterse, `401` işleyicisi saklanan anahtarı da siliyordu. Yeniden giriş yapan müşteri yeni bir anahtarla ikinci bir rezervasyon oluşturabiliyordu.
  - Yapılan: Kendiliğinden biten oturumda anahtar sekmede kalır; aynı müşteri girince aynı anahtar gönderilir. Açık çıkışta (bütün sekmelerde) ve başka bir kullanıcı girince silinir. Kayıt kullanıcı kimliğine bağlıdır: kimlik eşleşmezse kullanılmaz.
  - Backend değişmedi: anahtar zaten kullanıcıya bağlı ve en az 24 saat saklanıyor (ADR-007). ADR değişikliği yoktur.
  - Doğrulama: frontend 663/663, E2E 22/22 (yeni senaryo: yanıt kaybolur, oturum düşer, yeniden giriş; 3 istek, tek anahtar, tek rezervasyon), tip ve lint temiz. Yeni testlerin dördü, düzeltme geri alınınca düştü; "herkesin anahtarı kalsın" bozması da iki testte yakalandı.

### Engeller ve riskler
- Sekme kapanırsa veya müşteri başka bir cihazdan devam ederse anahtar yoktur ve ikinci bir rezervasyon hâlâ mümkündür. Bilinçli olarak bu turun dışında bırakıldı (`FrontendArchitecture.md` §6.2).

---

## 2026-12-28 — Yük altında düşen giriş testi

### Görevler
- `TEST-006` (düzeltme) — Status: DONE (değişmedi)
  - Belirti: "opens the home page of the role and shows the user" testi bilgisayar meşgulken ara sıra düşüyordu (odak `main` yerine `body`'de).
  - Kanıt: Aynı adımı 120 kez ölçen geçici test (60 boşta, 60 işlemci yükü altında): başlık göründüğü anda odak 5 kez henüz gelmemişti; her seferinde 19–97 ms içinde geldi. Geçici test silindi.
  - Kök neden: Odak, sayfa çizildikten sonra çalışan bir React effect'iyle verilir (`MainContent.tsx`). Test, başlığı bekleyip odağı hemen kontrol ediyordu. Ürün hatası değildir.
  - Yapılan: Ekranın gelmesini bekleyip odağı hemen kontrol eden 22 yer, odağın gelmesini koşullu bekler (`waitFor`). Sabit süreli bekleme yoktur; odak hiç gelmezse test yine düşer.
  - Doğrulama: üç kontrol aynı anda çalışırken 663/663.

---

## 2026-12-28 — Sipariş listesi, kampanya listesi ve operasyon özeti

### Görevler
- `ORD-002`, `OPS-001`, `DOC-002` (ek) — Status: DONE (değişmedi)
  - Yapılan: `GET /orders` (müşterinin kendi siparişleri), `GET /admin/campaigns` (taslak ve bitmiş dahil bütün kampanyalar) ve `GET /admin/operations/summary` (durum başına sayılar). Migration yoktur.
  - Yetki: `GET /orders` müşteriyi yalnızca oturumdan alır; başkasının siparişi ne satırda ne toplamda görünür, `customerId` parametresi `400` alır. Diğer ikisi `ADMIN` ister (`401` / `403` testli).
  - Bağımsız inceleme yüksek veya orta bulgu vermedi. Dört düşük bulgu düzeltildi: snapshot ve sıralama testleri gerçek hatayı yakalayacak hale geldi, belgede iki satır netleşti.
  - Doğrulama: tam `verify` 334 unit ve 2.152 integration, 0 hata. İnceleme sonrası değişen üç test sınıfı ayrıca çalıştırıldı (47 test, 0 hata). Bozulan kopyada (izolasyon kaldırıldı, iki sıralama kolonu değiştirildi) yeni testler düştü.

### Kararlar
- Özet operations modülündedir ama başka modülün tablosunu okumaz: her modül kendi sayısını `StatusCounts` arayüzüyle verir (`Architecture.md` §4). Modül döngüsü oluşmaz, ADR değişmez.

---

## 2026-12-28 — Yönetim: tek istekli genel bakış ve tam kampanya listesi

### Görevler
- `FE-005`, `FE-006` (ek) — Status: DONE (değişmedi)
  - Yapılan: Genel bakış 18 liste isteği yerine tek özet isteği gönderir; sayılar aynı ana aittir. Kampanya sayfası taslak, yaklaşan, aktif ve bitmiş bütün kampanyaları durum filtresi, sıralama ve sayfalamayla listeler.
  - Kaldırılan: "Son açılanlar", "Kimlikle aç" ve bunların tarayıcı deposu. Liste her kampanyayı gösterdiği için gerekmez.
  - Doğrulama: frontend 660/660, E2E 22/22 (taslak ve bitmiş kampanya filtresi dahil), tip ve lint temiz.

---

## 2026-12-28 — Müşteri: "Siparişlerim" sayfası

### Görevler
- `FE-004` (ek) — Status: DONE (değişmedi)
  - Yapılan: `/orders` sayfası müşterinin siparişlerini en yeniden eskiye, sayfa başına 10 kayıtla listeler; menüde ve alt bilgide "Siparişlerim" bağlantısı vardır. Yükleniyor, boş, hata, yoğunluk ve sayfa sonrası durumları vardır. Sipariş sayfasındaki "adresini kaydedin" notu kalktı.
  - Doğrulama: frontend 669/669, E2E 22/22 (satın alma senaryosu siparişe listeden yeniden ulaşır), tip ve lint temiz.
  - Sınır: Liste açık kalırken ödeme sonucunu kendiliğinden yenilemez; sayfaya dönünce veya sekme öne gelince yenilenir. Anlık durum sipariş sayfasındadır.

---

## 2026-12-28 — Rezervasyon anahtarı: bağımsız incelemenin bulguları

### Görevler
- `FE-004` (düzeltme) — Status: DONE (değişmedi)
  - Orta bulgu: Anahtarın 30 dakikalık süresi ilk denemeden sayılıyordu. Müşteri geç bir tekrar gönderip yanıtı kaybederse anahtar hemen geçersiz oluyor, dönüşte ikinci bir rezervasyon mümkün oluyordu. Süre artık son gönderimden sayılır.
  - Düşük bulgu: Başka sekmedeki çıkıştan hemen sonra yapılan tekrar, silinen anahtarı geri yazabiliyordu. Çıkış mesajı artık bu sekmede de oturumu hemen kapatır.
  - Doğrulama: yeni testlerin her biri kendi düzeltmesi çıkarılınca düştü.

### Engeller ve riskler
- Başka sekmede farklı müşteri girişi ile bu sekmenin haberi arasındaki kısa aralık bilinen sınırdır (`FrontendArchitecture.md` §6.2). Tam çözüm API sözleşmesini değiştirir, bu turda yapılmadı.

---

## 2026-12-28 — Toparlanma ölçümündeki yanıtsız istek

### Görevler
- `PL-005` (düzeltme) — Status: DONE (değişmedi)
  - Bulgu: 27.12.2026'daki başarısız toparlanma koşusu başladıktan 26 sn sonra bilgisayar uykuya geçmiş (Windows olay günlüğü: 18:59:19 – 19:12:04). 15 sn'lik istek süresinin uykuda dolduğu bundan çıkarıldı; doğrudan kaydı yok. Sonraki 109 istekte tekrarlamadı.
  - Yapılan: `tests/performance/recovery.sh` yanıtsız kalan isteğin curl çıkış kodunu ve süresini yazar. Ölçüm sırasında uykunun kapatılması gerektiği `tests/performance/README.md`'ye eklendi, `PerformanceBaseline.md` §9.3 düzeltildi.

---

## 2026-12-29 — Görsel QA düzeltmeleri

### Görevler
- `FE-003` – `FE-006` (düzeltme) — Status: DONE (değişmedi)
  - Yapılan: 768 px'te tarih ve saat tek satırda kalır; telefonda kayıt kartları kısaldı (stok sayfası 4.220 → 3.035 px); yükleniyor görünümleri gelen sayfanın biçimindedir; üst menü seçili sayfaya göre kaymaz; kampanya listesinde "Planlanan bitiş" ve yaklaşan kampanyanın başlangıcı görünür.
  - Bağımsız görsel QA iki turda yapıldı. İlk turdaki 6 orta ve 10 düşük bulgudan ikisi bilinçli olarak değiştirilmedi. İkinci tur iki orta bulgu verdi (telefonda bölünen tarih, taslak iskeletindeki ürün bölümü); ikisi de düzeltildi.
  - Puanlar: vitrin 4,33; teklifler, rezervasyon, sipariş, Siparişlerim 4,44; genel bakış 4,50; ürünler ve kampanyalar 4,33; stok ve kayıt listeleri 4,44; işlem pencereleri 4,67 (ilk turdan). Her boyutta en az 4; geçme koşulu (ortalama 4,2, her boyut 4) sağlandı.
  - Doğrulama: frontend 672/672, E2E 22/22 (yeni ağ sınırlarıyla kurulan backend imajına karşı), tip ve lint temiz. 232 ekran durumu 360, 768 ve 1280 px'te yakalandı; görüntüler Git dışındadır.

### Kararlar
- "Siparişlerim" iskeleti 5 satır kalır: müşterilerin çoğunun az siparişi vardır.

### Engeller ve riskler
- Açık düşük bulgular: liste iskeletleri telefonda satır başına birkaç px farklıdır; "yeniden deneniyor…" satırı altındaki panele yakın durur; teklif kartları komşu kart uzayınca altta boşluk bırakır.

---

## 2026-12-28 — Cevap vermeyen veritabanında bekleme sınırı

### Görevler
- `BE-006`, `TEST-009` (ek) — Status: DONE (değişmedi)
  - Bulgu: Veritabanı bağlantıları kapatmadan donarsa istekler süresiz bekliyordu. Yaklaşık 20 sn'lik donmada yoldaki 72 isteğin 72'si 15 sn'den uzun, en çok 26,9 sn bekledi. Sunucudaki zaman aşımları bu durumda çalışmaz; sürücünün ağ beklemesi sınırsızdı.
  - Yapılan: Üç havuza `connectTimeout` ve `socketTimeout` eklendi (HTTP 3/7 sn, worker 5/20 sn, simülatör 2/5 sn); HTTP havuzunda bağlantı doğrulama 1 sn ile sınırlandı.
  - Ölçüm: 7 sn ayarıyla yoldaki 24 isteğin 22'si `503` aldı, en uzun bekleme 13,1 sn. Donmayla yapılan 10 turda kayıp veya çift rezervasyon yok.
  - Test: `chaos/DatabaseFreezeIT` (X-08, X-09) kendi veritabanı container'ını dondurur; container test bitince, hata olunca veya en geç 60 sn sonra yeniden çalışır. Hedefli koşuda X-08 art arda 10 kez geçti. `socketTimeout` kaldırılınca iki test de düştü.
  - Doğrulama: tam `verify` 334 unit ve 2.161 integration, 0 hata, 0 atlanan (29.12.2026 00:06). Yardımcı sınıf sonra düzeltildiği için donma ve havuz testleri son hâliyle ayrıca koşuldu (7 test), kesinti testleri de tekrarlandı; 0 hata. Bağımsız inceleme yüksek veya orta bulgu vermedi; iki düşük bulgu düzeltildi (güvenlik zamanlayıcısı ancak container çalışınca kapanır, worker zaman aşımının sınırı `application.yaml`'da yazar).

### Kararlar
- ADR-011'e "Cevap vermeyen veritabanı" eki yazıldı. Onay: proje sahibi, 28.12.2026.
- **Dal:** Proje sahibi 28.12.2026'da bundan sonra yalnızca `main` üzerinde çalışılmasını istedi. `fix/mvp-polish`, `main`'e fast-forward edildi (`a97f788`) ve yerelde ve GitHub'da silindi. Aynı gün verilen `ProjectRules.md` §8 istisnası böylece bitti.

### Engeller ve riskler
- Ölçümde yoldaki 24 istekten 2'si `503` yerine yarım yanıt aldı. İstemci bunu ağ hatası sayar ve aynı anahtarla tekrarlar.

---

## 2026-12-29 — v1.0.0 yayını

### Görevler
- `DOC-005` — v1.0.0 yayını — Status: IN_PROGRESS → DONE
  - Yapılan: Arayüz için imaj (`frontend/Dockerfile`, nginx: `/api` aynı origin, güvenlik başlıkları), Compose'da `web` servisi, tek komutla çalıştırma (`bash demo/demo.sh start`; eski `ui` komutunun yerini aldı), README'de ekran görüntüleri, ölçümler ve mimari şema, sürüm `1.0.0`, CI'da arayüz imajı adımı.
  - Gizli bilgi taraması: gitleaks (ağ kapalı), `main`'in 81 commit'i, bulgu yok.
  - Doğrulama: CI (`AGENTS.md` uyarınca tam koşular GitHub Actions'ta); yerelde `demo.sh start` boş yığında 3 dk 20 sn, gerçek tarayıcıda giriş ve satın alma, konsol hatası yok.

### Kararlar
- İlk commit'in yazar bilgisindeki kişisel e-posta adresi olduğu gibi kalır; geçmiş yeniden yazılmaz (proje sahibi, 29.12.2026).
- Depo gizli kalır; herkese açma ayrıca onay ister.

### Engeller ve riskler
- Arayüz imajı HTTP sunar. İnternete açmadan önce TLS, `prod` profili ve giriş denemesi sınırı gerekir.

---

## 2026-12-29 — v1.0.0 ve v1.1.0 yayını

### Görevler
- `DOC-005` — v1.0.0 yayını — Status: DONE (ek)
  - Yapılan: İmzalı `v1.0.0` etiketi `9f86d8f` üzerinde; GitHub sürüm sayfası README düzeninde, Türkçe. Arayüz imajı da GHCR'de yayınlanır (`flash-forge-frontend`).
  - Doğrulama: `9f86d8f` için `ci` ve `publish-package` yeşil; iki imaj da `latest` ve `sha-9f86d8f` etiketleriyle gönderildi.
- `DOC-006` — v1.1.0 yayını — Status: IN_PROGRESS → DONE
  - Yapılan: Windows'ta çift tıklayarak çalıştırma (`başlat.bat`): Docker Desktop kapalıysa açar, `demo.sh start` çalıştırır, arayüzü tarayıcıda gösterir; D tuşu durdurur. Git Bash'i kendisi arar, çünkü Windows'ta `bash` komutu çoğunlukla WSL'i açar.
  - Doğrulama: Docker'ın ve `demo.sh`'ın yerine geçen denemelerle 11 durum (Docker kapalı, açılmıyor, kurulu değil; Git Bash yok; boşluklu ve Türkçe karakterli klasör; başlatma ve durdurma hatası). Gerçek yığınla açma, çalışırken yeniden açma ve D ile durdurma. Kapalı bir Docker Desktop'ın gerçekten açılması denenmedi.

- `ADV-003` — Multi-instance worker testleri — Status: TODO → DONE
  - Yapılan: `tests/multi-instance`: tek PostgreSQL'de üç uygulama kopyası; ikisi elinde iş varken `SIGKILL` ile öldürülür. CI'da ayrı job (`multi-instance`). Uygulama kodu değişmedi.
  - Bulgu: Uygulamada hata çıkmadı. Bağımsız inceleme testte iki sorun buldu ve düzeltildi: iptal süresinin sınırına denk gelen ödeme 4–6 dakika ertelendiği için test bazen haksız yere düşebilirdi (`void-retry-interval`); yeniden denenen bir olay sonda fark edilmiyordu.
  - Doğrulama: CI, `multi-instance` job'ı; eşleme `TestingStrategy.md` §8'de.
- `ENV-006` — CI — Status: DONE (ek)
  - Yapılan: `e2e` job'ı `compose.yaml`'ı `app` profiliyle de açar; bu yol daha önce hiç çalıştırılmamıştı. README'deki CI rozetleri GitHub'ın kendi rozetleriyle değiştirildi, çünkü depo gizliyken shields.io "repo or workflow not found" gösteriyordu.

### Kararlar
- `başlat.bat` v1.0.0'a değil v1.1.0'a girer (proje sahibi, 29.12.2026).
- `ADV-003` onaylandı; v1.0.0 etiketine girmez (proje sahibi, 29.12.2026).
- CI yeşil olunca v1.1.0 yayınlanır (proje sahibi, 29.12.2026).

### Engeller ve riskler
- Çoklu kopya testi doğruluğu sınar. Kopya sayısıyla hızın nasıl değiştiği ölçülmedi.

---

## Yeni kayıt şablonu

Her yeni kayıt bu bölümün üstüne veya sonuna tarih başlığıyla eklenebilir. Eski kayıtların içeriği silinmez.

```markdown
## YYYY-MM-DD — Kısa başlık

### Görevler
- `TASK-ID` — Status: IN_PROGRESS → DONE
  - Yapılan: ...
  - Doğrulama: test adı / komut / kanıt ...

### Kararlar
- ...

### Engeller ve riskler
- ...

### Sonraki adımlar
- ...
```
