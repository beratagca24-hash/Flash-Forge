import { queryOptions } from '@tanstack/react-query';

import { apiRequest } from '../../../shared/api/client';
import type {
  CampaignStatus,
  EventStatus,
  OrderStatus,
  PaymentStatus,
  ProductStatus,
  ReservationStatus,
} from './statuses';

/** How many records are in each status, all from one moment (ApiSpecification.md §5.6). */
export interface OperationsSummary {
  generatedAt: string;
  /** Also part of payments.UNKNOWN. */
  overduePayments: number;
  products: Record<ProductStatus, number>;
  /** By their effective status. */
  campaigns: Record<CampaignStatus, number>;
  reservations: Record<ReservationStatus, number>;
  orders: Record<OrderStatus, number>;
  payments: Record<PaymentStatus, number>;
  events: Record<EventStatus, number>;
}

export const summaryQuery = queryOptions({
  queryKey: ['admin', 'summary'],
  queryFn: ({ signal }) => apiRequest<OperationsSummary>('/admin/operations/summary', { signal }),
});

interface Figure {
  /** The screen that shows the counted records. */
  list: string;
  count: (summary: OperationsSummary) => number;
}

const payments = (status: PaymentStatus): Figure => ({
  list: `/admin/payments?status=${status}`,
  count: (summary) => summary.payments[status],
});
const events = (status: EventStatus): Figure => ({
  list: `/admin/events?status=${status}`,
  count: (summary) => summary.events[status],
});
const orders = (status: OrderStatus): Figure => ({
  list: `/admin/orders?status=${status}`,
  count: (summary) => summary.orders[status],
});
const reservations = (status: ReservationStatus): Figure => ({
  list: `/admin/reservations?status=${status}`,
  count: (summary) => summary.reservations[status],
});

/** The numbers of the overview. */
export const FIGURES = {
  overduePayments: {
    list: '/admin/payments?status=UNKNOWN&overdue=true',
    count: (summary: OperationsSummary) => summary.overduePayments,
  },
  unknownPayments: payments('UNKNOWN'),
  pendingPayments: payments('PENDING'),
  succeededPayments: payments('SUCCEEDED'),
  failedPayments: payments('FAILED'),
  voidedPayments: payments('VOIDED'),
  pendingEvents: events('PENDING'),
  processingEvents: events('PROCESSING'),
  processedEvents: events('PROCESSED'),
  retriedEvents: events('RETRY_SCHEDULED'),
  deadEvents: events('DEAD_LETTER'),
  pendingOrders: orders('PENDING_PAYMENT'),
  confirmedOrders: orders('CONFIRMED'),
  failedOrders: orders('PAYMENT_FAILED'),
  activeReservations: reservations('ACTIVE'),
  payingReservations: reservations('PAYMENT_PENDING'),
  activeCampaigns: {
    list: '/admin/campaigns?effectiveStatus=ACTIVE',
    count: (summary: OperationsSummary) => summary.campaigns.ACTIVE,
  },
  productsOnSale: {
    list: '/admin/products',
    count: (summary: OperationsSummary) => summary.products.ACTIVE,
  },
} satisfies Record<string, Figure>;
export type FigureName = keyof typeof FIGURES;
