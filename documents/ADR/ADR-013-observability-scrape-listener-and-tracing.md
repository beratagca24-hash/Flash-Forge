# ADR-013 — Gözlemlenebilirlik: Ayrı Scrape Dinleyicisi, Micrometer Tracing ve Yerel Prometheus/Grafana/Tempo

- **Durum:** Accepted (24.12.2026 — proje sahibinin OPS-003 ve OPS-004 onayı)
- **Tarih:** 24.12.2026
- **İlgili:** ADR-010, ADR-011, ADR-012, BE-005, OPS-002, OPS-003, OPS-004

## Bağlam

OPS-002 metrikleri Micrometer meter'ları olarak kaydetti ve `/actuator/metrics` ile yalnızca `ADMIN` oturumuna açtı (`Architecture.md` §12, §13). Prometheus ve Grafana `ProjectTechnology.md` §7'de DEFERRED'dı; proje sahibi 24.12.2026'da OPS-003 (Prometheus + Grafana) ve OPS-004 (OpenTelemetry tracing) görevlerini onayladı.

Çözülmesi gereken noktalar:

- Prometheus oturumsuz bir istemcidir. Security chain'de `/actuator` altında `health` dışındaki her yol `ADMIN` oturumu ister ve bu kural değişmemelidir. `/actuator/health` ana portta herkese açık ve detaysız kalmalıdır.
- Trace bağlamı HTTP isteğinde ve worker akışında izlenebilmelidir. Tek bir enstrümantasyon sistemi kullanılmalıdır.
- Correlation ID (BE-005, `X-Correlation-ID`) iş/istek kimliğidir; outbox olaylarında ve kayıtlarda saklanır. Trace ID onun yerine geçmemelidir.
- Span'lerde parola, oturum ID'si, CSRF token'ı, istek gövdesi veya kişisel veri bulunmamalıdır. Metrik etiketleri düşük kardinaliteli olmalıdır.

## Karar

1. **Scrape yolu: ayrı bir Tomcat dinleyicisi (connector).**
   - Uygulama `flashforge.metrics.scrape.port` (varsayılan `8081`) üzerinde ikinci bir dinleyici açar. Bu dinleyici yalnızca `GET /actuator/prometheus` isteğine yanıt verir; diğer her yol ve metot gövdesiz `404` alır. Filtre zincirin en başında çalışır; API, oturum ve diğer actuator endpoint'leri bu porttan erişilemez.
   - Ayrı bir security filter chain (`@Order(0)`) yalnızca bu isteği eşler ve oturumsuz geçirir: CSRF yok, oturum oluşturulmaz, cookie yazılmaz. Eşleme isteğin geldiği soketin yerel portuna göre yapılır (`HttpServletRequest#getLocalPort`); istemci bunu header ile taklit edemez.
   - Ana porttaki kurallar değişmedi: `/actuator/prometheus` orada da açıktır ama `ADMIN` oturumu ister (anonim `401`, `CUSTOMER` `403`). `/actuator/health` herkese açık ve detaysız kalır.
   - Güvenlik ağa dayanır: dinleyici varsayılan olarak `127.0.0.1`'e bağlanır (`flashforge.metrics.scrape.address`). Container `0.0.0.0` kullanır ve Docker Compose bu portu host'a **yayınlamaz**; Prometheus uygulamayı Compose ağı üzerinden `app:8081` adresinden okur. Production'da bu port yalnızca izleme ağına açılmalıdır.
2. **Metrikler:** `micrometer-registry-prometheus` (Boot BOM) eklendi. İş metrikleri Micrometer `Observation` ile kaydedilir: bir observation hem span hem timer'dır (`<ad>_seconds_count/sum/max`). Sonuç `outcome` etiketiyle sabit bir kümeden verilir. Kayıt ID'leri yalnızca span'e yazılır, metrik etiketi olmaz. `http.server.requests` gecikmesi için sabit histogram kovaları (5 ms – 10 sn) tanımlandı; p50/p95/p99 Prometheus'ta `histogram_quantile` ile hesaplanır. `/actuator/**` istekleri gözlemlenmez; böylece scrape'ler trafik veya trace olarak sayılmaz.
3. **Tracing:** Spring Boot 4.2'nin kendi desteği kullanılır: `spring-boot-starter-opentelemetry` (Micrometer Tracing + OpenTelemetry bridge + OTLP span exporter; sürümler Boot BOM'dan). OpenTelemetry Java agent kullanılmaz. Starter'ın OTLP metrik registry'si (`micrometer-registry-otlp`) dışlandı; metrikler yalnızca Prometheus'a gider.
   - Propagation: yalnızca W3C trace context (`traceparent`), hem gelen hem giden.
   - HTTP server span'leri otomatiktir. Spring Security'nin istek başına eklediği span'ler kapatıldı (`management.observations.enable.spring.security=false`).
   - İş span'leri: `reservation create`, `inventory reserve`, `order create`, olay başına `outbox dispatch`, attempt başına `payment reconciliation`, birim başına `reservation expiry`.
   - Worker birimleri (outbox olayı, mutabakat attempt'i, süresi dolan rezervasyon) worker thread'inde aktif observation olmadan başlar. Bu yüzden her birim **kendi trace'ini** başlatır. İsteğe bağlantı correlation ID ile kurulur. Manuel mutabakat (OPS-005) Admin isteğinin trace'inde bir alt span olur.
   - İşi olmayan worker birimleri (`outcome=none_due`) timer'da sayılır ama span'leri export edilmez (`SpanExportingPredicate`). Böylece saniyede bir çalışan boşta bir worker, her turda bir trace üretmez.
   - Export: `FLASHFORGE_TRACING_EXPORT_ENABLED` (varsayılan `false`; Compose'taki app container'ında `true`), `FLASHFORGE_TRACING_OTLP_ENDPOINT`, `FLASHFORGE_TRACING_SAMPLING_PROBABILITY` (varsayılan `0.1`; Compose'ta `1.0`). Span'ler arka plandaki batch işlemcisiyle gönderilir. Collector çalışmıyorsa log'a hata yazılır; istekler yavaşlamaz ve başarısız olmaz.
4. **Correlation ID ve trace ID:** Correlation ID iş/istek kimliği olarak kalır. Her span'e yüksek kardinaliteli `flashforge.correlation_id` özniteliği olarak eklenir; baggage olarak yayılmaz. Log deseni ikisini birlikte yazar: `[correlationId] [traceId,spanId]`.
5. **JDBC span'leri eklenmedi:** Boot 4.2 BOM'unda yönetilen bir JDBC observation modülü yoktur. `datasource-micrometer` ayrı sürüm yönetimi gerektiren ikinci bir enstrümantasyon kütüphanesi olurdu. Veritabanı süresi, iş span'lerinin süresinde ve Hikari metriklerinde görünür.
6. **Yerel gözlemlenebilirlik yığını:** Compose'ta yeni `observability` profili: `prom/prometheus:v3.17.0`, `grafana/grafana:13.4.1`, `grafana/tempo:2.10.11` (Tempo 3.x yerine 2.x serisinin bakım sürümü; yerel tek-binary yapılandırması 2.x'te belgelidir). Bütün portlar `127.0.0.1`'e bağlıdır. Grafana'nın veri kaynakları ve dashboard'u dosyadan provision edilir (`infrastructure/observability/`). Admin kullanıcısı `.env`'den gelir: parola yoksa Grafana başlamaz. Anonim erişim kapalıdır. §13'teki PROPOSED alarmlar Prometheus kural dosyasına taşındı; Alertmanager kurulmadı.

## Alternatifler

**`management.server.port` (Boot'un ayrı management portu):** Bütün actuator endpoint'lerini ayrı porta taşır. Ana porttaki herkese açık `/actuator/health` ve OPS-002'nin `ADMIN` oturumlu `/actuator/metrics` erişimi kaybolurdu; bu iki kural korunmalıydı.

**Kimlik doğrulamalı scrape (Basic veya bearer token):** Oturum tabanlı chain'e ikinci bir kimlik doğrulama yöntemi ekler. Ayrıca bir sırrın üretilmesini, döndürülmesini ve Prometheus'a dosya olarak verilmesini gerektirir. Seçilen tasarımda sır yoktur, kontrol ağ seviyesindedir. Production'da ağ izolasyonu mümkün değilse bu alternatif yeniden değerlendirilir.

**OpenTelemetry Java agent:** Boot'un Micrometer Observation altyapısının yanında ikinci bir enstrümantasyon sistemi olurdu (çift span, iki yapılandırma).

**Jaeger all-in-one:** Hafif ve yapılandırmasızdır. Ancak Tempo, Grafana provisioning ile doğal entegre olur ve Prometheus exemplar'larından trace'e bağlantı verir.

**OTLP ile metrik push:** Prometheus scrape modeliyle çakışır; ikinci bir metrik yolu olurdu.

## Sonuçlar

- `shared.observability`: `MetricsScrapeListener`, `MetricsScrapeConfiguration`, `ObservabilityConfiguration`, `Observations`. `SecurityConfiguration`'a scrape chain'i eklendi.
- Testler: `MetricsScrapeIT` (erişim kuralları, üç havuz, iş metrikleri, kimlik içermeyen etiketler), `TracingIT` (W3C devamı, log deseni, span hiyerarşisi, sır yokluğu, worker'ın kendi trace'i, kapalı collector), `OperationalMetricsIT` güncellendi; unit testlerde observation sayaçları.
- Production'da scrape portunun ağ kuralı ve sampling oranı dağıtımı yapanın sorumluluğundadır. Alarm eşikleri ilk benchmark'tan sonra gözden geçirilir.
