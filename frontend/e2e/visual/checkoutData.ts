import { randomUUID } from 'node:crypto';

import type { AdminApi } from '../support/admin';
import { ApiClient } from '../support/api';
import { prepareProducts } from './demoData';

const HOUR = 3_600_000;

export interface CheckoutData {
  campaign: string;
  reservation: string;
  orderedReservation: string;
  confirmedReservation: string;
  releasedReservation: string;
  succeededOrder: string;
  failedOrder: string;
  /** The simulator gave no answer, and nothing on this stack asks again. */
  unknownOrder: string;
}

/** One campaign for the whole flow, and a reservation or order in every state a customer can reach. */
export async function prepareCheckoutData(
  admin: AdminApi,
  customer: ApiClient,
): Promise<CheckoutData> {
  const products = await prepareProducts(admin);
  // Earlier runs have sold some; the captures reserve several per width.
  for (const sku of ['FF-SES-101', 'FF-GYM-110', 'FF-BLG-120'] as const) {
    await admin.addStock(products[sku], 60);
  }
  const soldOut = await admin.createProduct({
    name: 'Retro Masa Radyosu',
    sku: `FF-SES-${String(Date.now()).slice(-5)}`,
    unitPrice: '1649.90',
  });
  const now = Date.now();
  const campaign = await admin.publishCampaign({
    name: 'Yılın Son Ses ve Teknoloji Günleri',
    startsAt: new Date(now - 24 * HOUR),
    endsAt: new Date(now + 7 * HOUR),
    offers: [
      { productId: products['FF-SES-101'], salePrice: '2449.90' },
      { productId: products['FF-GYM-110'], salePrice: '4239.00', maxQuantityPerCustomer: 4 },
      { productId: products['FF-GYM-111'], salePrice: '719.90', maxQuantityPerCustomer: 1 },
      { productId: products['FF-BLG-120'], salePrice: '2199.00' },
      { productId: soldOut.id, salePrice: '1199.90', maxQuantityPerCustomer: 2 },
    ],
  });

  const reserve = async (productId: string, quantity: number) => {
    const { reservationId } = await customer.send<{ reservationId: string }>(
      'POST',
      '/reservations',
      {
        headers: { 'Idempotency-Key': randomUUID() },
        body: { campaignId: campaign, items: [{ productId, quantity }] },
      },
    );
    return reservationId;
  };
  const buy = async (productId: string, quantity: number, paymentStatus: string) => {
    const reservationId = await reserve(productId, quantity);
    const { orderId } = await customer.send<{ orderId: string }>('POST', '/orders', {
      headers: { 'Idempotency-Key': randomUUID() },
      body: { reservationId },
    });
    await waitForPayment(customer, orderId, paymentStatus);
    return { reservationId, orderId };
  };

  try {
    // A run that was stopped halfway may have left another scenario.
    await admin.setPaymentScenario('SUCCEED');
    const succeeded = await buy(products['FF-GYM-110'], 2, 'SUCCEEDED');
    await admin.setPaymentScenario('FAIL');
    const failed = await buy(products['FF-SES-101'], 1, 'FAILED');
    await admin.setPaymentScenario('HOLD');
    const unknown = await buy(products['FF-BLG-120'], 3, 'UNKNOWN');
    return {
      campaign,
      // Leaves one of the four that the customer may have, so that two more are refused.
      reservation: await reserve(products['FF-GYM-110'], 1),
      orderedReservation: unknown.reservationId,
      confirmedReservation: succeeded.reservationId,
      releasedReservation: failed.reservationId,
      succeededOrder: succeeded.orderId,
      failedOrder: failed.orderId,
      unknownOrder: unknown.orderId,
    };
  } finally {
    await admin.setPaymentScenario('SUCCEED');
  }
}

async function waitForPayment(customer: ApiClient, orderId: string, status: string) {
  const deadline = Date.now() + 45_000;
  while (Date.now() < deadline) {
    const { paymentStatus } = await customer.get<{ paymentStatus: string }>(`/orders/${orderId}`);
    if (paymentStatus === status) {
      return;
    }
    await new Promise((resolve) => setTimeout(resolve, 500));
  }
  throw new Error(`The payment of order ${orderId} did not become ${status}`);
}
