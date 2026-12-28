# ADR-011 — Persistence Sınırları ve Veritabanı Çalışma Politikası

- **Durum:** Accepted (21.12.2026 — kullanıcı onayı, PL-004)
- **Tarih:** 21.12.2026
- **İlgili:** ADR-003, ADR-007, ADR-009, ADR-010

## Bağlam

Denetim üç sorun buldu:

- **F-10:** Tasarım READ COMMITTED'a dayanıyordu ve Spring'in rollback davranışı belirsizdi.
- **F-11:** Bağlantı havuzu, kilit zaman aşımı ve geçici veritabanı hataları için bir politika yoktu.
- **F-12:** Aynı tabloya hem JPA hem JDBC ile yazılmasının riskleri tanımlanmamıştı.

## Karar

### 1. İzolasyon: READ COMMITTED

Kritik transaction'lar (T1–T7, T6', R1, D0 gönderim kaydı, claim ve lease yenileme işlemleri) **READ COMMITTED** gerektirir. Tasarım bu seviyenin şu davranışlarına dayanır:

- Bekleyen bir koşullu UPDATE, kilidi tutan transaction satırı değiştirdiyse WHERE koşulunu satırın güncel hâli üzerinde yeniden değerlendirir (EPQ).
- `INSERT ... ON CONFLICT DO NOTHING` çakışan transaction'ın sonucunu bekler. Ardından gelen SELECT yeni bir snapshot alır ve commit edilmiş satırı görür.
- `SELECT ... FOR UPDATE` satırın en son commit edilmiş hâlini döndürür.

Daha yüksek bir izolasyon seviyesinde (REPEATABLE READ veya SERIALIZABLE) bu ifadeler `40001` hatası verir. Bu yüzden izolasyon seviyesi bu transaction'larda yükseltilmez.

### 2. Spring transaction kuralları

- Komut use case'leri tek bir meta-annotation kullanır: `@CommandTransaction`. Bu, `@Transactional(isolation = READ_COMMITTED, rollbackFor = Exception.class)` anlamına gelir.
- İş hataları `BusinessException extends RuntimeException` sınıfından türer.
- Transaction içinde exception yakalanıp yutulmaz.
- `@Transactional` yalnızca public bean metodlarında kullanılır; aynı sınıf içinden yapılan çağrılara (self-invocation) güvenilmez.

### 3. JPA ve JDBC sınırı

**Yalnızca JDBC (`JdbcClient`) ile yazılan tablolar:**

- `inventory`
- `reservations`, `reservation_items`
- `orders`, `order_items`
- `payment_attempts`
- `customer_campaign_quotas`
- `idempotency_records`
- `outbox_events`
- `audit_logs`
- `payment_simulator.*`

**JPA ile yazılabilen tablolar:** `products`, `campaigns`, `campaign_products` (metadata CRUD) ve `users` (admin yönetimi).

**Kurallar:**

- Bir tabloya iki yoldan yazılmaz.
- Bir transaction'da JPA ile yazdıktan sonra JDBC kullanılacaksa (ör. ürün oluşturma + `inventory` satırı), JDBC'den önce `EntityManager.flush()` zorunludur.
- `spring.jpa.hibernate.ddl-auto=validate` (tüm profillerde) ve `spring.jpa.open-in-view=false`.
- `inventory.version` alanı kaldırılır. Hibernate optimistic locking JDBC tablolarında kullanılmaz.

### 4. Bağlantı havuzları ve zaman aşımları

Aşağıdaki değerler başlangıç önerisidir; yük testinden sonra yeniden değerlendirilir.

| Havuz | `maximumPoolSize` | `connectionTimeout` | Oturum ayarları (`connection-init-sql`) |
|---|---|---|---|
| HTTP | 20 | 3 sn | `lock_timeout=2s`, `statement_timeout=5s`, `idle_in_transaction_session_timeout=30s` |
| Worker | 4 | 5 sn | `lock_timeout=5s`, `statement_timeout=15s`, `idle_in_transaction_session_timeout=30s` |
| Simülatör | 2 | 2 sn | `statement_timeout=2s` |

- Instance başına toplam 26 bağlantı.
- PostgreSQL `max_connections` değeri, instance sayısı × 26 + yönetim payı olacak şekilde ayarlanır.
- Worker'lar HTTP havuzunu kullanmaz. Bu sayede ne worker'lar HTTP isteklerini bloke edebilir, ne de HTTP yükü worker'ları aç bırakabilir.

### 5. Geçici veritabanı hatalarında retry

| SQLSTATE | Anlamı | Politika |
|---|---|---|
| `40P01` | `deadlock_detected` | Transaction'ın tamamı tekrar denenir |
| `40001` | `serialization_failure` | Transaction'ın tamamı tekrar denenir |
| `55P03` | `lock_not_available` (`lock_timeout`) | Transaction'ın tamamı tekrar denenir |
| `57014` | `query_canceled` (`statement_timeout`) | Tekrar denenmez → 503 |
| Hikari bağlantı zaman aşımı | Havuz tükendi | Tekrar denenmez → 503 |
| `08xxx`, `57P01`, `57P02`, `57P03` | Bağlantı koptu veya sunucu oturumu sonlandırdı | Tekrar denenmez → 503 (Ek 26.12.2026) |
| `23505`, `23514`, `23503` | Kısıt ihlali | Tekrar denenmez (iş hatası veya hata) |

- **Retry uygulaması:** `TransientDbRetryExecutor`, `@CommandTransaction` sınırının **dışında** çalışır. Her deneme yeni bir transaction'dır. En fazla 3 deneme yapılır; bekleme 50 ms × 2^n'dir ve full jitter uygulanır.
- **Neden güvenli:** Retry edilen transaction'lar dış yan etki içermez. Simülatör çağrısı her zaman transaction dışındadır. Geri alınmış bir transaction'ı tekrar denemek, stok veya ödeme etkisini iki kez uygulamaz. Idempotency claim'i de aynı transaction'da olduğu için birlikte geri alınır.
- **Denemeler tükenirse:** HTTP isteğine `503 SERVICE_BUSY` ve `Retry-After: 1` döner. Worker'lar bir sonraki poll'da tekrar dener.

## Alternatifler

| Alternatif | Neden seçilmedi |
|---|---|
| Tek havuz + worker thread sınırı | HTTP yükü worker'ları aç bırakabilir; stok serbest bırakılması gecikir |
| JPA'yı her yerde kullanmak (`@Version` + `PESSIMISTIC_WRITE`) | Koşullu atomik SQL'in kontrolü ve okunabilirliği kaybolur |
| Bekleme süresi tanımlanmamış kilitler | Sıcak bir satırda havuz tükenir; hata 30 sn sonra fark edilir |
| Spring Retry'ı `@Transactional` ile aynı metodda kullanmak | Retry transaction'ın içinde kalabilir; sınır belirsizleşir |

## Sonuçlar

- `ProjectRules.md` ve `ProjectTechnology.md` bu kurallarla güncellenir.
- BE-006 görevi bu politikanın altyapısını kurar.
- JPA metamodel testi, kritik tablolara eşlenmiş bir entity olmadığını doğrular.

## Onaylanan noktalar (21.12.2026)

1. Havuz boyutları ve zaman aşımı değerleri.
2. Üç ayrı bağlantı havuzu.
3. Retry'a uygun SQLSTATE listesi ve en fazla 3 deneme.
4. JPA/JDBC tablo listesi.

## Ek (22.12.2026) — Salt okunur sorgu snapshot'ı

- Birden fazla modülden okuyan salt okunur sorgular (`GET /orders/{id}`, `GET /reservations/{id}`) `@Transactional(readOnly = true, isolation = REPEATABLE_READ)` ile çalışır; yanıt tek bir snapshot'ı gösterir ve bir geçişin öncesiyle sonrasını karıştırmaz.
- Salt okunur bir transaction satır kilidi almaz ve yazmadığı için `40001` serialization hatası almaz; §1'deki READ COMMITTED gerekçeleri (koşullu UPDATE'in commit edilmiş değeri görmesi, `SKIP LOCKED` claim'leri) yalnızca yazan transaction'lar içindir.
- §1 değişmez: komut, worker, claim ve lease transaction'ları READ COMMITTED kalır (`@CommandTransaction`).
- Onay: proje sahibinin Phase 3 için verdiği genel onay kapsamında (22.12.2026) eklendi; ORD-002 ile uygulandı (`Architecture.md` §6.2).

## Ek (26.12.2026) — Kopan bağlantı `503`

- **Bağlam:** TEST-009 X-02, transaction ortasında yalnızca isteğin kendi bağlantısı koptuğunda (DB ayakta; öldürülen backend, kopan ağ yolu) istemcinin `500 INTERNAL_ERROR` aldığını gösterdi; §5 bu durumu sınıflandırmıyordu.
- **Karar:** SQLSTATE sınıfı `08` (`connection_exception`) ile `57P01` (`admin_shutdown`), `57P02` (`crash_shutdown`) ve `57P03` (`cannot_connect_now`) `503 SERVICE_BUSY` + `Retry-After: 1` döner (`DatabaseFailures.isConnectionLost`). Transaction içinde kopan bağlantıda Spring asıl hatayı yalnızca loglar ve rollback hatasını fırlatır: Hikari bozuk bağlantıyı havuzdan atmıştır, rollback SQLSTATE'siz `SQLException: Connection is closed` ile düşer. Bu hata da kopan bağlantı sayılır (PostgreSQL oturum bitince açık transaction'ı zaten geri alır). Worker gözlemlerinde sonuç `busy` olarak etiketlenir.
- **Sunucuda tekrar denenmez:** Bağlantı `COMMIT` sırasında koparsa transaction'ın commit edilip edilmediği bilinemez. Tekrar denemeyi yalnızca istemci yapar: idempotency anahtarlı komutlarda (`POST /reservations`, `POST /orders`, stok düzeltmesi) aynı anahtar ya yeni işlem ya da saklanan yanıtın replay'ini üretir, ikinci etki oluşmaz. Anahtarsız Admin yazmalarında istemci tekrar denemeden önce durumu okumalıdır.
- **Onay:** proje sahibi, 26.12.2026.

## Ek (28.12.2026) — Cevap vermeyen veritabanı

- **Bağlam:** §4'teki `lock_timeout` ve `statement_timeout` sunucuda çalışır. Veritabanı bağlantıları kapatmadan donarsa (asılı kalan host, sessizce kopan ağ yolu) bu sınırlar işlemez ve sürücü süresiz bekler. Yaklaşık 20 sn'lik donmada yoldaki 72 isteğin 72'si 15 sn'den uzun, en çok 26,9 sn bekledi.
- **Karar:** Her havuz ağ beklemesini de sınırlar (pgjdbc `connectTimeout`, `socketTimeout`; `data-source-properties`):

| Havuz | `connectTimeout` | `socketTimeout` | Bağlantı doğrulama (`validation-timeout`) |
|---|---|---|---|
| HTTP | 3 sn | 7 sn | 1 sn |
| Worker | 5 sn | 20 sn | değişmez (Hikari varsayılanı) |
| Simülatör | 2 sn | 5 sn | değişmez (Hikari varsayılanı) |

- **Kural:** `socketTimeout`, havuzun `statement_timeout` değerinden büyük kalır. Böylece yavaş bir ifadeyi yine sunucu, sonucu bilinen `57014` ile bitirir; soket sınırı yalnızca hiç cevap gelmediğinde devreye girer.
- **Sonuç:** Yoldaki istek en geç yaklaşık 13 sn'de sonuçlanır (7 sn soket + oturum için yeni bağlantı denemeleri); sonradan gelenler yaklaşık 3 sn'de `503` alır. Soket sınırı bağlantıyı kapatır; hata yukarıdaki "kopan bağlantı" kuralına girer: `503 SERVICE_BUSY`, sunucuda tekrar yok.
- **Riskler:** Sınır `COMMIT` sırasında dolarsa sonuç bilinmez; çözüm 26.12.2026 ekindekiyle aynıdır (aynı anahtarla tekrar). Ölçümde 24 istekten 2'si `503` yerine yarım yanıt aldı; istemci bunu ağ hatası sayar ve aynı anahtarla tekrarlar. Flyway HTTP havuzunu kullandığı için bir migration'ın `COMMIT`'i de 7 sn ile sınırlıdır.
- **Doğrulama:** `chaos/DatabaseFreezeIT` (X-08, X-09), `ConnectionPoolsIT`.
- **Onay:** proje sahibi, 28.12.2026.
