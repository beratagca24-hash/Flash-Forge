# FlashForge — Project To-Do List

**Doküman durumu:** Başlangıç iş listesi
**Sürüm:** 0.5
**Son güncelleme:** 21.12.2026 (v0.5: PL-004 ve SEC-001 `DONE`; Phase 2 bağımlılık ve kabul kriteri düzeltmeleri, CAM-004 eklendi, §16. Önceki güncelleme, Phase 1 onayı: PL-001, PL-002 ve DB-001 `DONE`. Phase 1 durum güncellemesi: ENV-002, ENV-004, BE-001, DB-002, DB-003, DB-004, INV-002, TEST-001 ve TEST-002 `DONE`; ENV-001, BE-006 ve TEST-003 `IN_PROGRESS`. Önceki v0.4 değişikliği: kabul kriteri güncellemeleri.)

> Bu liste bir planlama taslağıdır. Hiçbir geliştirme işi yalnızca bu listenin hazırlanmış olması nedeniyle `DONE` sayılmaz. Görev durumları gerçek çalışma ve test kanıtına göre güncellenir. **Güncel durumlar her görevin `Status` satırındadır.** PL-001, PL-002 ve DB-001 21.12.2026'da kullanıcı tarafından onaylandı.

## Durum ve öncelik sözlüğü

- **Durum:** `TODO`, `IN_PROGRESS`, `BLOCKED`, `DONE`.
- **Öncelik:** `P0` (MVP için kritik), `P1` (MVP için gerekli), `P2` (iyileştirme / ileri aşama).
- Bağımlılığı olmayan görevlerde `None` yazılır.
- Kabul kriterleri tamamlanmadan hiçbir görev `DONE` yapılmaz.
- Görev ID'leri kalıcıdır; yeniden numaralandırılmaz. Yeni görevler, ilgili bölümün en son ID'sinden sonra numaralandırılır.
- Test kimlikleri (`I-03`, `L-07` vb.) `TestingStrategy.md`'ye referans verir.

## 1. Planlama ve dokümantasyon

- [x] **PL-001 — Proje kapsamını onayla**
  - Priority: P0 | Status: DONE (21.12.2026: kullanıcı onayı; `ProjectInfo.md` §5 MVP kapsamı) | Dependencies: None
  - Kabul kriterleri: MVP ve kapsam dışı maddeler net; `ProjectInfo.md` onaylı.
- [x] **PL-002 — Teknoloji seçimlerini kesinleştir**
  - Priority: P0 | Status: DONE (21.12.2026: kullanıcı onayı; backend sürümleri `verify` ile doğrulandı (`ProjectTechnology.md` §10.1). Frontend sürümleri ENV-003 kurulumunda yeniden doğrulanacak) | Dependencies: PL-001
  - Kabul kriterleri: Sürüm uyumlulukları kontrol edilmiş; `ProjectTechnology.md` güncel.
- [x] **PL-003 — Frontend tasarım referanslarını projeye yerleştir**
  - Priority: P1 | Status: DONE (27.12.2026): `DESIGN.md`, `tokens.json`, `variables.css` ve o tarihte `theme.css` `documents/Design/` altında (`theme.css` FE-002 ile `frontend/src/styles/`'a taşındı); kaynak token / çalışma zamanı token'ı ayrımı, `variables.css`'in neden yüklenmediği ve marka/font kuralı `documents/Design/README.md`'de | Dependencies: PL-001
  - Kabul kriterleri: DESIGN ve token dosyaları `documents/Design/` altında; kaynak token ile çalışma zamanı token ayrımı açıklanmış.
- [x] **PL-004 — Mimari karar kayıtlarını onayla**
  - Priority: P0 | Status: DONE (21.12.2026: ADR-001 – ADR-012 kabul durumunda; `Architecture.md` §14 değerleri kullanıcı tarafından onaylandı) | Dependencies: PL-001, PL-002
  - Kabul kriterleri:
    - ADR-001 – ADR-012 gözden geçirilmiş ve her biri için kabul veya revize kararı verilmiş.
    - ADR-006 – ADR-012'deki onay noktaları ve `Architecture.md` §14'teki değerler onaylanmış veya değiştirilmiş.
    - Onaylanan ADR'lerin durumu kullanıcı tarafından `ACCEPTED` yapılmış.
- [x] **PL-005 — MVP kabul kriterlerini sayısallaştır**
  - Priority: P0 | Status: DONE (27.12.2026): 18 hedef `PerformanceBaseline.md` §9'da (ACCEPTED; ölçümden türetildi). Toparlanma süresi `tests/performance/recovery.sh` ile ölçüldü (11 tur); hedefler `CHECK_TARGETS=1` ile baseline, spike ve sustained'da doğrulandı (çıkış kodu 0) | Dependencies: PL-001
  - Kabul kriterleri: Test ortamı ve benchmark baseline tanımı hazır; hedefler ölçümden sonra yazılacak.

## 2. Repository ve geliştirme ortamı

- [x] **ENV-001 — Monorepo/repository yapısını oluştur**
  - Priority: P0 | Status: DONE (27.12.2026): `backend/`, `frontend/` (ENV-003), `documents/`, `infrastructure/observability/`, `tests/performance/` ve kök dosyalar (`compose.yaml`, `.env.example`, `.gitignore`, `.gitattributes`, `README.md`) mevcut. Klasörler boş yer tutucu olarak değil, ilgili görevlerle oluşturuldu | Dependencies: PL-001
  - Kabul kriterleri: `backend/`, `frontend/`, `documents/`, `infrastructure/`, `tests/` ve gerekli kök dosyalar oluşturulmuş.
- [x] **ENV-002 — Java ve Maven Wrapper ortamını kur**
  - Priority: P0 | Status: DONE (21.12.2026, `feature/backend-foundation-inventory`): Maven Wrapper 3.3.4 → Maven 3.9.16 (SHA-256 doğrulamalı). `./mvnw verify` ve `mvnw.cmd` çalışıyor. Java 25 `README.md` ve `ProjectTechnology.md` §10.1'de belgelendi | Dependencies: ENV-001, PL-002
  - Kabul kriterleri: Temiz ortamda `./mvnw verify` çalışır; Java sürümü belgelenmiş.
- [x] **ENV-003 — React/TypeScript/Vite ortamını kur**
  - Priority: P1 | Status: DONE (27.12.2026): `frontend/` hazır; `npm ci`, `typecheck` (strict, `tsc` 7.1.2), `lint`, `test` ve `build` exit 0; `npm audit` 0 açık. Vite proxy `/api` → `http://localhost:8080`. TypeScript 7.1 / typescript-eslint uyumluluk çözümü `ProjectTechnology.md` §10.2'de | Dependencies: ENV-001, PL-002
  - Kabul kriterleri: `npm ci`, typecheck, lint ve production build başarılı. Vite dev proxy, API'yi aynı origin'den sunar (ADR-012).
- [x] **ENV-004 — Docker Compose yerel altyapısını kur**
  - Priority: P0 | Status: DONE (21.12.2026, `feature/backend-foundation-inventory`): `docker compose up -d --wait` ile `postgres:18.7` sağlıklı (`pg_isready`). `max_connections=50`; `.env` git-ignored, `.env.example` mevcut | Dependencies: ENV-001
  - Kabul kriterleri: PostgreSQL container'ı healthcheck ile ayağa kalkar; `max_connections` bağlantı bütçesine uygun (ADR-011); secret içeren dosyalar Git'e girmez.
- [x] **ENV-005 — Git branch ve commit kurallarını uygula**
  - Priority: P1 | Status: DONE (24.12.2026): `ProjectRules.md` §8, `TestingStrategy.md` §9 ve bu liste tutarlı (doğrudan `main`, branch/PR yok, imzalı commit, testler geçmeden commit yok, force push yok, Conventional Commits, Co-Authored-By satırı yok). `.gitignore` secret, build çıktısı ve IDE dosyalarını dışlar; `.gitattributes` `eol=lf`. `main` geçmişindeki tüm commit'ler imzalı (`git log --format=%G?` = `G`). İstisna: 22–24.12.2026'da proje sahibinin açık isteğiyle üç kez `--force-with-lease` yapıldı (commit tarihleri, bir docs commit'inin kaldırılması, imzasız commit'lerin imzalanması); ayrıntı `ProjectLog.md` 24.12.2026. Eski DONE kayıtlarındaki `feature/backend-foundation-inventory` ifadeleri o tarihteki geçmişin kanıtıdır, değiştirilmedi. ENV-001'in açık kalan kısmı (frontend/infrastructure/tests klasörleri) Git akışını etkilemez | Dependencies: ENV-001
  - Kabul kriterleri: `.gitignore` hazır ve `ProjectRules.md` §8 akışı uygulanıyor: doğrudan `main`, yeni branch yok, imzalı commit, testler geçmeden commit yok, force push yok, Conventional Commits.
- [x] **ENV-006 — GitHub Actions ilk CI pipeline'ını kur**
  - Priority: P1 | Status: DONE (27.12.2026): `ci.yml` her push, pull request ve elle tetiklemede iki job çalıştırır: `backend` (`./mvnw -B clean verify`, Testcontainers `postgres:18.7`) ve `frontend` (Node 26; `npm ci`, `typecheck`, `lint`, `test`, `build`). `contents: read`, secret yok, action'lar SHA'ya sabit. Kanıt: Actions run 52021463516 (`2c13089`), iki job da `success`. Backend kısmı 24.12.2026'da tamamlanmıştı (run 51627987859) | Dependencies: ENV-002, ENV-003
  - Kabul kriterleri: Backend build/test ile frontend typecheck/build otomatik çalışır.

## 3. Backend temel iskeleti

- [x] **BE-001 — Spring Boot uygulama iskeletini oluştur**
  - Priority: P0 | Status: DONE (21.12.2026, `feature/backend-foundation-inventory`): Spring Boot 4.2.1 Compose veritabanına karşı başladı. `/actuator/health` → `200 UP` (manuel kontrol ve `ApplicationStartupIT`). Yapılandırma `application.yaml` + `test` profili. Actuator onaylandı | Dependencies: ENV-002
  - Kabul kriterleri: Uygulama başlar; profile/config yapısı ve health endpoint'i bulunur.
- [x] **BE-002 — Modüler paket yapısını oluştur**
  - Priority: P0 | Status: DONE (21.12.2026): yedi modülün sınırları `package-info.java` ile tanımlı; boş Java sınıfı yok; `./mvnw clean verify` başarılı | Dependencies: BE-001, PL-004
  - Kabul kriterleri:
    - Phase 2'de kod alan modüllerin (catalog, campaign, inventory, reservation, identity, outbox, shared) sınırları tanımlı (ADR-002); anlamlı olduğu yerde `package-info.java` ile.
    - Boş Java sınıfı veya yer tutucu oluşturulmaz. Order, Payment, Operations ve `paymentsimulator` paketleri kendi görevlerinde açılır; sınırları `Architecture.md` §5'tedir.
- [x] **BE-003 — Ortak API hata formatını kur**
  - Priority: P1 | Status: DONE (21.12.2026): `ErrorCode` kataloğu, `ApiExceptionHandler`, `ApiErrorController`; `./mvnw clean verify` başarılı | Dependencies: BE-001, BE-005
  - Kabul kriterleri: Problem Details + `code` + `correlationId`; `ApiSpecification.md` §7 hata kataloğu tek bir yerde tanımlı.
- [x] **BE-004 — OpenAPI/Swagger dokümantasyonunu ekle**
  - Priority: P1 | Status: DONE (24.12.2026): springdoc-openapi 3.3.1 (Spring Boot 4.2.0 üzerine kurulu hat; kanıt `ProjectTechnology.md` §5). Doküman gerçek controller ve DTO'lardan `GET /v3/api-docs` (OpenAPI 3.1) ve Swagger UI `/swagger-ui.html`'de; elle yazılmış ikinci şema yok. `shared.openapi`: `session`/`csrf` security scheme'leri, her operasyonun erişim kuralı (`x-access`, gerçek security chain'den), unsafe metotlarda CSRF, zorunlu `Idempotency-Key` + `Idempotent-Replayed`, `201` + `Location`, para alanları string, ortak `Problem` şeması ve endpoint başına hata kodları (`x-error-codes`), istek gövdesi doğrulama kuralları, liste parametreleri `ListDefinition`'dan. Güvenlik sınırı: varsayılan ve `prod`'da kapalı (`404`), yalnızca `api-docs` (yerel) ve `test` profilleri açar, `prod` ile birlikte başlamaz (`ApiSpecification.md` §9). `OpenApiDocumentIT` (15 test; `RequestMappingHandlerMapping` ile iki yönlü endpoint karşılaştırması), `ProductionApiDocsIT` (5), `OpenApiConfigurationTest` (3) geçti; `./mvnw clean verify`: 313 unit + 976 integration testi, 0 hata, 0 atlanan (başlangıç: 309 + 912) | Dependencies: BE-001
  - Kabul kriterleri: API şeması yerel ortamda açılır ve endpoint DTO'ları belgelenir.
- [x] **BE-005 — Logging ve correlation ID altyapısını kur**
  - Priority: P1 | Status: DONE (21.12.2026): `CorrelationIdFilter`, `CorrelationId` ve log deseni; `./mvnw clean verify` başarılı. Worker MDC maddesi kullanıcı onayıyla `OUT-002`, `RES-004`, `PAY-003`, `PAY-004` ve `OPS-006`'ya taşındı | Dependencies: BE-001
  - Kabul kriterleri: Her istek bir correlation ID taşır ve bu ID yanıtta döner; secret ve hassas veri loglanmaz.
- [x] **BE-006 — Persistence ve veritabanı çalışma politikası altyapısını kur** *(yeni — F-10, F-11, F-12)*
  - Priority: P0 | Status: DONE (21.12.2026): üç Hikari havuzu ve thread'e göre yönlendirme, `TransientDbRetryExecutor`, `503 SERVICE_BUSY` eşlemesi, 4 thread'li worker scheduler; D-01, D-02, D-04 – D-07, D-11 testleri ve `./mvnw clean verify` başarılı | Dependencies: BE-001, BE-003, DB-002, PL-004
  - Kabul kriterleri:
    - `@CommandTransaction` (READ COMMITTED, `rollbackFor = Exception.class`) tanımlı; `BusinessException extends RuntimeException`.
    - DataSource ve transaction manager yapılandırması; HTTP, worker ve simülatör için ayrı Hikari havuzları ve oturum zaman aşımları (ADR-011 §4).
    - Worker thread'indeki bir transaction'ın tüm veritabanı işlemleri aynı worker havuzu bağlantısında ve aynı transaction'da çalışır (D-11).
    - `TransientDbRetryExecutor`: `40P01`, `40001` ve `55P03` için en fazla 3 deneme; transaction sınırının dışında çalışır.
    - Havuz zaman aşımı, `57014` ve tükenen retry → `503 SERVICE_BUSY` + `Retry-After`.
    - Worker scheduler: 4 thread.
    - D-01, D-02, D-04 – D-07 ve D-11 testleri geçer. Bu görev RES-001, CAT-001 veya RES-004'ü beklemez (D-03, D-08, D-09 o görevlerdedir).

## 4. Database ve migration

Migration sırası `DatabaseDesign.md` §7'dedir (sürüm numarası kuralı: `ProjectRules.md` §4). Aşağıdaki bağımlılıklar bu sırayla tutarlıdır.

- [x] **DB-001 — ER modelini gözden geçir ve onayla**
  - Priority: P0 | Status: DONE (21.12.2026: kullanıcı onayı; ER diyagramı `V2`/`V3` şemasıyla karşılaştırıldı. Ürün–stok 1:1 zorunluluğu veritabanında değil uygulamada sağlanacak (CAT-001). PL-004 21.12.2026'da `DONE` oldu) | Dependencies: PL-001, PL-004
  - Kabul kriterleri: Temel tablolar, FK ilişkileri, aggregate sahipliği ve durum alanları net (`DatabaseDesign.md` v0.3).
- [x] **DB-002 — Flyway migration altyapısını kur**
  - Priority: P0 | Status: DONE (21.12.2026, `feature/backend-foundation-inventory`): migration'lar her test çalıştırmasında temiz bir Testcontainers PostgreSQL'e ve boş Compose veritabanına otomatik uygulandı (`ApplicationStartupIT`) | Dependencies: BE-001, ENV-004
  - Kabul kriterleri: Migration temiz bir PostgreSQL container'ında otomatik ve tekrarlanabilir biçimde çalışır.
- [x] **DB-003 — Catalog ve campaign tablolarını oluştur**
  - Priority: P0 | Status: DONE (21.12.2026, `feature/backend-foundation-inventory`): `V2__create_catalog_and_campaign_tables.sql`; kısıtlar ve Q-05 DB kısmı `SchemaConstraintsIT` ile doğrulandı. ER değişirse yeni bir migration gerekir | Dependencies: DB-001, DB-002
  - Kabul kriterleri: PK/FK/unique/check kuralları; `campaigns.status ∈ {DRAFT, PUBLISHED, ENDED}`; `max_quantity_per_customer IS NULL OR > 0` kontrolü; Q-05 DB kısmı geçer.
- [x] **DB-004 — Inventory tablosu ve invariant kısıtlarını oluştur**
  - Priority: P0 | Status: DONE (21.12.2026, `feature/backend-foundation-inventory`): `V3__create_inventory_table.sql`; negatif değerler, `reserved > on_hand`, FK ve `version` kolonunun yokluğu `SchemaConstraintsIT` ile doğrulandı | Dependencies: DB-003
  - Kabul kriterleri: Negatif stok ve ayrılmış miktarı aşan stok DB tarafından reddedilir; `version` kolonu yok.
- [x] **DB-005 — Reservation ve reservation item tablolarını oluştur**
  - Priority: P0 | Status: DONE (22.12.2026): `V11` migration; durum `CHECK`'i §6.0 ile aynı, `ACTIVE` partial expiry index'i, `UNIQUE (reservation_id)`; V-10 ve kısıtlar `ReservationSchemaIT` ile geçti; `./mvnw verify` başarılı | Dependencies: DB-003, DB-012
  - Kabul kriterleri:
    - `customer_id NOT NULL FK users`, `campaign_id NOT NULL`.
    - Durum `CHECK` kısıtı `Architecture.md` §6.0 ile birebir aynı.
    - `reservation_items(reservation_id)` UNIQUE; `quantity >= 1` (V-10); `unit_price > 0`.
    - `ACTIVE` partial expiry index'i.
- [x] **DB-006 — Order ve order item tablolarını oluştur**
  - Priority: P0 | Status: DONE (22.12.2026): `V12` migration; durum `CHECK`'i §6.0 ile aynı, `UNIQUE (reservation_id)` ve `UNIQUE (order_number)`, sahiplik bileşik FK'si `(reservation_id, customer_id)`, `line_total = unit_price * quantity`; `OrderSchemaIT` (35 test) geçti; `./mvnw verify` başarılı | Dependencies: DB-005, DB-012
  - Kabul kriterleri: `reservation_id` UNIQUE; `customer_id NOT NULL FK users`; durum `CHECK` kısıtı §6.0 ile birebir; fiyat snapshot'ları korunur.
- [x] **DB-007 — Payment attempt tablosunu oluştur**
  - Priority: P0 | Status: DONE (22.12.2026): `V13` migration; §3.9 `CHECK`'leri, lease ve gönderim alanları, `UNIQUE (order_id, attempt_number)`, dört partial index (`UNKNOWN` claim/overdue, T6', gönderilmemiş); `PaymentAttemptSchemaIT` (43 test) geçti; `./mvnw verify` başarılı | Dependencies: DB-006
  - Kabul kriterleri:
    - `PENDING/UNKNOWN/SUCCEEDED/FAILED/VOIDED` durumları.
    - Mutabakat alanları, lease alanları (`locked_by`, `locked_at`, `locked_until`) ve `correlation_id`.
    - Gönderim alanları `authorization_started_at` (nullable) ve `authorize_request_count` (21.12.2026).
    - `CHECK` kısıtları `DatabaseDesign.md` §3.9 ile aynı; özellikle `status = 'PENDING' OR authorization_started_at IS NOT NULL`.
    - `UNKNOWN` ve `PENDING` partial index'leri (T6' index'i `authorization_started_at` üzerinde; gönderilmemiş attempt index'i `created_at` üzerinde).
- [x] **DB-008 — Idempotency kayıt tablosunu oluştur**
  - Priority: P0 | Status: DONE (22.12.2026): `V5` migration, deferred constraint trigger; I-08, I-11, I-12 `IdempotencySchemaIT` ile geçti | Dependencies: DB-012
  - Kabul kriterleri:
    - `principal_id`; unique `(scope, principal_id, idempotency_key)`; `VARCHAR(255)`.
    - Yanıt alanları nullable; deferred constraint trigger; `state` kolonu yok (ADR-007).
    - I-08, I-11 ve I-12 testleri geçer.
- [x] **DB-009 — Outbox event tablosunu oluştur**
  - Priority: P0 | Status: DONE (22.12.2026): `V6` migration (`CHECK` kısıtları, lease alanları, üç index); O-10 `OutboxSchemaIT` ile geçti | Dependencies: DB-001, DB-002
  - Kabul kriterleri: `aggregate_type` ve `event_type` `CHECK` kısıtları (`Architecture.md` §6.9); polimorfik `aggregate_id` için FK yok; lease alanları (`locked_by`, `locked_at`, `locked_until`), `correlation_id` ve `next_attempt_at NOT NULL`; O-10 testi geçer.
- [x] **DB-010 — Audit log tablosunu oluştur**
  - Priority: P1 | Status: DONE (22.12.2026): `V7` migration; `AuditLogSchemaIT` geçti | Dependencies: DB-012
  - Kabul kriterleri: `actor_user_id` (nullable FK); stok düzeltme, mutabakat tetikleme, olay replay ve kampanya bitirme işlemleri kaydedilebilir.
- [x] **DB-011 — Kritik sorgu index'lerini değerlendir**
  - Priority: P1 | Status: DONE (24.12.2026): 12 kritik sorgu (expiry, mutabakat claim'i, stale PENDING, outbox claim'i, idempotency cleanup, overdue/outbox/gönderilmemiş attempt gauge'ları, kota upsert/release) ve admin liste sıralamaları PostgreSQL 18.7'de ~1,7 M satırlık temsilî veriyle `EXPLAIN (ANALYZE, BUFFERS)` ile ölçüldü; taramalarda `statement_timestamp()` `Index Cond` olarak doğrulandı (`DatabaseDesign.md` §4.1). Outbox claim'i birikimde bütün vadesi gelmiş olayları sıralıyordu (100.000 olayda 81 ms): `V17` (`ix_outbox_events_claimable`) + claim SQL'inde öncül koşul ile 0,16 ms. Index'siz 5 FK ve admin sıralamaları için gerekçeli olarak index eklenmedi. Regresyon: `CriticalQueryPlanIT` (10 test); `./mvnw verify` başarılı | Dependencies: DB-003, DB-004, DB-005, DB-007, DB-008, DB-009
  - Kabul kriterleri: Expiry, mutabakat claim, stale PENDING, outbox claim ve cleanup sorgularının `EXPLAIN` çıktıları belgelenmiş; `statement_timestamp()` ile index kullanımı doğrulanmış.
- [x] **DB-012 — Users ve Spring Session tablolarını oluştur** *(yeni — F-05)*
  - Priority: P0 | Status: DONE (21.12.2026): `V4` migration (`users`, Spring Session JDBC 4.2.0 şeması), `initialize-schema: never`, `demo` profilinde seed; `./mvnw clean verify` başarılı | Dependencies: DB-001, DB-002, SEC-001
  - Kabul kriterleri: `users` tablosu (`DatabaseDesign.md` §3.14); kullanılan sürüme uygun Spring Session JDBC şeması Flyway'de; `initialize-schema` kapalı; demo kullanıcı seed mekanizması migration'dan ayrı.
- [x] **DB-013 — Ödeme simülatörü şemasını oluştur** *(yeni — F-03)*
  - Priority: P0 | Status: DONE (22.12.2026): `V14` migration; `payment_simulator` şeması, `simulated_payments` (`authorize_calls` dahil), `scenario_overrides`; çekirdeğe FK yok; tablolar simülatör havuzundan şemasız adla erişilebilir; `PaymentSimulatorSchemaIT` (31 test) geçti; `./mvnw verify` başarılı | Dependencies: DB-002, PL-004
  - Kabul kriterleri: `payment_simulator` şeması, `simulated_payments` (`authorize_calls` gözlem sayacı dahil) ve `scenario_overrides` tabloları (`DatabaseDesign.md` §3.16); çekirdek tablolara FK yok.

## 5. Catalog ve Campaign

- [x] **CAT-001 — Ürün oluşturma ve güncelleme use case'lerini geliştir**
  - Priority: P1 | Status: DONE (22.12.2026): JPA eklendi; `POST`/`PATCH /admin/products`; ürün + `inventory` satırı tek transaction'da; D-08, A-04, A-05 ve D-01/D-02/D-11 geçti | Dependencies: DB-003, DB-004, BE-002, BE-006, SEC-003
  - Kabul kriterleri:
    - SKU unique; fiyat ve currency validation; entity doğrudan dönmüyor.
    - Ürün (JPA) + inventory satırı (JDBC) aynı transaction'da ve JDBC'den önce `flush()` yapılıyor; JDBC hatasında ikisi de geri alınıyor.
    - JPA ilk kez bu görevde eklenir: `ddl-auto=validate`, `open-in-view=false`, D-08 geçer; D-01, D-02 ve D-11 JPA eklendikten sonra da geçer.
    - Admin yazma endpoint'leri yalnızca `ADMIN` rolü ve CSRF ile erişilebilir (A-04, A-05).
- [x] **CAT-002 — Ürün listeleme ve detay API'lerini geliştir**
  - Priority: P1 | Status: DONE (24.12.2026): `GET /api/v1/products` ve `GET /api/v1/products/{productId}` (oturumsuz; `catalog.api.ProductController`, `catalog.application.ProductQueries`, `catalog.infrastructure.ProductListRepository`). Yalnızca `ACTIVE` ürünler; pasif/arşiv ürün listede yok, detayı `404 PRODUCT_NOT_FOUND`; iç stok alanı yok, `unitPrice` string. Sayfalama `size` 1–100, `sort` allowlist'i `name` (varsayılan) / `unitPrice` / `createdAt`, `q` metin filtresi (≤ 100 karakter, joker kaçışlı); sayfa + toplam REPEATABLE READ snapshot'ında iki sorgu (`ApiSpecification.md` §4.1, §4.2). `StorefrontProductIT` (25 test) ve `ListParametersTest` geçti; `./mvnw clean verify`: 313 unit + 976 integration testi, 0 hata, 0 atlanan (başlangıç: 309 + 912) | Dependencies: CAT-001
  - Kabul kriterleri: Pagination (`size` ≤ 100) ve aktif/pasif davranışı test edilmiş.
- [x] **CAM-001 — Kampanya lifecycle kurallarını geliştir**
  - Priority: P1 | Status: DONE (22.12.2026): `DRAFT → PUBLISHED → ENDED` (+ `DRAFT → ENDED`); etkin durum DB saatinden; bitirme aynı transaction'da `CAMPAIGN_ENDED` audit kaydı yazar; ADMIN + CSRF; `./mvnw clean verify` başarılı. Düzeltme (26.12.2026): `POST /admin/campaigns` yanıtının `Location`'ı var olmayan bir GET yolunu gösteriyordu; `GET /admin/campaigns/{campaignId}` eklendi | Dependencies: DB-003, DB-010, SEC-003, BE-002, BE-006
  - Kabul kriterleri:
    - `DRAFT → PUBLISHED → ENDED` geçişleri (`DRAFT → ENDED` dahil); geçersiz geçiş `409 CAMPAIGN_INVALID_TRANSITION`; kampanya iptali yok.
    - DB saatinden türetilen etkin durum.
    - Kampanya bitirme, aynı transaction'da `CAMPAIGN_ENDED` audit kaydı yazar.
    - Admin yazma endpoint'leri yalnızca `ADMIN` rolü ve CSRF ile erişilebilir.
    - C-01 ve C-02 RES-001'de, C-05 CAM-004'te doğrulanır.
- [x] **CAM-002 — Kampanya-ürün fiyat ve limit ilişkisini geliştir**
  - Priority: P1 | Status: DONE (22.12.2026): `PUT /admin/campaigns/{id}/products/{productId}`; `0 < sale_price <= unit_price` (ürün satırı kilitli); `V10` ile `CHECK (sale_price > 0)`; özellik kapalıyken dolu limit `400`; C-10 – C-12, Q-05 (API), Q-06 geçti; `./mvnw clean verify` başarılı | Dependencies: CAM-001, CAT-001, SEC-003
  - Kabul kriterleri:
    - Kampanya-ürün ilişkisi ve `sale_price` yazma endpoint'i; kampanya ayrı stok kotası tutmaz; yalnızca `ADMIN` + CSRF.
    - `0 < sale_price <= products.unit_price`: uygulama doğrulaması; ayrıca yeni bir migration ile `CHECK (sale_price > 0)` (`DatabaseDesign.md` §3.3).
    - Ürün fiyatı, sona ermemiş bir `DRAFT`/`PUBLISHED` kampanyadaki `sale_price` değerinin altına indirilemez (C-12).
    - `customer-limit.enabled = false` iken dolu limit reddedilir (Q-05 API kısmı, Q-06).
    - C-10 – C-12 testleri geçer. Fiyat snapshot'ı RES-001'de doğrulanır (C-13).
- [x] **CAM-003 — Müşteri başına kampanya limitini uygula**
  - Priority: P1 | Status: DONE (22.12.2026): `V16__create_customer_campaign_quotas.sql` (tablo + mevcut tutan rezervasyonlardan ilk doldurma), `campaign.infrastructure.CustomerCampaignQuotaRepository` (`DatabaseDesign.md` §3.13'teki koşullu atomik upsert; koşullu azaltma), `campaign.application.CustomerCampaignQuotas` (`hold` / `release`, `Propagation.MANDATORY`), `CustomerLimitExceededException`; T1'de kota upsert'i kampanya koşullarından sonra ve stoktan önce (kilit sırası `idempotency_records → customer_campaign_quotas → inventory`), müşteri principal'dan; T3, T5, T7 kotayı kapıdan sonra ve stoktan önce azaltır, T4 azaltmaz; `flashforge.campaign.customer-limit.enabled: true`. Limit `NULL` olsa da kota satırı tutulur (varsayım, `DatabaseDesign.md` §3.13). `CustomerLimitIT` (Q-01 sıralı, Q-01 eşzamanlı `@RepeatedTest(5)` × 2 ve iki deterministik kilit testi, Q-02 T3, Q-04, hata sırası, rollback, replay, limitsiz ürün ve düşürülen limit), `CustomerLimitPaymentIT` (Q-02 T5 ve T7, Q-03 T4), `CampaignOfferIT` (Q-05 API, limitin yazılması / değiştirilmesi / kaldırılması), `CampaignOfferAdministrationTest` ve `CampaignOfferTest` (Q-06), `CustomerCampaignQuotasTest`, `ReservationTransitionsTest` geçti; invariant 6 `InvariantAssertions.assertAllStateInvariants`'a eklendi; `./mvnw verify`: 257 unit + 703 integration testi, 0 hata (başlangıç: 241 + 680); kota testleri ayrıca 5 koşuda tekrarlandı (`ProjectLog.md`) | Dependencies: SEC-003, CAM-002, RES-001, RES-004, PAY-002, PAY-003
  - Kabul kriterleri:
    - `customer_campaign_quotas` migration'ı ve koşullu atomik upsert (`DatabaseDesign.md` §3.13).
    - Müşteri kimliği principal'dan alınır.
    - T3, T5 ve T7 kotayı azaltır; T4 azaltmaz.
    - Q-01 – Q-04 testleri geçer; ardından özellik etkinleştirilir.
- [x] **CAM-004 — Kampanya görüntüleme API'lerini geliştir** *(yeni — frontend aşaması)*
  - Priority: P1 | Status: DONE (24.12.2026): `GET /api/v1/campaigns/active` (sayfalı; `sort` `endsAt` varsayılan / `startsAt` / `name`) ve `GET /api/v1/campaigns/{campaignId}` (oturumsuz; `campaign.api.CampaignController`, `campaign.application.StorefrontCampaignQueries`, `campaign.infrastructure.StorefrontCampaignRepository`). `DRAFT` hiçbir oturumla görünmez (C-05, `404 CAMPAIGN_NOT_FOUND`); etkin durum snapshot başında okunan DB saatinden (`EffectiveStatus.of`); bitmiş kampanya `200` + `ENDED`; tekliflerde `unitPrice` ve `salePrice` ayrı string, yalnızca `ACTIVE` ürünler; saklanan `status` gösterilmez; sayfa başına üç sorgu (N+1 yok) (`ApiSpecification.md` §4.3, §4.4). `StorefrontCampaignIT` (19 test), `CampaignTest`, `AdminCampaignIT` geçti; `./mvnw clean verify`: 313 unit + 976 integration testi, 0 hata, 0 atlanan (başlangıç: 309 + 912) | Dependencies: CAM-002, SEC-002
  - Kabul kriterleri: `GET /campaigns/active` ve `GET /campaigns/{campaignId}` (`ApiSpecification.md` §4.3, §4.4); `DRAFT` kampanya görünmez (C-05). Phase 2 kapsamında değildir.

## 6. Inventory ve Reservation

- [x] **INV-001 — Stok görüntüleme use case'ini geliştir**
  - Priority: P1 | Status: DONE (23.12.2026): `inventory.application.InventoryQueries` + `GET /api/v1/admin/inventory` (`inventory.api.AdminInventoryController`); `available = on_hand - reserved` (`inventory.domain.StockLevel`), ürünün SKU, ad ve durumu catalog modülünün `ProductCatalog.labels` arayüzünden; filtre `productId`, sıralama `updatedAt` (varsayılan, `desc`) / `onHand` / `reserved` / `available`; sayfa, toplam ve etiketler salt okunur REPEATABLE READ snapshot'ından (`ApiSpecification.md` §5.5). Tek ürün görünümü belgede tanımlı olmadığı için eklenmedi (liste `?productId=` ile filtrelenir). `AdminInventoryIT` (liste, filtre, sayfalama, sıralama, allowlist `400`, `401`/`403`) geçti; `./mvnw verify`: 305 unit + 841 integration testi, 0 hata | Dependencies: DB-004
  - Kabul kriterleri: Kullanılabilir miktar `on_hand - reserved` olarak hesaplanır.
- [x] **INV-002 — Atomik koşullu stok rezervasyon SQL'ini geliştir**
  - Priority: P0 | Status: DONE (21.12.2026, `feature/backend-foundation-inventory`): `InventoryRepository.tryReserve`, `InventoryService.reserve`. Yetersiz stokta 0 satır döner. `InventoryServiceIT` ve `InventoryConcurrencyIT` geçti | Dependencies: DB-004
  - Kabul kriterleri: Yetersiz stokta UPDATE satır döndürmez; stok invariant'ları korunur.
- [x] **INV-003 — Admin stok düzeltme akışını geliştir**
  - Priority: P1 | Status: DONE (23.12.2026): `POST /api/v1/admin/inventory/{productId}/adjustments`; `inventory.application.InventoryAdjustment` `IdempotentCommandExecutor` içinde (kapsam `ADJUST_INVENTORY`, principal Admin): claim → koşullu `UPDATE inventory ... WHERE on_hand_quantity + :delta >= reserved_quantity RETURNING ...` (DB saati) → `InventoryAdjusted` olayı → `INVENTORY_ADJUSTED` audit kaydı (`reason`, `metadata = {delta, previousOnHand, onHand, reserved}`) → `200` yanıtı; kilit sırası `idempotency_records → inventory`. `0` satır → ürün yoksa `404 PRODUCT_NOT_FOUND`, varsa `409 INVENTORY_ADJUSTMENT_CONFLICT`; ikisi de claim dahil her şeyi geri alır. Gövde: `delta` 0 olmayan 32 bit JSON integer, `reason` boşlukları atılmış 1–500 karakter (`inventory.domain.AdjustmentRequest`); aktör oturumdan. `AdminInventoryIT` (pozitif/negatif delta, `reserved`'a kadar düşme, çakışma ve sıfırın altı `409` + hiçbir yazım yok, bilinmeyen ürün `404`, replay + `Idempotent-Replayed`, farklı içerik `409 IDEMPOTENCY_KEY_REUSED`, Admin başına anahtar, header ve gövde doğrulaması, CSRF/rol), `InventoryAdjustmentConcurrencyIT` (rezervasyonlarla yarış `@RepeatedTest(5)`; rezervasyonun tuttuğu satırı bekleyen düzeltme commit sonrası `409`, rollback sonrası `200`), `AdjustmentRequestTest` geçti; yeni invariant `assertEveryInventoryAdjustmentHasOneAuditEntryAndOneEvent` `assertAllStateInvariants`'a eklendi | Dependencies: INV-001, DB-008, DB-010, SEC-002, OUT-001, BE-006
  - Kabul kriterleri: Gerekçe ve `Idempotency-Key` zorunlu; düzeltme stoğu `reserved` altına düşürecekse `409 INVENTORY_ADJUSTMENT_CONFLICT`; audit log + `InventoryAdjusted` olayı.
- [x] **RES-001 — Rezervasyon oluşturma use case'ini geliştir**
  - Priority: P0 | Status: DONE (22.12.2026): `POST /api/v1/reservations`; `shared.idempotency.IdempotentCommandExecutor` (ADR-007) transaction'ı açar: claim → kampanya/ürün koşulu → koşullu stok UPDATE → reservation + item → yanıt kaydı; `flashforge.reservation.ttl` (10 dk, 1–30) ve `max-quantity` (5). `ReservationIT`, `ReservationConcurrencyIT`, `IdempotentCommandExecutorIT` ve unit testlerle listelenen testler geçti (C-13'ün `GET` kısmı RES-002'de, I-03'ün Outbox kısmı OUT-001'de); `./mvnw -q verify`: 95 unit + 245 integration testi, 0 hata | Dependencies: INV-002, DB-005, DB-008, SEC-003, CAM-002, BE-006
  - Kabul kriterleri:
    - `IdempotentCommandExecutor` şablonu (ADR-007); idempotency claim, kampanya koşulu, stok UPDATE ve reservation insert tek transaction'da.
    - `customer_id` principal'dan alınır; `expires_at = clock_timestamp() + ttl` (10 dk, aralık 1–30); en fazla 5 adet; `201` + `Location`.
    - `sale_price` ve ürün para birimi `reservation_items`'a snapshot olarak yazılır.
    - Hata eşlemesi `ApiSpecification.md` §4.5 ve §7'ye uyar.
    - I-01 – I-07, I-09, I-10, I-15, V-01 – V-09, C-01 – C-04, C-06 – C-09, C-13, D-03 ve A-08 testleri geçer.
    - `ReservationCreated` olayı OUT-001'de bağlanır; I-03'ün Outbox kontrolü orada tamamlanır.
- [x] **RES-002 — Rezervasyon sorgulama API'sini geliştir**
  - Priority: P1 | Status: DONE (22.12.2026): `GET /api/v1/reservations/{id}`; `ReservationQueries` + `ReservationRepository.findOwned` (`customer_id = :principalId` sorgunun içinde); gövde `POST` yanıtıyla aynı `ReservationView` (`orderId` Phase 2'de `null`); başkasının veya olmayan kayıt → `404 RESERVATION_NOT_FOUND`. `ReservationQueryIT` (L-09 ilk yarısı, A-02 rezervasyon kısmı, C-13'ün `GET` kısmı, güncel durum, `401`, UUID olmayan ID → `400`) geçti; `./mvnw -q verify`: 127 unit + 290 integration testi, 0 hata | Dependencies: RES-001, SEC-003
  - Kabul kriterleri: Durum, expiry ve `orderId` döner (Phase 2'de her zaman `null`); sahiplik kontrolü yapılır (A-02 rezervasyon kısmı, L-09 ilk yarısı).
- [x] **RES-003 — Rezervasyon durum geçiş kurallarını geliştir**
  - Priority: P0 | Status: DONE (22.12.2026): `ReservationTransitions.expire` (T3); kapı `UPDATE reservations ... WHERE id = :id AND status IN ('ACTIVE') AND expires_at <= clock_timestamp()`; `0` satır → stok ve Outbox'a dokunulmaz; `1` satırdan sonra stok serbest bırakma (`InventoryService.release`) `1` satır etkilemezse exception + tam rollback (§6.0 kural 3). T1, RES-001'deki insert'tir. `ReservationExpiryIT` (L-01'in T1/T3 kısmı: `PAYMENT_PENDING`, `CONFIRMED`, `EXPIRED`, `RELEASED` ve süresi dolmamış `ACTIVE` → `0` satır, yan etki yok; tekrarlanan T3 → `0` satır), `InventoryServiceTest`/`InventoryServiceIT` (`release`) geçti; `./mvnw -q verify` başarılı | Dependencies: RES-001
  - Kabul kriterleri:
    - Phase 2 kapsamı yalnızca rezervasyonun T1 ve T3 geçişleridir; `Architecture.md` §6.0'a göre koşullu UPDATE ile uygulanır.
    - Geçersiz veya tekrarlanan T3 `0` satır etkiler ve yan etki üretmez (L-01'in T1/T3 kısmı).
    - T2, T4 – T7, T6', R1 ve D0 ile testleri Phase 3 görevlerindedir.
- [x] **RES-004 — Rezervasyon expiry worker'ını geliştir**
  - Priority: P0 | Status: DONE (22.12.2026): `ReservationExpiryWorker.runOnce` (poll başına en fazla 100 kayıt, kayıt başına bir transaction: `FOR UPDATE SKIP LOCKED` + T3 + `ReservationExpired`), `shared.worker.PeriodicWorker` ile worker scheduler'ında 1 sn aralıkla; `flashforge.reservation.expiry.{enabled,interval,batch-size}`; test profilinde kapalı. Sürekli hata veren kayıt o poll'un geri kalanında atlanır; kayıt başına yeni correlation ID MDC'de, sonra silinir. `ReservationExpiryIT` (L-02, L-03, O-18'in T3 kısmı, D-09, correlation ID, sürekli hata veren kayıt), `ReservationExpiryConcurrencyIT` (L-11 ×3, L-12 ×20 deneme), `ScheduledWorkersIT`, `ReservationExpiryWorkerTest`, `PeriodicWorkerTest` geçti; yeni worker ve eşzamanlılık testleri 6 koşuda flaky olmadı; `./mvnw -q verify`: 127 unit + 290 integration testi, 0 hata | Dependencies: RES-003, OUT-001, BE-006
  - Kabul kriterleri:
    - Her kayıt kendi transaction'ında `FOR UPDATE SKIP LOCKED` ile işlenir; stok bir kez serbest kalır; `ReservationExpired` olayı yazılır; `PAYMENT_PENDING` rezervasyonlara dokunulmaz.
    - Sürekli hata veren bir kayıt aynı turdaki diğer kayıtları engellemez.
    - L-02, L-03, L-11, L-12 ve D-09 testleri geçer.
    - Worker kendi başlattığı iş için yeni bir correlation ID üretip MDC'ye koyar ve iş bitince siler (ADR-010 §5).

## 7. Order ve Payment

- [x] **ORD-001 — Sipariş oluşturma use case'ini geliştir**
  - Priority: P0 | Status: DONE (22.12.2026): `POST /api/v1/orders`; `order.application.OrderCreation` `IdempotentCommandExecutor` (kapsam `CREATE_ORDER`) içinde: claim → `ReservationTransitions.startPayment` (sahiplik koşullu `SELECT status ... FOR UPDATE`, sonra `status IN ('ACTIVE') AND expires_at > clock_timestamp()` koşullu UPDATE) → order (`PENDING_PAYMENT`, numara `V15`'teki `order_number_seq`'ten) + item + `payment.application.PaymentAttempts.createPending` (`PENDING`, `attempt_number = 1`) → `OrderCreated` → yanıt kaydı. `OrderIT` (L-01'in T2 kısmı, L-05, L-06, L-10, I-14, A-03, I-02/I-09 eşdeğerleri, doğrulama, rollback), `OrderConcurrencyIT` (L-04: 200 deneme, aynı anahtar ve farklı anahtarla eşzamanlı istek), `OrderLockWaitIT` (L-07 ×20, L-08, yarışın iki kilit sırası) ve `ReservationTransitionsTest`, `OrderCreationTest` geçti; L-07 4 koşuda 80/80, L-04 4 koşuda 800/800 denemede tek kazanan; `./mvnw -q verify`: 136 unit + 460 integration testi, 0 hata | Dependencies: RES-001, RES-003, DB-006, DB-007, DB-008, OUT-001, SEC-003
  - Kabul kriterleri:
    - T2 akışı: önce `SELECT ... FOR UPDATE` + sahiplik, sonra `clock_timestamp()` ile koşullu geçiş.
    - Order + `PENDING` attempt + `OrderCreated` aynı transaction'da; `201` + `Location`.
    - L-04 – L-08, L-01'in T2 kısmı, I-14 ve A-03 testleri geçer; L-09'un sipariş sonrası yarısı ve A-02'nin sipariş kısmı ORD-002 ile tamamlanır.
- [x] **ORD-002 — Sipariş sorgulama API'sini geliştir**
  - Priority: P1 | Status: DONE (22.12.2026): `GET /api/v1/orders/{id}`; `order.application.OrderQueries` (sahiplik koşulu sorgunun içinde; sipariş ve deneme durumu salt okunur REPEATABLE READ snapshot'ında); gövde §4.7 alanları + `items` (`ApiSpecification.md` §4.8'e varsayım olarak yazıldı). `GET /reservations/{id}` artık `orderId`'yi doldurur (`reservation.application.ReservationOrderLookup`, `order` modülü uygular). `OrderQueryIT` (gövde ve kalemler, `paymentStatus` `PENDING`/`UNKNOWN`/`SUCCEEDED`/`FAILED`/`VOIDED`, A-02'nin sipariş kısmı, L-09'un sipariş sonrası yarısı, `401`, UUID olmayan ID `400`) geçti; `./mvnw -q verify`: 136 unit + 460 integration testi, 0 hata | Dependencies: ORD-001, SEC-003
  - Kabul kriterleri: Order, kalemler ve `paymentStatus` (`VOIDED` dahil) sahiplik kontrolüyle döndürülür.
  - Ek (28.12.2026, MVP düzeltme turu): müşterinin kendi siparişlerinin listesi `GET /orders` eklendi (`ApiSpecification.md` §4.9; `OrderListIT`).
- [x] **PAY-001 — Ödeme simülatörünü ve `PaymentGateway` adapter'ını geliştir**
  - Priority: P0 | Status: DONE (22.12.2026): `paymentsimulator.PaymentSimulator` (her işlem tek atomik SQL, `INSERT ... ON CONFLICT`; yalnızca `simulatorDataSource` havuzu), `SimulatorPaymentGateway` (kendi thread havuzu, 3 sn istemci timeout'u; başlamamış istek → `PaymentRequestNotSentException`, başlamış ama cevapsız istek veya simülatör hatası → `PaymentOutcomeUnknownException`; correlation ID aktarımı), `ChaosPaymentGateway` (yalnızca `test` profili), `payment.application.PaymentGateway` portu; ayarlar `flashforge.payment.gateway.timeout` ve `flashforge.payment.simulator.*`. `PaymentSimulatorIT` (S-01 – S-07, P-09 (a), (c)), `PaymentGatewayIT` (S-08, chaos hataları, O-11'in simülatör kısmı), `SimulatorPaymentGatewayTest`, `PaymentSimulatorPropertiesTest`, `PaymentPropertiesTest` geçti; `./mvnw verify`: 218 unit + 586 integration testi, 0 hata. `PUT /admin/simulator/default-scenario` kabul kriterlerinde olmadığı için uygulanmadı | Dependencies: DB-013, BE-002
  - Kabul kriterleri:
    - ADR-008'deki durum makinesi; `authorize`, `query`, `void` ve `resolve` atomik SQL ile.
    - Aynı ID ile tekrarlanan `authorize` tek satır ve tek karar üretir; senaryo yalnızca satırı oluşturan istekte seçilir (ADR-008 §5a).
    - Ayrı bağlantı havuzu; 3 sn istemci timeout'u.
    - Chaos decorator (`DROP_REQUEST`, `DELAY_REQUEST`, `DROP_RESPONSE`).
    - S-01 – S-08 ve P-09 (a), (c) testleri geçer.
- [x] **PAY-002 — `OrderCreated` handler'ını ve ödeme sonucu geçişlerini geliştir**
  - Priority: P0 | Status: DONE (22.12.2026): `payment.application.PaymentInitiationHandler` (D0: `recordDispatch` + token koşullu `renewLease` tek transaction'da; `authorize` transaction dışında; sonuç geçişi + `markProcessed` tek transaction'da, `markProcessed` son yazım), `PaymentAttemptTransitions` (T4/T5/T6/T7, kapı yalnızca `PENDING` — varsayım, `Architecture.md` §6.3), `OrderPaymentTransitions` portu (`order` modülü uygular), `ReservationTransitions.confirmSale` / `releaseAfterPayment`, `InventoryService.sell`, `ReconciliationSchedule`. `PaymentInitiationIT` (T4, T5, T7, P-07 handler kısmı, P-11 (a), (b), O-12, `INVALID_REQUEST`, O-11 tam zincir), `PaymentLeaseIT` (O-15, O-16 (a), (b), P-02, P-06), `PaymentTransitionsIT` (L-01'in T4 – T7 ve D0 kısmı, kural 3 rollback'leri), `PaymentConcurrencyIT` (3 dispatcher, 45 sipariş, ×5), `PaymentHandlerLeaseRuleTest` (O-17 gerçek handler ile) geçti; `./mvnw verify`: 218 unit + 586 integration testi, 0 hata; ödeme testleri ayrıca 5 koşuda tekrarlandı (`ProjectLog.md`). CAM-003 kota iadesi için yer bırakıldı | Dependencies: ORD-001, PAY-001, RES-003, OUT-003
  - Kabul kriterleri:
    - `authorize` öncesi D0 gönderim transaction'ı: `authorization_started_at` (bir kez), `authorize_request_count + 1` ve outbox lease'inin token + süre kontrollü yenilenmesi tek transaction'da (`Architecture.md` §6.3). Attempt `PENDING` değilse veya yenileme `0` satır etkilerse `authorize` çağrılmaz.
    - Simülatör transaction dışında çağrılır.
    - Sonuç eşlemesi `Architecture.md` §6.3'e uygun (T4, T5, T6, T7).
    - Olay `PROCESSED` / `RETRY_SCHEDULED` işaretlemesi iş geçişiyle aynı transaction'da ve lease token'ı ile yapılır; `0` satır → tam rollback.
    - L-01'in T4 – T7 ve D0 kısmı, P-02, P-06, P-07, O-15 ve O-16 testleri geçer.
- [x] **PAY-003 — Belirsiz ödeme sonucu için mutabakat akışını geliştir**
  - Priority: P1 | Status: DONE (22.12.2026): `payment.application.PaymentReconciler` (tek kayıt lease claim → token + süre kontrollü yenileme → deadline öncesi `query` / `NOT_FOUND` → aynı ID, tutar ve para birimiyle `authorize`, deadline sonrası `void` → T4/T5/T7 veya R1; tur başına en fazla 20 claim, `PeriodicWorker` 5 sn), `PaymentAttemptRepository.claimNextDue` / `renewLease` / `reschedule` / `markTerminalLeased` (her terminal geçiş ve R1 üç lease alanını aynı ifadede temizler), `ReconciliationSchedule.retryDelay` / `voidRetryDelay`, lease kuralı başlangıçta (`requireCovers`), kayıt başına MDC'de correlation ID, `flashforge_worker_lease_lost_total{worker="reconciliation"}` ve `flashforge_payment_reauthorize_total` sayaçları. `ReconciliationIT` (R-01 – R-08, R-14, P-07, P-11 (c), `INVALID_REQUEST`, MDC, claim filtresi), `ReconciliationLeaseIT` (R-10, R-15, R-16 (a), (b), R-17, yeniden `authorize` öncesi yenileme, sonuç yazımı hatası → R1), `ReconciliationTransitionsIT` (L-01'in `UNKNOWN` kaynaklı kısmı), `ReconciliationConcurrencyIT` (R-09 ve dispatcher + mutabakat + T6' birlikte, ×5), `LatePaymentRecoveryIT` (P-09 (b)), `ReconciliationScheduleTest`, `ReconciliationLeaseRuleTest` (O-17) geçti; `./mvnw verify`: 241 unit + 680 integration testi, 0 hata (başlangıç: 218 + 586); eşzamanlılık ve lease testleri ayrıca 5 koşuda tekrarlandı (`ProjectLog.md`). R-11 – R-13 OPS-005 kapsamındadır | Dependencies: PAY-002
  - Kabul kriterleri:
    - Tek kayıt lease claim (`locked_by`, `locked_at`, `locked_until`); her dış çağrı öncesi token + süre kontrollü yenileme; heartbeat yok (ADR-010 §3).
    - `query` / `void` kararı; deadline öncesi `NOT_FOUND` → aynı ID, tutar ve para birimiyle `authorize` (`Architecture.md` §6.6.1); deadline sonrası `void`.
    - R1 zamanlaması: `LEAST(jitter, deadline)`; deadline sonrası süresiz void retry.
    - Terminal geçişler dahil tüm sonuç yazımlarında fencing token koşulu; `flashforge_worker_lease_lost_total` ve `flashforge_payment_reauthorize_total` metrikleri.
    - Lease/timeout konfigürasyon kuralı başlangıçta doğrulanır.
    - R-01 – R-10, R-14 – R-17, P-09 (b) ve P-11 testleri geçer.
    - Worker, kaydı işlerken kaydın `correlation_id` değerini (yoksa `CorrelationId.resolve` ile yeni ID) MDC'ye koyar ve iş bitince siler (ADR-010 §5).
- [x] **PAY-004 — Takılı PENDING ödeme kurtarma worker'ını geliştir** *(yeni — F-04)*
  - Priority: P1 | Status: DONE (22.12.2026): `payment.application.StalePendingRecoveryWorker` (tur başına en fazla 100 kayıt, her biri kendi transaction'ında `FOR UPDATE SKIP LOCKED` + T6', `PeriodicWorker` 30 sn), `PaymentAttemptTransitions.recoverNextStalePending` / `markUnknownAfterStalePending` (`STALE_PENDING`, `next_reconcile_at = clock_timestamp()`), `authorization_started_at IS NULL` olan attempt'e dokunulmaz; `flashforge_payment_stale_pending_recovered_total` sayacı ve `flashforge_payment_not_dispatched_oldest_age_seconds` gauge'u (dışa açılmaları OPS-002). `StalePendingRecoveryIT` (T6' temel, P-01, P-04 ×2, P-05, P-08, P-10 (b), (c), T6' ↔ D0 kilit yarışının iki yönü), `LatePaymentRecoveryIT` (P-03), `ReconciliationConcurrencyIT` (×5), `PaymentLeaseIT` P-06 (artık gerçek T6' geçişiyle) geçti | Dependencies: PAY-003, OUT-005
  - Kabul kriterleri:
    - T6': yalnızca `authorization_started_at` 5 dakikadan eski `PENDING` → `UNKNOWN` (`STALE_PENDING`); `authorization_started_at IS NULL` olan attempt'lere hiçbir zaman dokunulmaz; kayıt başına tek transaction + `SKIP LOCKED`.
    - `flashforge_payment_stale_pending_recovered_total` ve `flashforge_payment_not_dispatched_oldest_age_seconds` metrikleri.
    - P-01, P-03, P-04, P-05, P-08 ve P-10 testleri geçer.
    - Worker, kaydı işlerken kaydın `correlation_id` değerini (yoksa `CorrelationId.resolve` ile yeni ID) MDC'ye koyar ve iş bitince siler (ADR-010 §5).

## 8. Outbox ve background processing

- [x] **OUT-001 — Outbox writer'ı iş transaction'larına bağla**
  - Priority: P0 | Status: DONE (22.12.2026): `outbox.application.OutboxWriter` (`Propagation.MANDATORY`; transaction yoksa reddeder), `outbox.domain.OutboxEventType` / `AggregateType` (§6.9 kataloğu; payload alan adları birebir doğrulanır), `OutboxEventRepository` (JDBC, `PENDING`, `next_attempt_at = clock_timestamp()`, MDC'den `correlation_id`); `ReservationCreated` T1'e bağlandı. `OutboxWriterIT`, `OutboxWriterTest`, `ReservationIT` (O-01, O-02, O-18, I-03'ün Outbox kısmı) geçti; `./mvnw -q verify`: 103 unit + 262 integration testi, 0 hata | Dependencies: DB-009, RES-001
  - Kabul kriterleri:
    - `ReservationCreated` T1'e bağlanmış; writer, `correlation_id` ve katalog doğrulamasıyla diğer geçişler için hazır; iş transaction'ı geri alınırsa olay da geri alınır (O-01, O-02).
    - Dispatcher (OUT-002, OUT-003) gelene kadar olaylar `PENDING` kalır; hiçbir kod onları `PROCESSED` yapmaz (O-18). *(22.12.2026: OUT-002 – OUT-004 ile O-18 "olay `PENDING` yazılır; işlenmesi O-09" olarak revize edildi, `TestingStrategy.md` §3.5.)*
- [x] **OUT-002 — Worker claim ve lease mekanizmasını geliştir**
  - Priority: P0 | Status: DONE (22.12.2026): `outbox.application.OutboxDispatcher.runOnce` (tur başına en fazla 50 claim, `PeriodicWorker` ile 2 döngü × 500 ms), `OutboxEventRepository.claimNext` (§6.8'deki tek ifadelik `UPDATE ... WHERE id = (SELECT ... LIMIT 1 FOR UPDATE SKIP LOCKED)`, `statement_timestamp()` ile seçim, `clock_timestamp()` ile `locked_at`/`locked_until`, `attempt_count + 1`, süresi dolmuş `PROCESSING` kurtarma), `shared.worker.LeaseTokens` (claim başına `<instanceId>:<uuid>`), tüm yazımlarda token koşulu, `OutboxEventCompletion.renewLease` (token + süre kontrollü yenileme), `shared.worker.WorkerLeaseProperties` (`flashforge.worker.{lease,statement-timeout}`; lease/timeout kuralı başlangıçta), olay başına correlation ID MDC'de. `OutboxDispatcherIT` (O-04, O-05 ×2, O-14, O-16'nın outbox kısmı, tek kayıt claim, `SKIP LOCKED`, yalnızca vadesi gelmiş olaylar, `max-per-poll`), `OutboxDispatcherConcurrencyIT` (O-03: 3 eşzamanlı dispatcher, 300 olay ×5 ve tek olay 20 tur ×5), `OutboxConfigurationTest` (O-17), `OutboxDispatcherTest`, `PeriodicWorkerTest`, `ScheduledWorkersIT` geçti; `./mvnw verify`: 178 unit + 493 integration testi, 0 hata | Dependencies: OUT-001, BE-006
  - Kabul kriterleri: ADR-010'daki tek kayıt claim SQL'i (`LIMIT 1`, `locked_at`, claim başına benzersiz token) ve tur başına üst sınırlı döngü; `PROCESSING` + süresi dolmuş lease kurtarma; tüm yazımlarda fencing token; token + süre kontrollü yenileme primitifi (handler'lar için); lease/timeout konfigürasyon kuralı; batch claim yok (O-03, O-04, O-05, O-14, O-17). *(21.12.2026: "batch 5 ve kalan lease kontrolü" kriteri ve O-13 kaldırıldı.)* Worker, kaydı işlerken kaydın `correlation_id` değerini (yoksa `CorrelationId.resolve` ile yeni ID) MDC'ye koyar ve iş bitince siler (ADR-010 §5).
- [x] **OUT-003 — Idempotent event handler altyapısını geliştir**
  - Priority: P0 | Status: DONE (22.12.2026): `OutboxEventHandler` sözleşmesi (transaction dışında çağrılır; iş etkisi + `OutboxEventCompletion.markProcessed` aynı transaction'da, `0` satır → `OutboxLeaseLostException` + tam rollback; idempotency §6.9 iş anahtarıyla koşullu geçiş), `OutboxEventHandlerRegistry` (tipe göre tek handler), `OutboxEventType.handlerRequired()`; katalogda handler'ı "Yok" olan tipler `PROCESSED`; handler'ı henüz kayıtlı olmayan `OrderCreated` claim edilmez ve `PENDING` kalır (varsayım, `Architecture.md` §6.8). `OutboxDispatcherIT` (O-09, HTTP isteğinden gelen `ReservationCreated`'ın işlenmesi, O-11'in handler'a kadarki kısmı, tamamlamanın iş transaction'ıyla birlikte commit/rollback olması, transaction dışı çağrının reddi), `OutboxEventHandlerRegistryTest` geçti | Dependencies: OUT-002
  - Kabul kriterleri: Handler idempotency'si olay kataloğundaki iş anahtarına dayanır (`Architecture.md` §6.9); `PROCESSED` işaretlemesi iş geçişiyle aynı transaction'da; handler'ı olmayan olaylar `PROCESSED` (O-09, O-11).
- [x] **OUT-004 — Retry ve backoff politikasını geliştir**
  - Priority: P1 | Status: DONE (22.12.2026): `OutboxRetryPolicy` (saf fonksiyon, enjekte rastgelelik: `jitter(min(10 sn × 2^(n−1), 5 dk))`, ±%20; `attempt_count ≥ 10` hatada ve claim'de `> 10` → `DEAD_LETTER`), `NonRetryableOutboxEventException` (kalıcı hata → hemen `DEAD_LETTER`), diğer exception'lar geçici → `RETRY_SCHEDULED`; `last_error` en fazla 1000 karakter, DB hatalarında yalnızca tip + SQLSTATE; `flashforge.outbox.retry.*`; `flashforge_outbox_dead_letter_total` ve `flashforge_worker_lease_lost_total` sayaçları. `OutboxRetryIT` (O-07, O-12'nin outbox kısmı, O-06'nın dispatcher kısmı, kalıcı hata, tamamlamadan dönen handler, `last_error` sınırı, eski sahibin hata yazımı `0` satır), `OutboxRetryPolicyTest` (jitter uçları 0,8/1,2), `OutboxErrorsTest` geçti | Dependencies: OUT-003
  - Kabul kriterleri: Geçici ve kalıcı hata ayrımı; 10 sn × 2^n (en fazla 5 dk) ± %20 jitter; en fazla 10 deneme (O-07, O-12).
- [x] **OUT-005 — Dead Letter ve manuel replay akışını geliştir**
  - Priority: P1 | Status: DONE (22.12.2026): `POST /api/v1/admin/events/{eventId}/replay` (`outbox.api.AdminOutboxEventController`, `outbox.application.OutboxReplay`): `ADMIN` + CSRF; tek transaction'da satır kilidi, yalnızca `DEAD_LETTER` → `PENDING`, `attempt_count = 0`, hemen vadeli, `last_error = NULL` (varsayım; önceki hata audit'te) ve `OUTBOX_EVENT_REPLAYED` audit kaydı; diğer durumlar `409 EVENT_NOT_REPLAYABLE`, olmayan olay `404 EVENT_NOT_FOUND`. `OutboxReplayIT` (12 test: O-08 A0 replay → ödeme, sonucu olan `OrderCreated` replay'i `authorize` göndermez, mutabakat lease'i sırasında replay, handler'sız tip, 4 durumda `409`, ikinci replay, 8 eşzamanlı replay → tek replay ve tek audit, `404`/`400`, `401`/`403`/CSRF) geçti; O-06'nın dispatcher ve sayaç kısmı OUT-004'tedir. `GET /admin/events` OPS-001'dedir | Dependencies: OUT-004, SEC-002, DB-010
  - Kabul kriterleri: Sürekli çöken olay `DEAD_LETTER` olur; yalnızca `DEAD_LETTER` replay edilir; audit log (O-06, O-08).

## 9. Security ve Operations

- [x] **SEC-001 — Authentication/authorization modelini kararlaştır**
  - Priority: P0 | Status: DONE (21.12.2026: ADR-012 kullanıcı tarafından kabul edilmişti; görev durumu bu tarihte güncellendi) | Dependencies: PL-001
  - Kabul kriterleri: ADR-012 (session, CSRF, CORS, roller, sahiplik) kullanıcı tarafından onaylanmış veya revize edilmiş.
- [x] **SEC-002 — Spring Security yapılandırmasını geliştir**
  - Priority: P0 | Status: DONE (21.12.2026): `SecurityConfiguration`, `csrf.spa()` (Spring Security 7.2.1 referansıyla doğrulandı), cookie ayarları; A-01, A-04, A-05 `SecurityIT` ile geçti | Dependencies: SEC-001, BE-001, BE-003, DB-012
  - Kabul kriterleri:
    - Security filter chain, Spring Session JDBC, cookie ayarları.
    - `CookieCsrfTokenRepository`; SPA için önerilen yapılandırma kullanılan sürümün resmi dokümantasyonuyla doğrulanmış.
    - `/admin/**` için `ROLE_ADMIN`; actuator'da yalnızca `health` erişilebilir kalır.
    - A-01, A-04 ve A-05 testleri geçer.
- [x] **SEC-003 — Kimlik ve sahiplik kontrolünü uygula** *(yeni — F-05)*
  - Priority: P0 | Status: DONE (22.12.2026): `/auth/csrf`, `login`, `logout`, `me`; `CurrentUser`; sahiplik kuralı; A-06, A-07, A-09 testleri geçti | Dependencies: SEC-001, SEC-002, DB-012
  - Kabul kriterleri:
    - Customer ve Admin kullanıcı kayıtları; giriş, çıkış ve `/auth/me`.
    - `CurrentUser` principal çözümü.
    - Sahiplik koşulu (`customer_id = :principalId`) için ortak repository kuralı.
    - A-06, A-07 ve A-09 testleri geçer. A-02 RES-002/ORD-002'de, A-03 ORD-001'de, A-08 RES-001'de doğrulanır.
- [x] **OPS-001 — Admin operasyon listeleme API'lerini geliştir**
  - Priority: P1 | Status: DONE (23.12.2026): `GET /api/v1/admin/{inventory,reservations,orders,payments,events}`; ortak `shared.query` (`ListParameters`, `ListDefinition`, `SqlConditions`, `PageView`): offset sayfalama (`size` ≤ 100), endpoint başına allowlist filtreler (durum, entity ID'leri, `createdFrom`/`createdTo`) ve sıralama alanları; bilinmeyen parametre, sıralama alanı, tekrarlanan veya hatalı değer `400 VALIDATION_FAILED`; SQL yalnızca koddaki sabit parçalardan. Listeler kendi modüllerinde (`*ListRepository`, `Admin*Queries`, `Admin*Controller`; `Architecture.md` §4). `GET /admin/events` `ApiSpecification.md` §5.4'te OPS-001'e bağlandığı için eklendi. `overdue=true` ve manuel mutabakat OPS-005'e bırakıldı (`overdue` şimdilik `400`). `AdminListsIT`, `AdminInventoryIT`, `ListParametersTest`, `SqlConditionsTest` geçti; `SecurityIT`'in "Admin endpoint'i yok → 404" varsayımı güncellendi | Dependencies: ORD-002, RES-002, DB-010, SEC-002
  - Kabul kriterleri: Stok, sipariş, rezervasyon ve ödeme listeleri allowlist filtreleriyle sorgulanabilir.
  - Ek (28.12.2026, MVP düzeltme turu): `GET /admin/campaigns` ve `GET /admin/operations/summary` eklendi (`ApiSpecification.md` §5.5, §5.6; `AdminCampaignListIT`, `OperationsSummaryIT`).
- [x] **OPS-002 — Actuator ve metrik temelini ekle**
  - Priority: P1 | Status: DONE (23.12.2026): `/actuator/metrics` açıldı ve security chain'de `ADMIN` oturumuna bağlandı; `/actuator/health` herkese açık ve detaysız kaldı, `/actuator` altındaki diğer her yol `ADMIN` ister (anonim `401`, `CUSTOMER` `403`, açılmamış endpoint Admin'e `404`). Yeni bağımlılık yok (Micrometer Actuator ile gelir; Prometheus registry'si DEFERRED olduğu için OPS-003'e kaldı). §13 sayaçları başlangıçta `0` ile kaydedilir; yeni sayaçlar `flashforge_http_service_busy_total` (`ApiExceptionHandler`) ve `flashforge_reservation_expired_total` (`ReservationExpiryWorker`). DB'den okunan gauge'lar (`flashforge_outbox_oldest_pending_age_seconds`, overdue gauge'ları) istek thread'inde sorgu çalıştırmaz: `shared.metrics.GaugeRefreshWorker` worker scheduler'da 15 sn'de bir yeniler (`flashforge.metrics.gauge-refresh.*`). `flashforge_inventory_reserved{product}` sınırsız kardinalite nedeniyle eklenmedi. Kararlar `Architecture.md` §12, §13, `ProjectTechnology.md` §7, §10.1'de. `OperationalMetricsIT`, `GaugeRefreshWorkerTest`; `SecurityIT`, `ApplicationStartupIT` (anonim actuator `404` → `401`), `DatabasePolicyIT` (service busy), `ReservationExpiryIT` (expired sayacı), `ScheduledWorkersIT` güncellendi; `./mvnw -q verify` başarılı: 902 integration + 309 unit test, 0 hata (başlangıç: 841 + 305) | Dependencies: BE-005
  - Kabul kriterleri: Health ve `Architecture.md` §13'teki metrikler güvenli biçimde erişilebilir.
- [x] **OPS-003 — Prometheus/Grafana dashboard'larını ekle**
  - Priority: P2 | Status: DONE (24.12.2026, proje sahibinin onayıyla; DEFERRED → ACCEPTED): `micrometer-registry-prometheus` (Boot BOM). Scrape için ayrı dinleyici (`flashforge.metrics.scrape.*`, varsayılan `127.0.0.1:8081`) yalnızca `GET /actuator/prometheus` yanıtlar, kendi security chain'i vardır (CSRF ve oturum yok), Compose'ta host'a yayınlanmaz. Ana porttaki `/actuator/**` kuralları değişmedi (`prometheus` orada da `ADMIN` ister, health herkese açık ve detaysız; ADR-013). Yeni Observation timer'ları sabit `outcome` kümeleriyle: rezervasyon, sipariş, stok ayırma, expiry birimi, outbox olayı, mutabakat attempt'i; `flashforge_reservation_expiry_runs_total{result}`; `http.server.requests` için sabit gecikme kovaları; üç Hikari havuzu ayrı adlarla. `/actuator/**` gözlemlenmez. `infrastructure/observability/`: Prometheus yapılandırması ve §13 alarm kuralları (`promtool`: 9 kural), Grafana provisioning (Prometheus + Tempo veri kaynakları) ve sürümlü `flashforge-backend.json` dashboard'u (21 panel). Compose `observability` profili: `prom/prometheus:v3.17.0`, `grafana/grafana:13.4.1`, `grafana/tempo:2.10.11`; portlar `127.0.0.1`; Grafana admin `.env`'den (parola yoksa başlamaz), anonim erişim kapalı. **Gerçek doğrulama (24.12.2026, `--profile app --profile observability up --build --wait`):** Prometheus hedefi `app:8081` `up`; PromQL ile `http_server_requests_seconds_count` (15 seri), `hikaricp_connections_max` (http 20 / worker 4 / simulator 2), rezervasyon sonuçları (`created` 2, `replayed` 1, `limit_exceeded` 1, `campaign_not_active` 1), sipariş `created` 1, outbox olay tipleri `processed`, expiry `expired` 1, p95 gecikme ve outbox yaşı veri döndürdü. Host'tan `8081` erişilemez, `8080/actuator/prometheus` anonim `401`. Grafana: anonim `401`, iki veri kaynağı sağlıklı, dashboard provision edilmiş; 21 panelin sorgusu `/api/ds/query` ile `200` döndü (boş kalan iki sorgu: 5xx ve mutabakat, kaynak olay yoktu). Varsayılan `docker compose up -d --wait` yalnızca PostgreSQL'i başlatıyor. Testler: `MetricsScrapeIT` (13), `OperationalMetricsIT` güncellendi, unit testlerde observation sayaçları; `./mvnw -q clean verify` başarılı: 993 integration + 313 unit test, 0 hata (başlangıç: 976 + 313) | Dependencies: OPS-002
  - Kabul kriterleri: Throughput, latency, hata, iki DB havuzu, worker, overdue ve outbox yaşı görünür.
- [x] **OPS-004 — OpenTelemetry tracing ekle**
  - Priority: P2 | Status: DONE (24.12.2026, proje sahibinin onayıyla): `spring-boot-starter-opentelemetry` (Micrometer Tracing + OpenTelemetry bridge + OTLP/HTTP exporter, Boot BOM; `micrometer-registry-otlp` dışlandı; Java agent yok). Propagation yalnızca W3C. HTTP server span'leri otomatik; iş span'leri `reservation create` → `inventory reserve`, `order create`, olay başına `outbox dispatch`, attempt başına `payment reconciliation`, birim başına `reservation expiry`. Worker birimleri kendi trace'ini başlatır; `none_due` birimleri export edilmez. Spring Security span'leri kapalı; JDBC span'i yok (Boot'un yönettiği bir modül yok; ADR-013). Log deseni `[correlationId] [traceId,spanId]`; correlation ID iş kimliği olarak kalır ve span'e `flashforge.correlation_id` olarak yazılır. Export ve sampling env ile ayarlanır (`FLASHFORGE_TRACING_*`; varsayılan export kapalı, sampling `0.1`). **Gerçek doğrulama (24.12.2026):** Tempo'da gönderilen `traceparent` (trace `4bf92f35…`, parent `00f067aa0ba902b7`) devam etti: `http post /api/v1/reservations` → `reservation create` → `inventory reserve`; worker trace'leri kök span olarak (`outbox dispatch` 6 trace, `reservation expiry` 1 trace; 193 `none_due` biriminden hiçbiri export edilmedi); worker log satırı correlation ID ve Tempo'daki trace ID ile aynı. Tempo durdurulunca istekler `200` ve ~8 ms kaldı, log'a export hatası yazıldı. `TracingIT` (4): W3C devamı ve log deseni, span hiyerarşisi ve sır yokluğu, worker'ın kendi trace'i, erişilemeyen OTLP endpoint'iyle çalışma; `ReconciliationIT` observation sayaçları; `./mvnw -q clean verify` başarılı: 993 integration + 313 unit test, 0 hata | Dependencies: BE-005
  - Kabul kriterleri: Trace bağlamı ana istekte ve worker akışında izlenebilir.
- [x] **OPS-005 — Overdue ödeme operasyonlarını geliştir** *(yeni — F-08)*
  - Priority: P1 | Status: DONE (23.12.2026): `GET /admin/payments?overdue=true` (yalnızca `true`; diğer filtrelerle birleşir; snapshot başında okunan tek DB saati anıyla `reconcile_deadline_at < :an`) ve `POST /admin/payments/{paymentAttemptId}/reconcile` (`payment.application.ManualReconciliation`): worker'ın lease alanları, token ve lease süresiyle tek kayıt claim + `PAYMENT_RECONCILE_TRIGGERED` audit aynı transaction'da, ardından `PaymentReconciler.reconcile` (durum mantığı tekrarlanmadı; deadline öncesi `query`, `NOT_FOUND` → aynı ID ile `authorize`; sonra `void`). Hatalar `404 PAYMENT_NOT_FOUND`, `409 PAYMENT_NOT_RECONCILABLE`, `409 RECONCILIATION_IN_PROGRESS`; hiçbiri yazmaz. Gauge'lar `PaymentGauges` (overdue sayısı, en eski overdue'nun deadline'dan beri yaşı); `flashforge_payment_not_dispatched_oldest_age_seconds` PAY-004'teki gibi. Alarm kuralları Prometheus olmadığı için `Architecture.md` §13'te PromQL tablosu olarak (PROPOSED). Zorla `FAILED` / stok bırakma yok. Kod `payment` modülündedir (`Architecture.md` §4 notu). `ManualReconciliationIT` (R-11 – R-14; worker ile yarış `@RepeatedTest(20)`, iki Admin yarışı `@RepeatedTest(5)`: her tekrarda tek sahip, tek `authorize`, tek T4), `OverduePaymentsIT` (sınır: deadline = karşılaştırma anı → overdue değil, 1 µs önce → overdue), `AdminListsIT` güncellendi; `./mvnw -q verify` başarılı: 902 integration + 309 unit test, 0 hata (başlangıç: 841 + 305) | Dependencies: PAY-003, OPS-001, OPS-002, SEC-002, DB-010
  - Kabul kriterleri:
    - `GET /admin/payments?overdue=true` ve `POST /admin/payments/{id}/reconcile` (`Architecture.md` §6.10).
    - Overdue gauge'ları, `flashforge_payment_not_dispatched_oldest_age_seconds` gauge'u ve alarm kuralları (§13).
    - Manuel mutabakat, worker ile aynı tek kayıt lease ve token kurallarını kullanır; deadline öncesi `NOT_FOUND` → aynı ID ile `authorize`.
    - Zorla `FAILED` yapma veya stok serbest bırakma yok. Gönderilmemiş (A0) ödemeler için tek manuel araç OUT-005 replay'idir.
    - R-11 – R-13 testleri geçer.
- [x] **OPS-006 — Idempotency cleanup worker'ını geliştir** *(yeni — F-15)*
  - Priority: P1 | Status: DONE (22.12.2026): `IdempotencyCleanupWorker.runOnce`: `DELETE ... WHERE id IN (SELECT id ... WHERE expires_at < statement_timestamp() LIMIT 1000 FOR UPDATE SKIP LOCKED)`, kısa grup gelene kadar; 5 dk aralıkla worker scheduler'ında; `flashforge.idempotency.cleanup.{enabled,interval,batch-size}`; grup başına yeni correlation ID. `IdempotencyCleanupIT` (I-13; 2.500 kayıt → 1000/1000/500 grup, her grup ayrı correlation ID; kilitli kayıt beklenmeden atlanır), `ScheduledWorkersIT`, `IdempotencyCleanupPropertiesTest` geçti; `./mvnw -q verify` başarılı | Dependencies: DB-008, BE-006
  - Kabul kriterleri: 5 dakikada bir, 1000'lik gruplar hâlinde `SKIP LOCKED` ile siler; yalnızca `expires_at` geçmiş kayıtları siler (I-13). Worker kendi başlattığı iş için yeni bir correlation ID üretip MDC'ye koyar ve iş bitince siler (ADR-010 §5).

## 10. Frontend

- [x] **FE-001 — Frontend uygulama iskeletini kur**
  - Priority: P1 | Status: DONE (27.12.2026): Storefront (`/`) ve Admin (`/admin`) layout ve route'ları, 404 ve hata sayfaları, API istemcisi, `QueryClient`; strict `typecheck`, `lint`, 59 test ve `build` exit 0; `npm run dev` ile açılıyor | Dependencies: ENV-003
  - Kabul kriterleri: React/TS/Vite uygulaması çalışır ve strict typecheck başarılı.
- [x] **FE-002 — Tailwind theme token'larını tek kaynağa indir**
  - Priority: P1 | Status: DONE (27.12.2026): tek kaynak `frontend/src/styles/theme.css` (`documents/Design/`'dan taşındı); `variables.css` yüklenmiyor. Kanıt: `theme.test.ts` ve build çıktısında arama (0 sonuç); 91 test, `typecheck`, `lint`, `build` exit 0 | Dependencies: FE-001, PL-003
  - Kabul kriterleri: `theme.css` çalışma zamanı kaynağıdır; tekrarlanan token dosyası yüklenmez.
- [x] **FE-003 — Storefront layout ve ürün/kampanya ekranlarını geliştir**
  - Priority: P1 | Status: DONE (27.12.2026): `/`, `/campaigns/:campaignId`, `/products`, `/products/:productId`; yalnızca public endpoint'ler; her ekranda loading, empty, error (`code` + `correlationId`) ve `503` için `Retry-After`'a uyan tekrar. 375 frontend testi, `typecheck`, `lint`, `build` exit 0; gerçek backend'e karşı 51 durum × 360/768/1280 ekran görüntüsü; bağımsız görsel QA 3. turda geçti (4,90/5; `ProjectLog.md` 27.12.2026) | Dependencies: FE-002, CAT-002, CAM-002, CAM-004
  - Kabul kriterleri: Responsive ürün ve kampanya sayfaları; loading, empty ve error durumları.
- [x] **FE-004 — Rezervasyon ve checkout akışını geliştir**
  - Priority: P0 | Status: DONE (28.12.2026): kampanyadan rezervasyon, sipariş ve ödeme durumu; eylem başına bir `Idempotency-Key`, sınırlı tekrar, `UNKNOWN` / `VOIDED` mesajları. Bağımsız inceleme (8 bulgu) ve görsel QA (geçti, 4,46; 16 bulgu) sonrası bulguların hepsi düzeltildi; 613 frontend testi, `typecheck`, `lint`, `build` exit 0 (`ProjectLog.md` 28.12.2026) | Dependencies: FE-003, FE-007, RES-001, RES-002, ORD-001, ORD-002, SEC-003
  - Kabul kriterleri: Uçtan uca akış; tekrar denemelerde aynı `Idempotency-Key`; `503` sonrası tekrar; `UNKNOWN` / `VOIDED` mesajları (`FrontendArchitecture.md` §6).
- [x] **FE-005 — Admin layout ve temel tabloları geliştir**
  - Priority: P1 | Status: DONE (28.12.2026): genel bakış, yedi liste (filtre, sıralama, sayfalama adreste), ürün, stok ve kampanya yazma işlemleri. `eac56ad` + QA düzeltmeleri; 509 frontend testi, `typecheck`, `lint`, `build` exit 0; görsel QA geçti (4,22–4,56), 26 bulgunun hepsi ele alındı (`ProjectLog.md` 28.12.2026) | Dependencies: FE-002, FE-007, SEC-002, OPS-001
  - Kabul kriterleri: Admin route ve layout, navigation, liste/filtre ve durumlar çalışır.
- [x] **FE-006 — Admin olay ve operasyon ekranlarını geliştir**
  - Priority: P2 | Status: DONE (28.12.2026): olay ve ödeme görünümleri, replay, gecikmiş ödemeler ve "Mutabakatı tetikle", genel bakışta durum sayıları. 654 frontend testi, `typecheck`, `lint`, `build` exit 0; bağımsız inceleme onayladı, görsel QA geçti (4,22–4,44) (`ProjectLog.md` 28.12.2026) | Dependencies: FE-005, OUT-005, OPS-002, OPS-005
  - Kabul kriterleri: Olay geçmişi, hata, retry ve replay; overdue ödeme listesi ve "Mutabakatı tetikle" aksiyonu; temel metrikler.
- [x] **FE-007 — Giriş, oturum ve CSRF entegrasyonunu geliştir** *(yeni — F-05)*
  - Priority: P0 | Status: DONE (27.12.2026): `/login`, çıkış, CSRF istemcisi (tek yenileme + tek tekrar), `401` yönlendirmesi, güvenli dönüş adresi, `RequireRole` (yalnızca UX). 252 frontend testi, `typecheck`, `lint`, `build` exit 0; gerçek backend'e karşı curl ve headless Edge ile doğrulandı; bağımsız güvenlik incelemesinin 7 bulgusu ele alındı (`ProjectLog.md` 27.12.2026) | Dependencies: FE-001, SEC-003
  - Kabul kriterleri: Giriş ve çıkış ekranları; `/auth/csrf` + `X-XSRF-TOKEN`; `401` → giriş yönlendirmesi; rol bazlı route koruması (yalnızca UX içindir; güvenliği backend sağlar).

## 11. Test ve kalite

- [x] **TEST-001 — Backend unit test temelini kur**
  - Priority: P0 | Status: DONE (21.12.2026, `feature/backend-foundation-inventory`): surefire (`*Test`) `verify` içinde çalışıyor; `InventoryServiceTest` (7 test) | Dependencies: BE-001
  - Kabul kriterleri: Domain ve application testleri Maven verify içinde çalışır.
- [x] **TEST-002 — PostgreSQL Testcontainers integration testlerini kur**
  - Priority: P0 | Status: DONE (21.12.2026, `feature/backend-foundation-inventory`): failsafe (`*IT`) ve `postgres:18.7` hazır. `InvariantAssertions` mevcut; şu an envanter sınırlarını kapsıyor, invariant 5 DB-005 ile eklenecek | Dependencies: DB-002
  - Kabul kriterleri: Testler gerçek PostgreSQL major sürümüyle çalışır; `InvariantAssertions` yardımcısı hazır.
- [x] **TEST-003 — Overselling concurrency testini yaz**
  - Priority: P0 | Status: DONE (22.12.2026): envanter seviyesi `InventoryConcurrencyIT` (21.12.2026); use-case seviyesi `ReservationOversellingIT`: HTTP + oturum + CSRF üzerinden 1.000 farklı müşteri ve anahtar, tek bariyer, 100 stok → 100 `201`, 900 `409 INSUFFICIENT_STOCK`; DB'de 100 rezervasyon, `reserved_quantity = 100`, 100 `PENDING` `ReservationCreated`, 100 idempotency kaydı, `InvariantAssertions` geçti. Tam `verify` içinde 1 + ayrı 5 koşu, hepsi başarılı (~8 sn/koşu; `503` hiç oluşmadı) | Dependencies: INV-002, RES-001, OUT-001, TEST-002
  - Kabul kriterleri:
    - Rezervasyon use case'i üzerinden, farklı müşteri ve key'lerle 100 stok / 1.000 istek: 100 başarılı, 900 `INSUFFICIENT_STOCK`.
    - Veritabanında 100 rezervasyon, `reserved_quantity = 100`, 100 `PENDING` `ReservationCreated` ve 100 idempotency kaydı; overselling ihlali sıfır (`TestingStrategy.md` §3.2).
- [x] **TEST-004 — Idempotency ve durum geçiş testlerini yaz**
  - Priority: P0 | Status: DONE (23.12.2026): I-01 – I-15 ve L-01 – L-11 (+ L-12) önceki görevlerin testleriyle zaten karşılanıyordu; her kimlik gerçek bir testle eşlendi (`TestingStrategy.md` §3.3 ve §3.4 kapsam tabloları). Yeni iş: L-07 `@RepeatedTest(20)` → `@RepeatedTest(50)`; 50 tekrarın tamamı geçti (`OrderLockWaitIT` 53 test, 0 hata). Tam `verify`: 733 integration + 257 unit test, 0 hata/atlama | Dependencies: RES-003, ORD-001, PAY-002, TEST-002
  - Kabul kriterleri: I-01 – I-15 ve L-01 – L-11 testleri geçer; L-07 en az 50 tekrarda flaky değil.
- [x] **TEST-005 — Outbox rollback, retry ve recovery testlerini yaz**
  - Priority: P0 | Status: DONE (23.12.2026): O-01 – O-12, O-14 ve O-17 OUT-001 – OUT-005, PAY-002 ve RES/ORD testleriyle gerçek PostgreSQL üzerinde zaten karşılanıyordu; her kimlik bir testle eşlendi (`TestingStrategy.md` §3.5 kapsam tablosu). Çökme/retry kanıtı: O-04, O-05, O-14 (lease sonrası yeniden claim, eski sahibin yazımı geri alınır), O-07/O-06 (retry, dead letter), O-08 (replay tek etki). Yeni test gerekmedi (mükerrer test yazılmadı). Tam `verify`: 733 integration + 257 unit test, 0 hata/atlama | Dependencies: OUT-005, TEST-002
  - Kabul kriterleri: O-01 – O-12, O-14 ve O-17 testleri gerçek PostgreSQL'de geçer (O-13 kaldırıldı; O-15 ve O-16 PAY-002 kapsamındadır); çökme ve retry senaryolarında kayıp veya çift iş etkisi yok.
- [x] **TEST-006 — Frontend component testlerini ekle**
  - Priority: P1 | Status: DONE (28.12.2026): 28 dosya, 654 test, 0 hata/atlama; form, loading, error ve empty state, idempotent tekrar, `503`, ödeme durumları, filtreler, replay ve mutabakat (`TestingStrategy.md` §6 kapsam tablosu). 29.12.2026: 29 dosya, 672 test | Dependencies: FE-003
  - Kabul kriterleri: Kritik form, loading, error ve empty state testleri var.
- [x] **TEST-007 — Playwright E2E ana akışlarını ekle**
  - Priority: P1 | Status: DONE (28.12.2026): 21 senaryo gerçek backend ve PostgreSQL'e karşı; yerelde art arda üç koşu, CI'da ayrı `e2e` job'ı (3 dk 3 sn; koşu 52180791835). `a054060`. 29.12.2026: 22 senaryo | Dependencies: FE-004, FE-005
  - Kabul kriterleri: Müşteri giriş + satın alma ve admin görüntüleme senaryoları geçer.
- [x] **TEST-008 — k6 benchmark senaryolarını oluştur**
  - Priority: P1 | Status: DONE (25.12.2026): `tests/performance/` — k6 (`grafana/k6:2.4.0`) senaryoları, izole `flashforge-perf` Compose projesi (ayrı PostgreSQL ve volume, app `127.0.0.1:18080`), her koşu için üretilen parolalarla 3.000 müşteri seed'i, havuz örnekleme (scrape dinleyicisi), `pg_stat_*` ve `docker stats` örnekleri, invariant SQL'i ve sonda `down -v`; tek komut `bash tests/performance/run.sh <senaryo>`. Dört senaryo gerçekten koşuldu (`PerformanceBaseline.md`): baseline 41 istek/sn, rezervasyon p95 31 ms; ramp-up en yüksek ~577 istek/sn (~132 rezervasyon/sn), gecikme 100 it/sn basamağında kırılıyor; spike 2.000 müşteri / 500 stok → 500 `201` + 1.500 `INSUFFICIENT_STOCK`, burst 6,8 sn; sustained 50 it/sn × 5 dk, 204 istek/sn, rezervasyon p95 48 ms. Dört senaryoda `503` = 0, havuz timeout = 0, deadlock = 0; HTTP havuzu ramp-up ve spike'ta dolu (20 aktif, 180 bekleyen, en uzun acquire 2,46 sn < 3 sn). Bütün invariant'lar (overselling, invariant 5/6, idempotency, outbox, k6 `201` = DB) geçti. Darboğaz: sıcak `inventory` satırı üzerindeki kilit sırası; sayısal hedef yok (PL-005), sonuçlar baseline'dır. Elle tetiklenen `benchmark.yml` (`workflow_dispatch`) eklendi, GitHub'da henüz koşulmadı | Dependencies: TEST-003
  - Kabul kriterleri: Baseline, ramp-up, spike ve sustained load raporlanır; havuz ve `503` ölçümleri dahil.
- [x] **TEST-009 — Chaos ve fault injection senaryolarını tamamla**
  - Priority: P1 | Status: DONE (25.12.2026): `TestingStrategy.md` §8'in her satırı test sınıfı#metoduna eşlendi ve "Kapsam eşlemesi ve tekrar" tablosunda dokümante edildi. §8 senaryoları (P-01 – P-04, P-08 – P-11, O-15, O-16, R-08, R-15 – R-17 dahil) her `./mvnw verify`'da 20 kez koşar (`support/Repetitions.java`: `@RepeatedTest(Repetitions.CHAOS)` / parameterized satırlar 20 kez); L-04 (200) ve L-07 (50) önceden tekrarlıydı; D-04 ve L-11 build'de 1 / 3 kez, ayrı hedefli koşuda 20'şer kez geçti. Proje sahibinin hata listesi için yeni `chaos/DatabaseOutageIT` (X-01 – X-05: kesintide istek ve worker turları, transaction ortasında kopan bağlantı, lease tutarken DB kaybı) ve `chaos/WorkerCrashIT` (X-06, X-07: expiry worker'ı ve ödeme handler'ı birim ortasında ölür), her biri 20 tekrar; hata enjeksiyonu yalnızca test kodunda (`support/DatabaseChaos.java`: advisory-lock kapı trigger'ı, `pg_terminate_backend`, `ALLOW_CONNECTIONS false`). Bulunan hata düzeltildi: kesintide oturumlu istekler Tomcat HTML `500` alıyordu → `shared/error/FilterDatabaseFailureFilter` (`503 SERVICE_BUSY` problem+json). Doğrulama: tek başına tam `./mvnw -q clean verify` (exit 0): Surefire 318 test, Failsafe 2.083 test; 0 failure, 0 error, 0 skipped, 0 flake | Dependencies: TEST-005, PAY-003, PAY-004
  - Kabul kriterleri: `TestingStrategy.md` §8 tablosundaki senaryolar (P-01 – P-04, P-08 – P-11, O-15, O-16, R-08, R-15 – R-17 dahil) dokümante edilmiş ve ≥ 20 tekrarda flaky olmadan geçer.

## 12. Dokümantasyon ve teslim

- [x] **DOC-001 — README kurulum ve demo adımlarını yaz**
  - Priority: P1 | Status: DONE (28.12.2026): kurulum, ilk hesaplar, ilk satış, testler, demo ve gözlemlenebilirlik; adımlar temiz bir klonda ve ayrı bir Compose projesinde uygulandı (`ProjectLog.md` 28.12.2026) | Dependencies: ENV-004
  - Kabul kriterleri: Proje, temiz bir ortamda README adımlarıyla çalıştırılabilir.
- [x] **DOC-002 — Architecture/Database/API belgelerini kodla eşleştir**
  - Priority: P0 | Status: DONE (28.12.2026): OpenAPI'deki 29 operasyon, gerçek PostgreSQL şeması (`V2`–`V17`), modül paketleri ve `application.yaml` değerleri belgelerle karşılaştırıldı; farklar düzeltildi (`ProjectLog.md` 28.12.2026). Tam `verify`: 332 unit + 2.111 integration, 0 hata | Dependencies: DB-001, BE-002, DB-009
  - Kabul kriterleri: Belgeler gerçek tabloları, modülleri ve endpoint davranışını yansıtır.
- [x] **DOC-003 — Benchmark ve test raporunu hazırla**
  - Priority: P1 | Status: DONE (28.12.2026): `TestReport.md`: ortam, commit, senaryolar, sonuçlar, test sayıları, CI koşuları ve sınırlamalar | Dependencies: TEST-008, TEST-009
  - Kabul kriterleri: Ortam, commit SHA, senaryo, sonuçlar ve sınırlamalar yazılmış.
- [x] **DOC-004 — Demo senaryosu ve sunum akışını hazırla**
  - Priority: P1 | Status: DONE (28.12.2026): `demo/demo.sh` (normal akış, aşırı talep, belirsiz ödeme, veritabanı kesintisi) ve `DemoScenario.md`; dört tam koşu, her birinde 68/68 kontrol (`ProjectLog.md` 28.12.2026) | Dependencies: DOC-001, DOC-003
  - Kabul kriterleri: Normal akış, overselling deneyi ve recovery demosu tekrarlanabilir.

- [x] **DOC-005 — v1.0.0 yayını**
  - Priority: P1 | Status: DONE (29.12.2026): tek komutla çalıştırma, arayüz imajı, README vitrini, gizli bilgi taraması, `v1.0.0` etiketi | Dependencies: DOC-001, DOC-004
  - Kabul kriterleri: Temiz kopyada tek komutla açılır, CI yeşildir, taramada gizli bilgi yoktur.

- [ ] **DOC-006 — v1.1.0 yayını**
  - Priority: P2 | Status: IN_PROGRESS: `başlat.bat` hazır (29.12.2026); `v1.1.0` etiketi atılmadı | Dependencies: DOC-005, ADV-003
  - Kabul kriterleri: Windows'ta çift tıklamayla açılır, çoklu kopya testi CI'da yeşildir.

## 13. İleri aşama / opsiyonel işler

- [ ] **ADV-001 — Redis cache/rate limiting değerlendirmesi ve PoC**
  - Priority: P2 | Status: TODO | Dependencies: TEST-008
  - Kabul kriterleri: Ölçülmüş darboğaz ve cache invalidation/fallback dokümanı.
- [ ] **ADV-002 — Kafka adapter ve Outbox yayınlama PoC'si**
  - Priority: P2 | Status: TODO | Dependencies: OUT-005, TEST-008
  - Kabul kriterleri: PostgreSQL worker ile broker yaklaşımı karşılaştırılmış.
- [x] **ADV-003 — Multi-instance worker testleri**
  - Priority: P2 | Status: DONE (29.12.2026): `tests/multi-instance`, CI job'ı `multi-instance`; eşleme `TestingStrategy.md` §8'de | Dependencies: OUT-002, RES-004, PAY-003
  - Kabul kriterleri: Birden fazla instance altında claim/lease güvenliği doğrulanmış (O-03, O-14, R-09, R-17, L-11 çok instance'lı tekrarları).

## 14. Bağımlılık grafiği kontrolü

- Bu sürümdeki bağımlılık grafiği bir script ile kontrol edilmiştir (21.12.2026, v0.5):
  - tüm bağımlılıklar tanımlı görev ID'lerine işaret eder;
  - grafikte döngü yoktur;
  - görev ID'leri benzersizdir;
  - Phase 2 görevleri (§16) yalnızca `DONE` veya Phase 2 görevlerine bağımlıdır.
- Script test kriterlerini denetlemez. Bir görevin kriteri, o göreve bağımlı bir görevin ürününü gerektirmemelidir.
- Kontrol, liste her değiştiğinde tekrarlanır.
- Migration görevlerinin sırası `DatabaseDesign.md` §7 ile tutarlıdır:
  - DB-012 → DB-003 → DB-004 → DB-005 → DB-006 → DB-007;
  - DB-008 ve DB-010, DB-012'ye bağlıdır;
  - DB-013 bağımsızdır;
  - kota tablosu CAM-003'tedir.

## 15. Görev güncelleme kuralı

- Görev durumu değiştiğinde, aynı gün `ProjectLog.md` dosyasına tarihli bir kayıt eklenir.
- `DONE` olan bir görev tekrar açılırsa yeni bir log kaydı eklenir ve görev durumu `IN_PROGRESS` yapılır. Geçmiş kayıt silinmez.

## 16. Phase 2 kapsamı ve uygulama sırası

Phase 2, rezervasyon motorudur (sorgulama, expiry ve cleanup dahil).

| Aşama | Sıra |
|---|---|
| A — Web temeli | BE-005 → BE-003 → BE-002 |
| B — Kimlik ve çalışma politikası | DB-012 → SEC-002 → SEC-003; BE-006 (BE-003'ten sonra) |
| C — Altyapı tabloları | DB-008, DB-009, DB-010 |
| D — Katalog ve kampanya | CAT-001 → CAM-001 → CAM-002 |
| E — Rezervasyon çekirdeği | DB-005 → RES-001 → OUT-001 → TEST-003 |
| F — Sorgu, expiry, cleanup | RES-002, RES-003 → RES-004; OPS-006 |

- **Phase 2 dışı:** CAM-003 (müşteri kotası), ORD-*, PAY-*, OUT-002 – OUT-005 ve TEST-004 Phase 3 veya sonrasıdır. CAM-004 ve CAT-002 frontend aşamasına aittir.
- **Phase 2 production-ready değildir:** dispatcher olmadığı için Outbox olayları `PENDING` birikir; ödeme ve sipariş akışı yoktur.
- **Ortak Definition of Done:** `ProjectRules.md` §10. Buna ek olarak `./mvnw verify` geçmeden commit atılmaz.

## 17. Phase 3 kapsamı ve uygulama sırası

Phase 3; sipariş, simüle ödeme, Outbox dispatcher'ı, mutabakat/kurtarma ve müşteri kotasıdır (22.12.2026, proje sahibinin "Faz 3'e geç" talimatıyla). Sıra §14 bağımlılık grafiğinden türetilmiştir.

| Aşama | Sıra |
|---|---|
| 3A — Şema | DB-006 → DB-007; DB-013 |
| 3B — Sipariş | ORD-001 → ORD-002 |
| 3C — Outbox dispatcher | OUT-002 → OUT-003 → OUT-004 |
| 3D — Ödeme | PAY-001 → PAY-002 |
| 3E — Kurtarma | PAY-003 → OUT-005 → PAY-004 |
| 3F — Kota ve test paketleri | CAM-003; TEST-004; TEST-005 |
| 3G — Operasyon | INV-001 → INV-003; OPS-002; OPS-001 → OPS-005; DB-011 |

- Aşamalar sırayla yürütülür; aynı anda iki Maven build'i `target/` klasörünü paylaştığı için paralel çalıştırılmaz.
- **Phase 3 dışı:** frontend (ENV-003, FE-*, CAT-002, CAM-004), OPS-003, OPS-004, TEST-006 – TEST-009, ADV-*.
- Definition of Done §16 ile aynıdır.
