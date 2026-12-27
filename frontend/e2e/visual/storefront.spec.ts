import { expect, type Locator, type Page, type Route, test } from '@playwright/test';

import { AdminApi } from '../support/admin';
import { account } from '../support/api';
import { type DemoData, endActiveCampaigns, prepareCampaigns, prepareProducts } from './demoData';

/** The catalogue of documents/Design/StorefrontScreens.md §6: every screen and state at each width. */
const VIEWPORTS = [
  { width: 360, height: 800 },
  { width: 768, height: 1024 },
  { width: 1280, height: 800 },
];
const HOUR = 3_600_000;
const UNKNOWN_ID = '00000000-0000-4000-8000-000000000000';

test.use({ contextOptions: { reducedMotion: 'reduce' } });
// One worker, in order: the first group needs a stack without campaigns, the second one with them.
test.describe.configure({ mode: 'default' });

let admin: AdminApi;

test.beforeAll(async () => {
  admin = await AdminApi.login();
});
test.afterAll(() => admin.close());

interface Capture {
  path: string;
  /** Visible exactly when the wanted state is reached. */
  ready: (page: Page) => Locator;
  /** Runs before the page is opened, for example to answer a request. */
  prepare?: (page: Page) => Promise<unknown>;
  /** Runs after the page is ready; ready is checked again afterwards when this returns a locator. */
  act?: (page: Page) => Promise<Locator | void>;
}

/** Defines the test that takes one screenshot per viewport. */
function capture(screen: string, state: string, describeCapture: () => Capture) {
  test(`${screen}: ${state}`, async ({ page }) => {
    const { path, ready, prepare, act } = describeCapture();
    await prepare?.(page);
    for (const viewport of VIEWPORTS) {
      await page.setViewportSize(viewport);
      await page.goto(path);
      await ready(page).waitFor();
      const reached = await act?.(page);
      await reached?.waitFor();
      const contentWidth = await page.evaluate(() => document.documentElement.scrollWidth);
      expect(contentWidth, 'the page must not scroll horizontally').toBe(viewport.width);
      await page.screenshot({
        path: `screenshots/storefront/${screen}--${state}--${viewport.width}.png`,
        fullPage: true,
      });
    }
  });
}

const heading = (name: string | RegExp) => (page: Page) =>
  page.getByRole('heading', { name, exact: true });
const text = (value: string) => (page: Page) => page.getByText(value);

function problem(status: number, code: string, headers: Record<string, string> = {}) {
  return (route: Route) =>
    route.fulfill({
      status,
      contentType: 'application/problem+json',
      headers,
      json: { status, code, correlationId: '3bfc3b8d-6eae-4d36-9d63-8ab8c4db91a1' },
    });
}

const BUSY = problem(503, 'SERVICE_BUSY', { 'Retry-After': '30' });
const NO_ANSWER = () => undefined;
const BUSY_NOTICE = 'Sistem şu anda yoğun, yeniden deneniyor…';

/** Answers the requests to an API path whose query contains all the given values. */
function answerRequest(
  api: string,
  query: Record<string, string>,
  answer: (route: Route) => unknown,
) {
  return (page: Page) =>
    page.route(
      ({ pathname, searchParams }) =>
        pathname === `/api/v1${api}` &&
        Object.entries(query).every(([name, value]) => searchParams.get(name) === value),
      answer,
    );
}

const goTo = (link: string, notice: string) => async (page: Page) => {
  await page.getByRole('link', { name: link }).click();
  return page.getByText(notice);
};

/** Loading, busy and error cannot be produced with the real backend at a chosen moment. */
function captureSimulated(
  screen: string,
  describe: () => { path: string; api: string },
  loading: string,
  error: string,
) {
  const simulated = (answer: (route: Route) => unknown, ready: Capture['ready']) => () => {
    const { path, api } = describe();
    return {
      path,
      ready,
      prepare: (page: Page) => page.route((url) => url.pathname === `/api/v1${api}`, answer),
    };
  };
  capture(screen, 'loading', simulated(NO_ANSWER, text(loading)));
  capture(screen, 'busy', simulated(BUSY, text(BUSY_NOTICE)));
  capture(screen, 'error', simulated(problem(500, 'INTERNAL_ERROR'), heading(error)));
}

test.describe('without campaigns', () => {
  test.beforeAll(async () => {
    await prepareProducts(admin);
    await endActiveCampaigns(admin);
  });

  capture('home', 'empty', () => ({ path: '/', ready: heading('Şu anda aktif kampanya yok') }));
});

test.describe('with demo data', () => {
  let data: DemoData;

  test.beforeAll(async () => {
    test.setTimeout(120_000);
    data = await prepareCampaigns(admin, await prepareProducts(admin));
  });

  capture('home', 'active', () => ({
    path: '/',
    ready: heading('Yıl Sonu Elektronik Fırsatları'),
  }));
  capture('home', 'page-2', () => ({ path: '/?page=2', ready: heading('Yeni Yıl Hediyeleri') }));
  capture('home', 'focus', () => ({
    path: '/',
    ready: heading('Yıl Sonu Elektronik Fırsatları'),
    act: (page) => page.getByRole('link', { name: 'Akıllı Ev Günleri' }).focus(),
  }));
  capture('home', 'focus-panel', () => ({
    path: '/',
    ready: heading('Yıl Sonu Elektronik Fırsatları'),
    act: (page) =>
      page.getByRole('link', { name: 'Yıl Sonu Elektronik Fırsatları: Kampanyayı incele' }).focus(),
  }));
  capture('home', 'past-end', () => ({
    path: '/?page=9',
    ready: heading('Bu sayfada kampanya yok'),
  }));
  capture('home', 'next-page', () => ({
    path: '/',
    ready: heading('Yıl Sonu Elektronik Fırsatları'),
    prepare: answerRequest('/campaigns/active', { page: '1' }, NO_ANSWER),
    act: goTo('Sonraki sayfa', 'Kampanyalar yükleniyor…'),
  }));
  capture('home', 'next-page-busy', () => ({
    path: '/',
    ready: heading('Yıl Sonu Elektronik Fırsatları'),
    prepare: answerRequest('/campaigns/active', { page: '1' }, BUSY),
    act: goTo('Sonraki sayfa', BUSY_NOTICE),
  }));
  capture('home', 'previous-page', () => ({
    path: '/?page=2',
    ready: heading('Yeni Yıl Hediyeleri'),
    prepare: answerRequest('/campaigns/active', { page: '0' }, NO_ANSWER),
    act: goTo('Önceki sayfa', 'Kampanyalar yükleniyor…'),
  }));
  captureSimulated(
    'home',
    () => ({ path: '/', api: '/campaigns/active' }),
    'Kampanyalar yükleniyor…',
    'Kampanyalar yüklenemedi',
  );

  const offers = heading(/^Kampanya ürünleri/);
  const campaignPath = () => `/campaigns/${data.activeCampaign}`;
  capture('campaign', 'active', () => ({ path: campaignPath(), ready: offers }));
  capture('campaign', 'scheduled', () => ({
    path: `/campaigns/${data.scheduledCampaign}`,
    ready: offers,
  }));
  capture('campaign', 'ended', () => ({ path: `/campaigns/${data.endedCampaign}`, ready: offers }));
  capture('campaign', 'no-products', () => ({
    path: `/campaigns/${data.campaignWithoutProducts}`,
    ready: heading('Bu kampanyada gösterilecek ürün yok'),
  }));
  capture('campaign', 'not-found', () => ({
    path: `/campaigns/${UNKNOWN_ID}`,
    ready: heading('Kampanya bulunamadı'),
  }));
  capture('campaign', 'invalid', () => ({
    path: '/campaigns/yil-sonu',
    ready: heading('Kampanya bağlantısı geçersiz'),
  }));
  capture('campaign', 'stale', () => ({
    path: campaignPath(),
    ready: offers,
    act: async (page) => {
      await page.route('**/api/v1/campaigns/*', problem(500, 'INTERNAL_ERROR'));
      // The page asks again when the user comes back to it.
      await page.evaluate(() => window.dispatchEvent(new Event('visibilitychange')));
      const notice = page.getByText('Bilgiler güncellenemedi');
      await notice.waitFor();
      await page.unroute('**/api/v1/campaigns/*');
      return notice;
    },
  }));
  /** The countdown has reached zero and the server has not answered yet. */
  const timeOver = (path: string, passed: number, notice: string) => ({
    path,
    ready: offers,
    prepare: (page: Page) => page.clock.install(),
    act: async (page: Page) => {
      await page.route('**/api/v1/campaigns/*', NO_ANSWER);
      await page.clock.fastForward(passed);
      await page.getByText(notice).waitFor();
      await page.unroute('**/api/v1/campaigns/*');
      return page.getByText(notice);
    },
  });
  capture('campaign', 'time-over', () =>
    timeOver(campaignPath(), 6 * HOUR, 'Kampanya süresi doldu, durum güncelleniyor…'),
  );
  capture('campaign', 'start-reached', () =>
    timeOver(
      `/campaigns/${data.scheduledCampaign}`,
      72 * HOUR,
      'Başlangıç zamanı geldi, durum güncelleniyor…',
    ),
  );
  captureSimulated(
    'campaign',
    () => ({ path: campaignPath(), api: campaignPath() }),
    'Kampanya yükleniyor…',
    'Kampanya yüklenemedi',
  );

  capture('products', 'list', () => ({ path: '/products', ready: heading(/^\d+ ürün$/) }));
  capture('products', 'page-2', () => ({
    path: '/products?sort=unitPrice,desc&page=2',
    ready: heading(/^\d+ ürün$/),
  }));
  capture('products', 'search', () => ({
    path: '/products?q=kulak',
    ready: heading(/^“kulak” için \d+ ürün$/),
  }));
  capture('products', 'no-results', () => ({
    path: '/products?q=bisiklet',
    ready: heading('“bisiklet” için ürün bulunamadı'),
  }));
  capture('products', 'past-end', () => ({
    path: '/products?page=9',
    ready: heading('Bu sayfada ürün yok'),
  }));
  const products = heading(/^\d+ ürün$/);
  capture('products', 'next-page', () => ({
    path: '/products',
    ready: products,
    prepare: answerRequest('/products', { page: '1' }, NO_ANSWER),
    act: goTo('Sonraki sayfa', 'Ürünler yükleniyor…'),
  }));
  capture('products', 'next-page-busy', () => ({
    path: '/products',
    ready: products,
    prepare: answerRequest('/products', { page: '1' }, BUSY),
    act: goTo('Sonraki sayfa', BUSY_NOTICE),
  }));
  capture('products', 'search-next-page', () => ({
    path: '/products?q=FF-',
    ready: heading(/^“FF-” için \d+ ürün$/),
    prepare: answerRequest('/products', { page: '1' }, NO_ANSWER),
    act: goTo('Sonraki sayfa', 'Ürünler yükleniyor…'),
  }));
  capture('products', 'new-search', () => ({
    path: '/products',
    ready: products,
    prepare: answerRequest('/products', { q: 'kulak' }, NO_ANSWER),
    act: async (page) => {
      await page.getByRole('searchbox').fill('kulak');
      await page.getByRole('searchbox').press('Enter');
      return page.getByText('Ürünler yükleniyor…');
    },
  }));
  captureSimulated(
    'products',
    () => ({ path: '/products', api: '/products' }),
    'Ürünler yükleniyor…',
    'Ürünler yüklenemedi',
  );

  const productPath = () => `/products/${data.product}`;
  capture('product', 'detail', () => ({
    path: productPath(),
    ready: heading('Kablosuz Kulak Üstü Kulaklık'),
  }));
  capture('product', 'no-description', () => ({
    path: `/products/${data.productWithoutDescription}`,
    ready: text('Bu ürün için açıklama eklenmemiş.'),
  }));
  capture('product', 'not-found', () => ({
    path: `/products/${UNKNOWN_ID}`,
    ready: heading('Ürün bulunamadı'),
  }));
  capture('product', 'invalid', () => ({
    path: '/products/kulaklik',
    ready: heading('Ürün bağlantısı geçersiz'),
  }));
  captureSimulated(
    'product',
    () => ({ path: productPath(), api: productPath() }),
    'Ürün yükleniyor…',
    'Ürün yüklenemedi',
  );

  capture('shell', 'login', () => ({ path: '/login', ready: heading('Giriş yap') }));
  capture('shell', 'login-check', () => ({
    path: '/login',
    ready: text('Oturum kontrol ediliyor…'),
    prepare: answerRequest('/auth/me', {}, NO_ANSWER),
  }));
  capture('shell', 'admin-check', () => ({
    path: '/admin/dashboard',
    ready: text('Oturum kontrol ediliyor…'),
    prepare: answerRequest('/auth/me', {}, NO_ANSWER),
  }));
  capture('shell', 'session-error', () => ({
    path: '/products?q=kulak',
    ready: (page) => page.getByRole('button', { name: 'Oturumu yenile' }),
    prepare: answerRequest('/auth/me', {}, problem(500, 'INTERNAL_ERROR')),
    act: async (page) => {
      await page.getByRole('heading', { name: /^“kulak” için/ }).waitFor();
    },
  }));
  capture('shell', 'login-missing', () => ({
    path: '/login',
    ready: heading('Giriş yap'),
    act: async (page) => {
      await page.getByRole('button', { name: 'Giriş yap' }).click();
      return page.getByText('Parolanızı girin.');
    },
  }));
  capture('shell', 'login-failed', () => ({
    path: '/login',
    ready: heading('Giriş yap'),
    act: async (page) => {
      await page.getByLabel('E-posta').fill('musteri@example.com');
      await page.getByLabel('Parola').fill('yanlis-parola');
      await page.getByRole('button', { name: 'Giriş yap' }).click();
      return page.getByText('E-posta veya parola hatalı.');
    },
  }));
  capture('shell', 'not-found', () => ({
    path: '/olmayan-sayfa',
    ready: heading('Sayfa bulunamadı'),
  }));
  capture('shell', 'signed-in', () => ({
    path: '/products?q=kulak',
    ready: (page) => page.getByRole('button', { name: 'Çıkış yap' }),
    prepare: async (page) => {
      const { email, password } = account('CUSTOMER');
      await page.goto('/login');
      await page.getByLabel('E-posta').fill(email);
      await page.getByLabel('Parola').fill(password);
      await page.getByRole('button', { name: 'Giriş yap' }).click();
      await page.getByRole('button', { name: 'Çıkış yap' }).waitFor();
    },
  }));
});
