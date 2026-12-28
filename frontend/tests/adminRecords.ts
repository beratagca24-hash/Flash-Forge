import type { AdminCampaign, ListedCampaign } from '../src/features/admin/api/campaigns';
import type { OperationsSummary } from '../src/features/admin/api/dashboard';
import type { AdminProduct, StockRow } from '../src/features/admin/api/products';
import type {
  AdminEvent,
  AdminOrder,
  AdminPayment,
  AdminReservation,
} from '../src/features/admin/api/records';

/** Records as the admin endpoints send them (ApiSpecification.md §5); every ID ends in its number. */
export const uuid = (number: number) =>
  `00000000-0000-4000-8000-${String(number).padStart(12, '0')}`;

export const PRODUCT_ID = uuid(1);
export const CAMPAIGN_ID = uuid(2);
export const CUSTOMER_ID = uuid(3);
export const RESERVATION_ID = uuid(4);
export const ORDER_ID = uuid(5);
export const PAYMENT_ID = uuid(6);
export const EVENT_ID = uuid(7);

const TIMES = { createdAt: '2026-12-27T16:43:00Z', updatedAt: '2026-12-27T16:44:00Z' };

export const product = (overrides: Partial<AdminProduct> = {}): AdminProduct => ({
  id: PRODUCT_ID,
  sku: 'FF-1001',
  name: 'Kulaklık',
  description: 'Hafif',
  unitPrice: '1299.90',
  currency: 'TRY',
  status: 'ACTIVE',
  ...overrides,
});

export const stock = (overrides: Partial<StockRow> = {}): StockRow => ({
  productId: PRODUCT_ID,
  sku: 'FF-1001',
  name: 'Kulaklık',
  productStatus: 'ACTIVE',
  onHand: 50,
  reserved: 5,
  available: 45,
  updatedAt: TIMES.updatedAt,
  ...overrides,
});

export const campaign = (overrides: Partial<AdminCampaign> = {}): AdminCampaign => ({
  id: CAMPAIGN_ID,
  name: 'Yıl Sonu',
  startsAt: '2027-01-01T07:00:00Z',
  endsAt: '2027-01-05T21:00:00Z',
  status: 'DRAFT',
  effectiveStatus: 'DRAFT',
  ...overrides,
});

export const listedCampaign = (overrides: Partial<ListedCampaign> = {}): ListedCampaign => ({
  ...campaign(),
  ...TIMES,
  ...overrides,
});

/** Without any record. */
export const summary = (overrides: Partial<OperationsSummary> = {}): OperationsSummary => ({
  generatedAt: TIMES.updatedAt,
  overduePayments: 0,
  products: { ACTIVE: 0, INACTIVE: 0, ARCHIVED: 0 },
  campaigns: { DRAFT: 0, SCHEDULED: 0, ACTIVE: 0, ENDED: 0 },
  reservations: { ACTIVE: 0, PAYMENT_PENDING: 0, CONFIRMED: 0, EXPIRED: 0, RELEASED: 0 },
  orders: { PENDING_PAYMENT: 0, CONFIRMED: 0, PAYMENT_FAILED: 0 },
  payments: { PENDING: 0, UNKNOWN: 0, SUCCEEDED: 0, FAILED: 0, VOIDED: 0 },
  events: { PENDING: 0, PROCESSING: 0, PROCESSED: 0, RETRY_SCHEDULED: 0, DEAD_LETTER: 0 },
  ...overrides,
});

export const reservation = (overrides: Partial<AdminReservation> = {}): AdminReservation => ({
  reservationId: RESERVATION_ID,
  customerId: CUSTOMER_ID,
  campaignId: CAMPAIGN_ID,
  status: 'ACTIVE',
  expiresAt: '2026-12-27T16:53:00Z',
  productId: PRODUCT_ID,
  quantity: 2,
  unitPrice: '899.90',
  currency: 'TRY',
  ...TIMES,
  ...overrides,
});

export const order = (overrides: Partial<AdminOrder> = {}): AdminOrder => ({
  orderId: ORDER_ID,
  orderNumber: 'FF-2026-000001',
  reservationId: RESERVATION_ID,
  customerId: CUSTOMER_ID,
  status: 'CONFIRMED',
  totalAmount: '1799.80',
  currency: 'TRY',
  ...TIMES,
  ...overrides,
});

export const payment = (overrides: Partial<AdminPayment> = {}): AdminPayment => ({
  paymentAttemptId: PAYMENT_ID,
  orderId: ORDER_ID,
  attemptNumber: 1,
  provider: 'SIMULATED',
  status: 'SUCCEEDED',
  amount: '1799.80',
  currency: 'TRY',
  failureCode: null,
  authorizationStartedAt: TIMES.createdAt,
  authorizeRequestCount: 1,
  reconcileAttempts: 0,
  nextReconcileAt: null,
  reconcileDeadlineAt: null,
  lastReconcileError: null,
  ...TIMES,
  ...overrides,
});

export const event = (overrides: Partial<AdminEvent> = {}): AdminEvent => ({
  eventId: EVENT_ID,
  aggregateType: 'ORDER',
  aggregateId: ORDER_ID,
  eventType: 'OrderCreated',
  schemaVersion: 1,
  payload: { orderId: ORDER_ID, amount: '1799.80' },
  status: 'PROCESSED',
  attemptCount: 1,
  nextAttemptAt: null,
  processedAt: TIMES.updatedAt,
  lastError: null,
  correlationId: null,
  ...TIMES,
  ...overrides,
});
