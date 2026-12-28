import { logInWithForm } from '../support/login';
import { holdRequests, loseAnswers } from '../support/lostAnswers';
import { ordersOf, reservationsOf, reserve, stockOf } from '../support/records';
import { expect, test } from '../support/test';

const RESERVED = { level: 1, name: 'Ürün sizin için ayrıldı' } as const;
const CONFIRMED = { level: 1, name: 'Sipariş onaylandı' } as const;

test('a lost answer to a reservation is asked for again and one reservation exists', async ({
  customerPage: page,
  admin,
  createSale,
}) => {
  const { campaign, products } = await createSale({ stock: 10 });
  const { id, name } = products[0]!;
  const attempts = await loseAnswers(page, '/reservations', 1);

  await page.goto(campaign.path);
  await page.getByRole('textbox', { name: `${name}: Adet` }).fill('2');
  await page.getByRole('button', { name: `${name}: Rezerve et` }).click();
  await expect(page.getByRole('heading', RESERVED)).toBeVisible();

  expect(attempts.keys).toHaveLength(2);
  expect(attempts.keys[0]).toMatch(/^[\da-f-]{36}$/);
  expect(attempts.keys[1]).toBe(attempts.keys[0]);
  expect(attempts.replayed).toEqual([true]);
  const reservations = await reservationsOf(admin, id);
  expect(reservations).toHaveLength(1);
  expect(page.url()).toContain(reservations[0]?.reservationId);
  expect(await stockOf(admin, id)).toEqual({ onHand: 10, reserved: 2, available: 8 });
});

test('when no answer arrives, trying again by hand still makes one reservation', async ({
  customerPage: page,
  admin,
  createSale,
}) => {
  const { campaign, products } = await createSale({ stock: 10 });
  const { id, name } = products[0]!;
  const attempts = await loseAnswers(page, '/reservations', 3);

  await page.goto(campaign.path);
  await page.getByRole('button', { name: `${name}: Rezerve et` }).click();
  await expect(page.getByRole('alert')).toBeVisible();
  // Still the same action after the page was loaded again.
  const repeatButton = page.getByRole('button', { name: `${name}: Yeniden dene` });
  await expect(repeatButton).toBeVisible();
  await page.reload();
  await repeatButton.click();
  await expect(page.getByRole('heading', RESERVED)).toBeVisible();

  expect(attempts.keys).toHaveLength(4);
  expect(new Set(attempts.keys).size).toBe(1);
  expect(await reservationsOf(admin, id)).toHaveLength(1);
  expect(await stockOf(admin, id)).toEqual({ onHand: 10, reserved: 1, available: 9 });
});

test('a reservation without an answer is not made twice when the session ends before it is repeated', async ({
  page,
  admin,
  createSale,
}) => {
  const { campaign, products } = await createSale({ stock: 10 });
  const { id, name } = products[0]!;
  // A session of its own, which this test can end.
  await page.goto(campaign.path);
  await page.getByRole('link', { name: `${name}: Giriş yap ve rezerve et` }).click();
  await logInWithForm(page, 'CUSTOMER');
  const attempts = await loseAnswers(page, '/reservations', 1, () =>
    page.context().clearCookies({ name: 'SESSION' }),
  );
  await page.getByRole('textbox', { name: `${name}: Adet` }).fill('2');
  await page.getByRole('button', { name: `${name}: Rezerve et` }).click();

  // The repetition was refused with 401.
  await expect(page.getByRole('heading', { level: 1, name: 'Giriş yap' })).toBeVisible();
  expect(attempts.keys).toHaveLength(2);
  expect(await reservationsOf(admin, id)).toHaveLength(1);
  await logInWithForm(page, 'CUSTOMER');
  await page.getByRole('button', { name: `${name}: Yeniden dene` }).click();
  await expect(page.getByRole('heading', RESERVED)).toBeVisible();

  expect(attempts.keys).toHaveLength(3);
  expect(new Set(attempts.keys).size).toBe(1);
  const reservations = await reservationsOf(admin, id);
  expect(reservations).toHaveLength(1);
  expect(page.url()).toContain(reservations[0]?.reservationId);
  expect(await stockOf(admin, id)).toEqual({ onHand: 10, reserved: 2, available: 8 });
});

test('a lost answer to an order is asked for again and one order exists', async ({
  customerPage: page,
  admin,
  customer,
  createSale,
}) => {
  const { campaign, products } = await createSale({ stock: 10 });
  const { id } = products[0]!;
  const reservationId = await reserve(customer, campaign.id, id, 2);
  const attempts = await loseAnswers(page, '/orders', 1);

  await page.goto(`/reservations/${reservationId}`);
  await page.getByRole('button', { name: 'Siparişi onayla' }).click();
  await expect(page.getByRole('heading', CONFIRMED)).toBeVisible({ timeout: 30_000 });

  expect(attempts.keys).toHaveLength(2);
  expect(attempts.keys[0]).toMatch(/^[\da-f-]{36}$/);
  expect(attempts.keys[1]).toBe(attempts.keys[0]);
  expect(attempts.replayed).toEqual([true]);
  const orders = await ordersOf(admin, reservationId);
  expect(orders).toHaveLength(1);
  expect(page.url()).toContain(orders[0]?.orderId);
  expect(await stockOf(admin, id)).toEqual({ onHand: 8, reserved: 0, available: 8 });
});

test('when every answer to an order is lost, the page finds the one order itself', async ({
  customerPage: page,
  admin,
  customer,
  createSale,
}) => {
  const { campaign, products } = await createSale({ stock: 10 });
  const reservationId = await reserve(customer, campaign.id, products[0]!.id);
  const attempts = await loseAnswers(page, '/orders', 3);

  await page.goto(`/reservations/${reservationId}`);
  await page.getByRole('button', { name: 'Siparişi onayla' }).click();
  await expect(page.getByRole('heading', CONFIRMED)).toBeVisible({ timeout: 30_000 });

  expect(new Set(attempts.keys).size).toBe(1);
  const orders = await ordersOf(admin, reservationId);
  expect(orders).toHaveLength(1);
  expect(page.url()).toContain(orders[0]?.orderId);
});

test('a double click makes one reservation and one order', async ({
  customerPage: page,
  admin,
  createSale,
}) => {
  const { campaign, products } = await createSale({ stock: 10 });
  const { id, name } = products[0]!;
  // The second click always comes while the first request is still running.
  const reservationRequests = await holdRequests(page, '/reservations');
  const orderRequests = await holdRequests(page, '/orders');

  await page.goto(campaign.path);
  await page.getByRole('button', { name: `${name}: Rezerve et` }).dblclick();
  reservationRequests.release();
  await expect(page.getByRole('heading', RESERVED)).toBeVisible();
  await page.getByRole('button', { name: 'Siparişi onayla' }).dblclick();
  orderRequests.release();
  await expect(page.getByRole('heading', CONFIRMED)).toBeVisible({ timeout: 30_000 });

  expect(reservationRequests.requests).toHaveLength(1);
  expect(orderRequests.requests).toHaveLength(1);
  const reservations = await reservationsOf(admin, id);
  expect(reservations).toHaveLength(1);
  expect(await ordersOf(admin, reservations[0]?.reservationId ?? '')).toHaveLength(1);
});
