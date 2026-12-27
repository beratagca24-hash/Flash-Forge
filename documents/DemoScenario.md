# FlashForge — Demo Senaryosu (DOC-004)

**Kime:** Projeyi sunan kişiye.
**Son güncelleme:** 28.12.2026
**İlgili:** `PerformanceBaseline.md`, `TestingStrategy.md` §8, `Architecture.md` §6, `ApiSpecification.md` §4–§5

Demo üç soruyu yanıtlar: Satış normal işliyor mu? Aynı anda yüzlerce kişi gelince stoktan fazla satılıyor mu? Bir şey bozulunca para ve stok doğru kalıyor mu? Her sahne tek komuttur, gerçek API'yi kullanır ve sonunda PASS/FAIL tablosu basar. Bir kontrol başarısızsa komut `0` dışında bir kodla biter.

| Sahne | Komut | Süre |
|---|---|---|
| 1. Normal akış (arayüz) | `prepare`, `ui` | 3–4 dk anlatım |
| 1. Normal akış (API, yedek) | `flow` | ~15 sn |
| 2. Aşırı talep | `oversell` | ~25 sn |
| 3a. Sonucu belirsiz ödeme | `unknown` | ~1 dk |
| 3b. Veritabanı kesintisi | `outage` | ~30 sn |

## 1. Hazırlık (sunumdan önce)

Gerekenler: Docker, `bash` (Windows'ta Git Bash), `curl`; arayüz için Node.js 26 ve bir kez `cd frontend && npm ci`. Komutlar depo kökünde çalışır.

```bash
bash demo/demo.sh all           # her şeyi kurar ve bütün sahneleri bir kez dener (~2,5 dk; ilk imaj derlemesi hariç)
bash demo/demo.sh prepare       # arayüz için yeni kampanya; adresini yazar
bash demo/demo.sh credentials   # parolalar; ekran paylaşmadan önce çalıştırın
bash demo/demo.sh ui            # ikinci terminal: http://localhost:4183
```

- Yığın ayrıdır: Compose projesi `flashforge-demo`, `127.0.0.1:18083`. Geliştirme veritabanına dokunmaz.
- Veritabanı bellektedir. `down`, Docker'ın yeniden başlaması veya PostgreSQL container'ının durması veriyi siler; sonra yeniden `up` ve `prepare` gerekir.
- Parolalar her kurulumda rastgele üretilir ve yalnızca `demo/.env.demo` dosyasındadır (git'e girmez). `credentials` dışında hiçbir komut parola yazmaz.
- Yığını sunumla aynı gün kurun: idempotency kayıtları 24 saat sonra silinir ve "Her anahtar tek rezervasyon üretti" kontrolü o zaman yanlış yere FAIL verir.
- `up`, çalışan yığını yenilemez. Kod değiştiyse önce `down`.

## 2. Sahne 1: Normal akış

**Kanıtladığı:** Giriş, kampanya fiyatı, stok ayırma, sipariş ve ödeme uçtan uca çalışır.

### 2.1 Arayüzde

| Adım | Yapılacak | Ekranda | Söylenecek |
|---|---|---|---|
| 1 | `http://localhost:4183` → "Giriş yap"; `customer@flashforge.local` ve parola | Üst barda "Demo Customer" | "Oturum sunucuda tutulur; tarayıcıda okunabilir bir token yoktur." |
| 2 | "Yıl Sonu Flaş Satışı" kampanyasını açın | Üç ürün, indirimler, geri sayım, "Müşteri başına en fazla 2 adet" | "Süreyi ve fiyatı sunucu belirler." |
| 3 | Kablosuz Kulaklık → "Rezerve et" | `/reservations/:id`: "Ürün sizin için ayrıldı", 10 dakikalık geri sayım | "Stok şu anda ayrıldı ama satılmadı. Onaylanmazsa kendiliğinden geri döner." |
| 4 | "Siparişi onayla" | `/orders/:id`: kısa süre "Ödeme işleniyor", sonra "Sipariş onaylandı" | "Ödeme arka planda yürür; sayfa sonucu kendisi alır." |

**İsteğe bağlı ek (1 dk):** Birinci terminalde `bash demo/demo.sh scenario HOLD`, sonra Akıllı Saat ile adım 3–4. Ekranda "Ödeme doğrulanıyor" görünür ve yaklaşık 45–60 sn sonra "Ödeme tamamlanamadı, ücret alınmadı" olur. `FAIL` ile ödeme hemen reddedilir. Bitince mutlaka `bash demo/demo.sh scenario SUCCEED`.

### 2.2 API ile (`bash demo/demo.sh flow`)

Aynı istekleri arayüz olmadan gönderir; arayüz açılmazsa bunu gösterin. Ayrıca aynı rezervasyon isteğini iki kez yollar.

```text
201: rezervasyon ACTIVE, … anına kadar geçerli
Stok: eldeki 10, ayrılan 1
201, Idempotent-Replayed: true
Sipariş CONFIRMED, ödeme SUCCEEDED
Stok: eldeki 9, ayrılan 0
SONUÇ: PASS (17 kontrol, …)
```

**Söylenecek:** "Çift tıklama ikinci bir rezervasyon üretmedi: ikinci istek ilk yanıtı geri aldı."

## 3. Sahne 2: Aşırı talep (`bash demo/demo.sh oversell`)

**Kanıtladığı:** Stoktan fazla satılmaz (overselling yok).

**Ne olur:** 300 farklı müşteri kendi oturumu, CSRF token'ı ve `Idempotency-Key` değeriyle, 25 adet stoklu ürüne aynı anda birer rezervasyon gönderir. Müşteri davranışı k6 benchmark'ındaki kodun aynısıdır.

**Beklerken söylenecek (~15 sn):** "300 müşteri giriş yapıyor ve ortak bir anı bekliyor. Stoğu önce okuyup sonra yazan bir sistem burada fazla satar. Biz kontrolü ve azaltmayı tek bir SQL ifadesinde yapıyoruz."

```text
> 300 istek aynı anda gönderildi; son yanıt 0.7 sn sonra geldi
201 Created:              25
409 INSUFFICIENT_STOCK:   275
Beklenmeyen veya yanıtsız: 0

  [PASS] Satılan + ayrılan adet stoğu aşmıyor               25 <= 25
  [PASS] Stok tam olarak tükendi                            25 = 25
  …
SONUÇ: PASS (15 kontrol, …)
```

**Sonuçta söylenecek:** "Tam 25 kişi aldı, 275 kişi net bir 'stok yetersiz' yanıtı gördü. Tablo yalnızca yanıtları saymaz; stoğu rezervasyonlardan yeniden hesaplar ve veritabanının sekiz tutarlılık kontrolünü çalıştırır."

Farklı sayılar: `DEMO_CUSTOMERS=500 DEMO_STOCK=10 bash demo/demo.sh oversell` (en fazla 500 müşteri). Bu bir doğruluk gösterisidir; performans ölçümü `PerformanceBaseline.md`'dedir.

## 4. Sahne 3a: Sonucu belirsiz ödeme (`bash demo/demo.sh unknown`)

**Kanıtladığı:** Ödeme sağlayıcısı susarsa sistem tahmin yürütmez; stok kesin sonuca kadar ayrılmış kalır ve sonuç tam bir kez işlenir.

| Ne olur | Beklenen çıktı | Söylenecek |
|---|---|---|
| Sağlayıcı yanıt vermezken A ve B siparişleri verilir | İki ödeme de `UNKNOWN`, ayrılan stok 2 | "Para çekildi mi bilmiyoruz. Stoğu ne satıyoruz ne bırakıyoruz." |
| A: Admin mutabakatı tetikler, sağlayıcı hâlâ kararsız | `STILL_UNKNOWN` | "Sistem 'herhalde olmamıştır' demiyor." |
| A: sağlayıcı ödemeyi geç tamamlar, Admin yeniden tetikler | `SUCCEEDED`, sipariş `CONFIRMED` | "Kayıp yanıt bulundu; müşteri siparişini aldı." |
| A: üçüncü tetikleme | `409 PAYMENT_NOT_RECONCILABLE` | "Tekrar basmak ikinci bir satış yapmaz." |
| B: kimse dokunmaz (~40 sn bekleme) | `VOIDED`, sipariş `PAYMENT_FAILED` | "Worker süre dolunca ödemeyi iptal ettirdi ve stoğu geri verdi." |

Sonda `eldeki 9, ayrılan 0`: yalnızca A'nın bir adedi satılmıştır.

**Açıkça söyleyin:**

- Bu yığında mutabakatın son tarihi 40 sn, ilk kontrolü 20 sn'dir (varsayılan 15 dk ve 30 sn). Yalnızca süreler kısaltıldı; kurallar aynıdır.
- "Sağlayıcı geç tamamlar" adımının endpoint'i yoktur. Script, simülatörün kendi şemasındaki (`payment_simulator`) kaydı değiştirir; uygulamanın tablolarına dokunmaz.

## 5. Sahne 3b: Veritabanı kesintisi (`bash demo/demo.sh outage`)

**Kanıtladığı:** Kesintide istemci net bir "tekrar dene" yanıtı alır; aynı anahtarla tekrar, tam bir rezervasyon üretir.

```text
> PostgreSQL durduruluyor; müşteri aynı anahtarla denemeyi sürdürür
  3.4 sn  503 SERVICE_BUSY, Retry-After: 1
  8.4 sn  503 SERVICE_BUSY, Retry-After: 1
  -- PostgreSQL yeniden başlatıldı --
  14.2 sn  503 SERVICE_BUSY, Retry-After: 1
  16.2 sn  201 rezervasyon oluştu
Başlatmadan başarılı yanıta kadar: 6.2 sn
```

**Söylenecek:** "Uygulama çökmedi ve yeniden başlatılmadı. Müşteri kaç kez denediyse denesin, tek rezervasyonu var. Yanıtı kaçırsaydı da aynı anahtar ona aynı rezervasyonu verirdi."

Yanıtların birkaç saniye sürmesi normaldir: istek, 503 dönmeden önce bağlantı için en fazla 3 sn bekler. Kesinti uzunluğu `OUTAGE_SECONDS` ile değişir (varsayılan 8). Durdurulan PostgreSQL sürecidir; container ayakta kalır, çünkü veritabanı bellektedir.

## 6. Bir şey ters giderse

| Belirti | Yapılacak |
|---|---|
| Arayüz açılmıyor | `bash demo/demo.sh flow` ile devam edin (§2.2) |
| `Found another Vite preview process` | Projenin başka bir arayüz önizlemesi açık; onu kapatıp `ui`'yi yeniden çalıştırın |
| `Başka bir demo komutu çalışıyor` | Bitmesini bekleyin; sahneler aynı anda çalışmaz |
| Bir sahne `HATA` veya FAIL verdi | Aynı komutu yeniden çalıştırın; her sahne kendi ürününü ve kampanyasını açar |
| `Demo yığını yanıt vermiyor` | `down`, `up`, `prepare` (yeni parolalar oluşur) |
| Arayüzde ödeme hep belirsiz veya reddediliyor | `bash demo/demo.sh scenario SUCCEED` |
| Port dolu | `DEMO_PORT=… DEMO_UI_PORT=…` değerlerini bütün komutlara verin |
| Hiçbir şey çalışmıyor | §8'deki sonuçları gösterin |

`Ctrl+C` güvenlidir: sahne PostgreSQL'i yeniden başlatır ve simülatörü `SUCCEED` değerine döndürür. Yarıda kalan sahnenin kampanyası arayüzde açık kalabilir.

## 7. Temizlik

```bash
bash demo/demo.sh down
```

Container'ları, ağı, parola dosyasını ve arayüz derlemesini siler. Volume kullanılmaz; `down -v` gerekmez. İmaj (`flashforge-demo:local`) sonraki kurulum hızlı olsun diye kalır.

## 8. Son koşunun sonuçları

İlk üç koşu: 28.12.2026, 00:06–00:14; `PerformanceBaseline.md` §2'deki makine; `eac56ad` ve commit edilmemiş değişiklikler (3. koşu sırasında `6966a91` commit edildi; imaj aynı kaldı); imaj `sha256:f00d539a1de7`. Makinede aynı anda başka test yığınları da çalışıyordu, bu yüzden süreler ölçüm değil, beklentidir.

| Koşu | Yığın | Çıkış kodu | Kontroller | `oversell`: 201 / 409 / son yanıt | `outage`: 503 yanıtı / toparlanma | Süreler (flow / oversell / unknown / outage) |
|---|---|---|---|---|---|---|
| 1 | Yeni | 0 | 68 / 68 | 25 / 275 / 0,7 sn | 3 / 6,1 sn | 13 / 24 / 60 / 27 sn |
| 2 | 1 ile aynı | 0 | 68 / 68 | 25 / 275 / 0,5 sn | 3 / 6,2 sn | 13 / 24 / 56 / 25 sn |
| 3 | Yeni | 0 | 68 / 68 | 25 / 275 / 0,7 sn | 3 / 6,2 sn | 13 / 24 / 57 / 25 sn |
| 4 | Yeni (`7b042a4`, imaj `sha256:163faf7379ec`, 00:24) | 0 | 68 / 68 | 25 / 275 / 0,7 sn | 3 / 6,1 sn | 25 / 23 / 57 / 27 sn |

**Kontroller hata yakalıyor mu?** Script'in geçici bir kopyasında üç bozma denendi; üçünde de ilgili satır FAIL oldu ve komut `1` ile bitti:

| Bozma | FAIL olan kontrol |
|---|---|
| Beklenen stok 25 yerine 24 yazıldı | "Satılan + ayrılan adet stoğu aşmıyor" (25 <= 24) |
| Stok kaydındaki ayrılan miktar SQL ile 1 azaltıldı | "Ayrılan stok = açık rezervasyonların toplamı" |
| İstemcinin saydığı başarı 1 eksik verildi | "İstemcinin gördüğü başarı = veritabanı" (24 = 25) |
