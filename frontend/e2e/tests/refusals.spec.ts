import { randomUUID } from 'node:crypto';

import type { Page } from '@playwright/test';

import { logInWithForm } from '../support/login';
import { reservationsOf, reserve } from '../support/records';
import { expect, test } from '../support/test';

/** Presses the button, and expects the refusal of the backend and a message about it on the same page. */
async function expectRefusal(page: Page, product: string, code: string) {
  const answer = page.waitForResponse(
    (response) =>
      response.request().method() === 'POST' && response.url().endsWith('/api/v1/reservations'),
  );
  await page.getByRole('button', { name: `${product}: Rezerve et` }).click();
  expect(await (await answer).json()).toMatchObject({ status: 409, code });
  await expect(page.getByRole('alert')).toBeVisible();
  await expect(page).toHaveURL(/\/campaigns\//);
}

test('a customer cannot reserve more than is left', async ({
  customerPage: page,
  admin,
  customer,
  createSale,
}) => {
  const { campaign, products } = await createSale({ stock: 2 });
  const { id, name } = products[0]!;
  const quantity = page.getByRole('textbox', { name: `${name}: Adet` });

  await page.goto(campaign.path);
  await quantity.fill('3');
  await expectRefusal(page, name, 'INSUFFICIENT_STOCK');

  await reserve(customer, campaign.id, id, 2);
  await quantity.fill('1');
  await expect(page.getByRole('alert')).toHaveCount(0);
  await expectRefusal(page, name, 'INSUFFICIENT_STOCK');
  expect(await reservationsOf(admin, id)).toHaveLength(1);
});

test('a customer cannot reserve more than the limit of the campaign', async ({
  customerPage: page,
  admin,
  customer,
  createSale,
}) => {
  const { campaign, products } = await createSale({ stock: 10, limit: 2 });
  const { id, name } = products[0]!;
  const quantity = page.getByRole('textbox', { name: `${name}: Adet` });
  const reserveButton = page.getByRole('button', { name: `${name}: Rezerve et` });

  await page.goto(campaign.path);
  await quantity.fill('3');
  await reserveButton.click();
  // Refused by the form, before anything is sent.
  await expect(quantity).toHaveAttribute('aria-invalid', 'true');
  await expect(quantity).toBeFocused();
  expect(await reservationsOf(admin, id)).toHaveLength(0);

  // Together with what the customer already has, which only the backend knows.
  await reserve(customer, campaign.id, id, 2);
  await quantity.fill('1');
  await expectRefusal(page, name, 'CUSTOMER_LIMIT_EXCEEDED');
  expect(await reservationsOf(admin, id)).toHaveLength(1);
});

test('a wrong password is refused and removed from the form', async ({ page }) => {
  await page.goto('/login');
  await logInWithForm(page, 'CUSTOMER', `wrong-${randomUUID()}`);

  await expect(page.getByRole('main').getByRole('alert')).toHaveText('E-posta veya parola hatalı.');
  await expect(page.getByLabel('Parola')).toHaveValue('');
  await expect(page).toHaveURL('/login');
  await expect(page.getByRole('button', { name: 'Çıkış yap' })).toHaveCount(0);
  await page.goto('/admin/dashboard');
  await expect(page.getByRole('heading', { level: 1, name: 'Giriş yap' })).toBeVisible();
});

test('a customer cannot open the admin area', async ({ customerPage: page, customer }) => {
  await page.goto('/admin/orders');
  await expect(page.getByRole('heading', { level: 1, name: 'Erişim izni yok' })).toBeVisible();
  await expect(page.getByRole('navigation', { name: 'Yönetim menüsü' })).toHaveCount(0);
  await expect(customer.get('/admin/orders')).rejects.toThrow(/403.*ACCESS_DENIED/s);
});

test('an administrator cannot reserve', async ({ adminPage: page, admin, createSale }) => {
  const { campaign, products } = await createSale({ stock: 5 });
  const { id, name } = products[0]!;

  await page.goto(campaign.path);
  await expect(page.getByText('Bu hesapla rezervasyon yapılamaz.')).toBeVisible();
  await expect(page.getByRole('main')).toContainText(name);
  await expect(page.getByRole('button', { name: /Rezerve et/ })).toHaveCount(0);

  await expect(reserve(admin.client, campaign.id, id)).rejects.toThrow(/403.*ACCESS_DENIED/s);
  expect(await reservationsOf(admin, id)).toHaveLength(0);
});
