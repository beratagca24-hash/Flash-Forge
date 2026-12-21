# ADR-009 — Durum Kararlarında Zaman Kaynağı: PostgreSQL Sunucu Saati

- **Durum:** Accepted (21.12.2026 — kullanıcı onayı, PL-004)
- **Tarih:** 21.12.2026
- **İlgili:** ADR-006, ADR-010

## Bağlam

Denetim (F-01) şu sorunu buldu: Sipariş oluşturma, uygulamanın `Clock` nesnesinden okunan `:now` değerini UPDATE'ten önce alıyordu. Bu değer, sonraki beklemeler sırasında eskiyebilir: Hikari bağlantı beklemesi, satır kilidi beklemesi veya GC duraklaması. Sonuç olarak süresi geçmiş bir rezervasyon `PAYMENT_PENDING` durumuna geçebilir.

Bu bir overselling sebebi değildir, çünkü stok hâlâ ayrılmış durumdadır. Ancak TTL iş kuralı belirsiz bir süre kadar esner.

PostgreSQL'in zaman fonksiyonları farklı anları döndürür:

| Fonksiyon | Döndürdüğü an | Bu tasarımdaki risk |
|---|---|---|
| `now()` / `CURRENT_TIMESTAMP` / `transaction_timestamp()` | Transaction'ın başladığı an | Kilit beklemesinden önceki zamana aittir; eskiyebilir |
| `statement_timestamp()` | Mevcut SQL ifadesinin başladığı an | İfade bir kilitte beklerse eskiyebilir |
| `clock_timestamp()` | Çağrıldığı gerçek an (volatile) | Güncel değeri verir, ancak volatile olduğu için index koşulunda kullanılamaz |

Ayrıca: WHERE içinde kullanılan `clock_timestamp()` tek başına yeterli değildir. PostgreSQL, WHERE koşulunu kilidi beklemeden önce değerlendirir. Bekleme sonrasında koşulu yeniden değerlendirmesi (EPQ) yalnızca kilidi tutan transaction satırı değiştirdiyse olur. Satırı yalnızca kilitleyip değiştirmeyen bir transaction'dan sonra koşul yeniden değerlendirilmez.

## Karar

1. **Tek zaman kaynağı:** Durum kararlarını etkileyen tüm zaman karşılaştırmaları ve kalıcı olarak yazılan zaman damgaları **PostgreSQL sunucu saatini** kullanır. Bunlar şunlardır:
   - `expires_at`
   - `reconcile_deadline_at`, `next_reconcile_at`
   - `locked_until`
   - idempotency `expires_at`
   - stale PENDING eşiği
   - `created_at`, `updated_at`

   Uygulamanın `Clock` nesnesi bu kararlarda kullanılmaz. Yalnızca log, metrik ve saf hesaplamalar (ör. backoff gecikmesinin süresi) için kullanılır.
2. **Önce kilit, sonra karar:** Bir satırın durumuna zamana bağlı karar veren işlemler sırayla:
   - (a) satırı `SELECT ... FOR UPDATE` ile kilitler;
   - (b) kilit alındıktan sonra ayrı bir ifadede `clock_timestamp()` ile karşılaştırma yapar.

   Kilit zaten bu transaction'da olduğu için ikinci ifade beklemez; zaman değeri güncel kalır. Uygulandığı yer: T2.
3. **Tarama ve claim sorguları `statement_timestamp()` kullanır.** Bunlar `FOR UPDATE SKIP LOCKED` ile çalışan expiry taraması, mutabakat claim'i, outbox claim'i ve cleanup sorgularıdır.
   - Bu sorgular kilit beklemez; dolayısıyla değer en fazla ifadenin süresi kadar eskir.
   - Eskime yalnızca işlemi biraz geciktirir; bu güvenli (muhafazakâr) yöndedir.
   - Volatile olmayan bu fonksiyon index koşulunda kullanılabilir.
   - Taramadan sonra verilen asıl karar kilitli satırda durum kapısıyla yapılır.
4. **Yazılan zamanlar `clock_timestamp()` ile üretilir:** `expires_at = clock_timestamp() + ttl`, `locked_until = clock_timestamp() + lease` vb.
5. **`now()` kullanılmaz.** Bu yasak ProjectRules'a eklenir.
6. **Test yaklaşımı:**
   - Zaman dondurulmaz. Testler zaman alanlarını DB saatine göre göreli kurar, ör. `expires_at = clock_timestamp() - interval '1 second'`.
   - Sınır testlerinde DB saati Awaitility ile beklenir.
   - Backoff ve jitter hesabı, rastgelelik kaynağı enjekte edilen saf bir fonksiyondur ve unit test ile doğrulanır.

## Alternatifler

| Alternatif | Değerlendirme |
|---|---|
| Önce `Clock`, sonra SQL (eski) | Değer kilit ve bağlantı beklemesi kadar eskiyebilir; reddedildi |
| Önce kilit, sonra uygulama `Clock`'u | Doğru sırada karar verir, ancak instance'lar arasında saat farkı kalır (NTP ile ms düzeyinde). Sahte saatle test etmek kolaydır. **Geçerli bir alternatiftir**, tek saat kaynağı tercih edildiği için seçilmedi |
| WHERE içinde yalnızca `clock_timestamp()` | Kilit tutan transaction satırı değiştirmezse koşul yeniden değerlendirilmez; reddedildi |
| Her yerde `clock_timestamp()` | Tarama sorgularında index kullanılamaz; reddedildi |

## Sonuçlar

- T2'de, sipariş başına fazladan bir SQL çağrısı yapılır (`SELECT ... FOR UPDATE`).
- Uygulama sunucuları ile veritabanı arasındaki saat farkı, durum kararlarını etkilemez.
- TestingStrategy'deki "expiry testlerinde `Clock`" kuralı kaldırılır. Yerine kilit beklemesini kapsayan deterministik test gelir (`TestingStrategy.md` §3.4).
- `clock_timestamp()`'ın volatile olduğu için index koşulunda kullanılamaması DB-011'de `EXPLAIN` ile doğrulanır.

## Onaylanan noktalar (21.12.2026)

1. Tek zaman kaynağı olarak PostgreSQL sunucu saati.
2. Fonksiyon kullanım kuralı (`clock_timestamp()` / `statement_timestamp()` ayrımı).
