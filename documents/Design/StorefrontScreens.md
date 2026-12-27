# FlashForge — Storefront Ekranları

**Durum:** ACCEPTED (27.12.2026, proje sahibinin genel onayıyla)
**Son güncelleme:** 27.12.2026 (FE-003)
**Kurallar:** `DesignSystem.md`. Rezervasyon ve ödeme bu belgede yoktur (FE-004).

## 1. Bilgi mimarisi

| Adres | Ekran | Menüde | Veri |
|---|---|---|---|
| `/` | Aktif kampanyalar | Kampanyalar | `GET /campaigns/active` |
| `/campaigns/:campaignId` | Kampanya detayı | (Kampanyalar seçili) | `GET /campaigns/{id}` |
| `/products` | Ürünler | Ürünler | `GET /products` |
| `/products/:productId` | Ürün detayı | (Ürünler seçili) | `GET /products/{id}` |

**Ana akış:** Ana sayfa → kampanya → (FE-004: rezervasyon). **Yan akış:** Ürünler → arama/sıralama → ürün detayı.

**Kabuk:** Üst barda marka, iki menü öğesi, hesap (Giriş yap / ad + Çıkış yap). 768 ve 1280'de tek satır; 360'ta marka ile hesap birinci, menü ikinci satırda; klavye sırası her genişlikte görünen sıradır. Kullanıcı adı 360'ta yalnızca ekran okuyucuya verilir. Oturum bilgisi alınamazsa hesabın yerinde uyarı ikonlu "Oturumu yenile" butonu durur (1280'de yanında "Oturum bilgisi alınamadı."); üst bar yükselmez. Alt bilgide marka, tek cümle açıklama ve aynı iki bağlantı.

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
- **Rezervasyon için yer (FE-004):** kartın altındaki `action` alanı, tam genişlikte. Bugün boştur; pasif buton veya "yakında" metni yoktur.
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
