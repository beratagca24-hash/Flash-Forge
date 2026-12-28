import type { Page } from '@playwright/test';

import { uniqueName } from '../support/admin';
import { sql } from '../support/database';
import { logInWithForm } from '../support/login';
import { order, ordersOf, paymentOf, reserve, stockOf } from '../support/records';
import { expect, test } from '../support/test';

const menu = (page: Page) => page.getByRole('navigation', { name: 'Yönetim menüsü' });

/** Opens a list from the menu and narrows it down to the records of one test. */
async function openList(page: Page, name: string, filter: string, value: string) {
  await menu(page).getByRole('link', { name, exact: true }).click();
  await expect(page.getByRole('heading', { level: 1, name, exact: true })).toBeVisible();
  const filters = page.getByRole('region', { name: 'Filtreler' });
  await filters.getByLabel(filter).fill(value);
  await filters.getByRole('button', { name: 'Filtrele' }).click();
}

test('an administrator logs in and finds a purchase in every list', async ({
  page,
  admin,
  customer,
  createSale,
}) => {
  const { campaign, products } = await createSale({ stock: 7 });
  const product = products[0]!;
  const reservationId = await reserve(customer, campaign.id, product.id, 2);
  const orderId = await order(admin, customer, reservationId, 'SUCCEEDED');
  const { orderNumber } = (await ordersOf(admin, reservationId))[0]!;
  const { paymentAttemptId } = await paymentOf(admin, orderId);
  const row = (table: string, text: string) =>
    page.getByRole('table', { name: table }).getByRole('row').filter({ hasText: text });

  await page.goto('/login');
  await logInWithForm(page, 'ADMIN');
  await expect(page).toHaveURL('/admin/dashboard');
  await expect(page.getByRole('heading', { level: 1, name: 'Genel bakış' })).toBeVisible();
  // The purchase of this test makes sure that none of them is zero.
  for (const card of ['Onaylanan sipariş', 'Aktif kampanya', 'Satıştaki ürün']) {
    await expect(page.getByRole('link', { name: new RegExp(`^${card} [1-9]`) })).toBeVisible();
  }

  await openList(page, 'Rezervasyonlar', 'Ürün kimliği', product.id);
  await expect(page.getByRole('heading', { name: 'Filtreye uyan 1 rezervasyon' })).toBeVisible();
  await expect(row('Rezervasyonlar', reservationId.slice(0, 8))).toContainText('Onaylandı');

  await openList(page, 'Siparişler', 'Rezervasyon kimliği', reservationId);
  await expect(page.getByRole('heading', { name: 'Filtreye uyan 1 sipariş' })).toBeVisible();
  await expect(row('Siparişler', orderNumber)).toContainText('Onaylandı');
  await expect(row('Siparişler', orderNumber)).toContainText('₺1.799,80');

  await openList(page, 'Ödemeler', 'Sipariş kimliği', orderId);
  await expect(page.getByRole('heading', { name: 'Filtreye uyan 1 ödeme' })).toBeVisible();
  await expect(row('Ödemeler', paymentAttemptId.slice(0, 8))).toContainText('Başarılı');

  await openList(page, 'Olaylar', 'Kayıt kimliği', orderId);
  await expect(page.getByRole('heading', { name: /^Filtreye uyan [1-9]\d* olay$/ })).toBeVisible();
  await expect(row('Olaylar', 'İşlendi').first()).toBeVisible();

  await openList(page, 'Stok', 'Ürün kimliği', product.id);
  await expect(page.getByRole('heading', { name: 'Filtreye uyan 1 stok kaydı' })).toBeVisible();
  await expect(row('Stok kayıtları', product.name)).toContainText('5');

  await openList(page, 'Ürünler', 'Ürün adı veya kodu', product.name);
  await expect(row('Satıştaki ürünler', product.name)).toContainText('₺1.299,90');

  await menu(page).getByRole('link', { name: 'Kampanyalar', exact: true }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Kampanyalar' })).toBeVisible();
  await expect(row('Kampanyalar', campaign.name)).toContainText('Aktif');
});

test('a list is filtered and sorted, and its address keeps both', async ({
  adminPage: page,
  admin,
  customer,
  createSale,
}) => {
  const { campaign, products } = await createSale({ stock: 5 }, { stock: 5 }, { stock: 5 });
  const reservations: string[] = [];
  for (const { id } of products) {
    reservations.push(await reserve(customer, campaign.id, id));
  }
  await order(admin, customer, reservations[1]!, 'SUCCEEDED');
  const [oldest, ordered, newest] = reservations as [string, string, string];
  const names = (ids: string[]) => ids.map((id) => `Ayrıntılar: ${id}`);
  const rows = page.getByRole('button', { name: /^Ayrıntılar: / });
  const expectRows = async (ids: string[]) => {
    await expect(rows).toHaveCount(ids.length);
    for (const [index, name] of names(ids).entries()) {
      await expect(rows.nth(index)).toHaveAccessibleName(name);
    }
  };

  await page.goto('/admin/reservations');
  const filters = page.getByRole('region', { name: 'Filtreler' });
  await filters.getByLabel('Kampanya kimliği').fill(campaign.id);
  await filters.getByRole('button', { name: 'Filtrele' }).click();
  await expectRows([newest, ordered, oldest]);

  const created = page.getByRole('columnheader', { name: 'Oluşturulma' });
  await expect(created).toHaveAttribute('aria-sort', 'descending');
  await created.getByRole('button').click();
  await expect(created).toHaveAttribute('aria-sort', 'ascending');
  await expectRows([oldest, ordered, newest]);

  await filters.getByLabel('Durum').selectOption({ label: 'Aktif' });
  await filters.getByRole('button', { name: 'Filtrele' }).click();
  await expectRows([oldest, newest]);
  await expect(page).toHaveURL(/status=ACTIVE/);
  await expect(page).toHaveURL(/sort=createdAt(,|%2C)asc/);

  await page.reload();
  await expectRows([oldest, newest]);
  await page.getByRole('link', { name: 'Filtreleri temizle' }).click();
  await expect(filters.getByLabel('Kampanya kimliği')).toHaveValue('');
  await expect(page).not.toHaveURL(/campaignId/);
});

test('an administrator brings a new product on sale and ends the campaign', async ({
  adminPage: page,
  page: visitorPage,
  admin,
}) => {
  const product = uniqueName('Panelden Ürün');
  const campaign = uniqueName('Panelden Kampanya');

  await page.goto('/admin/products/new');
  await page.getByLabel('Ürün kodu (SKU)').fill(`E2E-${product.slice(-8)}`);
  await page.getByLabel('Ürün adı').fill(product);
  await page.getByLabel('Açıklama').fill('Tarayıcı testinin ürünü.');
  await page.getByLabel('Normal fiyat').fill('1.299,90');
  await page.getByRole('button', { name: 'Ürünü oluştur' }).click();
  await expect(page.getByRole('heading', { name: 'Ürün oluşturuldu' })).toBeVisible();

  await page.getByRole('link', { name: 'Stok ekle' }).click();
  await page.getByRole('button', { name: `Stok düzelt: ${product}` }).click();
  const stockDialog = page.getByRole('dialog', { name: 'Stok düzelt' });
  await stockDialog.getByLabel('Adet').fill('12');
  await stockDialog.getByLabel('Gerekçe').fill('İlk teslimat');
  await stockDialog.getByRole('button', { name: 'Stoğu düzelt' }).click();
  await expect(page.getByText(`“${product}” stoğu 12 adet artırıldı.`)).toBeVisible();
  const productId = new URL(page.url()).searchParams.get('productId') ?? '';
  expect(await stockOf(admin, productId)).toEqual({ onHand: 12, reserved: 0, available: 12 });

  await page.goto('/admin/campaigns/new');
  await page.getByLabel('Kampanya adı').fill(campaign);
  await page.getByLabel('Başlangıç').fill(localTime(-1));
  await page.getByLabel('Bitiş').fill(localTime(24));
  await page.getByRole('button', { name: 'Taslağı oluştur' }).click();
  await expect(page.getByRole('heading', { name: 'Taslak oluşturuldu' })).toBeVisible();
  // A draft is in the list of campaigns.
  await page.goto('/admin/campaigns?effectiveStatus=DRAFT');
  const listed = page.getByRole('row').filter({ hasText: campaign });
  await expect(listed).toContainText('Taslak');
  await listed.getByRole('link', { name: `Yönet: ${campaign}` }).click();
  await expect(page.getByRole('heading', { level: 1, name: campaign })).toBeVisible();
  const campaignId = new URL(page.url()).pathname.split('/').at(-1) ?? '';

  await page.getByRole('button', { name: 'Ürün ekle' }).click();
  const offerDialog = page.getByRole('dialog', { name: 'Kampanyaya ürün ekle' });
  await offerDialog.getByLabel('Ürün adı, kodu veya kimliği').fill(product);
  await offerDialog.getByRole('button', { name: 'Ara' }).click();
  await offerDialog.getByRole('button', { name: `Seç: ${product}` }).click();
  await offerDialog.getByLabel('Kampanya fiyatı').fill('899,90');
  await offerDialog.getByLabel(/^Müşteri başına en fazla adet/).fill('2');
  await offerDialog.getByRole('button', { name: 'Ürünü kaydet' }).click();
  await expect(page.getByText(`“${product}” kaydedildi.`)).toBeVisible();

  // Before it is published, nobody else can see it.
  await visitorPage.goto(`/campaigns/${campaignId}`);
  await expect(visitorPage.getByRole('heading', { level: 1 })).toBeVisible();
  await expect(visitorPage.getByText(campaign)).toHaveCount(0);

  await page.getByRole('button', { name: 'Yayınla', exact: true }).click();
  await page
    .getByRole('dialog', { name: 'Kampanya yayınlansın mı?' })
    .getByRole('button', { name: 'Kampanyayı yayınla' })
    .click();
  await expect(page.getByText('Kampanya yayınlandı.')).toBeVisible();
  await visitorPage.reload();
  await expect(visitorPage.getByRole('heading', { level: 1, name: campaign })).toBeVisible();
  await expect(visitorPage.getByRole('main')).toContainText('₺899,90');
  await expect(visitorPage.getByRole('main')).toContainText('Müşteri başına en fazla 2 adet');
  const reserveLink = visitorPage.getByRole('link', { name: `${product}: Giriş yap ve rezerve et` });
  await expect(reserveLink).toBeVisible();

  await page.getByRole('button', { name: 'Kampanyayı bitir' }).click();
  await page
    .getByRole('dialog', { name: 'Kampanya bitirilsin mi?' })
    .getByRole('button', { name: 'Kampanyayı bitir' })
    .click();
  await expect(page.getByText('Kampanya bitirildi.')).toBeVisible();
  await visitorPage.reload();
  await expect(visitorPage.getByText('Kampanya fiyatları artık geçerli değil.')).toBeVisible();
  await expect(reserveLink).toHaveCount(0);

  await page.goto('/admin/campaigns?effectiveStatus=ENDED');
  await expect(listed).toContainText('Sona erdi');
});

test('an administrator lets an event that was given up be processed again', async ({
  adminPage: page,
  admin,
  customer,
  createSale,
}) => {
  const { campaign, products } = await createSale({ stock: 5 });
  const reservationId = await reserve(customer, campaign.id, products[0]!.id, 2);
  const orderId = await order(admin, customer, reservationId, 'SUCCEEDED');
  // As after ten failed attempts, which would take more than half an hour.
  const changed = await sql(
    `UPDATE outbox_events
        SET status = 'DEAD_LETTER', attempt_count = 10, processed_at = NULL, last_error = 'Browser test'
      WHERE event_type = 'OrderCreated' AND aggregate_id = '${orderId}' AND status = 'PROCESSED'`,
  );
  expect(changed).toContain('UPDATE 1');

  await page.goto(`/admin/events?status=DEAD_LETTER&aggregateId=${orderId}`);
  await expect(page.getByRole('heading', { name: 'Filtreye uyan 1 olay' })).toBeVisible();
  await page.getByRole('button', { name: /^Ayrıntılar: / }).click();
  await page.getByRole('button', { name: 'Yeniden işle' }).click();
  const dialog = page.getByRole('dialog', { name: 'Olay yeniden işlensin mi?' });
  await dialog.getByRole('button', { name: 'Yeniden işle' }).click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(page.getByRole('heading', { name: 'Filtreye uyan olay yok' })).toBeVisible();

  const events = () =>
    admin.client.get<{ items: { status: string }[] }>(
      `/admin/events?eventType=OrderCreated&aggregateId=${orderId}`,
    );
  await expect
    .poll(async () => (await events()).items.map(({ status }) => status), { timeout: 30_000 })
    .toEqual(['PROCESSED']);
  // Its effect was there already and is not applied a second time.
  expect(await paymentOf(admin, orderId)).toMatchObject({ status: 'SUCCEEDED' });
  expect(await stockOf(admin, products[0]!.id)).toEqual({ onHand: 3, reserved: 0, available: 3 });
});

/** For a datetime-local field, in the time zone that playwright.config.ts gives the browser. */
function localTime(hoursFromNow: number): string {
  return new Date(Date.now() + hoursFromNow * 3_600_000)
    .toLocaleString('sv-SE', { timeZone: 'Europe/Istanbul' })
    .slice(0, 16)
    .replace(' ', 'T');
}
