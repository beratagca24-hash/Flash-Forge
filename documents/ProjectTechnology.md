# FlashForge — Project Technology

**Doküman durumu:** Taslak / Planlama  
**Sürüm:** 0.4 (21.12.2026: worker lease modeli ve DLQ kurtarma kuralı güncellendi)  
**Son güncelleme:** 24.12.2026 (BE-004: springdoc-openapi 3.3.1)  
**Dokümantasyon dili:** Türkçe  
**Ürün:** FlashForge — High-Concurrency Commerce Engine

> Bu doküman FlashForge için seçilen, önerilen ve sonraki aşamalara bırakılan teknolojileri kaydeder. Sürüm numaraları 21.12.2026 tarihinde kontrol edilen başlangıç tabanıdır. Geliştirme ortamı kurulurken uyumluluk yeniden doğrulanacak ve kesin bağımlılıklar build dosyalarına/lock dosyalarına sabitlenecektir.

## 1. Teknoloji seçimi ilkeleri

1. Bir teknoloji yalnızca belirli ve açıklanabilir bir gereksinimi karşılıyorsa projeye eklenir.
2. Teknoloji popüler olduğu veya CV'de iyi göründüğü için tek başına seçilmez.
3. İlk sürümde mümkün olan en az sayıda altyapı bileşeniyle doğru çalışan bir sistem kurulur.
4. Stok doğruluğunun tek otoritesi PostgreSQL olacaktır. Redis stok verisinin doğruluk kaynağı olmayacaktır.
5. Her önemli teknoloji kararı, alternatifi ve gerekçesiyle `documents/ADR/` altında kaydedilebilir.
6. Kesin sürümler Maven bağımlılık yönetimi ve `package-lock.json` ile sabitlenir. Otomatik büyük sürüm güncellemeleri yapılmaz.
7. Geliştirme sırasında yeni kararlı sürüm çıkarsa doğrudan yükseltme yapılmaz; uyumluluk, test ve migration etkisi değerlendirilir.

## 2. Mimari yaklaşım

| Karar | Seçim | Durum | Gerekçe |
|---|---|---|---|
| Backend mimarisi | Modular Monolith | ACCEPTED | İlk sürümde dağıtık sistem karmaşıklığı eklemeden modül sınırlarını ve domain kurallarını doğru kurmak. |
| Frontend mimarisi | Tek React SPA, iki ayrı arayüz alanı | ACCEPTED | Storefront ve Admin ayrı route/layout kullanır; ortak API istemcisi, tipler ve build altyapısı paylaşılır. |
| API mimarisi | REST + JSON | ACCEPTED | Tarayıcı istemcisi ve Spring Boot arasında yalın, anlaşılır sözleşme. |
| Ana veri kaynağı | PostgreSQL | ACCEPTED | Stok, rezervasyon ve sipariş tutarlılığı için transaction ve ilişkisel kısıtlar. |
| İlk event işleme | Transactional Outbox + PostgreSQL worker | ACCEPTED | İş verisi ile event kaydının aynı transaction içinde tutulması ve ek broker olmadan dayanıklılık. |
| Gerçek ödeme | Kapsam dışı | ACCEPTED | Proje ödeme sağlayıcısı entegrasyonu değil, sipariş/stok/ödeme akışlarının güvenilir backend tasarımı üzerinedir. Ödeme simüle edilir. |

## 3. Backend teknolojileri

| Teknoloji | Başlangıç sürümü / ailesi | Kullanım amacı | Durum |
|---|---|---|---|
| Java | 25 LTS | Ana backend dili | ACCEPTED |
| Spring Boot | 4.2.x | Uygulama çatısı, konfigürasyon ve bağımlılık yönetimi | ACCEPTED |
| Spring Web MVC | Spring Boot 4.2.x ile uyumlu sürüm | REST endpoint'leri | ACCEPTED |
| Maven Wrapper | Projede sabitlenecek Maven 3.x | Build ve dependency management | ACCEPTED |
| Spring Data JPA | Spring Boot BOM tarafından yönetilen uyumlu sürüm | Yalnızca `products`, `campaigns`, `campaign_products` ve `users` CRUD'u (ADR-011) | ACCEPTED (kapsam ADR-011 ile kabul edildi) |
| Hibernate ORM | Spring Boot BOM tarafından yönetilen uyumlu sürüm | JPA implementasyonu; `ddl-auto=validate`, `open-in-view=false` | ACCEPTED |
| Spring JDBC / JdbcClient | Spring Boot BOM tarafından yönetilen uyumlu sürüm | Stok, rezervasyon, sipariş, ödeme, kota, idempotency, outbox ve audit tabloları (yalnızca JDBC) | ACCEPTED (kapsam ADR-011 ile kabul edildi) |
| PostgreSQL | 18.x | Primary relational database; durum kararlarında tek zaman kaynağı (ADR-009) | ACCEPTED |
| HikariCP | Spring Boot varsayılanı / BOM | Üç ayrı havuz: HTTP 20 / worker 4 / simülatör 2; `connectionTimeout`, `lock_timeout`, `statement_timeout` değerleri ADR-011'de | ACCEPTED (havuz değerleri ADR-011) |
| Flyway | Spring Boot 4 uyumlu kararlı sürüm | Şema migration'ları; Spring Session şeması dahil | ACCEPTED |
| Spring Security | Spring Boot 4 uyumlu kararlı sürüm | Authentication, CSRF, rol bazlı yetkilendirme | ACCEPTED (ADR-012) |
| Spring Session JDBC | Spring Boot BOM tarafından yönetilen uyumlu sürüm | Oturumların PostgreSQL'de saklanması (çok instance'ta çalışır) | ACCEPTED (ADR-012) |
| springdoc-openapi (`springdoc-openapi-starter-webmvc-ui`) | 3.3.1 (Spring Boot BOM'unda yok; `pom.xml`'de `springdoc-openapi.version` ile sabit) | OpenAPI 3.1 dokümanının controller ve DTO'lardan üretilmesi ve Swagger UI (BE-004). swagger-core 3.0.0 ve swagger-ui 5.36.0'ı getirir | ACCEPTED (24.12.2026, BE-004 proje sahibi onayıyla) |

### Backend uygulama kuralları

- **JPA / JDBC sınırı (ADR-011):**
  - JPA yalnızca `products`, `campaigns`, `campaign_products` ve `users` tablolarının CRUD işlemleri için kullanılır.
  - Diğer tüm tablolar yalnızca `JdbcClient` ile yazılır.
  - Bir tabloya iki yoldan yazılmaz.
  - Aynı transaction'da JPA yazımından sonra JDBC kullanılacaksa önce `flush()` çağrılır.
- **Stok değişiklikleri:** Uygulama tarafında "önce oku, sonra yaz" yaklaşımına güvenilmez. Koşullu atomik SQL güncellemesi, constraint ve gerekli row lock stratejileri kullanılır.
- **İzolasyon:** Kritik komut transaction'ları açıkça **READ COMMITTED** kullanır (`@CommandTransaction`). Tasarım bu seviyenin EPQ ve `ON CONFLICT` davranışına dayanır. İzolasyon seviyesi yükseltilmez; yükseltilirse koşullu UPDATE'ler `40001` hatası verir.
- **Rollback:** İş hataları `RuntimeException`'dır ve `rollbackFor = Exception.class` uygulanır. Checked exception da transaction'ı geri alır.
- **Geçici DB hataları:** `40P01`, `40001` ve `55P03` hatalarında transaction'ın tamamı en fazla 3 kez tekrar denenir. Retry, transaction sınırının dışındadır. Retry tükenirse `503 SERVICE_BUSY` döner. Bunun için Spring Retry gibi ek bir bağımlılık eklenmez; küçük bir executor yazılır.
- **Zaman:** Durum kararları ve kalıcı zaman damgaları DB saatinden gelir (`clock_timestamp()` / `statement_timestamp()`; `now()` kullanılmaz). Uygulama `Clock`'u yalnızca log, metrik ve saf hesaplamalar içindir (ADR-009).
- Entity nesneleri doğrudan API response olarak döndürülmeyecek. Request/response DTO'ları kullanılacaktır.
- İş kuralları controller katmanına yazılmayacaktır.

## 4. Frontend teknolojileri

İki arayüz aynı React uygulaması içinde geliştirilecektir: müşteri odaklı Storefront ve operasyon odaklı Admin Dashboard.

| Teknoloji | Başlangıç sürümü / ailesi | Kullanım amacı | Durum |
|---|---|---|---|
| Node.js | 26.x LTS | Frontend geliştirme/build çalışma ortamı | ACCEPTED |
| npm | Node.js 26 ile gelen uyumlu sürüm | Paket yönetimi ve lockfile | ACCEPTED |
| React | 19.3.x | UI component framework | ACCEPTED |
| React DOM | React ile aynı 19.3.x sürümü | Browser renderer | ACCEPTED |
| TypeScript | 7.1.x | Statik tip kontrolü | ACCEPTED |
| Vite | 8.4.x | Development server ve production build | ACCEPTED |
| `@vitejs/plugin-react` | 6.3.x | Vite-React entegrasyonu ve Fast Refresh | ACCEPTED |
| Tailwind CSS | 4.3.x | Utility-first styling | ACCEPTED |
| `@tailwindcss/vite` | Tailwind CSS ile aynı 4.3.x sürüm ailesi | Tailwind'in Vite entegrasyonu | ACCEPTED |
| React Router | 8.5.x | İki arayüzün route ve layout yönetimi | ACCEPTED |
| TanStack Query | 5.108.x | Server state, cache, mutation ve kontrollü polling | ACCEPTED |
| Native Fetch API | Browser standardı | Backend HTTP iletişimi | ACCEPTED |
| Lucide React | Kurulum sırasında kararlı sürüm | İkonlar | PROPOSED |

### Frontend state yönetimi

- Backend'den gelen ürün, stok, rezervasyon, sipariş ve rapor verileri TanStack Query ile yönetilecektir.
- Açılır menü, modal, seçili sekme ve geçici form durumu gibi yerel UI state için React'in yerleşik state/context özellikleri kullanılacaktır.
- İlk sürümde Redux veya Zustand eklenmeyecektir. Gerçek bir ihtiyaç ortaya çıkarsa ADR ile değerlendirilecektir.
- Axios eklenmeyecektir; ortak bir `fetch` tabanlı API istemcisi oluşturulacaktır. İstemci; base URL, JSON dönüşümü, hata standardı, request cancellation ve kimlik bilgisi davranışını tek yerde yönetecektir.

### Frontend ek araçları ve testleri

| Teknoloji | Kullanım amacı | Durum |
|---|---|---|
| Vitest | Unit ve component test runner | ACCEPTED |
| React Testing Library | Kullanıcı davranışına odaklı component testleri | ACCEPTED |
| Playwright | Browser tabanlı end-to-end testler | ACCEPTED |
| ESLint (flat config) + `typescript-eslint` + `eslint-plugin-react-hooks` | Kod kalitesi, tip bilgisi kullanan lint ve hook kuralları (ENV-003; sürümler §10.2) | ACCEPTED |
| Prettier | Otomatik formatlama | PROPOSED |
| React Hook Form + Zod | Karmaşık form yönetimi ve şema doğrulaması | DEFERRED — ihtiyaç oluşursa |
| TanStack Table | Gelişmiş server-side tablo özellikleri | DEFERRED — basit tablolar yeterli olmazsa |
| Chart kütüphanesi | Admin iş metriklerinin görselleştirilmesi | DEFERRED — ilk aşamada gerekli değil |

## 5. API sözleşmesi ve frontend-backend entegrasyonu

- Backend API biçimi REST + JSON olacaktır.
- API adresleri `/api/v1` altında versiyonlanacaktır.
- API sözleşmesi OpenAPI ile dokümante edilecektir.
- **springdoc-openapi (BE-004, 24.12.2026):**
  - **Gerekçe:** `ApiSpecification.md` §9 OpenAPI 3 dokümanını ve CI'da drift kontrolünü ister. Elle yazılan bir şema koddan kayar; springdoc dokümanı çalışan `RequestMappingHandlerMapping`'den ve DTO'lardan üretir.
  - **Uyumluluk kanıtı (24.12.2026'da kontrol edildi):** Maven Central'daki `org.springdoc:springdoc-openapi:3.3.1` POM'unun parent'ı `spring-boot-starter-parent:4.2.0`'dır; 3.3.1 sürüm notları (GitHub, 23.12.2026) "Spring Boot 4.2.x line (built on Spring Boot 4.2.0)" der. Bağımlılık ağacı swagger-core 3.0.0'ı getirir; Jackson 2 `jackson-databind` eklenmez (yalnızca Jackson 3'ün de kullandığı `jackson-annotations`). Projedeki Spring Boot 4.2.1 ile testler geçti.
  - **Sürüm kuralı:** Spring Boot'un minor sürümü değişirse springdoc'un aynı minor hattı için yayımlanmış sürümüne geçilir; uyumsuz sürüm eklenmez.
  - **Kapsam:** Varsayılan ve production yapılandırmasında kapalıdır; yalnızca `api-docs` (yerel) ve `test` profilleri açar (`ApiSpecification.md` §9).
- Frontend, backend entity sınıflarını bilmeyecek; yalnızca API DTO/sözleşmelerini kullanacaktır.
- Frontend API istemcisi `src/shared/api/` altında merkezi olarak tutulacaktır.
- API tiplerinin otomatik üretilmesi, OpenAPI sözleşmesi istikrara kavuşana kadar zorunlu değildir. Kod üretim aracı ayrıca değerlendirilecektir.
- Frontend'de `VITE_` önekiyle tanımlanan değişkenlerin tarayıcıya açık olduğu kabul edilecektir. Gizli anahtar, parola veya imza sırrı frontend ortam değişkenlerine konulmayacaktır.
- Yerel geliştirmede Vite dev server proxy'si `/api` isteklerini Spring Boot'a yönlendirir. Production'da aynı origin altında reverse proxy kullanılır. Aynı origin kullanımı session cookie + CSRF modelinin ön koşuludur (ADR-012); CORS yapılandırılmaz.

## 6. Cache, messaging ve background processing

| Teknoloji / desen | Kullanım amacı | Durum |
|---|---|---|
| PostgreSQL Outbox | Sipariş/stok işlemleriyle atomik event kaydı | ACCEPTED |
| PostgreSQL tabanlı worker | Outbox, expiry, mutabakat, stale PENDING ve cleanup worker'ları; `SKIP LOCKED` + lease + fencing token (ADR-010); dış çağrı yapan worker'larda **tek kayıt claim**, lease 30 sn, yalnızca dış çağrıdan hemen önce token kontrollü senkron yenileme (heartbeat yok), kural `lease ≥ istemci timeout'u + transaction bütçesi + pay`; ayrı scheduler (4 thread) ve havuz (4 bağlantı) | ACCEPTED (desen, parametreler ve tek kayıt/yenileme modeli — ADR-010) |
| Retry + exponential backoff + **±%20 jitter** | **Outbox:** 10 sn × 2^n, en fazla 5 dk, en fazla 10 deneme → `DEAD_LETTER`. **Ödeme mutabakatı:** 30 sn × 2^n, en fazla 5 dk; zaman `LEAST(..., deadline)` ile 15 dk'lık deadline'a sınırlanır; deadline sonrası void her 5 dk, deneme sınırı yok. **DB geçici hataları:** 50 ms × 2^n, full jitter, en fazla 3 deneme | ACCEPTED (desen ve parametreler — ADR-006, ADR-010, ADR-011) |
| Dead Letter Queue | Tekrarlı başarısız event'lerin ayrıştırılması. Gönderimi başlamış (`authorization_started_at` dolu) bir ödemenin `OrderCreated` olayı dead-letter olursa ödeme stale PENDING kurtarma ile kapanır; gönderilmemiş ödeme otomatik kapatılmaz, alarm + Admin replay ile ilerletilir | ACCEPTED (desen ve kurtarma kuralı — ADR-006) |
| Redis | Cache ve rate limiting | DEFERRED |
| Apache Kafka | İleri aşamada event streaming ve broker karşılaştırması | DEFERRED |
| WebSocket / SSE | Gerçek zamanlı UI güncellemesi | DEFERRED — kontrollü polling yeterli değilse |

Redis ve Kafka ilk MVP'nin ön koşulu değildir. Önce PostgreSQL üzerinde doğruluk, işlem sınırları, worker çakışmaları ve recovery kanıtlanacaktır.

## 7. Observability ve performans

| Teknoloji | Kullanım amacı | Durum |
|---|---|---|
| Spring Boot Actuator | Uygulama health ve temel operational endpoint'leri; `health` herkese açık, detaylar gizli; `metrics` (23.12.2026, OPS-002) ve `prometheus` (24.12.2026, OPS-003) ana portta yalnızca `ADMIN` oturumuyla; Prometheus scrape'i ayrı dinleyicide (ADR-013) | ACCEPTED (21.12.2026 — kullanıcı onayı) |
| Micrometer | Uygulama metrikleri (`Architecture.md` §13); Actuator ile gelir. OUT-002'den beri sayaçlar, OPS-002'den beri `/actuator/metrics`, OPS-003'ten beri Observation timer'ları ve Prometheus formatı (`micrometer-registry-prometheus`, Boot BOM) | ACCEPTED (24.12.2026 — OPS-003 onayı) — kullanımda |
| Prometheus | Metrics scraping, saklama (7 gün) ve alarm kuralları (`infrastructure/observability/prometheus/`); Compose `observability` profili, `prom/prometheus:v3.17.0`; uygulama tarafında `micrometer-registry-prometheus` ve scrape dinleyicisi (ADR-013) | ACCEPTED (24.12.2026 — proje sahibi onayı, OPS-003) — kullanımda |
| Grafana | Teknik/iş metrikleri dashboard'u; veri kaynakları ve dashboard dosyadan provision edilir (`infrastructure/observability/grafana/`); `grafana/grafana:13.4.1`; admin `.env`'den, anonim erişim kapalı | ACCEPTED (24.12.2026 — proje sahibi onayı, OPS-003) — kullanımda |
| OpenTelemetry | Trace ve context propagation: Micrometer Tracing + OpenTelemetry bridge + OTLP exporter (`spring-boot-starter-opentelemetry`, Boot BOM; `micrometer-registry-otlp` dışlandı); W3C `traceparent`; Java agent yok (ADR-013) | ACCEPTED (24.12.2026 — proje sahibi onayı, OPS-004) — kullanımda |
| Grafana Tempo | Yerel trace backend'i (OTLP/HTTP), Grafana veri kaynağı; `grafana/tempo:2.10.11`, Compose `observability` profili, yalnızca geliştirme | ACCEPTED (24.12.2026 — OPS-004 kapsamında) — yalnızca yerel |
| k6 | HTTP yük ve performans testleri | ACCEPTED — performans aşamasında |

**Ölçülecek temel metrikler:**

- Başarılı ve başarısız rezervasyon sayısı; oversell ihlali sayısı.
- Request throughput; p50/p95/p99 latency; `503 SERVICE_BUSY` oranı.
- DB bağlantı havuzu kullanımı (HTTP ve worker ayrı) ve DB geçici hata retry sayısı.
- Ödeme simülasyonu hata oranı.
- Worker backlog ve olay retry sayısı.
- Zorunlu operasyon metrikleri ve alarm politikası: overdue ödeme sayısı ve yaşı, stale PENDING kurtarma sayısı, en eski bekleyen outbox olayının yaşı, en eski gönderilmemiş ödemenin yaşı, lease kaybı sayısı ve yeniden `authorize` sayısı (`Architecture.md` §13).

## 8. DevOps ve geliştirme araçları

| Teknoloji | Kullanım amacı | Durum |
|---|---|---|
| Git | Version control | ACCEPTED |
| GitHub | Repository ve code review | ACCEPTED |
| Docker | Backend, database ve bağımlılıkların container çalıştırılması | ACCEPTED |
| Docker Compose | Yerel geliştirme ortamı | ACCEPTED |
| GitHub Actions | Build, test ve kalite kontrolleri | ACCEPTED |
| Kubernetes | Container orchestration | OUT OF SCOPE — ilk sürüm |

## 9. Kullanılmayacak / ertelenen seçenekler

- İlk sürümde mikroservis mimarisi kurulmayacaktır.
- Redis, Kafka ve Kubernetes yalnızca teknoloji listesinde yer alsın diye eklenmeyecektir.
- İlk sürümde gerçek ödeme sağlayıcısına bağlanılmayacaktır; ödeme sonucu simüle edilecektir.
- İlk sürümde GraphQL, MongoDB, Elasticsearch ve ikinci bir message broker kullanılmayacaktır.

## 10. Sürüm yönetimi

- Bu dokümandaki sürümler 21.12.2026 tarihinde kontrol edilmiş başlangıç sürüm aileleridir.
- Tam patch sürümleri kurulum günü tekrar kontrol edilir.
- Java tarafında Spring Boot dependency management/BOM tercih edilir; bağımlılık sürümleri gereksiz yere tek tek override edilmez.
- Frontend tarafında `package-lock.json` repository'ye eklenir ve CI'da `npm ci` kullanılır.
- Sürüm yükseltmeleri ayrı commit/PR içinde yapılır ve test paketi çalıştırılır.

### 10.1 Backend'de sabitlenen sürümler (21.12.2026, Phase 1)

`backend/pom.xml` ve `backend/.mvn/wrapper/maven-wrapper.properties` dosyalarında sabitlendi. Doğrulama `./mvnw verify` ile yapıldı.

| Bileşen | Sabitlenen sürüm | Kaynak |
|---|---|---|
| Java | 25 (`java.version`; doğrulandığı JDK: Temurin 25.0.5.1) | `pom.xml` |
| Spring Boot | 4.2.1 | `spring-boot-starter-parent` |
| Maven / Maven Wrapper | 3.9.16 / 3.3.4 (`only-script`, SHA-256 doğrulamalı) | `maven-wrapper.properties` |
| PostgreSQL (Compose ve Testcontainers) | `postgres:18.7` imajı | `compose.yaml`, `PostgresContainerConfiguration` |
| Flyway | 12.11.0 (Boot BOM) + `flyway-database-postgresql` | Boot BOM |
| PostgreSQL JDBC | 42.7.15 (Boot BOM) | Boot BOM |
| Testcontainers | 2.0.5 (Boot BOM) | Boot BOM |
| JUnit / AssertJ | 6.1.3 / 3.27.7 (Boot BOM) | Boot BOM |

- Spring Boot Actuator yalnızca `health` endpoint'ini açmak için eklendi (BE-001 kabul kriteri). Kullanıcı onayıyla `ACCEPTED`. Ek monitoring endpoint'i açılmadı.
  - **Güncelleme (OPS-002, 23.12.2026):** `metrics` endpoint'i açıldı (`management.endpoints.web.exposure.include: health,metrics`); `/actuator` altında `health` dışındaki her yol `ADMIN` oturumu ister (`Architecture.md` §12, §13). **Yeni bağımlılık eklenmedi:** Micrometer `spring-boot-starter-actuator` ile gelir (sürümü Boot BOM'dan). Prometheus formatı için gereken `micrometer-registry-prometheus` (Boot BOM'da yönetilir) Prometheus DEFERRED olduğu için eklenmedi.
  - **Güncelleme (OPS-003, OPS-004, 24.12.2026):** `micrometer-registry-prometheus` 1.18.1 (Micrometer BOM üzerinden Boot BOM; Prometheus client 1.10.0) ve `spring-boot-starter-opentelemetry` 4.2.1 eklendi. Starter'ın getirdikleri: Micrometer Tracing 1.8.1, `micrometer-tracing-bridge-otel`, OpenTelemetry SDK ve `opentelemetry-exporter-otlp` 1.68.0. `micrometer-registry-otlp` dışlandı (metrikler yalnızca Prometheus'a). Test için `spring-boot-micrometer-tracing-test` (`@AutoConfigureTracing`). Hiçbir sürüm elle yazılmadı. Compose imajları: `prom/prometheus:v3.17.0`, `grafana/grafana:13.4.1`, `grafana/tempo:2.10.11` (24.12.2026'da güncel kararlı sürümler; Tempo için 2.x bakım serisi, ADR-013). Kararlar ADR-013'te.
- Spring Data JPA ve Hibernate CAT-001 ile eklendi (`spring-boot-starter-data-jpa`): `ddl-auto: validate`, `open-in-view: false`. JPA transaction manager yönlendirici `DataSource` üzerindedir; JDBC ve JPA aynı transaction'da aynı bağlantıyı kullanır.
- Lombok kullanılmıyor.

### 10.2 Frontend'de sabitlenen sürümler (27.12.2026, ENV-003)

`frontend/package.json` içinde `^` olmadan, `package-lock.json` ile birlikte sabitlendi. Doğrulama `npm ci`, `typecheck`, `lint`, `test` ve `build` ile yapıldı.

| Bileşen | Sabitlenen sürüm |
|---|---|
| React / React DOM | 19.3.1 |
| TypeScript (`tsc`) | 7.1.2 (`@typescript/native` alias'ı) |
| TypeScript API (yalnızca ESLint için) | 6.0.2 (`typescript` → `@typescript/typescript6` alias'ı) |
| Vite / `@vitejs/plugin-react` | 8.4.6 / 6.3.1 |
| Tailwind CSS / `@tailwindcss/vite` | 4.3.5 |
| React Router | 8.5.5 |
| TanStack Query | 5.108.10 |
| Vitest / jsdom | 5.1.2 / 31.3.0 |
| React Testing Library / DOM / user-event / jest-dom | 16.3.3 / 10.4.2 / 14.6.15 / 8.0.0 |
| ESLint / `@eslint/js` | 10.17.0 / 10.0.1 |
| `typescript-eslint` / `eslint-plugin-react-hooks` / `globals` | 8.77.0 / 7.1.1 / 17.15.1 |

- **TypeScript 7 ile 6 yan yana:** `typescript-eslint` 8.77.0 TypeScript `<6.1.0` API'sini ister. Microsoft'un [TypeScript 7.0 duyurusunda](https://devblogs.microsoft.com/typescript/announcing-typescript-7-0/) önerdiği npm alias'ları kullanılır: tip kontrolünü 7.1.2 yapar, 6.0.2 yalnızca lint'e API sağlar. `typescript-eslint` TypeScript 7'yi destekleyince alias kaldırılır.

## 11. Resmî kaynaklar

- [Spring Boot System Requirements](https://docs.spring.io/spring-boot/system-requirements.html)
- [React Versions](https://react.dev/versions)
- [Vite Releases](https://vite.dev/releases)
- [Tailwind CSS — Vite Installation](https://tailwindcss.com/docs/installation/using-vite)
- [React Router Changelog](https://reactrouter.com/changelog)
- [TanStack Query](https://tanstack.com/query/latest)
- [TypeScript 7.1 Announcement](https://devblogs.microsoft.com/typescript/announcing-typescript-7-1/)
- [Node.js Release Schedule](https://nodejs.org/en/about/previous-releases)
- [Vitest Releases](https://vitest.dev/releases)
- [Playwright](https://playwright.dev/)

---

**Not:** `ACCEPTED` işaretli teknoloji seçimi proje planı açısından kabul edilmiştir. Kodlama başlamadan önce sürüm uyumluluğu, kurulum ve minimal proof-of-concept testleri tamamlanmalıdır.
