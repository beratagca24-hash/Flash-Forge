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
