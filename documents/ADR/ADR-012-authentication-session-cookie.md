# ADR-012 — Kimlik Doğrulama: Spring Session JDBC + HttpOnly Cookie

- **Durum:** Accepted (21.12.2026 — kullanıcı onayı, PL-004)
- **Tarih:** 21.12.2026
- **İlgili:** ADR-004, ADR-007, ADR-011

## Bağlam

Projede iki kullanıcı tipi var: kendi rezervasyon ve siparişlerine erişen müşteriler ve Admin endpoint'lerini kullanan yöneticiler. Denetim (F-05) kimlik zincirinde şu eksikleri buldu:

- Kullanıcı tablosu yoktu.
- Kimliği doğrulanmış kullanıcıyı (principal) çözen bir mekanizma yoktu.
- Sahiplik (ownership) kontrolünü uygulayan bir görev yoktu.

Bu kararı etkileyen bağlam:

- Frontend tek bir React SPA'dır ve backend ile **aynı origin'den** sunulur. Geliştirmede Vite proxy, production'da reverse proxy kullanılır.
- Uygulama birden fazla instance ile test edilecektir.
- Projede Redis yoktur (ADR-003, ProjectTechnology).

## Karar

1. **Oturum yönetimi:**
   - Sunucu tarafında oturum tutulur; oturumlar Spring Session JDBC ile PostgreSQL'de saklanır.
   - Tarayıcıya yalnızca oturum cookie'si gönderilir. Bu cookie `HttpOnly` ve `SameSite=Lax`'tir; production'da `Secure` da olur.
   - Boşta kalma zaman aşımı 30 dakikadır.
   - Session fixation koruması etkindir: girişte oturum ID'si değiştirilir.
2. **CSRF:**
   - `CookieCsrfTokenRepository` kullanılır. `XSRF-TOKEN` cookie'si JavaScript tarafından okunabilir. SPA bu değeri `X-XSRF-TOKEN` header'ıyla gönderir.
   - Spring Security'nin SPA için önerdiği CSRF yapılandırması, kullanılan sürümün resmi dokümantasyonuna göre SEC-002'de doğrulanır.
3. **CORS:**
   - Aynı origin kullanıldığı için CORS yapılandırması gerekmez.
   - İleride farklı bir origin gerekirse açık bir izin listesi (allowlist) kullanılır; `*` kullanılmaz.
4. **Kullanıcılar ve roller:**
   - `users` tablosunda `role` alanı `CUSTOMER` veya `ADMIN` olabilir.
   - ProjectInfo'daki "operasyon kullanıcısı" MVP'de `ADMIN` rolüyle karşılanır. Ayrı bir `OPERATOR` rolü ileri aşamadır.
   - Parolalar `DelegatingPasswordEncoder` ile saklanır (varsayılan bcrypt).
   - MVP'de hesaplar seed/demo mekanizmasıyla oluşturulur. Müşterinin kendi kendine kayıt olması MVP dışındadır.
5. **Principal:**
   - Müşteri kimliği yalnızca `SecurityContext` üzerinden alınır (`CurrentUser`).
   - Request body, query parametresi veya header'daki `customerId` değerlerine **asla** güvenilmez; bu tür alanlar API'de bulunmaz.
6. **Sahiplik kontrolü:**
   - Müşteri sorguları `WHERE id = :id AND customer_id = :principalId` koşuluyla çalışır.
   - Kayıt bulunamazsa veya kullanıcının değilse `404 *_NOT_FOUND` döner; böylece kayıtların varlığı dışarıdan tahmin edilemez.
   - Admin endpoint'leri `ROLE_ADMIN` gerektirir.
7. **Endpoint'ler:** `POST /api/v1/auth/login`, `POST /api/v1/auth/logout`, `GET /api/v1/auth/me`.

## Alternatifler

**JWT Bearer:**

- Token localStorage'da tutulursa bir XSS açığıyla çalınabilir. Cookie'de tutulursa CSRF sorunu yeniden ortaya çıkar.
- Token iptal edebilmek için kısa ömürlü access token + refresh token rotasyonu + bir engelleme listesi gerekir. Sonuçta yine sunucu tarafında durum tutulmuş olur.
- Aynı origin'den sunulan tek bir SPA için ek bir fayda sağlamaz.
- Global araç setindeki `spring-security-jwt` skill'i bu yaklaşımı varsayılan kabul eder. Bu ADR bilinçli olarak ondan ayrılır.

**Bellek içi oturum:** Çok instance'lı çalışmada sticky session gerektirir; ADV-003 testleri bunu doğrulayamaz.

**Redis ile oturum:** Yeni bir altyapı ekler. ADR-003'ün ve ProjectTechnology'nin "ölçmeden ekleme" ilkesine aykırıdır.

## Sonuçlar

- DB-012: `users` tablosu ve Spring Session şeması, Flyway migration'ı olarak eklenir. Spring Session'ın sağladığı PostgreSQL şema betiği kullanılan sürümle uyumlu olarak alınır.
- SEC-002: security filter chain, oturum cookie'si, CSRF ve admin yetkilendirmesi.
- SEC-003: kullanıcı kayıtları, giriş/çıkış, principal çözümü ve sahiplik kontrolü.
- Idempotency kapsamı `principal_id` içerir (ADR-007).

## Onaylanan noktalar (21.12.2026)

1. Oturum + Spring Session JDBC (JWT yerine).
2. `CookieCsrfTokenRepository` + `SameSite=Lax`.
3. Yalnızca `CUSTOMER` ve `ADMIN` rolleri; `OPERATOR` rolü ileri aşamada.
4. Müşterinin kendi kendine kayıt olmasının MVP dışında kalması.
5. 30 dakikalık boşta kalma zaman aşımı.
