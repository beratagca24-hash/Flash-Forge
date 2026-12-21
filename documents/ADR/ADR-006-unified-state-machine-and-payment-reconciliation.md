# ADR-006 — Birleşik Durum Makinesi, Ödeme Mutabakatı ve Takılı Ödeme Kurtarma

- **Durum:** Accepted (21.12.2026 — kullanıcı onayı, PL-004)
- **Tarih:** 21.12.2026 (ilk taslak); 21.12.2026 (denetim bulguları F-01, F-04, F-07, F-08, F-19 sonrası revizyon); 21.12.2026 (PENDING kurtarma ve outbox birikmesi düzeltmesi: `authorization_started_at`, deadline öncesi `NOT_FOUND` → aynı ID ile `authorize`)
- **İlgili:** ADR-008 (simülatör), ADR-009 (zaman kaynağı), ADR-010 (worker lease)

## Bağlam

`reservations`, `orders` ve `payment_attempts` durumları birlikte değişir. Bunların tek bir yerde tanımlanmaması şu hatalara yol açar:

1. **Sipariş–expiry yarışı:** Sipariş oluşturulurken rezervasyon `ACTIVE` kalırsa, expiry worker ödeme sürerken stoğu serbest bırakabilir.
2. **UNKNOWN kilidi:** Belirsiz ödeme sonucu netleşmezse stok süresiz ayrılmış kalır.
3. **Takılı PENDING (F-04):** `OrderCreated` olayı Dead Letter'a düşerse ödeme denemesi `PENDING` durumunda kalır. Bu durumu hiçbir worker taramaz.
4. **Belirsiz deadline (F-07):** Retry zamanlaması deadline ile hizalı değildi ve jitter yoktu.
5. **VOIDED ayrımı (F-19):** Void ile kapanan ödeme `FAILED` olarak saklanıyordu. Oysa void, "sağlayıcı reddetti" değil, "FlashForge yetkilendirmeyi iptal etti" anlamına gelir.

## Karar

1. **Tek yetkili kaynak:** Geçişlerin tamamı `Architecture.md` §6.0'daki tabloda tanımlanır: T1–T7, T6' ve R1. Tabloda olmayan hiçbir geçiş geçerli değildir.
2. **Kapı kuralı:**
   - Her durum geçişi koşullu bir UPDATE'tir: `WHERE id = :id AND status IN (<kaynaklar>)`.
   - Etkilenen satır `0` ise ne stok ne Outbox değişir.
   - Terminal ödeme geçişleri (T4, T5, T7) durum kapısıyla korunur; sonucu simülatörün doğrusallaştırılmış (linearizable) cevabı belirler (ADR-008).
   - Lease altında yapılan **tüm** yazımlar (mutabakatta terminal geçişler ve R1; handler'da olayın `PROCESSED` yazımı) ayrıca lease token koşulunu taşır. Böylece lease'i kaybetmiş eski bir worker, yeni sahibin sonucunu ezemez (ADR-010 §2; revizyon 21.12.2026).
3. **T2 önce kilit alır, sonra karar verir:**
   - Sipariş oluşturma rezervasyon satırını `SELECT ... FOR UPDATE` ile kilitler.
   - Ardından `expires_at > clock_timestamp()` koşuluyla `ACTIVE → PAYMENT_PENDING` geçişini yapar (ADR-009).
   - Expiry worker yalnızca `ACTIVE` kayıtları işler.
4. **Ödeme denemesi durumları:** `PENDING`, `UNKNOWN`, `SUCCEEDED`, `FAILED`, `VOIDED`.
   - `FAILED`: Simülatör yetkilendirmeyi kesin olarak reddetti.
   - `VOIDED`: FlashForge, mutabakat deadline'ında yetkilendirmeyi iptal etti ve simülatör bunu onayladı. Para hiçbir zaman çekilmemiştir.
   - Her iki durumda da sipariş `PAYMENT_FAILED`, rezervasyon `RELEASED` olur ve stok bir kez serbest bırakılır.
   - Belirsizlik yalnızca ödeme denemesinde (`UNKNOWN`) tutulur. Rezervasyonda `PAYMENT_UNKNOWN` durumu yoktur.
5. **T7'nin kanıtı void onayıdır.** T7'nin kapısında ek bir deadline koşulu yoktur. Simülatörden gelen `VOIDED` cevabı yeterli ve kesin kanıttır.
6. **Takılı PENDING kurtarma (T6') — revizyon 21.12.2026:**
   - Handler, `authorize` çağrısından hemen önce kısa bir transaction'da (D0) `authorization_started_at` alanını yazar ve outbox lease'ini token kontrolüyle yeniler. Bu alan "ödeme çağrısı başlatıldı" kanıtıdır.
   - Recovery worker yalnızca `status = 'PENDING' AND authorization_started_at IS NOT NULL AND authorization_started_at <= DB saati − 5 dk` olan denemeleri `UNKNOWN` yapar. Aynı işlemde `next_reconcile_at = clock_timestamp()` ayarlanır.
   - **Hiç gönderilmemiş** (`authorization_started_at IS NULL`) denemeler, yaşları ne olursa olsun T6' tarafından ele alınmaz ve otomatik olarak void edilmez. Outbox birikmesi eridiğinde normal şekilde denenirler. Yalnızca olay D0'a ulaşmadan dead-letter olursa alarm üretilir ve Admin replay (OUT-005) gerekir.
   - Geç gelen bir `OrderCreated` handler'ı, denemenin durumu `PENDING` değilse `authorize` çağırmaz (D0 kapısı).
   - Simülatörün VOIDED tombstone'u, ağda gecikmiş bir `authorize` çağrısını da reddeder.
   - Bu korumalar birbirinin alternatifi değil, tamamlayıcısıdır. Aşama tablosu (A0–A4): `Architecture.md` §6.5.1.
6a. **Deadline öncesi `NOT_FOUND` — revizyon 21.12.2026:**
   - `NOT_FOUND`, ödemenin başarısız olduğunu kanıtlamaz. Deadline öncesinde mutabakat, aynı `paymentAttemptId`, tutar ve para birimiyle `authorize`'ı yeniden gönderir ve gelen sonucu uygular (T4 / T5 / T7 veya R1).
   - Çift ödeme simülatörün ID başına tek kayıt kuralıyla önlenir (`INSERT ... ON CONFLICT DO NOTHING`, tutar uyuşmazlığında `INVALID_REQUEST`; ADR-008).
   - Deadline sonrasında `NOT_FOUND` için yeniden `authorize` yapılmaz; `void` gönderilir ve tombstone oluşur.
7. **Mutabakat zamanlaması:**
   - İlk deneme 30 sn sonra yapılır. Bekleme süresi her denemede 2 katına çıkar, en fazla 5 dk olur ve ±%20 jitter uygulanır.
   - `next_reconcile_at = LEAST(jitter uygulanmış zaman, reconcile_deadline_at)`.
   - Deadline, `UNKNOWN` durumunun başladığı andan itibaren 15 dakikadır.
   - Deadline'da `void` gönderilir. Kesin sonuç alınamazsa void her 5 dakikada bir (±%20 jitter) **süresiz** tekrar denenir.
   - Deneme sayısına bir üst sınır konmaz. Sınır olsaydı, sınıra ulaşmak stoğu kesin sonuç olmadan bırakmayı gerektirirdi; bu kabul edilemez.
8. **Deadline, stok kilidinin üst sınırı değildir.** Simülatöre ulaşılamıyorsa stok, kesin sonuç gelene kadar tutulur. Bu kayıtlar "overdue" olarak izlenir (`Architecture.md` §6.10).
9. **Manuel müdahale sınırlıdır:**
   - Admin yalnızca `POST /admin/payments/{id}/reconcile` ile mutabakatı hemen tetikleyebilir. Bu endpoint aynı lease ve kapı kurallarını kullanır ve audit log yazar.
   - Ödemeyi elle `FAILED` yapan veya stoğu elle serbest bırakan bir endpoint yoktur.
10. **Kapsam:**
    - Her siparişin tek ödeme denemesi vardır. Refund (iade) MVP kapsamı dışındadır.
    - Kampanya sona erdikten sonra, sona ermeden önce oluşturulmuş `ACTIVE` rezervasyonlar TTL bitene kadar siparişe dönüştürülebilir (T2'de kampanya durumu kontrol edilmez).
    - Kampanya iptal akışı MVP kapsamı dışındadır.

## Alternatifler

| Alternatif | Neden seçilmedi |
|---|---|
| Rezervasyonda `PAYMENT_UNKNOWN` durumu | Aynı bilgiyi iki tabloda tutar ve tutarsızlık riski doğurur |
| Deadline'da `UNKNOWN`'ı körlemesine `FAILED` saymak | Ödeme alınmış olabilir; stok kesin sonuç olmadan serbest kalır |
| Void sonucunu `FAILED` + `failure_code` ile saklamak | Kabul edilebilir, ancak denetim ve raporlamada "reddedildi" ile "iptal edildi" ayrımı kaybolur |
| T6' olmadan yalnızca Admin replay | Kurtarma insana bağlı kalır; dead-letter olan ödeme süresiz `PENDING` kalır |
| T6' eşiğini `created_at`'tan ölçmek (ilk revizyon) | Outbox birikmesi 5 dakikayı aşınca hiç gönderilmemiş ödemeler `UNKNOWN` olup sonunda void ediliyordu; gereksiz satış kaybı. 21.12.2026'da `authorization_started_at` ile değiştirildi |
| T6' + canlılık filtresi (canlı bir `OrderCreated` olayı varsa recovery yapılmaz) | `outbox_events` ile polimorfik bir join gerektirir ve "çağrı başladı mı?" sorusuna doğrudan cevap vermez. `authorization_started_at` daha basit ve kesin bir işarettir |
| Deadline öncesi `NOT_FOUND` için yalnızca `query` ile beklemek | Kaybolmuş istek deadline'a kadar sonuçsuz kalır ve sonunda void edilir |
| Deadline öncesi `NOT_FOUND` için hemen `void` | Gecikmiş istek henüz yoldaysa bile ödeme iptal edilir; gereksiz satış kaybı |
| Kalıcı `MANUAL_REVIEW` durumu | Ayrı bir durum yerine `UNKNOWN` + geçmiş deadline koşulu yeterlidir; durum makinesi büyümez |
| Admin'in ödemeyi elle `FAILED` yapabilmesi | Kanıtsız karar verilmiş olur; ödeme alınmışsa overselling'e eşdeğer sonuç doğar |

## Sonuçlar

- Normal akışta stok, handler kesin sonucu uyguladığında serbest kalır veya kesinleşir.
- `UNKNOWN` olan bir ödemede stok, simülatör erişilebilir olduğu sürece yaklaşık "deadline + bir zamanlama turu" içinde kesinleşir. Simülatöre ulaşılamıyorsa **bir üst sınır yoktur**.
- Outbox birikmesi artık satış kaybına yol açmaz. Bedeli: Birikme sürdükçe stok `PAYMENT_PENDING` rezervasyonda tutulur ve gönderilmemiş bir ödemenin bekleme süresinin üst sınırı yoktur. Bu durum `flashforge_payment_not_dispatched_oldest_age_seconds` ve `flashforge_outbox_oldest_pending_age_seconds` alarmlarıyla izlenir (`Architecture.md` §13).
- `payment_attempts` tablosuna `authorization_started_at` ve `authorize_request_count` alanları eklenir (`DatabaseDesign.md` §3.9).
- Ödemenin gerçekten satış kaybına dönüştüğü tek otomatik yol: Simülatöre deadline boyunca ulaşılamaması veya simülatörün `VOIDED` döndürmesi.

## Onaylanan noktalar (21.12.2026)

1. `VOIDED` durumunun ayrı bir terminal ödeme durumu olması.
2. T6' eşiği (5 dk, `authorization_started_at`'tan itibaren) ve gönderilmemiş ödemelerin otomatik olarak kurtarılmaması (alarm + OUT-005 replay).
2a. Deadline öncesi `NOT_FOUND` için aynı ID ile yeniden `authorize`.
3. Mutabakat değerleri: 30 sn / ×2 / 5 dk / ±%20 / 15 dk / void retry 5 dk.
4. Manuel operasyonun yalnızca mutabakat tetiklemeyle sınırlı olması.
5. Kampanya sona erdikten sonra mevcut `ACTIVE` rezervasyonların TTL boyunca geçerli kalması; kampanya iptalinin MVP dışında olması.
