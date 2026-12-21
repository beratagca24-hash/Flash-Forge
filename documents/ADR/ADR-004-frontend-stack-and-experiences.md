# ADR-004 — Frontend Stack ve İki Arayüz Yaklaşımı

- **Durum:** Accepted (başlangıç kararı)
- **Tarih:** 21.12.2026

## Bağlam

FlashForge'un hem müşteriye dönük bir kampanya/satın alma deneyimi hem de operasyonları izleyen yönetim arayüzü olması gerekir. Geliştiricinin HTML, CSS ve JavaScript temeli vardır.

## Karar

Tek frontend uygulamasında **React + TypeScript + Vite + Tailwind CSS v4** kullanılacaktır. Storefront ve Admin Dashboard farklı route/layout alanlarına sahip olacaktır.

## Görsel karar

Sağlanan Shop referans dokümanı Storefront için ilham kaynağıdır. Admin Dashboard aynı marka kimliğini koruyabilir ancak yoğun tablo, filtre, metrik ve operasyon akışları için daha kompakt ve erişilebilir bir tasarım kullanacaktır.

## Alternatifler

- İki bağımsız frontend uygulaması: İlk sürümde tekrar ve deployment maliyeti oluşturur.
- Yalnızca vanilla HTML/CSS/JS: Component/route/state karmaşıklığı büyüdüğünde bakım zorlaşır.

## Sonuçlar

- Ortak API client ve server state yaklaşımı kullanılır.
- TanStack Query server state için; yerel React state UI state için kullanılır.
- Redux/Zustand ilk sürüme eklenmez.
- Design token'ların çalışma zamanı kaynağı tek `theme.css` dosyasıdır.
- Frontend sürümleri kurulum aşamasında uyumlulukla birlikte sabitlenir.
