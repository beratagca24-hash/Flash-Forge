# ADR-008 — Ödeme Simülatörünün Atomik Durum Makinesi

- **Durum:** Accepted (21.12.2026 — kullanıcı onayı, PL-004)
- **Tarih:** 21.12.2026; revizyon 21.12.2026 (§5a: aynı ID ile tekrarlanan `authorize` garantileri ve `authorize_calls` gözlem sayacı)
- **İlgili:** ADR-006, ADR-010

## Bağlam

ADR-006'nın "stok kesin sonuç olmadan serbest bırakılmaz" garantisi, simülatörün her ödeme denemesi için doğrusallaştırılmış (linearizable) cevap vermesine dayanır. Denetim (F-03) şu boşlukları buldu:

- `void` çağrısı ile `authorize` çağrısının yarışması tanımlı değildi.
- Simülatörde kayıt yokken (`NOT_FOUND`) gelen void'in ne yapacağı tanımlı değildi.
- `FAILED` durumundaki bir ödemeye gelen void'in cevabı tanımlı değildi.
- Tekrarlanan void'in hangi sonucu döndüreceği tanımlı değildi.

Basit bir "önce kontrol et, sonra yaz" uygulaması, müşteriden ödeme alınmışken stoğun serbest kalmasına yol açabilir.

## Karar

1. **Ayrı bileşen:**
   - Simülatör, ayrı bir paket (`paymentsimulator`) ve kendi PostgreSQL şeması (`payment_simulator`) olarak MVP'de aynı uygulamanın içinde çalışır.
   - ADR-002'nin domain modüllerinden biri değildir; harici bir ödeme sağlayıcısının test yerine geçen karşılığıdır (test double).
   - FlashForge çekirdeği simülatöre yalnızca `PaymentGateway` arayüzüyle erişir.
   - Simülatör kendi küçük bağlantı havuzunu kullanır ve çekirdeğin transaction'larına **asla** katılmaz.
2. **Durumlar:** `PENDING`, `SUCCEEDED`, `FAILED`, `VOIDED`.
   - `NOT_FOUND` kaydedilmiş bir durum değildir; yalnızca bir sorgu sonucudur.
   - Her `paymentAttemptId` tek bir satırdır (`payment_attempt_id` birincil anahtar).
3. **Atomiklik:** Her işlem, o satır üzerinde tek bir atomik SQL ifadesidir: `INSERT ... ON CONFLICT` veya `UPDATE ... WHERE status = ...`. Aynı deneme üzerinde yarışan işlemleri satır kilidi sıraya koyar ve tam olarak biri kazanır.
4. **Geçiş matrisi** (yetkili kaynak `Architecture.md` §6.7):

   | Mevcut durum | `authorize` | `query` | `void` |
   |---|---|---|---|
   | `NOT_FOUND` | Senaryoya göre kayıt oluşur (`SUCCEEDED`, `FAILED` veya `PENDING`) ve o durum döner | `NOT_FOUND` | `VOIDED` tombstone oluşur → `VOIDED` |
   | `PENDING` | `PENDING` (değişmez) | `PENDING` | → `VOIDED` |
   | `SUCCEEDED` | `SUCCEEDED` | `SUCCEEDED` | `ALREADY_SUCCEEDED` (değişmez) |
   | `FAILED` | `FAILED` (aynı `failure_code`) | `FAILED` | `ALREADY_FAILED` (değişmez) |
   | `VOIDED` | `VOIDED` (reddedilir, değişmez) | `VOIDED` | `VOIDED` (idempotent) |

5. **Tekrar eden çağrılar aynı sonucu verir.**
   - Aynı `authorize` çağrısı her zaman ilk kararı döndürür.
   - Tutar veya para birimi farklı olan bir `authorize`, `INVALID_REQUEST` ile reddedilir ve durum değişmez.
   - `void` cevabı kaybolursa void tekrar gönderilir; aynı sonuç döner.
5a. **Aynı ID ile tekrarlanan `authorize` çift ödeme üretmez (revizyon 21.12.2026).** FlashForge aynı attempt için `authorize`'ı üç yoldan tekrar gönderebilir: outbox yeniden teslimi, eski ve yeni lease sahibinin çakışması ve deadline öncesi `NOT_FOUND` sonrası mutabakat (ADR-006 §6a). Simülatörün bu durumlar için garantileri:
   - `payment_attempt_id` birincil anahtardır; `authorize` tek bir ifadedir: `INSERT ... ON CONFLICT (payment_attempt_id) DO UPDATE SET authorize_calls = simulated_payments.authorize_calls + 1 RETURNING *`. Çakışma kolu yalnızca sayacı artırır; durum, tutar, para birimi ve `failure_code` alanlarına dokunmaz. Eşzamanlı N istek → tek satır, tek karar; diğer N−1 istek satır kilidini bekler ve aynı kararı okur.
   - Senaryo seçimi yalnızca satırı oluşturan istekte yapılır. Sonraki istekler senaryoyu yeniden değerlendirmez (ör. `FAIL` sonrası `SUCCEED` senaryosu atanması kayıtlı sonucu değiştirmez).
   - Satırı oluşturan istekle aynı tutar ve para birimini taşımayan istek `INVALID_REQUEST` alır.
   - `VOIDED` tombstone'u varsa her `authorize` `VOIDED` alır.
   - Simülatör, test doğrulaması için ID başına alınan `authorize` isteği sayısını tutar (`simulated_payments.authorize_calls`). Bu sayaç yalnızca gözlem içindir, karar mantığında kullanılmaz.
6. **VOIDED ve FAILED aynı şey değildir.**
   - `FAILED`: simülatör yetkilendirmeyi reddetti.
   - `VOIDED`: FlashForge yetkilendirmeyi iptal etti.
   - `SUCCEEDED` olan bir ödeme void ile geri alınamaz. Refund MVP dışındadır.
7. **Deterministik senaryolar:**
   - Sonuç, deneme bazında kaydedilmiş senaryodan veya varsayılan konfigürasyondan gelir: `SUCCEED`, `FAIL(code)`, `HOLD`.
   - `HOLD` senaryosunda kayıt `PENDING` kalır. Test, sonucu `resolve(id, outcome)` ile belirler: `UPDATE ... WHERE status = 'PENDING'`; kayıt VOIDED ise işlem etkisizdir.
   - Yük testlerinde sabit seed'li bir oranla senaryo atanabilir.
8. **Ağ hataları simülatörün durumu değildir.** Bunları `PaymentGateway` önündeki bir chaos decorator üretir:
   - `DROP_REQUEST`: İstek simülatöre hiç ulaşmaz (bağlantı reddedildi).
   - `DELAY_REQUEST`: İstek simülatöre geç ulaşır. Geç gelen `authorize` testi bu yolla yapılır.
   - `DROP_RESPONSE`: Simülatör işlemi commit eder ama cevap kaybolur ve istemcide timeout oluşur.
9. **İstemci timeout'u:** Varsayılan 3 saniye. Gateway çağrısı ayrı bir executor üzerinde çalışır ve timeout'ta beklemeyi bırakır; simülatör işlemi arka planda tamamlanabilir. Bu, gerçek bir "cevap kayboldu" durumunun karşılığıdır.

## Alternatifler

| Alternatif | Neden seçilmedi |
|---|---|
| Bellek içi `Map` ile simülatör | Uygulama yeniden başlayınca tombstone kaybolur; çok instance'ta tutarsız olur |
| Ayrı bir container / servis | Daha gerçekçi, ancak MVP için ek işletim yükü. Arayüz bu geçişe izin verir (ileri aşama) |
| `NOT_FOUND` void'inde kayıt oluşturmamak | Ağda gecikmiş bir `authorize` sonradan başarılı olabilir; para alınır, stok serbest kalır |
| Void ile başarılı ödemeyi geri almak (refund) | Refund ayrı bir kavramdır ve MVP kapsamı dışındadır |

## Sonuçlar

- Çekirdek, simülatör cevaplarını `Architecture.md` §6.7'deki eşleme tablosuna göre T4/T5/T6/T7/R1'e çevirir.
- PAY-001: simülatör şeması, durum matrisi testleri, `authorize`–`void` yarış testi ve chaos decorator.
- DB-013: simülatör şemasının migration'ı.

## Onaylanan noktalar (21.12.2026)

1. Simülatörün in-process çalışması, ama ayrı şema ve ayrı bağlantı havuzu kullanması.
2. Durum seti ve matris.
3. 3 saniyelik istemci timeout'u.
