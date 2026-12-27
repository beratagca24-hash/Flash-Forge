import { randomUUID } from 'node:crypto';

import type { AdminApi } from './admin';
import type { ApiClient } from './api';
import { expect } from './test';

/** What the backend holds, asked through the admin API; and purchases made without the browser. */

interface List<T> {
  items: T[];
  totalElements: number;
}

export interface ReservationRecord {
  reservationId: string;
  status: string;
  quantity: number;
}

export interface OrderRecord {
  orderId: string;
  orderNumber: string;
  status: string;
}

export interface PaymentRecord {
  paymentAttemptId: string;
  status: string;
  reconcileAttempts: number;
}

export interface StockRecord {
  onHand: number;
  reserved: number;
  available: number;
}

/** Every reservation of a product, newest first; a product belongs to one test. */
export async function reservationsOf(admin: AdminApi, productId: string) {
  const path = `/admin/reservations?productId=${productId}`;
  return (await admin.client.get<List<ReservationRecord>>(path)).items;
}

export async function ordersOf(admin: AdminApi, reservationId: string) {
  const path = `/admin/orders?reservationId=${reservationId}`;
  return (await admin.client.get<List<OrderRecord>>(path)).items;
}

export async function paymentOf(admin: AdminApi, orderId: string): Promise<PaymentRecord> {
  const path = `/admin/payments?orderId=${orderId}`;
  const { items } = await admin.client.get<List<PaymentRecord>>(path);
  expect(items, 'an order has one payment').toHaveLength(1);
  return items[0] as PaymentRecord;
}

export async function stockOf(admin: AdminApi, productId: string): Promise<StockRecord> {
  const path = `/admin/inventory?productId=${productId}`;
  const { items } = await admin.client.get<List<StockRecord>>(path);
  const { onHand, reserved, available } = items[0] as StockRecord;
  return { onHand, reserved, available };
}

export async function reserve(
  customer: ApiClient,
  campaignId: string,
  productId: string,
  quantity = 1,
): Promise<string> {
  const { reservationId } = await customer.send<{ reservationId: string }>(
    'POST',
    '/reservations',
    {
      headers: { 'Idempotency-Key': randomUUID() },
      body: { campaignId, items: [{ productId, quantity }] },
    },
  );
  return reservationId;
}

/** Orders a reservation and waits until its payment has the given status. */
export async function order(
  admin: AdminApi,
  customer: ApiClient,
  reservationId: string,
  paymentStatus: string,
): Promise<string> {
  const { orderId } = await customer.send<{ orderId: string }>('POST', '/orders', {
    headers: { 'Idempotency-Key': randomUUID() },
    body: { reservationId },
  });
  await expect
    .poll(async () => (await paymentOf(admin, orderId)).status, { timeout: 30_000 })
    .toBe(paymentStatus);
  return orderId;
}
