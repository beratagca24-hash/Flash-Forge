# FlashForge — Ajan Kuralları

Bu depoda çalışan her ajan için geçerlidir. Kodlama ve Git kuralları: `documents/ProjectRules.md`.

## Test ve doğrulama GitHub Actions'ta (29.12.2026, proje sahibinin kararı)

1. Tam test süiti, ağır entegrasyon testleri ve tam build/derleme adımları yerelde (laptopta) çalıştırılmaz.
2. Yerelde yalnızca tek bir dosya veya doğrudan etkilenen küçük birim için hızlı kontrol yapılır. Gerekirse hiç çalıştırılmaz, doğrudan patch üretilir.
3. Bütün test ve doğrulama koşuları GitHub Actions'ta yapılır: değişiklikler ayrı bir dala veya PR'a gönderilir ve CI sonucu oradan izlenir (push, `workflow_dispatch` veya `pull_request`).
4. Birden fazla ajan aynı anda çalışıyorsa CI'ı yalnızca bir ajan tetikler; diğerleri değişikliklerini patch olarak hazırlar.

**`main` ile ilişkisi:** 3. madde, `ProjectRules.md` §8'deki "yeni dal açılmaz" kuralının istisnasıdır. Dal yalnızca CI içindir (`ci/<konu>`). CI yeşil olunca `main`'e fast-forward edilir ve yerelde ve GitHub'da silinir; kalıcı olarak yalnızca `main` kalır. Commit'ler imzalıdır.
