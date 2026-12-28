import { type BrowserContext, type Page, type Route, test } from '@playwright/test';

import { AdminApi } from '../support/admin';
import { ApiClient } from '../support/api';
import {
  answerRequest,
  BUSY,
  BUSY_NOTICE,
  captureInto,
  heading,
  installClock,
  jumpAhead,
  NO_ANSWER,
  problem,
  text,
  UNKNOWN_ID,
} from './capture';
import { type CheckoutData, prepareCheckoutData } from './checkoutData';

/** The catalogue of documents/Design/StorefrontScreens.md §10: every state of the purchase. */
const capture = captureInto('checkout');
const MINUTE = 60_000;

test.use({ contextOptions: { reducedMotion: 'reduce' } });
test.describe.configure({ mode: 'default' });

let admin: AdminApi;
let customer: ApiClient;
let data: CheckoutData;

test.beforeAll(async () => {
  test.setTimeout(180_000);
  admin = await AdminApi.login();
  customer = await ApiClient.login('CUSTOMER');
  data = await prepareCheckoutData(admin, customer);
});
test.afterAll(async () => {
  await customer.close();
  await admin.close();
});
test.beforeEach(({ context }) => signIn(context, customer));

async function signIn(context: BrowserContext, client: ApiClient) {
  const url = test.info().project.use.baseURL ?? '';
  const cookies = await client.sessionCookies();
  await context.addCookies(cookies.map((cookie) => ({ ...cookie, url })));
}

/** A full page with orders in every state; this stack has only a few. */
const LISTED_ORDERS = Array.from({ length: 10 }, (_, index) => ({
  orderId: `00000000-0000-4000-8000-${String(index).padStart(12, '0')}`,
  orderNumber: `FF-2026-${String(1042 - index * 7).padStart(6, '0')}`,
  status: ['PENDING_PAYMENT', 'CONFIRMED', 'CONFIRMED', 'PAYMENT_FAILED'][index % 4],
  totalAmount: ['1199.90', '12499.00', '349.50'][index % 3],
  currency: 'TRY',
  createdAt: new Date(Date.UTC(2026, 11, 27 - index, 16, 43 - index)).toISOString(),
}));
const LOST = (route: Route) => route.abort('connectionreset');
/** Changes fields of a real answer, for states that this stack does not reach at a chosen moment. */
const withFields = (change: Record<string, unknown>) => async (route: Route) => {
  const response = await route.fetch();
  const body = (await response.json()) as Record<string, unknown>;
  await route.fulfill({ response, json: { ...body, ...change } });
};

// ------------------------------------------------------------------------------------------ offers

const HEADPHONES = 'Kablosuz Kulak Üstü Kulaklık';
const WATCH = 'Akıllı Spor Saati';
const RADIO = 'Retro Masa Radyosu';
const button = (product: string, name = 'Rezerve et') => (page: Page) =>
  page.getByRole('button', { name: `${product}: ${name}` });
const campaignPath = () => `/campaigns/${data.campaign}`;
const reserve = (product: string, quantity: string) => async (page: Page) => {
  await page.getByRole('textbox', { name: `${product}: Adet` }).fill(quantity);
  await button(product)(page).click();
};

capture('offers', 'customer', () => ({ path: campaignPath(), ready: button(HEADPHONES) }));
capture('offers', 'anonymous', () => ({
  path: campaignPath(),
  ready: (page) => page.getByRole('link', { name: `${WATCH}: Giriş yap ve rezerve et` }),
  prepare: (page) => page.context().clearCookies(),
}));
capture('offers', 'admin', () => ({
  path: campaignPath(),
  ready: text('Bu hesapla rezervasyon yapılamaz.'),
  prepare: (page) => signIn(page.context(), admin.client),
}));
capture('offers', 'session-error', () => ({
  path: campaignPath(),
  ready: text('Oturum bilgisi alınamadığı için'),
  prepare: answerRequest('/auth/me', {}, problem(500, 'INTERNAL_ERROR')),
}));
capture('offers', 'login-return', () => ({
  path: campaignPath(),
  ready: (page) => page.getByRole('link', { name: `${WATCH}: Giriş yap ve rezerve et` }),
  prepare: (page) => page.context().clearCookies(),
  act: async (page) => {
    await page.getByRole('link', { name: `${WATCH}: Giriş yap ve rezerve et` }).click();
    return page.getByLabel('E-posta');
  },
}));
capture('offers', 'invalid', () => ({
  path: campaignPath(),
  ready: button(WATCH),
  act: async (page) => {
    await reserve(WATCH, '7')(page);
    return page.getByText('1 ile 4 arasında bir tam sayı girin.');
  },
}));
capture('offers', 'focus', () => ({
  path: campaignPath(),
  ready: button(WATCH),
  act: async (page) => {
    await page.getByRole('textbox', { name: `${WATCH}: Adet` }).focus();
    await page.keyboard.press('Tab');
  },
}));

const reserving = (
  product: string,
  quantity: string,
  answer: ((route: Route) => unknown) | undefined,
  reached: string,
) => ({
  path: campaignPath(),
  ready: button(product),
  prepare: async (page: Page) => {
    // Each width is a new visit; "come-back" shows what a tab remembers.
    await page.addInitScript(() => sessionStorage.clear());
    if (answer) {
      await answerRequest('/reservations', {}, answer)(page);
    }
  },
  act: async (page: Page) => {
    await reserve(product, quantity)(page);
    return page.getByText(reached);
  },
});
capture('offers', 'sending', () => reserving(HEADPHONES, '2', NO_ANSWER, 'Rezerve ediliyor…'));
capture('offers', 'busy', () => reserving(HEADPHONES, '2', BUSY, BUSY_NOTICE));
capture('offers', 'unknown', () =>
  reserving(HEADPHONES, '2', LOST, 'ikinci bir rezervasyon oluşmaz.'),
);
capture('offers', 'come-back', () => ({
  path: campaignPath(),
  prepare: answerRequest('/reservations', {}, LOST),
  act: async (page) => {
    // The second and third width find the action of the first one.
    if (await button(HEADPHONES)(page).isVisible()) {
      await reserve(HEADPHONES, '2')(page);
      await page.getByText('ikinci bir rezervasyon oluşmaz').waitFor();
      await page.reload();
    }
    return page.getByText('2 adetlik önceki isteğinizin sonucu alınamadı.');
  },
  ready: (page) => page.getByRole('button', { name: new RegExp(`^${HEADPHONES}: (Rez|Yen)`) }),
}));
capture('offers', 'limit', () =>
  reserving(WATCH, '2', undefined, 'Bu adetle müşteri sınırı aşılıyor.'),
);
capture('offers', 'sold-out', () => reserving(RADIO, '2', undefined, 'Stokta 2 adet yok.'));
capture('offers', 'unexpected', () =>
  reserving(HEADPHONES, '1', problem(500, 'INTERNAL_ERROR'), 'Beklenmeyen bir sorun oluştu.'),
);
capture('offers', 'campaign-over', () => ({
  path: campaignPath(),
  ready: button(HEADPHONES),
  prepare: answerRequest('/reservations', {}, problem(409, 'CAMPAIGN_NOT_ACTIVE')),
  act: async (page) => {
    const api = `**/api/v1/campaigns/${data.campaign}`;
    await page.route(api, withFields({ effectiveStatus: 'ENDED' }));
    await button(HEADPHONES)(page).click();
    await page.getByText('Sona erdi').waitFor();
    await page.unroute(api);
    return page.getByText(`Rezervasyon yapılmadı: ${HEADPHONES}`);
  },
}));

// ------------------------------------------------------------------------------------- reservation

const reservationPath = () => `/reservations/${data.reservation}`;
const confirm = (page: Page) => page.getByRole('button', { name: 'Siparişi onayla' });
const reserved = async (page: Page) => {
  await page.getByRole('link', { name: WATCH }).waitFor();
};
const ordering = (answer: (route: Route) => unknown, reached: string) => () => ({
  path: reservationPath(),
  ready: confirm,
  prepare: answerRequest('/orders', {}, answer),
  act: async (page: Page) => {
    await reserved(page);
    await confirm(page).click();
    return page.getByText(reached);
  },
});

capture('reservation', 'active', () => ({
  path: reservationPath(),
  ready: confirm,
  act: reserved,
}));
capture('reservation', 'focus', () => ({
  path: reservationPath(),
  ready: confirm,
  act: async (page) => {
    await reserved(page);
    await confirm(page).focus();
  },
}));
const afterTime = (left: number, reached: string) => () => ({
  path: reservationPath(),
  ready: confirm,
  prepare: installClock,
  act: async (page: Page) => {
    await reserved(page);
    const { expiresAt } = await customer.get<{ expiresAt: string }>(reservationPath());
    // From the real time: the clock of the page is still ahead after the previous width.
    await jumpAhead(page, Date.parse(expiresAt) - Date.now() - left);
    return page.getByText(reached).first();
  },
});
capture('reservation', 'last-minute', afterTime(42_000, 'Son bir dakika.'));
capture(
  'reservation',
  'time-over',
  afterTime(-5_000, 'Onay süresi bitti'),
);
capture('reservation', 'sending', ordering(NO_ANSWER, 'Sipariş oluşturuluyor…'));
capture('reservation', 'busy', ordering(BUSY, BUSY_NOTICE));
capture('reservation', 'unknown', ordering(LOST, 'Siparişin oluşup oluşmadığı bilinmiyor.'));
capture(
  'reservation',
  'refused',
  () => ({
    path: reservationPath(),
    ready: confirm,
    prepare: answerRequest('/orders', {}, problem(409, 'RESERVATION_EXPIRED')),
    act: async (page) => {
      await reserved(page);
      // The page reads the reservation again after the refusal.
      const api = `**/api/v1${reservationPath()}`;
      await page.route(api, withFields({ status: 'EXPIRED' }));
      await confirm(page).click();
      await heading('Rezervasyonun süresi doldu')(page).waitFor();
      await page.unroute(api);
      return page.getByText('sipariş oluşturulmadı').first();
    },
  }),
);
capture('reservation', 'expired', () => ({
  path: reservationPath(),
  ready: heading('Rezervasyonun süresi doldu'),
  prepare: answerRequest(reservationPath(), {}, withFields({ status: 'EXPIRED' })),
  act: reserved,
}));
capture('reservation', 'ordered', () => ({
  path: `/reservations/${data.orderedReservation}`,
  ready: heading('Bu rezervasyon siparişe dönüştü'),
}));
capture('reservation', 'confirmed', () => ({
  path: `/reservations/${data.confirmedReservation}`,
  ready: heading('Sipariş onaylandı'),
}));
capture('reservation', 'released', () => ({
  path: `/reservations/${data.releasedReservation}`,
  ready: heading('Ödeme tamamlanamadı, ücret alınmadı'),
}));
capture('reservation', 'without-product', () => ({
  path: reservationPath(),
  ready: text('Bu ürün artık mağazada listelenmiyor'),
  prepare: (page) => page.route('**/api/v1/products/*', problem(404, 'PRODUCT_NOT_FOUND')),
}));
capture('reservation', 'not-found', () => ({
  path: `/reservations/${UNKNOWN_ID}`,
  ready: heading('Rezervasyon bulunamadı'),
}));
capture('reservation', 'invalid', () => ({
  path: '/reservations/42',
  ready: heading('Rezervasyon bağlantısı geçersiz'),
}));
capture('reservation', 'loading', () => ({
  path: reservationPath(),
  ready: text('Rezervasyon yükleniyor…'),
  prepare: answerRequest(reservationPath(), {}, NO_ANSWER),
}));
capture('reservation', 'error', () => ({
  path: reservationPath(),
  ready: heading('Rezervasyon yüklenemedi'),
  prepare: answerRequest(reservationPath(), {}, problem(500, 'INTERNAL_ERROR')),
}));

// ------------------------------------------------------------------------------------------- order

const orderPath = (id: string) => `/orders/${id}`;
const lastProduct = async (page: Page) => {
  await page.getByRole('region', { name: 'Sipariş edilen ürün' }).getByRole('link').waitFor();
};
const pending = (page: Page) =>
  answerRequest(
    orderPath(data.succeededOrder),
    {},
    withFields({ status: 'PENDING_PAYMENT', paymentStatus: 'PENDING' }),
  )(page);

capture('order', 'succeeded', () => ({
  path: orderPath(data.succeededOrder),
  ready: heading('Sipariş onaylandı'),
  act: lastProduct,
}));
capture('order', 'failed', () => ({
  path: orderPath(data.failedOrder),
  ready: heading('Ödeme tamamlanamadı, ücret alınmadı'),
  act: lastProduct,
}));
capture('order', 'voided', () => ({
  path: orderPath(data.failedOrder),
  ready: heading('Ödeme tamamlanamadı, ücret alınmadı'),
  prepare: answerRequest(orderPath(data.failedOrder), {}, withFields({ paymentStatus: 'VOIDED' })),
  act: lastProduct,
}));
capture('order', 'unknown', () => ({
  path: orderPath(data.unknownOrder),
  ready: heading('Ödeme doğrulanıyor'),
  act: lastProduct,
}));
capture('order', 'pending', () => ({
  path: orderPath(data.succeededOrder),
  ready: heading('Ödeme işleniyor'),
  prepare: pending,
  act: lastProduct,
}));
capture('order', 'still-pending', () => ({
  path: orderPath(data.succeededOrder),
  ready: heading('Ödeme işleniyor'),
  prepare: async (page) => {
    await pending(page);
    await page.clock.install();
  },
  act: async (page) => {
    await lastProduct(page);
    await page.clock.fastForward(4 * MINUTE);
    return page.getByRole('button', { name: 'Yenile' });
  },
}));
capture('order', 'stale', () => ({
  path: orderPath(data.unknownOrder),
  ready: heading('Ödeme doğrulanıyor'),
  act: async (page) => {
    await lastProduct(page);
    const api = '**/api/v1/orders/*';
    await page.route(api, problem(500, 'INTERNAL_ERROR'));
    await page.getByRole('button', { name: 'Yenile' }).click();
    await page.getByText('Bilgiler güncellenemedi').waitFor();
    await page.unroute(api);
  },
}));
capture('order', 'not-found', () => ({
  path: orderPath(UNKNOWN_ID),
  ready: heading('Sipariş bulunamadı'),
}));
capture('order', 'invalid', () => ({
  path: '/orders/FF-2026-000001',
  ready: heading('Sipariş bağlantısı geçersiz'),
}));
capture('order', 'loading', () => ({
  path: orderPath(data.succeededOrder),
  ready: text('Sipariş yükleniyor…'),
  prepare: answerRequest(orderPath(data.succeededOrder), {}, NO_ANSWER),
}));
capture('order', 'busy', () => ({
  path: orderPath(data.succeededOrder),
  ready: text(BUSY_NOTICE),
  prepare: answerRequest(orderPath(data.succeededOrder), {}, BUSY),
}));
capture('order', 'error', () => ({
  path: orderPath(data.succeededOrder),
  ready: heading('Sipariş yüklenemedi'),
  prepare: answerRequest(orderPath(data.succeededOrder), {}, problem(500, 'INTERNAL_ERROR')),
}));

// ------------------------------------------------------------------------------------------ orders

const ORDERS = '/orders';
capture('my-orders', 'list', () => ({ path: ORDERS, ready: heading(/^\d+ sipariş$/) }));
capture('my-orders', 'pages', () => ({
  path: `${ORDERS}?page=2`,
  ready: heading('24 sipariş'),
  prepare: answerRequest(
    ORDERS,
    {},
    withFields({ items: LISTED_ORDERS, page: 1, totalElements: 24, totalPages: 3 }),
  ),
}));
capture('my-orders', 'focus', () => ({
  path: ORDERS,
  ready: heading(/^\d+ sipariş$/),
  act: (page) => page.getByRole('link', { name: /^FF-/ }).first().focus(),
}));
capture('my-orders', 'empty', () => ({
  path: ORDERS,
  ready: heading('Henüz siparişiniz yok'),
  prepare: answerRequest(ORDERS, {}, withFields({ items: [], totalElements: 0, totalPages: 0 })),
}));
capture('my-orders', 'loading', () => ({
  path: ORDERS,
  ready: text('Siparişler yükleniyor…'),
  prepare: answerRequest(ORDERS, {}, NO_ANSWER),
}));
capture('my-orders', 'busy', () => ({
  path: ORDERS,
  ready: text(BUSY_NOTICE),
  prepare: answerRequest(ORDERS, {}, BUSY),
}));
capture('my-orders', 'error', () => ({
  path: ORDERS,
  ready: heading('Siparişler yüklenemedi'),
  prepare: answerRequest(ORDERS, {}, problem(500, 'INTERNAL_ERROR')),
}));
