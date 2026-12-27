import type { Order, Reservation } from '../src/features/checkout/api/checkout';
import type { Campaign, CampaignOffer } from '../src/features/storefront/api/campaigns';

/** Records of the purchase flow as the API sends them (ApiSpecification.md §4.4 – §4.8). */
export const NOW = Date.parse('2026-12-27T12:00:00Z');
export const SECOND = 1_000;
export const MINUTE = 60 * SECOND;
export const PRODUCT = '7b84b7a2-8f17-4d93-ae3c-9cf7a1d128d1';
export const CAMPAIGN = '5d1c0f8e-2b4a-4c55-9a77-0c1f6e2d9b10';
export const RESERVATION = 'b71e77c9-9427-44b9-962f-fc2cded23f11';
export const ORDER = 'c35e9d4e-c87c-4c7a-8dd5-2f9201c87f39';

export const at = (offset: number) => new Date(NOW + offset).toISOString();

export const offer = (overrides: Partial<CampaignOffer> = {}): CampaignOffer => ({
  productId: PRODUCT,
  sku: 'FF-1001',
  name: 'Kulaklık',
  unitPrice: '1299.90',
  salePrice: '899.90',
  currency: 'TRY',
  maxQuantityPerCustomer: 3,
  ...overrides,
});

export const campaign = (overrides: Partial<Campaign> = {}): Campaign => ({
  id: CAMPAIGN,
  name: 'Kış indirimi',
  startsAt: at(-60 * MINUTE),
  endsAt: at(300 * MINUTE),
  effectiveStatus: 'ACTIVE',
  offers: [offer()],
  ...overrides,
});

export const reservation = (overrides: Partial<Reservation> = {}): Reservation => ({
  reservationId: RESERVATION,
  campaignId: CAMPAIGN,
  status: 'ACTIVE',
  expiresAt: at(10 * MINUTE),
  orderId: null,
  items: [{ productId: PRODUCT, quantity: 3, unitPrice: '899.90', currency: 'TRY' }],
  ...overrides,
});

export const order = (overrides: Partial<Order> = {}): Order => ({
  orderId: ORDER,
  orderNumber: 'FF-2026-000001',
  reservationId: RESERVATION,
  paymentStatus: 'PENDING',
  totalAmount: '2699.70',
  currency: 'TRY',
  items: [{ productId: PRODUCT, quantity: 3, unitPrice: '899.90', lineTotal: '2699.70' }],
  ...overrides,
});
