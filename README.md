<div align="center">

# ⚡ FlashForge | Flaş Satışlarda Sıfır Overselling

![Java](https://img.shields.io/badge/Java-25-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2.1-6DB33F?style=for-the-badge&logo=springboot&logoColor=white)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-18.7-4169E1?style=for-the-badge&logo=postgresql&logoColor=white)
![Flyway](https://img.shields.io/badge/Flyway-Migration-CC0200?style=for-the-badge&logo=flyway&logoColor=white)
![Spring Security](https://img.shields.io/badge/Spring%20Security-7.2-6DB33F?style=for-the-badge&logo=springsecurity&logoColor=white)
![Maven](https://img.shields.io/badge/Maven-3.9.16-C71A36?style=for-the-badge&logo=apachemaven&logoColor=white)
![Docker](https://img.shields.io/badge/Docker-Compose-2496ED?style=for-the-badge&logo=docker&logoColor=white)
![Testcontainers](https://img.shields.io/badge/Testcontainers-Entegrasyon%20Testi-291A3F?style=for-the-badge)
![Testler](https://img.shields.io/badge/Test-2161%20IT%20%2B%20334%20unit%20%2B%20672%20frontend%20%2B%2022%20E2E-brightgreen?style=for-the-badge)
[![CI](https://github.com/beratagca24-hash/Flash-Forge/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/beratagca24-hash/Flash-Forge/actions/workflows/ci.yml)
[![Paket yayını](https://github.com/beratagca24-hash/Flash-Forge/actions/workflows/publish-package.yml/badge.svg?branch=main)](https://github.com/beratagca24-hash/Flash-Forge/actions/workflows/publish-package.yml)
[![Paket](https://img.shields.io/badge/GHCR-flash--forge-2496ED?style=for-the-badge&logo=github&logoColor=white)](https://github.com/beratagca24-hash/Flash-Forge/pkgs/container/flash-forge)
![Lisans](https://img.shields.io/badge/Lisans-MIT-yellow?style=for-the-badge)

**Aynı anda yüzlerce istek gelse bile eldeki stoktan fazlasını ayırmayan, PostgreSQL tabanlı bir flaş satış stok motoru.**

<img src="documents/images/kampanya.png" alt="Kampanya sayfası: geri sayım ve indirimli ürünler" width="800"/>

</div>

---

## ⚡ Tek komutla deneyin

Docker ve `bash` (Windows'ta Git Bash) yeterlidir; Java ve Node.js gerekmez.

```bash
git clone https://github.com/beratagca24-hash/Flash-Forge.git
cd Flash-Forge
bash demo/demo.sh start       # ilk seferde imajlar derlenir; birkaç dakika sürer
```

**Windows'ta** son komut yerine `başlat.bat` dosyasına çift tıklayabilirsiniz: Docker Desktop kapalıysa açar, sistemi başlatır ve arayüzü tarayıcıda gösterir. Aynı pencerede D tuşu sistemi durdurur.

Komut; veritabanını, backend'i ve arayüzü ayrı bir yığında açar, örnek ürünlerle bir kampanya hazırlar, adresi (http://localhost:4183) ve o kuruluma özel parolaları yazar. Kapatmak için: `bash demo/demo.sh down`. Bu yığının verileri kalıcı değildir; kapatınca silinir.

## 📊 Ölçülen sonuçlar

| Senaryo | Sonuç |
|---|---|
| 2.000 müşteri aynı anda, 500 adet stok | Tam 500 rezervasyon, 1.500 "stok yetersiz"; fazla satış yok |
| 50 alışveriş/sn, 5 dakika | 13.235 rezervasyon, p95 48 ms |
| Veritabanı kesintisi | `503` + `Retry-After`; aynı anahtarla tekrar tek rezervasyon üretir |
| Üç uygulama kopyası, ikisi iş ortasında öldürülür | 100 adet stok için tam 100 onaylı sipariş; her ödeme bir kez işlenir |

İlk üç sonuç tek bir dizüstü bilgisayarda ölçüldü ve üretim kapasitesi olarak okunmamalıdır; son satır CI'da her push'ta sınanır. Ayrıntılar: [TestReport.md](documents/TestReport.md).

## 🖼️ Ekranlar

| Rezervasyon | Sipariş |
|---|---|
| ![Rezervasyon: kalan süre ve onay](documents/images/rezervasyon.png) | ![Onaylanan sipariş](documents/images/siparis.png) |
| **Yönetim: genel bakış** | **Yönetim: stok** |
| ![Yönetim genel bakış](documents/images/yonetim-genel-bakis.png) | ![Yönetim stok listesi](documents/images/yonetim-stok.png) |

## 🧭 Mimari

```mermaid
flowchart LR
    B[Tarayıcı] --> W[nginx: React arayüzü]
    W -->|/api, aynı origin| API[Spring Boot]
    API --> DB[(PostgreSQL)]
    WK[Worker'lar: outbox, süre dolumu, mutabakat] --> DB
    WK --> SIM[Ödeme simülatörü]
```

---

## 🚀 Projenin Amacı

Flaş satışlarda sınırlı sayıdaki bir ürüne çok sayıda istek aynı anda ulaşır. Stoğu önce okuyup sonra güncelleyen bir yaklaşım bu durumda **overselling**'e, yani mevcut olmayan ürünün satılmasına yol açar. FlashForge'un temel amacı bunu yapısal olarak engellemektir: stoğun tek doğruluk kaynağı PostgreSQL'dir, stok ayırma tek bir atomik SQL ifadesiyle yapılır ve veritabanı kısıtları ikinci savunma hattını oluşturur. Uygulama Java ve Spring Boot ile yazılmış bir modüler monolittir; arayüzü React iledir.

Proje, bir flaş satışın şu sorunlarını hedefler:

| Sorun | Yaklaşım | Durum |
|---|---|---|
| Overselling ve eşzamanlılık | Koşullu atomik `UPDATE` + DB kısıtları | ✅ Uygulandı |
| Tekrarlanan istekler | Idempotency key: başarılı sonuç 24 saat saklanır | ✅ Uygulandı |
| Süresi dolan rezervasyonlar | Expiry worker stoğu bir kez serbest bırakır | ✅ Uygulandı |
| İş verisi ile olay kaydının ayrışması | Transactional Outbox: yazım, dispatcher, retry ve dead letter replay | ✅ Uygulandı |
| Belirsiz ödeme sonucu | `UNKNOWN` durumu, mutabakat ve void; kesin sonuç olmadan stok bırakılmaz | ✅ Uygulandı (simüle ödeme) |
| Müşteri başına kampanya limiti | Koşullu atomik upsert ile `customer_campaign_quotas` | ✅ Uygulandı |

FlashForge eğitim ve portfolyo amaçlıdır: ödeme simüle edilir; gerçek para, kart bilgisi veya kullanıcı verisi kullanılmaz.

> **⚠️ Önemli Not:** MVP tamamlandı, ancak proje **production-ready değildir**: ödeme simüledir, TLS ve giriş denemesi sınırı yoktur. Müşteri tarafında kampanya, ürün, rezervasyon ve sipariş ekranları; yönetim tarafında ürün, stok ve kampanya işlemleri, kayıt listeleri, olay replay'i ve ödeme mutabakatı vardır. API uçları: [`documents/ApiSpecification.md`](documents/ApiSpecification.md).

---

## ✨ Temel Özellikler

- 🔒 **Atomik stok ayırma** — Uygunluk kontrolü ve miktar artışı tek bir koşullu `UPDATE` ifadesindedir; "oku, sonra yaz" boşluğu oluşmaz.
- 🛡️ **Veritabanı seviyesinde koruma** — `CHECK` kısıtları negatif stoğu ve `reserved_quantity > on_hand_quantity` durumunu reddeder; foreign key'ler `ON DELETE RESTRICT` ile geçmiş veriyi korur.
- 🔁 **Açık transaction sınırı** — `@CommandTransaction`, READ COMMITTED izolasyonunu ve her `Exception` için rollback'i zorunlu kılar; stok ayırma, çağıran transaction'a katılıp onunla birlikte geri alınabilir.
- 🧪 **Gerçek PostgreSQL ile eşzamanlılık testi** — 100 adetlik stoğa aynı anda 1.000 tekil istek gönderilir: tam 100'ü başarılı olur, 900'ü reddedilir ve kayıtlı `reserved_quantity` 100 kalır.
- 🗂️ **Sürümlü şema yönetimi** — Flyway migration'ları uygulama açılışında `flashforge` şemasına otomatik uygulanır.
- 🔎 **İstek izlenebilirliği** — Her HTTP yanıtı `X-Correlation-ID` header'ı taşır ve aynı kimlik o isteğin log satırlarında görünür.
- 🧾 **Ortak hata biçimi** — Hatalar RFC 9457 Problem Details olarak, sabit bir `code` ve `correlationId` ile döner; beklenmeyen hataların ayrıntısı istemciye gönderilmez.
- 🚦 **Ayrı bağlantı havuzları ve sınırlı retry** — HTTP (20), worker (4) ve simülatör (2) havuzları kendi kilit ve sorgu zaman aşımlarıyla çalışır; deadlock ve kilit zaman aşımı en fazla 3 denemeyle tekrarlanır, yük altında `503 SERVICE_BUSY` döner.
- ❤️ **Dar tutulan operasyon yüzeyi** — Actuator'da yalnızca `health` açıktır ve ayrıntı göstermez; bu davranış testle doğrulanır.

> 1.000 istek testi bir **doğruluk testidir**, performans ölçümü değildir. Yük testi ölçümleri ve hedefleri: [`documents/PerformanceBaseline.md`](documents/PerformanceBaseline.md). Bütün test sonuçları: [`documents/TestReport.md`](documents/TestReport.md).

---

## 🛠️ Mimari ve Teknolojik Altyapı

Backend, paketlerin özelliğe göre ayrıldığı bir **modüler monolittir** (`catalog`, `campaign`, `inventory`, `reservation`, `identity`, `outbox`, `operations`, `shared`); modüllere `order`, `payment` ve `paymentsimulator` da eklenmiştir. Her modül `api`, `application`, `domain` ve `infrastructure` katmanlarından oluşur; örneğin envanter modülü `application` (use case ve transaction sınırı), `domain` (iş hataları) ve `infrastructure` (JDBC erişimi) katmanlarından oluşur. Stok ayırmanın çekirdeği şu ifadedir:

```sql
UPDATE inventory
   SET reserved_quantity = reserved_quantity + :quantity,
       updated_at = clock_timestamp()
 WHERE product_id = :productId
   AND on_hand_quantity - reserved_quantity >= :quantity
```

İki işlem aynı satırı güncellediğinde ikincisi satır kilidini bekler; PostgreSQL ardından `WHERE` koşulunu yeni commit edilmiş değerlerle yeniden değerlendirir. Artık sığmayan istek sıfır satır günceller ve yetersiz stok hatası alır.

| Katman / Bileşen | Teknoloji & Standart |
|---|---|
| Dil ve çalışma ortamı | Java 25 |
| Uygulama çatısı | Spring Boot 4.2.1 (Web MVC, Actuator) |
| Veri erişimi | Spring JDBC `JdbcClient`, HikariCP (en fazla 20 bağlantı) |
| Veritabanı | PostgreSQL 18.7, `flashforge` şeması |
| Migration | Flyway |
| Transaction politikası | READ COMMITTED, `rollbackFor = Exception.class` |
| Build | Maven Wrapper 3.3.4 → Maven 3.9.16 |
| Frontend | React 19.3.1, TypeScript 7.1.2, Vite 8.4.6, Tailwind CSS 4.3.5, React Router 8.5.5, TanStack Query 5.108.10 |
| Test | JUnit, AssertJ, Surefire (unit), Failsafe (entegrasyon), Testcontainers, Vitest, Playwright |
| Yerel altyapı | Docker Compose |
| Tasarım dokümantasyonu | Mimari, veritabanı, API ve test belgeleri + 12 ADR ([`documents/`](documents/)) |


### Onaylanan iş kuralları

Aşağıdaki kurallar kabul edilmiştir. Rezervasyon, sipariş, ödeme ve limit kuralları kodlanmıştır ve entegrasyon testleriyle doğrulanır.

- Stok ürün seviyesindedir: kullanılabilir miktar = `on_hand - reserved` ve asla negatif olamaz.
- Rezervasyon bir kampanyaya bağlıdır, tek ürün içerir ve en fazla 5 adettir.
- Rezervasyon süresi 10 dakikadır (ayarlanabilir: 1–30 dakika).
- Kampanya durumları `DRAFT`, `PUBLISHED`, `ENDED`; kampanya iptali kapsam dışıdır.
- Kampanya bitse de mevcut `ACTIVE` rezervasyonlar süreleri boyunca geçerlidir.
- Kampanya fiyatı pozitiftir, normal fiyatı aşmaz ve rezervasyon anındaki değeriyle saklanır.
- Müşteri başına kampanya limiti (`max_quantity_per_customer`) T1'de atomik olarak uygulanır; aşılırsa `409 CUSTOMER_LIMIT_EXCEEDED` döner.

### Temel teknik kararlar

| Karar | Gerekçe | ADR |
|---|---|---|
| Modüler monolit | Dağıtık sistem maliyeti olmadan net modül sınırları | [002](documents/ADR/ADR-002-modular-monolith.md) |
| Stok için tek otorite PostgreSQL | Cache kaybı veya gecikmesi stok doğruluğunu bozmaz | [003](documents/ADR/ADR-003-postgresql-source-of-truth.md) |
| Broker yerine önce PostgreSQL Outbox | İki sisteme ayrı yazma (dual-write) riski yok | [005](documents/ADR/ADR-005-postgresql-outbox-before-broker.md) |
| Zaman kararları veritabanı saatinden | Instance saat farkı ve kilit beklemesi yanlış karar ürettirmez | [009](documents/ADR/ADR-009-database-time-source.md) |
| Kritik tablolar yalnızca JDBC ile yazılır | Koşullu SQL üzerinde tam kontrol | [011](documents/ADR/ADR-011-persistence-and-database-runtime-policy.md) |
| Session cookie + CSRF | Token tarayıcı depolamasında tutulmaz | [012](documents/ADR/ADR-012-authentication-session-cookie.md) |

### Yol haritası

- ✅ **Phase 1:** Backend temeli ve envanter eşzamanlılık motoru.
- ✅ **Phase 2:** Kimlik doğrulama, katalog ve kampanya yönetimi, rezervasyon, expiry worker.
- ✅ **Phase 3:** Sipariş, simüle ödeme, Outbox dispatcher, mutabakat, müşteri kotası, operasyon uçları, gözlemlenebilirlik, yük ve kesinti testleri.
- ✅ **Frontend:** Storefront ve Admin arayüzleri (React, TypeScript, Vite, Tailwind CSS), component ve tarayıcı testleri.
- ✅ **Birden fazla uygulama kopyası:** Üç kopyanın tek veritabanında doğru çalıştığı sınandı (ADV-003).
- 🕓 **MVP dışı:** Redis ve Kafka (ADV-001, ADV-002).

Ayrıntılar: [ProjectToDoList.md](documents/ProjectToDoList.md).

---

## 📂 Dosya Organizasyonu

```text
Flash-Forge/
├── .github/workflows/                        # ci.yml (testler), publish-package.yml (imaj), benchmark.yml (elle)
├── backend/                                  # Spring Boot uygulaması
│   ├── .mvn/wrapper/                         # Maven Wrapper ayarları (sürüm ve SHA-256)
│   ├── src/main/java/com/flashforge/
│   │   ├── FlashForgeApplication.java        # Uygulama giriş noktası
│   │   ├── inventory/
│   │   │   ├── application/InventoryService.java         # Stok ayırma use case'i
│   │   │   ├── domain/                                   # Yetersiz stok ve envanter bulunamadı hataları
│   │   │   └── infrastructure/InventoryRepository.java   # Atomik stok SQL'i
│   │   └── shared/
│   │       ├── correlation/                              # Correlation ID üretimi ve HTTP filtresi
│   │       ├── persistence/                              # HTTP, worker ve simülatör havuzları; havuz yönlendirme
│   │       ├── error/                                    # Hata kataloğu, iş hatası tipi, Problem Details
│   │       ├── transaction/                              # Komut transaction'ı, geçici hata retry'ı
│   │       └── worker/                                   # 4 thread'li worker scheduler
│   ├── src/main/resources/
│   │   ├── application.yaml                  # Veritabanı, Flyway ve Actuator ayarları
│   │   └── db/migration/
│   │       ├── V2__create_catalog_and_campaign_tables.sql  # Ürün, kampanya, kampanya ürünü
│   │       ├── V3__create_inventory_table.sql              # Stok tablosu ve kısıtları
│   │       ├── V4__create_users_and_session_tables.sql     # Kullanıcılar ve oturum tabloları
│   │       ├── V5__create_idempotency_records.sql          # Idempotency kayıtları
│   │       ├── V6__create_outbox_events.sql                # Outbox olayları
│   │       ├── V7__create_audit_logs.sql                   # Denetim kayıtları
│   │       ├── V8__set_products_updated_at.sql             # Ürün güncelleme zamanı trigger'ı
│   │       ├── V9__set_campaigns_updated_at.sql            # Kampanya güncelleme zamanı trigger'ı
│   │       ├── V10__require_positive_sale_price.sql        # Kampanya fiyatı sıfırdan büyük olmalı
│   │       ├── V11__create_reservations.sql                # Rezervasyon ve kalemleri
│   │       ├── V12__create_orders.sql                      # Sipariş ve kalemleri
│   │       ├── V13__create_payment_attempts.sql            # Ödeme denemeleri
│   │       ├── V14__create_payment_simulator_schema.sql    # Simülatör şeması
│   │       ├── V15__create_order_number_sequence.sql       # Sipariş numarası dizisi
│   │       ├── V16__create_customer_campaign_quotas.sql    # Müşteri başına kampanya kotası
│   │       └── V17__add_outbox_claimable_index.sql         # Outbox kuyruğu için index
│   ├── src/test/java/com/flashforge/
│   │   ├── ApplicationStartupIT.java         # Açılış, migration ve health testleri
│   │   ├── inventory/application/            # Servis (unit, IT) ve eşzamanlılık testleri
│   │   ├── persistence/SchemaConstraintsIT.java  # Veritabanı kısıt testleri
│   │   ├── shared/                           # Correlation ID ve API hata biçimi testleri
│   │   └── support/                          # Testcontainers yapılandırması ve test yardımcıları
│   ├── src/test/resources/application-test.yaml  # Test profili
│   ├── mvnw, mvnw.cmd                        # Maven Wrapper (Unix / Windows)
│   └── pom.xml                               # Bağımlılıklar ve build tanımı
├── frontend/                                 # React + TypeScript + Vite uygulaması (Storefront ve Admin)
│   ├── src/                                  # Uygulama kodu ve yanındaki testler
│   ├── tests/                                # Ortak test kurulumu
│   ├── e2e/                                  # Playwright: tarayıcı testleri ve ekran görüntüsü kataloğu
│   ├── package.json, package-lock.json       # Sabitlenmiş bağımlılıklar ve script'ler
│   ├── eslint.config.js, tsconfig*.json      # Lint ve strict TypeScript ayarları
│   ├── vite.config.ts                        # Build, test ve /api proxy ayarları
│   └── Dockerfile, nginx.conf                # Arayüz imajı: derlenmiş dosyalar ve /api yönlendirmesi
├── documents/                                # Proje dokümantasyonu (Türkçe)
│   ├── ADR/                                  # Mimari karar kayıtları (ADR-001 – ADR-013)
│   ├── Design/                               # Tasarım sistemi, ekran tasarımları ve token'lar
│   ├── README.md                             # Dokümantasyon dizini
│   ├── ProjectInfo.md                        # Kapsam ve hedefler
│   ├── ProjectTechnology.md                  # Teknoloji seçimleri
│   ├── ProjectRules.md                       # Kodlama, test ve Git kuralları
│   ├── ProjectToDoList.md                    # Görevler ve bağımlılıklar
│   ├── ProjectLog.md                         # Karar ve ilerleme günlüğü
│   ├── Architecture.md                       # Mimari ve durum makinesi
│   ├── DatabaseDesign.md                     # Veritabanı tasarımı
│   ├── ApiSpecification.md                   # API sözleşmesi
│   ├── FrontendArchitecture.md               # Frontend mimarisi
│   ├── TestingStrategy.md                    # Test stratejisi
│   ├── TestReport.md                         # Test ve benchmark sonuçları
│   ├── PerformanceBaseline.md                # Yük testi ölçümleri ve hedefleri
│   └── DemoScenario.md                       # Demo ve sunum akışı
├── demo/                                     # Tek komutla çalıştırma ve demo sahneleri (izole yığın)
├── infrastructure/observability/            # Prometheus (kurallar), Grafana (provisioning, dashboard), Tempo
├── tests/e2e/                                # Tarayıcı testlerinin izole yığını
├── tests/multi-instance/                     # Tek veritabanında üç uygulama kopyası; ikisi iş ortasında öldürülür
├── tests/performance/                        # k6 benchmark senaryoları, izole perf yığını ve invariant kontrolleri
├── .dockerignore                             # İmaj build bağlamına girecek dosyalar
├── .env.example                              # Ortam değişkeni şablonu
├── .gitattributes                            # Satır sonu kuralları
├── .gitignore                                # Git dışında tutulanlar
├── başlat.bat                                # Windows'ta çift tıklayarak çalıştırma (demo/demo.sh start)
├── compose.yaml                              # PostgreSQL; isteğe bağlı backend, arayüz ve gözlemlenebilirlik profilleri
├── Dockerfile                                # Backend imajı (çok aşamalı build)
├── LICENSE                                   # MIT lisansı
└── README.md                                 # Bu dosya
```

---

## ⚙️ Kurulum ve Devreye Alma

Aşağıdaki adımlar geliştirme içindir; yalnızca denemek için yukarıdaki tek komut yeterlidir.

**Gereksinimler**

| Araç | Sürüm | Ne için |
|---|---|---|
| Docker ve Docker Compose v2 | güncel, çalışır durumda | PostgreSQL, testler, gözlemlenebilirlik |
| JDK | 25 | Backend. Maven gerekmez; Maven Wrapper indirir |
| Node.js | 26 (npm ile birlikte) | Frontend |
| Git ve `bash` | Windows'ta Git Bash | Komutlar; demo, E2E ve yük testi script'leri |

Boş olması gereken portlar: `5432`, `8080`, `8081` ve `5173`; gözlemlenebilirlik için ayrıca `3000`, `9090`, `3200` ve `4318`.

### 1. Depoyu klonlayın

```bash
git clone https://github.com/beratagca24-hash/Flash-Forge.git
cd Flash-Forge
```

### 2. `.env` dosyasını hazırlayın

```bash
cp .env.example .env          # Windows PowerShell: Copy-Item .env.example .env
```

`.env` dosyasını açıp parolaları kendiniz belirleyin. Docker Compose ve backend aynı dosyayı okur; dosya Git'e eklenmez.

| Değişken | Ne zaman gerekir |
|---|---|
| `FLASHFORGE_DB_PASSWORD` | Her zaman |
| `FLASHFORGE_DEMO_CUSTOMER_PASSWORD`, `FLASHFORGE_DEMO_ADMIN_PASSWORD` | Giriş yapabilmek için (4. adım); satırların başındaki `#` işaretini kaldırın |
| `FLASHFORGE_GRAFANA_ADMIN_PASSWORD` | Grafana için (8. adım) |

`FLASHFORGE_DB_HOST`, `_PORT`, `_NAME` ve `_USERNAME` değerleri olduğu gibi kalabilir. Veritabanı parolası, volume ilk oluşturulurken kaydedilir; sonradan `.env`'de değiştirmek veritabanındaki parolayı değiştirmez.

### 3. Veritabanını başlatın

```bash
docker compose up -d --wait
```

PostgreSQL 18.7 başlar ve komut healthcheck geçene kadar bekler.

### 4. Backend'i çalıştırın

```bash
cd backend
SPRING_PROFILES_ACTIVE=demo ./mvnw spring-boot:run
```

Windows PowerShell'de: `$env:SPRING_PROFILES_ACTIVE='demo'; .\mvnw.cmd spring-boot:run`

- İlk çalıştırmada bağımlılıklar indirilir. Flyway tabloları açılışta kendisi oluşturur.
- **İlk hesaplar:** `demo` profili, `.env`'deki parolalarla iki hesap oluşturur: `admin@flashforge.local` (`ADMIN`) ve `customer@flashforge.local` (`CUSTOMER`). Parola boşsa backend başlamaz. Var olan hesaba dokunulmaz.
- Profil verilmezse backend yine çalışır, ama boş bir veritabanında giriş yapılacak hesap olmaz. `demo` profili yalnızca yerel kullanım içindir.
- API belgesi için `SPRING_PROFILES_ACTIVE=demo,api-docs` kullanın: http://localhost:8080/swagger-ui.html

Başka bir terminalde kontrol edin; yanıtta `"status":"UP"` görmelisiniz:

```bash
curl http://localhost:8080/actuator/health
```

### 5. Frontend'i çalıştırın

Depo kökünde yeni bir terminal açın:

```bash
cd frontend
npm ci                        # package-lock.json'daki sürümleri kurar
npm run dev                   # http://localhost:5173
```

Geliştirme sunucusu `/api` isteklerini `http://localhost:8080` adresindeki backend'e yönlendirir; CORS ayarı gerekmez.

### 6. İlk satışı yapın

Yeni veritabanında ürün ve kampanya yoktur; ana sayfa boş görünür.

1. `admin@flashforge.local` ile giriş yapın. *Ürünler → Ürün ekle* ile bir ürün oluşturun. Açılan sayfadaki *Stok ekle* bağlantısı stok ekranına götürür; orada *Stok düzelt* ile adet ve gerekçe girin.
2. *Kampanyalar → Yeni kampanya* ile bir taslak oluşturun, *Kampanyaya ürün ekle* ile ürünü ve kampanya fiyatını girin, sonra *Yayınla*'ya basın. Satışın hemen başlaması için başlangıcı geçmiş bir zaman seçin.
3. Çıkış yapın ve `customer@flashforge.local` ile girin. Kampanya sayfasında rezervasyon yapıp siparişi onaylayın.

**Hazır verili demo:** Tek komutla ayrı bir yığın kuran, normal satışı, 300 müşterili aşırı talebi, belirsiz ödemeyi ve veritabanı kesintisini gösteren script'ler:

```bash
bash demo/demo.sh all         # kurar ve bütün sahneleri çalıştırır
bash demo/demo.sh down        # yığını kaldırır
```

Bu yığın geliştirme veritabanına dokunmaz. Arayüzü `http://localhost:4183` adresindedir. Arayüzlü demo ve anlatım sırası: [`documents/DemoScenario.md`](documents/DemoScenario.md).

**Ekranlar**

| Adres | Ekran |
|---|---|
| `/` | Aktif kampanyalar |
| `/campaigns/:campaignId` | Kampanya: fiyatlar, müşteri başına sınır, kalan süre, adet ve rezervasyon |
| `/products` | Ürünler: arama, sıralama, sayfalama |
| `/products/:productId` | Ürün detayı |
| `/reservations/:reservationId` | Rezervasyon: kalan süre, toplam, siparişi onaylama (giriş gerekir) |
| `/orders` | Siparişlerim: müşterinin siparişleri (giriş gerekir) |
| `/orders/:orderId` | Sipariş ve simüle ödemenin durumu (giriş gerekir) |
| `/login` | Giriş |
| `/admin/dashboard` | Yönetim (yalnızca `ADMIN`): genel bakış, durum başına kayıt sayıları |
| `/admin/products`, `/admin/products/all` | Satıştaki ürünler, bütün ürünler; `/new` yeni ürün, `/:productId` düzenleme |
| `/admin/campaigns` | Bütün kampanyalar (taslak ve bitmiş dahil); `/new` taslak, `/:campaignId` ürünler, yayınlama, bitirme |
| `/admin/inventory` | Stok listesi ve stok düzeltme |
| `/admin/reservations`, `/admin/orders`, `/admin/payments`, `/admin/events` | Filtrelenebilir kayıt listeleri |

### 7. Testleri çalıştırın

```bash
cd backend && ./mvnw verify                       # unit ve integration; Windows PowerShell: .\mvnw.cmd verify
```

```bash
cd frontend
npm run typecheck && npm run lint && npm test && npm run build
```

- Backend integration testleri kendi `postgres:18.7` container'ını açar; Docker'ın çalışması yeterlidir. H2 kullanılmaz.
- **Tarayıcı testleri (Playwright):** Gerçek backend ve PostgreSQL'e karşı, ayrı bir yığında çalışır. Depo kökünden:

```bash
bash tests/e2e/stack.sh up
cd frontend
npx playwright install chromium                   # yalnızca ilk seferde
npm run test:e2e
cd .. && bash tests/e2e/stack.sh down
```

Son sonuçların özeti: [`documents/TestReport.md`](documents/TestReport.md).

### 8. Gözlemlenebilirlik (isteğe bağlı)

Prometheus, Grafana ve Tempo `observability` profiliyle, container içindeki backend'le birlikte başlar. 4. adımda başlattığınız backend'i önce `Ctrl+C` ile durdurun; ikisi de `8080` portunu kullanır. `.env`'de `FLASHFORGE_GRAFANA_ADMIN_PASSWORD` boş olmamalıdır. İlk imaj derlemesi birkaç dakika sürer.

```bash
docker compose --profile app --profile observability up -d --build --wait
docker compose --profile app --profile observability down
```

| Servis | Adres | Not |
|---|---|---|
| Grafana | http://localhost:3000 | `.env`'deki admin bilgileriyle giriş; anonim erişim kapalı. *FlashForge* klasöründe *FlashForge backend* dashboard'u |
| Prometheus | http://localhost:9090 | Hedef: `app:8081/actuator/prometheus`; alarm kuralları *Alerts* sayfasında |
| Tempo | http://localhost:3200 | Trace'ler Grafana'da *Explore → Tempo* ile aranır |

Bütün portlar yalnızca `127.0.0.1`'e bağlıdır. Prometheus uygulamayı Compose ağı üzerinden ayrı bir scrape portundan (`8081`) okur; bu port host'a açılmaz. `8080` üzerindeki `/actuator/prometheus` yalnızca Admin oturumuyla açılır. Backend'i container dışında çalıştırırken trace göndermek için `.env`'e `FLASHFORGE_TRACING_EXPORT_ENABLED=true` ekleyin (Tempo'nun `127.0.0.1:4318` portu açıktır). Log satırları correlation ID'nin yanında `[traceId,spanId]` taşır. Yalnızca `--profile app` ile çalışırken trace export'u başarısız olur ve log'a hata yazılır; uygulama çalışmaya devam eder. Bunu kapatmak için `.env`'e `FLASHFORGE_TRACING_EXPORT_ENABLED=false` ekleyin. Tasarım: [ADR-013](documents/ADR/ADR-013-observability-scrape-listener-and-tracing.md).

### 9. Yük testleri (isteğe bağlı)

k6 senaryoları (baseline, ramp-up, spike, sustained) kendi izole Compose projesinde (`flashforge-perf`) çalışır; geliştirme veritabanına ve `.env`'e dokunmaz, parolaları her koşu için üretir ve sonunda yığını `down -v` ile kaldırır. Bash gerekir (Windows'ta Git Bash); k6 container olarak gelir.

```bash
bash tests/performance/run.sh baseline    # veya rampup, spike, sustained, all
```

Ayrıntılar: [`tests/performance/README.md`](tests/performance/README.md). Ölçülen ilk sonuçlar: [`documents/PerformanceBaseline.md`](documents/PerformanceBaseline.md).

### 10. Ortamı kapatın

Backend ve frontend'i `Ctrl+C` ile, veritabanını depo kökünden şu komutla durdurun:

```bash
docker compose down
```

Veri volume'de kalır. `docker compose down -v` veritabanını da **kalıcı olarak siler**.

---

## 📦 Paketler (GitHub Container Registry)

Backend `ghcr.io/beratagca24-hash/flash-forge`, arayüz `ghcr.io/beratagca24-hash/flash-forge-frontend` adresine Docker imajı olarak yayınlanır. [publish-package.yml](.github/workflows/publish-package.yml) önce `./mvnw verify` çalıştırır; testler geçerse imajı derleyip gönderir.

| Etiket | Ne zaman oluşur |
|---|---|
| `latest` | `main` dalındaki backend, arayüz veya imaj değişikliği |
| `sha-<commit>` | Workflow'un her çalışması |
| `1.2.3` | `v1.2.3` biçiminde bir Git etiketi gönderildiğinde |

| Paket | İçerik |
|---|---|
| `ghcr.io/beratagca24-hash/flash-forge` | Backend (Spring Boot) |
| `ghcr.io/beratagca24-hash/flash-forge-frontend` | Storefront ve Admin (nginx); `/api` isteklerini `app:8080` adresine iletir |

PostgreSQL için resmi `postgres:18.7` imajı kullanılır; ayrı bir veritabanı paketi yayınlanmaz.

İmaj `linux/amd64` içindir ve root olmayan bir kullanıcıyla çalışır. Paket private ise önce `docker login ghcr.io` ile, `read:packages` yetkili bir token kullanarak giriş yapın.

### Docker Compose ile (önerilen)

```bash
docker compose --profile app up -d --wait            # yayınlanmış imajı kullanır veya yoksa derler
curl http://localhost:8080/actuator/health
docker compose --profile app down
```

Arayüz http://localhost:8088 adresindedir (yalnızca bu bilgisayardan). Demo hesapları için `.env`'de `FLASHFORGE_APP_PROFILES=demo` satırını ve iki demo parolasını açın. Kaynak koddan yeniden derlemek için `up` komutuna `--build` ekleyin. Profil verilmezse yalnızca PostgreSQL başlar.

### `docker pull` / `docker run` ile

```bash
docker pull ghcr.io/beratagca24-hash/flash-forge:latest
docker compose up -d --wait                          # PostgreSQL; ağın adı: flashforge_default
docker run --rm -p 8080:8080 \
  --network flashforge_default \
  -e FLASHFORGE_DB_HOST=postgres \
  -e FLASHFORGE_DB_PASSWORD='<.env dosyasındaki parola>' \
  ghcr.io/beratagca24-hash/flash-forge:latest
```

---

## 👨‍💻 Geliştirici

- **Ad:** Berat Ağca
- **GitHub:** [beratagca24-hash](https://github.com/beratagca24-hash)
- **LinkedIn:** [Berat Ağca](https://www.linkedin.com/in/berat-a%C4%9Fca-0a61a5342/)

---

## 📝 Lisans

Bu proje **MIT Lisansı** ile lisanslanmıştır. Telif hakkı © 2026 Berat Ağca. Ayrıntılar için [LICENSE](LICENSE) dosyasına bakın.

---

<p align="center"><i>"Stokta ne varsa o satılır; bir fazlası bile değil."</i></p>
