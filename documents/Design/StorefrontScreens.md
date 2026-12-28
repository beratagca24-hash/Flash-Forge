# FlashForge — Storefront Ekranları

**Durum:** ACCEPTED (27.12.2026, proje sahibinin genel onayıyla)
**Son güncelleme:** 28.12.2026 (Siparişlerim, §11; önceki: FE-004)
**Kurallar:** `DesignSystem.md`.

## 1. Bilgi mimarisi

| Adres | Ekran | Menüde | Veri |
|---|---|---|---|
| `/` | Aktif kampanyalar | Kampanyalar | `GET /campaigns/active` |
| `/campaigns/:campaignId` | Kampanya detayı | (Kampanyalar seçili) | `GET /campaigns/{id}` |
| `/products` | Ürünler | Ürünler | `GET /products` |
| `/products/:productId` | Ürün detayı | (Ürünler seçili) | `GET /products/{id}` |
| `/reservations/:reservationId` | Rezervasyon (giriş gerekir) | — | `GET /reservations/{id}`, ürün adı için `GET /products/{id}`; `POST /orders` |
| `/orders` | Siparişlerim (giriş gerekir) | Siparişlerim | `GET /orders` |
| `/orders/:orderId` | Sipariş ve ödeme durumu (giriş gerekir) | (Siparişlerim seçili) | `GET /orders/{id}`, `GET /products/{id}` |

**Ana akış:** Ana sayfa → kampanya → adet → rezervasyon → siparişi onayla → sipariş ve ödeme durumu. **Yan akış:** Ürünler → arama/sıralama → ürün detayı.

**Kabuk:** Üst barda marka, üç menü öğesi ("Siparişlerim" oturum yokken de görünür ve girişe götürür), hesap (Giriş yap / ad + Çıkış yap). 768 ve 1280'de tek satır; 360'ta marka ile hesap birinci, menü ikinci satırda; klavye sırası her genişlikte görünen sıradır. Kullanıcı adı 360'ta yalnızca ekran okuyucuya verilir, 768'de 112 px'ten uzunsa kısalır. Sayfa içi gezinmede yeni sayfa en üstten görünür; odak içeriğe geçer ama sayfayı kaydırmaz. Oturum bilgisi alınamazsa hesabın yerinde uyarı ikonlu "Oturumu yenile" butonu durur (1280'de yanında "Oturum bilgisi alınamadı."); üst bar yükselmez. Alt bilgide marka, tek cümle açıklama ve aynı üç bağlantı.

**Giriş:** Oturum kontrol edilirken giriş kartı iskeletle görünür, form aynı yerde açılır. Yönetim alanı kontrol sırasında içeriğinden hiçbir şey göstermez, yalnızca "Oturum kontrol ediliyor…" paneli.

## 2. Ana sayfa (`/`)

**Göz sırası:** 1) ilk bitecek kampanyanın geri sayımı, 2) kampanya fiyatları, 3) diğer kampanyalar.

- **Başlık:** "Aktif kampanyalar" + "Önce biten kampanya en üstte. Kampanya fiyatları süre dolana kadar geçerlidir." Cümle yalnızca kampanya varken (ve yüklenirken) görünür.
- **Öne çıkan kampanya** (yalnızca ilk sayfanın ilk kaydı; API en yakın bitene göre sıralar): koyu panel. Rozet "İlk bitecek", ad, geri sayım, bitiş tarihi, "Kampanyayı incele"; yanında en fazla 3 ürün ve toplam ürün sayısı. Panelin tamamı kampanyaya giden tek bağlantıdır.
- **Diğer kampanyalar:** beyaz kart; ad, tek satır geri sayım, en fazla 3 ürün satırı (küçük karo, ad, kampanya fiyatı, normal fiyat, indirim), toplam ürün sayısı. Kartın tamamı kampanyaya gider.
- **360'ta** panel ve kartlar en fazla 2 ürün gösterir; sayfa aksi hâlde çok uzar.
- **Sayfalama:** sayfa başına 9; adreste `?page=2` (1 tabanlı).

| | 360 | 768 | 1280 |
|---|---|---|---|
| Öne çıkan | Metin üstte, ürünler altta satır satır | Metin üstte, 3 ürün yan yana | Solda metin, sağda 3 ürün |
| Diğerleri | 1 sütun | 2 sütun | 2 sütun |

**Durumlar:** yükleniyor (aynı yerleşimde iskelet), boş ("Şu anda aktif kampanya yok" + Ürünlere göz at), sayfa sonrası (İlk sayfaya git), hata, yoğunluk tekrarı. Bir kampanyanın süresi dolunca liste yeniden istenir ve kampanya düşer.

## 3. Kampanya detayı (`/campaigns/:campaignId`)

**Göz sırası:** 1) durum ve geri sayım, 2) ürünlerin kampanya fiyatı, 3) müşteri başına sınır.

| `effectiveStatus` | Panel | Rozet | Süre | Fiyat |
|---|---|---|---|---|
| `ACTIVE` | Koyu | "Aktif" | "Kampanyanın bitmesine" + geri sayım | Kampanya fiyatı önde |
| `SCHEDULED` | Koyu | "Yakında" | "Kampanyanın başlamasına" + geri sayım | Kampanya fiyatı önde; "Fiyatlar kampanya başladığında geçerli olacak." |
| `ENDED` | Açık | "Sona erdi" | Geri sayım yok; "Aktif kampanyalara göz at" | Normal fiyat önde; "Kampanya fiyatları artık geçerli değil." |

- **Panel:** içerik yolu üstünde; rozet, ad (h1), başlangıç ve bitiş tarihi, sağda geri sayım.
- **Ürünler:** "Kampanya ürünleri" (h2) + sayı; katalog kartı: karo, indirim rozeti, ad, fiyat, normal fiyat, "Müşteri başına en fazla N adet" (`null` ise "Müşteri başına sınır yok"; bitmiş kampanyada gösterilmez).
- **Rezervasyon:** kartın altındaki `action` alanı, tam genişlikte (§7).
- **Durum değişimi:** sayaç sıfıra inince yerini "Kampanya süresi doldu, durum güncelleniyor…" (başlangıçta "Başlangıç zamanı geldi, …") alır ve veri yeniden istenir; yeni durum ekran okuyucuya bir kez bildirilir.

| | 360 | 768 | 1280 |
|---|---|---|---|
| Panel | Tek sütun; sayaç altta tam genişlik | Metin ve sayaç yan yana | Metin ve sayaç yan yana |
| Ürünler | Yatay satır kartlar | 3 sütun | 4 sütun |

**Durumlar:** yükleniyor, ürün yok ("Bu kampanyada gösterilecek ürün yok" + Aktif kampanyalara göz at), hata, `404 CAMPAIGN_NOT_FOUND` ("Kampanya bulunamadı"), geçersiz kimlik ("Kampanya bağlantısı geçersiz"), güncellenemedi (eski veri + uyarı satırı).

## 4. Ürünler (`/products`)

**Göz sırası:** 1) arama, 2) ürün adı ve fiyatı, 3) sayfalama.

- **Araç çubuğu:** "Ürün ara" (ad veya ürün kodu, en fazla 100 karakter; Enter veya mor buton) ve "Sıralama" ("Ada göre (A–Z)", "Ada göre (Z–A)", "Fiyat: düşükten yükseğe", "Fiyat: yüksekten düşüğe", "Önce en yeni", "Önce en eski").
- **Sonuç başlığı (h2):** "24 ürün" veya "“kulaklık” için 3 ürün" + "Aramayı temizle". Sonuç sayısı ekran okuyucuya bildirilir.
- **Kart:** karo, ad, ürün kodu, fiyat. Kart ürün detayına gider.
- **Adres:** `?q=&sort=unitPrice,desc&page=2`; varsayılanlar yazılmaz, geçersiz değer varsayılana düşer. Yeni arama veya sıralama 1. sayfaya döner. Sayfa başına 12.

| | 360 | 768 | 1280 |
|---|---|---|---|
| Araç çubuğu | Alt alta | Yan yana | Yan yana |
| Ürünler | Yatay satır kartlar | 3 sütun | 4 sütun |

**Durumlar:** yükleniyor, ürün yok, aramada sonuç yok (aramayı temizle), yeni sayfa veya sıralama yükleniyor (eski liste + durum satırı), yeni arama yükleniyor (iskelet; önceki sonuç ve sayısı gösterilmez), sayfa sonrası, hata, yoğunluk tekrarı.

## 5. Ürün detayı (`/products/:productId`)

**Göz sırası:** 1) ad ve fiyat, 2) açıklama, 3) kampanyalara geçiş.

- İçerik yolu; karo ("Ürün görseli yok" notuyla), ad (h1), ürün kodu, normal fiyat, açıklama.
- Karo, yanındaki ad ve fiyat kadar yüksektir; sayfanın en büyük öğesi olmaz ve boş köşe bırakmaz.
- Açıklama yoksa: "Bu ürün için açıklama eklenmemiş."
- Kampanya bilgisi: "Kampanya fiyatları kampanya sayfalarında gösterilir." + "Aktif kampanyalara göz at". Ürünün kampanyada olup olmadığı iddia edilmez; API bunu ürün üzerinden vermez.

| 360 | 768 | 1280 |
|---|---|---|
| Karo (3:2) üstte, bilgi altta | İki sütun (2:3): üstte karo ile ad ve fiyat, altta "Açıklama" başlığı ile metni | Aynı, sütunlar 1:2; metin ~65 karakter |

**Durumlar:** yükleniyor, açıklamasız, hata, `404 PRODUCT_NOT_FOUND` ("Ürün bulunamadı"), geçersiz kimlik ("Ürün bağlantısı geçersiz").

## 6. Ekran görüntüsü kataloğu

`npm run visual:capture` her satırı 360, 768 ve 1280 px'te `frontend/screenshots/storefront/<ekran>--<durum>--<genişlik>.png` olarak kaydeder.

| Ekran | Durumlar |
|---|---|
| `home` | `active`, `page-2`, `next-page`, `next-page-busy`, `previous-page`, `past-end`, `empty`, `loading`, `busy`, `error`, `focus`, `focus-panel` |
| `campaign` | `active`, `scheduled`, `ended`, `no-products`, `not-found`, `invalid`, `loading`, `busy`, `error`, `stale`, `time-over`, `start-reached` |
| `products` | `list`, `page-2`, `next-page`, `next-page-busy`, `past-end`, `search`, `search-next-page`, `new-search`, `no-results`, `loading`, `busy`, `error` |
| `product` | `detail`, `no-description`, `not-found`, `invalid`, `loading`, `busy`, `error` |
| `shell` | `login`, `login-check`, `login-missing`, `login-failed`, `admin-check`, `session-error`, `signed-in`, `not-found` |

Tarayıcı bir yanıtı yalnızca hata ve yoğunluk için taklit eder (`error`, `busy`, `next-page-busy`, `stale`, `session-error`). Yükleme durumlarında isteği yalnızca bekletir (`loading`, `next-page`, `previous-page`, `search-next-page`, `new-search`, `login-check`, `admin-check`, `time-over`, `start-reached`; son ikisi tarayıcı saatini de ileri alır). Diğer her şey gerçek backend'den gelir. `login-failed` uydurma bir e-posta ve parola kullanır.

## 7. Kampanyada rezervasyon (`/campaigns/:campaignId` kartları)

**Göz sırası:** 1) kampanya fiyatı, 2) adet, 3) "Rezerve et".

| Kim | Kartta | Listenin üstünde |
|---|---|---|
| Ziyaretçi | "Giriş yap ve rezerve et" (`secondary`). Giriş sayfası nedenini yazar ("Rezervasyon için giriş yapın; sonra seçtiğiniz ürüne dönersiniz."). Girişten sonra aynı kampanyaya döner, odak seçtiği ürünün butonundadır | — |
| Müşteri | "Adet" (− sayı +) ve "Rezerve et" (`primary`) | — |
| Yönetici | Kontrol yok | "Bu hesapla rezervasyon yapılamaz. …" |
| Oturum bilgisi yok (hata) | Kontrol yok | Nedeni ve "Oturumu yenile"nin yeri |

- **Ne zaman:** Yalnızca `effectiveStatus = ACTIVE` iken. Stok sayısı gösterilmez; API vermez.
- **Adet:** 1 ile `min(5, maxQuantityPerCustomer)` arası; elle de yazılabilir. Sınır 1 ise alan yerine düz "1" durur. Hatalı değer alanda gösterilir ("1 ile 4 arasında bir tam sayı girin."), istek gitmez. Müşteri sınırı yoksa veya 5'ten büyükse kart "Tek seferde en fazla 5 adet" de yazar.
- **Hizalama:** `sm`'den itibaren aynı satırdaki kartların fiyat ve kontrolleri aynı çizgidedir; bir karttaki mesaj ötekilerin düzenini bozmaz.
- **Mesajlar:** Kart dardır; en fazla iki kısa cümle. İlki (neden) kalın, ikincisi (öneri) normaldir. Beklenmeyen hatada kodlar butonun altındaki kapalı "Hata ayrıntıları" bölümündedir.
- **Gönderilirken:** "Rezerve ediliyor…", adet kilitli (`canvas` zemin); rezervasyon sayfası açılana kadar böyle kalır. Tekrar sırasında durum satırı butonun üstündedir.
- **Sonuç bilinmiyor** (ağ, zaman aşımı, `5xx`): "Sunucuya ulaşılamadı. Yeniden denemek güvenlidir; ikinci bir rezervasyon oluşmaz." Buton "Yeniden dene" olur, adet kilitli kalır. Sayfadan ayrılıp dönen kullanıcı aynı durumu bulur ("2 adetlik önceki isteğinizin sonucu alınamadı. …").
- **Başarı:** Rezervasyon sayfasına gidilir.

| Ret | Yer | Sonraki adım |
|---|---|---|
| `CUSTOMER_LIMIT_EXCEEDED`, `INSUFFICIENT_STOCK` | Kartta | "Bu adetle müşteri sınırı aşılıyor. …", "Stokta 2 adet yok. Daha az adetle yeniden deneyin."; adet 1 ise "Müşteri sınırına ulaştınız. …", "Ürün şu anda tükendi. Biraz sonra yeniden bakabilirsiniz." |
| `VALIDATION_FAILED`, `ACCESS_DENIED`, `IDEMPOTENCY_KEY_REUSED`, beklenmeyen | Kartta; beklenmeyende "Hata ayrıntıları" | Adedi kontrol, müşteri hesabı, yeniden deneme |
| `CAMPAIGN_NOT_ACTIVE`, `PRODUCT_NOT_IN_CAMPAIGN`, `PRODUCT_NOT_FOUND` | Listenin üstünde, odak orada: kart kaybolabilir. Kampanya yeniden yüklenir | Aktif kampanyalar veya diğer ürünler |
| `CAMPAIGN_NOT_FOUND` | Sayfa "Kampanya bulunamadı"ya döner | Aktif kampanyalar |
| `401` | Giriş sayfası | Girişten sonra aynı ürüne dönüş |

## 8. Rezervasyon (`/reservations/:reservationId`)

**Göz sırası:** 1) kalan süre, 2) toplam ve "Siparişi onayla", 3) ürün.

| Durum | Panel | Başlık | Eylem |
|---|---|---|---|
| `ACTIVE` | Koyu, geri sayım (dakika, saniye; "Onay için kalan süre") | "Ürün sizin için ayrıldı" | "Siparişi onayla"; özet kartının altında "Kampanyaya dön" bağlantısı |
| `ACTIVE`, son dakika | Aynı; metin "Son bir dakika. …", ekran okuyucuya bir kez bildirilir | Aynı | Aynı |
| `ACTIVE`, süre sunucu saatine göre doldu | Koyu, sayaçsız; "Rezervasyonun son durumu alınıyor…" | "Onay süresi bitti" | Yok; yoldaki istek beklenir |
| `EXPIRED` | Açık | "Rezervasyonun süresi doldu" | "Kampanyaya dön" |
| `PAYMENT_PENDING` | Açık | "Bu rezervasyon siparişe dönüştü" | "Siparişi görüntüle" |
| `CONFIRMED` | Açık | "Sipariş onaylandı" | "Siparişi görüntüle" |
| `RELEASED` | Açık | "Ödeme tamamlanamadı, ücret alınmadı" | "Kampanyaya dön", "Siparişi görüntüle" |

- **Ürün kartı:** karo, ad, "2 adet × ₺449,90", tutar. API yalnızca ürün kimliğini verir; ad ayrıca yüklenir, yüklenemezse satır adsız kalır ve onay yine çalışır.
- **Özet kartı:** toplam (rezervasyon fiyatından tam hesaplanır), buton, ödemenin simülasyon olduğu (kart formu yoktur) ve adresle geri dönülebileceği notu.
- **Onay sonrası:** sipariş sayfası, geçmişte rezervasyonun yerini alır; geri tuşu kampanyaya götürür. Yanıt kaybolur veya başka sekme daha hızlı olursa `orderId` ile yine siparişe gidilir.
- **Retler:** `RESERVATION_EXPIRED`, `RESERVATION_NOT_ACTIVE` özet kartında; rezervasyon yeniden okunur ve sayfa güncel durumu gösterir. `RESERVATION_NOT_FOUND`: "Rezervasyon bulunamadı".
- **Süre dolunca** rezervasyon 2 sn, 30 sn sonra 15 sn arayla yeniden istenir.
- Kaybolan butonun odağı başlığa geçer.
- **İçerik yolu (rezervasyon ve sipariş):** Kaydın adı yalnızca kayıt yüklenince yazılır; yüklenirken, bulunamayınca ve bağlantı geçersizken yalnızca "Kampanyalar" vardır.

## 9. Sipariş (`/orders/:orderId`)

**Göz sırası:** 1) ödeme durumu (h1), 2) sipariş numarası ve toplam, 3) ürün.

| `paymentStatus` | Başlık | Kontrol | Eylem |
|---|---|---|---|
| `PENDING` | "Ödeme işleniyor" | 2, 5, sonra 10 sn arayla, en fazla 3 dakika | Süre dolunca "Yenile" |
| `UNKNOWN` | "Ödeme doğrulanıyor" | 15 sn arayla | "Yenile" |
| `SUCCEEDED` | "Sipariş onaylandı" | Durur | "Aktif kampanyalara göz at" |
| `FAILED`, `VOIDED` | "Ödeme tamamlanamadı, ücret alınmadı" | Durur | "Kampanyaya dön" |

- Panel hep açıktır (geri sayım yoktur). İkon yalnızca başarıda mordur, diğer durumlarda nötrdür. Durum değişimi ekran okuyucuya bildirilir ve sekme başlığında görünür.
- Gizli sekme sormaz; dönünce hemen sorar. Kontrol başarısız olursa sipariş ekranda kalır, üstünde uyarı satırı ("Yeniden dene") çıkar ve paneldeki "Yenile" gizlenir; kontrol 15 sn arayla sürer.
- Özet kartında sipariş numarası, ödeme durumu (simülasyon), API'nin `totalAmount` değeri vardır. Siparişe "Siparişlerim"den yeniden ulaşılır.
- `404 ORDER_NOT_FOUND` olmayan ve başkasına ait sipariş için aynıdır: "Sipariş bulunamadı" + siparişi veren hesapla giriş önerisi.

**Rezervasyon ve sipariş yerleşimi:**

| 360 | 768 | 1280 |
|---|---|---|
| Alt alta: durum paneli, özet, ürün (`ACTIVE` rezervasyon; DOM sırası da böyledir, "Siparişi onayla" ilk ekranda kalır). Diğer durumlarda ve siparişte: durum paneli, ürün, özet | Panelde metin ve sayaç yan yana; altında ürün ve 288 px özet | Aynı; özet 352 px |

## 10. Satın alma kataloğu

`npx playwright test --project=visual checkout` her satırı üç genişlikte `frontend/screenshots/checkout/` altına kaydeder.

| Ekran | Durumlar |
|---|---|
| `offers` | `customer`, `anonymous`, `admin`, `session-error`, `login-return`, `invalid`, `focus`, `sending`, `busy`, `unknown`, `come-back`, `limit`, `sold-out`, `unexpected`, `campaign-over` |
| `reservation` | `active`, `focus`, `last-minute`, `time-over`, `sending`, `busy`, `unknown`, `refused`, `expired`, `ordered`, `confirmed`, `released`, `without-product`, `not-found`, `invalid`, `loading`, `error` |
| `my-orders` | `list`, `pages`, `focus`, `empty`, `loading`, `busy`, `error` |
| `order` | `pending`, `still-pending`, `unknown`, `succeeded`, `failed`, `voided`, `stale`, `not-found`, `invalid`, `loading`, `busy`, `error` |

Gerçek backend'den gelenler: müşteri sınırı, tükenen stok, aktif, siparişe dönüşmüş, onaylanmış ve serbest bırakılmış rezervasyon, `SUCCEEDED`, `FAILED`, `UNKNOWN` siparişler. Taklit edilenler: yükleme, yoğunluk, hata ve kopan bağlantı; bir alanı değiştirilen gerçek yanıtlar (`expired`, `voided`, `pending`, `still-pending`, `campaign-over`); `last-minute`, `time-over` ve `still-pending` tarayıcı saatini ileri alır. `my-orders` ekranında `pages` ve `empty` de taklittir.

## 11. Siparişlerim (`/orders`)

**Göz sırası:** 1) sipariş numarası ve tutar, 2) durum, 3) tarih.

- **Liste:** "24 sipariş" başlığı ve en yeni sipariş üstte; satır başına numara, tarih, durum, toplam. Satırın tamamı siparişe gider. `md` altında iki satır: numara ve tutar, sonra tarih ve durum.
- **Durumlar:** "Ödeme işleniyor", "Onaylandı", "Tamamlanamadı". Ödemenin doğrulanıp doğrulanmadığı yalnızca sipariş sayfasında görünür: liste `paymentStatus` vermez.
- **Sayfalama:** sayfa başına 10; adreste `?page=2`. Yeni sayfada odak liste başlığına geçer.
- **Boş:** "Henüz siparişiniz yok" + "Aktif kampanyalara göz at". Yükleniyor (satır biçiminde iskelet), sayfa sonrası, hata ve yoğunluk tekrarı diğer sayfalardaki gibidir.
