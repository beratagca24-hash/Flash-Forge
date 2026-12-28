# FlashForge — Benchmark ve Test Raporu (DOC-003)

**Tarih:** 28.12.2026; test sayıları 29.12.2026'da güncellendi
**Kapsam:** MVP. Test sayıları `a054060` sonrasındaki koda aittir (29.12.2026); benchmark sayıları değişmedi, yeniden ölçülmedi.
**Ayrıntılar:** `PerformanceBaseline.md` (ölçümler ve hedefler), `TestingStrategy.md` (senaryolar ve test eşlemesi), `DemoScenario.md` (tekrarlanabilir demo)

## 1. Sonuç

- **Fazla satış ölçülmedi.** Hiçbir testte ve hiçbir benchmark koşusunda stoktan fazla ürün satılmadı. 2.000 müşteri aynı anda 500 adetlik stoğa istek gönderdiğinde tam 500 rezervasyon oluştu.
- **Bütün otomatik testler geçiyor:** 334 backend unit, 2.161 backend integration, 672 frontend ve 22 tarayıcı (E2E) testi; başarısız veya atlanan test yok.
- **Kesintide veri bozulmuyor.** Veritabanı durduğunda istemci `503` ve `Retry-After` alır; aynı `Idempotency-Key` ile tekrar, tam bir rezervasyon üretir.
- **Kapasite sınırı bellidir.** İki ürüne yüklenen testte sistem en çok ~132 rezervasyon/sn karşıladı. Sınırı CPU değil, aynı stok satırını bekleyen transaction'lar belirler.

Sayılar tek bir dizüstü bilgisayarda ölçüldü ve üretim kapasitesi olarak okunmamalıdır (§6).

## 2. Ortam

| Alan | Benchmark | Testler (CI) |
|---|---|---|
| Makine | Intel Core i7-1360P (16 thread), 32 GB RAM, Windows 11, Docker Desktop/WSL2 | GitHub Actions `ubuntu-latest` |
| Uygulama | Java 25, Spring Boot 4.2.1, tek kopya | aynı |
| Veritabanı | `postgres:18.7`, `max_connections=50` | `postgres:18.7` (Testcontainers, E2E'de Compose) |
| Frontend | — | Node.js 26, React 19.3.1, Vite 8.4.6 |
| Araçlar | k6 2.4.0 | JUnit, Testcontainers, Vitest 5.1.2, Playwright 1.66.1 |
| Commit | `b1133f1` (25.12.2026), `eef6a4e` (27.12.2026) | `a97f788`; backend sayıları 29.12.2026'daki yerel koşudan (§5) |

27.12.2026'daki son koşudan sonra backend'de şunlar değişti: enum alanlarında sıra numarası reddedilir (`a5657b5`), demo ve test profillerinde simülatör senaryosu endpoint'i vardır (`82a3db7`), bir OpenAPI açıklaması eklendi (`6966a91`), müşteri sipariş listesi, kampanya listesi ve operasyon özeti eklendi (`ac1328a`), bağlantı havuzlarına ağ bekleme sınırı kondu (ADR-011, 28.12.2026 eki). Rezervasyon transaction'ı değişmediği için benchmark yeniden koşulmadı.

## 3. Benchmark (TEST-008)

Her senaryo boş bir veritabanıyla, ayrı bir Compose projesinde koşar. Müşteriler gerçek oturum, CSRF token'ı ve `Idempotency-Key` kullanır.

| Senaryo | Yük | Throughput | Rezervasyon p50 / p95 / p99 | Sonuç |
|---|---|---|---|---|
| Baseline | 10 alışveriş/sn, 2 dk | 41 istek/sn | 19 / 31 / 38 ms | 1.023 rezervasyon |
| Ramp-up | 25 → 400 alışveriş/sn, 5 dk | en çok 577 istek/sn, 132 rezervasyon/sn | 943 / 2.815 / 4.240 ms | 21.090 rezervasyon |
| Spike | 2.000 müşteri aynı anda, 500 stok | 2.000 istek 6,8 sn'de | 6.083 / 6.695 / 6.741 ms | tam 500 rezervasyon, 1.500 "stok yetersiz" |
| Sustained | 50 alışveriş/sn, 5 dk | 204 istek/sn | 27 / 48 / 62 ms | 13.235 rezervasyon |

Dört senaryonun hepsinde beklenmeyen yanıt, `503`, deadlock ve tutarlılık ihlali sayısı `0`'dır.

**Ne öğrendik?**

- Gecikme 50 ile 100 alışveriş/sn arasında kırılır (rezervasyon p95 43 ms'den 537 ms'ye çıkar).
- Aşırı yük `503` olarak değil, bekleme olarak görünür; okuma istekleri de yazmaları bekler.
- Yüksek yükte outbox geride kalır: sustained koşusundan 60 sn sonra en eski açık olay 49 sn'likti. Olay kaybolmaz, geç işlenir.

### Hedefler (PL-005)

18 hedefin tamamı bu ölçümlerden türetildi (`PerformanceBaseline.md` §9). 27.12.2026'daki doğrulama koşusu (`eef6a4e`) baseline, spike ve sustained hedeflerini karşıladı. Ramp-up hedefi (T-09, en az 100 rezervasyon/sn) yalnızca 25.12.2026 ölçümüne dayanır; o koşu tekrarlanmadı.

## 4. Hata ve kesinti testleri (TEST-009)

| Ne bozuluyor | Beklenen | Sonuç |
|---|---|---|
| Transaction'ın ortasında hata veya kopan bağlantı | Hiçbir yazım kalmaz; aynı anahtar sonra bir kez başarılı olur | Geçti |
| Yanıt kaybolur, istemci tekrar gönderir | Tek rezervasyon, tek sipariş | Geçti |
| Worker iş ortasında ölür | Başka worker devralır; ödeme ve stok bir kez işlenir | Geçti |
| Üç uygulama kopyasından ikisi iş ortasında öldürülür | Diğerleri devralır; ödeme, stok ve olaylar bir kez işlenir (`tests/multi-instance`) | Geçti |
| Ödeme sağlayıcısı susar | Ödeme `UNKNOWN` olur, stok kesin sonuca kadar ayrılmış kalır | Geçti |
| Veritabanı kesilir | `503` + `Retry-After`; dönünce iş kaldığı yerden sürer | Geçti |
| Veritabanı bağlantıları kapatmadan donar | `503` + `Retry-After`, normalde yaklaşık 13 sn içinde; aynı anahtar sonra çalışır (`chaos/DatabaseFreezeIT`) | Geçti |

- Bu senaryolar her backend build'inde çalışır, çoğu 20 kez tekrarlanır. Böylece ara sıra düşen bir test gizli kalmaz. Test adları: `TestingStrategy.md` §8.
- Gerçek container'larla ölçülen toparlanma (27.12.2026): PostgreSQL yeniden başladıktan en geç 17,9 sn, uygulama yeniden başladıktan en geç 13,1 sn sonra aynı anahtarla rezervasyon başarılı oldu. Hedef ikisinde de 30 sn'dir.
- Bu testler bir hata buldu: kesinti sırasında oturumlu istekler problem+json yerine Tomcat'in HTML `500` sayfasını alıyordu. Düzeltildi ve teste bağlandı.

## 5. Otomatik testler

| Paket | Test | Hata / atlanan | Nerede çalışır |
|---|---|---|---|
| Backend unit | 334 | 0 / 0 | yerel, CI |
| Backend integration (gerçek PostgreSQL) | 2.161 | 0 / 0 | yerel, CI |
| Frontend component ve unit | 672 | 0 / 0 | yerel, CI |
| Tarayıcı E2E (gerçek backend ve PostgreSQL) | 22 | 0 / 0 | yerel, CI |

Integration sayısı tekrarları içerir: 20 kez tekrarlanan bir senaryo 20 test sayılır. En büyük gruplar ödeme (821), persistence (196), outbox (192), rezervasyon (163) ve kesinti (142) testleridir.

Backend sayıları 29.12.2026'daki yerel `./mvnw verify` koşusundandır. `a97f788`'in CI koşusunda integration sayısı 2.158'di; 3 test sonra eklendi.

### CI koşuları

| Commit | İçerik | Koşu | Sonuç |
|---|---|---|---|
| `a4330c6` | Benchmark senaryoları (TEST-008) | 51754363673 | başarılı |
| `06bb516` | Kesinti ve çökme testleri (TEST-009) | 51775872278 | başarılı |
| `7985307` | Performans hedefleri (PL-005) | 52139211656 | başarılı |
| `f841743` | Storefront (FE-003) | 52162456207 | başarılı |
| `6966a91` | Belge ve API eşleştirmesi (DOC-002) | 52172113342 | başarılı |
| `7b042a4` | Admin düzeltmeleri (FE-005) | 52173199505 | başarılı |
| `62128ef` | Rezervasyon ve sipariş ekranları (FE-004) | 52177656233 | başarılı |
| `b30e5eb` | Demo senaryosu (DOC-004) | 52177696268 | başarılı |
| `a054060` | Admin operasyonları ve E2E (FE-006, TEST-006, TEST-007); ilk `e2e` job'ı | 52178942841 | başarılı (`e2e` 14 dk 16 sn) |
| `8a19cf5` | `e2e` job'ının hızlandırılması | 52180791835 | başarılı (`e2e` 3 dk 3 sn) |
| `a97f788` | Siparişlerim, kampanya listesi, operasyon özeti, rezervasyon anahtarı | 52379112206 | başarılı |

## 6. Sınırlamalar

- Yük üreticisi, uygulama ve veritabanı aynı dizüstü bilgisayarı paylaştı. Başka bir makinede sayılar değişir.
- Ramp-up bir kez, diğer senaryolar iki kez koşuldu; koşular arası sapma istatistiksel olarak ölçülmedi.
- Sipariş ve ödeme akışı yük altında ölçülmedi; doğrulukları testlerle doğrulandı.
- Saatler süren yük denenmedi. Birden fazla uygulama kopyasının doğruluğu sınandı (§4), hızı ölçülmedi.
- Toparlanma ölçümünün başarısız koşusunda bir istek 15 sn içinde yanıt almadı. Windows olay günlüğüne göre bilgisayar koşu başladıktan 26 sn sonra uykuya geçmişti; sürenin uykuda dolduğu bundan çıkarıldı, doğrudan kaydı yok. Sonraki 109 kesinti isteğinde tekrarlamadı (`PerformanceBaseline.md` §9.3).
- Veritabanı donduğunda yoldaki 24 istekten 2'si `503` yerine yarım yanıt aldı (ADR-011, 28.12.2026 eki). İstemci bunu ağ hatası sayar ve aynı anahtarla tekrarlar.
- Benchmark CI'da çalıştırılmadı. `benchmark.yml` yalnızca elle başlatılır ve henüz hiç başlatılmadı.

## 7. Tekrar çalıştırma

```bash
cd backend && ./mvnw verify                                  # unit + integration
cd frontend && npm ci && npm test                            # component testleri
bash tests/e2e/stack.sh up && (cd frontend && npx playwright install chromium && npm run test:e2e); bash tests/e2e/stack.sh down
node tests/multi-instance/run.mjs                            # üç uygulama kopyası, ayrı yığın
bash tests/performance/run.sh all                            # benchmark, ayrı yığın
bash tests/performance/recovery.sh                           # toparlanma ölçümü
bash demo/demo.sh all                                        # demo sahneleri
```

Her satır depo kökünden başlar ve Docker'ın çalışmasını gerektirir (`npm test` hariç).
