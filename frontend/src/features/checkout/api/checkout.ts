import { keepPreviousData, queryOptions } from '@tanstack/react-query';

import { apiRequest } from '../../../shared/api/client';
import { serverClock } from '../../../shared/api/serverClock';
import type { DecimalString, Page } from '../../../shared/api/types';

/** The API's limit per reservation, besides the limit of the campaign (ApiSpecification.md §4.5). */
export const MAX_QUANTITY = 5;

/** How many the customer can ask for. How many are left is only known to the server. */
export function quantityLimit(maxQuantityPerCustomer: number | null): number {
  return Math.min(MAX_QUANTITY, maxQuantityPerCustomer ?? MAX_QUANTITY);
}

export interface ReservationItem {
  productId: string;
  quantity: number;
  /** The campaign price at the moment of the reservation. */
  unitPrice: DecimalString;
  currency: string;
}

export interface Reservation {
  reservationId: string;
  campaignId: string;
  status: 'ACTIVE' | 'PAYMENT_PENDING' | 'CONFIRMED' | 'EXPIRED' | 'RELEASED';
  expiresAt: string;
  /** Null exactly while the reservation is ACTIVE or EXPIRED. */
  orderId: string | null;
  items: ReservationItem[];
}

export type PaymentStatus = 'PENDING' | 'UNKNOWN' | 'SUCCEEDED' | 'FAILED' | 'VOIDED';

export interface Order {
  orderId: string;
  orderNumber: string;
  reservationId: string;
  paymentStatus: PaymentStatus;
  totalAmount: DecimalString;
  currency: string;
  items: (Omit<ReservationItem, 'currency'> & { lineTotal: DecimalString })[];
}

/** A row of the customer's list of orders. */
export interface OrderSummary {
  orderId: string;
  orderNumber: string;
  status: 'PENDING_PAYMENT' | 'CONFIRMED' | 'PAYMENT_FAILED';
  totalAmount: DecimalString;
  currency: string;
  createdAt: string;
}

export const reservationPath = (reservationId: string) => `/reservations/${reservationId}`;
export const orderPath = (orderId: string) => `/orders/${orderId}`;

const CHECK_AGAIN_MS = 2_000;
const CHECK_CALMLY_MS = 15_000;
/** The server usually closes a reservation within this time after its end. */
const SOON_MS = 30_000;

/** Asked for again when the time is over, until the server reports what became of it. */
export function reservationQuery(reservationId: string) {
  return queryOptions({
    queryKey: ['reservations', reservationId],
    queryFn: ({ signal }) =>
      apiRequest<Reservation>(reservationPath(encodeURIComponent(reservationId)), { signal }),
    refetchInterval: ({ state: { data, status } }) => {
      if (data?.status !== 'ACTIVE') {
        return false;
      }
      const remaining = Date.parse(data.expiresAt) - serverClock.now();
      if (remaining > 0) {
        return remaining;
      }
      return status === 'error' || remaining < -SOON_MS ? CHECK_CALMLY_MS : CHECK_AGAIN_MS;
    },
  });
}

export function orderQuery(orderId: string) {
  return queryOptions({
    queryKey: ['orders', orderId],
    queryFn: ({ signal }) =>
      apiRequest<Order>(orderPath(encodeURIComponent(orderId)), { signal }),
  });
}

const ORDERS_PER_PAGE = 10;

/** The orders of the user who is logged in, the newest first. */
export function ordersQuery(page: number) {
  return queryOptions({
    queryKey: ['orders', 'list', page],
    queryFn: ({ signal }) =>
      apiRequest<Page<OrderSummary>>(`/orders?page=${page}&size=${ORDERS_PER_PAGE}`, { signal }),
    placeholderData: keepPreviousData,
  });
}

interface OrderQueryState {
  data: Order | undefined;
  status: 'pending' | 'error' | 'success';
  dataUpdatedAt: number;
  errorUpdatedAt: number;
}

const SECOND = 1_000;
const CALM_MS = 15 * SECOND;
/** A payment that is still being processed after this time is not a matter of seconds any more. */
const MAX_PENDING_MS = 180 * SECOND;

/**
 * How long to wait before asking for the payment again (FrontendArchitecture.md §6.3); false when
 * it is decided or when the user has to ask. "since" is when the checks were started.
 */
export function paymentCheckDelay(state: OrderQueryState, since: number): number | false {
  const { data, status, dataUpdatedAt, errorUpdatedAt } = state;
  const age = Math.max(dataUpdatedAt, errorUpdatedAt) - since;
  switch (data?.paymentStatus) {
    case 'UNKNOWN':
      return CALM_MS;
    case 'PENDING':
      if (age >= MAX_PENDING_MS) {
        return false;
      }
      return status === 'error' ? CALM_MS : (age < 10 * SECOND ? 2 : age < 60 * SECOND ? 5 : 10) * SECOND;
    default:
      return false;
  }
}
