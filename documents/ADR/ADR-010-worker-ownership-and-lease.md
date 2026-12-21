# ADR-010 — Worker Sahiplenme ve Lease Modeli

- **Durum:** Accepted (21.12.2026 — kullanıcı onayı, PL-004)
- **Tarih:** 21.12.2026; revizyon 21.12.2026 (tek kayıt claim ve token kontrollü yenileme; bkz. "Revizyon geçmişi")
- **İlgili:** ADR-005, ADR-006, ADR-009, ADR-011

## Bağlam

Denetim (F-02, F-18) şu sorunları buldu:

- Expiry worker kayıtları "batch hâlinde `FOR UPDATE SKIP LOCKED` ile claim eder, her birini ayrı transaction'da işler" şeklinde tanımlanmıştı. Claim transaction'ı commit ettiğinde kilitler serbest kalır, yani claim anlamsızlaşır. Commit etmezse, ayrı transaction'daki işlem kendi claim kilidine takılır.
- Mutabakat worker'ı simülatör çağrısını transaction dışında yapmak zorunda. Bu nedenle satır kilidi çağrı boyunca tutulamaz; ama kalıcı lease alanları da yoktu.
- Outbox'ta `PROCESSING` durumunda kalmış kayıtların nasıl yeniden alınacağı tanımlı değildi.
- Lease süresi ile istemci timeout'u arasındaki ilişki tanımlı değildi.

## Karar

### 1. Dış çağrı yapmayan worker'lar: tek transaction içinde satır kilidi

Expiry worker (T3) ve stale PENDING recovery worker (T6') her kaydı **kendi transaction'ında** işler:

```sql
BEGIN;
SELECT ... FROM <tablo>
WHERE <uygunluk koşulu, statement_timestamp() ile>
ORDER BY <zaman alanı>
LIMIT 1
FOR UPDATE SKIP LOCKED;
-- Aynı transaction içinde: koşullu geçiş, stok/kota güncellemesi, outbox insert
COMMIT;
```

- Satır kilidi commit'e kadar tutulur.
- Commit sonrasında durum değişmiş olur; başka bir worker'ın durum kapısı `0` satır etkiler.
- Her poll'da en fazla N kayıt (varsayılan 100) bu döngüyle işlenir.

### 2. Dış çağrı yapan worker'lar: kalıcı lease

Mutabakat worker'ı (`payment_attempts`), manuel mutabakat endpoint'i ve Outbox worker'ı (`outbox_events`) kalıcı lease kullanır. Bunun için tablolarda `locked_by`, `locked_at` ve `locked_until` alanları bulunur.

**Claim:** Tek bir atomik ifadedir ve **tek bir kayıt** sahiplenir (revizyon 21.12.2026; önceki tasarımda `LIMIT :batch` vardı).

```sql
UPDATE <tablo>
SET locked_by    = :leaseToken,
    locked_at    = clock_timestamp(),
    locked_until = clock_timestamp() + :lease
WHERE id = (
  SELECT id FROM <tablo>
  WHERE <uygunluk koşulu>
    AND (locked_until IS NULL OR locked_until < statement_timestamp())
  ORDER BY <zaman alanı>
  LIMIT 1
  FOR UPDATE SKIP LOCKED)
RETURNING ...;
```

Worker bir poll turunda kayıt kalmayana veya `max-per-poll` sınırına kadar claim → işle → yaz döngüsünü tekrarlar (outbox 50, mutabakat 20).

| Kavram | Tanım |
|---|---|
| **Lease başlangıcı** | `locked_at = clock_timestamp()` (claim ifadesinin çalıştığı an) |
| **Lease bitişi** | `locked_until = clock_timestamp() + lease` (claim veya son yenileme anı + 30 sn) |
| **Sahiplik token'ı** | `locked_by = <instanceId>:<uuid>`. Her claim için yeniden üretilir; aynı worker aynı kaydı ikinci kez claim ederse de token değişir. Fencing token görevi görür |
| **Yenileme** | §3'teki kural. Yalnızca token sahibi, yalnızca lease hâlâ geçerliyken ve yalnızca dış çağrıdan hemen önce |
| **Yeniden sahiplenme** | `locked_until < statement_timestamp()` olan kayıt, claim sorgusunun uygunluk koşuluna girer. Claim yeni token yazar; bu, eski sahibin tüm sonraki yazımlarını geçersiz kılar |
| **Eski worker'ın yazması** | Lease sonrası her yazım (terminal geçiş, R1, `PROCESSED`, `RETRY_SCHEDULED`, `DEAD_LETTER`, lease bırakma) `AND locked_by = :leaseToken` koşulunu taşır. `0` satır → transaction geri alınır, sonuç atılır, `flashforge_worker_lease_lost_total` artar |

- **Dış çağrı:** Açık bir DB transaction'ı olmadan yapılır.
- **Neden sonuç yazımında yalnızca token yeterli:** Başka bir worker kaydı ancak claim ederek alabilir ve claim token'ı değiştirir. Token hâlâ aynıysa, lease süresi dolmuş olsa bile, aradaki sürede kaydı kimse işlememiştir; yazım güvenlidir. Token değiştiyse yazım `0` satır etkiler.
- **Simülatör tarafı:** Eski ve yeni sahip aynı kayıt için çağrı yapmış olabilir. Bütün çağrılar aynı `paymentAttemptId`'yi taşır ve simülatör bunları tek bir satırda atomik olarak uygular (ADR-008). Bu yüzden çift ödeme oluşmaz; FlashForge'a yalnızca bir sahibin sonucu yazılır.
- **Outbox'a özel:**
  - Olayın `PROCESSED` olarak işaretlenmesi, handler'ın iş geçişiyle **aynı transaction'da** ve `locked_by = :leaseToken` koşuluyla yapılır. Kilit sırası gereği önce iş tablosu, en son `outbox_events` güncellenir; outbox UPDATE'i `0` satır etkilerse iş geçişi de commit edilmez.
  - Handler'ın attempt üzerindeki kapıları (`status = 'PENDING'`) ayrıca mutabakatla çakışmayı önler: mutabakat yalnızca `UNKNOWN` attempt'lere dokunur.
- **Çökme sonrası kurtarma:**
  - Lease süresi dolan kayıt yeniden claim edilebilir.
  - Outbox'ta `PROCESSING` durumunda olup `locked_until` süresi geçmiş kayıtlar uygunluk koşuluna dahildir.
  - `attempt_count` claim anında artırılır. Böylece sürekli çöken ("poison") bir olay da sonunda `DEAD_LETTER` durumuna geçer.

### 3. Lease süresi, yenileme ve dış servis timeout'u

**Yaklaşım karşılaştırması:**

| Yaklaşım | Artı | Eksi | Karar |
|---|---|---|---|
| **Tek kayıt claim + dış çağrı öncesi senkron yenileme** | Lease yalnızca bir kaydı ve bir çağrıyı kapsar; batch artığı, bırakma ve `attempt_count − 1` mantığı yok; arka plan thread'i yok; yenileme noktaları deterministik ve test edilebilir | Kayıt başına bir ek claim ifadesi ve çağrı başına bir yenileme ifadesi | **Seçildi (MVP)** |
| Küçük batch (ör. 5) + lease yenileme | Claim ifadesi sayısı azalır | Sıradaki kayıtlar başka worker'ın lease'i altında bekler (head-of-line); lease batch'in tamamını kapsamalı veya her kayıtta yenilenmeli; işlenmeyenleri bırakma ve sayaç düzeltme gerekir | Reddedildi (önceki tasarım buydu) |
| Worker heartbeat + lease uzatma | Uzun süren işler için esnek | Ayrı heartbeat thread'i ve bağlantısı; takılı bir çağrıyı "canlı" gösterip kaydı süresiz tutabilir; çökme tespiti heartbeat aralığına bağlanır | Reddedildi; dış çağrı süresi lease'in çok altında olduğu için gereksiz |

**Seçilen kurallar:**

1. **Lease süresi** 30 sn'dir (`flashforge.worker.lease`).
2. **Yenileme yalnızca dış çağrıdan hemen önce** ve senkron yapılır:
   ```sql
   UPDATE <tablo> SET locked_until = clock_timestamp() + :lease
   WHERE id = :id AND locked_by = :leaseToken AND locked_until > clock_timestamp()
     AND <durum kapısı>;
   ```
   - `0` satır → lease kaybedilmiş veya süresi dolmuş. Çağrı **yapılmaz**, kayıt bırakılır (yeni sahibi veya sonraki claim işler).
   - Süresi dolmuş bir lease yenilenmez (yeniden canlandırılmaz); token aynı olsa bile.
   - Outbox handler'ında yenileme, D0 gönderim transaction'ının parçasıdır (`Architecture.md` §6.3). Mutabakatta `query` ve gerekirse `authorize` / `void` öncesinde ayrı ayrı yapılır.
   - Heartbeat, zamanlayıcıyla periyodik yenileme veya çağrı sırasında yenileme **yoktur**.
3. **Dış servis timeout'u ile ilişki:** Yenileme her çağrının hemen önünde yapıldığı için kural kayıt başına değil, **çağrı başına** uygulanır:
   `lease ≥ istemci timeout'u + bir sonuç/yenileme transaction'ının bütçesi + güvenlik payı`
   - Varsayılanlar: istemci timeout'u 3 sn (bağlantı + okuma toplamı), worker `statement_timeout` 15 sn, güvenlik payı 5 sn → 23 sn ≤ **30 sn**.
   - Kayıt başına çağrı sayısı (mutabakatta en fazla 2: `query` + `authorize`) lease'i büyütmez.
   - İstemci timeout'u artırılırsa lease bu kurala göre yeniden hesaplanır. Bu kural PAY-003 ve OUT-002'de konfigürasyon doğrulamasıyla zorunlu tutulur: Kural ihlal edilirse uygulama başlamaz.
4. **Doğruluk lease süresine bağlı değildir.** Lease yalnızca gereksiz ikinci işlemeyi azaltır. Süre aşılsa bile token koşulu (§2) ve simülatör idempotency'si (ADR-008) çift etkiyi önler; olan tek şey işin yeniden yapılmasıdır.

### 4. Eşzamanlılık bütçesi

- Worker'lar ayrı bir `ThreadPoolTaskScheduler` (4 thread) ve ayrı bir bağlantı havuzu (4 bağlantı, ADR-011) kullanır.
- Varsayılan dağılım: Outbox 2 thread; expiry + stale recovery 1 thread; mutabakat + idempotency cleanup 1 thread.
- Çok instance'lı çalışmada güvenlik `SKIP LOCKED` + lease + durum kapısıyla sağlanır. Lider seçimi gerekmez.

### 5. Correlation ID

- HTTP isteğinin correlation ID'si `outbox_events.correlation_id` ve `payment_attempts.correlation_id` alanlarına yazılır.
- Worker bir kaydı işlerken bu değeri MDC'ye koyar ve simülatör çağrısına `X-Correlation-ID` olarak geçirir.
- Kendi başlattığı işlemler için (expiry) worker yeni bir correlation ID üretir.

## Alternatifler

| Alternatif | Neden seçilmedi |
|---|---|
| Claim transaction'ını açık tutup dış çağrıyı içinde yapmak | Uzun transaction, bağlantı tüketimi; ProjectRules tarafından yasaklanmış |
| Advisory lock | Bağlantıya bağlıdır; havuzla yönetmek ve çökme sonrası kurtarmak zordur |
| Lider seçimi (tek aktif worker) | Ek altyapı ve tek hata noktası; `SKIP LOCKED` yeterli |
| Batch expiry'yi tek transaction'da yapmak | Farklı ürünlerin `inventory` satırları sırasız kilitlenir ve deadlock riski doğar; ileride ürün sırasına göre gruplanarak yapılabilir |

## Sonuçlar

- `payment_attempts` ve `outbox_events` tablolarına `locked_by`, `locked_at`, `locked_until` ve `correlation_id` alanları eklenir.
- Aynı kayıt iki worker tarafından işlenebilir, ama iki kez etki üretmez.
- Uygulanacak görevler: RES-004, PAY-003, PAY-004, OUT-002, OPS-006, ADV-003.
- Testler: O-03, O-04, O-05, O-14, O-15, O-16, R-09, R-10, R-15, R-16, R-17 (`TestingStrategy.md`).

## Revizyon geçmişi

- **21.12.2026 (ilk sürüm):** Batch claim (5) + kalan lease kontrolü + işlenmeyenleri bırakma.
- **21.12.2026 (revizyon):** Batch claim kaldırıldı. Tek kayıt claim, `locked_at`, dış çağrı öncesi token kontrollü senkron yenileme, tüm sonuç yazımlarında token koşulu ve çağrı başına lease/timeout kuralı eklendi. Gerekçe: Sıralı işlenen bir batch'te son kayıtların lease'i, işlenmeden önce dolabiliyor ve kayıtlar başka worker'a geçebiliyordu. 21.12.2026'de kullanıcı tarafından kabul edildi.

## Onaylanan noktalar (21.12.2026)

1. 30 sn lease, tek kayıt claim, dış çağrı öncesi senkron yenileme (heartbeat yok) ve 4 thread / 4 bağlantılık worker bütçesi.
2. `attempt_count` değerinin claim anında artırılması.
3. Lease/timeout kuralının ihlal edilmesi durumunda uygulamanın başlamaması.
