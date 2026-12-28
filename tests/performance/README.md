# FlashForge — k6 benchmark senaryoları (TEST-008)

Bu klasör, backend'i izole ve geçici bir Docker Compose yığınında k6 ile yükleyen senaryoları içerir. Ölçülen ilk sonuçlar ve ortam bilgisi `documents/PerformanceBaseline.md`'dedir. MVP performans hedefleri aynı raporun §9'undadır (PL-005).

## Gereksinimler

- Docker Desktop / Docker Engine ve Docker Compose v2.
- Bash (Linux, macOS veya Windows'ta Git Bash). k6 yerel olarak kurulmaz; sabitlenmiş `grafana/k6:2.4.0` imajı kullanılır.
- Geliştirme yığınına (`compose.yaml`) veya `.env`'e ihtiyaç yoktur ve bunlara dokunulmaz.

## Çalıştırma

Depo kökünden:

```bash
bash tests/performance/run.sh baseline     # tek senaryo
bash tests/performance/run.sh spike rampup # birden fazla, sırayla
bash tests/performance/run.sh all          # baseline, rampup, spike, sustained

CHECK_TARGETS=1 bash tests/performance/run.sh baseline spike sustained # MVP hedefleriyle (PL-005)
bash tests/performance/recovery.sh         # toparlanma süresi (PL-005)
```

Her senaryo için script şunları yapar:

1. `flashforge-perf` adlı **ayrı bir Compose projesi** başlatır (`compose.perf.yaml`): kendi PostgreSQL container'ı ve `flashforge-perf_perf-postgres-data` volume'u, uygulama `127.0.0.1:18080`'de. Geliştirme veritabanı (`flashforge-postgres`) kullanılmaz.
2. Uygulama imajı (`flashforge-perf:local`) yoksa depo kökündeki `Dockerfile` ile bir kez build eder (`BUILD=1` yeniden build eder).
3. Veritabanı, müşteri ve Admin parolalarını **o koşu için rastgele** üretir; hiçbiri dosyaya yazılmaz.
4. `sql/seed-users.sql` ile `CUSTOMER_COUNT` (varsayılan 3.000) müşteri ve bir Admin hesabı ekler (bcrypt, maliyet 10).
5. 30 sn'lik bir warm-up koşar (kendi kampanyası; sonuçlara katılmaz).
6. Senaryoyu koşar. k6 `setup()` ürünü, stoğu, kampanyayı ve teklifleri gerçek Admin API'siyle oluşturur ve kampanyayı yayınlar. Her VU bir müşteridir, bir kez giriş yapar (CSRF + oturum) ve oturumunu korur.
7. Senaryo boyunca havuzları scrape dinleyicisinden (`app:8081/actuator/prometheus`, saniyede 4 örnek), PostgreSQL bağlantılarını (`pg_stat_activity`, 2 sn) ve container CPU/belleğini (`docker stats`) örnekler.
8. Veritabanı invariant'larını (`sql/invariants.sql`) kontrol eder; ihlal varsa çıkış kodu `1`'dir.
9. Yığını `docker compose -p flashforge-perf ... down -v` ile kaldırır (yalnızca bu projenin volume'u). `KEEP_STACK=1` son senaryodan sonra yığını bırakır; o durumda elle `docker compose -p flashforge-perf -f tests/performance/compose.perf.yaml --profile k6 down -v` çalıştırılır.

Sonuçlar `tests/performance/results/` altına yazılır (git'e girmez): `<runId>-<senaryo>-summary.json|txt` (k6), `-k6.log`, `-run.log` (DB delta, örnekler, invariant'lar), `-pg-activity.csv`, `-docker-stats.csv`, `-app.log`.

## Senaryolar

| Senaryo | Executor | Varsayılan yük | Akış |
|---|---|---|---|
| `baseline` | `constant-arrival-rate` | 10 iterasyon/sn, 2 dk | Alışveriş akışı |
| `rampup` | `ramping-arrival-rate` | 25 → 50 → 100 → 200 → 400 iterasyon/sn, her basamak 60 sn (10 sn geçiş + 50 sn sabit) | Alışveriş akışı; sonuçlar basamak etiketiyle (`stage:s1..s5`) ayrılır |
| `spike` | `per-vu-iterations` | 2.000 farklı müşteri, 500 stok, müşteri başına limit 1 | Herkes önce giriş yapar, aynı ana (`SPIKE_GATE_SECONDS`, 40 sn) kadar bekler, sonra aynı anda 1 adet rezerve eder |
| `sustained` | `constant-arrival-rate` | 50 iterasyon/sn (ramp-up'ta gecikmenin düz kaldığı son basamak), 5 dk; rezervasyon TTL'i 1 dk | Alışveriş akışı; expiry worker'ı yük altında çalışır |

**Alışveriş akışı (bir iterasyon):** `GET /campaigns/active`, `GET /products?page=0&size=20`, `GET /products/{id}`, `POST /reservations`. Rezervasyonların %80'i limitsiz teklife (1–2 adet), %20'si müşteri başına 2 adet limitli teklife (1 adet) gider; böylece `409 CUSTOMER_LIMIT_EXCEEDED` de oluşur. Stok 1.000.000 olduğu için yazma yolu, tükenmiş stok yerine gerçek rezervasyonla ölçülür.

**Idempotency:** Her mantıksal istek yeni bir `Idempotency-Key` alır. `503 SERVICE_BUSY` yanıtında aynı anahtarla `Retry-After` sonrası en fazla 3 deneme yapılır. Başarılı rezervasyonların %5'i aynı anahtar ve gövdeyle tekrar gönderilir; yanıtın `201`, `Idempotent-Replayed: true` ve aynı `reservationId` olması kontrol edilir.

**Sınıflandırma (k6 sayaçları):** `res_created`, `res_insufficient_stock`, `res_limit_exceeded`, `res_service_busy_final` (3 denemeden sonra hâlâ `503`), `res_unknown_outcome` (timeout), `res_other_error`; her tekil `503` yanıtı `service_busy_responses`'ta ayrıca sayılır.

**Eşikler** varsayılan olarak yalnızca sözleşme/invariant kontrolüdür (beklenmeyen durum kodu yok, replay uyuşmazlığı yok, giriş hatası yok). `CHECK_TARGETS=1` ile `documents/PerformanceBaseline.md` §9'daki gecikme, `503` ve yük hedefleri de eşik olur. Bu hedefler oradaki ortam için geçerlidir; farklı veya meşgul bir makinede aşılmaları hata göstermez.

## Toparlanma ölçümü (`recovery.sh`)

Aynı izole yığında iki arızayı `ROUNDS` (5) kez üretir ve her birinden sonra ilk başarılı okumayı (`GET /products`) ve ilk başarılı yazmayı (arıza sırasında başarısız olan `POST /reservations`, **aynı** `Idempotency-Key` ile) ölçer:

1. **Veritabanı kesintisi:** PostgreSQL `OUTAGE_SECONDS` (10) boyunca durdurulur. Bu sürede gelen her yanıt `503 SERVICE_BUSY` + `Retry-After: 1` olmalıdır. Süre `docker compose start postgres` anından başlar.
2. **Uygulama çökmesi:** Uygulama container'ı `SIGKILL` ile öldürülür. Süre `docker compose start app` anından başlar.

Sonunda her anahtarın tam bir rezervasyon ürettiği ve aşağıdaki invariant'lar kontrol edilir; bir kontrol başarısız olursa çıkış kodu `1`'dir. `TRACE=1` her isteğin süresini de yazar. Tam yanıt almayan istek için curl çıkış kodu ve süre yazılır (28: zaman aşımı, 7: bağlantı reddi, 52/56: kopan bağlantı, 18: yarım yanıt). Servisin dönüşü beklenirken yalnızca zaman aşımı yazılır.

Ölçüm sırasında bilgisayarın uykuya geçmesini kapatın: 27.12.2026'daki başarısız koşuda makine 13 dakika uyumuştu (`documents/PerformanceBaseline.md` §9.3).

## Ayarlanabilir değişkenler

`CUSTOMER_COUNT`, `REPLAY_RATIO`, `MAX_ATTEMPTS`, `BULK_STOCK`, `LIMITED_MAX_PER_CUSTOMER`, `SPIKE_CUSTOMERS`, `SPIKE_STOCK`, `SPIKE_GATE_SECONDS`, `RAMP_RATES` (ör. `25,50,100`), `RAMP_STEP_SECONDS`, `BASELINE_RATE`, `BASELINE_DURATION`, `SUSTAINED_RATE`, `SUSTAINED_DURATION`, `SUSTAINED_RESERVATION_TTL`, `MAX_VUS`, `POOL_SAMPLES_PER_SECOND`, `SKIP_WARMUP=1`. Örnek:

```bash
SPIKE_CUSTOMERS=3000 SPIKE_STOCK=1000 CUSTOMER_COUNT=3000 bash tests/performance/run.sh spike
```

`CUSTOMER_COUNT`, eşzamanlı VU sayısından (spike'ta `SPIKE_CUSTOMERS`, diğerlerinde `MAX_VUS`) küçükse müşteriler paylaşılır; spike için her zaman `CUSTOMER_COUNT >= SPIKE_CUSTOMERS` kullanın.

## Kontrol edilen invariant'lar

`backend/src/test/java/com/flashforge/support/InvariantAssertions.java` ile aynı tanımlar, artı k6 karşılaştırması:

- Tüm stok satırlarında `0 <= reserved_quantity <= on_hand_quantity` (overselling yok).
- `reserved_quantity` = ürünün `ACTIVE` ve `PAYMENT_PENDING` rezervasyonlarının toplamı (invariant 5).
- Müşteri kotası = müşterinin tutan rezervasyonları (invariant 6) ve limit hiçbir müşteride aşılmamış.
- Her rezervasyon için tam bir `CREATE_RESERVATION` idempotency kaydı; kayıtlar farklı ve mevcut rezervasyonları gösterir (replay ikinci rezervasyon üretmemiş).
- Her rezervasyon için tam bir `ReservationCreated`, her expiry için tam bir `ReservationExpired` olayı.
- Ölçülen kampanyadaki rezervasyon sayısı ve adedi, k6'nın gördüğü `201` sayısı ve adediyle aynı (yalnızca yanıtı alınamayan istekler kadar fazla olabilir).

## Bilinen sınırlamalar

- k6, uygulama ve PostgreSQL aynı makinede çalışır; yük üreticisi ölçülen sistemle CPU paylaşır.
- Sipariş (T2) ve ödeme akışı yüklenmez; senaryolar rezervasyon ve storefront okumalarını ölçer.
- Tomcat thread metrikleri (`tomcat_threads_*`) uygulamada açık olmadığı için örneklenmez.
- Havuz değerleri saniyede 4 örnekle okunur; örnekler arasındaki kısa tepe noktaları kaçabilir. Bekleme süresi için ayrıca `hikaricp_connections_acquire_seconds` sayaç farkı raporlanır.
