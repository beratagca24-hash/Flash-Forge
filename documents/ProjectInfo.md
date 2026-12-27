# FlashForge — Project Information

**Doküman durumu:** Kapsam (PL-001) ve açık tasarım kararları (PL-004) 21.12.2026'da onaylandı\
**Sürüm:** 0.4\
**Son güncelleme:** 21.12.2026  
**Ürün adı:** FlashForge  
**Ürün tanımı:** High-Concurrency Commerce & Inventory Reservation Engine

## 1. Proje özeti

FlashForge, sınırlı stoklu kampanyalarda yüksek sayıda eşzamanlı satın alma isteğini güvenli şekilde işleyebilmek için geliştirilen bir e-ticaret backend platformudur.

Projenin ana amacı, aynı ürüne aynı anda çok sayıda kullanıcı talep gönderdiğinde stokların negatif olmasını ve mevcut stoktan fazla başarılı rezervasyon oluşmasını önlemektir. Sistem ayrıca rezervasyon süresi, sipariş yaşam döngüsü, simüle edilmiş ödeme, idempotency, asenkron event işleme ve hata kurtarma konularını kapsar.

FlashForge iki kullanıcı arayüzüne sahip olacaktır:

- **Storefront:** Müşterinin ürünleri ve kampanyaları gördüğü, stok rezervasyonu başlattığı ve sipariş durumunu takip ettiği arayüz.
- **Admin Dashboard:** Yetkili yöneticinin ürün, kampanya, stok, rezervasyon, sipariş, ödeme simülasyonu ve operasyonel durumları izlediği arayüz.

## 2. Çözülen problem

Flash sale veya yoğun kampanya sırasında binlerce istek sınırlı sayıdaki aynı ürünü satın almaya çalışabilir. Naif bir `SELECT` ardından `UPDATE` yaklaşımı, eşzamanlı istekler altında overselling'e yol açabilir. İstek tekrarları mükerrer rezervasyon/sipariş oluşturabilir. Ödeme sonucu belirsiz kalabilir veya bir worker işlem sırasında çökebilir.

FlashForge şu sorunları çözmeyi hedefler:

1. **Overselling:** Başarılı rezervasyon miktarının satılabilir stok miktarını aşması.
2. **Concurrency:** Aynı stok kaydına eşzamanlı gelen işlemlerin güvenli yönetimi.
3. **Duplicate requests:** İstemcinin aynı isteği tekrar göndermesiyle mükerrer iş etkisi oluşması.
4. **Reservation expiry:** Ödeme tamamlanmadığında süresi dolan rezervasyonların stoklarının güvenli şekilde serbest bırakılması.
5. **Payment uncertainty:** Ödeme simülasyonunda timeout veya belirsiz sonuçların yanlışlıkla başarısız/başarılı kabul edilmesi.
6. **Async reliability:** İş verisi ile event kaydı arasında dual-write tutarsızlığı oluşması.
7. **Operational visibility:** Yoğunluk, hata, gecikme ve worker durumlarının ölçülememesi.

## 3. Hedef kullanıcılar ve roller

| Rol | İhtiyaç | Temel yetkiler |
|---|---|---|
| Müşteri | Ürün/kampanya görüntülemek ve satın alma akışını tamamlamak | Ürünleri görüntüleme, rezervasyon başlatma, kendi siparişini görüntüleme |
| Yönetici | Ürün, kampanya ve stok operasyonlarını yönetmek | Ürün/kampanya yönetimi, stok düzeltme, sipariş ve rezervasyon görüntüleme, overdue ödeme mutabakatını tetikleme |
| Operasyon kullanıcısı | Hata ve işlem akışlarını izlemek | MVP'de `ADMIN` rolüyle karşılanır; ayrı `OPERATOR` rolü ileri aşamadır |
| Geliştirici / değerlendirici | Sistemin davranışını doğrulamak | Demo verisi, test senaryoları, metrics ve benchmark sonuçlarını inceleme |

**Kimlik doğrulama (ADR-012 — Accepted):**

- Roller: `CUSTOMER` ve `ADMIN`.
- Oturumlar Spring Session JDBC ile tutulur; tarayıcıda `HttpOnly` bir cookie bulunur.
- Hesaplar seed ile oluşturulur; müşterinin kendi kendine kayıt olması MVP dışındadır.
- Gerçek ödeme bilgisi veya gerçek müşteri verisi kullanılmaz.

## 4. Ürün hedefleri

- PostgreSQL transaction ve kısıtlarıyla stok tutarlılığını sağlamak.
- Eşzamanlı isteklerde overselling olmadığını otomatik testlerle kanıtlamak.
- Idempotency ile yinelenen isteklerin ikinci bir iş etkisi oluşturmasını önlemek.
- Süresi dolan rezervasyonları güvenli ve tekrar çalıştırılabilir şekilde serbest bırakmak.
- Ödeme akışını bir adapter üzerinden simüle etmek.
- Transactional Outbox ile iş verisi ve event kaydını aynı transaction içinde tutmak.
- Worker çökmesi, ağ hatası ve tekrar denemelerinde sistem davranışını doğrulamak.
- Gerçek PostgreSQL üzerinde integration, concurrency ve load testleri çalıştırmak.
- Backend metrikleri ve temel operasyonel dashboard sunmak.
- Mimari kararları, trade-off'ları ve benchmark sonuçlarını dokümante etmek.

## 5. MVP kapsamı

### 5.1 MVP içinde

- Ürün ve kampanya görüntüleme/yönetimi. Kampanya durumları: `DRAFT`, `PUBLISHED` ve erken bitirme ile `ENDED`.
- Ürün başına stok kaydı.
- Stok miktarı, ayrılmış miktar ve kullanılabilir miktar ayrımı.
- Atomik stok rezervasyonu: MVP'de rezervasyon başına tek ürün, en fazla 5 adet (konfigüre edilebilir). Her rezervasyon bir kampanyaya bağlıdır.
- Rezervasyon süresi (varsayılan 10 dk, aralık 1–30) ve expiry işlemi.
- Kampanya fiyatı pozitiftir ve ürünün normal fiyatını aşmaz; rezervasyon anındaki fiyat saklanır.
- Müşteri girişi ve kendi rezervasyon/siparişlerine sahiplik kontrolü.
- Sipariş oluşturma ve durum takibi.
- Simüle edilmiş ödeme:
  - Senaryolar: success, failure ve belirsiz/timeout.
  - Belirsiz sonuç için deadline'lı mutabakat ve void.
  - Takılı `PENDING` ödemelerin kurtarılması.
  - Overdue ödemeler için Admin tarafından mutabakat tetikleme.
- Idempotency key ile kritik yazma isteklerinin tekrara dayanıklı olması.
- Transactional Outbox ve PostgreSQL tabanlı worker.
- Retry ve başarısız event takibi için Dead Letter durumu.
- Storefront ve temel Admin Dashboard.
- Unit, integration, concurrency ve temel yük testleri.
- Docker Compose ile yerel çalıştırma.

**Aşamalar:** Phase 2 rezervasyon motorudur (`ProjectToDoList.md` §16). Sipariş, ödeme, Outbox dispatcher'ı ve müşteri başına limit Phase 3 veya sonrasındadır. Phase 2 tek başına production-ready değildir: Outbox olayları `PENDING` birikir.

### 5.2 MVP dışında

- Gerçek ödeme sağlayıcısı ve gerçek kart verisi.
- Gerçek para tahsilatı veya kargo entegrasyonu.
- Mikroservislere ayrılmış dağıtım.
- Multi-tenant SaaS ve ücretlendirme.
- Kubernetes üzerinde production deployment.
- Redis'in stok doğruluğunun otoritesi olarak kullanılması.
- İlk sürümde zorunlu Kafka/RabbitMQ altyapısı.
- Gelişmiş öneri/kişiselleştirme veya arama motoru.
- Kampanyasız satış ve kampanyaya ayrılmış stok kotası.
- Kampanya iptali (`CANCELLED`), sipariş iptali ve refund.
- Müşterinin kendi kendine kayıt olması; rate limiting.
- Admin'in ödemeyi elle `FAILED` yapması veya stoğu elle serbest bırakması.

## 6. Temel iş akışı

1. Yönetici ürün ve kampanya oluşturur; stok başlangıç miktarı tanımlanır.
2. Müşteri aktif kampanyayı ve ürünü görüntüler.
3. Müşteri tek bir ürün için rezervasyon isteği gönderir. İstek bir idempotency key taşır.
4. Backend aynı veritabanı transaction'ında stok uygunluğunu atomik olarak kontrol eder, stoğu rezerve eder ve `ACTIVE` rezervasyon kaydını oluşturur.
5. Müşteri rezervasyon üzerinden sipariş oluşturur. Rezervasyon aynı transaction'da koşullu olarak `PAYMENT_PENDING` durumuna geçer; artık süresi dolarak serbest bırakılamaz.
6. `OrderCreated` olayını işleyen handler payment simülatörünü çağırır.
7. Ödeme sonucuna göre stok değişir:
   - Başarılı ödeme siparişi onaylar ve rezerve edilen stoğu satışa dönüştürür.
   - Kesin başarısız ödeme (`FAILED`), onaylanmış void (`VOIDED`) veya süresi dolan `ACTIVE` rezervasyon, ayrılan stoğu serbest bırakır.
8. İşlemle ilişkili event, aynı transaction sınırında Outbox'a yazılır.
9. Worker event'i işler; hata hâlinde retry/Dead Letter davranışı uygulanır.
10. Kullanıcı ve yönetici güncel durumu arayüzlerde görüntüler.

Durumlar ve geçişlerin tek yetkili kaynağı `Architecture.md` §6.0'dır (ADR-006).

**Belirsiz ödeme sonucu:** Bir timeout, ödemenin kesin olarak başarısız olduğu anlamına gelmeyebilir. Bu yüzden belirsiz sonuç `UNKNOWN` olarak ayrı modellenir ve stok tutulmaya devam eder.

- Mutabakat worker'ı simülatörü sorgular. Bekleme süresi 30 sn'den başlar, her denemede 2 katına çıkar, en fazla 5 dk olur ve ±%20 jitter uygulanır.
- `UNKNOWN` başladıktan 15 dakika sonra (deadline) simülatöre `void` gönderir.
- Void başarısız olursa, kesin bir sonuç alınana kadar her 5 dakikada bir tekrar dener.
- **Deadline, stok tutma süresinin üst sınırı değildir.** Stok hiçbir zaman kesin bir sonuç olmadan serbest bırakılmaz. Simülatöre ulaşılamazsa kayıt "overdue" olarak izlenir ve alarm üretir.
- 5 dakikadan uzun süre `PENDING` kalan ödemeler otomatik olarak mutabakata alınır.

Bu değerler ADR-006 ile 21.12.2026 tarihinde onaylanmıştır.

## 7. Başarı ve doğruluk kriterleri

Aşağıdaki invariant'lar projenin temel doğruluk koşullarıdır:

1. `reserved_quantity >= 0`.
2. `reserved_quantity <= on_hand_quantity`.
3. `available_quantity = on_hand_quantity - reserved_quantity` ve negatif olamaz.
4. **Stok ürün seviyesinde tanımlıdır.** MVP'de kampanyalar ayrı stok kotası tutmaz; flash sale'in satılabilir stoğu ürünün `inventory` bakiyesidir. Bir ürün için:
   - durumu `ACTIVE` veya `PAYMENT_PENDING` olan rezervasyonların toplam miktarı `reserved_quantity`'ye eşittir;
   - `CONFIRMED` toplam satış, başlangıç stoğu ile net admin düzeltmelerinin toplamını aşamaz.

   Aynı ürünü içeren eşzamanlı kampanyalar bu bakiyeyi paylaşır.
5. Aynı idempotency key ve aynı request içeriği tekrarlandığında, başarılı ilk işlemin sonucu döndürülür; yeni rezervasyon/sipariş etkisi oluşmaz. İş hatası alan bir istek kayıt bırakmaz ve aynı key ile yeniden çalıştırılabilir (ADR-007).
6. Aynı idempotency key farklı request içeriğiyle kullanılırsa istek reddedilir.
7. Rezervasyonun ödeme ile kesinleşmesi veya serbest bırakılması aynı stok birimini iki kez değiştiremez. `PAYMENT_PENDING` durumundaki bir rezervasyon süre dolumu nedeniyle serbest bırakılamaz.
8. Commit edilen iş transaction'ına ait Outbox kaydı da commit edilmiş olmalıdır.
9. Worker tekrar çalıştırıldığında aynı event'in iş etkisi idempotent olmalıdır.
10. Bir müşteri, kampanya ürünü için `max_quantity_per_customer` limitini eşzamanlı isteklerle de aşamaz (CAM-003 ile, Phase 3). Bu limit, rezervasyon başına en fazla 5 adet kuralından ayrıdır.
11. Sonucu belirsiz (`UNKNOWN`) veya bekleyen (`PENDING`) bir ödemenin stoğu, kesin bir sonuç (`SUCCEEDED`, `FAILED`, `VOIDED`) olmadan serbest bırakılmaz ya da satışa dönüştürülmez.
12. Bir müşteri yalnızca kendi rezervasyon ve siparişlerine erişebilir. Müşteri kimliği istemciden değil, oturumdan alınır.

Performans hedefleri (gecikme, throughput, hata ve `503` oranı, outbox gecikmesi, toparlanma süresi) ölçümden türetildi ve 27.12.2026'da kabul edildi (PL-005): sayısal değerler, dayandıkları ölçümler ve ortam `PerformanceBaseline.md` §9'dadır. Hedefler oradaki ortam içindir; başka bir ortamda önce yeni bir baseline ölçülür. Ölçülmemiş bir sonuç başarı iddiası olarak yazılmaz.

## 8. Başarı ölçümü

- Concurrency testinde overselling ihlali: **0**.
- Stok invariant ihlali: **0**.
- Idempotency testinde mükerrer iş etkisi: **0**.
- Worker crash/restart testinde kayıp veya çift iş etkisi: kabul kriterlerine göre **0**.
- Testlerin ve benchmark'ların tekrar çalıştırılabilir olması.
- p50/p95/p99 latency, throughput, hata oranı ve backlog ölçümlerinin raporlanması.
- Kurulumun README'deki adımlarla temiz ortamda tekrarlanabilmesi.

## 9. Varsayımlar ve açık kararlar

| Konu | Mevcut yaklaşım | Durum |
|---|---|---|
| Backend | Java + Spring Boot | ACCEPTED |
| Mimari | Modular Monolith | ACCEPTED |
| Veritabanı | PostgreSQL | ACCEPTED |
| Frontend | React + TypeScript + Vite + Tailwind CSS v4 | ACCEPTED |
| Arayüzler | Tek frontend uygulamasında Storefront ve Admin | ACCEPTED |
| Ödeme | Simüle edilmiş adapter | ACCEPTED |
| Kimlik doğrulama | Spring Session JDBC + HttpOnly cookie + `CookieCsrfTokenRepository` | ACCEPTED (ADR-012) |
| Rezervasyon kapsamı | Rezervasyon başına tek ürün; 1–5 adet (konfigüre edilebilir) | ACCEPTED |
| Kampanya stoğu | Ürün `inventory` bakiyesi; ayrı kampanya kotası yok; kampanyasız satış MVP dışı | ACCEPTED |
| Kampanya yaşam döngüsü | `DRAFT`, `PUBLISHED`, `ENDED` | ACCEPTED |
| Kampanya fiyatı | `0 < sale_price <= unit_price`; rezervasyonda snapshot | ACCEPTED |
| Oluşturma yanıtları | `POST /reservations` ve `POST /orders`: `201 Created` + `Location` | ACCEPTED |
| Tutar formatı | API'de JSON string | ACCEPTED |
| Kampanya sonu | Yeni rezervasyon engellenir; mevcut `ACTIVE` rezervasyon TTL boyunca siparişe dönebilir; iptal MVP dışı | ACCEPTED (ADR-006) |
| Durum makinesi | Birleşik geçiş tablosu (`Architecture.md` §6.0); ödemede ayrı `VOIDED` terminal durumu | ACCEPTED (ADR-006) |
| Belirsiz ödeme | Deadline'lı (15 dk) mutabakat + `void`; deadline öncesi `NOT_FOUND` → aynı ID ile `authorize`; void retry 5 dk; stale PENDING eşiği 5 dk (yalnızca gönderimi başlamış ödemeler; outbox birikmesi void'e yol açmaz) | ACCEPTED (ADR-006) |
| Ödeme simülatörü | Atomik durum makinesi; tombstone | ACCEPTED (ADR-008) |
| Zaman kaynağı | PostgreSQL sunucu saati | ACCEPTED (ADR-009) |
| Worker sahiplenme | `SKIP LOCKED` + tek kayıt lease (30 sn) + dış çağrı öncesi token kontrollü yenileme + fencing token | ACCEPTED (ADR-010) |
| Persistence | READ COMMITTED; JPA/JDBC tablo ayrımı; havuz ve timeout politikası | ACCEPTED (ADR-011) |
| Idempotency | Yalnızca başarılı sonuç; `(scope, principal, key)`; 24 saat saklama | ACCEPTED (ADR-007) |
| Kampanya başına müşteri limiti | Kota tablosu + koşullu atomik upsert; doğrulanmış kimlik gerektirir | ACCEPTED; uygulama Phase 3 (CAM-003) |
| Rezervasyon TTL | 10 dk (izinli aralık 1–30) | ACCEPTED |
| Manuel ödeme operasyonu | Yalnızca mutabakatı tetikleme | ACCEPTED (ADR-006) |
| Para birimi / yuvarlama | TRY başlangıç senaryosu | TBD |
| Performans eşikleri | Ölçümden türetilmiş MVP hedefleri (`PerformanceBaseline.md` §9) | ACCEPTED (27.12.2026, PL-005) |

Kabul edilen değerlerin alternatifleri ve ödünleşimleri `Architecture.md` §14'tedir.

## 10. Proje dışında kalan iddialar

FlashForge gerçek bir ticari platform, ödeme kuruluşu, üretim ortamında kanıtlanmış milyonlarca kullanıcı sistemi veya exactly-once delivery ürünü olarak tanıtılmayacaktır. Projenin performans ve dayanıklılık iddiaları yalnızca tekrarlanabilir test sonuçlarıyla desteklenecektir.
