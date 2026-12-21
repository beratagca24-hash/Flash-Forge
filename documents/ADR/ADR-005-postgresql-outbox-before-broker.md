# ADR-005 — İlk Event Processing Katmanı Olarak PostgreSQL Outbox

- **Durum:** Accepted for MVP
- **Tarih:** 21.12.2026

## Bağlam

Sipariş/rezervasyon gibi iş verisi commit edildiği halde event ayrı bir broker'a gönderilemezse dual-write tutarsızlığı ortaya çıkabilir. İlk sürümde Kafka/RabbitMQ eklemek operasyonel karmaşıklığı artırabilir.

## Karar

İlgili iş verisi ve Outbox event kaydı aynı PostgreSQL transaction'ında yazılır. Background worker Outbox kayıtlarını claim eder ve handler'ları idempotent şekilde çalıştırır. İlk MVP için ayrı broker zorunlu değildir.

## Alternatifler

- DB commit ardından doğrudan broker publish: İki ayrı sistem arasında dual-write riski.
- İlk günden Kafka: Uygun bir ileri aşama seçeneği ancak MVP için ek operasyon yükü.
- Sadece senkron işlem: Retry/recovery ve gevşek bağlı event akışları için sınırlı.

## Sonuçlar

- Worker lease, retry, backoff, Dead Letter ve idempotency tasarlanmalıdır.
- Exactly-once delivery iddiası yapılmaz; at-least-once işleme ve idempotent handler hedeflenir.
- Kafka daha sonra ölçüm ve gereksinimle yeni ADR üzerinden değerlendirilebilir.
- Olay tipleri, üreticileri, işleyicileri ve handler idempotency anahtarları `Architecture.md` §6.9 olay kataloğunda tutulur (21.12.2026: bölüm numarası v0.3'te §6.5'ten §6.9'a taşındı; claim/lease ayrıntıları ADR-010'dadır — Accepted). MVP'deki tek iş handler'ı, ödemeyi başlatan `OrderCreated` handler'ıdır.
