# FlashForge — Proje Dokümantasyonu

**Doküman durumu:** MVP ile güncel  
**Son güncelleme:** 28.12.2026  
**Dil:** Türkçe

Bu klasör FlashForge projesinin kapsamını, teknoloji seçimlerini, mimarisini, veri modelini, API sözleşmesini, test yaklaşımını ve geliştirme sürecini tanımlar.

## Doküman haritası

| Dosya | Sorumluluğu |
|---|---|
| `ProjectInfo.md` | Ürünün amacı, problem tanımı, kapsamı ve başarı ölçütleri |
| `ProjectTechnology.md` | Teknoloji yığını, sürüm aileleri ve seçim gerekçeleri |
| `ProjectToDoList.md` | ID verilmiş, bağımlılıkları ve kabul kriterleri bulunan iş listesi |
| `ProjectRules.md` | Kodlama, Git, test, güvenlik ve dokümantasyon kuralları |
| `ProjectLog.md` | Tarihsel ilerleme ve durum değişikliği günlüğü |
| `Architecture.md` | Sistem bileşenleri, modül sınırları ve işlem akışları |
| `DatabaseDesign.md` | Mantıksal veri modeli, tablolar, ilişkiler ve kısıtlar |
| `ApiSpecification.md` | REST endpoint'leri, payload ve hata sözleşmeleri |
| `TestingStrategy.md` | Test piramidi, kritik senaryolar ve kalite kapıları |
| `PerformanceBaseline.md` | k6 benchmark ortamı, ölçülen baseline sonuçları ve darboğazlar (TEST-008) |
| `TestReport.md` | Benchmark ve bütün test sonuçları, CI koşuları, sınırlamalar (DOC-003) |
| `FrontendArchitecture.md` | Storefront ve Admin Dashboard frontend mimarisi |
| `DemoScenario.md` | Tekrarlanabilir demo (`demo/demo.sh`) ve sunum akışı (DOC-004) |
| `Design/` | Sağlanan görsel referanslar ve tasarım token'ları |
| `ADR/` | Önemli mimari karar kayıtları |

## Dokümanların kullanımı

1. Bir karar kesinleşmeden ilgili dokümanda `TBD` veya `PROPOSED` olarak kalmalıdır.
2. Önemli mimari/teknoloji kararları `ADR/` altında kaydedilmelidir.
3. Her yapılacak iş `ProjectToDoList.md` içinde benzersiz bir ID almalıdır.
4. Görev durumu değiştiğinde ToDo listesindeki güncel durum değiştirilir; değişikliğin tarihçesi `ProjectLog.md` dosyasına yeni kayıt olarak eklenir.
5. Eski log kayıtları silinmez veya geriye dönük yeniden yazılmaz. Hata düzeltmesi gerekiyorsa yeni bir kayıt eklenir.
6. Bir görev, kabul kriterleri ve ilgili testleri karşılanmadan `DONE` yapılamaz.
7. Kod, API, veritabanı veya mimari değişikliği dokümantasyonu etkiliyorsa aynı iş kapsamında doküman da güncellenir.

## Durum sözlüğü

- `ACCEPTED`: Karar verilmiş.
- `PROPOSED`: Önerilmiş, onay bekliyor.
- `TBD` / `PENDING`: Henüz kararlaştırılmamış.
- `DEFERRED`: İleriki sürüme bırakılmış.
- `OUT_OF_SCOPE`: Proje kapsamı dışında.
- `TODO`: Başlanmadı.
- `IN_PROGRESS`: Devam ediyor.
- `BLOCKED`: Bağımlılık veya engel nedeniyle ilerleyemiyor.
- `DONE`: Kabul kriterleri doğrulandı.

## Önemli kapsam notu

FlashForge bir ödeme sağlayıcısı veya gerçek ticari satış sistemi değildir. Eğitim ve portfolyo amacıyla geliştirilecek, ödeme sağlayıcısı simüle edilen bir yüksek eşzamanlılıklı satış/stok rezervasyon backend'idir. Gerçek kullanıcı verisi, gerçek para veya gerçek kart bilgisi kullanılmayacaktır.
