# ADR-002 — İlk Sürümde Modular Monolith Kullanımı

- **Durum:** Accepted
- **Tarih:** 21.12.2026

## Bağlam

FlashForge bir bitirme/portfolyo projesidir. Domain karmaşıktır ancak ilk sürümde bağımsız servislerin ayrı deployment, network failure ve distributed transaction maliyetleri öğrenme hedefini gölgeleyebilir.

## Karar

Backend, tek bir deploy edilebilir Spring Boot uygulaması olarak geliştirilecektir. Catalog, Campaign, Inventory, Reservation, Order, Payment, Outbox, Identity ve Operations modülleri paket ve bağımlılık sınırlarıyla birbirinden ayrılacaktır.

> **21.12.2026 düzeltmesi:** Identity modülü `Architecture.md` §4'te tanımlı olduğu hâlde bu listede eksikti. Bu bir karar değişikliği değil, listeyi mimari belgeyle eşleyen bir düzeltmedir.

## Alternatifler

- Baştan mikroservis: Daha fazla deployment ve dağıtık iletişim maliyeti; ilk aşama için reddedildi.
- Katmansız tek paket monolith: Modül sınırlarını belirsizleştireceği için reddedildi.

## Sonuçlar

- Modül içi sınıflar başka modüllere doğrudan açılmamalıdır.
- Ortak transaction yönetimi sadeleşir.
- Gelecekte servis ayrıştırma ancak ölçülebilir ihtiyaç ve yeni ADR ile yapılır.
