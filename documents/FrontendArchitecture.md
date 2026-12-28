# FlashForge — Frontend Architecture

**Doküman durumu:** Taslak / Planlama  
**Sürüm:** 0.3  
**Son güncelleme:** 28.12.2026 (FE-004: rezervasyon ve sipariş; önceki: FE-005)  
**Dokümantasyon dili:** Türkçe

## 1. Amaç

FlashForge frontend'i, aynı backend altyapısını kullanan iki farklı kullanıcı deneyimi sunacaktır:

1. **Storefront:** Kampanyaları ve ürünleri keşfetme, flash sale'e katılma, stok rezervasyonu oluşturma, sipariş ve ödeme simülasyonu sonucunu görüntüleme.
2. **Admin Dashboard:** Ürün/kampanya/stok yönetimi, rezervasyon ve sipariş izleme, ödeme simülasyonu sonuçlarını ve sistem operasyonlarını takip etme.

İki arayüz tek React SPA içinde geliştirilecektir. Ayrı route grupları, layout'lar ve tasarım katmanları kullanılır. Bu karar, iki bağımsız frontend uygulamasının build, deployment ve ortak kod maliyetini ilk sürümde oluşturmadan görsel ve işlevsel ayrım sağlar.

## 2. Tasarım referanslarının değerlendirilmesi

Projeye eklenen tasarım dosyaları şunlardır:

- `DESIGN.md`: Shop alışveriş arayüzünün görsel dilini ve bileşen örneklerini açıklar.
- `theme.css`: Tailwind CSS v4 `@theme` token tanımları içerir (FE-002 ile `frontend/src/styles/` altına taşındı).
- `variables.css`: Aynı tasarımın `:root` CSS custom property tanımlarını içerir.
- `tokens.json`: Renk, font, typography, spacing, radius, shadow ve surface token'larını yapılandırılmış olarak içerir.

Bu dosyalar frontend framework'ünü veya uygulama mimarisini tanımlamaz; görsel tasarım referansıdır.

### 2.1 Storefront görsel dili

Storefront, verilen Shop referansından esinlenecektir:

- Açık ve ferah canvas.
- Beyaz yüzeyler ve yumuşak gölgeler.
- Mor/violet ana marka vurgusu (`#5433eb`).
- Adı ve fiyatı öne çıkaran ürün kartları. API ürün veya kampanya görseli vermez; yerinde nötr, kodla çizilmiş bir karo durur.
- Büyük ama kontrollü border-radius değerleri.
- Pill biçimli arama ve aksiyon kontrolleri.
- Ürünler ve kampanyalar için responsive grid.

Bu bir görsel referanstır; Shop markasının birebir kopyası yapılmayacaktır. FlashForge'un kendi logosu ve metinleri kullanılır.

### 2.2 Admin Dashboard görsel dili

Admin Dashboard, Storefront'un birebir devamı olmayacaktır. Operasyonel kullanım için ayrı tasarlanacaktır:

- Daha kompakt ve bilgi yoğun yerleşim.
- Sabit/katlanabilir sidebar ve üst gezinme alanı.
- Okunabilir tablolar, filtreler, arama ve sayfalama.
- KPI kartları ve gerektiğinde grafikler.
- Durumları anlatan semantic renkler: success, warning, danger ve info.
- Klavye ile kullanılabilir formlar, menüler ve dialog'lar.
- Desktop öncelikli ama tablet ve mobilde temel operasyonları destekleyen responsive davranış.

Storefront'taki “tek doygun vurgu rengi” kuralı Admin Dashboard'a aynen uygulanmayacaktır; operasyonel durum renkleri anlamlı ve tutarlı şekilde kullanılabilir.

### 2.3 Font ve tasarım token'ları

- `DESIGN.md` GT Standard ve Shopify Sans fontlarını referans veriyor; bu font dosyaları yüklenen pakette bulunmuyor.
- Lisanslı font dosyaları temin edilene kadar Inter ve sistem fontları kullanılacaktır.
- Mevcut `theme.css` Tailwind v4 için ana çalışma zamanı tema dosyası olarak baz alınacaktır.
- `variables.css` aynı değerleri tekrar tanımladığı için ikinci bir bağımsız kaynak olarak kullanılmayacaktır. Gerekli özel CSS değişkenleri `theme.css` içine taşınacaktır.
- `tokens.json` tasarım token'larının referans/export dosyası olarak `documents/Design/` altında saklanacaktır. CSS ve JSON değerleri arasında fark oluşursa tema dosyası ve belgelenmiş karar esas alınır; değişiklikler iki dosyaya da yansıtılır. Ad eşlemesi `documents/Design/README.md`'dedir (FE-002).
- Tasarım token'ları Storefront ve Admin için ortak temel token'lar ve arayüze özel semantic token'lar şeklinde ayrıştırılacaktır.

## 3. Teknoloji stack'i

| Katman | Teknoloji | Sorumluluk |
|---|---|---|
| UI | React 19.3.x | Component tabanlı arayüz |
| Dil | TypeScript 7.1.x | Tip güvenliği |
| Build/dev server | Vite 8.4.x | Geliştirme sunucusu ve production build |
| CSS | Tailwind CSS 4.3.x | Utility-first styling ve design tokens |
| Tailwind entegrasyonu | `@tailwindcss/vite` 4.3.x | Vite plugin |
| Routing | React Router 8.5.x | Nested routes ve layout ayrımı |
| Server state | TanStack Query 5.108.x | API verisi, cache, mutation ve polling |
| HTTP | Native Fetch API | Backend API istemcisi |
| Test | Vitest + React Testing Library | Unit ve component testleri |
| E2E test | Playwright 1.66.x | Browser tabanlı kullanıcı akışları |
| Runtime | Node.js 26 LTS | Build araçları |
| Package manager | npm | Paket yönetimi ve lockfile |

Sürüm aileleri 21.12.2026 tarihinde kontrol edilmiştir. Tam patch sürümleri frontend kurulumu sırasında `package-lock.json` ile sabitlenecektir.

## 4. Uygulama mimarisi

### 4.1 Tek uygulama, iki route alanı

Önerilen route yapısı:

```text
/
├── /                         Storefront ana sayfa
├── /login                    Giriş (müşteri ve admin)
├── /products                 Ürün listesi (arama, sıralama)
├── /products/:productId      Ürün detay sayfası
├── /campaigns/:campaignId    Flash sale kampanya sayfası
├── /reservations/:reservationId  Rezervasyon ve sipariş onayı (giriş gerekir)
├── /orders                   Siparişlerim (giriş gerekir)
├── /orders/:orderId          Sipariş ve ödeme durumu (giriş gerekir)
│
└── /admin                    Admin Dashboard
    ├── /dashboard            Operasyon özeti
    ├── /products             Satıştaki ürünler; /all bütün ürünler, /new yeni, /:productId düzenleme
    ├── /campaigns            Bütün kampanyalar (taslak ve bitmiş dahil); /new taslak, /:campaignId yönetim
    ├── /inventory            Stok listesi ve stok düzeltme
    ├── /reservations         Rezervasyon takibi
    ├── /orders               Sipariş takibi
    ├── /payments             Ödeme kayıtları; "Sonucu belirsiz" ve "Gecikmiş" görünümleri, "Mutabakatı tetikle"
    └── /events               Outbox/event işlem geçmişi; "Yeniden denenecek" ve "İşlenemeyen" görünümleri, "Yeniden işle" (replay)
```

Admin ekranları FE-005'te kodlandı (`documents/Design/AdminScreens.md`). Rezervasyon ve sipariş FE-004'te kodlandı (`documents/Design/StorefrontScreens.md` §7 – §10): adet ve "Rezerve et" kampanya sayfasındadır, ayrı bir `/checkout` adresi yoktur. İki kaydın adresi kalıcıdır. Siparişler "Siparişlerim" sayfasında listelenir (28.12.2026); rezervasyon listesi veren endpoint yoktur.

Route isimleri API ve ürün gereksinimleri netleşirken değiştirilebilir. Admin sayfalarının varlığı, her işlemin mutlaka MVP'de tamamlanacağı anlamına gelmez; `ProjectToDoList.md` kapsamı belirleyecektir.

### 4.2 Layout ayrımı

- `StorefrontLayout`: Storefront header/navigation, ana içerik alanı ve footer.
- `AdminLayout`: Yan menü (mobilde kayan satır), üst bar, ana içerik alanı.
- Ortak `AppProviders`: Router, TanStack Query ve gerekli global provider'lar.
- Her iki layout aynı API istemcisini ve ortak temel UI yardımcılarını kullanır; görsel bileşenleri ihtiyaçlarına göre ayrı tutulur.

### 4.3 Önerilen klasör yapısı

```text
frontend/
├── public/
├── src/
│   ├── app/
│   │   ├── router.tsx
│   │   ├── providers.tsx
│   │   ├── pages/              # İki alanda ortak 404 ve hata sayfaları
│   │   └── layouts/
│   │       ├── StorefrontLayout.tsx
│   │       └── AdminLayout.tsx
│   │
│   ├── features/
│   │   ├── storefront/
│   │   │   ├── pages/
│   │   │   ├── components/
│   │   │   ├── hooks/
│   │   │   └── api/
│   │   ├── checkout/           # Rezervasyon formu, rezervasyon ve sipariş sayfaları
│   │   └── admin/
│   │       ├── pages/
│   │       ├── components/
│   │       └── api/            # Liste tanımları, durum adları, yazma istekleri
│   │
│   ├── shared/
│   │   ├── api/
│   │   │   ├── client.ts
│   │   │   ├── errors.ts
│   │   │   ├── serverClock.ts  # Sunucu saati tahmini (§5.4)
│   │   │   └── types.ts
│   │   ├── components/         # Alanlar arası bileşenler (DesignSystem.md §2)
│   │   ├── hooks/              # useIdempotentRequest, useSingleMutation (§6.2)
│   │   └── lib/                # Para, tarih, süre gibi saf fonksiyonlar; kullanıcı deposu (§5.2)
│   │
│   ├── styles/
│   │   ├── index.css           # Giriş: Tailwind + theme.css, temel stiller
│   │   └── theme.css           # Tek token kaynağı (alan token'ları dahil)
│   │
│   └── main.tsx
│
├── tests/                      # Vitest: ortak kurulum ve sahte backend
├── e2e/
│   ├── support/                # Gerçek backend için API istemcisi ve Admin yardımcıları
│   ├── tests/                  # Playwright E2E testleri (TEST-007)
│   └── visual/                 # Ekran görüntüsü kataloğu (npm run visual:capture)
├── package.json
├── package-lock.json
├── playwright.config.ts
├── tsconfig.json
└── vite.config.ts
```

Özellik bazlı klasörleme tercih edilir. Bir feature'a ait sayfa, bileşen, hook ve API kodu mümkün olduğunca kendi feature klasöründe tutulur. Çok erken aşamada aşırı genel `components` veya `utils` klasörleri oluşturulmaz. Testler, test ettikleri kodun yanındadır; klasörler ilk dosyalarıyla birlikte açılır.

## 5. State ve veri akışı

### 5.1 Server state

Aşağıdaki veriler backend tarafından yönetilir ve TanStack Query ile alınır:

- Ürün ve kampanya bilgileri.
- Anlık stok/available quantity bilgisi.
- Rezervasyon kayıtları ve durumları.
- Sipariş detayları ve sipariş geçmişi.
- Ödeme simülasyonu sonuçları.
- Admin operasyon metrikleri.

Mutation sonrasında ilgili query key'leri invalidate edilir. Admin dashboard'daki canlıya yakın veriler için yalnızca gerekli ekranlarda sınırlı polling kullanılacaktır; her endpoint sürekli sorgulanmayacaktır.

### 5.2 Client/UI state

Modal açık/kapalı durumu, seçili filtre, geçici form değerleri ve sekme seçimi gibi state React'in yerleşik state/context API'leriyle yönetilir.

**Tarayıcı deposu:** `localStorage`'da yalnızca kolaylık bilgisi ve yalnızca `shared/lib/userStorage.ts` üzerinden tutulur; her şey kullanıcı değişince silinir (§6.1). Şu an hiçbir ekran `localStorage`'a yazmaz: Admin'in son açtığı kampanyalar, `GET /admin/campaigns` eklenince kaldırıldı (28.12.2026); eski sürümün bıraktığı kayıt da kullanıcı değişince silinir. Kişisel veri, ad veya token yazılmaz. Aynı dosya `sessionStorage`'da yalnızca sonucu bilinmeyen rezervasyon isteğini tutar (§6.2).

İlk sürümde Redux veya Zustand kullanılmaz. Global state ihtiyacı kanıtlanırsa ayrıca değerlendirilir.

### 5.3 HTTP/API istemcisi

- Browser'ın yerleşik `fetch` API'si kullanılacaktır.
- Ortak API client; base URL, JSON serialization/deserialization, timeout/cancellation, hata parse etme ve correlation/request ID taşıma sorumluluklarını üstlenecektir.
- API response tipleri merkezi ve açık tanımlanacaktır.
- API sözleşmesi Spring Boot tarafında OpenAPI ile yayımlanacaktır.
- API şeması kararlı hâle gelince TypeScript tip üretimi için güncel ve bakımı sürdürülen araçlar yeniden değerlendirilecektir.
- `openapi-typescript` şu an otomatik kod üretimi için seçilmemiştir; proje bakım moduna alındığını duyurduğu için yeni projede doğrudan bağımlılık yapılmayacaktır.

### 5.4 Para ve zaman

Biçimler `documents/Design/DesignSystem.md` §3'tedir. Teknik kurallar:

- **Para:** API tutarı ondalık string gönderir ve string kalır (`DecimalString`). `Intl.NumberFormat('tr-TR')` string'i doğrudan alır; tutar hiçbir yerde JavaScript sayısına çevrilmez. Girişte `1.299,90` yalnızca metin olarak `1299.90`'a çevrilir (`parseAmount`); `1299.90` belirsiz olduğu için reddedilir. İndirim yüzdesi `BigInt` ile tam hesaplanır ve aşağı yuvarlanır (`shared/lib/money.ts`).
- **Tarih:** API UTC gönderir; `tr-TR` biçiminde ve kullanıcının saat diliminde gösterilir. `datetime-local` alanları kullanıcının diliminde okunur, API'ye ve adrese ISO anı gider.
- **Kalan süre:** `startsAt`, `endsAt` ve `expiresAt` ile **sunucu saatinden** hesaplanır. İstemci saati yanlış olabilir; API istemcisi her yanıtın `Date` header'ıyla sunucu saatini tahmin eder (`shared/api/serverClock.ts`). Tahmin sunucudan ileri gitmez, bu yüzden sayaç erken bitmez. Cihaz saati ileri atlarsa sayaç, tahmini düzelten ilk yanıtla kaldığı yerden sürer.
- **Durum:** `effectiveStatus` her zaman sunucudan gelir. Sayaç sıfıra inince veri yeniden istenir; yeni durum gelene kadar arayüz sürenin dolduğunu ve durumun güncellendiğini yazar, kendisi durum üretmez.
- **Yenileme (rezervasyon):** Süre dolunca durum değişene kadar 2 sn, 30 sn sonra 15 sn arayla.
- **Yenileme (kampanya):** Kampanya sorguları yalnızca başlangıç ve bitiş anında yeniden istenir (durum değişene kadar 2 sn, hatadan sonra 15 sn arayla). Sürekli polling yoktur.

### 5.5 Liste adresi

Arama, sıralama ve sayfa adreste tutulur (`/products?q=…&sort=unitPrice,desc&page=2`): bağlantı paylaşılabilir, geri tuşu çalışır. Adreste sayfa 1'den, API'de 0'dan başlar. Varsayılan değer adrese yazılmaz; geçersiz değer varsayılana düşer. Sayfa veya sıralama değişirken önceki sonuç ekranda kalır; arama veya filtre değişince kalmaz, çünkü sayısı ve ürünleri yeni aramaya ait değildir (`DesignSystem.md` §4). Admin listeleri de bu kuralları kullanır: her liste bir `ListDefinition` ile tanımlanır (`features/admin/api/adminList.ts`), filtreler adreste API adlarıyla durur (`/admin/payments?status=UNKNOWN&overdue=true`), listeler birbirine bu adreslerle bağlanır.

## 6. Güvenlik sınırları

- **Route guard'lar** (Admin dahil) yalnızca kullanıcı deneyimi içindir. Gerçek authentication ve authorization Spring Boot backend'de uygulanır.
- **Admin endpoint'leri** `ADMIN` rolü olmadan erişilemez.
- **Gizli bilgi:** Frontend bundle'ına gizli anahtar veya backend secret konmaz. `VITE_` ile başlayan ortam değişkenleri public kabul edilir.
- **HTTPS:** Production ortamında HTTPS kullanılır.

### 6.1 Oturum ve CSRF (ADR-012 — Accepted)

- **Origin:** Frontend ve API aynı origin'den sunulur (Vite dev proxy / production reverse proxy). CORS kullanılmaz.
- **Oturum cookie'si:** `HttpOnly`'dir; JavaScript tarafından okunamaz. Token localStorage veya sessionStorage'a yazılmaz.
- **CSRF:**
  - Uygulama açılışında ve girişten önce `GET /api/v1/auth/csrf` çağrılır.
  - API istemcisi, durum değiştiren her istekte (POST, PUT, PATCH, DELETE) `XSRF-TOKEN` cookie değerini `X-XSRF-TOKEN` header'ına koyar.
  - Giriş ve çıkıştan sonra token yenilenir.
- **Fetch ayarı:** `credentials: 'same-origin'`.
- **`401 AUTHENTICATION_REQUIRED`:** Kullanıcı `/login` sayfasına, dönüş adresiyle birlikte yönlendirilir.
- **`403 CSRF_TOKEN_INVALID`:** CSRF token'ı bir kez yenilenir ve istek bir kez tekrarlanır. Tekrar başarısız olursa hata gösterilir.
- **Dönüş adresi:** `returnTo` yalnızca uygulama içi bir path olabilir; diğer değerler yok sayılır ve role göre ana sayfaya gidilir (FE-007).
- **Kullanıcı değişimi:** Giriş, çıkış veya oturum sonunda önbellekteki bütün sorgu verisi ve kullanıcı deposu (§5.2) silinir. Tek istisna, sonucu bilinmeyen rezervasyonun anahtarıdır (§6.2). Admin bileşenleri yeni kullanıcı için baştan kurulur. Mutation başarı işleyicileri yanıtı doğrudan önbelleğe yazmaz (FE-007, `userData.ts`).
- **Mevcut kullanıcı:** `GET /api/v1/auth/me` TanStack Query ile alınır. Rol bilgisi yalnızca menü ve route görünürlüğü için kullanılır.

### 6.2 Idempotency ve tekrar denemeler

- **Anahtar üretimi:** `POST /reservations`, `POST /orders` ve stok düzeltme için `Idempotency-Key`, **kullanıcı eylemi başladığında bir kez** üretilir (`crypto.randomUUID()`). Anahtar ilgili mutation state'inde tutulur.
- **Aynı eylemin tekrarı:** Ağ hatası, timeout veya `503 SERVICE_BUSY` sonrası tekrar, **aynı anahtarla** yapılır.
  - `503` yanıtında `Retry-After` süresi beklendikten sonra en fazla 2 otomatik tekrar yapılır; sonrasında "Tekrar dene" butonu gösterilir.
  - TanStack Query'nin genel mutation retry'ı kapalıdır; tekrarlar bu kurala göre yönetilir.
- **Yeni anahtar:** Yalnızca kullanıcı yeni bir eylem başlattığında üretilir (ör. farklı bir ürün veya miktar seçtiğinde).
- **`409 IDEMPOTENCY_KEY_REUSED`:** Bu bir frontend hatasıdır. Kullanıcıya genel hata gösterilir ve correlation ID loglanır.
- **Uygulama (`shared/hooks/useIdempotentRequest.ts`):** Üç istek de bu hook'u kullanır; anahtar başka yerde üretilmez.
  - `submit(içerik)` istek sürerken etkisizdir; çift tıklama tek eylemdir.
  - Yol ve gövde eylem başlarken saklanır; her tekrar bunları gönderir. Sayfa bu arada başka bir kaydı gösterse de anahtar ile gövde ayrışmaz.
  - Sonuç belirsizken (`isOutcomeUnknown`: ağ hatası, timeout, `5xx`) aynı içerik aynı anahtarla gider. Başka içerik, kesin ret (`4xx`) veya başarı sonrası yeni anahtar üretilir.
  - `401` ve `403` yalnızca o isteği reddeder: aynı eylemin önceki isteği yanıtsız kaldıysa sonuç hâlâ belirsizdir ve hook anahtarı korur.
  - **Oturum bitişi (`401`):** Rezervasyonun anahtarı sekmede kalır. Aynı müşteri yeniden giriş yapınca form "Yeniden dene" ile aynı anahtarı gönderir ve backend ilk rezervasyonu döndürür. Backend anahtarı oturuma değil kullanıcıya bağlar (ADR-007 §1), bu yüzden yeni oturumda da geçerlidir.
  - `Idempotent-Replayed: true` başarıdır (`data.isReplayed`).
  - Kullanıcı değişirse tekrar gönderilmez; yeni oturumda kullanıcının gönderdiği aynı içerik yeni bir eylemdir.
  - Sayfadan ayrılan kullanıcının geç gelen yanıtı işlenmez: onu başka sayfadan çekip götürmez.
  - `409 IDEMPOTENCY_KEY_REUSED` correlation ID ile konsola yazılır.
- **Sayfadan ayrılıp dönme (rezervasyon):** Müşterinin rezervasyon listesi yoktur; yanıtı görülmeyen bir rezervasyon başka yoldan bulunamaz ve limitini tutar. Bu yüzden anahtar ve adet `sessionStorage`'da kullanıcı, kampanya ve ürün başına tutulur (`remember`). Kullanıcı kimliği hem depo adında hem kaydın içindedir; ikisi de o anki kullanıcıyla eşleşmezse kayıt yok sayılır; dönüşte form aynı eylemi "Yeniden dene" ile sürdürür.
  - Sekmeye özeldir: iki sekmedeki iki tıklama iki ayrı eylemdir. Sayfa yenilenince kalır, sekme kapanınca gider.
  - Son gönderimden 30 dakika sonra geçersizdir (rezervasyonun en uzun süresi). Otomatik tekrarlar da sayılır; silinmiş kaydı geri getirmezler.
  - Silinir: başarıda, kesin rette, açık çıkışta (diğer sekmelerde de) ve başka bir kullanıcı girince. Kendiliğinden biten oturumda silinmez.
  - **Bilinen sınır:** Yanıt kaybolduktan sonra sekme kapanır veya müşteri başka bir cihazdan devam ederse anahtar yoktur; yeni istek ikinci bir rezervasyon oluşturabilir. Etkisini müşteri limiti ve rezervasyon süresi sınırlar.
  - **Bilinen sınır:** Başka bir sekmede farklı bir müşteri giriş yaparsa, bu sekme değişikliği öğrenene kadar (`/auth/me` yanıtı) yoldaki tekrar yeni müşterinin oturumuyla gidebilir. Aralık kısadır; tam çözüm backend'in beklenen kullanıcıyı doğrulamasını gerektirir.
  - Sipariş için gerekmez: `GET /reservations/{id}` siparişin oluşup oluşmadığını söyler ve sunucu ikinci siparişi reddeder.
  - Saklanan eylem dönüşteki ilk gönderimle biter: kesin ret gelirse form normale döner ve sonraki gönderim yeni anahtar alır.
- **Başarıdan sonra:** Rezervasyon formu, sonraki sayfa açılana kadar yeni gönderimi kabul etmez. Geri dönülünce form yenidir.
- **Eski replay yanıtı:** `POST` yanıtından yalnızca kimlik kullanılır; durum her zaman `GET` ile okunur.
  - Arayüz sonucun bilinmediğini ve yeniden denemenin güvenli olduğunu yazar.
- **Anahtarsız yazma istekleri** (`shared/hooks/useSingleMutation.ts`): Ürün, kampanya ve teklif istekleri otomatik tekrarlanmaz. Sonuç belirsizse mesaj, yeniden göndermenin etkisini söyler. API kampanya oluşturmada anahtar almadığı için ikinci bir taslak oluşabilir.
- **Sipariş yanıtı kaybolursa:** `GET /reservations/{id}` çağrısının döndürdüğü `orderId` alanından sipariş bulunur.

### 6.3 Ödeme durumu gösterimi

| `paymentStatus` | Kullanıcı mesajı | Davranış |
|---|---|---|
| `PENDING` | "Ödeme işleniyor" | Sınırlı polling: 2, 5, 10 sn; 3 dakika sonra durur ve "Yenile" butonu çıkar |
| `UNKNOWN` | "Ödeme doğrulanıyor; bu işlem birkaç dakika sürebilir" | 15 sn'de bir polling ve "Yenile"; kullanıcı sayfadan ayrılabilir |
| `SUCCEEDED` | "Sipariş onaylandı" | Polling durur |
| `FAILED` / `VOIDED` | "Ödeme tamamlanamadı, ücret alınmadı" | Polling durur; "Kampanyaya dön" aksiyonu |

Admin ödeme listesi `VOIDED` ile `FAILED` durumlarını ayrı gösterir. Overdue kayıtlar (deadline'ı geçmiş `UNKNOWN`) uyarı rengi ve metinle işaretlenir.

## 7. Hata, yüklenme ve boş durumları

Her API destekli sayfa en az şu durumları tasarlamalıdır:

- Initial loading.
- Empty state.
- Success state.
- Validation error.
- API/network error.
- Permission denied.
- Retry edilebilir geçici hata.

Kullanıcıya teknik stack trace gösterilmez. Admin tarafında gerekli hata ayrıntıları yetkili kullanıcıya, güvenli şekilde ve correlation ID ile sunulabilir.

## 8. Responsive ve erişilebilirlik ilkeleri

- Storefront mobile-first yaklaşımıyla tasarlanır.
- Admin Dashboard desktop-first olabilir; temel izleme ve önemli aksiyonlar tablet/mobilde kullanılabilir olmalıdır.
- Form alanlarının görünür label'ı olmalıdır.
- Etkileşimli bileşenler klavye ile kullanılabilmelidir.
- Renk tek başına durum anlatmak için kullanılmamalı; metin/ikon ile desteklenmelidir.
- Kontrast, focus görünümü ve semantic HTML kontrol edilir.

## 9. Test stratejisi

| Test seviyesi | Araç | Kapsam |
|---|---|---|
| Unit | Vitest | Formatlama, hesaplama, yardımcı fonksiyonlar ve saf iş kuralları |
| Component | Vitest + React Testing Library | Formlar, hata/boş/yüklenme durumları ve kullanıcı etkileşimleri |
| E2E | Playwright | Storefront satın alma/rezervasyon akışı ve temel admin akışları |
| API integration | Backend Testcontainers testleri; frontend E2E ile birlikte | Gerçek Spring Boot + PostgreSQL entegrasyonu |

Öncelikli E2E senaryoları:

1. Kullanıcı kampanyayı açar ve stok varken rezervasyon başlatır.
2. Rezervasyon süresi/ödeme akışı tamamlanır ve sipariş sonucu görüntülenir.
3. Stok tükendiğinde kullanıcıya doğru sonuç gösterilir.
4. Aynı idempotent satın alma isteği yinelendiğinde frontend tekil işlem sonucunu doğru görüntüler.
5. Yetkisiz kullanıcı Admin route'una erişemez; backend de ilgili endpoint'i reddeder.
6. Admin stok, rezervasyon ve sipariş listelerini görüntüleyebilir.
7. Müşteri giriş yapar; oturum düşünce giriş sayfasına yönlendirilir; CSRF token'ı olmadan yapılan istek reddedilir.
8. Admin overdue ödemeyi görür ve mutabakatı tetikler.

## 10. İlk sürümde kapsam dışında tutulacak frontend özellikleri

- Ayrı ayrı deploy edilen iki frontend uygulaması.
- Server-side rendering veya Next.js.
- Redux/Zustand gibi ek global state aracı.
- WebSocket/SSE ile gerçek zamanlı güncelleme.
- Büyük bir UI component framework'ü.
- Gelişmiş chart/table kütüphaneleri (gereksinim oluşana kadar).
- Çoklu dil altyapısı: arayüz yalnızca Türkçedir (§11).

## 11. Açık kararlar

| Konu | Geçici yaklaşım | Durum |
|---|---|---|
| Arayüz dili | Türkçe; tek dil, çoklu dil altyapısı yok | ACCEPTED (27.12.2026, proje sahibinin genel onayıyla) |
| Authentication | Session cookie + CSRF header, aynı origin (§6.1, ADR-012) | ACCEPTED |
| Idempotency anahtarı | Eylem başına bir UUID; tekrarlarda aynı anahtar (§6.2) | PROPOSED; FE-004 ve FE-005'te uygulandı |
| API tip üretimi | İlk aşamada typed API client; OpenAPI sonrası yeniden değerlendirme | PENDING |
| Gelişmiş tablo bileşeni | Gereksinim oluşursa TanStack Table | DEFERRED |
| Gerçek zamanlı Admin verisi | İlk aşamada kontrollü polling | ACCEPTED for MVP |

## 12. Design source files

Önerilen dosya yerleşimi:

```text
documents/
└── Design/
    ├── DESIGN.md             # Storefront görsel referansı
    ├── DesignBrief.md        # Tasarım özeti ve yönü
    ├── DesignSystem.md       # Token anlamları, bileşenler, içerik kuralları
    ├── StorefrontScreens.md  # Storefront ekranları ve durumları
    ├── AdminScreens.md       # Admin ekranları ve durumları
    └── tokens.json           # Kaynak token referansı

frontend/
└── src/
    └── styles/
        ├── index.css      # Giriş: Tailwind + theme.css, temel stiller
        └── theme.css      # Tailwind v4 çalışma zamanı token kaynağı; Storefront ve Admin alan token'ları
```

`variables.css` içindeki gerekli değişkenler `theme.css` ile birleştirilir; iki ayrı CSS token kaynağı olarak yüklenmez.

## 13. Resmî kaynaklar

- [React Versions](https://react.dev/versions)
- [Vite Releases](https://vite.dev/releases)
- [Tailwind CSS — Install with Vite](https://tailwindcss.com/docs/installation/using-vite)
- [React Router Changelog](https://reactrouter.com/changelog)
- [TanStack Query](https://tanstack.com/query/latest)
- [TypeScript 7.1 Announcement](https://devblogs.microsoft.com/typescript/announcing-typescript-7-1/)
- [Node.js Release Schedule](https://nodejs.org/en/about/previous-releases)
- [Vitest Releases](https://vitest.dev/releases)
- [React Testing Library](https://testing-library.com/docs/react-testing-library/intro/)
- [Playwright](https://playwright.dev/)
- [Tailwind CSS Theme Variables](https://tailwindcss.com/docs/theme)

---

**Not:** Bu doküman planlama kararıdır. Kodlama öncesinde Vite + React + TypeScript + Tailwind v4 başlangıç uygulaması oluşturularak build ve test komutları doğrulanmalıdır.
