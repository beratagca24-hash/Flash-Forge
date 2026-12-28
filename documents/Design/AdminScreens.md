# FlashForge — Admin Ekranları

**Durum:** ACCEPTED (27.12.2026, proje sahibinin genel onayıyla)
**Son güncelleme:** 28.12.2026 (kampanya listesi ve özet endpoint'i; önceki: FE-006)
**Kurallar:** `DesignSystem.md` (§2.1 Admin bileşenleri, §4 durum kalıbı).

## 1. Bilgi mimarisi

| Adres | Ekran | Menüde | Veri |
|---|---|---|---|
| `/admin/dashboard` | Genel bakış | Genel bakış | `GET /admin/operations/summary` |
| `/admin/products` | Satıştaki ürünler | Ürünler | `GET /products` |
| `/admin/products/all` | Tüm ürünler | (Ürünler seçili) | `GET /admin/inventory` |
| `/admin/products/new` | Yeni ürün | (Ürünler seçili) | `POST /admin/products` |
| `/admin/products/:productId` | Ürünü düzenle | (Ürünler seçili) | `GET /products/{id}`, yoksa `GET /admin/inventory?productId=`; `PATCH /admin/products/{id}` |
| `/admin/campaigns` | Kampanyalar | Kampanyalar | `GET /admin/campaigns` |
| `/admin/campaigns/new` | Yeni kampanya | (Kampanyalar seçili) | `POST /admin/campaigns` |
| `/admin/campaigns/:campaignId` | Kampanya yönetimi | (Kampanyalar seçili) | `GET /admin/campaigns/{id}`, `GET /campaigns/{id}`; `PATCH`, `publish`, `end`, `PUT …/products/{id}` |
| `/admin/inventory` | Stok | Stok | `GET /admin/inventory`; `POST …/adjustments` |
| `/admin/reservations` | Rezervasyonlar | Rezervasyonlar | `GET /admin/reservations` |
| `/admin/orders` | Siparişler | Siparişler | `GET /admin/orders` |
| `/admin/payments` | Ödemeler | Ödemeler | `GET /admin/payments`; `POST …/{id}/reconcile` |
| `/admin/events` | Olaylar | Olaylar | `GET /admin/events`; `POST …/{eventId}/replay` |

**Ana akışlar:**

1. **İzleme:** Genel bakış → sayıya tıkla → filtrelenmiş liste → satır ayrıntısı → ilgili kayıt (aşağıdaki bağlantılar).
2. **Kampanya açma:** Yeni ürün → stok ekle → yeni kampanya → ürün ve fiyat ekle → yayınla.
3. **İşlenemeyen olay:** Genel bakış → İşlenemeyen olay → satır ayrıntısı → son hatayı oku → "Yeniden işle" (§8).
4. **Sonucu belirsiz ödeme:** Genel bakış → Gecikmiş veya Sonucu belirsiz ödeme → satır ayrıntısı → "Mutabakatı tetikle" (§8).

**Olay ve ödeme detay sayfası yoktur:** API tek olay veya ödeme döndürmez ve bu listeleri kendi kimlikleriyle filtrelemez. Bir detay adresi yenilendiğinde kaydı bulamazdı. Satır ayrıntısı, listenin verdiği bütün alanları gösterir; paylaşılabilir adres filtreli listedir.

**Kabuk:** Üst barda marka + "Yönetim" ve hesap. `md`'de 184 px, `lg`'den itibaren 224 px solda menü (ikon + ad), içerik en fazla 1200 px. 360'ta menü, üst barın altında yatay kayan tek satırdır; seçili bölüm görünür alana kayar, iki yanda devamı olduğunu kenardaki solma gösterir. Sayfanın kendisi yatay kaymaz. Sayfa değişince odak içeriğe geçer, sekme başlığı sayfanın adını taşır.

**Yetkisiz kullanıcı:** Yönetim menüsü yerine storefront görünümünde marka ve hesap menüsü; mesaj hesabın adını söyler ve başka hesapla girmek için çıkış yapılacağını yazar.

**Listeler arası bağlantılar** (satır ayrıntısında; hepsi filtreli liste adresidir):

| Kayıt | Gittiği yer |
|---|---|
| Stok | `reservations?productId=`, `events?aggregateId=`, ürünü düzenle |
| Rezervasyon | `orders?reservationId=`, `inventory?productId=`, kampanya, `reservations?customerId=`, `events?aggregateId=` |
| Sipariş | `payments?orderId=`, `orders?customerId=`, `events?aggregateId=` |
| Ödeme | `events?aggregateId=`, `payments?orderId=` |
| Olay | Sipariş ve ödeme olayı: `payments?orderId=`; rezervasyon olayı: `orders?reservationId=`; stok olayı: `inventory?productId=`; hepsi: aynı kaydın olayları |

API sipariş ve rezervasyon listesini kendi kimliğiyle filtrelemez; ödemeden siparişe ve siparişten rezervasyona bağlantı bu yüzden yoktur, kimlik metin olarak görünür.

## 2. Ortak liste ekranı

Beş kayıt listesi, kampanya listesi ve iki ürün görünümü aynı düzendedir.

**Göz sırası:** 1) kayıt sayısı ve durum rozetleri, 2) tutar / adet, 3) zaman ve bağlantılar.

- **Başlık:** h1, gerekiyorsa bir cümle ve tek birincil eylem (yalnızca ürün ve kampanyada): `md`'den itibaren sağda, altında her zaman başlığın altında.
- **Filtre paneli:** görünür etiketli alanlar ve "Filtrele". `xl` altında "Filtreler" butonuyla açılır (açık panel 768'de listeyi ilk ekranın dışına iter); buton etkin filtre sayısını söyler. Alanlar tek ızgaradadır (`md` 2, `xl` 3 sütun; kimlik alanı `md`–`lg` arasında tam satır), iki tarih yan yana kalır. Tek alanlı panel (ürün arama, stok) gizlenmez.
- **Görünüm sekmeleri (Ödemeler, Olaylar):** başlığın altında, hazır filtrelere giden bağlantılar: Ödemeler'de "Tümü", "Sonucu belirsiz", "Gecikmiş"; Olaylar'da "Tümü", "Yeniden denenecek", "İşlenemeyen". Seçili sekme `aria-current` taşır. Başka bir filtre etkinken hiçbiri seçili değildir.
- **Sonuç başlığı (h2):** "24 sipariş" + (filtre varsa) "Filtreleri temizle". `xl` altında yanında "Sıralama" seçimi vardır, çünkü orada her sıralanabilir sütun görünmez; `xl`'de sıralama yalnızca tablo başlıklarındadır. Seçim `md`'den itibaren her zaman sağdadır; seçeneklerin adı sütun başlığıyla aynıdır.
- **Tablo:** `md`'den itibaren tablo; `md` altında etiket–değer kartı; rozet kartın başlık satırında, ayrıntı butonu (44 px) sağ üsttedir. Tek satırlı kayıt `md`'den itibaren yaklaşık 50 px'tir. Tarih ve saat tek satırda kalır; tarih sütunu uzun bir addan önce yer alır. 360'ta tek bilgi satırı ve eylemi olan kayıt kısa karttır: etiket değerin üstünde, buton ikisinin yanındadır. 768'de menüden kalan 536 px'e yalnızca ana sütunlar sığar; ikincil sütunlar `xl`'de (1280 px) eklenir. Kayıt listelerinde bilgi kaybolmaz: "Ayrıntılar" ikincil sütunların değerlerini de gösterir. Ayrıntısı olmayan listelerde (kampanyalar, tüm ürünler) ikincil sütun dar ekranda görünmez.
- **Satır ayrıntısı:** satırın altında açılır: tam kimlikler, bütün zamanlar, hata metni, olay içeriği (JSON) ve ilgili kayıt bağlantıları. Olayda "Sonraki deneme" yalnızca `PENDING` ve `RETRY_SCHEDULED`, ödemede "Sonraki mutabakat" yalnızca `UNKNOWN` durumunda görünür: API, son planlanan zamanı sonra da saklar. Müdahale gerektirebilecek durum en üstte açıklanır, eylem yanındadır (§8).
- **Sayfalama:** sayfa başına 20.
- **Adres:** API'nin filtre adları, `sort`, `page` (1 tabanlı). Zaman filtresi adreste ISO anıdır, alanda kullanıcının saat dilimindedir. Bitiş hariçtir ve etiketinde yazar. Geçersiz değer yok sayılır ve alanda görünmez.

| Liste | Filtreler | Ana sütunlar | `xl`'de eklenen |
|---|---|---|---|
| Stok | Ürün kimliği | Ürün (ad, kod, durum), Kullanılabilir, "Stok düzelt" | Eldeki, Ayrılan, Güncellenme |
| Rezervasyonlar | Durum, müşteri, kampanya, ürün, oluşturulma aralığı | Rezervasyon, Durum, Adet × fiyat, Oluşturulma | Ürün, Geçerlilik sonu, Güncellenme |
| Siparişler | Durum, müşteri, rezervasyon, oluşturulma aralığı | Sipariş no, Durum, Tutar, Oluşturulma | Müşteri, Güncellenme |
| Ödemeler | Durum, sipariş, "Yalnızca gecikmiş", oluşturulma aralığı | Ödeme, Durum (+ "Gecikmiş"), Tutar, Oluşturulma | Mutabakat denemesi, Güncellenme |
| Olaylar | Durum, olay, kayıt türü, kayıt kimliği, oluşturulma aralığı | Olay (Türkçe ad + kod), Durum, Oluşturulma | Deneme, Sonraki deneme, Güncellenme |
| Kampanyalar | Durum | Kampanya (yakında olanda altında başlangıcı), Durum, Planlanan bitiş, "Yönet" | Başlangıç, Oluşturulma |
| Satıştaki ürünler | Arama (ad veya kod) | Ürün, Normal fiyat, "Düzenle" | — |
| Tüm ürünler | — | Ürün (ad, kod, durum), Kullanılabilir, "Düzenle" | Eldeki, Ayrılan, Stok güncellemesi |

**Durum rozetleri:**

| Kayıt | Durumlar |
|---|---|
| Rezervasyon | Aktif (info), Ödeme bekliyor (info), Onaylandı (success), Süresi doldu, Serbest bırakıldı (nötr) |
| Sipariş | Ödeme bekliyor (info), Onaylandı (success), Ödeme başarısız (danger) |
| Ödeme | İşleniyor (info), Sonuç belirsiz (warning), Başarılı (success), Başarısız (danger), İptal edildi (nötr); ayrıca "Gecikmiş" (warning) |
| Olay | Bekliyor, İşleniyor (info), İşlendi (success), Yeniden denenecek (warning), İşlenemedi (danger) |
| Ürün | Satışta (success), Satışta değil, Arşivlendi (nötr) |
| Kampanya | Taslak (nötr), Yakında (info), Aktif (success), Sona erdi (nötr) |

**Durumlar:** yükleniyor (sıralama alanı ve listenin gerçek satır yüksekliğiyle iskelet), kayıt yok (sonraki adıma bağlantı), filtreye uyan kayıt yok (Filtreleri temizle), sayfa sonrası, hata (kod + destek kodu + Yeniden dene), yoğunluk tekrarı, yeni sayfa veya sıralama yükleniyor (eski liste + durum satırı), alan hatası (kimlik veya tarih geçersiz).

## 3. Genel bakış (`/admin/dashboard`)

**Göz sırası:** 1) müdahale gerektirebilecek kayıtlar, 2) siparişler, 3) diğer sayılar.

- **İlgilenilmesi gerekenler:** Gecikmiş ödeme, Sonucu belirsiz ödeme, İşlenemeyen olay. Sıfırdan büyükse kartın kenarı, sayısı ve ikonlu açıklaması `warning` / `danger` renginde; sıfırsa sayı soluk, "Kayıt yok".
- **Siparişler:** Ödeme bekleyen, Onaylanan, Ödemesi başarısız.
- **Ödemeler, Olaylar:** durum başına bir satır (rozet + sayı); iki panel `lg`'den itibaren yan yana.
- **Rezervasyonlar ve katalog:** Aktif rezervasyon, Ödeme bekleyen rezervasyon, Aktif kampanya, Satıştaki ürün.
- Her kart ve satır, sayının geldiği filtrelenmiş listeye giden tek bağlantıdır. Bütün sayılar tek istekten ve aynı andan gelir (`ApiSpecification.md` §5.6). Prometheus, Grafana ve actuator'a bağlantı yoktur. Eğilim, yüzde ve grafik yoktur: API vermez.

| 360 | 768 | 1280 |
|---|---|---|
| Tek sütun; ad solda, sayı sağda | 360 gibi: 3 sütuna uzun adlar sığmaz | 3 sütun, son grup 4 sütun (`lg`'den itibaren); ad üstte, sayı altta |

## 4. Ürünler

- **Görünümler:** "Satıştaki ürünler" ve "Tüm ürünler" iki bağlantılı sekmedir. Tüm ürünler görünümü stok listesinden gelir; fiyat içermez ve ada göre aranamaz, ekranda yazar.
- **Yeni ürün:** Ürün kodu, ad, açıklama (isteğe bağlı), fiyat, para birimi (`TRY`). Kod ve para biriminin sonradan değişmeyeceği yazar. Sonuç: "Ürün oluşturuldu" paneli; "Stok ekle", "Ürünü düzenle", "Yeni ürün ekle".
- **Ürünü düzenle:** Kod ve para birimi salt okunur. Yalnızca değişen alanlar gönderilir. Satışta olmayan ürünün fiyatını ve açıklamasını API vermez: alanlar boş gelir, "Kayıtlı fiyat gösterilemiyor. Boş bırakırsanız değişmez." yazar. Kaydedince yanıttaki değerler görünür.
- **Fiyat girişi:** `1.299,90`, `1299,90` veya `1299`. Noktayla kuruş (`1299.90`) kabul edilmez: `1.299` ile karışır.

## 5. Kampanyalar

- **Liste:** ortak liste ekranı (§2); taslak, yaklaşan, aktif ve bitmiş bütün kampanyalar, en yeni oluşturulan üstte. Durum filtresi `effectiveStatus`'tur. Her satırda "Yönet". Kampanya yoksa "Kampanya oluştur". Listeden açılan taslak, taslak biçiminde iskeletle yüklenir (form ve ürün mesajı).
- **Yeni kampanya:** ad, başlangıç, bitiş (cihazın saat diliminde; dilimin adı yazar). Sonuç: "Taslak oluşturuldu" paneli; "Kampanyaya ürün ekle".
- **Kampanya yönetimi:** başlıkta ad ve eylemler: "Yayınla" (taslak; sayfanın tek birincil butonu), "Kampanyayı bitir" (taslak, yakında, aktif). Altında bilgi paneli: durum ve kimlik, yayından sonra tarihler de. Taslakta tarihler yalnızca ad ve tarih formundadır.
- **Yayınlama:** Formda kaydedilmemiş değişiklik varsa dialog açılmaz. Sayfada "Kampanya yayınlanmadı: kaydedilmemiş değişiklikler var…" ve "Değişiklikleri geri al" görünür, odak mesaja geçer. Yoksa dialog kesinleşecek ad, başlangıç ve bitişi gösterir.
- **Kampanya ürünleri:** taslakta yalnızca bu ziyarette kaydedilenler listelenir ve bunu ekran söyler; yayındaki kampanyada `GET /campaigns/{id}` teklifleri (yalnızca satıştaki ürünler). "Ürün ekle" ve "Değiştir" aynı dialogu açar: ürün seçimi (ad, kod veya kimlikle arama), kampanya fiyatı, müşteri başına en fazla adet (isteğe bağlı).

## 6. Stok düzeltme (dialog)

- Ürün adı, kodu ve eldeki / ayrılan / kullanılabilir adetler; "Stok ekle" veya "Stok düş"; adet; gerekçe (en fazla 500 karakter). Adet yazılınca yeni eldeki adet gösterilir (sıfırın altına inmiyorsa).
- **Çakışma (`INVENTORY_ADJUSTMENT_CONFLICT`):** adet alanında neden yazar, dialog açık kalır ve arkadaki sayılar yenilenir.
- **Sürerken:** buton "Kaydediliyor…"; tekrar sırasında "Sistem şu anda yoğun, yeniden deneniyor…". Dialog kapanmaz, ikinci istek gitmez.
- **Sonuç belirsiz:** "Düzeltmenin uygulanıp uygulanmadığı bilinmiyor. Yeniden denemek güvenlidir: stok yalnızca bir kez değişir." Alanlar kilitlenir (seçilen işlem okunur kalır), buton "Yeniden dene" olur (aynı `Idempotency-Key`).
- **Başarılı:** dialog kapanır, listenin üstünde sonuç yazar ve odak oraya geçer.

## 7. Formlarda ortak davranış

| Durum | Görünen |
|---|---|
| Alan hatası | Üstte, beyaz zeminli ve `danger` çerçeveli kutuda özet ("Kaydedilmedi. İşaretli alanları düzeltin."), alanda neden; odak ilk hatalı alanda |
| API reddi | Koda göre Türkçe mesaj, ilgili alanda veya özette; "Hata kodu" ve "Destek kodu" |
| Sonuç belirsiz | Ne olduğu bilinmediği ve yeniden göndermenin etkisi yazar |
| Sürüyor | Buton "…yor", ikinci gönderim yok |
| Değişiklik yok | "Değişiklik yok." İstek gitmez |
| Başarılı | Yeşil ikonlu satır; odak oradadır |

Girilen veri hiçbir hatada silinmez. "Yayınla" ve "Kampanyayı bitir" geri alınamaz, bu yüzden onay dialogu açar; odak "Vazgeç"tedir, Esc kapatır, kapanınca odak tetikleyiciye döner.

## 8. Olay ve ödeme operasyonları

**Yer:** Eylem yalnızca satır ayrıntısındadır, durumun açıklamasının yanında. Yönetici önce hatayı ve denemeleri okumalıdır; 768'de tabloda da eylem için yer yoktur.

| Durum | Açıklama | Eylem |
|---|---|---|
| Olay `RETRY_SCHEDULED` | Son deneme hata verdi; sistem kendiliğinden yeniden dener (en erken zamanı yazar), bir şey yapmak gerekmez | — |
| Olay `DEAD_LETTER` | Sistem artık denemez; önce son hatanın nedeni giderilir | "Yeniden işle" |
| Ödeme `UNKNOWN` | Kesin yanıt yok, ürün ayrılmış kalır; sistem kendisi yeniden sorar (en erken zamanı yazar) | "Mutabakatı tetikle", "Listeyi yenile" |
| Ödeme `UNKNOWN`, süresi geçmiş | Sistem ödemeyi iptal etmeyi dener; kayıt burada kalıyorsa elle tetiklenir | "Mutabakatı tetikle", "Listeyi yenile" |

**Onay dialogu:** Kaydı, ne olacağını ve sonucun etkisini söyler. Çift tıklama tek istek gönderir. İstek sürerken kapanmaz; art arda Esc ile tarayıcı kapatırsa yeniden açılır.

| | Olayı yeniden işleme | Mutabakat |
|---|---|---|
| Başlık | "Olay yeniden işlensin mi?" | "Mutabakat tetiklensin mi?"; süresi geçmişse "Ödemenin iptali istensin mi?" ve kırmızı "İptal iste" |
| Açıklama | Kuyruğa alınır, deneme sayısı sıfırlanır, etkisi iki kez uygulanmaz; hatanın nedeni sürüyorsa yine işlenemez | Süresi içinde: sonuç sorulur. Süresi geçince: sağlayıcıdan iptal istenir, iptal geri alınamaz. İkisinde de siparişe ve stoka etkisi |
| Sürerken | "Kuyruğa alınıyor…" | "Sorgulanıyor…" (iptalde "İptal isteniyor…") ve "Sağlayıcının yanıtı bekleniyor…" (istemci 20 sn bekler; sağlayıcıya iki çağrı 6 sn'yi bulabilir) |
| Başarılı | "… kuyruğa alındı. Durumu "Bekliyor" oldu"; "Listeyi yenile", "Kaydın olaylarını göster" | `SUCCEEDED` (success), `FAILED` ve `VOIDED` (info), `STILL_UNKNOWN` (warning; sistemin yeniden soracağı zaman); "Ödemeyi göster". İkisi de kaydın kısa kimliğini yazar ve yeni bir pencere açılınca kalkar, böylece sonraki işlemin sonucu sanılmaz |
| Reddedildi | `EVENT_NOT_REPLAYABLE`, `EVENT_NOT_FOUND` | `PAYMENT_NOT_RECONCILABLE`, `RECONCILIATION_IN_PROGRESS`, `PAYMENT_NOT_FOUND` |
| Sonuç belirsiz | Kuyruğa alınıp alınmadığı bilinmez; önce durumuna bakılır | Tamamlanıp tamamlanmadığı bilinmez; hâlâ "Sonuç belirsiz" ise yeniden tetiklemek güvenlidir |

- İki istek de `Idempotency-Key` taşımaz ve kendiliğinden tekrarlanmaz. Her hatadan sonra arkadaki liste yenilenir ve dialogda kaydın kendisi, hata ve "Kapat" kalır; başlık "İşlem yapılmadı" veya "Sonuç bilinmiyor" olur, eylemin açıklaması kalkar: eylemin hâlâ anlamlı olup olmadığını güncel durum söyler.
- Başarıdan sonra liste ve genel bakış sayıları yenilenir, odak sonuç satırına geçer. Kayıt "Sonucu belirsiz" gibi bir görünümden çıkmış olabilir; sonuç satırındaki bağlantı onu bulur.

## 9. Ekran görüntüsü kataloğu

`npm run visual:capture` her satırı 360, 768 ve 1280 px'te `frontend/screenshots/admin/<ekran>--<durum>--<genişlik>.png` olarak kaydeder (`frontend/e2e/visual/admin.spec.ts`).

| Ekran | Durumlar |
|---|---|
| `dashboard` | `numbers`, `focus`, `loading`, `busy`, `error` |
| `shell` | `menu-focus`, `not-found`, `no-permission` |
| `products` | `on-sale`, `search`, `no-match`, `next-page`, `all`, `loading`, `busy`, `error`, `empty` |
| `product-new` | `form`, `invalid`, `sku-taken`, `created` |
| `product-edit` | `on-sale`, `off-sale`, `price-refused`, `outcome-unknown`, `saved`, `not-found`, `invalid`, `loading`, `error` |
| `campaigns` | `list`, `drafts`, `no-match`, `loading`, `busy`, `error`, `empty` |
| `campaign-new` | `form`, `invalid`, `created` |
| `campaign` | `draft`, `draft-saved`, `offer-search`, `offer-invalid`, `offer-saved`, `publish-dialog`, `publish-unsaved`, `publish-refused`, `scheduled`, `active`, `offer-change`, `end-dialog`, `ended`, `no-products`, `not-found`, `loading`, `draft-loading`, `error` |
| `inventory` | `list`, `details`, `adjusted`, `no-match`, `loading`, `busy`, `error`, `empty` |
| `stock-dialog` | `open`, `invalid`, `conflict`, `repeating`, `outcome-unknown` |
| `reservations`, `orders`, `payments`, `events` | `list`, `filtered`, `details`, `no-match`, `loading`, `busy`, `error`, `empty` |
| `orders` (ek) | `filter-invalid`, `past-end` |

Olay ve ödeme operasyonları `frontend/screenshots/operations/` altındadır (`frontend/e2e/visual/operations.spec.ts`):

| Ekran | Durumlar |
|---|---|
| `dashboard` | `numbers`, `focus`, `loading` |
| `events` | `view-dead`, `retry-scheduled`, `dead-letter` |
| `replay` | `dialog`, `pending`, `refused`, `outcome-unknown`, `done` |
| `payments` | `view-unknown`, `view-overdue`, `unknown`, `overdue` |
| `reconcile` | `dialog`, `dialog-overdue`, `pending`, `in-progress`, `outcome-unknown`, `server-error`, `still-unknown`, `succeeded`, `failed`, `voided` |

Kayıtlar API üzerinden gerçek işlemlerle oluşturulur: demo müşterinin rezervasyon ve siparişleri, simülatörün `SUCCEED`, `FAIL` ve `HOLD` senaryolarıyla sonuçlanan ödemeleri (sonunda `SUCCEED`'e döner). Tarayıcı yalnızca şunları taklit eder: `loading`, `next-page` (istek bekletilir), `busy`, `error`, `repeating`, `empty` ve `outcome-unknown`. Dialog görüntüleri yalnızca ekranı, diğerleri bütün sayfayı kapsar.

Operasyon görüntülerinde yanıtlar backend'indir; yalnızca `loading`, `pending`, `outcome-unknown` ve `server-error` taklittir. İzole yığının kendiliğinden veya kısa sürede gelmediği durumlar veritabanında hazırlanır (`operationsData.ts`): geciken ödemenin zamanları 40 dakika geri alınır; `HOLD` ödemesinin sağlayıcı sonucu simülatörün tablosuna yazılır; `in-progress` için kayda kısa süreli kilit konur. Hatalı olaylar gerçek dispatcher hatasıdır: gerekli tablo kilitliyken iki olay, son denemelerine yakın bir sayıyla yeniden kuyruğa konur. `replay` görüntüleri arasında olay eski hatalı durumuna döndürülür.
