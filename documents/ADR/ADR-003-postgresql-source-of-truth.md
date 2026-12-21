# ADR-003 — Stok Doğruluğunda PostgreSQL'in Tek Otorite Olması

- **Durum:** Accepted
- **Tarih:** 21.12.2026

## Bağlam

FlashForge'un temel problemi eşzamanlı rezervasyonlarda overselling'i önlemektir. Cache verisinin gecikmesi veya kaybı stok doğruluğunu bozmamalıdır.

## Karar

Stok bakiyesi PostgreSQL'de tutulur. `on_hand_quantity` ve `reserved_quantity` alanları transaction ve constraint'lerle korunur. Kullanılabilir miktar `on_hand_quantity - reserved_quantity` olarak hesaplanır. Redis ileride yalnızca cache/rate limiting gibi amaçlarla değerlendirilebilir; stok kararının tek otoritesi olmayacaktır.

## Alternatifler

- Redis stok değerini ana kaynak yapmak: Kalıcılık, tutarlılık ve çoklu işlem koordinasyonu gereksinimlerini gereksiz karmaşıklaştırır.
- Önce uygulamada oku, sonra yaz: Eşzamanlı isteklerde race condition oluşturabilir.

## Sonuçlar

- Atomik koşullu SQL ve/veya gerekli locking uygulanır.
- CHECK/UNIQUE/FK constraint'leri kullanılır.
- Gerçek PostgreSQL üzerinde concurrency testleri zorunludur.
