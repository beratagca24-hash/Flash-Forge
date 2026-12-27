import { logInWithForm } from '../support/login';
import { reserve } from '../support/records';
import { expect, test } from '../support/test';

test('after the logout nothing of the customer is left and a protected page asks for the login', async ({
  page,
  customer,
  createSale,
}) => {
  const { campaign, products } = await createSale({ stock: 5 });
  const { id, name } = products[0]!;
  const reservationPath = `/reservations/${await reserve(customer, campaign.id, id)}`;

  await page.goto(reservationPath);
  await logInWithForm(page, 'CUSTOMER');
  await expect(page).toHaveURL(reservationPath);
  await expect(page.getByRole('main')).toContainText(name);
  await expect(page.getByText('Demo Customer')).toBeVisible();

  await page.getByRole('button', { name: 'Çıkış yap' }).click();
  await expect(page.getByRole('link', { name: 'Giriş yap', exact: true })).toBeVisible();
  await expect(page).toHaveURL('/');
  await expect(page.getByText('Demo Customer')).toHaveCount(0);

  // In the same page, whose memory held the reservation, and after loading it again.
  await page.goBack();
  await expect(page.getByRole('heading', { level: 1, name: 'Giriş yap' })).toBeVisible();
  await expect(page.getByText(name)).toHaveCount(0);
  await page.goto(reservationPath);
  await expect(page.getByRole('heading', { level: 1, name: 'Giriş yap' })).toBeVisible();
  await expect(page.getByText(name)).toHaveCount(0);

  // The session is over in the backend as well, not only in this page.
  const answer = await page.request.get(`/api/v1${reservationPath}`);
  expect(answer.status()).toBe(401);
});

test('the next user of the browser sees nothing of the previous one', async ({
  page,
  customer,
  createSale,
}) => {
  const { campaign, products } = await createSale({ stock: 5 });
  const { id, name } = products[0]!;
  const reservationPath = `/reservations/${await reserve(customer, campaign.id, id)}`;

  await page.goto(reservationPath);
  await logInWithForm(page, 'CUSTOMER');
  await expect(page.getByRole('main')).toContainText(name);
  await page.getByRole('button', { name: 'Çıkış yap' }).click();
  await page.getByRole('link', { name: 'Giriş yap', exact: true }).click();
  await logInWithForm(page, 'ADMIN');

  await expect(page).toHaveURL('/admin/dashboard');
  await expect(page.getByText('Demo Admin')).toBeVisible();
  await expect(page.getByText('Demo Customer')).toHaveCount(0);
  await page.goto(reservationPath);
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
  await expect(page.getByText(name)).toHaveCount(0);
});
