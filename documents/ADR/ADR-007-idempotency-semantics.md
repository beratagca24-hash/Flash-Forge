# ADR-007 — Idempotency Kaydının Semantiği

- **Durum:** Accepted (21.12.2026 — kullanıcı onayı, PL-004)
- **Tarih:** 21.12.2026 (ilk taslak); 21.12.2026 (F-09, F-10, F-16 sonrası revizyon)
- **İlgili:** ADR-011 (izolasyon ve rollback), ADR-012 (principal)

## Bağlam

Kritik komutlar `Idempotency-Key` header'ı taşır: `POST /reservations`, `POST /orders` ve `POST /admin/inventory/{productId}/adjustments`. Denetimde üç sorun bulundu:

- **F-09:** Kayıt transaction'ın ilk yazma işlemiyle oluşturuluyor, ama yanıt alanları NOT NULL olarak tanımlanmıştı. Yanıt o anda henüz bilinmediği için bu ikisi birbiriyle çelişiyordu.
- **F-10:** Tasarım READ COMMITTED davranışına dayanıyordu ama bu bağımlılık belgelenmemişti.
- **F-16:** Anahtar kapsamı kullanıcıya (principal) göre ayrışmıyordu.

## Karar

1. **Kapsam:** Unique kısıt `(scope, principal_id, idempotency_key)` üzerindedir. Idempotency gerektiren tüm endpoint'ler kimlik doğrulaması ister (ADR-012), bu yüzden `principal_id` alanı NOT NULL'dur.
2. **Kaydı önce sahiplenme (claim-first):**
   - Kayıt, iş transaction'ının ilk yazma işlemidir: `INSERT ... ON CONFLICT (scope, principal_id, idempotency_key) DO NOTHING`.
   - Bu sayede aynı anahtarla gelen eşzamanlı istekler stoğa dokunmadan önce sıraya girer.
3. **Yanıt alanları INSERT anında NULL olabilir, commit anında dolu olmak zorundadır:**
   - `response_status` ve `response_body` kolonları nullable'dır.
   - **Uygulama kuralı:** Idempotent komutlar yalnızca ortak `IdempotentCommandExecutor` şablonu üzerinden çalışır. Bu şablon şu adımları tek bir transaction'da yapar: claim → iş mantığı → `complete(status, body)` → commit. Use case'ler `complete` çağrısını kendileri yapmaz.
   - **Veritabanı güvencesi:** `DEFERRABLE INITIALLY DEFERRED` bir constraint trigger, commit anında satırın güncel hâlini birincil anahtarla okur. Yanıt alanlarından biri NULL ise commit reddedilir (`DatabaseDesign.md` §3.10).
4. **Yalnızca başarılı sonuç saklanır:**
   - İş hatası (`INSUFFICIENT_STOCK` vb.), validation hatası veya beklenmeyen hata transaction'ı geri alır; idempotency kaydı da geri alınır.
   - Aynı anahtarla gelen tekrar istek **yeniden çalıştırılır**. Garanti, "bir anahtar en fazla bir iş etkisi üretir" şeklindedir.
5. **Eşzamanlı aynı anahtar (READ COMMITTED gerekir, ADR-011):**
   - İkinci istek `ON CONFLICT` üzerinde, ilk transaction'ın sonucunu bekler.
   - İlk transaction commit ettiyse `0` satır döner. Ardından yapılan SELECT yeni bir snapshot aldığı için commit edilmiş kaydı görür:
     - `request_hash` aynıysa saklanan yanıt replay edilir;
     - farklıysa `409 IDEMPOTENCY_KEY_REUSED` döner.
   - İlk transaction rollback ettiyse ikinci isteğin INSERT'i başarılı olur ve istek normal işlenir.
6. **Anahtar formatı:**
   - 1–255 karakter, `^[A-Za-z0-9_-]+$`. UUID önerilir.
   - Header yoksa `400 IDEMPOTENCY_KEY_MISSING`, format geçersizse `400 IDEMPOTENCY_KEY_INVALID` döner.
7. **Replay:**
   - Saklanan HTTP status ve body aynen döner; `Idempotent-Replayed: true` header'ı eklenir.
   - `Location` header'ı saklanmaz; body'deki kimlikten yeniden üretilir.
8. **Saklama süresi:**
   - Kayıt en az 24 saat saklanır (`expires_at = created_at + 24h`).
   - Bir cleanup worker süresi dolmuş kayıtları 1000'lik gruplar hâlinde siler.
   - Kayıt veritabanında durduğu sürece replay edilir; `expires_at` geçmiş olsa bile. Cleanup "en iyi çaba" ile çalışır ve doğruluk ona bağlı değildir.

## Alternatifler

| Alternatif | Neden seçilmedi |
|---|---|
| Hata yanıtlarını da saklamak | Geçici bir hata anahtarı kalıcı olarak "zehirler"; hata iş etkisi üretmediği için yeniden çalıştırmak güvenlidir |
| Ayrı bir transaction'da `IN_PROGRESS` claim | Çöken istekler takılı kayıt bırakır; lease ve temizlik gerektirir |
| Yanıt alanlarını NOT NULL tutup sona INSERT yapmak | Eşzamanlı aynı anahtar istekleri stoğa dokunduktan sonra çakışır; ikisi de stok kilidini bekler |
| Commit kuralını yalnızca uygulamada tutmak | Kabul edilebilir, ancak DB seviyesinde kanıt yoktur. Trigger bu güvenceyi ekler |
| Kapsamı `(scope, key)` tutmak | Farklı kullanıcıların anahtarları çakışabilir; birinin yanıtı diğerine replay edilebilir |

## Sonuçlar

- `idempotency_records` tablosunda `state` kolonu ve `IN_PROGRESS` durumu yoktur.
- Siparişlerde 24 saatten sonra tekrar sipariş oluşmasını durum makinesi engeller; rezervasyon artık `ACTIVE` değildir.
- Rezervasyonlarda 24 saatten sonra aynı anahtarla gelen istek yeni bir rezervasyon oluşturabilir. Bu bilinen bir sınırdır; süre, gerçekçi istemci retry süresinin çok üstündedir.
- Kodlama aşamasında doğrulanacak teknik nokta: Deferred constraint trigger'ın, satırın commit anındaki güncel hâlini PK ile okuması DB-008'de integration testiyle doğrulanır.

## Onaylanan noktalar (21.12.2026)

1. `(scope, principal_id, idempotency_key)` kapsamı.
2. Nullable yanıt alanları + deferred constraint trigger.
3. 24 saatlik saklama süresi.
4. Anahtar formatı ve uzunluğu.
5. Admin stok düzeltmesinde `Idempotency-Key` zorunluluğu.
