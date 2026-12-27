# FlashForge — Tasarım Özeti ve Yönü

**Durum:** ACCEPTED (27.12.2026, proje sahibinin genel onayıyla)
**Son güncelleme:** 27.12.2026 (FE-003)
**Sonraki belgeler:** `DesignSystem.md` (token, bileşen, kurallar), `StorefrontScreens.md` (ekranlar)

## 1. Tasarım özeti

| Konu | Karar |
|---|---|
| Ürün | Süreli kampanya (flash sale) mağazası ve bu mağazanın yönetim paneli |
| Kullanıcılar | Storefront: kampanyayı telefondan açan müşteri. Admin: masaüstünde stok, sipariş ve ödeme izleyen operatör |
| Kolaylaşması gereken işler | Müşteri: hangi kampanya açık, ne zaman bitiyor, ürün kampanyada kaç lira, kaç adet alabilirim? Operatör: neye müdahale etmem gerekiyor? |
| Kalite hedefi | Kendi kategorisinde inandırıcı bir ticari ürün. Kabul: blocker yok, her boyut ≥ 4, ortalama ≥ 4,2 (UI kalite rubriği) |
| Ton | Net, sakin, hızlı, dürüst. Baskı kuran satış dili kullanılmaz ("son fırsat!", "kaçırma!") |
| Yoğunluk | Storefront: ferah. Admin: kompakt |
| Tema | Yalnızca açık tema |
| Görünümler | 360, 768 ve 1280 px |
| Dil | Türkçe; tek dil |
| Erişilebilirlik | WCAG 2.2 AA |
| Teknik sınır | Tailwind v4 token'ları (`theme.css`); yeni npm bağımlılığı, font veya görsel indirme yok |

## 2. Referanslar

| Referans | Alınan | Alınmayan |
|---|---|---|
| `DESIGN.md` (stil referansı) | Açık gri zemin üstünde beyaz kartlar, 28 px radius, hap biçimli kontroller, tek doygun vurgu (mor), koyu yüzey tonu, sıkı harf aralığı | Marka adı, logo, metin, font, görsel; ikonlu sol menü, yıldızlı puan, indirme bandı, üst üste binen kart kompozisyonu (ürünümüzde karşılıkları yok) |

## 3. Tasarım yönü: "Süre ve fiyat önde"

FlashForge'da ürün fotoğrafı yoktur; ekranı fotoğraf değil **geri sayım ve fiyat** taşır.

1. **Tek odak:** Her ekranda bir ana öğe vardır. Kampanya ekranlarında bu, koyu yüzeyli kampanya panelidir (geri sayım içinde). Ürün ekranlarında ürün adı ve fiyatıdır.
2. **Koyu panel yalnızca işleyen bir süre içindir:** Aktif veya yakında başlayacak kampanya ve süresi işleyen rezervasyon koyu panelde, bitmiş kampanya ve kapanmış rezervasyon açık panelde gösterilir. Durum böylece yalnızca renkle değil, metin, rozet ve kompozisyonla da ayrılır.
3. **Mor yalnızca eylem ve fırsat demektir:** Birincil buton, bağlantı, indirim rozeti, kalan süre. Süsleme için kullanılmaz.
4. **Görsel yerine tipografik yer tutucu:** Ürün adının baş harfleri nötr bir karoda gösterilir. Sahte fotoğraf veya stok görsel izlenimi vermez; ürünleri ayırt etmeye yarar.
5. **Dürüst içerik:** API'nin vermediği bilgi gösterilmez (stok sayısı, puan, "X kişi bakıyor"). Kampanya durumu her zaman sunucudan gelir.

## 4. Yerleşim modeli

- **Kabuk:** Beyaz üst bar (marka, Kampanyalar, Ürünler, hesap), en fazla 1200 px içerik sütunu, sade alt bilgi.
- **Sayfa:** Sayfa başlığı → (varsa) araç çubuğu → içerik ızgarası → sayfalama. Bölümler zemin rengi ve boşlukla ayrılır; kart içinde kart kullanılmaz.
- **Mobil:** İki menü öğesi olduğu için hamburger menü yoktur; menü ikinci satırda eşit genişlikte iki sekme olur. Ürün kartları ızgaradan yatay satıra döner (solda karo, sağda bilgi).

## 5. Reddedilen seçenekler

| Seçenek | Neden reddedildi |
|---|---|
| Mor kampanya paneli | Vurgu rengi eylem anlamını kaybeder; butonlar panelde kaybolur |
| Mobilde iki sütunlu ürün ızgarası | 360 px'te uzun Türkçe ürün adları ve iki fiyat sığmaz |
| Mobilde yatay kaydırılan kampanya şeridi | İçerik gizlenir; klavye ve ekran okuyucuyla kullanımı zordur |
| Her ürüne rastgele renkli karo | Anlamı olmayan renk, durum ve indirim vurgusunu zayıflatır |
