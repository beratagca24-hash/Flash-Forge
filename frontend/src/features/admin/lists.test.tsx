import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import {
  CAMPAIGN_ID,
  CUSTOMER_ID,
  event,
  EVENT_ID,
  order,
  ORDER_ID,
  payment,
  PAYMENT_ID,
  product,
  PRODUCT_ID,
  reservation,
  RESERVATION_ID,
  stock,
  uuid,
} from '../../../tests/adminRecords';
import {
  ADMIN,
  CUSTOMER,
  deferred,
  type FakeBackend,
  installFakeBackend,
  json,
  pageOf,
  problem,
} from '../../../tests/fakeBackend';
import { renderApp } from '../../../tests/renderApp';

let backend: FakeBackend;

beforeEach(() => {
  vi.stubEnv('TZ', 'Europe/Istanbul');
  backend = installFakeBackend();
  backend.user = ADMIN;
  vi.spyOn(window, 'scrollTo').mockImplementation(() => undefined);
});

afterEach(() => {
  backend.uninstall();
  vi.unstubAllEnvs();
  vi.restoreAllMocks();
});

const click = (role: 'button' | 'link', name: string | RegExp) =>
  userEvent.click(screen.getByRole(role, { name }));
const lastQuery = (route: string) => Object.fromEntries(backend.queriesTo(route).at(-1) ?? []);
const queryOf = (address: string) => Object.fromEntries(new URLSearchParams(address.split('?')[1]));

const ORDERS = 'GET /admin/orders';
const DEFAULTS = { page: '0', size: '20', sort: 'createdAt,desc' };

describe('order list', () => {
  it('shows a loading state and then the orders', async () => {
    const answer = deferred<Response>();
    backend.once(ORDERS, () => answer.promise);
    renderApp('/admin/orders');
    expect(await screen.findByText('Siparişler yükleniyor…')).toBeInTheDocument();

    answer.resolve(json(pageOf([order(), order({ orderId: uuid(50), status: 'PAYMENT_FAILED' })])));

    expect(await screen.findByRole('heading', { level: 2, name: '2 sipariş' })).toBeVisible();
    const [, first, second] = screen.getAllByRole('row');
    expect(within(first!).getByText('FF-2026-000001')).toBeInTheDocument();
    expect(within(first!).getByText('₺1.799,80')).toBeInTheDocument();
    expect(within(first!).getByText('Onaylandı')).toBeInTheDocument();
    expect(within(second!).getByText('Ödeme başarısız')).toBeInTheDocument();
    expect(document.title).toBe('Siparişler | FlashForge');
    expect(lastQuery(ORDERS)).toEqual(DEFAULTS);
  });

  it('sends the filters with the button, writes them into the address and clears them', async () => {
    backend.always(ORDERS, () => json(pageOf([order()], { totalPages: 3 })));
    const { address, router } = renderApp('/admin/orders?page=2&sort=updatedAt,asc');
    await screen.findByRole('heading', { name: '3 sipariş' });

    await userEvent.selectOptions(screen.getByLabelText('Durum'), 'Ödeme başarısız');
    await userEvent.type(screen.getByLabelText('Müşteri kimliği'), ` ${CUSTOMER_ID} `);
    await userEvent.type(screen.getByLabelText('Oluşturulma, başlangıç'), '2026-12-27T00:00');
    await userEvent.type(screen.getByLabelText('Oluşturulma, bitiş (hariç)'), '2026-12-28T00:00');
    expect(lastQuery(ORDERS)).not.toHaveProperty('status');
    await click('button', 'Filtrele');

    // The times of the user as instants; the page starts anew and the order stays.
    const filters = {
      status: 'PAYMENT_FAILED',
      customerId: CUSTOMER_ID,
      createdFrom: '2026-12-26T21:00:00.000Z',
      createdTo: '2026-12-27T21:00:00.000Z',
      sort: 'updatedAt,asc',
    };
    expect(await screen.findByRole('heading', { name: 'Filtreye uyan 3 sipariş' })).toBeVisible();
    expect(queryOf(address())).toEqual(filters);
    expect(lastQuery(ORDERS)).toEqual({ ...filters, page: '0', size: '20' });

    await click('link', 'Filtreleri temizle');

    expect(await screen.findByRole('heading', { name: '3 sipariş' })).toBeVisible();
    expect(queryOf(address())).toEqual({ sort: 'updatedAt,asc' });
    expect(screen.getByLabelText('Müşteri kimliği')).toHaveValue('');
    expect(document.body).not.toHaveFocus();

    // The fields follow the address.
    await router.navigate(-1);
    await waitFor(() => expect(screen.getByLabelText('Müşteri kimliği')).toHaveValue(CUSTOMER_ID));
    expect(screen.getByLabelText('Durum')).toHaveValue('PAYMENT_FAILED');
    expect(screen.getByLabelText('Oluşturulma, başlangıç')).toHaveValue('2026-12-27T00:00');
  });

  it('refuses unusable filters at their fields without a request', async () => {
    const { address } = renderApp('/admin/orders');
    await screen.findByRole('heading', { name: 'Henüz sipariş yok' });
    const requests = backend.queriesTo(ORDERS).length;

    await userEvent.type(screen.getByLabelText('Rezervasyon kimliği'), 'abc');
    await userEvent.type(screen.getByLabelText('Oluşturulma, başlangıç'), '2026-12-28T00:00');
    await userEvent.type(screen.getByLabelText('Oluşturulma, bitiş (hariç)'), '2026-12-27T00:00');
    await click('button', 'Filtrele');

    const id = screen.getByLabelText('Rezervasyon kimliği');
    expect(id).toHaveFocus();
    expect(id).toBeInvalid();
    expect(id).toHaveAccessibleDescription('Kimliğin tamamını girin (36 karakter).');
    expect(screen.getByLabelText('Oluşturulma, bitiş (hariç)')).toHaveAccessibleDescription(
      'Bitiş, başlangıçtan sonra olmalı.',
    );
    expect(address()).toBe('/admin/orders');
    expect(backend.queriesTo(ORDERS)).toHaveLength(requests);
  });

  it('leaves out what the API would refuse in an address', async () => {
    renderApp('/admin/orders?status=LOST&customerId=5&createdFrom=dün&sort=totalAmount,desc&x=1');

    await screen.findByRole('heading', { name: 'Henüz sipariş yok' });
    expect(lastQuery(ORDERS)).toEqual(DEFAULTS);
  });

  it('sorts by the head of the table and tells the order', async () => {
    backend.always(ORDERS, () => json(pageOf([order()], { totalPages: 3 })));
    const { address } = renderApp('/admin/orders?page=2');
    const head = async (name: string) => screen.findByRole('columnheader', { name });
    expect(await head('Oluşturulma')).toHaveAttribute('aria-sort', 'descending');
    expect(await head('Güncellenme')).toHaveAttribute('aria-sort', 'none');
    // The API cannot sort by the amount.
    expect(within(await head('Tutar')).queryByRole('button')).not.toBeInTheDocument();

    await userEvent.click(within(await head('Güncellenme')).getByRole('button'));

    await waitFor(() => expect(lastQuery(ORDERS)).toEqual({ ...DEFAULTS, sort: 'updatedAt,desc' }));
    expect(queryOf(address())).toEqual({ sort: 'updatedAt,desc' });
    expect(await head('Güncellenme')).toHaveAttribute('aria-sort', 'descending');

    await userEvent.click(within(await head('Güncellenme')).getByRole('button'));

    await waitFor(async () =>
      expect(await head('Güncellenme')).toHaveAttribute('aria-sort', 'ascending'),
    );

    // The same choice for screens without room for every column; the default is not written.
    await userEvent.selectOptions(screen.getByLabelText('Sıralama'), 'Oluşturulma: önce en yeni');
    await waitFor(() => expect(address()).toBe('/admin/orders'));
  });

  it('goes to another page with the filters and moves the focus to the result', async () => {
    backend.always(ORDERS, (request) => {
      const page = Number(new URLSearchParams(request.route.split('?')[1]).get('page'));
      return json(pageOf([order({ orderNumber: `FF-${page}` })], { page, totalPages: 3 }));
    });
    const { address } = renderApp('/admin/orders?status=CONFIRMED');
    await screen.findByText('FF-0');

    await click('link', 'Sonraki sayfa');

    expect(await screen.findByText('FF-1')).toBeInTheDocument();
    expect(queryOf(address())).toEqual({ status: 'CONFIRMED', page: '2' });
    expect(lastQuery(ORDERS)).toEqual({ ...DEFAULTS, status: 'CONFIRMED', page: '1' });
    await waitFor(() => expect(screen.getByRole('heading', { name: 'Filtreye uyan 3 sipariş' })).toHaveFocus());
  });

  it('tells an empty list from a filter without a match and from a page after the end', async () => {
    const { router } = renderApp('/admin/orders');
    expect(await screen.findByRole('heading', { name: 'Henüz sipariş yok' })).toBeVisible();

    await router.navigate('/admin/orders?status=CONFIRMED');
    expect(await screen.findByRole('heading', { name: 'Filtreye uyan sipariş yok' })).toBeVisible();
    expect(screen.getByRole('link', { name: 'Filtreleri temizle' })).toHaveAttribute(
      'href',
      '/admin/orders',
    );

    backend.always(ORDERS, () => json({ ...pageOf([], { page: 9 }), totalElements: 3 }));
    await router.navigate('/admin/orders?page=10');
    expect(await screen.findByRole('heading', { name: 'Bu sayfada kayıt yok' })).toBeVisible();
    expect(screen.getByRole('link', { name: 'İlk sayfaya git' })).toHaveAttribute(
      'href',
      '/admin/orders',
    );
  });

  it('shows an error with its codes and loads the list again on request', async () => {
    backend.once(ORDERS, () => problem(500, 'INTERNAL_ERROR'));
    renderApp('/admin/orders');
    expect(await screen.findByRole('heading', { name: 'Siparişler yüklenemedi' })).toBeVisible();
    expect(screen.getByText('INTERNAL_ERROR')).toBeInTheDocument();
    expect(screen.getByText('corr-1')).toBeInTheDocument();

    backend.always(ORDERS, () => json(pageOf([order()])));
    await click('button', 'Yeniden dene');

    expect(await screen.findByText('FF-2026-000001')).toBeInTheDocument();
  });

  it('shows the orders after a busy answer without any action', async () => {
    backend.once(ORDERS, () => problem(503, 'SERVICE_BUSY', { 'Retry-After': '1' }));
    backend.always(ORDERS, () => json(pageOf([order()])));
    renderApp('/admin/orders');

    expect(await screen.findByText(/Sistem şu anda yoğun/)).toBeInTheDocument();
    expect(await screen.findByText('FF-2026-000001', {}, { timeout: 3_000 })).toBeInTheDocument();
  });
});

/** The links of an opened row, by their text. */
async function openDetails(name: string) {
  const toggle = await screen.findByRole('button', { name: `Ayrıntılar: ${name}` });
  expect(toggle).toHaveAttribute('aria-expanded', 'false');
  await userEvent.click(toggle);
  expect(toggle).toHaveAttribute('aria-expanded', 'true');
  const related = screen.getByRole('list', { name: 'İlgili kayıtlar' });
  return Object.fromEntries(
    within(related)
      .getAllByRole('link')
      .map((link) => [link.textContent, link.getAttribute('href')]),
  );
}

const valueOf = (term: string) =>
  screen.getByText(term, { selector: 'dt' }).nextElementSibling?.textContent;

describe('record details', () => {
  it('leads from an order to its payment, its customer and its events', async () => {
    backend.always(ORDERS, () => json(pageOf([order()])));
    renderApp('/admin/orders');

    expect(await openDetails('FF-2026-000001')).toEqual({
      Ödeme: `/admin/payments?orderId=${ORDER_ID}`,
      'Müşterinin siparişleri': `/admin/orders?customerId=${CUSTOMER_ID}`,
      Olaylar: `/admin/events?aggregateId=${ORDER_ID}`,
    });
    expect(valueOf('Rezervasyon kimliği')).toBe(RESERVATION_ID);
  });

  it('leads from a reservation to its order, stock and campaign', async () => {
    backend.always('GET /admin/reservations', () => json(pageOf([reservation()])));
    renderApp('/admin/reservations');

    expect(await openDetails(RESERVATION_ID)).toEqual({
      Sipariş: `/admin/orders?reservationId=${RESERVATION_ID}`,
      'Ürünün stoğu': `/admin/inventory?productId=${PRODUCT_ID}`,
      Kampanya: `/admin/campaigns/${CAMPAIGN_ID}`,
      'Müşterinin rezervasyonları': `/admin/reservations?customerId=${CUSTOMER_ID}`,
      Olaylar: `/admin/events?aggregateId=${RESERVATION_ID}`,
    });
    expect(screen.getByText('2 × ₺899,90')).toBeInTheDocument();
  });

  it('leads from the stock of a product to its reservations', async () => {
    backend.always('GET /admin/inventory', () => json(pageOf([stock()])));
    renderApp('/admin/inventory');

    expect(await openDetails('Kulaklık')).toEqual({
      Rezervasyonlar: `/admin/reservations?productId=${PRODUCT_ID}`,
      'Stok olayları': `/admin/events?aggregateId=${PRODUCT_ID}`,
      'Ürünü düzenle': `/admin/products/${PRODUCT_ID}`,
    });
    // Narrow screens have no column for these two.
    expect(valueOf('Eldeki')).toBe('50');
    expect(valueOf('Ayrılan')).toBe('5');
  });

  it('shows the payload of an event as text, its error and its support code', async () => {
    const failed = event({
      status: 'DEAD_LETTER',
      attemptCount: 10,
      lastError: 'DataAccessException',
      correlationId: uuid(60),
      payload: { note: '<img src=x>' },
    });
    backend.always('GET /admin/events', () => json(pageOf([failed])));
    renderApp('/admin/events');

    const links = await openDetails(`Sipariş oluşturuldu, ${EVENT_ID}`);

    expect(links['Siparişin ödemesi']).toBe(`/admin/payments?orderId=${ORDER_ID}`);
    expect(screen.getByRole('cell', { name: /İşlenemedi/ })).toBeInTheDocument();
    expect(valueOf('Son hata')).toBe('DataAccessException');
    expect(valueOf('Destek kodu')).toBe(uuid(60));
    expect(screen.getByText(/"note": "<img src=x>"/)).toBeInTheDocument();
    expect(document.querySelector('img[src="x"]')).toBeNull();
  });
});

describe('event list', () => {
  const NEXT = 'Sonraki deneme';

  it.each([
    ['PENDING', true],
    ['RETRY_SCHEDULED', true],
    ['PROCESSING', false],
    ['PROCESSED', false],
    ['DEAD_LETTER', false],
  ] as const)('tells the next attempt of an event that waits for one: %s', async (status, waits) => {
    // The API keeps the time of the last attempt, also when there is no next one.
    const row = event({ status, nextAttemptAt: '2026-12-27T17:00:00Z' });
    backend.always('GET /admin/events', () => json(pageOf([row])));
    renderApp('/admin/events');
    await openDetails(`Sipariş oluşturuldu, ${EVENT_ID}`);

    const terms = screen.getAllByRole('term').map((term) => term.textContent);
    expect(terms.includes(NEXT)).toBe(waits);
    const next = document.querySelectorAll('time[datetime="2026-12-27T17:00:00Z"]');
    expect(next.length > 0).toBe(waits);
    expect(valueOf('Güncellenme')).toBe('27 Aralık 2026 19:44');
  });
});

describe('payment list', () => {
  const PAYMENTS = 'GET /admin/payments';

  it('filters by the overdue payments only when asked', async () => {
    const { address } = renderApp('/admin/payments');
    const overdue = await screen.findByRole('checkbox', { name: 'Yalnızca gecikmiş ödemeler' });
    expect(lastQuery(PAYMENTS)).toEqual(DEFAULTS);

    await userEvent.click(overdue);
    await click('button', 'Filtrele');

    await waitFor(() => expect(lastQuery(PAYMENTS)).toEqual({ ...DEFAULTS, overdue: 'true' }));
    expect(address()).toBe('/admin/payments?overdue=true');

    await userEvent.click(overdue);
    await click('button', 'Filtrele');
    await waitFor(() => expect(address()).toBe('/admin/payments'));
  });

  it('marks an unknown payment past its deadline, and shows the last error', async () => {
    const overdue = payment({
      status: 'UNKNOWN',
      reconcileDeadlineAt: '2020-01-01T00:00:00Z',
      lastReconcileError: 'ProviderTimeout',
    });
    const later = payment({
      paymentAttemptId: uuid(61),
      status: 'UNKNOWN',
      reconcileDeadlineAt: '2999-01-01T00:00:00Z',
    });
    const done = payment({
      paymentAttemptId: uuid(62),
      reconcileDeadlineAt: '2020-01-01T00:00:00Z',
    });
    backend.always(PAYMENTS, () => json(pageOf([overdue, later, done])));
    renderApp('/admin/payments');

    await screen.findByRole('heading', { name: '3 ödeme' });
    const marked = screen.getAllByRole('row').map((row) => within(row).queryByText('Gecikmiş'));
    expect(marked.map((mark) => mark !== null)).toEqual([false, true, false, false]);

    await openDetails(PAYMENT_ID);
    expect(valueOf('Son mutabakat yanıtı')).toBe('ProviderTimeout');
    // Values that do not apply to the payment are left out.
    expect(screen.queryByText('Ret nedeni')).not.toBeInTheDocument();
  });
});

describe('product lists', () => {
  it('searches and sorts the products on sale', async () => {
    backend.always('GET /products', () => json(pageOf([product()])));
    const { address } = renderApp('/admin/products');
    const edit = await screen.findByRole('link', { name: 'Düzenle: Kulaklık' });
    expect(edit).toHaveAttribute('href', `/admin/products/${PRODUCT_ID}`);
    expect(screen.getByText('₺1.299,90')).toBeInTheDocument();

    await userEvent.type(screen.getByLabelText('Ürün adı veya kodu'), ' kulak {Enter}');
    await waitFor(() => expect(address()).toBe('/admin/products?q=kulak'));
    await userEvent.selectOptions(screen.getByLabelText('Sıralama'), 'Normal fiyat: azalan');

    await waitFor(() =>
      expect(lastQuery('GET /products')).toEqual({
        q: 'kulak',
        sort: 'unitPrice,desc',
        page: '0',
        size: '20',
      }),
    );
  });

  it('shows every product with its status from the stock list', async () => {
    backend.always('GET /admin/inventory', () =>
      json(pageOf([stock({ productStatus: 'INACTIVE' })])),
    );
    renderApp('/admin/products');

    await userEvent.click(await screen.findByRole('link', { name: 'Tüm ürünler' }));

    expect(await screen.findByText('Satışta değil')).toBeInTheDocument();
    expect(screen.getByText(/fiyat içermez ve ada göre aranamaz/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Tüm ürünler' })).toHaveAttribute(
      'aria-current',
      'page',
    );
  });
});

describe('access', () => {
  it.each(['products', 'campaigns', 'inventory', 'reservations', 'orders', 'payments', 'events'])(
    'shows nothing of /admin/%s to a customer and asks for nothing',
    async (section) => {
      backend.user = CUSTOMER;
      renderApp(`/admin/${section}`);

      expect(await screen.findByRole('heading', { name: 'Erişim izni yok' })).toBeVisible();
      // The user sees which account it is, and can leave it.
      expect(screen.getByText(/“Mert Müşteri” hesabının/)).toBeInTheDocument();
      expect(screen.getByRole('button', { name: 'Çıkış yap' })).toBeInTheDocument();
      expect(backend.requests.filter(({ route }) => !route.includes('/auth/'))).toEqual([]);
    },
  );
});
