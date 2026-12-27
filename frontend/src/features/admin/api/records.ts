import { serverClock } from '../../../shared/api/serverClock';
import type { DecimalString } from '../../../shared/api/types';
import { CREATED_RANGE, type ListDefinition, type SortField } from './adminList';
import {
  AGGREGATE_TYPES,
  choicesOf,
  EVENT_STATUSES,
  type EventStatus,
  EVENT_TYPES,
  ORDER_STATUSES,
  type OrderStatus,
  PAYMENT_STATUSES,
  type PaymentStatus,
  RESERVATION_STATUSES,
  type ReservationStatus,
} from './statuses';

/** The rows and definitions of the record lists (ApiSpecification.md §5.5). */

const CREATED: SortField = { field: 'createdAt', label: 'Oluşturulma', kind: 'time' };
const UPDATED: SortField = { field: 'updatedAt', label: 'Güncellenme', kind: 'time' };

export interface AdminReservation {
  reservationId: string;
  customerId: string;
  campaignId: string;
  status: ReservationStatus;
  expiresAt: string;
  productId: string;
  quantity: number;
  unitPrice: DecimalString;
  currency: string;
  createdAt: string;
  updatedAt: string;
}

export const RESERVATIONS: ListDefinition = {
  path: '/admin/reservations',
  queryKey: ['admin', 'reservations'],
  filters: [
    {
      kind: 'choice',
      name: 'status',
      label: 'Durum',
      choices: choicesOf(RESERVATION_STATUSES),
    },
    { kind: 'id', name: 'customerId', label: 'Müşteri kimliği' },
    { kind: 'id', name: 'campaignId', label: 'Kampanya kimliği' },
    { kind: 'id', name: 'productId', label: 'Ürün kimliği' },
    ...CREATED_RANGE,
  ],
  sorts: [CREATED, UPDATED, { field: 'expiresAt', label: 'Geçerlilik sonu', kind: 'time' }],
  defaultSort: 'createdAt,desc',
};

export interface AdminOrder {
  orderId: string;
  orderNumber: string;
  reservationId: string;
  customerId: string;
  status: OrderStatus;
  totalAmount: DecimalString;
  currency: string;
  createdAt: string;
  updatedAt: string;
}

export const ORDERS: ListDefinition = {
  path: '/admin/orders',
  queryKey: ['admin', 'orders'],
  filters: [
    { kind: 'choice', name: 'status', label: 'Durum', choices: choicesOf(ORDER_STATUSES) },
    { kind: 'id', name: 'customerId', label: 'Müşteri kimliği' },
    { kind: 'id', name: 'reservationId', label: 'Rezervasyon kimliği' },
    ...CREATED_RANGE,
  ],
  sorts: [CREATED, UPDATED],
  defaultSort: 'createdAt,desc',
};

/** Null: does not apply to the status. */
export interface AdminPayment {
  paymentAttemptId: string;
  orderId: string;
  attemptNumber: number;
  provider: string;
  status: PaymentStatus;
  amount: DecimalString;
  currency: string;
  failureCode: string | null;
  authorizationStartedAt: string | null;
  authorizeRequestCount: number;
  reconcileAttempts: number;
  nextReconcileAt: string | null;
  reconcileDeadlineAt: string | null;
  lastReconcileError: string | null;
  createdAt: string;
  updatedAt: string;
}

/** The rule of the overdue filter (Architecture.md §6.10), by the server's clock. */
export function isOverdue({ status, reconcileDeadlineAt }: AdminPayment): boolean {
  return (
    status === 'UNKNOWN' &&
    reconcileDeadlineAt !== null &&
    Date.parse(reconcileDeadlineAt) < serverClock.now()
  );
}

export const PAYMENTS: ListDefinition = {
  path: '/admin/payments',
  queryKey: ['admin', 'payments'],
  filters: [
    { kind: 'choice', name: 'status', label: 'Durum', choices: choicesOf(PAYMENT_STATUSES) },
    { kind: 'id', name: 'orderId', label: 'Sipariş kimliği' },
    { kind: 'flag', name: 'overdue', label: 'Yalnızca gecikmiş ödemeler' },
    ...CREATED_RANGE,
  ],
  sorts: [CREATED, UPDATED],
  defaultSort: 'createdAt,desc',
};

export interface AdminEvent {
  eventId: string;
  aggregateType: string;
  aggregateId: string;
  eventType: string;
  schemaVersion: number;
  payload: unknown;
  status: EventStatus;
  attemptCount: number;
  nextAttemptAt: string | null;
  processedAt: string | null;
  lastError: string | null;
  correlationId: string | null;
  createdAt: string;
  updatedAt: string;
}

export const EVENTS: ListDefinition = {
  path: '/admin/events',
  queryKey: ['admin', 'events'],
  filters: [
    { kind: 'choice', name: 'status', label: 'Durum', choices: choicesOf(EVENT_STATUSES) },
    { kind: 'choice', name: 'eventType', label: 'Olay', choices: EVENT_TYPES },
    { kind: 'choice', name: 'aggregateType', label: 'Kayıt türü', choices: AGGREGATE_TYPES },
    { kind: 'id', name: 'aggregateId', label: 'Kayıt kimliği' },
    ...CREATED_RANGE,
  ],
  sorts: [CREATED, UPDATED, { field: 'nextAttemptAt', label: 'Sonraki deneme', kind: 'time' }],
  defaultSort: 'createdAt,desc',
};
