import type { Choice } from './adminList';

export type Tone = 'success' | 'warning' | 'danger' | 'info' | 'neutral';
export type StatusSign = 'check' | 'clock' | 'cross' | 'alert' | 'ban' | 'pencil' | 'refresh' | 'box';

/** How a status looks everywhere. The text carries the meaning, colour and sign support it. */
export interface StatusLook {
  label: string;
  tone: Tone;
  sign: StatusSign;
}

export const RESERVATION_STATUSES = {
  ACTIVE: { label: 'Aktif', tone: 'info', sign: 'clock' },
  PAYMENT_PENDING: { label: 'Ödeme bekliyor', tone: 'info', sign: 'refresh' },
  CONFIRMED: { label: 'Onaylandı', tone: 'success', sign: 'check' },
  EXPIRED: { label: 'Süresi doldu', tone: 'neutral', sign: 'clock' },
  RELEASED: { label: 'Serbest bırakıldı', tone: 'neutral', sign: 'ban' },
} satisfies Record<string, StatusLook>;
export type ReservationStatus = keyof typeof RESERVATION_STATUSES;

export const ORDER_STATUSES = {
  PENDING_PAYMENT: { label: 'Ödeme bekliyor', tone: 'info', sign: 'refresh' },
  CONFIRMED: { label: 'Onaylandı', tone: 'success', sign: 'check' },
  PAYMENT_FAILED: { label: 'Ödeme başarısız', tone: 'danger', sign: 'cross' },
} satisfies Record<string, StatusLook>;
export type OrderStatus = keyof typeof ORDER_STATUSES;

export const PAYMENT_STATUSES = {
  PENDING: { label: 'İşleniyor', tone: 'info', sign: 'refresh' },
  UNKNOWN: { label: 'Sonuç belirsiz', tone: 'warning', sign: 'alert' },
  SUCCEEDED: { label: 'Başarılı', tone: 'success', sign: 'check' },
  FAILED: { label: 'Başarısız', tone: 'danger', sign: 'cross' },
  VOIDED: { label: 'İptal edildi', tone: 'neutral', sign: 'ban' },
} satisfies Record<string, StatusLook>;
export type PaymentStatus = keyof typeof PAYMENT_STATUSES;

/** An UNKNOWN payment whose deadline for the reconciliation has passed (Architecture.md §6.10). */
export const OVERDUE: StatusLook = { label: 'Gecikmiş', tone: 'warning', sign: 'clock' };

export const EVENT_STATUSES = {
  PENDING: { label: 'Bekliyor', tone: 'info', sign: 'clock' },
  PROCESSING: { label: 'İşleniyor', tone: 'info', sign: 'refresh' },
  PROCESSED: { label: 'İşlendi', tone: 'success', sign: 'check' },
  RETRY_SCHEDULED: { label: 'Yeniden denenecek', tone: 'warning', sign: 'refresh' },
  DEAD_LETTER: { label: 'İşlenemedi', tone: 'danger', sign: 'cross' },
} satisfies Record<string, StatusLook>;
export type EventStatus = keyof typeof EVENT_STATUSES;

export const PRODUCT_STATUSES = {
  ACTIVE: { label: 'Satışta', tone: 'success', sign: 'check' },
  INACTIVE: { label: 'Satışta değil', tone: 'neutral', sign: 'ban' },
  ARCHIVED: { label: 'Arşivlendi', tone: 'neutral', sign: 'box' },
} satisfies Record<string, StatusLook>;
export type ProductStatus = keyof typeof PRODUCT_STATUSES;

export const CAMPAIGN_STATUSES = {
  DRAFT: { label: 'Taslak', tone: 'neutral', sign: 'pencil' },
  SCHEDULED: { label: 'Yakında', tone: 'info', sign: 'clock' },
  ACTIVE: { label: 'Aktif', tone: 'success', sign: 'check' },
  ENDED: { label: 'Sona erdi', tone: 'neutral', sign: 'ban' },
} satisfies Record<string, StatusLook>;
export type CampaignStatus = keyof typeof CAMPAIGN_STATUSES;

/** The event catalogue of Architecture.md §6.9. */
export const EVENT_TYPES: readonly Choice[] = [
  { value: 'ReservationCreated', label: 'Rezervasyon oluşturuldu' },
  { value: 'ReservationExpired', label: 'Rezervasyonun süresi doldu' },
  { value: 'OrderCreated', label: 'Sipariş oluşturuldu' },
  { value: 'PaymentSucceeded', label: 'Ödeme başarılı' },
  { value: 'PaymentFailed', label: 'Ödeme başarısız' },
  { value: 'PaymentVoided', label: 'Ödeme iptal edildi' },
  { value: 'PaymentOutcomeUnknown', label: 'Ödeme sonucu belirsiz' },
  { value: 'InventoryAdjusted', label: 'Stok düzeltildi' },
];

/** What an event is about. */
export const AGGREGATE_TYPES: readonly Choice[] = [
  { value: 'RESERVATION', label: 'Rezervasyon' },
  { value: 'ORDER', label: 'Sipariş' },
  { value: 'PAYMENT', label: 'Ödeme' },
  { value: 'INVENTORY', label: 'Stok' },
];

export function choicesOf(statuses: Record<string, StatusLook>): Choice[] {
  return Object.entries(statuses).map(([value, { label }]) => ({ value, label }));
}

/** A value added by a newer backend is shown as it is. */
export function labelOf(choices: readonly Choice[], value: string): string {
  return choices.find((choice) => choice.value === value)?.label ?? value;
}
