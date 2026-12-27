import type { Page } from '@playwright/test';

import type { AdminApi } from '../support/admin';
import type { ApiClient } from '../support/api';
import { paymentOf, reservationsOf, reserve, stockOf } from '../support/records';
import { decideHeldPayment } from '../support/simulator';
import { expect, type Sale, test } from '../support/test';

/**
 * How the simulated provider decides is one setting for the whole backend. So these tests have a project of their own,
 * which runs one test at a time and after all the others (playwright.config.ts).
 */
test.afterEach(({ admin }) => admin.setPaymentScenario('SUCCEED'));

/** Reserves two of the only product through the API, and orders them in the browser. */
async function orderInBrowser(page: Page, customer: ApiClient, { campaign, products }: Sale) {
  const reservationId = await reserve(customer, campaign.id, products[0]!.id, 2);
  await page.goto(`/reservations/${reservationId}`);
  await page.getByRole('button', { name: 'Siparişi onayla' }).click();
  await expect(page).toHaveURL(/\/orders\/[\da-f-]{36}$/);
  return new URL(page.url()).pathname.split('/').at(-1)!;
}

const expectState = (page: Page, title: string) =>
  expect(page.getByRole('heading', { level: 1, name: title })).toBeVisible({ timeout: 30_000 });

async function expectReleased(admin: AdminApi, productId: string) {
  expect(await stockOf(admin, productId)).toEqual({ onHand: 5, reserved: 0, available: 5 });
  expect(await reservationsOf(admin, productId)).toMatchObject([{ status: 'RELEASED' }]);
}

test('a declined payment closes the order and gives the stock back', async ({
  customerPage: page,
  admin,
  customer,
  createSale,
}) => {
  await admin.setPaymentScenario('FAIL');
  const sale = await createSale({ stock: 5 });
  await orderInBrowser(page, customer, sale);

  await expectState(page, 'Ödeme tamamlanamadı, ücret alınmadı');
  await expect(page.getByRole('definition').filter({ hasText: 'Tamamlanamadı' })).toBeVisible();
  await expectReleased(admin, sale.products[0]!.id);
  await page.getByRole('main').locator(`a[href="${sale.campaign.path}"]`).click();
  await expect(page.getByRole('heading', { level: 1, name: sale.campaign.name })).toBeVisible();
});

test('a payment without an answer stays open until an administrator reconciles it', async ({
  customerPage: page,
  adminPage,
  admin,
  customer,
  createSale,
}) => {
  await admin.setPaymentScenario('HOLD');
  const sale = await createSale({ stock: 5 });
  const orderId = await orderInBrowser(page, customer, sale);
  const productId = sale.products[0]!.id;

  await expectState(page, 'Ödeme doğrulanıyor');
  expect(await stockOf(admin, productId)).toEqual({ onHand: 5, reserved: 2, available: 3 });

  const { paymentAttemptId } = await paymentOf(admin, orderId);
  const reconcile = async () => {
    await adminPage.getByRole('button', { name: 'Mutabakatı tetikle' }).click();
    const dialog = adminPage.getByRole('dialog', { name: 'Mutabakat tetiklensin mi?' });
    await dialog.getByRole('button', { name: 'Mutabakatı tetikle' }).click();
    // It stays open when the reconciliation fails.
    await expect(adminPage.getByRole('dialog')).toHaveCount(0);
  };
  const paymentRow = adminPage
    .getByRole('row')
    .filter({ hasText: `${paymentAttemptId.slice(0, 8)}…` });
  await adminPage.goto(`/admin/payments?orderId=${orderId}`);
  await adminPage.getByRole('button', { name: `Ayrıntılar: ${paymentAttemptId}` }).click();
  await reconcile();
  await expect(paymentRow).toContainText('Sonuç belirsiz');
  expect(await paymentOf(admin, orderId)).toMatchObject({ status: 'UNKNOWN', reconcileAttempts: 1 });
  expect(await stockOf(admin, productId)).toEqual({ onHand: 5, reserved: 2, available: 3 });

  await decideHeldPayment(paymentAttemptId, 'SUCCEEDED');
  await reconcile();
  await expect(paymentRow).toContainText('Başarılı');

  // The open page of the customer finds out by itself.
  await expectState(page, 'Sipariş onaylandı');
  expect(await stockOf(admin, productId)).toEqual({ onHand: 3, reserved: 0, available: 3 });
});

test('a payment that turns out to be declined later gives the stock back', async ({
  customerPage: page,
  admin,
  customer,
  createSale,
}) => {
  await admin.setPaymentScenario('HOLD');
  const sale = await createSale({ stock: 5 });
  const orderId = await orderInBrowser(page, customer, sale);
  await expectState(page, 'Ödeme doğrulanıyor');

  const { paymentAttemptId } = await paymentOf(admin, orderId);
  await decideHeldPayment(paymentAttemptId, 'FAILED');
  const result = await admin.client.send<{ outcome: string }>(
    'POST',
    `/admin/payments/${paymentAttemptId}/reconcile`,
  );
  expect(result.outcome).toBe('FAILED');

  await page.getByRole('button', { name: 'Yenile', exact: true }).click();
  await expectState(page, 'Ödeme tamamlanamadı, ücret alınmadı');
  await expectReleased(admin, sale.products[0]!.id);
});
