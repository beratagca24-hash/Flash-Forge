import { describeWriteError } from '../../../shared/api/errorMessage';
import { ApiError, isOutcomeUnknown } from '../../../shared/api/errors';

/** Refusals that say something about the campaign, not about this customer or the quantity. */
const UNAVAILABLE: Partial<Record<string, string>> = {
  CAMPAIGN_NOT_ACTIVE: 'Kampanya şu anda rezervasyona açık değil. Aktif kampanyalara göz atabilirsiniz.',
  CAMPAIGN_NOT_FOUND: 'Bu kampanya artık yok. Aktif kampanyalara göz atabilirsiniz.',
  PRODUCT_NOT_IN_CAMPAIGN:
    'Bu ürün artık kampanyada satılmıyor. Kampanyanın diğer ürünlerine göz atabilirsiniz.',
  PRODUCT_NOT_FOUND: 'Bu ürün artık yok. Kampanyanın diğer ürünlerine göz atabilirsiniz.',
};

/** After the cause, when nobody knows whether the reservation was made. */
export const REPEAT_IS_SAFE =
  'Yeniden denemek güvenlidir; ikinci bir rezervasyon oluşmaz.';

const codeOf = (error: Error) => (error instanceof ApiError ? (error.code ?? '') : '');

/** Undefined when the offer itself is still there. */
export function describeUnavailable(error: Error): string | undefined {
  return UNAVAILABLE[codeOf(error)];
}

/** In the card of the offer, so as short as possible. */
export function describeReservationError(error: Error, quantity: number): string {
  return describeWriteError(error, {
    codes: {
      CUSTOMER_LIMIT_EXCEEDED:
        quantity > 1
          ? 'Bu adetle müşteri sınırı aşılıyor. Açık rezervasyonlarınız ve siparişleriniz de sayılır.'
          : 'Müşteri sınırına ulaştınız. Açık rezervasyonlarınız ve siparişleriniz de sayılır.',
      INSUFFICIENT_STOCK:
        quantity > 1
          ? `Stokta ${quantity} adet yok. Daha az adetle yeniden deneyin.`
          : 'Ürün şu anda tükendi. Biraz sonra yeniden bakabilirsiniz.',
      ACCESS_DENIED: 'Rezervasyonu yalnızca müşteri hesapları yapabilir. Müşteri hesabıyla giriş yapın.',
      VALIDATION_FAILED: 'İstek kabul edilmedi. Adedi kontrol edip yeniden deneyin.',
    },
    unknownOutcome: REPEAT_IS_SAFE,
  });
}

export function describeOrderError(error: Error): string {
  return describeWriteError(error, {
    codes: {
      RESERVATION_EXPIRED: 'Rezervasyonun süresi doldu, sipariş oluşturulmadı. Kampanyadan yeniden rezervasyon yapabilirsiniz.',
      RESERVATION_NOT_ACTIVE: 'Bu rezervasyon artık onaylanamaz. Güncel durumu bu sayfada görünür.',
      RESERVATION_NOT_FOUND: 'Rezervasyon bulunamadı. Rezervasyonu yapan hesapla giriş yaptığınızdan emin olun.',
      VALIDATION_FAILED: 'İstek kabul edilmedi. Sayfayı yenileyip yeniden deneyin.',
    },
    unknownOutcome:
      'Siparişin oluşup oluşmadığı bilinmiyor. Yeniden denemek güvenlidir: yalnızca bir sipariş oluşur.',
  });
}

/** Whether the codes for the support help: not where the message explains the cause. */
export function isUnexpected(error: Error): boolean {
  const code = codeOf(error);
  return isOutcomeUnknown(error)
    ? error instanceof ApiError && code !== 'SERVICE_BUSY'
    : code === 'IDEMPOTENCY_KEY_REUSED' || code === 'IDEMPOTENCY_KEY_MISSING' || code === 'IDEMPOTENCY_KEY_INVALID' || code === '';
}
