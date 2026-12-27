import { type Locator, type Page, type Route, test } from '@playwright/test';

import { AdminApi, uniqueName } from '../support/admin';
import { ApiClient } from '../support/api';
import { type AdminData, prepareAdminData } from './adminData';
import {
  answerRequest,
  BUSY,
  BUSY_NOTICE,
  type Capture,
  captureInto,
  heading,
  NO_ANSWER,
  problem,
  text,
  UNKNOWN_ID,
} from './capture';

/** The catalogue of documents/Design/AdminScreens.md §8: every screen and state at each width. */
const capture = captureInto('admin');

test.use({
  contextOptions: { reducedMotion: 'reduce' },
  // The date fields follow the language of the browser itself, not the locale of the context.
  launchOptions: { args: ['--lang=tr-TR'] },
});
// In order: some captures change records that others show.
test.describe.configure({ mode: 'default' });

let admin: AdminApi;
let data: AdminData;

test.beforeAll(async () => {
  test.setTimeout(180_000);
  admin = await AdminApi.login();
  data = await prepareAdminData(admin);
});
test.afterAll(() => admin.close());

/** The browser uses the session that prepares the data. */
test.beforeEach(({ context, baseURL }) => signIn(admin.client, context, baseURL));

async function signIn(
  client: ApiClient,
  context: ReturnType<Page['context']>,
  url: string | undefined,
) {
  const cookies = await client.sessionCookies();
  await context.addCookies(cookies.map((cookie) => ({ ...cookie, url: url ?? '' })));
}

const EMPTY = (route: Route) =>
  route.fulfill({ json: { items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 } });
const LOST = (route: Route) => route.abort('connectionreset');

const button =
  (name: string, exact = true) =>
  (page: Page) =>
    page.getByRole('button', { name, exact });
/** Buttons in rows are named "<action>: <record>". */
const firstButton = (action: string) => (page: Page) =>
  page.getByRole('button', { name: `${action}: ` }).first();
const click =
  (target: (page: Page) => Locator, reached: (page: Page) => Locator) => async (page: Page) => {
    await target(page).click();
    return reached(page);
  };

/** Changes one record of a real answer, for states that this stack does not reach by itself. */
const withFirstItem = (change: Record<string, unknown>) => async (route: Route) => {
  const response = await route.fetch();
  const page = (await response.json()) as { items: Record<string, unknown>[] };
  page.items = page.items.map((item, index) => (index === 0 ? { ...item, ...change } : item));
  await route.fulfill({ response, json: page });
};

/** The states of a list that the real backend cannot give at a chosen moment. */
function captureStates(screen: string, path: string, api: string, title: string, empty?: string) {
  const simulated = (answer: (route: Route) => unknown, ready: Capture['ready']) => () => ({
    path,
    ready,
    prepare: answerRequest(api, {}, answer),
  });
  capture(screen, 'loading', simulated(NO_ANSWER, text(`${title} yükleniyor…`)));
  capture(screen, 'busy', simulated(BUSY, text(BUSY_NOTICE)));
  capture(
    screen,
    'error',
    simulated(problem(500, 'INTERNAL_ERROR'), heading(`${title} yüklenemedi`)),
  );
  if (empty !== undefined) {
    capture(screen, 'empty', simulated(EMPTY, heading(empty)));
  }
}

// ---------------------------------------------------------------------------------- overview, shell

const overview = heading('İlgilenilmesi gerekenler');
capture('dashboard', 'numbers', () => ({ path: '/admin/dashboard', ready: overview }));
capture('dashboard', 'focus', () => ({
  path: '/admin/dashboard',
  ready: overview,
  act: (page) => page.getByRole('link', { name: 'Sonucu belirsiz ödeme' }).focus(),
}));
captureStates('dashboard', '/admin/dashboard', '/admin/orders', 'Sayılar');

capture('shell', 'menu-focus', () => ({
  path: '/admin/events?status=PROCESSED',
  ready: heading(/olay$/),
  act: (page) => page.getByRole('link', { name: 'Ödemeler' }).focus(),
}));
capture('shell', 'not-found', () => ({
  path: '/admin/olmayan-sayfa',
  ready: heading('Sayfa bulunamadı'),
}));
capture('shell', 'no-permission', () => ({
  path: '/admin/orders',
  ready: heading('Erişim izni yok'),
  prepare: async (page) => {
    const customer = await ApiClient.login('CUSTOMER');
    await signIn(customer, page.context(), test.info().project.use.baseURL);
    await customer.close();
  },
}));

// ---------------------------------------------------------------------------------- products

capture('products', 'on-sale', () => ({ path: '/admin/products', ready: heading(/^\d+ ürün$/) }));
capture('products', 'search', () => ({
  path: '/admin/products?q=kulak&sort=unitPrice,desc',
  ready: heading(/^Filtreye uyan \d+ ürün$/),
}));
capture('products', 'no-match', () => ({
  path: '/admin/products?q=bisiklet',
  ready: heading('Filtreye uyan ürün yok'),
}));
capture('products', 'next-page', () => ({
  path: '/admin/products',
  ready: heading(/^\d+ ürün$/),
  prepare: answerRequest('/products', { page: '1' }, NO_ANSWER),
  act: click(
    (page) => page.getByRole('link', { name: 'Sonraki sayfa' }),
    text('Satıştaki ürünler yükleniyor…'),
  ),
}));
captureStates('products', '/admin/products', '/products', 'Satıştaki ürünler', 'Satışta ürün yok');
capture('products', 'all', () => ({ path: '/admin/products/all', ready: heading(/^\d+ ürün$/) }));

const createProduct = button('Ürünü oluştur');
capture('product-new', 'form', () => ({ path: '/admin/products/new', ready: createProduct }));
capture('product-new', 'invalid', () => ({
  path: '/admin/products/new',
  ready: createProduct,
  act: async (page) => {
    await page.getByLabel('Ürün adı').fill('Kablosuz Şarj Standı');
    await page.getByLabel('Normal fiyat').fill('1299.90');
    await createProduct(page).click();
    return page.getByText('Ürün kodunu girin.');
  },
}));

async function fillProduct(page: Page, sku: string) {
  await page.getByLabel('Ürün kodu (SKU)').fill(sku);
  await page.getByLabel('Ürün adı').fill('Kablosuz Şarj Standı');
  await page.getByLabel('Açıklama').fill('Telefon ve kulaklık için, 15 W.');
  await page.getByLabel('Normal fiyat').fill('1.299,90');
  await createProduct(page).click();
}

capture('product-new', 'sku-taken', () => ({
  path: '/admin/products/new',
  ready: createProduct,
  act: async (page) => {
    await fillProduct(page, 'FF-SES-101');
    return page.getByText('Bu ürün kodu kayıtlı.');
  },
}));
capture('product-new', 'created', () => ({
  path: '/admin/products/new',
  ready: createProduct,
  act: async (page) => {
    await fillProduct(page, uniqueName('FF-SRJ').replace(' ', '-').toUpperCase());
    return page.getByRole('heading', { name: 'Ürün oluşturuldu' });
  },
}));

const save = button('Değişiklikleri kaydet');
const productPath = () => `/admin/products/${data.product}`;
capture('product-edit', 'on-sale', () => ({ path: productPath(), ready: save }));
capture('product-edit', 'off-sale', () => ({
  path: `/admin/products/${data.productOffSale}`,
  ready: save,
}));
capture('product-edit', 'price-refused', () => ({
  path: productPath(),
  ready: save,
  act: async (page) => {
    await page.getByLabel('Normal fiyat').fill('999');
    await save(page).click();
    return page.getByText('Fiyat, ürünün sona ermemiş bir kampanyadaki');
  },
}));
capture('product-edit', 'outcome-unknown', () => ({
  path: productPath(),
  ready: save,
  prepare: (page) =>
    page.route('**/api/v1/admin/products/*', (route) =>
      route.request().method() === 'PATCH' ? LOST(route) : route.fallback(),
    ),
  act: async (page) => {
    await page.getByLabel('Ürün adı').fill('Kablosuz Kulak Üstü Kulaklık, Siyah');
    await save(page).click();
    return page.getByText('kaydedilip kaydedilmediği bilinmiyor');
  },
}));
capture('product-edit', 'saved', () => ({
  path: `/admin/products/${data.productWithoutDescription}`,
  ready: save,
  act: async (page) => {
    // Another price each time: the form sends nothing without a change.
    const price = page.getByLabel('Normal fiyat');
    await price.fill((await price.inputValue()) === '389,90' ? '394,90' : '389,90');
    await save(page).click();
    return page.getByText('Değişiklikler kaydedildi.');
  },
}));
capture('product-edit', 'not-found', () => ({
  path: `/admin/products/${UNKNOWN_ID}`,
  ready: heading('Ürün bulunamadı'),
}));
capture('product-edit', 'invalid', () => ({
  path: '/admin/products/kulaklik',
  ready: heading('Ürün bağlantısı geçersiz'),
}));
capture('product-edit', 'loading', () => ({
  path: productPath(),
  ready: text('Ürün yükleniyor…'),
  prepare: answerRequest(`/products/${data.product}`, {}, NO_ANSWER),
}));
capture('product-edit', 'error', () => ({
  path: productPath(),
  ready: heading('Ürün yüklenemedi'),
  prepare: answerRequest(`/products/${data.product}`, {}, problem(500, 'INTERNAL_ERROR')),
}));

// ---------------------------------------------------------------------------------- campaigns

/** Campaigns that were opened in this browser before. */
const withRecent = (page: Page) =>
  page.addInitScript(
    (ids) => localStorage.setItem('flashforge:user:recent-campaigns', ids),
    [data.draft, data.scheduledCampaign, data.endedCampaign, data.activeCampaign].join(','),
  );
const activeList = heading(/^\d+ aktif kampanya$/);
capture('campaigns', 'list', () => ({
  path: '/admin/campaigns',
  ready: activeList,
  prepare: withRecent,
  act: (page) => Promise.resolve(page.getByRole('link', { name: 'Kasım Akıllı Ev Haftası' })),
}));
capture('campaigns', 'bad-id', () => ({
  path: '/admin/campaigns',
  ready: activeList,
  act: async (page) => {
    await page.getByLabel('Kampanya kimliği').fill('2e4e47c2');
    await page.getByRole('button', { name: 'Kampanyayı aç' }).click();
    return page.getByText('Kimliğin tamamını girin (36 karakter).');
  },
}));
capture('campaigns', 'recent-error', () => ({
  path: '/admin/campaigns',
  ready: activeList,
  prepare: async (page) => {
    await withRecent(page);
    await answerRequest(
      `/admin/campaigns/${data.draft}`,
      {},
      problem(500, 'INTERNAL_ERROR'),
    )(page);
  },
  act: (page) => Promise.resolve(page.getByText('Yüklenemedi')),
}));
captureStates(
  'campaigns',
  '/admin/campaigns',
  '/campaigns/active',
  'Aktif kampanyalar',
  'Şu anda aktif kampanya yok',
);

const createDraft = button('Taslağı oluştur');
capture('campaign-new', 'form', () => ({ path: '/admin/campaigns/new', ready: createDraft }));
capture('campaign-new', 'invalid', () => ({
  path: '/admin/campaigns/new',
  ready: createDraft,
  act: async (page) => {
    await page.getByLabel('Başlangıç').fill('2027-03-10T09:00');
    await page.getByLabel('Bitiş').fill('2027-03-09T21:00');
    await createDraft(page).click();
    return page.getByText('Bitiş, başlangıçtan sonra olmalı.');
  },
}));
capture('campaign-new', 'created', () => ({
  path: '/admin/campaigns/new',
  ready: createDraft,
  act: async (page) => {
    await page.getByLabel('Kampanya adı').fill('Mart Teknoloji Günleri');
    await page.getByLabel('Başlangıç').fill('2027-03-08T09:00');
    await page.getByLabel('Bitiş').fill('2027-03-12T21:00');
    await createDraft(page).click();
    return page.getByRole('heading', { name: 'Taslak oluşturuldu' });
  },
}));

const manage = (id: string) => `/admin/campaigns/${id}`;
const addProduct = button('Ürün ekle');
const publish = button('Yayınla');
const end = button('Kampanyayı bitir');
const dialog = (page: Page) => page.getByRole('dialog');

capture('campaign', 'draft', () => ({ path: manage(data.draft), ready: publish }));
capture('campaign', 'publish-dialog', () => ({
  path: manage(data.draft),
  ready: publish,
  act: click(publish, dialog),
}));
capture('campaign', 'publish-unsaved', () => ({
  path: manage(data.draft),
  ready: publish,
  act: async (page) => {
    await page.getByLabel('Bitiş').fill('2027-02-15T23:59');
    await publish(page).click();
    return page.getByText('kaydedilmemiş değişiklikler var');
  },
}));
capture('campaign', 'publish-refused', () => ({
  path: manage(data.emptyDraft),
  ready: publish,
  act: async (page) => {
    await publish(page).click();
    await page.getByRole('button', { name: 'Kampanyayı yayınla' }).click();
    return page.getByText('Kampanya yayınlanamadı.');
  },
}));

const searchResults = (page: Page) => page.getByRole('list', { name: 'Bulunan ürünler' });
async function chooseProduct(page: Page) {
  await addProduct(page).click();
  await page.getByLabel('Ürün adı, kodu veya kimliği').fill('kulak');
  await page.getByLabel('Ürün adı, kodu veya kimliği').press('Enter');
  await page.getByRole('button', { name: 'Seç: Kablosuz Kulak Üstü Kulaklık' }).click();
}
const saveOffer = button('Ürünü kaydet');
capture('campaign', 'offer-search', () => ({
  path: manage(data.draft),
  ready: addProduct,
  act: click(addProduct, searchResults),
}));
capture('campaign', 'offer-invalid', () => ({
  path: manage(data.draft),
  ready: addProduct,
  act: async (page) => {
    await chooseProduct(page);
    await page.getByLabel('Kampanya fiyatı').fill('3.999,90');
    await saveOffer(page).click();
    return page.getByText('Kampanya fiyatı normal fiyattan yüksek olamaz.');
  },
}));
capture('campaign', 'offer-saved', () => ({
  path: manage(data.draft),
  ready: addProduct,
  act: async (page) => {
    await chooseProduct(page);
    await page.getByLabel('Kampanya fiyatı').fill('2.599,90');
    await page.getByLabel('Müşteri başına en fazla adet').fill('2');
    await saveOffer(page).click();
    return page.getByText('“Kablosuz Kulak Üstü Kulaklık” kaydedildi.');
  },
}));
capture('campaign', 'draft-saved', () => ({
  path: manage(data.emptyDraft),
  ready: publish,
  act: async (page) => {
    const name = page.getByLabel('Kampanya adı');
    await name.fill(
      (await name.inputValue()) === 'Bahar Haftası' ? 'Bahar Temizliği' : 'Bahar Haftası',
    );
    await save(page).click();
    return page.getByText('Değişiklikler kaydedildi.');
  },
}));

const offerTable = (page: Page) => page.getByRole('table', { name: 'Kampanya ürünleri' });
capture('campaign', 'active', () => ({ path: manage(data.activeCampaign), ready: offerTable }));
capture('campaign', 'end-dialog', () => ({
  path: manage(data.activeCampaign),
  ready: offerTable,
  act: click(end, dialog),
}));
capture('campaign', 'offer-change', () => ({
  path: manage(data.activeCampaign),
  ready: offerTable,
  act: click(firstButton('Değiştir'), saveOffer),
}));
capture('campaign', 'scheduled', () => ({
  path: manage(data.scheduledCampaign),
  ready: offerTable,
}));
capture('campaign', 'ended', () => ({ path: manage(data.endedCampaign), ready: offerTable }));
capture('campaign', 'no-products', () => ({
  path: manage(data.campaignWithoutProducts),
  ready: heading('Gösterilecek ürün yok'),
}));
capture('campaign', 'not-found', () => ({
  path: manage(UNKNOWN_ID),
  ready: heading('Kampanya bulunamadı'),
}));
capture('campaign', 'loading', () => ({
  path: manage(data.draft),
  ready: text('Kampanya yükleniyor…'),
  prepare: answerRequest(manage(data.draft), {}, NO_ANSWER),
}));
capture('campaign', 'error', () => ({
  path: manage(data.draft),
  ready: heading('Kampanya yüklenemedi'),
  prepare: answerRequest(manage(data.draft), {}, problem(500, 'INTERNAL_ERROR')),
}));

// ---------------------------------------------------------------------------------- stock

const stockList = heading(/^\d+ stok kaydı$/);
const stockPath = () => `/admin/inventory?productId=${data.product}`;
const oneStock = heading('Filtreye uyan 1 stok kaydı');
const adjust = firstButton('Stok düzelt');
capture('inventory', 'list', () => ({ path: '/admin/inventory', ready: stockList }));
capture('inventory', 'details', () => ({
  path: stockPath(),
  ready: oneStock,
  act: click(firstButton('Ayrıntılar'), (page) => page.getByRole('term').getByText('Ürün kimliği')),
}));
capture('inventory', 'no-match', () => ({
  path: `/admin/inventory?productId=${UNKNOWN_ID}`,
  ready: heading('Filtreye uyan stok kaydı yok'),
}));
captureStates(
  'inventory',
  '/admin/inventory',
  '/admin/inventory',
  'Stok kayıtları',
  'Henüz stok kaydı yok',
);

async function fillAdjustment(page: Page, choice: string, quantity: string) {
  await adjust(page).click();
  await page.getByLabel(choice).check();
  await page.getByLabel('Adet').fill(quantity);
  await page.getByLabel('Gerekçe').fill('Sayım farkı: depo sayımı 27.12.2026');
}
const submitAdjustment = button('Stoğu düzelt');
/** Answers only the adjustment; the list behind the dialog stays real. */
const answerAdjustment = (answer: (route: Route) => unknown) => (page: Page) =>
  page.route('**/api/v1/admin/inventory/*/adjustments', answer);

capture('stock-dialog', 'open', () => ({
  path: stockPath(),
  ready: oneStock,
  act: async (page) => {
    await fillAdjustment(page, 'Stok ekle', '25');
    return page.getByText(/Eldeki stok \d+ iken \d+ olur\./);
  },
}));
capture('stock-dialog', 'invalid', () => ({
  path: stockPath(),
  ready: oneStock,
  act: async (page) => {
    await adjust(page).click();
    await submitAdjustment(page).click();
    return page.getByText('Gerekçeyi girin.');
  },
}));
capture('stock-dialog', 'conflict', () => ({
  path: stockPath(),
  ready: oneStock,
  act: async (page) => {
    await fillAdjustment(page, 'Stok düş', '9999');
    await submitAdjustment(page).click();
    return page.getByText('Bu kadar düşülemez');
  },
}));
capture('stock-dialog', 'repeating', () => ({
  path: stockPath(),
  ready: oneStock,
  prepare: answerAdjustment(BUSY),
  act: async (page) => {
    await fillAdjustment(page, 'Stok ekle', '25');
    await submitAdjustment(page).click();
    return page.getByText(BUSY_NOTICE);
  },
}));
capture('stock-dialog', 'outcome-unknown', () => ({
  path: stockPath(),
  ready: oneStock,
  prepare: answerAdjustment(LOST),
  act: async (page) => {
    await fillAdjustment(page, 'Stok ekle', '25');
    await submitAdjustment(page).click();
    return page.getByRole('button', { name: 'Yeniden dene' });
  },
}));
capture('inventory', 'adjusted', () => ({
  path: stockPath(),
  ready: oneStock,
  act: async (page) => {
    await fillAdjustment(page, 'Stok ekle', '1');
    await submitAdjustment(page).click();
    return page.getByText('stoğu 1 adet artırıldı');
  },
}));

// ---------------------------------------------------------------------------------- records

const details = firstButton('Ayrıntılar');
const openFilters = async (page: Page) => {
  const toggle = page.getByRole('button', { name: 'Filtreler' });
  if (await toggle.isVisible()) {
    await toggle.click();
  }
};
/** The list, a filter in use, no match, wrong input, and the simulated states. */
function captureRecords(screen: string, noun: string, title: string, filter: string, id: string) {
  const path = `/admin/${screen}`;
  const found = heading(new RegExp(`^Filtreye uyan \\d+ ${noun}$`));
  capture(screen, 'list', () => ({ path, ready: heading(new RegExp(`^\\d+ ${noun}$`)) }));
  capture(screen, 'filtered', () => ({
    path: `${path}?${filter}`,
    ready: found,
    act: openFilters,
  }));
  capture(screen, 'details', () => ({
    path: `${path}?${filter}`,
    ready: found,
    act: click(details, text(id)),
  }));
  capture(screen, 'no-match', () => ({
    path: `${path}?createdFrom=2020-01-01T00:00:00Z&createdTo=2020-01-02T00:00:00Z`,
    ready: heading(`Filtreye uyan ${noun} yok`),
  }));
  captureStates(screen, path, path, title, `Henüz ${noun} yok`);
}
captureRecords(
  'reservations',
  'rezervasyon',
  'Rezervasyonlar',
  'status=ACTIVE',
  'Rezervasyon kimliği',
);
captureRecords('orders', 'sipariş', 'Siparişler', 'status=PAYMENT_FAILED', 'Sipariş kimliği');
captureRecords('payments', 'ödeme', 'Ödemeler', 'status=UNKNOWN', 'Ödeme kimliği');
captureRecords('events', 'olay', 'Olaylar', 'status=PROCESSED&eventType=OrderCreated', 'İçerik');

capture('orders', 'filter-invalid', () => ({
  path: '/admin/orders',
  ready: heading(/^\d+ sipariş$/),
  act: async (page) => {
    await openFilters(page);
    await page.getByLabel('Müşteri kimliği').fill('c35e9d4e');
    await page.getByLabel('Oluşturulma, başlangıç').fill('2026-12-27T10:00');
    await page.getByLabel('Oluşturulma, bitiş (hariç)').fill('2026-12-26T10:00');
    await button('Filtrele')(page).click();
    return page.getByText('Kimliğin tamamını girin (36 karakter).');
  },
}));
capture('orders', 'past-end', () => ({
  path: '/admin/orders?page=999',
  ready: heading('Bu sayfada kayıt yok'),
}));
/** This stack needs 15 minutes for a real overdue payment, so the times of one are moved back. */
capture('payments', 'overdue', () => ({
  path: `/admin/payments?orderId=${data.unknownOrder}`,
  ready: (page) => page.getByText('Gecikmiş', { exact: true }),
  prepare: answerRequest(
    '/admin/payments',
    {},
    withFirstItem({
      createdAt: '2026-12-27T06:00:00Z',
      authorizationStartedAt: '2026-12-27T06:00:01Z',
      reconcileDeadlineAt: '2026-12-27T06:15:01Z',
      nextReconcileAt: '2026-12-27T06:21:40Z',
      updatedAt: '2026-12-27T06:16:40Z',
      reconcileAttempts: 7,
      lastReconcileError: 'PaymentProviderTimeout: no answer within 3 s',
    }),
  ),
  act: click(details, text('Son mutabakat hatası')),
}));
/** The handlers of this stack do not fail, so the outcome of one event is replaced. */
capture('events', 'dead-letter', () => ({
  path: '/admin/events?eventType=OrderCreated',
  ready: (page) => page.getByRole('cell').getByText('İşlenemedi'),
  prepare: answerRequest(
    '/admin/events',
    {},
    withFirstItem({
      status: 'DEAD_LETTER',
      attemptCount: 10,
      processedAt: null,
      lastError: 'DataAccessResourceFailureException: SQLSTATE 08006',
    }),
  ),
  act: click(details, text('Son hata')),
}));
