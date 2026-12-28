# FlashForge — API Specification

**Doküman durumu:** Uygulanan sözleşme (28.12.2026'da kodla karşılaştırıldı, §9)
**Sürüm:** 0.7
**Son güncelleme:** 28.12.2026 (DOC-002: kodla eşleştirme; önceki: simülatör senaryo endpoint'i)
**API tipi:** REST + JSON
**Base path:** `/api/v1`

> Bu belge uygulanan API'yi, iş kurallarını ve varsayımları anlatır. OpenAPI dokümanı controller ve DTO'lardan üretilir (§9) ve bu belgeyle senkron tutulur. ADR-006–ADR-012'ye dayanan kurallar 21.12.2026 itibarıyla **ACCEPTED**'tır; §10'da ADR'ye bağlı olmayan satırlar PROPOSED kalır.

## 1. Genel kurallar

- **İçerik:** Content type `application/json`. Tarih/saat değerleri ISO-8601 UTC formatındadır (`Z` ile biter).
- **Kimlikler:** UUID kullanılır. Kullanıcıya gösterilen sipariş numarası (`orderNumber`) ayrı bir alandır.
- **Para:** Tutarlar JSON **string** olarak gönderilir (ör. `"1299.90"`), para birimi ayrı bir `currency` alanındadır. Backend `BigDecimal` kullanır.
- **Sayılar:** Miktar alanları JSON integer'dır. Ondalıklı sayı (`1.5`, `1.0`) ve string (`"2"`) reddedilir. Jackson'ın sayı ve string dönüştürme (coercion) özellikleri kapatılır.
- **Enum alanları** yalnızca adıyla verilir (ör. `"INACTIVE"`). Enum'un sıra numarası (`1` veya `"1"`) `400 VALIDATION_FAILED` alır (27.12.2026'ya kadar kabul ediliyordu).
- **Liste endpoint'leri** sayfalama kullanır (§6).
- **Kimlik doğrulama:** Tüm `POST /reservations`, `POST /orders`, `GET /reservations/*`, `GET /orders`, `GET /orders/*` ve `/admin/*` endpoint'leri oturum gerektirir (ADR-012).
- **Principal:** Müşteri kimliği yalnızca oturumdan alınır. İstek gövdesinde `customerId` alanı yoktur; gönderilse bile yok sayılır. `GET /orders`'ta query parametresi olarak `400` alır (§4.9).
- **Doğrulama:** Backend fiyatı, kampanya uygunluğunu ve stok miktarını kendi kayıtlarından doğrular.

### 1.1 Idempotency (ADR-007)

- `POST /reservations`, `POST /orders` ve `POST /admin/inventory/{productId}/adjustments` istekleri `Idempotency-Key` header'ı gerektirir.
- **Anahtar formatı:** 1–255 karakter, `[A-Za-z0-9_-]`. UUID önerilir.
  - Header yoksa → `400 IDEMPOTENCY_KEY_MISSING`.
  - Format geçersizse → `400 IDEMPOTENCY_KEY_INVALID`.
- **Kapsam:** `(scope, principal, key)`. Farklı kullanıcıların aynı anahtarı kullanması birbirini etkilemez.
- **Hash:** `request_hash`, kanonik request body ve path parametrelerinden hesaplanan SHA-256 değeridir.
- **Garanti:** Bir anahtar **en fazla bir iş etkisi** üretir.
- **Davranış:**
  - **Aynı anahtar ve aynı içerik**, önceki istek başarılıysa: Saklanan yanıt aynen döner ve `Idempotent-Replayed: true` header'ı eklenir.
  - **Aynı anahtar ve farklı içerik:** `409 IDEMPOTENCY_KEY_REUSED`.
  - **Yalnızca başarılı (2xx) yanıtlar saklanır.** İş hatası alan istek aynı anahtarla tekrar gönderilirse yeniden çalıştırılır ve farklı sonuç alabilir.
  - **Eşzamanlı aynı anahtar:** İkinci istek birincinin sonucunu bekler; ardından replay edilir veya normal işlenir.
- **Saklama süresi:** En az 24 saat. Kayıt tabloda durduğu sürece replay edilir.
- **Replay'de `Location`:** Header saklanmaz; body'deki kimlikten yeniden üretilir.
- **Varsayımlar (RES-001, 22.12.2026; belge bu noktaları tanımlamıyordu):**
  - Kanonik içerik, doğrulanmış alanlardan sabit biçimde üretilir (rezervasyonda `campaignId`, `productId`, `quantity`). Alan sırası, boşluklar ve yok sayılan alanlar (`customerId` gibi) hash'i değiştirmez.
  - Body doğrulaması (`400 VALIDATION_FAILED`) idempotency claim'inden önce yapılır (`Architecture.md` §6.1). Geçersiz bir istek hiçbir kayda dokunmaz; anahtar daha önce kullanılmış olsa bile `400` döner.
  - Header var ama değeri boşsa `400 IDEMPOTENCY_KEY_INVALID` döner; `IDEMPOTENCY_KEY_MISSING` yalnızca header hiç yokken döner.
  - Eşzamanlı ikinci istek, ilk transaction'ı en fazla HTTP havuzunun `lock_timeout` süresi (2 sn) kadar bekler. Daha uzun bir beklemede retry'lar tükenir ve `503 SERVICE_BUSY` döner; aynı anahtarla tekrar denemek güvenlidir.

## 2. Ortak header'lar

| Header | Yön | Açıklama |
|---|---|---|
| `Content-Type: application/json` | İstek | Body taşıyan isteklerde |
| `Idempotency-Key` | İstek | §1.1 |
| `X-XSRF-TOKEN` | İstek | Durum değiştiren tüm isteklerde (POST, PUT, PATCH, DELETE); değer `XSRF-TOKEN` cookie'sinden okunur |
| Session cookie | İstek | `HttpOnly`, `SameSite=Lax`, production'da `Secure` (ADR-012) |
| `X-Correlation-ID` | İstek/Yanıt | İsteğe bağlı; gönderilmezse backend üretir; yanıtta her zaman döner |
| `Idempotent-Replayed: true` | Yanıt | Saklanan sonucun replay'i |
| `Location` | Yanıt | `201 Created` yanıtlarında |
| `Retry-After` | Yanıt | `503 SERVICE_BUSY` yanıtlarında (saniye) |

**`X-Correlation-ID` biçimi:** 1–64 karakter; yalnızca `A-Z`, `a-z`, `0-9`, `.`, `_`, `-`. Bu kurala uymayan değer isteği reddettirmez: yok sayılır ve backend yeni bir UUID üretir. Reddedilen değer loglanmaz.

## 3. Kimlik doğrulama endpoint'leri (SEC-003)

| Method | Endpoint | Açıklama | Yanıt |
|---|---|---|---|
| `GET` | `/auth/csrf` | CSRF token cookie'sinin oluşturulmasını sağlar | `204` |
| `POST` | `/auth/login` | `{ "email", "password" }`. CSRF gerekir. Başarılı girişte oturum ID'si yenilenir | `200 { id, email, displayName, role }`; hatalı bilgide `401 INVALID_CREDENTIALS` |
| `POST` | `/auth/logout` | Oturumu sonlandırır | `204` |
| `GET` | `/auth/me` | Mevcut kullanıcıyı döndürür | `200` veya `401 AUTHENTICATION_REQUIRED` |

- Müşterinin kendi kendine kayıt olması MVP kapsamı dışındadır; demo hesapları seed ile oluşturulur.
- Girişin kaba kuvvete karşı korunması (rate limiting) MVP dışındadır ve risk olarak not edilmiştir.

## 4. Storefront endpoint'leri

### 4.1 Ürün listeleme

`GET /products?page=0&size=20&sort=name,asc&q=...`

Örnek yanıt:

```json
{
  "items": [
    { "id": "7b84b7a2-8f17-4d93-ae3c-9cf7a1d128d1", "sku": "FF-1001", "name": "Demo Product",
      "unitPrice": "1299.90", "currency": "TRY", "status": "ACTIVE" }
  ],
  "page": 0, "size": 20, "totalElements": 1, "totalPages": 1
}
```

**Uygulama (CAT-002; varsayımlar 24.12.2026, belge görünürlüğü, filtre ve sıralama alanlarını tanımlamıyordu):**

- Oturum gerekmez (SEC-002: `GET /products/**` herkese açık); oturumlu istek de aynı yanıtı alır.
- **Görünürlük:** Yalnızca `ACTIVE` ürünler listelenir. `INACTIVE` ve `ARCHIVED` ürünler rezerve edilemediği için (`Architecture.md` §6.11) storefront'ta hiç görünmez; durumu değişen ürün bir sonraki istekte listeden çıkar veya listeye döner. `status` alanı sözleşme gereği yanıtta kalır ve her zaman `ACTIVE`'dir.
- **Satır gövdesi:** `{ id, sku, name, unitPrice, currency, status }`; `unitPrice` string'dir. Stok, oluşturma/güncelleme zamanı gibi iç alanlar yoktur.
- **Sayfalama ve allowlist:** §5.5'teki ortak liste kuralları (`page`, `size` 1–100, tekrar eden/bilinmeyen/boş parametre `400 VALIDATION_FAILED`). `sort`: `name` (varsayılan, `asc`), `unitPrice`, `createdAt`; eşitlikte `id`. Sayfa ve toplam salt okunur REPEATABLE READ snapshot'ından okunur.
- **`q`:** Baştaki ve sondaki boşluk atılır, en fazla 100 karakterdir; ürün adında veya SKU'da büyük/küçük harf duyarsız alt dize araması yapar. `%` ve `_` joker değildir, yalnızca kendileriyle eşleşir. `q` için index yoktur (ölçüm yok; katalog küçük); ihtiyaç ölçülürse `pg_trgm` ayrıca değerlendirilir.
- Durum filtresi yoktur: müşteri pasif ürünleri göremez.

### 4.2 Ürün detayı

`GET /products/{productId}`

- Bulunamazsa `404 PRODUCT_NOT_FOUND`.
- İç stok alanları expose edilmez.
- **Uygulama (CAT-002, 24.12.2026):** Gövde `{ id, sku, name, description, unitPrice, currency, status }`; açıklaması olmayan üründe `description` `null`'dır. `INACTIVE` veya `ARCHIVED` ürün, bilinmeyen ürün gibi `404 PRODUCT_NOT_FOUND` döner (varlığı sızmaz). UUID olmayan ID `400 VALIDATION_FAILED`.

### 4.3 Aktif kampanyalar

`GET /campaigns/active`

- `effectiveStatus = ACTIVE` olan kampanyaları ve ürün tekliflerini döndürür.
- Etkin durum backend'de DB saatine göre hesaplanır (`Architecture.md` §6.11).
- **Uygulama (CAM-004; varsayımlar 24.12.2026, belge yanıt gövdesini ve sayfalamayı tanımlamıyordu):**
  - Oturum gerekmez. Liste olduğu için §6 sayfalamasını kullanır: `200 { items, page, size, totalElements, totalPages }`; filtre yoktur; `sort`: `endsAt` (varsayılan, `asc`: en yakın biten önce), `startsAt`, `name`; eşitlikte `id`. Bilinmeyen parametre `400 VALIDATION_FAILED`.
  - Koşul `status = 'PUBLISHED' AND starts_at <= :now AND :now < ends_at`'tir. `:now`, salt okunur REPEATABLE READ transaction'ının başında bir kez okunan DB saatidir (`clock_timestamp()`); sayfa, toplam ve yanıttaki `effectiveStatus` aynı anla hesaplanır (OPS-005 overdue listesiyle aynı yöntem). `DRAFT`, `SCHEDULED` ve bitmiş (`ENDED` veya `ends_at` geçmiş) kampanyalar listede yoktur.
  - Satır gövdesi §4.4'teki kampanya gövdesidir; her kampanya bütün görünür tekliflerini taşır. Bir sayfa için kampanya, teklif ve ürün bilgisi toplam üç sorguyla okunur (kampanya başına sorgu yok).

### 4.4 Kampanya detayı

`GET /campaigns/{campaignId}`

- Yanıt: `effectiveStatus` (`SCHEDULED`, `ACTIVE`, `ENDED`), `startsAt`, `endsAt` ve ürün teklifleri.
- `DRAFT` kampanyalar storefront'ta görünmez; bu durumda `404 CAMPAIGN_NOT_FOUND` döner.
- **Uygulama (CAM-004; varsayımlar 24.12.2026):**
  - Gövde:

```json
{
  "id": "5d1c0f8e-2b4a-4c55-9a77-0c1f6e2d9b10",
  "name": "Winter sale",
  "startsAt": "2026-12-24T09:00:00Z",
  "endsAt": "2026-12-24T21:00:00Z",
  "effectiveStatus": "ACTIVE",
  "offers": [
    { "productId": "7b84b7a2-8f17-4d93-ae3c-9cf7a1d128d1", "sku": "FF-1001", "name": "Demo Product",
      "unitPrice": "1299.90", "salePrice": "999.90", "currency": "TRY", "maxQuantityPerCustomer": 2 }
  ]
}
```

  - Saklanan `status` ve diğer Admin alanları gösterilmez; durum yalnızca `effectiveStatus`'tur ve hiçbir zaman `DRAFT` değildir. DRAFT kampanya Admin oturumuyla da storefront'ta `404`'tür (C-05).
  - **Fiyatlar:** `unitPrice` ürünün normal fiyatı, `salePrice` kampanya fiyatıdır; iki ayrı string alandır, para birimi ürününkidir. Rezervasyon `salePrice`'ı rezervasyon anında snapshot'lar (C-13); sonradan değişen fiyat mevcut rezervasyonu etkilemez.
  - `maxQuantityPerCustomer` müşteriye gösterilen kampanya kuralıdır (`null` = limit yok).
  - **Teklifler:** Yalnızca müşterinin gördüğü (`ACTIVE`) ürünlerin teklifleri listelenir; pasif veya arşivlenmiş ürünün teklifi yanıtta yoktur (rezerve edilemez, `409 PRODUCT_NOT_IN_CAMPAIGN`). Sıra: ürün adı, sonra `productId`. Ürünleri görünmeyen yayındaki bir kampanya boş `offers` ile döner.
  - **Bitmiş kampanya:** `ENDED` (erken bitirilmiş veya `ends_at` geçmiş) kampanya `200` ve `effectiveStatus = ENDED` ile tekliflerini göstermeye devam eder; böylece TTL'i süren `ACTIVE` rezervasyonu olan müşteri kampanya koşullarını görebilir (`Architecture.md` §6.11). Rezervasyon kuralları değişmedi.
  - Kampanya, teklifler ve ürün bilgileri tek bir salt okunur REPEATABLE READ snapshot'ından okunur. UUID olmayan ID `400 VALIDATION_FAILED`.

### 4.5 Rezervasyon oluşturma (T1)

`POST /reservations` — `CUSTOMER` rolüyle oturum, CSRF ve `Idempotency-Key` gerekir. `ADMIN` oturumu, idempotency claim'i ve herhangi bir yazımdan önce `403 ACCESS_DENIED` alır (proje sahibi kararı, 22.12.2026).

```json
{
  "campaignId": "2e4e47c2-4a96-4a75-b7ed-ec2c6c2f0d4c",
  "items": [ { "productId": "7b84b7a2-8f17-4d93-ae3c-9cf7a1d128d1", "quantity": 1 } ]
}
```

Yanıt: `201 Created` ve `Location: /api/v1/reservations/{reservationId}`.

```json
{
  "reservationId": "b71e77c9-9427-44b9-962f-fc2cded23f11",
  "campaignId": "2e4e47c2-4a96-4a75-b7ed-ec2c6c2f0d4c",
  "status": "ACTIVE",
  "expiresAt": "2026-12-21T18:30:00Z",
  "orderId": null,
  "items": [ { "productId": "7b84b7a2-8f17-4d93-ae3c-9cf7a1d128d1", "quantity": 1,
               "unitPrice": "1199.90", "currency": "TRY" } ]
}
```

**Validation kuralları** (hepsi `400 VALIDATION_FAILED`):

| Girdi | Sonuç |
|---|---|
| `items` eksik veya boş | 400 |
| Bir eleman, geçerli miktar | Validation geçer |
| İki veya daha fazla eleman (farklı ürünler) | 400 (MVP tek ürün) |
| İki veya daha fazla eleman (aynı ürün) | 400 (MVP tek ürün; birleştirme yapılmaz) |
| `quantity` = 0 | 400 |
| `quantity` negatif | 400 |
| `quantity` = 5 (varsayılan üst sınır) | Validation geçer |
| `quantity` = 6 | 400 |
| `quantity` ondalıklı (`1.5`, `1.0`) veya string (`"2"`) | 400 |
| `quantity` null veya eksik | 400 |

Üst sınır `flashforge.reservation.max-quantity` ile değiştirilebilir (varsayılan 5). Bu sınır, müşteri başına kampanya limitinden bağımsızdır.

**İş kuralları:**

- Aynı `Idempotency-Key` ile saklanmış bir yanıt varsa, aşağıdaki kontroller yapılmadan replay edilir.
- Kontroller şu sırayla yapılır ve ilk başarısız olan döner:

| Sıra | Durum | Yanıt |
|---|---|---|
| 1 | Kampanya yok veya `DRAFT` | `404 CAMPAIGN_NOT_FOUND` |
| 2 | Ürün yok | `404 PRODUCT_NOT_FOUND` |
| 3 | Kampanya açık değil (`ENDED`, başlamamış veya süresi geçmiş) | `409 CAMPAIGN_NOT_ACTIVE` |
| 4 | Ürün kampanyada değil veya ürün `ACTIVE` değil | `409 PRODUCT_NOT_IN_CAMPAIGN` |
| 5 | (CAM-003) Müşteri başına limit aşılıyor | `409 CUSTOMER_LIMIT_EXCEEDED` |
| 6 | Kullanılabilir stok yetersiz | `409 INSUFFICIENT_STOCK` |

> **CAM-003 kararı (22.12.2026):** Limit kontrolü stoktan önce gelir, çünkü kota satırı inventory satırından önce kilitlenir (`Architecture.md` §8). Hem limiti hem stoğu aşan istek `CUSTOMER_LIMIT_EXCEEDED` alır.

- **Fiyat:** `unitPrice`, rezervasyon anındaki kampanya `sale_price` değeridir; `currency` ürünün para birimidir. İkisi de rezervasyona snapshot olarak yazılır; sonraki fiyat değişiklikleri mevcut rezervasyonu etkilemez.
- Kampanya ayrı bir stok kotası tutmaz.
- **Müşteri limiti (CAM-003, Phase 3):** Limit tanımlıysa, oturumdaki kullanıcıya göre atomik olarak uygulanır. Aşılırsa → `409 CUSTOMER_LIMIT_EXCEEDED`. Limite müşterinin o kampanyadaki o ürün için `ACTIVE`, `PAYMENT_PENDING` ve `CONFIRMED` rezervasyonları sayılır; süresi dolan veya ödemesi başarısız olan rezervasyonun miktarı geri verilir. Body'deki `customerId` yok sayılır. Limit sonradan düşürülürse mevcut rezervasyonlar etkilenmez, yeni rezervasyonlar reddedilir (varsayım, `DatabaseDesign.md` §3.13).
- Rezervasyon, stok güncellemesi, Outbox kaydı ve idempotency kaydı tek bir transaction'dadır. Bir iş hatası idempotency kaydı bırakmaz.
- `expiresAt = DB saati + TTL` (varsayılan 10 dk).

### 4.6 Rezervasyon durumu

`GET /reservations/{reservationId}`

- Yalnızca rezervasyonun sahibi erişebilir. Kayıt yoksa veya başkasına aitse → `404 RESERVATION_NOT_FOUND`.
- Yanıt, §4.5'teki gövdeyle aynıdır.
- **`orderId`:** Sipariş oluşturulduysa doludur, aksi hâlde `null`'dır. Kullanım: T2 yanıtı kaybolursa istemci bu alandan siparişi bulur.
- **`status`:** `ACTIVE`, `PAYMENT_PENDING`, `CONFIRMED`, `EXPIRED`, `RELEASED` (`Architecture.md` §6.0).
- **Varsayımlar (RES-002, 22.12.2026; belge bu noktaları tanımlamıyordu):**
  - Yanıt `200 OK`'tir. Gövde, `POST` yanıtıyla aynı alanlara ve biçime sahiptir (aynı `ReservationView`); `status` ve diğer alanlar okuma anındaki kayıttan gelir. `POST` replay'i ise saklanan ilk yanıtı döndürür; bu yüzden replay'deki `status` eski kalabilir (ör. `ACTIVE`), güncel durum için `GET` kullanılır.
  - ~~Phase 2'de sipariş olmadığı için `orderId` her zaman `null`'dır.~~ **Güncelleme (ORD-001/ORD-002, 22.12.2026):** `orderId`, rezervasyondan oluşturulan siparişin ID'sidir; sipariş yoksa `null`'dır. Rezervasyon ve sipariş iki ayrı okumadır; salt okunur bir REPEATABLE READ transaction'ı ikisini aynı snapshot'tan okur. Bu yüzden yanıt T2 öncesi ile sonrasını karıştırmaz (siparişi olan `ACTIVE` veya siparişi olmayan `PAYMENT_PENDING` rezervasyon dönmez). `POST` replay'i saklanan ilk yanıtı döndürdüğü için replay'de `orderId` yine `null`'dır.
  - Path'teki ID bir UUID değilse, diğer path parametrelerinde olduğu gibi `400 VALIDATION_FAILED` döner; böyle bir ID hiçbir kaydı gösteremeyeceği için sahiplik bilgisi sızmaz.
  - Rol kısıtı yoktur; yalnızca oturum gerekir. `ADMIN` bir oturum da yalnızca kendi rezervasyonunu görür; başkasınınki `404`'tür (Admin listesi `/admin/reservations`, OPS-001).

### 4.7 Sipariş oluşturma (T2)

`POST /orders` — oturum, CSRF ve `Idempotency-Key` gerekir.

```json
{ "reservationId": "b71e77c9-9427-44b9-962f-fc2cded23f11" }
```

Yanıt: `201 Created` ve `Location: /api/v1/orders/{orderId}`.

```json
{
  "orderId": "c35e9d4e-c87c-4c7a-8dd5-2f9201c87f39",
  "orderNumber": "FF-2026-000001",
  "reservationId": "b71e77c9-9427-44b9-962f-fc2cded23f11",
  "status": "PENDING_PAYMENT",
  "paymentStatus": "PENDING",
  "totalAmount": "1199.90",
  "currency": "TRY"
}
```

**İş kuralları:**

1. Rezervasyon satırı kilitlenir ve sahipliği doğrulanır. Rezervasyon yoksa veya başkasına aitse → `404 RESERVATION_NOT_FOUND`.
2. Kilit alındıktan sonra `status = 'ACTIVE' AND expires_at > clock_timestamp()` koşulu kontrol edilir (ADR-009):
   - Durum `ACTIVE` değilse (zaten siparişe dönüşmüş veya kapanmışsa) → `409 RESERVATION_NOT_ACTIVE`.
   - Süre dolmuşsa → `409 RESERVATION_EXPIRED`.
3. Bir rezervasyon en fazla bir siparişe dönüşür: koşullu geçiş + `orders.reservation_id UNIQUE`.
4. Tutar, rezervasyondaki fiyat snapshot'ından hesaplanır.
5. Ödeme bu istek içinde yapılmaz. `OrderCreated` olayının handler'ı simülatörü asenkron çağırır. İstemci sonucu `GET /orders/{orderId}` ile izler.
6. Kampanya sona ermiş olsa bile, `ACTIVE` rezervasyon TTL boyunca siparişe dönüştürülebilir.

**Varsayımlar (ORD-001, 22.12.2026; belge bu noktaları tanımlamıyordu):**

- **Body doğrulaması:** `reservationId` zorunludur ve UUID olmalıdır; eksik, `null`, UUID olmayan değer veya nesne olmayan body → `400 VALIDATION_FAILED`. RES-001'deki gibi doğrulama idempotency claim'inden önce yapılır; geçersiz istek hiçbir kayda dokunmaz. Body'deki diğer alanlar (`customerId` dahil) yok sayılır.
- **Idempotency:** Kapsam `CREATE_ORDER`'dır; kanonik içerik yalnızca `{"reservationId":"<uuid>"}`'dir. Rezervasyon isteğinde kullanılan bir anahtar, farklı kapsam olduğu için siparişte de kullanılabilir. Replay saklanan ilk yanıtı döndürür; replay'deki `status` ve `paymentStatus` eski kalabilir (`PENDING_PAYMENT` / `PENDING`), güncel durum için `GET /orders/{orderId}` kullanılır.
- **Rol kuralı yoktur;** oturum yeterlidir. Rezervasyon yalnızca `CUSTOMER` rolüyle oluşturulabildiği için `ADMIN` oturumunun kendi rezervasyonu olmaz ve her istek sahiplik kuralıyla `404 RESERVATION_NOT_FOUND` alır.
- **`orderNumber` biçimi:** `FF-<yıl>-<numara>`. Yıl, siparişin oluşturulduğu andaki DB saatinin UTC yılıdır. Numara, tüm yıllar için ortak tek bir sequence'tan (`order_number_seq`, `DatabaseDesign.md` §3.7) gelir; en az 6 haneye sıfırla tamamlanır, 999999'u geçince kesilmez (`FF-2027-1234567`). Numara her yıl başında sıfırlanmaz. Geri alınan bir transaction'ın aldığı numara yeniden kullanılmaz; numaralar ardışık olmayabilir.
- **Tutar:** `totalAmount = unitPrice × quantity` (rezervasyon snapshot'ı); `currency` snapshot'ın para birimidir. Ödeme denemesi (`PENDING`, `attempt_number = 1`) aynı tutar ve para birimiyle oluşturulur.

### 4.8 Sipariş detayı

`GET /orders/{orderId}`

- Yalnızca siparişin sahibi erişebilir; aksi hâlde → `404 ORDER_NOT_FOUND`.
- **Order `status`:** `PENDING_PAYMENT`, `CONFIRMED`, `PAYMENT_FAILED`.
- **`paymentStatus`:** `PENDING`, `UNKNOWN`, `SUCCEEDED`, `FAILED`, `VOIDED`.
  - `UNKNOWN`: Sonuç mutabakatla netleştiriliyor. İstemci "Ödeme doğrulanıyor" mesajı gösterir.
  - `VOIDED`: Ödeme alınmadan iptal edildi. Order `PAYMENT_FAILED` olur. İstemci `FAILED` durumuyla aynı mesajı gösterir: "Ödeme tamamlanamadı, ücret alınmadı."

**Varsayımlar (ORD-002, 22.12.2026; belge yanıt gövdesini tanımlamıyordu):**

- Yanıt `200 OK`'tir. Gövde, §4.7'deki alanların okuma anındaki değerleri ve `items` listesidir:

```json
{
  "orderId": "c35e9d4e-c87c-4c7a-8dd5-2f9201c87f39",
  "orderNumber": "FF-2026-000001",
  "reservationId": "b71e77c9-9427-44b9-962f-fc2cded23f11",
  "status": "PENDING_PAYMENT",
  "paymentStatus": "PENDING",
  "totalAmount": "1199.90",
  "currency": "TRY",
  "items": [ { "productId": "7b84b7a2-8f17-4d93-ae3c-9cf7a1d128d1", "quantity": 1,
               "unitPrice": "1199.90", "lineTotal": "1199.90" } ]
}
```

- `paymentStatus`, siparişin güncel ödeme denemesinin (MVP'de tek deneme) durumudur. Sipariş ve deneme salt okunur bir REPEATABLE READ transaction'ında aynı snapshot'tan okunur; yanıt bir ödeme geçişinin öncesi ile sonrasını karıştırmaz (ör. `CONFIRMED` + `PENDING` dönmez).
- Path'teki ID bir UUID değilse `400 VALIDATION_FAILED` döner. Rol kısıtı yoktur; `ADMIN` oturumu da başkasının siparişi için `404` alır.

### 4.9 Müşterinin sipariş listesi

`GET /orders?page=0&size=20&sort=createdAt,desc&status=CONFIRMED` — oturum gerekir (28.12.2026).

- Yalnızca oturumdaki müşterinin siparişleri döner. Müşteri kimliği her zaman oturumdan alınır; `customerId` dahil bilinmeyen her parametre `400 VALIDATION_FAILED` alır.
- Rol kısıtı yoktur. `ADMIN` oturumunun kendi siparişi olmadığı için boş liste alır; bütün siparişler `GET /admin/orders`'tadır.
- Sayfalama, sıralama ve allowlist kuralları §5.5'teki gibidir. Filtre: `status`. `sort`: `createdAt` (varsayılan, `desc`), `updatedAt`.
- **Satır gövdesi:** `{ orderId, orderNumber, reservationId, status, totalAmount, currency, createdAt, updatedAt }`. `paymentStatus` ve ürünler satırda yoktur; sipariş detayındadır (§4.8).

## 5. Admin endpoint'leri

Tüm Admin endpoint'leri `ADMIN` rolü gerektirir. Durum değiştiren isteklerde CSRF de gerekir. Admin yazma endpoint'leri, authentication ve Admin yetkilendirmesi (SEC-003) tamamlanmadan açılmaz.

| Method | Endpoint | Amaç | Not |
|---|---|---|---|
| `POST` | `/admin/products` | Ürün oluşturma (+ `inventory` satırı) | |
| `PATCH` | `/admin/products/{productId}` | Ürün güncelleme veya pasifleştirme | Fiyat, sona ermemiş bir kampanyanın `salePrice` değerinin altına inerse `400 VALIDATION_FAILED` |
| `POST` | `/admin/campaigns` | Kampanya oluşturma (`DRAFT`) | |
| `GET` | `/admin/campaigns` | Kampanya listesi (her durumda, `DRAFT` dahil) | §5.5 |
| `GET` | `/admin/campaigns/{campaignId}` | Kampanya detayı (her durumda, `DRAFT` dahil) | Bilinmeyen kampanya `404 CAMPAIGN_NOT_FOUND` |
| `PATCH` | `/admin/campaigns/{campaignId}` | Kampanya güncelleme (yalnızca `DRAFT`) | |
| `POST` | `/admin/campaigns/{campaignId}/publish` | `DRAFT → PUBLISHED` | Geçersizse `409 CAMPAIGN_INVALID_TRANSITION` |
| `POST` | `/admin/campaigns/{campaignId}/end` | `PUBLISHED`/`DRAFT → ENDED` (erken bitirme) | Audit log `CAMPAIGN_ENDED` |
| `PUT` | `/admin/campaigns/{campaignId}/products/{productId}` | Kampanya fiyatı ve `maxQuantityPerCustomer` | `salePrice`: `0 < salePrice <= unitPrice`; aksi hâlde veya `maxQuantityPerCustomer` dolu ve özellik kapalıysa `400 VALIDATION_FAILED` |
| `POST` | `/admin/inventory/{productId}/adjustments` | Gerekçeli stok düzeltmesi: `{ "delta", "reason" }` | `Idempotency-Key` zorunlu; `reserved` altına düşerse `409 INVENTORY_ADJUSTMENT_CONFLICT` (§5.5) |
| `GET` | `/admin/inventory` | Stok listesi | §5.5 |
| `GET` | `/admin/reservations` | Rezervasyon listesi ve filtreleri | §5.5 |
| `GET` | `/admin/orders` | Sipariş listesi ve filtreleri | §5.5 |
| `GET` | `/admin/payments` | Ödeme denemeleri; filtreler: `status`, `overdue=true` | Overdue tanımı: `Architecture.md` §6.10; `overdue` OPS-005 ile geldi (§5.5) |
| `POST` | `/admin/payments/{paymentAttemptId}/reconcile` | Mutabakatı hemen tetikler (OPS-005) | Aşağıda |
| `GET` | `/admin/operations/summary` | Operasyon özeti: durum başına kayıt sayıları ve gecikmiş ödemeler | §5.6 |
| `GET` | `/admin/events` | Outbox olay geçmişi | §5.5 |
| `POST` | `/admin/events/{eventId}/replay` | `DEAD_LETTER` olayını yeniden kuyruğa alır | Diğer durumlarda `409 EVENT_NOT_REPLAYABLE`; audit log |

**`POST /admin/payments/{paymentAttemptId}/reconcile`:**

- **Ön koşul:** Attempt `UNKNOWN` olmalı ve lease'i başka bir worker'da olmamalı.
- **Çağrı:** Deadline geçmediyse `query` (`NOT_FOUND` ise aynı `paymentAttemptId` ile `authorize` yeniden gönderilir), geçtiyse `void`. Sonuç, worker ile aynı lease, token ve eşleme kurallarıyla uygulanır (`Architecture.md` §6.6, §6.6.1).
- **Yanıt:** `200 { "paymentAttemptId", "outcome": "SUCCEEDED" | "FAILED" | "VOIDED" | "STILL_UNKNOWN", "nextReconcileAt" }`.
- **Hatalar:** `404 PAYMENT_NOT_FOUND`, `409 PAYMENT_NOT_RECONCILABLE` (durum `UNKNOWN` değil), `409 RECONCILIATION_IN_PROGRESS` (lease başkasında).
- **Audit:** `PAYMENT_RECONCILE_TRIGGERED`.
- **Sınırlar:** Ödemeyi elle `FAILED` yapan veya stoğu elle serbest bırakan bir endpoint **yoktur**.
- Tekrarlanan çağrı güvenlidir; `Idempotency-Key` gerekmez.
- **Uygulama (OPS-005; varsayımlar 23.12.2026, belge bu noktaları tanımlamıyordu):**
  - Gövde yoktur. `paymentAttemptId` UUID değilse `400 VALIDATION_FAILED`; oturum yoksa `401 AUTHENTICATION_REQUIRED`, `ADMIN` değilse `403 ACCESS_DENIED`, CSRF token'ı yoksa `403 CSRF_TOKEN_INVALID`. Hiçbir hata yanıtı kayıt veya audit bırakmaz.
  - `nextReconcileAt`: `SUCCEEDED` / `FAILED` / `VOIDED` için `null` (mutabakat bitti); `STILL_UNKNOWN` için worker'ın kaydı yeniden kontrol edebileceği en erken an (`next_reconcile_at`, lease hâlâ tutuluyorsa lease bitişi). Örnek: `200 { "paymentAttemptId": "…", "outcome": "STILL_UNKNOWN", "nextReconcileAt": "2026-12-23T09:00:30.123Z" }`.
  - Deadline'dan önce kayıt `next_reconcile_at` gelmemiş olsa da hemen kontrol edilir; R1 sonrasında backoff `reconcile_attempts` ile devam eder (manuel kontrol de bir deneme sayılır).
  - İşlem sürerken lease başka bir claim'e geçerse (yalnızca 30 sn'lik lease dolarsa) `409 RECONCILIATION_IN_PROGRESS` döner; kaydı yeni sahibi tamamlar.
  - İstek en fazla iki sağlayıcı çağrısı (`query`, gerekirse `authorize`; her biri ≤ 3 sn) kadar sürer.
  - Audit: `entity_type = PAYMENT_ATTEMPT`, `metadata = { deadlinePassed, reconcileAttempts }` (claim anındaki değerler), claim ile aynı transaction'da.

**Simülatör senaryo kontrolü:**

- `PUT /admin/simulator/default-scenario`, yalnızca `demo` ve `test` profillerinde. `prod` profili etkinse, `demo` ile birlikte verilse bile, endpoint yoktur; profilsiz çalışan uygulamada da yoktur.
- Gövde ve `200` yanıtı aynıdır: `{ "scenario": "SUCCEED" | "FAIL" | "HOLD" }`. `SUCCEED` → ödeme `SUCCEEDED`; `FAIL` → `FAILED`; `HOLD` → simülatör yanıt vermez, ödeme `UNKNOWN` olur ve mutabakata kalır. Eksik veya geçersiz değer `400 VALIDATION_FAILED`.
- `ADMIN` rolü ve CSRF token'ı gerekir (`401` / `403`, diğer Admin endpoint'leri gibi).
- Yalnızca bundan sonraki ödemeleri etkiler; simülatörün tanıdığı bir ödemenin kararı değişmez. Değer bellektedir: yeniden başlatınca `flashforge.payment.simulator.default-scenario` geçerli olur.
- **Uygulama (27.12.2026, TEST-007 ve DOC-004 için):** Tarayıcı testleri ve demo, `FAILED`, `UNKNOWN` ve `VOIDED` sonuçlarını uygulamayı yeniden başlatmadan üretebilsin diye eklendi. Backend testleri `PaymentSimulator.setDefaultScenario` ve attempt bazında `scenario_overrides` kullanmaya devam eder.

### 5.1 Ürün yönetimi gövdeleri (CAT-001)

- **`POST /admin/products`:** `{ "sku", "name", "description"?, "unitPrice", "currency" }`. Yanıt `201`, `Location: /api/v1/products/{id}` ve ürün gövdesi. Ürün `ACTIVE` başlar; `inventory` satırı `on_hand = 0` ile açılır, stok düzeltmeyle eklenir (INV-003).
- **`PATCH /admin/products/{productId}`:** `{ "name"?, "description"?, "unitPrice"?, "status"? }`. Gönderilmeyen alan değişmez; boş `description` açıklamayı kaldırır. `sku` ve `currency` oluşturulduktan sonra değişmez (kampanya fiyatları ürünün para birimini kullanır).
- **Ürün gövdesi:** `{ id, sku, name, description, unitPrice, currency, status }`; `unitPrice` string'dir (`"1299.90"`).
- **Kurallar:** `sku` 1–64, `name` 1–200 karakter (baştaki ve sondaki boşluk atılır); `unitPrice` ≥ 0, en fazla 2 ondalık ve 10 tam basamak; `currency` JDK'nın tanıdığı ISO 4217 kodu. İhlal `400 VALIDATION_FAILED`; aynı SKU `409 PRODUCT_SKU_ALREADY_EXISTS`.

### 5.2 Kampanya yönetimi gövdeleri (CAM-001)

- **`POST /admin/campaigns`:** `{ "name", "startsAt", "endsAt" }`; zamanlar ISO-8601 (`2026-12-24T09:00:00Z`). Yanıt `201`, `Location: /api/v1/admin/campaigns/{id}` ve kampanya gövdesi. Kampanya `DRAFT` başlar.
- **`GET /admin/campaigns/{campaignId}`:** `200` ve kampanya gövdesi; durumdan bağımsız (`DRAFT` dahil; storefront taslağı hiç göstermez, C-05). Kilit almaz; `effectiveStatus` DB saatinden. Bilinmeyen kampanya `404 CAMPAIGN_NOT_FOUND`. `POST /admin/campaigns` yanıtındaki `Location` bu adresi gösterir (26.12.2026'ya kadar bu GET yoktu ve `Location` karşılıksızdı).
- **`PATCH /admin/campaigns/{campaignId}`:** `{ "name"?, "startsAt"?, "endsAt"? }`; gönderilmeyen alan değişmez. Yalnızca `DRAFT`; aksi hâlde `409 CAMPAIGN_INVALID_TRANSITION`.
- **`POST .../publish` ve `POST .../end`:** gövde yok. Yayın en az bir kampanya ürünü ister. Bitirme `CAMPAIGN_ENDED` audit kaydını aynı transaction'da yazar. Geçersiz geçiş `409 CAMPAIGN_INVALID_TRANSITION`; bilinmeyen kampanya `404 CAMPAIGN_NOT_FOUND`.
- **Kampanya gövdesi:** `{ id, name, startsAt, endsAt, status, effectiveStatus }`; `effectiveStatus` DB saatinden hesaplanır (`DRAFT`, `SCHEDULED`, `ACTIVE`, `ENDED`).
- **Kurallar:** `name` 1–200 karakter (baştaki ve sondaki boşluk atılır); `endsAt > startsAt`. İhlal veya okunamayan tarih `400 VALIDATION_FAILED`.

### 5.3 Kampanya ürünü gövdeleri (CAM-002)

- **`PUT /admin/campaigns/{campaignId}/products/{productId}`:** `{ "salePrice", "maxQuantityPerCustomer"? }`. Ürünü kampanyaya ekler veya fiyatını ve limitini değiştirir; yanıt her iki durumda `200` ve kampanya ürünü gövdesi.
- **Kampanya ürünü gövdesi:** `{ campaignId, productId, salePrice, maxQuantityPerCustomer }`; `salePrice` string'dir (`"899.90"`), `maxQuantityPerCustomer` `null` ise limit yoktur.
- **Kurallar:** `0 < salePrice <= unitPrice`, en fazla 2 ondalık ve 10 tam basamak; fiyat ürünün para birimindedir. `flashforge.campaign.customer-limit.enabled = false` iken dolu `maxQuantityPerCustomer` reddedilir; açıkken `> 0` olmalıdır. İhlal `400 VALIDATION_FAILED`. CAM-003 ile (22.12.2026) özellik varsayılan olarak açıktır; limit yayındaki kampanyada da değiştirilebilir veya kaldırılabilir.
- Kampanya bitmişse (`ENDED` veya `endsAt` geçmiş) `409 CAMPAIGN_INVALID_TRANSITION`; kampanya yoksa `404 CAMPAIGN_NOT_FOUND`, ürün yoksa `404 PRODUCT_NOT_FOUND`.

### 5.4 Olay replay'i (OUT-005)

Varsayımlar 22.12.2026; belge yanıt gövdesini tanımlamıyordu.

- **`POST /admin/events/{eventId}/replay`:** Gövde yok, `Idempotency-Key` yok. Yalnızca `DEAD_LETTER` olay replay edilir; ikinci replay `409` alır, olayı iki kez kuyruğa koymaz.
- **Yanıt:** `200 { "eventId", "eventType", "status": "PENDING", "attemptCount": 0, "nextAttemptAt" }`. `nextAttemptAt` DB saatine göre "hemen"dir; dispatcher olayı bir sonraki turunda alır.
- **Etkisi:** `status = PENDING`, `attempt_count = 0`, `last_error = NULL` (varsayım: önceki hata audit kaydında saklanır). Audit `OUTBOX_EVENT_REPLAYED`, `entity_type = OUTBOX_EVENT`, `metadata = { eventType, previousAttemptCount, previousLastError }`; replay ile aynı transaction'da yazılır.
- **Hatalar:** Olay yoksa `404 EVENT_NOT_FOUND`, `DEAD_LETTER` değilse `409 EVENT_NOT_REPLAYABLE`, `eventId` UUID değilse `400 VALIDATION_FAILED`; oturum yoksa `401`, `ADMIN` değilse `403 ACCESS_DENIED`, CSRF token'ı yoksa `403 CSRF_TOKEN_INVALID`.
- ~~`GET /admin/events` (olay geçmişi) OPS-001 kapsamındadır ve henüz uygulanmadı.~~ **Güncelleme (OPS-001, 23.12.2026):** Uygulandı; §5.5.

### 5.5 Admin listeleri ve stok düzeltme (INV-001, INV-003, OPS-001)

Varsayımlar 23.12.2026; belge yanıt gövdelerini, filtre adlarını, sıralama alanlarını ve düzeltme gövdesinin sınırlarını tanımlamıyordu.

**Ortak liste kuralları (§6'nın uygulaması):**

- Yanıt `200 { items, page, size, totalElements, totalPages }`. `page` 0 tabanlıdır (varsayılan 0); `size` 1–100'dür (varsayılan 20). Son sayfadan sonraki bir sayfa boş `items` ile `200` döner.
- `sort=alan` veya `sort=alan,asc|desc`; yön büyük/küçük harf duyarsızdır, verilmezse `asc`'dir. Tek sıralama alanı vardır. Eşitlikte birincil anahtar artan sırada kullanılır; veri değişmediği sürece sayfalar çakışmaz veya satır atlamaz.
- **Query parametreleri allowlist'tir:** Bilinmeyen parametre adı, listede olmayan sıralama alanı, boş değer, aynı parametrenin iki kez verilmesi ve tipine uymayan değer (UUID olmayan ID, ISO-8601 olmayan zaman, tanımsız durum) `400 VALIDATION_FAILED` alır. Böylece istemcinin uygulandığını sandığı bir filtre sessizce yok sayılmaz. Hata mesajı izin verilen değerleri listeler; istemcinin gönderdiği değeri geri yansıtmaz.
- Durum değerleri büyük/küçük harf duyarlıdır (`status=CONFIRMED`; `confirmed` → `400`).
- Zaman aralığı `createdFrom` (dahil) ile `createdTo` (hariç) arasıdır. Değer ISO-8601 anıdır (`2026-12-23T09:00:00Z`); ofsette `+` URL'de `%2B` olarak kodlanır. `createdFrom > createdTo` → `400`.
- SQL yalnızca koddaki sabit parçalardan kurulur; değerler bind edilir, sıralama alanı koddaki bir eşlemeyle kolona çevrilir.
- Sayfa ile toplam (stok listesinde ürün etiketleri de) salt okunur bir REPEATABLE READ transaction'ında aynı snapshot'tan okunur (ADR-011 Ek); sorgu kilit beklemez.
- Para alanları string'dir. Duruma göre anlamı olmayan alanlar `null` döner. Lease kolonları (`locked_by`, `locked_at`, `locked_until`) gösterilmez.

| Endpoint | Filtreler | `sort` alanları (varsayılan) | Satır gövdesi |
|---|---|---|---|
| `GET /admin/campaigns` (28.12.2026) | `effectiveStatus` (`DRAFT`, `SCHEDULED`, `ACTIVE`, `ENDED`) | `createdAt` (varsayılan, `desc`), `updatedAt`, `startsAt`, `endsAt`, `name` | `{ id, name, startsAt, endsAt, status, effectiveStatus, createdAt, updatedAt }` |
| `GET /admin/inventory` | `productId` | `updatedAt` (varsayılan, `desc`), `onHand`, `reserved`, `available` | `{ productId, sku, name, productStatus, onHand, reserved, available, updatedAt }`; `available = onHand - reserved` (INV-001) |
| `GET /admin/reservations` | `status`, `customerId`, `campaignId`, `productId`, `createdFrom`, `createdTo` | `createdAt` (varsayılan, `desc`), `updatedAt`, `expiresAt` | `{ reservationId, customerId, campaignId, status, expiresAt, productId, quantity, unitPrice, currency, createdAt, updatedAt }` |
| `GET /admin/orders` | `status`, `customerId`, `reservationId`, `createdFrom`, `createdTo` | `createdAt` (varsayılan, `desc`), `updatedAt` | `{ orderId, orderNumber, reservationId, customerId, status, totalAmount, currency, createdAt, updatedAt }` |
| `GET /admin/payments` | `status`, `orderId`, `createdFrom`, `createdTo`, `overdue` (yalnızca `true`; OPS-005) | `createdAt` (varsayılan, `desc`), `updatedAt` | `{ paymentAttemptId, orderId, attemptNumber, provider, status, amount, currency, failureCode, authorizationStartedAt, authorizeRequestCount, reconcileAttempts, nextReconcileAt, reconcileDeadlineAt, lastReconcileError, createdAt, updatedAt }` |
| `GET /admin/events` | `status`, `eventType` (katalog adı, ör. `InventoryAdjusted`), `aggregateType`, `aggregateId`, `createdFrom`, `createdTo` | `createdAt` (varsayılan, `desc`), `updatedAt`, `nextAttemptAt` | `{ eventId, aggregateType, aggregateId, eventType, schemaVersion, payload, status, attemptCount, nextAttemptAt, processedAt, lastError, correlationId, createdAt, updatedAt }` |

- Rezervasyon satırı MVP'deki tek kalemi içerir. Satırda `orderId` yoktur; sipariş `GET /admin/orders?reservationId=` ile bulunur. Sipariş satırında `paymentStatus` yoktur; ödeme durumu `GET /admin/payments?orderId=` ile okunur. Böylece liste satır başına ikinci bir sorgu (N+1) çalıştırmaz.
- Kampanya listesinde filtre, kaydedilen `status` değil `effectiveStatus`'tur: zamanı gelmemiş, süren ve süresi dolmuş kampanyaların üçü de `PUBLISHED` olarak saklanır. Filtre ve satırdaki değer aynı DB saati anıyla hesaplanır.
- Stok listesi ürün adına göre sıralanamaz ve filtrelenemez: `products` tablosu catalog modülüne aittir, ad ve SKU sayfa okunduktan sonra eklenir.
- ~~**`overdue=true` (OPS-005):** Henüz uygulanmadı. OPS-005 tamamlanana kadar `overdue` bilinmeyen parametre olarak `400` alır; filtresiz liste dönmez. `POST /admin/payments/{id}/reconcile` de OPS-005'tedir.~~ **Güncelleme (OPS-005, 23.12.2026):** `overdue=true` yalnızca `status = UNKNOWN` olup mutabakat deadline'ı geçmiş denemeleri döndürür (`Architecture.md` §6.10); karşılaştırma, listenin snapshot'ının başında okunan tek bir DB saati anıyla yapılır, deadline'ı tam o ana eşit olan kayıt overdue değildir. Diğer filtrelerle birleşir (`status=UNKNOWN&overdue=true` §6.10'daki overdue listesidir; `status=SUCCEEDED&overdue=true` boş döner). Tek değer `true`'dur: "overdue olmayanlar" listesi yoktur, bu yüzden `overdue=false`, `TRUE`, `1` veya tekrar `400 VALIDATION_FAILED` alır (sessizce "filtre yok" anlamına gelmez).
- Olay payload'ı saklandığı gibi döner; §6.9'daki kurallar gereği kişisel veri, secret veya ödeme bilgisi içermez.

**`POST /admin/inventory/{productId}/adjustments` (INV-003):**

- **Gövde:** `{ "delta", "reason" }`.
  - `delta`: JSON integer, `0` olamaz, 32 bit aralığındadır (−2147483648 … 2147483647). Ondalıklı (`1.5`, `1.0`), string (`"2"`) veya boolean değer `400`'dür. Negatif değer stok düşer.
  - `reason`: zorunludur; baştaki ve sondaki boşluk atılır; 1–500 karakterdir.
  - Diğer alanlar yok sayılır (ör. `actorUserId`); aktör oturumdaki Admin'dir.
- **Sıra:** `Idempotency-Key` header'ı (`IDEMPOTENCY_KEY_MISSING` / `IDEMPOTENCY_KEY_INVALID`) → gövde doğrulaması (`VALIDATION_FAILED`) → idempotency claim → koşullu UPDATE (`DatabaseDesign.md` §3.4). Geçersiz istek hiçbir kayda dokunmaz.
- **Yanıt:** `200 OK` (yeni bir kaynak oluşmadığı için `201` ve `Location` yoktur): `{ productId, delta, reason, onHand, reserved, available, updatedAt }`; stok alanları düzeltmeden hemen sonraki değerlerdir. Replay saklanan ilk yanıtı `Idempotent-Replayed: true` ile döndürür; replay'deki stok alanları güncel değil, düzeltme anındaki değerlerdir. Güncel stok için `GET /admin/inventory?productId=` kullanılır.
- **Idempotency:** Kapsam `ADJUST_INVENTORY`, principal Admin'dir. Kanonik içerik `{"productId","delta","reason"}`'dir (`reason` boşlukları atılmış hâliyle). Aynı anahtarla farklı ürün, `delta` veya `reason` → `409 IDEMPOTENCY_KEY_REUSED`. Farklı Admin'lerin anahtarları birbirini etkilemez.
- **Hatalar:** Ürün yok → `404 PRODUCT_NOT_FOUND`; `on_hand + delta < reserved` → `409 INVENTORY_ADJUSTMENT_CONFLICT` (`reserved ≥ 0` olduğu için `on_hand` sıfırın altına da inemez); `productId` UUID değil → `400 VALIDATION_FAILED`; oturum yok → `401`; `ADMIN` değil → `403 ACCESS_DENIED`; CSRF token'ı yok → `403 CSRF_TOKEN_INVALID`. Hiçbir hata yan etki bırakmaz: stok, audit, olay ve idempotency kaydı yazılmaz; aynı anahtar sonra tekrar kullanılabilir.
- **Tek transaction:** idempotency claim → koşullu inventory UPDATE → `InventoryAdjusted` olayı (`Architecture.md` §6.9 payload'ı) → audit `INVENTORY_ADJUSTED` (`entity_type = INVENTORY`, `entity_id = productId`, `reason`, `metadata = { delta, previousOnHand, onHand, reserved }`) → idempotency yanıtı.
- Pasif veya arşivlenmiş ürünün stoğu da düzeltilebilir (belge bu konuda kısıt koymuyordu).

### 5.6 Operasyon özeti

`GET /admin/operations/summary` — `ADMIN` (28.12.2026). Parametresi yoktur.

```json
{
  "generatedAt": "2026-12-28T19:30:00.123456Z",
  "overduePayments": 1,
  "products": { "ACTIVE": 12, "INACTIVE": 1, "ARCHIVED": 0 },
  "campaigns": { "DRAFT": 2, "SCHEDULED": 1, "ACTIVE": 3, "ENDED": 4 },
  "reservations": { "ACTIVE": 5, "PAYMENT_PENDING": 1, "CONFIRMED": 40, "EXPIRED": 7, "RELEASED": 2 },
  "orders": { "PENDING_PAYMENT": 1, "CONFIRMED": 40, "PAYMENT_FAILED": 2 },
  "payments": { "PENDING": 0, "UNKNOWN": 1, "SUCCEEDED": 40, "FAILED": 1, "VOIDED": 1 },
  "events": { "PENDING": 0, "PROCESSING": 0, "PROCESSED": 130, "RETRY_SCHEDULED": 0, "DEAD_LETTER": 0 }
}
```

- Her durum her zaman yanıttadır; kaydı olmayan durum `0`'dır. Kampanyalar `effectiveStatus`'a göre sayılır.
- `overduePayments`, `/admin/payments?overdue=true` ile aynı tanımı kullanır (`Architecture.md` §6.10); bu ödemeler `payments.UNKNOWN` içinde de sayılır.
- Bütün sayılar tek bir salt okunur REPEATABLE READ snapshot'ından ve tek bir DB saati anıyla (`generatedAt`) okunur; bu yüzden birbirleriyle tutarlıdır. Sorgu kilit beklemez.

## 6. Pagination ve filtreleme

- **MVP:** Offset sayfalama. `page` 0 tabanlıdır; `size` varsayılan 20, en fazla 100. Yanıt alanları: `items`, `page`, `size`, `totalElements`, `totalPages`.
- **Keyset pagination**, Admin listeleri ölçüldükten sonra gerekirse eklenir (DEFERRED).
- **Filtreler ve sıralama:** Allowlist dışındaki sort alanları reddedilir (`400 VALIDATION_FAILED`). Admin filtreleri tarih aralığı, durum ve ilgili entity ID'leriyle sınırlıdır.
- **Uygulama (OPS-001, 23.12.2026):** Bilinmeyen query parametreleri de `400` alır; ayrıntılar ve endpoint başına filtre/sıralama listeleri §5.5'tedir.

## 7. Hata sözleşmesi

Problem Details (RFC 9457) biçimi kullanılır. Gövdede `code` ve `correlationId` alanları bulunur.

```json
{
  "type": "https://flashforge.local/problems/insufficient-stock",
  "title": "Insufficient stock",
  "status": 409,
  "detail": "Requested quantity is not available.",
  "instance": "/api/v1/reservations",
  "code": "INSUFFICIENT_STOCK",
  "correlationId": "3bfc3b8d-6eae-4d36-9d63-8ab8c4db91a1"
}
```

**Hata kataloğu** (tek yetkili liste):

| `code` | HTTP | Endpoint | Anlamı |
|---|---|---|---|
| `VALIDATION_FAILED` | 400 | Tümü | Payload veya parametre geçersiz |
| `IDEMPOTENCY_KEY_MISSING` | 400 | Idempotent endpoint'ler | `Idempotency-Key` header'ı yok |
| `IDEMPOTENCY_KEY_INVALID` | 400 | Idempotent endpoint'ler | Anahtar formatı veya uzunluğu geçersiz |
| `AUTHENTICATION_REQUIRED` | 401 | Korumalı endpoint'ler | Oturum yok veya süresi dolmuş |
| `INVALID_CREDENTIALS` | 401 | `POST /auth/login` | Hatalı e-posta veya parola |
| `ACCESS_DENIED` | 403 | `/admin/*`, `POST /reservations` | Rol yetersiz (rezervasyon yalnızca `CUSTOMER`) |
| `CSRF_TOKEN_INVALID` | 403 | Durum değiştiren istekler | CSRF token'ı eksik veya geçersiz |
| `RESOURCE_NOT_FOUND` | 404 | Tümü | İstenen yol yok |
| `PRODUCT_NOT_FOUND` | 404 | Ürün endpoint'leri, `POST /reservations` | Ürün yok |
| `CAMPAIGN_NOT_FOUND` | 404 | Kampanya endpoint'leri, `POST /reservations` | Kampanya yok; storefront için `DRAFT` de yok sayılır |
| `RESERVATION_NOT_FOUND` | 404 | `GET /reservations/{id}`, `POST /orders` | Kayıt yok veya kullanıcının değil |
| `ORDER_NOT_FOUND` | 404 | `GET /orders/{id}` | Kayıt yok veya kullanıcının değil |
| `PAYMENT_NOT_FOUND` | 404 | Admin payments | |
| `EVENT_NOT_FOUND` | 404 | Admin events | |
| `METHOD_NOT_ALLOWED` | 405 | Tümü | Yol bu HTTP metodunu desteklemiyor |
| `NOT_ACCEPTABLE` | 406 | Tümü | İstenen yanıt biçimi üretilemiyor |
| `PRODUCT_SKU_ALREADY_EXISTS` | 409 | `POST /admin/products` | Aynı SKU'ya sahip bir ürün var |
| `INSUFFICIENT_STOCK` | 409 | `POST /reservations` | Kullanılabilir stok yetersiz |
| `CUSTOMER_LIMIT_EXCEEDED` | 409 | `POST /reservations` | Müşteri başına limit aşıldı (CAM-003) |
| `CAMPAIGN_NOT_ACTIVE` | 409 | `POST /reservations` | Kampanya rezervasyona açık değil |
| `PRODUCT_NOT_IN_CAMPAIGN` | 409 | `POST /reservations` | Ürün kampanyada satışta değil (kampanyada değil veya `ACTIVE` değil) |
| `RESERVATION_EXPIRED` | 409 | `POST /orders` | Rezervasyonun süresi doldu |
| `RESERVATION_NOT_ACTIVE` | 409 | `POST /orders` | Rezervasyon `ACTIVE` değil |
| `IDEMPOTENCY_KEY_REUSED` | 409 | Idempotent endpoint'ler | Aynı anahtar farklı içerikle kullanıldı |
| `INVENTORY_ADJUSTMENT_CONFLICT` | 409 | Stok düzeltme | Düzeltme, `on_hand` değerini `reserved` altına düşürür |
| `CAMPAIGN_INVALID_TRANSITION` | 409 | Kampanya publish/end/güncelleme, kampanya ürünü yazımı | Kampanyanın durumu işleme izin vermiyor (geçersiz geçiş, `DRAFT` olmayan kampanyayı düzenleme, bitmiş kampanyaya ürün yazma) |
| `PAYMENT_NOT_RECONCILABLE` | 409 | Manuel mutabakat | Attempt `UNKNOWN` değil |
| `RECONCILIATION_IN_PROGRESS` | 409 | Manuel mutabakat | Attempt şu anda bir worker'da |
| `EVENT_NOT_REPLAYABLE` | 409 | Olay replay | Olay `DEAD_LETTER` değil |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | Body alan endpoint'ler | `Content-Type` desteklenmiyor |
| `SERVICE_BUSY` | 503 | Tümü | Bağlantı havuzu dolu veya veritabanına bağlanılamıyor (servlet filter'ındaki oturum okuması dahil, TEST-009), istek sırasında bağlantı koptu (`08xxx`, `57P01` – `57P03`; ADR-011 §5 Ek 26.12.2026), kilit/statement zaman aşımı veya geçici DB hatası retry'dan sonra da sürüyor; `Retry-After: 1` ile döner |
| `INTERNAL_ERROR` | 500 | Tümü | Beklenmeyen hata; detay loglanır, yanıtta gösterilmez |

**Kodlar hakkında:**

- `422` kullanılmaz: biçim hataları `400`, durum veya iş kuralı çakışmaları `409` döner.
- `429` (rate limit) MVP kapsamı dışındadır.
- **`503 SERVICE_BUSY` sonrası istemci davranışı:** Aynı `Idempotency-Key` ile tekrar denemek güvenlidir, çünkü başarısız transaction hiçbir kayıt bırakmaz. Bağlantı `COMMIT` sırasında koptuysa transaction commit edilmiş olabilir; bu durumda aynı anahtar saklanan yanıtı replay eder, ikinci etki oluşmaz. Idempotency anahtarı olmayan Admin yazmalarında istemci tekrar denemeden önce kaynağın durumunu okumalıdır.

## 8. Güvenlik ve istemci davranışı

- Admin endpoint'leri `ADMIN` rolü gerektirir. Storefront sorgularında sahiplik kontrolü yapılır ve yetkisiz erişimde `404` döner.
- Frontend ile API aynı origin'den sunulur; CORS kapalıdır (ADR-012).
- Frontend hiçbir gizli anahtar taşımaz. Oturum cookie'si JavaScript tarafından okunamaz.
- **Actuator (OPS-002, 23.12.2026):** `/api/v1` dışındadır ve bu belgenin hata kataloğundaki biçimi kullanır. `GET /actuator/health` herkese açıktır, yalnızca `{"status":"UP"}` döner (bileşen ve detay yok). `GET /actuator/metrics` ve `GET /actuator/metrics/{name}` (Spring Boot'un JSON biçimi) yalnızca `ADMIN` oturumuyla okunur; anonim `401 AUTHENTICATION_REQUIRED`, `CUSTOMER` `403 ACCESS_DENIED`. Başka actuator endpoint'i açık değildir (Admin'e `404`, anonim istemciye `401`). Zorunlu metrik listesi `Architecture.md` §13'tedir.
- Correlation ID, loglar ve trace'lerle ilişkilendirilir.

## 9. OpenAPI

- Spring Boot API sözleşmesi OpenAPI 3 biçiminde yayımlanır.
- DTO'lar, validation kuralları, hata yanıtları ve auth gereksinimleri şemada gösterilir.
- OpenAPI dokümanı ile bu belge birlikte güncel tutulur. Mümkün olduğunda CI'da drift kontrolü yapılır.
- **Uygulama (BE-004, 24.12.2026):**
  - Doküman springdoc-openapi (`ProjectTechnology.md` §3) ile gerçek controller ve DTO'lardan üretilir; elle yazılmış ikinci bir şema dosyası yoktur. Adresler: `GET /v3/api-docs` (JSON, OpenAPI 3.1), `/v3/api-docs.yaml`, Swagger UI `/swagger-ui.html`. Yalnızca `/api/**` belgelenir (actuator ve hata sayfası sözleşme dışıdır).
  - **Güvenlik sınırı:** `application.yaml`'da kapalıdır; production'da yoktur (`404`). Yalnızca `api-docs` profili (yerel çalışma, ör. `SPRING_PROFILES_ACTIVE=demo,api-docs`) ve `test` profili açar. `api-docs` profili açıkken doküman ve Swagger UI oturumsuz okunabilir; bu yüzden profil yalnızca yerelde kullanılır. `prod` profiliyle birlikte etkinleşirse uygulama başlamaz (profil sırasından bağımsız). Actuator kuralları değişmedi.
  - **Belgelenenler:** `session` (cookie `SESSION`) ve `csrf` (header `X-XSRF-TOKEN`) security scheme'leri; her operasyonun erişim kuralı `x-access` (`PUBLIC`, `AUTHENTICATED`, `CUSTOMER`, `ADMIN`) ve `security` alanında. Kural ikinci kez yazılmaz, gerçek Spring Security zincirine anonim, `CUSTOMER` ve `ADMIN` için sorulur. Durum değiştiren her metotta CSRF; `POST /reservations`, `POST /orders` ve `POST /admin/inventory/{productId}/adjustments`'ta zorunlu `Idempotency-Key` (desen `^[A-Za-z0-9_-]{1,255}$`) ve `Idempotent-Replayed` yanıt header'ı; `201` dönen dört oluşturmada `Location`; bütün tutarlar `string` (`format: decimal`); hatalar ortak `Problem` şemasıyla (`code` §7 kataloğunun tamamı), her yanıtta olası kodlar açıklamada ve `x-error-codes`'ta; istek gövdelerinin doğrulama kuralları (zorunlu alanlar, uzunluk, desen, alt sınır); liste endpoint'lerinde `page`, `size` (≤ 100), `sort` (izinli değerler kodun `ListDefinition`'ından) ve filtreler.
  - **Drift kontrolü:** `OpenApiDocumentIT` CI'da (`./mvnw verify`) dokümanı çeker; Spring MVC'nin sunduğu her `/api` endpoint'inin belgede olduğunu (iki yönlü), erişim kurallarını, header'ları, şemaları ve liste parametrelerini doğrular.
  - Bu belge (ApiSpecification) yazılı sözleşme olarak kalır; iş kuralı açıklamaları ve varsayımlar burada tutulur.
- **Kodla karşılaştırma (DOC-002, 28.12.2026):** Uygulama geçici bir yığında `demo,api-docs` profilleriyle çalıştırıldı; `/v3/api-docs` çıktısındaki 29 operasyonun yolu, erişim kuralı, parametreleri, gövdeleri ve hata kodları bu belgeyle karşılaştırıldı.
  - Belgede olup kodda olmayan tek endpoint `GET /admin/operations/summary` idi (aynı gün eklendi, aşağıda). Kodda olup belgede olmayan endpoint veya hata kodu yoktur.
  - OpenAPI, mutabakat yanıtının `outcome` alanında istemciye hiç dönmeyen iki iç değeri (`LEASE_LOST`, `NOT_RECORDED`) gösteriyordu. Şema düzeltildi ve `OpenApiDocumentIT`'e testi eklendi; API'nin davranışı değişmedi.
  - **Ek (28.12.2026, MVP düzeltme turu):** `GET /orders` (§4.9), `GET /admin/campaigns` (§5.5) ve `GET /admin/operations/summary` (§5.6) eklendi; toplam 32 operasyon. `OpenApiDocumentIT` üçünün de belgede olduğunu, erişim kurallarını ve liste parametrelerini doğrular.

## 10. API kararları

| Konu | Öneri | Durum |
|---|---|---|
| `POST /reservations`, `POST /orders` yanıt kodu | `201 Created` + `Location` | ACCEPTED (21.12.2026) |
| Kimlik doğrulama | Session cookie + CSRF (ADR-012) | ACCEPTED |
| Idempotency kapsamı ve saklama süresi | `(scope, principal, key)`, 24 saat (ADR-007) | ACCEPTED |
| Rezervasyon kapsamı | Tek ürün, `1 ≤ quantity ≤ 5` | ACCEPTED (21.12.2026) |
| Para formatı | JSON string | ACCEPTED (21.12.2026) |
| Pagination | Offset (`size` ≤ 100); keyset ileride | PROPOSED |
| Simülatör senaryo kontrolü | Yalnızca test/demo profilinde Admin endpoint'i + `scenario_overrides` | ACCEPTED (27.12.2026, proje sahibinin genel onayıyla) |
| Admin event replay | Yalnızca `DEAD_LETTER`; audit log; ek onay adımı yok | PROPOSED |
| Rate limit (login dahil) | MVP dışı | DEFERRED |
