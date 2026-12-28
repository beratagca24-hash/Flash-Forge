# FlashForge — Tasarım Sistemi

**Durum:** ACCEPTED (27.12.2026, proje sahibinin genel onayıyla)
**Son güncelleme:** 27.12.2026 (FE-005: Admin bileşenleri; önceki: FE-003)
**Kapsam:** Storefront ve Admin. Değerlerin tek kaynağı `frontend/src/styles/theme.css`'tir; bu belge anlamlarını ve kullanım kurallarını verir. Admin bileşenleri §2.1'dedir.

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
| Genel bakış sayısı | `text-count` | — | 28 px |
| Kimlik, hata metni, olay içeriği | `font-mono` | — | 14 / 12 px |

Başlıklarda `font-semibold tracking-tight`. Paragraflarda `leading-normal` (1,5) ve en fazla ~65 karakter. Tutar, tarih ve sayaçta `tabular-nums`.

### 1.3 Boşluk, radius, gölge, kırılma noktaları

- **Boşluk:** 4 px ölçeği. Kart içi 8 (karo çerçevesi) / 16–24; öğe arası `element` 12; ızgara aralığı 16 (mobil) / 20; bölümler arası 32 (mobil) / 48. Ana sayfadaki koyu panel kampanya ızgarasının ilk öğesidir, altındaki boşluk ızgara aralığıdır.
- **Radius:** kontrol `rounded-control`, panel ve kart `rounded-panel` (Storefront hap / 28 px; Admin 8 / 8 px), kart içindeki karo 20 px.
- **Gölge:** kart `shadow-card`, tıklanabilir kartın hover'ı ve "içeriğe atla" bağlantısı `shadow-floating`, arama butonu `shadow-accent`. Kartta gölge varsa çerçeve olmaz.
- **Dokunma alanı:** Her bağlantı ve kontrol en az 44 px yüksektir, tek satır metin gibi görünenler de. İstisna: `sm` buton (yalnızca Admin).
- **Form alanı:** yükseklik `min-h-field`, iç boşluk `px-field-x` (Storefront 48 / 20 px; Admin 44 / 12 px).
- **Kırılma noktaları:** `sm` 640, `md` 768, `lg` 1024, `xl` 1280 (yalnızca Admin tablolarının bütün sütunları). İçerik genişliği `max-w-page` 1200 px; kenar boşluğu 16 px, `md`'den itibaren 32 px.
- **Hareket:** Yalnızca renk ve gölge geçişi (150 ms), iskelet nabzı ve durum satırı (belirmesi, simgesinin dönüşü). `prefers-reduced-motion` hepsini kapatır.

## 2. Bileşenler

Ortak bileşenler `frontend/src/shared/components/`, alana özel olanlar `features/<alan>/components/` altındadır.

| Bileşen | Varyant ve boyut | Durumlar ve kurallar |
|---|---|---|
| **Buton / buton bağlantı** (`Button`, `ButtonLink`) | `primary` (dolu mor), `secondary` (beyaz, `line-strong` çerçeve), `inverse` (koyu panelde beyaz), `danger` (`danger` dolgu, beyaz metin; yalnızca Admin'de geri alınamayan işlemin onayı). Boyut `md` 44 px, `sm` 36 px (yalnızca Admin ve yoğun satırlar) | hover, focus, active; işlem sürerken `aria-disabled` + "…yor" metni, buton yerinde kalır. Bir bölgede en fazla bir `primary`. Kullanılamayan özellik için pasif buton konmaz |
| **Metin bağlantısı** (`TextLink`) | — | `accent` renkli, altı çizili; tek başına durur, 44 px yüksektir. Listeye giden bağlantı "…a göz at" der ("Ürünlere göz at") |
| **Rozet** (`Badge`) | `accent` (beyaz zeminde indirim), `solid` (karo üstünde indirim; dolu mor), `neutral` (bitti), `inverse` (koyu panel) | 12 px, hap, metin zorunlu. **Admin durum rozeti:** beyaz zemin, durum renginde metin, ikon ve 1 px çerçeve |
| **Form alanı** (`TextField`, `TextAreaField`, `SelectField`, `ChoiceField`, `SearchField`) | Metin, çok satır, seçim, onay kutusu / radyo, arama | Görünür etiket üstte 14 px; `line-strong` çerçeve; altta hata, onun altında ipucu (12 px). Hata: alanın altında `ErrorText` (uyarı ikonu + kalın metin), alanda kalın `content` çerçeve, `aria-invalid`, `aria-describedby`. Formun tamamına ait hata alanların üstünde, `canvas` zeminli kutudadır. Birden çok cümleli işlem mesajında yalnızca ilk cümle kalındır (`ErrorText` `advice`). Storefront'ta hata rengi yoktur; ikon ve çerçeve işaret eder. Admin'de çerçeve ve metin ayrıca `danger` rengindedir. Salt okunur alan `canvas` zeminlidir. Zorunlu olmayan alan "(isteğe bağlı)" ile belirtilir. Seçim, yerel `select`'tir; arama alanı kendi mor gönder butonunu taşır |
| **İskelet** (`Skeleton`) | Blok; koyu panelde `isInverse` | Yüklenen içerikle aynı yüzey (koyu panelin iskeleti de koyudur), ızgara ve yükseklik. Yükseklik tipik içeriğe göredir: panel başlığı `md` altında iki satır; uzun ad veya açıklama farkı kabul edilir. `aria-hidden`, yanında bir `role="status"` metni |
| **Mesaj paneli** (`MessagePanel`) | — | Boş durum, bulunamadı, yetki yok: ikon, başlık, neden, varsa sonraki adım |
| **Hata paneli** (`ErrorPanel`) | `MessagePanel` üstüne kurulu | `role="alert"`; başlık, ne yapılacağı, "Hata kodu", "Destek kodu", "Yeniden dene". Sunucunun metni gösterilmez |
| **Sorgu görünümü** (`QueryView`) | Durum satırı, uyarı satırı | §4'teki durumların tümü ve durum satırı kuralı. Sayfa üstünde 32 px (`mb-8`) boşluk bırakır |
| **Sayfa başlığı** (`PageHeading`) | — | h1, isteğe bağlı bir cümle ve sağda isteğe bağlı eylem (`action`; dar ekranda altta) |
| **Sayfalama** (`Pagination`) | Mobil: önceki, "Sayfa 2 / 11", sonraki. `md`: sayfa numaraları | Bağlantılardır, adres paylaşılabilir. Tek sayfada görünmez. İlk sayfada "Önceki", son sayfada "Sonraki" çerçevesiz düz metindir (`content-muted`, tam kontrast), bağlantı değildir ve yerini korur. Sayfa değişince odak liste başlığına geçer |
| **İçerik yolu** (`Breadcrumb`) | — | Yalnızca detay sayfalarında, tek üst düzey |
| **Fiyat** (`Price`) | `card`, `page` | §3.1 |
| **Tarih** (`DateTime`) | `isShort`: tablolarda "27 Ara 2026 19:43"; tarih ve saat kendi içinde bölünmez | `<time>`; §3.2 |
| **Geri sayım** (`CountdownPanel`, `CountdownLine`) | Birim kutuları (koyu panel), tek satır | §3.3. Süre dolunca panelde etiket ve kutuların yerini aynı yükseklikte tek kutu alır |
| **Ürün karosu** (`ProductTile`) | `sm` 12 px, `md` 16 px, `lg` 20 px harf | Alçak, `canvas` zeminli karo; gölgesiz beyaz çipte ürün adının harfle başlayan ilk iki kelimesinin baş harfleri. Harfler yanındaki fiyattan küçüktür ve aynı listede rozetli rozetsiz aynı yerde durur: karo yer tutar, öne çıkmaz. `aria-hidden` |
| **Katalog kartı** (`CatalogCard`) | `sm` altında yatay satır, üstünde dikey kart | Ad bağlantısı kartın tamamını tıklanabilir yapar; ad dört satırdan uzunsa kısalır, tamamı detaydadır. `action` alanı kart bağlantısının üstünde kalır ve kartın tam genişliğindedir. `sm`'den itibaren aynı satırdaki kartların karo, bilgi ve eylem bölümleri ortak çizgilere oturur (`subgrid`) |
| **Adet alanı** (`QuantityField`, `features/checkout`) | − sayı +, tek hap çerçeve | Butonlar 44 px; sınırda `aria-disabled` (odak kaybolmaz). Elle yazılabilir, hata alanın altında. Kilitliyken `canvas` zeminli |
| **Durum paneli** (`StatePanel`, `features/checkout`) | Koyu (süre işlerken), açık (ikonlu) | h1, açıklama, sağda geri sayım veya eylem. İkon dairesi yalnızca başarıda `accent-soft` / `accent`; bekleyen, süresi dolan ve başarısız durumda `canvas` / `content-muted`. Kontrol kaybolunca odağı h1 alır |
| **İkonlar** (`icons.tsx`) | 24 px ızgara, 1,75 px çizgi | Süs amaçlı, `aria-hidden`; yalnız başına anlam taşımaz |

### 2.1 Admin bileşenleri

`features/admin/components/` altındadır.

- **Kabuk (`AdminLayout`):** Solda menü (ikon + ad; `md`'de 184 px, `lg`'den itibaren 224 px), üstte bar. Seçili bölüm `accent-soft` zeminli ve kalındır (`aria-current`); alt sayfalarda da seçili kalır. `md` altında menü üstte yatay kayan satır olur: seçili öğe ortaya kayar, kenarlardaki solma devamını gösterir.
- **Sayfa başlığı:** Solda h1, sağda tek birincil eylem; `md` altında eylem başlığın altındadır. Kayıt sayısı başlıkta değil, sonucun üstündeki h2'dedir ("24 sipariş", filtrede "Filtreye uyan 3 sipariş"): her zaman ekrandaki sonuca aittir.
- **Liste (`AdminList`):** Filtre paneli, sonuç başlığı, tablo ve sayfalama. Filtre, sıralama ve sayfa **adreste** tutulur. Liste bir tanımla (`ListDefinition`: yol, filtreler, izinli sıralamalar) ve sütunlarla kurulur.
- **Filtre paneli (`FilterPanel`):** Tablonun üstünde, beyaz panelde; görünür etiketler, "Filtrele" ile birlikte uygulanır, "Filtreleri temizle" sonuç başlığının yanındadır. Tarih aralığı birlikte kalır. `md` altında "Filtreler (2 etkin)" butonuyla açılır, alanlar alt alta gelir; tek alanlı panel her zaman açıktır.
- **Tablo (`DataTable`):** Beyaz panel; başlık satırı da beyaz, 12 px `content-muted`, altında `line-strong` çizgi; satırlar arası `line`. `md`'den itibaren tek satırlı kayıt yaklaşık 50 px. Açılan ayrıntı beyaz zeminde, solunda 2 px `accent` çizgiyle satırına bağlıdır. Metin sola, sayı ve tutar sağa hizalı ve `tabular-nums`. Sıralanabilir başlık butondur ve `aria-sort` taşır. İkincil sütunlar `xl`'den itibaren görünür. Satırın sonunda eylem (`sm` buton) ve "Ayrıntılar" (`aria-expanded`) vardır. `md` altında her satır etiket–değer kartına döner: rozet (`isStatus`) başlık satırında, ayrıntı butonu sağ üstte, eylemler 44 px; sayfa yatay kaymaz.
- **Kimlik (`ShortId`, `FullId`):** Tabloda ilk 8 karakter ve `title`; ayrıntıda tamamı, tek tıkla seçilir.
- **Ayrıntı (`Details`, `DetailList`; kayıt sayfasında `FactsPanel`):** Etiket–değer ızgarası (2, `xl`'de 3 sütun; kimlik `lg` altında tam satır) ve ilgili kayıt bağlantıları. Değeri olmayan alan yazılmaz.
- **Durum (`StatusBadge`):** Her durum tek bir Türkçe ad, renk ve ikonla eşlenir (`api/statuses.ts`). `VOIDED` ile `FAILED` ayrı görünür. Overdue `warning` rengi ve "Gecikmiş" metniyle işaretlenir.
- **Dialog (`Dialog`):** Yerel `<dialog>`; en fazla 480 px, mobilde kenarlardan 16 px. Başlık, sonucun açıklaması, "Vazgeç" (`secondary`) ve eylemin fiilini taşıyan buton ("Kampanyayı bitir"). Uzun içerik kayar, butonlar üstten `line` çizgisiyle ayrılır ve görünür kalır. Odak açılınca ilk kontrole, kapanınca tetikleyiciye döner; Esc kapatır, istek sürerken kapatmaz. Yalnızca geri alınamayan işlemlerde ve kısa formlarda kullanılır.
- **Onay dialogu (`ActionDialog`):** Tek istek gönderir; sürerken buton "…yor" der, uzun yanıtta solda durum satırı çıkar. Hata dialogun içinde yazar. Tekrarı kayda bağlı işlemlerde hatadan sonra yalnızca "Kapat" kalır.
- **Görünüm sekmeleri (`ViewTabs`, `FilterTabs`):** Aynı kayıtların hazır görünümlerine giden bağlantılar; seçili olan `accent` alt çizgili ve `aria-current`.
- **Durum açıklaması (`StateNote`):** Satır ayrıntısının en üstünde, `canvas` zeminli; durumun anlamı ve varsa tek eylemi (`md`'den itibaren sağda).
- **Form sayfası (`FormPanel`, `useFormErrors`):** Tek sütun, en fazla 640 px. Hata özeti üstte, beyaz zeminli ve `danger` çerçeveli kutuda (`MESSAGE_BOX`), alan hataları alanda; odak ilk hatalı alana, alan yoksa özete geçer. Girilen veri hatada korunur.
- **Sonuç satırı (`Notice`, `SuccessNotice`), sonuç paneli (`CreatedPanel`):** `success`, `info` veya `warning` çerçeveli ve ikonlu satır ya da formun yerini alan panel; odak oraya geçer.
- **Sayı kartı (Genel bakış):** Etiket, büyük sayı, gerekiyorsa ikonlu kısa durum. İlgi isteyen sayı `warning` / `danger` kenar ve metinle öne çıkar, sıfır soluktur. Kartın tamamı ilgili listeye bağlantıdır. Eğilim oku yalnızca API veriyorsa.
- **Durum paneli (Genel bakış):** Beyaz panelde durum başına bir satır: rozet, sayı, ok; satırın tamamı ilgili listeye bağlantıdır.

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

**Eski veri kuralı:** Ekrandaki başlık, sayı ve boş durum her zaman verinin geldiği isteğe aittir. Önceki sonuç bu yüzden yalnızca sayfa veya sıralama değişirken kalır; arama metni veya filtre değişince yerini iskelet alır. Sorgu tanımında `placeholderData` bunu denetler (`features/storefront/api/products.ts`, `features/admin/api/adminList.ts`).

## 5. Bilinen sapmalar

- `DESIGN.md` moru yalnızca arama butonu ve logoda ister. FlashForge onu bütün birincil eylemlerde ve indirim rozetinde kullanır: erişilebilir, tek anlamlı bir eylem rengi gerekir.
- `DESIGN.md` 9 px metne izin verir; burada alt sınır 12 px'tir.
