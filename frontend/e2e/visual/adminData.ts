import { randomUUID } from 'node:crypto';

import type { AdminApi } from '../support/admin';
import { ApiClient } from '../support/api';
import { type DemoData, prepareCampaigns, prepareProducts } from './demoData';

export interface AdminData extends DemoData {
  draft: string;
  emptyDraft: string;
  productOffSale: string;
  /** An order whose payment is UNKNOWN: the simulator gave no answer. */
  unknownOrder: string;
}

interface Payment {
  status: string;
}

/** Decides the payments that follow (ApiSpecification.md §5). */
function setScenario(admin: AdminApi, scenario: 'SUCCEED' | 'FAIL' | 'HOLD'): Promise<unknown> {
  return admin.client.send('PUT', '/admin/simulator/default-scenario', { body: { scenario } });
}

async function reserve(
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

async function order(customer: ApiClient, reservationId: string): Promise<string> {
  const { orderId } = await customer.send<{ orderId: string }>('POST', '/orders', {
    headers: { 'Idempotency-Key': randomUUID() },
    body: { reservationId },
  });
  return orderId;
}

/** Waits until the simulator has answered, or its answer is known to be missing. */
async function waitForPayment(admin: AdminApi, orderId: string, status: string): Promise<void> {
  const deadline = Date.now() + 45_000;
  while (Date.now() < deadline) {
    const { items } = await admin.client.get<{ items: Payment[] }>(
      `/admin/payments?orderId=${orderId}`,
    );
    if (items[0]?.status === status) {
      return;
    }
    await new Promise((resolve) => setTimeout(resolve, 500));
  }
  throw new Error(`The payment of order ${orderId} did not become ${status}`);
}

/** The products and campaigns of the storefront, and records of every state on top of them. */
export async function prepareAdminData(admin: AdminApi): Promise<AdminData> {
  const products = await prepareProducts(admin);
  const demo = await prepareCampaigns(admin, products);
  const campaign = demo.activeCampaign;
  const customer = await ApiClient.login('CUSTOMER');
  let unknownOrder: string;
  try {
    const buy = async (sku: keyof typeof products, quantity: number, status: string) => {
      const orderId = await order(
        customer,
        await reserve(customer, campaign, products[sku], quantity),
      );
      await waitForPayment(admin, orderId, status);
      return orderId;
    };
    await buy('FF-SES-101', 1, 'SUCCEEDED');
    await buy('FF-SES-102', 3, 'SUCCEEDED');
    await buy('FF-GYM-111', 2, 'SUCCEEDED');
    await setScenario(admin, 'FAIL');
    await buy('FF-BLG-122', 1, 'FAILED');
    await setScenario(admin, 'HOLD');
    unknownOrder = await buy('FF-GYM-110', 2, 'UNKNOWN');
    await reserve(customer, campaign, products['FF-BLG-120'], 2);
    await reserve(customer, campaign, products['FF-BLG-124'], 1);
  } finally {
    await setScenario(admin, 'SUCCEED');
    await customer.close();
  }

  const createDraft = async (name: string) => {
    const { id } = await admin.client.send<{ id: string }>('POST', '/admin/campaigns', {
      body: {
        name,
        startsAt: new Date('2027-02-10T07:00:00Z'),
        endsAt: new Date('2027-02-14T20:59:00Z'),
      },
    });
    return id;
  };
  const draft = await createDraft('Sevgililer Günü Seçkisi');
  await admin.client.send('PUT', `/admin/campaigns/${draft}/products/${products['FF-SES-103']}`, {
    body: { salePrice: '949.90', maxQuantityPerCustomer: 2 },
  });
  return {
    ...demo,
    draft,
    emptyDraft: await createDraft('Bahar Temizliği Haftası'),
    productOffSale: products['FF-SYH-403'],
    unknownOrder,
  };
}
