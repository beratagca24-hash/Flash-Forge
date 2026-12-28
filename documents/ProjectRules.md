# FlashForge — Project Rules

**Doküman durumu:** Taslak / Planlama  
**Sürüm:** 0.3\
**Son güncelleme:** 21.12.2026

Bu kurallar geliştirme boyunca tutarlılığı, test edilebilirliği ve bakım kolaylığını korumak için uygulanır. Bir kural değiştirilecekse gerekçesi bu dosyada ve gerekiyorsa ADR'de belirtilir.

## 1. Genel çalışma ilkeleri

1. Önce gereksinim ve kabul kriteri, sonra kod yazılır.
2. Gereksiz teknoloji, soyutlama veya mimari karmaşıklık eklenmez.
3. İş kuralları controller/UI katmanına konulmaz.
4. Stok doğruluğunun tek otoritesi PostgreSQL'dir.
5. Kritik davranışlar yalnızca manuel demo ile değil otomatik testlerle doğrulanır.
6. Ölçüm olmadan performans iyileştirmesi iddiasında bulunulmaz.
7. Her anlamlı değişiklik ilgili dokümana yansıtılır.

## 2. Mimari kurallar

- Backend ilk sürümde Modular Monolith olacaktır.
- Modüller kendi domain ve application sorumluluklarını korur.
- Bir modülün iç repository/entity sınıfları başka modüller tarafından doğrudan kullanılmaz; modüller tanımlı application/service arayüzleri üzerinden iletişim kurar.
- Controller yalnızca HTTP giriş/çıkış, temel doğrulama ve use-case çağrısından sorumludur.
- Domain/business logic controller içinde yazılmaz.
- Veritabanı transaction sınırı application/use-case katmanında açıkça belirlenir.
- **JPA / JDBC sınırı (ADR-011):**
  - JPA yalnızca `products`, `campaigns`, `campaign_products` ve `users` için kullanılır.
  - `inventory`, `reservations`, `reservation_items`, `orders`, `order_items`, `payment_attempts`, `customer_campaign_quotas`, `idempotency_records`, `outbox_events`, `audit_logs` ve `payment_simulator.*` tablolarına **yalnızca JDBC** ile yazılır.
  - **Aynı tabloya hem JPA hem JDBC ile yazılmaz.**
  - Aynı transaction'da JPA yazımından sonra JDBC çalışacaksa önce `flush()` çağrılır. Bu davranış integration testle kanıtlanır.
- **Admin yazma endpoint'leri:** Authentication ve `ADMIN` yetkilendirmesi (SEC-003) tamamlanmadan hiçbir Admin yazma endpoint'i açılmaz.
- **Dış çağrılar:** Dış servis veya ödeme simülatörü çağrısı **hiçbir zaman** açık bir DB transaction'ı içinde yapılmaz.
- **Durum geçişleri:** Yalnızca `Architecture.md` §6.0'daki tabloya göre ve koşullu UPDATE ile yapılır. Yeni bir geçiş önce tabloya ve ilgili ADR'ye eklenir.
- Modüller arası senkron çağrı ile Outbox event kullanımı, tutarlılık ihtiyacına göre seçilir ve gerekçelendirilir.

## 3. Backend kodlama kuralları

- **Sahiplik (SEC-003):** Müşteri kimliği yalnızca `CurrentUser`'dan alınır. Müşteri verisini okuyan veya değiştiren repository metodu principal ID'yi parametre olarak alır ve `WHERE` koşuluna `customer_id = :principalId` ekler. Eşleşmeyen kayıt `403` değil `404` döner.

- Java için standart Java naming conventions uygulanır.
- Sınıf ve record isimleri `PascalCase`; metot ve değişkenler `camelCase`; sabitler `UPPER_SNAKE_CASE` kullanır.
- Paket isimleri küçük harfli ve anlamlı olur.
- DTO, Entity, Repository, Service ve Controller sorumlulukları birbirine karıştırılmaz.
- Entity doğrudan API response olarak dönülmez.
- API request/response DTO'ları kullanılır.
- Para değerleri `float` veya `double` ile tutulmaz; `BigDecimal` ve açık currency bilgisi kullanılır.
- Tarih/saat değerleri backend'de UTC ve timezone-aware biçimde yönetilir; API'de ISO-8601 formatı kullanılır.
- Kritik sayısal ve domain kuralları magic number olarak dağınık biçimde yazılmaz; konfigürasyon veya isimli sabit kullanılır.
- Exception'lar anlamlı biçimde ele alınır; boş `catch` bloğu bırakılmaz.
- **İş hataları:** `BusinessException extends RuntimeException` sınıfından türer. Transaction içinde exception yakalanıp yutulmaz.
- **Transaction annotation'ı:** Komut use case'leri `@CommandTransaction` kullanır (READ COMMITTED, `rollbackFor = Exception.class`). Çıplak `@Transactional` yalnızca salt okuma sorgularında kullanılır.
- **`@Transactional` sınırı:** Yalnızca public bean metodlarındadır; aynı sınıf içinden yapılan çağrılara (self-invocation) güvenilmez.
- **Müşteri kimliği:** Yalnızca `CurrentUser` / `SecurityContext` üzerinden alınır. Request body, query veya header'daki müşteri kimliği kullanılmaz.
- Loglarda parola, token, kart bilgisi veya hassas kişisel veri tutulmaz.
- SQL parametreleri bind edilir; string birleştirerek kullanıcı girdisi SQL'e eklenmez.

## 4. Veritabanı kuralları

- Şema değişiklikleri Flyway migration dosyalarıyla yapılır; uygulama açılışında otomatik şema üretimi production ayarında kullanılmaz.
- Migration dosyaları uygulandıktan sonra geçmiş migration dosyaları değiştirilmez; düzeltme yeni migration ile yapılır.
- Flyway sürüm numarası önceden ayrılmaz ve atlanan numara sonradan doldurulmaz. Yeni migration, depodaki en yüksek sürümün bir fazlasını alır (`V3`'ten sonra `V4`). `outOfOrder` açılmaz. Numara çakışırsa henüz push edilmemiş migration yeniden numaralandırılır.
- Foreign key, unique, check ve not-null kısıtları mümkün olduğunca veritabanında tanımlanır.
- Stok güncellemesi uygulama tarafında yalnızca `read -> calculate -> write` şeklinde yapılmaz; atomik koşullu SQL/locking ve constraint kullanılır.
- Transaction süresi kısa tutulur; kullanıcı veya harici servis yanıtı beklenirken transaction açık tutulmaz.
- **İzolasyon:** Kritik transaction'lar READ COMMITTED'dır. İzolasyon seviyesi bir ADR olmadan değiştirilmez (ADR-011). Çok modüllü salt okunur sorgular REPEATABLE READ snapshot'ı kullanabilir (ADR-011 Ek, 22.12.2026).
- **Kilit sırası:** Birden fazla tabloda mevcut satır kilitleyen her transaction şu sıraya uyar:
  `idempotency_records` → `payment_attempts` → `orders` → `reservations` → `customer_campaign_quotas` → `inventory` → `outbox_events`.
  Aynı tablodaki birden fazla satır birincil anahtar veya `product_id` sırasıyla kilitlenir (`Architecture.md` §8).
- **Zaman kaynağı (ADR-009):**
  - Durum kararlarında ve kalıcı zaman damgalarında PostgreSQL sunucu saati kullanılır.
  - Kilitli satır kararları ve yazılan zamanlar `clock_timestamp()`, tarama ve claim sorguları `statement_timestamp()` kullanır.
  - **`now()` / `CURRENT_TIMESTAMP` kullanılmaz.**
  - Zamana bağlı karar veren bir komut önce satırı kilitler, sonra karşılaştırmayı yapar.
- **Worker'lar (ADR-010):**
  - Dış çağrı yapmayan worker'lar her kaydı tek bir transaction'da `FOR UPDATE SKIP LOCKED` ile işler.
  - Dış çağrı yapan worker'lar kalıcı lease (`locked_by`, `locked_at`, `locked_until`) ve fencing token kullanır. Her claim tek bir kayıt alır; batch claim yapılmaz.
  - Lease yalnızca dış çağrıdan hemen önce, token ve süre kontrollü tek bir UPDATE ile yenilenir. Yenileme `0` satır etkilerse dış çağrı yapılmaz. Heartbeat yoktur.
  - Lease altında yapılan her yazım `locked_by = :leaseToken` koşulunu taşır; `0` satır → rollback, sonuç atılır.
  - Lease süresi ≥ istemci timeout'u + bir transaction bütçesi + pay (çağrı başına; ADR-010 §3).
  - Bir ödeme isteği, gönderim kaydı (`authorization_started_at`) commit edilmeden gönderilmez. Gönderilmemiş bir ödeme otomatik olarak `UNKNOWN` yapılmaz veya void edilmez.
- **Geçici DB hataları:** Yalnızca `40P01`, `40001` ve `55P03` için ve transaction sınırının dışından tekrar denenir (en fazla 3 deneme). Diğer hatalar tekrar denenmez.
- **Idempotency kayıtları** yalnızca ortak `IdempotentCommandExecutor` üzerinden yazılır.
- **Polimorfik referanslar** (ör. `outbox_events.aggregate_id`) için foreign key tanımlanmaz; değer kümesi `CHECK` kısıtıyla sınırlanır.
- Indexler sorgu ve execution plan ihtiyacına göre eklenir; her kolona refleks olarak index konulmaz.
- Büyük veri ve kritik sorgular için `EXPLAIN (ANALYZE, BUFFERS)` sonuçları gerektiğinde dokümante edilir.
- H2 gibi farklı bir veritabanı, PostgreSQL'in locking/concurrency davranışının yerine test amacıyla kullanılmaz.

## 5. Frontend kuralları

- React component'leri küçük, tek sorumluluklu ve tekrar kullanılabilir tasarlanır.
- TypeScript'te mümkün olduğunca `strict` ayarları açık tutulur; gerekçesiz `any` kullanılmaz.
- API/server state TanStack Query ile; geçici UI state React state/context ile yönetilir.
- API çağrıları component içine dağılmaz; ortak API client ve feature API katmanı kullanılır.
- Loading, empty, success, validation error, network error ve permission denied durumları tasarlanır.
- Storefront ve Admin ayrı layout/route alanlarına sahip olur.
- Admin route guard tek başına güvenlik sayılmaz; backend yetki kontrolü zorunludur.
- `VITE_` ile başlayan ortam değişkenleri public kabul edilir; secret içermez.
- Tasarım token'larının tek çalışma zamanı kaynağı `frontend/src/styles/theme.css` olur. `variables.css` ile aynı token'lar ikinci kez yüklenmez.
- Storefront görsel referansı `documents/Design/DESIGN.md` dosyasıdır; Admin arayüzü için veri yoğunluğuna uygun ayrı kurallar uygulanır.

## 6. API kuralları

- API prefix `/api/v1` olur.
- JSON request/response kullanılır.
- Hatalar tutarlı bir Problem Details benzeri formatta döndürülür.
- Liste endpoint'lerinde pagination, filtreleme ve sıralama davranışı açıkça belirtilir.
- Kritik create/command endpoint'leri için idempotency gereksinimi tanımlanır.
- API response'larında entity/database iç yapısı ifşa edilmez.
- Breaking API değişiklikleri dokümantasyon ve gerekiyorsa API version kararıyla yapılır.

## 7. Test kuralları

- Her yeni business rule için en az bir unit test yazılır.
- Repository/transaction/locking davranışı PostgreSQL Testcontainers ile integration test edilir.
- Kritik concurrency testleri gerçek PostgreSQL ile çalıştırılır.
- Testler birbirinin çalıştırılma sırasına veya ortak kalıcı veriye bağlı olmaz.
- **Zaman bağımlı testler:** Zaman alanları DB saatine göreli kurulur ve sınır geçişleri Awaitility ile beklenir. `Thread.sleep` kullanılmaz. Backoff, jitter ve TTL gibi saf hesaplamalar, enjekte edilen rastgelelik kaynağıyla unit test edilir. Uygulama `Clock`'u kalıcı zaman kararlarını sahte zamana bağlamak için kullanılmaz (ADR-009).
- Hata senaryoları (rollback, timeout, retry, worker restart) test edilir.
- Bir görev, kabul kriterleri ve ilgili testler geçmeden `DONE` yapılamaz.

## 8. Git ve branch kuralları

- Geliştirme doğrudan `main` branch'i üzerinde yapılır; yeni branch açılmaz (21.12.2026, proje sahibinin kararı). Tek istisna, CI doğrulaması için geçici `ci/<konu>` dalıdır (29.12.2026, `AGENTS.md`).
- `main` her zaman build/test aşamasından geçebilir durumda tutulur.
- Testler başarılı olmadan `main`'e commit girmez: backend `./mvnw verify`, frontend build, test ve lint. Bu koşular GitHub Actions'ta yapılır (29.12.2026, `AGENTS.md`).
- Her commit imzalı olmalıdır (commit signing zorunlu).
- Force push yapılmaz; `main` geçmişi yeniden yazılmaz. Hata, yeni bir commit ile düzeltilir.
- Commit mesajları Conventional Commits biçiminde yazılır: `feat:`, `fix:`, `test:`, `docs:`, `refactor:`, `build:`, `ci:`. Tür ve kapsam (`feat(campaign):`) anahtar kelime olarak İngilizce kalır; açıklama ve gövde Türkçe yazılır (22.12.2026).
- Bir commit mümkün olduğunca tek bir mantıksal değişikliği temsil eder.
- Secret, `.env`, kişisel veri, build çıktısı ve IDE kişisel ayarları Git'e eklenmez.

## 9. Dokümantasyon ve iş takibi

- Her görev `ProjectToDoList.md` içinde benzersiz ID alır.
- Görev başlarsa `TODO -> IN_PROGRESS`; engellenirse `BLOCKED`; kabul kriterleri tamamlanırsa `DONE` yapılır.
- Her durum değişikliği tarih ve kısa açıklamayla `ProjectLog.md` dosyasına eklenir.
- Log append-only tutulur; eski kayıtlar silinmez.
- Önemli teknoloji/mimari seçimleri ADR ile kaydedilir.
- Endpoint, tablo, modül veya iş kuralı değişikliği ilgili teknik dokümanda güncellenir.

## 10. Definition of Done (DoD)

Bir görev ancak aşağıdaki maddeler uygulanabilir olduğu ölçüde tamamlandığında `DONE` olur:

- [ ] Kabul kriterleri karşılandı.
- [ ] Kod ilgili mimari ve naming kurallarına uyuyor.
- [ ] İlgili unit/integration/E2E testleri eklendi ve geçti.
- [ ] Hata ve sınır durumları ele alındı.
- [ ] Güvenlik ve loglama etkisi kontrol edildi.
- [ ] İlgili dokümantasyon güncellendi.
- [ ] Build ve kalite kontrolleri başarılı.
- [ ] Değişiklik Git'e anlamlı commit ile kaydedildi.

## 11. Güvenlik ilkeleri

- Gerçek kart numarası, CVV veya ödeme sırrı toplanmaz/saklanmaz.
- Secret'lar environment/secret manager üzerinden sağlanır; repository'ye yazılmaz.
- Admin işlemleri backend'de yetkilendirilir ve önemli stok düzeltmeleri audit log ile izlenir.
- Girdi doğrulaması hem frontend'de kullanıcı deneyimi için hem backend'de güvenlik/doğruluk için yapılır.
- **Authentication modeli (ADR-012 — Accepted):** Session cookie (`HttpOnly`, `SameSite=Lax`, production'da `Secure`), `CookieCsrfTokenRepository` ve aynı origin (CORS yok).
- **Sahiplik:** Müşteri kayıtlarına erişimde sahiplik koşulu SQL'de uygulanır. Kayıt kullanıcıya ait değilse `404` döner.
- **Admin'in ödeme yetkisi:** Admin, ödemeyi elle `FAILED` yapamaz ve stoğu elle serbest bırakamaz. Ödemeyle ilgili tek manuel işlem mutabakatı tetiklemektir.
- Hata yanıtları stack trace veya dahili SQL detaylarını dışarı vermez.
