<div align="center">

# ⚡ FlashForge | Flaş Satışlarda Sıfır Overselling

![Java](https://img.shields.io/badge/Java-25-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2.1-6DB33F?style=for-the-badge&logo=springboot&logoColor=white)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-18.7-4169E1?style=for-the-badge&logo=postgresql&logoColor=white)
![Flyway](https://img.shields.io/badge/Flyway-Migration-CC0200?style=for-the-badge&logo=flyway&logoColor=white)
![Maven](https://img.shields.io/badge/Maven-3.9.16-C71A36?style=for-the-badge&logo=apachemaven&logoColor=white)
![Docker](https://img.shields.io/badge/Docker-Compose-2496ED?style=for-the-badge&logo=docker&logoColor=white)
![Testcontainers](https://img.shields.io/badge/Testcontainers-Entegrasyon%20Testi-291A3F?style=for-the-badge)
![Lisans](https://img.shields.io/badge/Lisans-MIT-yellow?style=for-the-badge)

**Aynı anda yüzlerce istek gelse bile eldeki stoktan fazlasını ayırmayan, PostgreSQL tabanlı bir flaş satış stok motoru.**

<!-- Banner eklemek için aşağıdaki satırı yorumdan çıkarıp [Banner Görsel URL] alanını doldurun. -->
<!-- <img src="[Banner Görsel URL]" alt="FlashForge banner" width="800"/> -->

</div>

---

## 🚀 Projenin Amacı

Flaş satışlarda sınırlı sayıdaki bir ürüne çok sayıda istek aynı anda ulaşır. Stoğu önce okuyup sonra güncelleyen bir yaklaşım bu durumda **overselling**'e, yani mevcut olmayan ürünün satılmasına yol açar. FlashForge'un temel amacı bunu yapısal olarak engellemektir: stoğun tek doğruluk kaynağı PostgreSQL'dir, stok ayırma tek bir atomik SQL ifadesiyle yapılır ve veritabanı kısıtları ikinci savunma hattını oluşturur. Uygulama Java ve Spring Boot ile modüler monolit olarak geliştirilmektedir.

> **⚠️ Önemli Not:** Proje geliştirme aşamasındadır ve **production-ready değildir**. Şu an backend temeli ile envanter eşzamanlılık motoru (Phase 1) tamamlanmıştır. Stok ayırma dahili bir servistir; **henüz herkese açık bir iş API'si yoktur** ve tek HTTP endpoint'i `GET /actuator/health`'tir. Rezervasyon, sipariş, ödeme, kimlik doğrulama ve frontend tasarlanmış ancak henüz kodlanmamıştır.

---

## ✨ Temel Özellikler

- 🔒 **Atomik stok ayırma** — Uygunluk kontrolü ve miktar artışı tek bir koşullu `UPDATE` ifadesindedir; "oku, sonra yaz" boşluğu oluşmaz.
- 🛡️ **Veritabanı seviyesinde koruma** — `CHECK` kısıtları negatif stoğu ve `reserved_quantity > on_hand_quantity` durumunu reddeder; foreign key'ler `ON DELETE RESTRICT` ile geçmiş veriyi korur.
- 🔁 **Açık transaction sınırı** — `@CommandTransaction`, READ COMMITTED izolasyonunu ve her `Exception` için rollback'i zorunlu kılar; stok ayırma, çağıran transaction'a katılıp onunla birlikte geri alınabilir.
- 🧪 **Gerçek PostgreSQL ile eşzamanlılık testi** — 100 adetlik stoğa aynı anda 1.000 tekil istek gönderilir: tam 100'ü başarılı olur, 900'ü reddedilir ve kayıtlı `reserved_quantity` 100 kalır.
- 🗂️ **Sürümlü şema yönetimi** — Flyway migration'ları uygulama açılışında `flashforge` şemasına otomatik uygulanır.
- ❤️ **Dar tutulan operasyon yüzeyi** — Actuator'da yalnızca `health` açıktır ve ayrıntı göstermez; bu davranış testle doğrulanır.

> 1.000 istek testi bir **doğruluk testidir**, performans ölçümü değildir. Henüz benchmark yapılmamıştır.

---

## 🛠️ Mimari ve Teknolojik Altyapı

Backend, paketlerin özelliğe göre ayrıldığı bir **modüler monolittir** (`inventory`, `shared`). Envanter modülü `application` (use case ve transaction sınırı), `domain` (iş hataları) ve `infrastructure` (JDBC erişimi) katmanlarından oluşur. Stok ayırmanın çekirdeği şu ifadedir:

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
| Test | JUnit, AssertJ, Surefire (unit), Failsafe (entegrasyon), Testcontainers |
| Yerel altyapı | Docker Compose |
| Tasarım dokümantasyonu | Mimari, veritabanı, API ve test belgeleri + 12 ADR ([`documents/`](documents/)) |

---

## 📂 Dosya Organizasyonu

```text
Flash-Forge/
├── backend/                                  # Spring Boot uygulaması
│   ├── .mvn/wrapper/                         # Maven Wrapper ayarları (sürüm ve SHA-256)
│   ├── src/main/java/com/flashforge/
│   │   ├── FlashForgeApplication.java        # Uygulama giriş noktası
│   │   ├── inventory/
│   │   │   ├── application/InventoryService.java         # Stok ayırma use case'i
│   │   │   ├── domain/                                   # Yetersiz stok ve envanter bulunamadı hataları
│   │   │   └── infrastructure/InventoryRepository.java   # Atomik stok SQL'i
│   │   └── shared/
│   │       ├── error/BusinessException.java              # İş hatalarının temel tipi
│   │       └── transaction/CommandTransaction.java       # Komut transaction annotation'ı
│   ├── src/main/resources/
│   │   ├── application.yaml                  # Veritabanı, Flyway ve Actuator ayarları
│   │   └── db/migration/
│   │       ├── V2__create_catalog_and_campaign_tables.sql  # Ürün, kampanya, kampanya ürünü
│   │       └── V3__create_inventory_table.sql              # Stok tablosu ve kısıtları
│   ├── src/test/java/com/flashforge/
│   │   ├── ApplicationStartupIT.java         # Açılış, migration ve health testleri
│   │   ├── inventory/application/            # Servis (unit, IT) ve eşzamanlılık testleri
│   │   ├── persistence/SchemaConstraintsIT.java  # Veritabanı kısıt testleri
│   │   └── support/                          # Testcontainers yapılandırması ve test yardımcıları
│   ├── src/test/resources/application-test.yaml  # Test profili
│   ├── mvnw, mvnw.cmd                        # Maven Wrapper (Unix / Windows)
│   └── pom.xml                               # Bağımlılıklar ve build tanımı
├── documents/                                # Proje dokümantasyonu (Türkçe)
│   ├── ADR/                                  # Mimari karar kayıtları (ADR-001 – ADR-012)
│   ├── Design/                               # Gelecekteki frontend için tasarım referansı ve token'lar
│   ├── README.md                             # Dokümantasyon dizini
│   ├── ProjectInfo.md                        # Kapsam ve hedefler
│   ├── ProjectTechnology.md                  # Teknoloji seçimleri
│   ├── ProjectRules.md                       # Kodlama, test ve Git kuralları
│   ├── ProjectToDoList.md                    # Görevler ve bağımlılıklar
│   ├── ProjectLog.md                         # Karar ve ilerleme günlüğü
│   ├── Architecture.md                       # Mimari ve durum makinesi
│   ├── DatabaseDesign.md                     # Veritabanı tasarımı
│   ├── ApiSpecification.md                   # Planlanan API sözleşmesi
│   ├── FrontendArchitecture.md               # Planlanan frontend mimarisi
│   └── TestingStrategy.md                    # Test stratejisi
├── .env.example                              # Ortam değişkeni şablonu
├── .gitattributes                            # Satır sonu kuralları
├── .gitignore                                # Git dışında tutulanlar
├── compose.yaml                              # Yerel PostgreSQL servisi
├── LICENSE                                   # MIT lisansı
└── README.md                                 # Bu dosya
```

---

## ⚙️ Kurulum ve Devreye Alma

**Gereksinimler:** JDK 25, Docker ve Docker Compose v2, Git. Maven'i ayrıca kurmanız gerekmez; Maven Wrapper indirir.

### 1. Depoyu klonlayın

```bash
git clone https://github.com/beratagca24-hash/Flash-Forge.git
cd Flash-Forge
```

### 2. `.env` dosyasını hazırlayın

```bash
cp .env.example .env          # Windows PowerShell: Copy-Item .env.example .env
```

`.env` içindeki `FLASHFORGE_DB_PASSWORD` değerini değiştirin. Docker Compose ve backend aynı dosyayı okur; `.env` Git'e eklenmez.

| Değişken | Varsayılan |
|---|---|
| `FLASHFORGE_DB_HOST` | `localhost` |
| `FLASHFORGE_DB_PORT` | `5432` |
| `FLASHFORGE_DB_NAME` | `flashforge` |
| `FLASHFORGE_DB_USERNAME` | `flashforge` |
| `FLASHFORGE_DB_PASSWORD` | Yok, zorunlu |

### 3. Veritabanını başlatın

```bash
docker compose up -d --wait
```

PostgreSQL 18.7 ayağa kalkar ve komut healthcheck geçene kadar bekler.

### 4. Backend'i çalıştırın

```bash
cd backend
./mvnw spring-boot:run        # Windows: .\mvnw.cmd spring-boot:run
```

Bağımlılıklar ilk çalıştırmada indirilir. Flyway migration'ları uygulama açılışında otomatik uygulanır; ayrı bir migration komutu gerekmez.

### 5. Çalıştığını doğrulayın

```bash
curl http://localhost:8080/actuator/health
```

Yanıtta `"status":"UP"` görmelisiniz.

### 6. Testleri çalıştırın

```bash
./mvnw verify                 # backend/ dizininde; Windows: .\mvnw.cmd verify
```

Unit testler (`*Test`) Surefire, entegrasyon testleri (`*IT`) Failsafe ile çalışır. Entegrasyon testleri Testcontainers ile kendi `postgres:18.7` container'ını açar; Docker'ın çalışıyor olması yeterlidir. H2 kullanılmaz.

### 7. Ortamı kapatın

```bash
cd ..
docker compose down           # veriyi de silmek için: docker compose down -v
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
