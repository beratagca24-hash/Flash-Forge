# FlashForge — Tasarım Referansları ve Token Kaynakları

**Son güncelleme:** 27.12.2026 (FE-005: Admin ekranları; önceki: FE-003)
**İlgili kararlar:** `FrontendArchitecture.md` §2.3 ve §12, ADR-004

Bu klasör frontend'in tasarım belgelerini ve görsel referansını tutar. Buradaki hiçbir dosya frontend mimarisini veya framework seçimini belirlemez.

## Dosyalar ve rolleri

| Dosya | Rol | Uygulama tarafından yüklenir mi? |
|---|---|---|
| `DesignBrief.md` | Tasarım özeti ve yönü: kullanıcılar, ton, yerleşim modeli, reddedilen seçenekler | Hayır |
| `DesignSystem.md` | **Storefront ve Admin için geçerli kurallar:** token rolleri, bileşenler ve durumları, para/tarih/süre/dil kuralları | Hayır |
| `StorefrontScreens.md` | Storefront ekranları: içerik, 360/768/1280 yerleşimi, durumlar, ekran görüntüsü kataloğu | Hayır |
| `AdminScreens.md` | Admin ekranları: içerik, 360/768/1280 yerleşimi, durumlar, ekran görüntüsü kataloğu | Hayır |
| `DESIGN.md` | Storefront için görsel stil referansı (renk rolleri, bileşen örnekleri, yapılacaklar ve yapılmayacaklar) | Hayır |
| `tokens.json` | **Kaynak token:** token'ların araçtan bağımsız, yapılandırılmış referans/export dosyası | Hayır |
| `frontend/src/styles/theme.css` (bu klasörde değil) | **Çalışma zamanı token'ı:** Tailwind CSS v4 `@theme` tanımları; frontend temasının tek kaynağı | Evet |
| `variables.css` | Aynı değerlerin `:root` ile yazılmış eski export'u; yalnızca referans | **Hayır, hiçbir zaman** |

`DESIGN.md` ile `DesignSystem.md` ayrılırsa `DesignSystem.md` geçerlidir; bilinen sapmalar orada (§5) yazılıdır.

## Kaynak token ile çalışma zamanı token'ı arasındaki fark

- **Kaynak token (`tokens.json`)** tasarım değerini ve anlamını kaydeder (`$value`, `$type`, `$description`). Tasarım araçlarıyla değişim ve karşılaştırma içindir; build'e girmez.
- **Çalışma zamanı token'ı (`theme.css`)** tarayıcıya ulaşan değerdir. Tailwind v4, `@theme` içindeki her değişkenden hem CSS değişkeni hem utility sınıfı üretir (ör. `--color-canvas-mist` → `bg-canvas-mist`).
- **Değer farkı oluşursa** `theme.css` ve belgelenmiş karar geçerlidir. Bir tasarım değeri değiştiğinde değişiklik aynı commit'te `tokens.json`'a da yazılır (adlar farklıdır; aşağıdaki eşlemeye bakın).

## `variables.css` neden yüklenmez?

1. `theme.css` ile aynı renk, tipografi, spacing, radius ve gölge değerlerini tekrar tanımlar. İkisi birden yüklenirse hangi değerin geçerli olduğu yükleme sırasına bağlı kalır ve değerler sessizce ayrışabilir.
2. `:root` tanımları Tailwind utility'si üretmez; `@theme` ise hem utility'yi hem CSS değişkenini üretir. İkinci dosyanın ek bir faydası yoktur.
3. Yalnızca bu dosyada bulunan değişkenler (font ağırlıkları, sayfa genişliği, bölüm aralığı, adlandırılmış radius'lar, yüzeyler) FE-002'de gerektiği kadar `theme.css`'e taşındı (aşağıdaki eşleme).

## Marka ve font kuralı

`DESIGN.md`, başka bir uygulamanın arayüzünden çıkarılmış bir **stil referansıdır**. FlashForge o markanın kopyası değildir.

- **Kullanılabilir:** renk, radius, spacing, gölge ve tipografi ölçeği değerleri; genel yerleşim ilkeleri.
- **Kullanılmaz:** o markanın adı, logosu, wordmark'ı, görselleri, metinleri ve ticari fontları (GT Standard, Shopify Sans). Referans dosyalarındaki marka adlı token'lar (`shop-violet`, `gt-standard`, `shopify-sans`) çalışma zamanı temasında bu adlarla yer almaz; nötr adlar kullanılır.
- **Font:** `DESIGN.md`'nin belirttiği ikame kullanılır: `Inter, system-ui, -apple-system, ...`. Font dosyası indirilmez ve repository'ye eklenmez; Inter kullanıcının sisteminde yoksa sistem fontu görünür.
- **Kimlik:** Uygulamanın adı ve görünen kimliği yalnızca "FlashForge"dur.

## Çalışma zamanı teması (FE-002)

`theme.css` bu klasörden `frontend/src/styles/theme.css`'e **taşındı**. Kopya kalmadığı için iki tema dosyası arasında senkron kuralı gerekmez. Dosya üç katmandır:

1. **Temel token'lar** (`@theme`): iki alanın paylaştığı ham değerler.
2. **Alan token'ları** (`--area-*`): bir rolün Storefront'taki ve Admin'deki karşılığı; layout kökündeki `data-area` ile seçilir.
3. **Semantic utility'ler** (`@theme inline`): `bg-surface`, `text-content`, `border-line`, `bg-accent`, `text-title`, `rounded-control`, `text-danger` vb. Sayfalar bunları kullanır.

**Referans adı → çalışma zamanı adı**

| Referans (`tokens.json`, `variables.css`) | Çalışma zamanı (`theme.css`) |
|---|---|
| `shop-violet` | `--color-brand-violet` |
| `violet-deep`, `violet-mist`, `display` (FE-003'te eklendi; referansta yoktur) | `--color-violet-deep`, `--color-violet-mist`, `--text-display` |
| `gt-standard`, `shopify-sans` | `--font-sans` (Inter, ardından sistem fontları) |
| `leading-*` | `--text-*--line-height` |
| `spacing-N` (px) | Tailwind'in sayısal utility'leri: N / 4 (ör. 16px → `p-4`) |
| `radius-md / lg / xl / 2xl` | `--radius-4 / 8 / 11 / 17` |
| `radius-2xl-2 / 2xl-3 / 3xl / 3xl-2 / full` | `--radius-20 / 23 / 28 / 32 / pill` |
| `shadow-sm / sm-2 / lg / lg-2` | `--shadow-control / card / floating / accent` |
| `page-max-width`, `section-gap`, `element-gap` | `--container-page`, `--spacing-section`, `--spacing-element` |
| Adlandırılmış radius'lar | `rounded-control`, `rounded-panel` |
| `surface-canvas`, `surface-surface` | `--area-canvas`, `--area-surface` |

Taşınmayanlar: `card-padding` (değeri 0), `surface-elevated-card` (surface ile aynı), `surface-accent-product-image` (kullanan ekran yok), font ağırlıkları (Tailwind'de var). Tailwind'in kendi renk, metin boyutu, radius ve gölge adları kapatıldı; `rounded-md` veya `text-sm` gibi sınıflar CSS üretmez.

**Kontrol:** `frontend/src/styles/theme.test.ts` (`npm test`) tek kaynak kuralını, `variables.css`'in yüklenmediğini, marka/font adlarının bulunmadığını ve WCAG AA kontrastlarını doğrular.

## Kapsam

`DESIGN.md` Storefront içindir. Admin Dashboard aynı temel token'ları paylaşır, ancak daha kompakt yerleşim ve durum renkleri (success, warning, danger, info) için kendi semantic token'larını kullanır (`FrontendArchitecture.md` §2.2).
