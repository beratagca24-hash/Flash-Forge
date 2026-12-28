import { logInWithForm } from '../support/login';
import { ordersOf, paymentOf, reservationsOf, stockOf } from '../support/records';
import { expect, test } from '../support/test';

test('a customer logs in, reserves two of a product, orders and sees the payment succeed', async ({
  page,
  admin,
  createSale,
}) => {
  const { campaign, products } = await createSale({ stock: 10, limit: 3 });
  const [product] = products;

  await page.goto('/');
  await page.getByRole('link', { name: 'Giriş yap', exact: true }).click();
  await logInWithForm(page, 'CUSTOMER');
  await expect(page.getByRole('button', { name: 'Çıkış yap' })).toBeVisible();
  await page.getByRole('link', { name: campaign.name }).click();

  await expect(page.getByRole('heading', { level: 1, name: campaign.name })).toBeVisible();
  await page.getByRole('button', { name: `${product?.name}: adedi artır` }).click();
  await expect(page.getByRole('textbox', { name: `${product?.name}: Adet` })).toHaveValue('2');
  await page.getByRole('button', { name: `${product?.name}: Rezerve et` }).click();

  await expect(page).toHaveURL(/\/reservations\/[\da-f-]{36}$/);
  await expect(
    page.getByRole('heading', { level: 1, name: 'Ürün sizin için ayrıldı' }),
  ).toBeVisible();
  await expect(page.getByRole('main')).toContainText(product?.name ?? '');
  await expect(page.getByRole('main')).toContainText('2 adet × ₺899,90');
  await expect(page.getByRole('main')).toContainText('₺1.799,80');
  await page.getByRole('button', { name: 'Siparişi onayla' }).click();

  await expect(page).toHaveURL(/\/orders\/[\da-f-]{36}$/);
  await expect(page.getByRole('heading', { level: 1, name: 'Sipariş onaylandı' })).toBeVisible({
    timeout: 30_000,
  });
  await expect(page.getByRole('definition').filter({ hasText: 'Tamamlandı' })).toBeVisible();

  const reservations = await reservationsOf(admin, product?.id ?? '');
  expect(reservations).toMatchObject([{ status: 'CONFIRMED', quantity: 2 }]);
  const orders = await ordersOf(admin, reservations[0]?.reservationId ?? '');
  expect(orders).toMatchObject([{ status: 'CONFIRMED' }]);
  expect(page.url()).toContain(orders[0]?.orderId);
  await expect(page.getByRole('main')).toContainText(orders[0]?.orderNumber ?? '');
  expect(await paymentOf(admin, orders[0]?.orderId ?? '')).toMatchObject({ status: 'SUCCEEDED' });
  expect(await stockOf(admin, product?.id ?? '')).toEqual({ onHand: 8, reserved: 0, available: 8 });

  const orderPath = new URL(page.url()).pathname;
  await page
    .getByRole('navigation', { name: 'Ana menü' })
    .getByRole('link', { name: 'Siparişlerim' })
    .click();
  await expect(page.getByRole('heading', { level: 1, name: 'Siparişlerim' })).toBeVisible();
  const entry = page.getByRole('link', { name: new RegExp(`^${orders[0]?.orderNumber} `) });
  await expect(entry).toContainText('₺1.799,80');
  await expect(entry).toContainText('Onaylandı');
  await entry.click();
  await expect(page).toHaveURL(orderPath);
});

test('an anonymous visitor is sent to the login and comes back to the chosen product', async ({
  page,
  createSale,
}) => {
  const { campaign, products } = await createSale({ stock: 5 }, { stock: 5 });
  const [, chosen] = products;

  await page.goto(campaign.path);
  await page.getByRole('link', { name: `${chosen?.name}: Giriş yap ve rezerve et` }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Giriş yap' })).toBeVisible();
  await logInWithForm(page, 'CUSTOMER');

  await expect(page).toHaveURL(`${campaign.path}#${chosen?.id}`);
  const reserveButton = page.getByRole('button', { name: `${chosen?.name}: Rezerve et` });
  await expect(reserveButton).toBeFocused();
  await reserveButton.click();
  await expect(
    page.getByRole('heading', { level: 1, name: 'Ürün sizin için ayrıldı' }),
  ).toBeVisible();
  await expect(page.getByRole('main')).toContainText(chosen?.name ?? '');
});
