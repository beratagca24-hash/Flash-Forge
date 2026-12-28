# FlashForge — Performans Baseline Raporu (TEST-008)

**Doküman durumu:** İlk ölçüm (baseline)  
**Tarih:** 25.12.2026  
**Commit:** `b1133f1`; imaj bu commit'ten build edildi (`sha256:a51a3c9f5ed8…`). Çalışma ağacında yalnızca test dosyaları ve `.gitignore` değişikti (koşu loglarında `dirty=yes`); backend kodu değişmedi.  
**Güncelleme (27.12.2026):** MVP hedefleri ve toparlanma ölçümü eklendi (§9, PL-005).  
**İlgili:** `TestingStrategy.md` §7, `Architecture.md` §9.4 ve §13, ADR-011, PL-005, DOC-003

## 1. Kapsam ve yorum kuralı

- Bu rapor TEST-008 kapsamındaki dört k6 senaryosunun (baseline, ramp-up, spike, sustained) **gerçekten koşulmuş** ilk sonuçlarını kaydeder.
- Bu ölçümler yapıldığında projede sayısal performans hedefi yoktu. §2–§8'deki sayılar **hedef değil, baseline'dır**; "geçti/kaldı" yorumu yalnızca doğruluk invariant'ları ve sözleşme kontrolleri için yapılır. Bu ölçümlerden türetilen MVP hedefleri §9'dadır.
- Ölçümler tek bir geliştirici dizüstü bilgisayarında, k6 + uygulama + PostgreSQL aynı makinede koşulmuştur. Mutlak değerler bu donanıma özgüdür; asıl değer, darboğazın nerede oluştuğu ve invariant'ların yük altında korunmasıdır.
- Senaryoların nasıl çalıştırılacağı: `tests/performance/README.md`. Ham sonuçlar `tests/performance/results/` altına yazılır (git'e girmez).

## 2. Ortam

| Alan | Değer |
|---|---|
| Donanım | Intel Core i7-1360P (12 çekirdek / 16 thread, 4P + 8E), 32 GB RAM |
| İşletim sistemi | Windows 11 Pro 10.0.26300 |
| Docker | Docker Desktop, Engine 29.10.1, Compose v5.8.1; WSL2 VM (kernel 6.18.33.2): 16 vCPU, 15,4 GiB RAM; container'larda CPU/bellek sınırı yok |
| Uygulama | `flashforge-perf:local` (depo kökündeki `Dockerfile`, commit `b1133f1`), Temurin 25.0.5.1, Spring Boot 4.2.1; varsayılan profil, trace export kapalı; JVM bayrağı verilmedi (container varsayılanları) |
| Veritabanı | `postgres:18.7`, `max_connections=50`, `shared_buffers=160MB` (163848kB), `work_mem=4MB`, `synchronous_commit=on`, `max_wal_size=1GB`; ayrı volume (`flashforge-perf_perf-postgres-data`) |
| Havuzlar (ADR-011) | HTTP 20 (connectionTimeout 3 sn, lock_timeout 2 sn, statement_timeout 5 sn), worker 4, simülatör 2; Tomcat varsayılanı 200 istek thread'i |
| Yük üreticisi | `grafana/k6:2.4.0`, aynı Compose ağında container olarak |
| Veri seti | Her senaryo boş bir veritabanıyla başlar: 3.000 müşteri + 1 Admin (bcrypt maliyet 10). Ürün, stok (+1.000.000 veya spike'ta 500), kampanya ve teklifler k6 `setup()`'ında gerçek Admin API'siyle oluşturulur |
| Rezervasyon TTL | 10 dk (varsayılan); sustained'da 1 dk (expiry worker'ı yük altında çalışsın diye) |
| Warm-up | Her senaryodan önce 30 sn, 20 iterasyon/sn, ayrı kampanya; sonuçlara katılmaz |

## 3. Yöntem

- **Alışveriş akışı** (baseline, ramp-up, sustained; bir iterasyon = 4 istek): `GET /campaigns/active`, `GET /products?page=0&size=20`, `GET /products/{id}`, `POST /reservations`. Rezervasyonların %80'i limitsiz teklife (1–2 adet), %20'si müşteri başına 2 adet limitli teklife (1 adet) gider. Her VU bir müşteridir, ilk iterasyonda bir kez giriş yapar (`GET /auth/csrf` → `POST /auth/login` → `GET /auth/csrf`) ve oturumunu korur.
- **Spike:** 2.000 farklı müşteri önce giriş yapar, ortak bir ana (setup + 40 sn) kadar bekler ve aynı anda 500 stoklu, müşteri başına limiti 1 olan ürüne 1'er adet rezervasyon gönderir.
- **Idempotency:** Her mantıksal istek yeni bir UUID anahtar alır. `503` gelirse aynı anahtarla `Retry-After` sonrası en fazla 3 deneme yapılır. Başarılı rezervasyonların %5'i aynı anahtar ve gövdeyle tekrar gönderilir; `201` + `Idempotent-Replayed: true` + aynı `reservationId` beklenir.
- **Gecikme ve throughput:** k6 `http_req_duration` (istemci tarafı, ms) ve `http_reqs`. Arrival-rate senaryolarında throughput, senaryo süresine bölünerek verilir.
- **Havuzlar:** Uygulamanın scrape dinleyicisinden (`app:8081/actuator/prometheus`) saniyede 4 örnek: `hikaricp_connections_active`, `_pending`, `_acquire_seconds_max` (havuz başına). Senaryo başı ve sonu arasında sayaç farkları: `hikaricp_connections_timeout_total`, `hikaricp_connections_acquire_seconds_count/_sum`, `flashforge_http_service_busy_total`, `flashforge_db_transient_retry_total`.
- **Veritabanı yükü:** `pg_stat_database` farkı (commit, rollback, deadlock, satır sayıları) ve 2 sn'de bir `pg_stat_activity` örneği (aktif bağlantı, kilit bekleyen bağlantı).
- **CPU/bellek:** `docker stats` örnekleri (%100 = bir çekirdek).
- **Eşikler** yalnızca sözleşme kontrolüdür: beklenmeyen durum kodu `0`, replay uyuşmazlığı `0`, giriş hatası `0`. Dört senaryoda da hepsi geçti (k6 çıkış kodu `0`).
- **Geçerlilik:** Script, örnekler arasında 15 sn'den büyük boşluk görürse çalışmayı geçersiz sayar. İlk spike denemesinde (25.12.2026 10:57) Docker VM'i ~6 dk durdu (örnek boşluğu 368 sn; burst kapıdan 372 sn sonra başladı); o koşu atıldı ve tekrarlandı. Raporlanan koşuların en büyük örnek boşluğu 3–4 sn'dir.

## 4. Sonuçlar

### 4.1 Özet

| Senaryo (koşu) | Yük | API istekleri | Throughput | Tüm API p50 / p95 / p99 (ms) | `POST /reservations` p50 / p95 / p99 (ms) | Rezervasyon sonuçları | `503` |
|---|---|---|---|---|---|---|---|
| Baseline (`20261224-221954`) | 10 it/sn, 2 dk | 4.915 | 41 istek/sn | 11,5 / 24,4 / 35,2 | 19,4 / 30,9 / 38,4 | 1.023 `201`, 177 `CUSTOMER_LIMIT_EXCEEDED` | 0 |
| Ramp-up (`20261225-104024`) | 25 → 400 it/sn, 5 × 60 sn | 101.349 | basamağa göre 106 – 577 istek/sn (§4.2) | 714 / 2.564 / 3.674 | 943 / 2.815 / 4.240 | 21.090 `201`, 3.233 `CUSTOMER_LIMIT_EXCEEDED` | 0 |
| Spike (`20261225-110715`) | 2.000 müşteri aynı anda, 500 stok | 8.026 (2.000 rezervasyon) | burst: 2.000 rezervasyon 6,8 sn'de (~294/sn) | 4.371 / 6.650 / 7.094 | 6.083 / 6.695 / 6.741 | 500 `201`, 1.500 `INSUFFICIENT_STOCK` | 0 |
| Sustained (`20261225-111023`) | 50 it/sn, 5 dk, TTL 1 dk | 61.259 | 204 istek/sn | 14,0 / 35,6 / 53,4 | 26,8 / 47,5 / 62,4 | 13.235 `201`, 1.765 `CUSTOMER_LIMIT_EXCEEDED`; koşu sırasında 9.058 expiry | 0 |

Dört senaryoda da: `res_other_error = 0`, `unexpected_status = 0`, timeout/bağlantı hatası (`res_unknown_outcome`) `0`, giriş hatası `0`; replay kontrolleri sırasıyla 55, 1.057, 26 ve 659 kez geçti, uyuşmazlık `0`.

### 4.2 Ramp-up basamakları

Her basamak 60 sn'dir (10 sn geçiş + 50 sn sabit). "Gerçekleşen" değerler basamaktaki istek sayısının 60'a bölünmesidir.

| Basamak | Hedef (it/sn) | Gerçekleşen rezervasyon/sn | API istek/sn | Rezervasyon p50 / p95 / p99 (ms) | PG aktif bağlantı ort. / maks. | Kilit bekleyen bağlantı ort. / maks. | Uygulama CPU ort. / PG CPU ort. |
|---|---|---|---|---|---|---|---|
| s1 | 25 | 25,0 | 105,9 | 25,6 / 47,7 / 63,4 | 1,3 / 4 | 0 / 0 | %79 / %36 |
| s2 | 50 | 47,9 | 193,3 | 26,2 / 43,2 / 50,8 | 2,3 / 5 | 0 / 0 | %84 / %80 |
| s3 | 100 | 95,3 | 386,8 | 101,4 / 537,0 / 926,3 | 14,7 / 22 | 8,2 / 16 | %170 / %134 |
| s4 | 200 | 131,9 | 576,6 | 1.907,9 / 2.695,9 / 2.958,7 | 19,9 / 22 | 12,5 / 16 | %325 / %151 |
| s5 | 400 | 105,4 | 426,6 | 2.433,0 / 3.514,4 / 5.190,6 | 19,9 / 22 | 12,7 / 16 | %171 / %154 |

- s4 ve s5'te sistem hedef hıza yetişemedi: k6 1.000 VU sınırına ulaştı ve 20.301 iterasyon başlatılamadı (`dropped_iterations`). En yüksek gerçekleşen throughput s4'tedir (~577 API isteği/sn, ~132 rezervasyon/sn).
- Gecikme s2'den s3'e geçerken kırılır (rezervasyon p95 43 ms → 537 ms). Okuma istekleri de aynı noktada yavaşlar (tüm koşuda `GET /campaigns/active` p90 2,3 sn).

### 4.3 Havuz ölçümleri

| Senaryo | HTTP aktif ort. / maks. | HTTP bekleyen (pending) ort. / maks. | HTTP acquire maks. (ms) | HTTP ortalama acquire (ms) | Worker aktif maks. / bekleyen maks. | Simülatör aktif maks. | Havuz timeout (http / worker / simülatör) | Sunucu `503` sayacı / transient retry |
|---|---|---|---|---|---|---|---|---|
| Baseline | 0,72 / 2 | 0 / 0 | 0,9 | 0,001 | 2 / 0 | 0 | 0 / 0 / 0 | 0 / 0 |
| Ramp-up | 11,5 / 20 | 71,7 / 180 | 2.464 | 71,4 | 2 / 0 | 0 | 0 / 0 / 0 | 0 / 0 |
| Spike | 3,0 / 20 | 13,9 / 180 | 2.322 | 78,3 | 2 / 0 | 0 | 0 / 0 / 0 | 0 / 0 |
| Sustained | 3,2 / 7 | 0 / 0 | 1,3 | 0,001 | 3 / 0 | 0 | 0 / 0 / 0 | 0 / 0 |

- "Ortalama acquire" = `hikaricp_connections_acquire_seconds_sum` farkı / `_count` farkı. Bir HTTP isteği ortalama ~2 bağlantı alır (Spring Session JDBC okuması/güncellemesi + iş transaction'ı): baseline'da 4.915 istek için 16.013 acquire.
- Worker havuzu hiçbir senaryoda 3 aktif bağlantıyı aşmadı (sustained'da expiry worker'ı yük altındayken ortalama 1,8) ve hiç bekleme olmadı; simülatör havuzu kullanılmadı (sipariş/ödeme yüklenmedi).

### 4.4 Veritabanı ve kaynaklar

| Senaryo | `xact_commit` | `xact_rollback` | Deadlock | Eklenen / güncellenen satır | PG aktif maks. | Kilit bekleyen maks. | Uygulama CPU ort. / maks. | PG CPU ort. / maks. | Uygulama belleği (son) |
|---|---|---|---|---|---|---|---|---|---|
| Baseline | 27.641 | 178 | 0 | 4.417 / 10.104 | 2 | 0 | %39 / %79 | %18 / %31 | 590 MiB |
| Ramp-up | 525.465 | 3.231 | 0 | 91.565 / 191.515 | 22 | 17 | %166 / %556 | %111 / %197 | 696 MiB |
| Spike | 18.971 | 1.501 | 0 | 9.558 / 6.130 | 22 | 18 | %224 / %1.545 | %17 / %82 | 763 MiB |
| Sustained | 359.665 | 1.761 | 0 | 64.813 / 165.493 | 8 | 2 | %90 / %561 | %76 / %142 | 664 MiB |

- Rollback sayısı iş reddi sayısıyla örtüşür (ramp-up: 3.233 limit reddi ↔ 3.231 rollback; spike: 1.500 stok reddi ↔ 1.501 rollback): reddedilen T1 transaction'ı geri alınır, kayıt bırakmaz.
- Spike'taki %1.545 CPU tepesi giriş anındadır: 2.000 müşterinin aynı anda bcrypt doğrulaması 16 thread'i doldurur (giriş p50 4,9 sn). Burst sırasında PG CPU düşük kalır.

## 5. Invariant sonuçları

Her senaryodan sonra (warm-up kampanyası dahil) `tests/performance/sql/invariants.sql` perf veritabanında çalıştırıldı. Dört senaryonun hepsinde **tüm kontroller geçti**:

| Kontrol | Baseline | Ramp-up | Spike | Sustained |
|---|---|---|---|---|
| Stok sınırları (`0 <= reserved <= on_hand`, overselling yok) | OK | OK | OK | OK |
| `reserved_quantity` = `ACTIVE` + `PAYMENT_PENDING` toplamı (invariant 5) | OK | OK | OK | OK |
| Müşteri kotası = tutan rezervasyonlar (invariant 6) ve limit aşılmamış | OK | OK | OK | OK |
| Rezervasyon başına tek idempotency kaydı; replay ikinci rezervasyon üretmedi | OK (1.585 = 1.585) | OK (21.641 = 21.641) | OK (1.068 = 1.068) | OK (13.793 = 13.793) |
| Rezervasyon başına tek `ReservationCreated`, expiry başına tek `ReservationExpired` | OK | OK | OK | OK |
| k6'nın `201` sayısı/adedi = DB'deki rezervasyon sayısı/adedi | 1.023 / 1.526 | 21.090 / 30.802 | 500 / 500 | 13.235 / 19.306 |

- Spike'ta 500 stok **tam olarak** tükendi: 500 rezervasyon, `reserved_quantity = 500`, 1.500 `INSUFFICIENT_STOCK`; overselling `0`. Bu, TEST-003'teki 1.000/100 doğruluk testinin 2.000/500 ölçeğinde ve gerçek oturum/CSRF akışıyla tekrarıdır.
- Uygulama loglarında dört senaryoda da `ERROR` ve `WARN` satırı yoktur.

## 6. Gözlemler ve darboğazlar

1. **Darboğaz CPU değil, sıcak stok satırı üzerindeki kilit sırasıdır.** s3'ten itibaren HTTP havuzunun 20 bağlantısı dolu, PostgreSQL'de ortalama 8–13 (en fazla 16–18) bağlantı bir satır kilidi bekliyor; buna karşılık uygulama ~3 çekirdek, PostgreSQL ~1,5 çekirdek kullanıyor (makinede 16 thread var). Rezervasyon transaction'ı (`Architecture.md` §8 kilit sırası: kota → stok satırı → rezervasyon, outbox, idempotency → commit) ürünün tek `inventory` satırını commit'e kadar tutar; aynı ürüne gelen rezervasyonlar sıraya girer. Ölçülen tavan, iki ürün için toplam ~130 rezervasyon/sn'dir (s4).
2. **Okumalar yazmaların arkasında bekliyor.** Okuma endpoint'leri aynı HTTP havuzunu kullanır; kilit bekleyen yazma transaction'ları bağlantıları tuttuğu için s3 sonrasında `GET` isteklerinin gecikmesi de saniyelere çıkar (ramp-up'ta `GET /campaigns/active` p90 2,3 sn).
3. **`503 SERVICE_BUSY` hiç oluşmadı; nedeni Tomcat'in 200 thread'i.** Havuzun önündeki istek thread'i sınırı, havuzda bekleyenleri en fazla 180'de tutuyor (200 − 20 aktif). Bu kuyruk 3 sn'lik `connectionTimeout` dolmadan eriyor (en uzun acquire: ramp-up 2.464 ms, spike 2.322 ms). Fazla istekler Tomcat'in bağlantı kuyruğunda bekliyor ve istemci gecikmesine yansıyor (spike'ta rezervasyon p50 6,1 sn), ancak `503`'e dönüşmüyor. `lock_timeout` (2 sn) da aşılmadı: transient retry `0`, deadlock `0`. Sonuç: mevcut ayarlarla aşırı yük `503` yerine gecikme olarak görünür; en uzun acquire süresi zaman aşımının %80'ine yaklaştığı için daha ağır yük veya daha yavaş bir disk `503` üretebilir.
4. **Outbox dispatcher tepe yükte geride kalıyor.** Ramp-up bittikten 60 sn sonra 4.575 olay hâlâ `PENDING`'di (1.052 `ReservationCreated` + 3.500 `ReservationExpired`); dispatcher 2 thread'le çalışır (§9.5). Baseline ve spike'ta kuyruk boşaldı. Sustained'da (50 it/sn, 1 dk TTL; ~44 `ReservationCreated` + ~30 `ReservationExpired` olayı/sn) koşu bittikten 60 sn sonra 2.413 olay açıktı ve en eski açık olay 49 sn önce oluşturulmuştu; yani dispatcher, gecikmesi düz kalan bir yükte bile olay üretim hızının gerisinde kalıyor. Bu değer `flashforge_outbox_oldest_pending_age_seconds` alarm eşiğinin (120 sn) altındadır, ama uzun süren yükte büyüyebilir.
5. **Spike'ta kayıt tükenmesi doğru ve adil:** 2.000 istekten tam 500'ü başarılı; stok bittikten sonra gelen istekler koşullu UPDATE satırı değiştirmediği için `409 INSUFFICIENT_STOCK` alır. Burst 6,8 sn'de bitti (~294 rezervasyon/sn).
6. **Giriş maliyeti:** bcrypt (maliyet 10) yük altında baskın CPU tüketicisidir; giriş tek başına ~110 ms (baseline p50) sürer. Gerçek bir flash sale'de müşteriler önceden giriş yapmış olacağı için spike senaryosu girişleri burst'ten önceye almıştır.

Bu rapor yalnızca ölçer; ayar değişikliği yapılmadı. Değerlendirilebilecek konular (karar proje sahibine/mimariye aittir): sıcak satır için stok bölümleme veya kuyruklama, okumalar için ayrı havuz ya da önbellek (ADV-001 ölçülmüş bir darboğaz şartı arıyordu; §6.1–6.2 bu ölçümdür), Tomcat thread sayısı ile HTTP havuzu/`connectionTimeout` ilişkisinin bilinçli olarak belirlenmesi, outbox dispatcher thread sayısı, alarm eşiklerinin (`Architecture.md` §13) bu değerlerle gözden geçirilmesi.

## 7. Sınırlamalar

- Tek makine: k6, uygulama ve PostgreSQL aynı CPU'yu paylaşır; Docker Desktop/WSL2 disk ve ağ katmanı üretim ortamını temsil etmez. Sonuçlar donanıma özgüdür ve tek koşudur (tekrar varyansı ölçülmedi).
- Sipariş (T2), ödeme ve mutabakat akışları yüklenmedi; simülatör havuzu boşta kaldı.
- Havuz göstergeleri saniyede 4 örnekle okundu; aradaki kısa tepeler kaçabilir. `hikaricp_connections_acquire_seconds_max` Micrometer'ın kayan penceresidir.
- Tomcat thread metrikleri uygulamada açık değil (`server.tomcat.mbeanregistry.enabled`), bu yüzden Tomcat kuyruğu doğrudan ölçülmedi; çıkarım havuz bekleyen sayısının 180'de sabitlenmesine dayanır.
- Recovery profili (`TestingStrategy.md` §7) TEST-009 kapsamındadır, bu raporda yoktur.
- `.github/workflows/benchmark.yml` (yalnızca `workflow_dispatch`) yazıldı ve `actionlint` ile doğrulandı, ancak GitHub Actions'ta henüz çalıştırılmadı.

## 8. Tekrar çalıştırma

```bash
bash tests/performance/run.sh baseline
bash tests/performance/run.sh rampup
bash tests/performance/run.sh spike
bash tests/performance/run.sh sustained   # varsayılan 50 it/sn, 5 dk, TTL 1 dk
```

Her komut izole `flashforge-perf` yığınını kurar, ölçer, invariant'ları kontrol eder ve `down -v` ile kaldırır; geliştirme veritabanına dokunmaz.

## 9. MVP performans hedefleri (PL-005)

**Durum:** ACCEPTED (27.12.2026). Proje sahibinin genel onayıyla (27.12.2026), ölçümden türetildi.

### 9.1 Nasıl okunur?

- **Ortam:** Hedefler yalnızca §2'deki ortam ve §3'teki yük tanımları için geçerlidir. Başka bir donanımda önce baseline yeniden ölçülür, sonra hedefler o ölçümden türetilir.
- **Dayanak:** "Ölçülen" sütunu önce TEST-008 değerini (25.12.2026, `b1133f1`), ardından 27.12.2026'daki doğrulama koşusunu (`eef6a4e`, aynı makine) verir. Ölçülmemiş hiçbir büyüklüğe hedef yazılmadı (§9.5).
- **Pay:** Gecikme hedefleri ölçülen değerin yaklaşık 1,4–3 katıdır. Gerekçe: k6, uygulama ve PostgreSQL aynı dizüstü bilgisayarı paylaşır, Docker Desktop/WSL2 değişkenlik ekler ve yalnızca iki koşu vardır. Doğruluk hedeflerinde pay yoktur; tek bir ihlal hedefin kaçırılmasıdır.

### 9.2 Hedefler

| # | Senaryo | Büyüklük | Hedef | Ölçülen (25.12 / 27.12) | Pay gerekçesi |
|---|---|---|---|---|---|
| T-01 | Hepsi | Overselling (stoktan fazla satılan adet) | **0** | 0 / 0 | Pay yok: doğruluk koşulu |
| T-02 | Hepsi | Invariant ihlali (`sql/invariants.sql`, 8 kontrol) | **0** | 0 / 0 | Pay yok |
| T-03 | Hepsi | Beklenmeyen HTTP durumu ve replay uyuşmazlığı | **0** | 0 / 0 | Pay yok: sözleşme koşulu. İş reddi (`409`) ve `503` buraya girmez |
| T-04 | Baseline (10 it/sn) | Tüm API p95 / p99 | **≤ 50 / ≤ 100 ms** | 24,4 / 35,2 – 25,2 / 32,3 ms | ~2–3 kat; bu yükte kuyruk yok, sapma makineden gelir |
| T-05 | Baseline | `POST /reservations` p95 / p99 | **≤ 75 / ≤ 100 ms** | 30,9 / 38,4 – 29,0 / 36,2 ms | ~2,5 kat; aynı gerekçe |
| T-06 | Sustained (50 it/sn, 5 dk) | Tüm API p95 / p99 | **≤ 75 / ≤ 150 ms** | 35,6 / 53,4 – 37,2 / 54,7 ms | ~2–3 kat |
| T-07 | Sustained | `POST /reservations` p95 / p99 | **≤ 100 / ≤ 150 ms** | 47,5 / 62,4 – 48,9 / 63,0 ms | ~2–2,5 kat; gecikmenin kırıldığı s3 değerinin (537 ms) belirgin altında |
| T-08 | Baseline, sustained | Karşılanan yük | **Atlanan iterasyon 0** (sustained'da ≥ 200 API isteği/sn) | 0 / 0; 204 / 204 istek/sn | Pay yok: yük sabittir, sistem ya yetişir ya yetişmez |
| T-09 | Ramp-up | En yüksek rezervasyon throughput'u | **≥ 100 rezervasyon/sn** | 131,9 / ölçülmedi | ~%25 pay: tavan, sıcak stok satırındaki kilit sırasıdır (§6.1) ve disk hızına duyarlıdır |
| T-10 | Spike (2.000 müşteri, 500 stok) | Satılan adet | **Tam 500** | 500 / 500 | Pay yok |
| T-11 | Spike | `POST /reservations` p99 ve burst'ün bitişi | **≤ 10 sn** | 6,7 sn ve 6,8 sn – 7,3 sn ve 7,4 sn | ~1,4 kat; üst sınır frontend'in 10 sn'lik istek zaman aşımıdır: daha geç yanıtı müşteri görmez |
| T-12 | Baseline, sustained | `503 SERVICE_BUSY` oranı | **0** | 0 / 0 | Pay yok: havuzda bekleyen istek hiç olmadı |
| T-13 | Spike | `503` ile sonuçlanan mantıksal istek (aynı anahtarla 3 denemeden sonra) | **0** | 0 / 0 (tekil `503` yanıtı da 0) | Tekil `503`'e izin verilir: en uzun havuz beklemesi 2,3–2,4 sn ile 3 sn'lik sınıra yakındır ve `503` + `Retry-After` tasarlanmış davranıştır |
| T-14 | Baseline, spike | Yük bitince outbox'ın boşalması | **≤ 60 sn** | Açık olay 0 / 0 | Ölçüm penceresi 60 sn'dir; daha kısa süre ölçülmedi |
| T-15 | Sustained | Koşudan 60 sn sonra en eski açık olayın yaşı | **≤ 120 sn** | 49 sn / 48 sn (açık olay 2.413 / 2.363) | ~2,5 kat; alarmın uyarı eşiğiyle aynı değer (`Architecture.md` §13) |
| T-16 | Veritabanı kesintisi (10–60 sn) | Kesintideki yanıtlar | **Hepsi `503` + `Retry-After`** | 109 / 109 | Pay yok. Yanıt süresi en fazla 3,3 sn |
| T-17 | Veritabanı kesintisi | PostgreSQL'in başlatılmasından aynı anahtarlı rezervasyonun başarısına | **≤ 30 sn** | En fazla 17,9 sn (§9.3) | ~1,7 kat: süre kesintinin uzunluğuna göre 2–18 sn arasında değişti |
| T-18 | Uygulama çökmesi (`SIGKILL`) | Container'ın başlatılmasından aynı anahtarlı rezervasyonun başarısına | **≤ 30 sn** | En fazla 13,1 sn (§9.3) | ~2,3 kat: açılış süresi CPU'ya bağlıdır |

### 9.3 Toparlanma ölçümü

`tests/performance/recovery.sh`, 27.12.2026, commit `eef6a4e`, §2'deki makine. Kesinti boyunca bir müşteri aynı `Idempotency-Key` ile rezervasyon dener; servis dönünce **aynı anahtar** başarılı olana kadar sürer. Süreler `docker compose start` anından başlar.

| Koşu | Kesinti | Tur | DB kesintisi: ilk okuma (en az / ortanca / en çok) | DB kesintisi: aynı anahtarlı yazma | Uygulama çökmesi: ilk okuma | Uygulama çökmesi: aynı anahtarlı yazma |
|---|---|---|---|---|---|---|
| `20261227-191410` | 10 sn | 5 | 1,5 / 2,0 / 2,4 sn | 2,0 / 2,8 / 3,1 sn | 10,5 / 11,5 / 12,1 sn | 11,2 / 12,3 / 13,1 sn |
| `20261227-191224` | 30 sn | 1 | 17,4 sn | 17,9 sn | 9,9 sn | 10,8 sn |
| `20261227-191758` | 60 sn | 5 | 8,4 / 8,9 / 12,9 sn | 8,9 / 9,4 / 13,4 sn | 9,1 / 9,2 / 9,6 sn | 9,9 / 9,9 / 10,3 sn |

- Her koşunun sonunda invariant'ların tamamı geçti; her anahtar tam bir rezervasyon üretti.
- Uzun kesintiden sonra toparlanma daha uzun sürer. Bunun bağlantı havuzunun yeniden bağlanma aralığından geldiği düşünülüyor, ancak ayrıca kanıtlanmadı.
- **Kesintide yanıtsız kalan tek istek (açıklama 28.12.2026'da eklendi):** Kesintiye ulaşan ilk koşuda (`20261227-185853`) bir istek 15 sn içinde yanıt almadı ve koşu başarısız sayıldı. Windows olay günlüğüne göre bilgisayar koşu başladıktan 26 sn sonra uykuya geçti (18:59:19 – 19:12:04). İsteğin süresinin uykuda dolduğu bundan çıkarılmıştır, doğrudan kaydı yoktur. Sonraki 109 kesinti isteğinde tekrarlamadı (en yavaş yanıt 3,3 sn). Script artık yanıtsız isteğin curl çıkış kodunu ve süresini yazar.

### 9.4 Kontrol

```bash
CHECK_TARGETS=1 bash tests/performance/run.sh baseline spike sustained   # T-01 – T-08, T-10 – T-13
bash tests/performance/recovery.sh                                       # T-16 – T-18 için ölçüm
OUTAGE_SECONDS=60 bash tests/performance/recovery.sh
```

- `CHECK_TARGETS=1`, gecikme, yük ve `503` hedeflerini k6 eşiği yapar; aşılırsa komut başarısız olur. T-14 ve T-15 koşu logundaki outbox satırlarından okunur. T-09 için `run.sh rampup` gerekir.
- 27.12.2026 doğrulama koşusu (`20261227-192542` baseline, `20261227-192851` spike, `20261227-193140` sustained; imaj `sha256:127cf61778c1…`, commit `eef6a4e`) bu eşiklerle geçti (çıkış kodu `0`). Ramp-up yeniden koşulmadı.
- Hedefler CI'da kontrol edilmez: paylaşılan CI makinesi §2'deki ortam değildir.

### 9.5 Hedef yazılmayan büyüklükler

| Büyüklük | Neden |
|---|---|
| Sipariş ve ödeme akışının gecikmesi | Yük altında ölçülmedi (§7) |
| 50 it/sn üzerindeki gecikme | Kırılma 50–100 it/sn arasındadır (§4.2); üzerinde gecikme yükün büyüklüğüne bağlıdır, sabit bir hedef anlamlı değildir |
| Ramp-up tepesinden sonra outbox gecikmesi | Yalnızca açık olay sayısı ölçüldü (60 sn sonra 4.575), yaş ölçülmedi |
| Uzun süreli (saatler) yük, birden fazla uygulama kopyası | Ölçülmedi; çoklu kopyanın yalnızca doğruluğu sınandı (ADV-003, 29.12.2026) |
| Giriş (`POST /auth/login`) gecikmesi | Süreyi bilerek seçilen bcrypt maliyeti belirler (§6.6) |
