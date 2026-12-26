# FlashForge — Tasarım Referansları ve Token Kaynakları

**Son güncelleme:** 27.12.2026 (PL-003)
**İlgili kararlar:** `FrontendArchitecture.md` §2.3 ve §12, ADR-004

Bu klasör frontend'in görsel referansını tutar. Buradaki hiçbir dosya frontend mimarisini veya framework seçimini belirlemez.

## Dosyalar ve rolleri

| Dosya | Rol | Uygulama tarafından yüklenir mi? |
|---|---|---|
| `DESIGN.md` | Storefront için görsel stil referansı (renk rolleri, bileşen örnekleri, yapılacaklar ve yapılmayacaklar) | Hayır |
| `tokens.json` | **Kaynak token:** token'ların araçtan bağımsız, yapılandırılmış referans/export dosyası | Hayır |
| `theme.css` | **Çalışma zamanı token'ı:** Tailwind CSS v4 `@theme` tanımları; frontend temasının tek kaynağı | Evet (FE-002 ile) |
| `variables.css` | Aynı değerlerin `:root` ile yazılmış eski export'u; yalnızca referans | **Hayır, hiçbir zaman** |

## Kaynak token ile çalışma zamanı token'ı arasındaki fark

- **Kaynak token (`tokens.json`)** tasarım değerini ve anlamını kaydeder (`$value`, `$type`, `$description`). Tasarım araçlarıyla değişim ve karşılaştırma içindir; build'e girmez.
- **Çalışma zamanı token'ı (`theme.css`)** tarayıcıya ulaşan değerdir. Tailwind v4, `@theme` içindeki her değişkenden hem CSS değişkeni hem utility sınıfı üretir (ör. `--color-canvas-mist` → `bg-canvas-mist`).
- **Değer farkı oluşursa** `theme.css` ve belgelenmiş karar geçerlidir. Bir token değeri değiştiğinde değişiklik aynı commit'te iki dosyaya da yazılır.

## `variables.css` neden yüklenmez?

1. `theme.css` ile aynı renk, tipografi, spacing, radius ve gölge değerlerini tekrar tanımlar. İkisi birden yüklenirse hangi değerin geçerli olduğu yükleme sırasına bağlı kalır ve değerler sessizce ayrışabilir.
2. `:root` tanımları Tailwind utility'si üretmez; `@theme` ise hem utility'yi hem CSS değişkenini üretir. İkinci dosyanın ek bir faydası yoktur.
3. Yalnızca bu dosyada bulunan değişkenler (font ağırlıkları, sayfa genişliği, bölüm aralığı, adlandırılmış radius'lar, yüzeyler) gerekli oldukça FE-002 kapsamında `theme.css`'e taşınır.

## Marka ve font kuralı

`DESIGN.md`, başka bir uygulamanın arayüzünden çıkarılmış bir **stil referansıdır**. FlashForge o markanın kopyası değildir.

- **Kullanılabilir:** renk, radius, spacing, gölge ve tipografi ölçeği değerleri; genel yerleşim ilkeleri.
- **Kullanılmaz:** o markanın adı, logosu, wordmark'ı, görselleri, metinleri ve ticari fontları (GT Standard, Shopify Sans). Referans dosyalarındaki marka adlı token'lar (`shop-violet`, `gt-standard`, `shopify-sans`) çalışma zamanı temasına bu adlarla taşınmaz; FE-002'de nötr adlar verilir.
- **Font:** `DESIGN.md`'nin belirttiği ikame kullanılır: `Inter, system-ui, -apple-system, ...`. Font dosyası indirilmez ve repository'ye eklenmez; Inter kullanıcının sisteminde yoksa sistem fontu görünür.
- **Kimlik:** Uygulamanın adı ve görünen kimliği yalnızca "FlashForge"dur.

## Kapsam

`DESIGN.md` Storefront içindir. Admin Dashboard aynı temel token'ları paylaşır, ancak daha kompakt yerleşim ve durum renkleri (success, warning, danger, info) için kendi semantic token'larını kullanır (`FrontendArchitecture.md` §2.2).
