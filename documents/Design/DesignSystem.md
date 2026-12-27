# FlashForge — Tasarım Sistemi

**Durum:** ACCEPTED (27.12.2026, proje sahibinin genel onayıyla)
**Son güncelleme:** 27.12.2026 (FE-003)
**Kapsam:** Storefront ve Admin. Değerlerin tek kaynağı `frontend/src/styles/theme.css`'tir; bu belge anlamlarını ve kullanım kurallarını verir. "Admin" işaretli bileşenler FE-005/FE-006'da bu kurallarla kodlanır.

## 1. Token'lar

### 1.1 Renk rolleri

Ekranlar ham renk değil rol kullanır (`bg-surface`, `text-content-muted` …).

| Rol | Değer | Kullanım | Kontrast |
|---|---|---|---|
| `canvas` | `#f2f4f5` | Sayfa zemini, karo zemini, hover zemini | — |
| `surface` | `#ffffff` | Kart, üst bar, form alanı | — |
| `content` | Storefront `#000000`, Admin `#332f2d` | Ana metin | ≥ 12:1 |
| `content-muted` | `#665a54` | İkincil metin | canvas 6,0:1 |
| `line` | `#ebebeb` | Süs amaçlı ayraç; kontrol sınırı **olamaz** | — |
| `line-strong` | `#787574` | Form alanı ve ikincil buton çerçevesi | canvas 4,1:1 (≥ 3) |
| `accent` / `on-accent` | `#5433eb` / `#ffffff` | Birincil eylem, bağlantı, kalan süre | 6,9:1 |
| `accent-hover` | `#4524db` | `accent` yüzeyinin hover ve active hâli | 8,3:1 |
| `accent-soft` | `#efecfd` | Rozet zemini (üstünde `accent` metin) | 5,9:1 |
| `inverse` / `on-inverse` | `#332f2d` / `#ffffff` | Kampanya paneli | 13,3:1 |
| `on-inverse-accent` | `#c0b5f3` | Koyu panelde vurgu metni | 7,0:1 |
| `success`, `warning`, `danger`, `info` | `#166534`, `#854d0e`, `#b91c1c`, `#1d4ed8` | **Yalnızca Admin** durum metni, ikonu ve çerçevesi | ≥ 4,5:1 |

Odak halkası `accent`, koyu panelde `on-inverse`; 2 px, 2 px boşluklu. Metin rengi saydamlıkla zayıflatılmaz (`text-…/60`, `opacity-50` yok): kontrastı kimse denetlemez hâle gelir. `theme.test.ts` hem kontrastları hem bu kuralı denetler.

### 1.2 Tipografi

Font: Inter varsa Inter, yoksa sistem fontu. Ağırlık yalnızca 400 ve 600.

| Rol | Sınıf | Storefront | Admin |
|---|---|---|---|
| Vitrin başlığı (kampanya paneli) | `text-title md:text-display` | 28 → 40 px | — |
| Sayfa başlığı (h1) | `text-title` | 28 px | 20 px |
| Bölüm başlığı, kart fiyatı | `text-heading` | 20 px | 16 px |
| Gövde | alanın varsayılanı | 16 px | 14 px |
| Etiket, yardımcı metin | `text-body` | 14 px | 14 px |
| Rozet, SKU, birim adı | `text-body-sm` | 12 px (alt sınır) | 12 px |

Başlıklarda `font-semibold tracking-tight`. Paragraflarda `leading-normal` (1,5) ve en fazla ~65 karakter. Tutar, tarih ve sayaçta `tabular-nums`.

### 1.3 Boşluk, radius, gölge, kırılma noktaları

- **Boşluk:** 4 px ölçeği. Kart içi 8 (karo çerçevesi) / 16–24; öğe arası `element` 12; ızgara aralığı 16 (mobil) / 20; bölümler arası 32 (mobil) / 48. Ana sayfadaki koyu panel kampanya ızgarasının ilk öğesidir, altındaki boşluk ızgara aralığıdır.
- **Radius:** kontrol `rounded-control`, panel ve kart `rounded-panel` (Storefront hap / 28 px; Admin 8 / 8 px), kart içindeki karo 20 px.
- **Gölge:** kart `shadow-card`, tıklanabilir kartın hover'ı ve "içeriğe atla" bağlantısı `shadow-floating`, arama butonu `shadow-accent`. Kartta gölge varsa çerçeve olmaz.
- **Dokunma alanı:** Her bağlantı ve kontrol en az 44 px yüksektir, tek satır metin gibi görünenler de. İstisna: `sm` buton (yalnızca Admin).
- **Kırılma noktaları:** `sm` 640, `md` 768, `lg` 1024. İçerik genişliği `max-w-page` 1200 px; kenar boşluğu 16 px, `md`'den itibaren 32 px.
- **Hareket:** Yalnızca renk ve gölge geçişi (150 ms), iskelet nabzı ve durum satırı (belirmesi, simgesinin dönüşü). `prefers-reduced-motion` hepsini kapatır.

## 2. Bileşenler

Ortak bileşenler `frontend/src/shared/components/`, alana özel olanlar `features/<alan>/components/` altındadır.

| Bileşen | Varyant ve boyut | Durumlar ve kurallar |
|---|---|---|
| **Buton / buton bağlantı** (`Button`, `ButtonLink`) | `primary` (dolu mor), `secondary` (beyaz, `line-strong` çerçeve), `inverse` (koyu panelde beyaz). Boyut `md` 44 px, `sm` 36 px (yalnızca Admin ve yoğun satırlar). Admin'e `danger` (`danger` dolgu, beyaz metin) FE-005'te eklenir | hover, focus, active; işlem sürerken `aria-disabled` + "…yor" metni, buton yerinde kalır. Bir bölgede en fazla bir `primary`. Kullanılamayan özellik için pasif buton konmaz |
| **Metin bağlantısı** (`TextLink`) | — | `accent` renkli, altı çizili; tek başına durur, 44 px yüksektir. Listeye giden bağlantı "…a göz at" der ("Ürünlere göz at") |
| **Rozet** (`Badge`) | `accent` (beyaz zeminde indirim), `solid` (karo üstünde indirim; dolu mor), `neutral` (bitti), `inverse` (koyu panel) | 12 px, hap, metin zorunlu. **Admin durum rozeti:** beyaz zemin, durum renginde metin, ikon ve 1 px çerçeve |
| **Form alanı** (`TextField`, `SearchField`, `SelectField`) | Metin, arama, seçim | Görünür etiket üstte 14 px; 48 px yükseklik; `line-strong` çerçeve. Hata: alanın altında `ErrorText` (uyarı ikonu + kalın metin), alanda kalın `content` çerçeve, `aria-invalid`, `aria-describedby`. Formun tamamına ait hata alanların üstünde, `canvas` zeminli kutudadır. Storefront'ta hata rengi yoktur; ikon ve çerçeve işaret eder. Zorunlu olmayan alan "(isteğe bağlı)" ile belirtilir. Seçim, yerel `select`'tir; arama alanı kendi mor gönder butonunu taşır |
| **İskelet** (`Skeleton`) | Blok; koyu panelde `isInverse` | Yüklenen içerikle aynı yüzey (koyu panelin iskeleti de koyudur), ızgara ve yükseklik. Yükseklik tipik içeriğe göredir: panel başlığı `md` altında iki satır; uzun ad veya açıklama farkı kabul edilir. `aria-hidden`, yanında bir `role="status"` metni |
| **Mesaj paneli** (`MessagePanel`) | — | Boş durum, bulunamadı, yetki yok: ikon, başlık, neden, varsa sonraki adım |
| **Hata paneli** (`ErrorPanel`) | `MessagePanel` üstüne kurulu | `role="alert"`; başlık, ne yapılacağı, "Hata kodu", "Destek kodu", "Yeniden dene". Sunucunun metni gösterilmez |
| **Sorgu görünümü** (`QueryView`) | Durum satırı, uyarı satırı | §4'teki durumların tümü ve durum satırı kuralı. Sayfa üstünde 32 px (`mb-8`) boşluk bırakır |
| **Sayfa başlığı** (`PageHeading`) | — | h1 ve isteğe bağlı bir cümle |
| **Sayfalama** (`Pagination`) | Mobil: önceki, "Sayfa 2 / 11", sonraki. `md`: sayfa numaraları | Bağlantılardır, adres paylaşılabilir. Tek sayfada görünmez. İlk sayfada "Önceki", son sayfada "Sonraki" çerçevesiz düz metindir (`content-muted`, tam kontrast), bağlantı değildir ve yerini korur. Sayfa değişince odak liste başlığına geçer |
| **İçerik yolu** (`Breadcrumb`) | — | Yalnızca detay sayfalarında, tek üst düzey |
| **Fiyat** (`Price`) | `card`, `page` | §3.1 |
| **Tarih** (`DateTime`) | — | `<time>`; §3.2 |
| **Geri sayım** (`CountdownPanel`, `CountdownLine`) | Birim kutuları (koyu panel), tek satır | §3.3. Süre dolunca panelde etiket ve kutuların yerini aynı yükseklikte tek kutu alır |
| **Ürün karosu** (`ProductTile`) | `sm` 12 px, `md` 16 px, `lg` 20 px harf | Alçak, `canvas` zeminli karo; gölgesiz beyaz çipte ürün adının harfle başlayan ilk iki kelimesinin baş harfleri. Harfler yanındaki fiyattan küçüktür ve aynı listede rozetli rozetsiz aynı yerde durur: karo yer tutar, öne çıkmaz. `aria-hidden` |
| **Katalog kartı** (`CatalogCard`) | `sm` altında yatay satır, üstünde dikey kart | Ad bağlantısı kartın tamamını tıklanabilir yapar; ad dört satırdan uzunsa kısalır, tamamı detaydadır. `action` alanı kart bağlantısının üstünde kalır; rezervasyon eylemi (FE-004) oraya gelir |
| **İkonlar** (`icons.tsx`) | 24 px ızgara, 1,75 px çizgi | Süs amaçlı, `aria-hidden`; yalnız başına anlam taşımaz |

### 2.1 Admin bileşenleri (FE-005, FE-006 için kurallar)

- **Kabuk:** Solda 224 px menü, üstte bar. `md` altında menü üstte yatay satır olur.
- **Sayfa başlığı:** Solda h1 ve kayıt sayısı, sağda tek birincil eylem.
- **Filtre çubuğu:** Tablonun üstünde, beyaz panelde; görünür etiketler, "Filtreleri temizle". Filtre, sıralama ve sayfa **adreste** tutulur. Mobilde alanlar alt alta gelir.
- **Tablo:** Beyaz panel; başlık satırı `canvas` zeminli, 12 px `content-muted`; satır yüksekliği 44 px, satırlar arası `line`. Metin sola, sayı ve tutar sağa hizalı ve `tabular-nums`. Sıralanabilir başlık butondur ve `aria-sort` taşır. Kimlikler kısaltılır, tamamı `title` ve detayda bulunur. `md` altında her satır etiket–değer kartına döner; sayfa yatay kaymaz.
- **Durum:** Her durum tek bir Türkçe ad, renk ve ikonla eşlenir. `VOIDED` ile `FAILED` ayrı görünür. Overdue `warning` rengi ve "Gecikmiş" metniyle işaretlenir.
- **Dialog:** Yerel `<dialog>`; 480 px, `md` altında ekran genişliği. Başlık, sonucun açıklaması, "Vazgeç" (`secondary`) ve eylemin fiilini taşıyan buton ("Kampanyayı bitir"). Odak açılınca içeri, kapanınca tetikleyiciye döner; Esc kapatır. Yalnızca geri alınamayan işlemlerde ve kısa formlarda kullanılır.
- **Form sayfası:** Tek sütun, en fazla 640 px; ilgili alanlar gruplanır; hata özeti üstte, alan hataları alanda. Girilen veri hatada korunur.
- **KPI kartı:** Etiket, büyük sayı, gerekiyorsa ilgili listeye bağlantı. Eğilim oku yalnızca API veriyorsa.

## 3. İçerik ve biçim kuralları

### 3.1 Para

- Tutar API'den ondalık **string** gelir, string olarak biçimlenir (`Intl.NumberFormat('tr-TR')` string kabul eder): `"1299.90"` → `₺1.299,90`. JavaScript sayısına çevrilmez.
- Kampanyada önce kampanya fiyatı (büyük), sonra "Normal fiyat" etiketiyle üstü çizili normal fiyat. Ana sayfanın dar kartlarında etiket yalnızca ekran okuyucuya verilir; bir tutar hiçbir genişlikte satır ortasında bölünmez. İki fiyat eşitse yalnızca biri gösterilir.
- **İndirim yüzdesi** iki string'den `BigInt` ile tam hesaplanır ve **aşağı** yuvarlanır (`%30,77` → `%30 indirim`); indirim hiçbir zaman olduğundan büyük görünmez. %1'in altı gösterilmez.
- Bitmiş kampanyada normal fiyat öne çıkar; kampanya fiyatı altında küçük gösterilir ("Kampanyada ₺899,90"); müşteri başına sınır gösterilmez.

### 3.2 Tarih ve saat

- API UTC verir; kullanıcının saat diliminde, `tr-TR` ile gösterilir: `27 Aralık 2026 19:43`.
- Bitmiş kampanyada tarih "Planlanan bitiş" diye adlandırılır: kampanya erken bitirilmiş olabilir ve API gerçek bitiş anını vermez.

### 3.3 Kalan süre

- `endsAt` / `startsAt` ile **sunucu saatinden** hesaplanır; istemci saati yanıtların `Date` header'ıyla düzeltilir (`shared/api/serverClock.ts`).
- Bir günden uzunsa gün, saat, dakika; kısaysa saat, dakika, saniye (panelde hepsi). Tek satırda "11 saat 17 dakika 52 saniye kaldı"; neyin süresi olduğu ekran okuyucuya söylenir.
- Sıfıra inince tek satırda ne olduğunu ve beklendiğini yazar: "Kampanya süresi doldu, durum güncelleniyor…", "Başlangıç zamanı geldi, durum güncelleniyor…", kartta "Süre doldu, durum güncelleniyor…". Veri yeniden istenir. Arayüz durumu kendi hesabıyla değiştirmez.
- `role="timer"`: ekran okuyucu her saniye okumaz, kullanıcı istediğinde okur.

### 3.4 Dil

- Cümle düzeni ("Kampanyayı incele"), "siz" dili, ünlem yok. Buton eylemi söyler ("Yeniden dene"), "Tamam" demez.
- Hata metni önce ne olduğunu, sonra ne yapılabileceğini söyler ve yanındaki butonla çelişmez ("Yeniden dene" butonunun üstünde "daha sonra deneyin" denmez). API'nin `title` / `detail` alanı gösterilmez; `code` ve `correlationId` gösterilir.
- Yükleme metni "…yor" ile biter ("Ürünler yükleniyor…").

## 4. Ortak durum kalıbı

API verisi gösteren her ekran `QueryView` bileşenini kullanır:

| Durum | Görünen |
|---|---|
| İlk yükleme; yeni arama veya filtre | İskelet |
| Otomatik tekrar (ağ hatası, `502`–`504`; `Retry-After`'a uyarak en fazla 2) | İskelet veya eldeki veri + durum satırı: "Sistem şu anda yoğun, yeniden deneniyor…" / "Yanıt alınamadı, yeniden deneniyor…" |
| Hata, veri yok | Hata paneli; "Yeniden dene" sonrası odak içerikte kalır |
| Kayıt yok (`404`) veya geçersiz kimlik | Ekranın kendi mesajı ve listeye dönüş; tekrar butonu yok |
| Hata, eski veri var | Veri ekranda kalır, üstünde uyarı satırı |
| Aynı sonucun başka sayfası veya sıralaması yükleniyor | Önceki sonuç okunur ve kullanılır kalır (`aria-busy`) + durum satırı: "Ürünler yükleniyor…" |
| Boş | Boş durum |

**Durum satırı (Storefront ve Admin):** Yükleme ve tekrar bildirimi, sayfanın `QueryView` üstünde zaten bıraktığı boşluktaki 32 px'lik satırda, sola hizalı görünür. İçeriğin üstünde yüzen bildirim yoktur: satır hiçbir metni örtmez ve ne kadar sürerse sürsün içeriği kaydırmaz. 300 ms gecikmeyle belirir; hızlı yanıtta hiç görünmez.

**Eski veri kuralı:** Ekrandaki başlık, sayı ve boş durum her zaman verinin geldiği isteğe aittir. Önceki sonuç bu yüzden yalnızca sayfa veya sıralama değişirken kalır; arama metni veya filtre değişince yerini iskelet alır. Sorgu tanımında `placeholderData` bunu denetler (`features/storefront/api/products.ts`).

## 5. Bilinen sapmalar

- `DESIGN.md` moru yalnızca arama butonu ve logoda ister. FlashForge onu bütün birincil eylemlerde ve indirim rozetinde kullanır: erişilebilir, tek anlamlı bir eylem rengi gerekir.
- `DESIGN.md` 9 px metne izin verir; burada alt sınır 12 px'tir.
