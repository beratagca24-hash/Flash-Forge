import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import {
  deferred,
  type FakeBackend,
  installFakeBackend,
  json,
  pageOf,
  problem,
} from '../../../tests/fakeBackend';
import { renderApp } from '../../../tests/renderApp';
import type { Product } from './api/products';

const LIST_ROUTE = 'GET /products';
const ID = '7b84b7a2-8f17-4d93-ae3c-9cf7a1d128d1';
const PATH = `/products/${ID}`;
const ROUTE = `GET /products/${ID}`;

let backend: FakeBackend;

beforeEach(() => {
  backend = installFakeBackend();
  vi.spyOn(window, 'scrollTo').mockImplementation(() => undefined);
});

afterEach(() => {
  backend.uninstall();
  vi.restoreAllMocks();
});

function product(name: string, overrides: Partial<Product> = {}): Product {
  return {
    id: ID,
    sku: 'FF-1001',
    name,
    unitPrice: '1299.90',
    currency: 'TRY',
    description: null,
    ...overrides,
  };
}

const lastQuery = () => Object.fromEntries(backend.queriesTo(LIST_ROUTE).at(-1) ?? []);
const DEFAULT_QUERY = { page: '0', size: '12', sort: 'name,asc' };

describe('product list', () => {
  it('shows a loading state and then the products', async () => {
    const answer = deferred<Response>();
    backend.once(LIST_ROUTE, () => answer.promise);
    renderApp('/products');
    expect(await screen.findByText('Ürünler yükleniyor…')).toBeInTheDocument();

    answer.resolve(json(pageOf([product('Kulaklık'), product('Saat', { id: 'p2' })])));

    expect(await screen.findByRole('heading', { name: '2 ürün' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Kulaklık' })).toHaveAttribute('href', PATH);
    expect(screen.getAllByText('₺1.299,90')).toHaveLength(2);
    expect(screen.queryByText('Ürünler yükleniyor…')).not.toBeInTheDocument();
    expect(lastQuery()).toEqual(DEFAULT_QUERY);
  });

  it('searches through the address, from the first page and with the same order', async () => {
    backend.always(LIST_ROUTE, () => json(pageOf([product('Kulaklık')], { totalPages: 3 })));
    const { address, router } = renderApp('/products?sort=unitPrice%2Cdesc&page=3');
    await screen.findByRole('link', { name: 'Kulaklık' });
    expect(lastQuery()).toEqual({ page: '2', size: '12', sort: 'unitPrice,desc' });

    await userEvent.type(
      screen.getByRole('searchbox', { name: 'Ürün ara' }),
      ' kulak & ses {Enter}',
    );

    expect(await screen.findByRole('heading', { name: '“kulak & ses” için 3 ürün' })).toBeVisible();
    expect(address()).toBe('/products?q=kulak+%26+ses&sort=unitPrice%2Cdesc');
    expect(lastQuery()).toEqual({
      page: '0',
      size: '12',
      sort: 'unitPrice,desc',
      q: 'kulak & ses',
    });

    // The field follows the address.
    await userEvent.click(screen.getByRole('link', { name: 'Aramayı temizle' }));
    expect(address()).toBe('/products?sort=unitPrice%2Cdesc');
    expect(screen.getByRole('searchbox')).toHaveValue('');
    await router.navigate(-1);
    await waitFor(() => expect(screen.getByRole('searchbox')).toHaveValue('kulak & ses'));
  });

  it('sorts by the values the API allows and starts at the first page', async () => {
    backend.always(LIST_ROUTE, () => json(pageOf([product('Kulaklık')], { totalPages: 3 })));
    const { address } = renderApp('/products?q=kulak&page=2');
    await screen.findByRole('link', { name: 'Kulaklık' });
    const select = screen.getByRole<HTMLSelectElement>('combobox', { name: 'Sıralama' });
    expect([...select.options].map(({ value }) => value)).toEqual([
      'name,asc',
      'name,desc',
      'unitPrice,asc',
      'unitPrice,desc',
      'createdAt,desc',
      'createdAt,asc',
    ]);

    await userEvent.selectOptions(select, 'Önce en yeni');

    expect(address()).toBe('/products?q=kulak&sort=createdAt%2Cdesc');
    await waitFor(() => expect(lastQuery()).toMatchObject({ page: '0', sort: 'createdAt,desc' }));
    expect(select).toHaveValue('createdAt,desc');
  });

  it('pages through the address, keeps the old page meanwhile and moves the focus', async () => {
    const second = deferred<Response>();
    backend.once(LIST_ROUTE, () => json(pageOf([product('Kulaklık')], { totalPages: 3 })));
    backend.once(LIST_ROUTE, () => second.promise);
    const { address } = renderApp('/products?q=kulak');

    await userEvent.click(await screen.findByRole('link', { name: 'Sonraki sayfa' }));

    expect(address()).toBe('/products?q=kulak&page=2');
    expect(lastQuery()).toMatchObject({ page: '1', q: 'kulak' });
    expect(
      screen.getByRole('link', { name: 'Kulaklık' }).closest('[aria-busy="true"]'),
    ).not.toBeNull();
    expect(screen.getByText('Ürünler yükleniyor…')).toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 2 })).toHaveFocus();

    second.resolve(json(pageOf([product('Hoparlör')], { page: 1, totalPages: 3 })));
    expect(await screen.findByRole('link', { name: 'Hoparlör' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Kulaklık' })).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Önceki sayfa' })).toHaveAttribute(
      'href',
      '/products?q=kulak',
    );
  });

  it.each([
    ['a full list', '/products', [product('Lamba'), product('Saat', { id: 'p2' })], '2 ürün'],
    ['an empty result', '/products?q=bisiklet', [], '“bisiklet” için ürün bulunamadı'],
  ])(
    'never shows %s as the result of a new search',
    async (_name, path, oldProducts, oldHeading) => {
      const answer = deferred<Response>();
      backend.once(LIST_ROUTE, () => json(pageOf(oldProducts)));
      backend.once(LIST_ROUTE, () => answer.promise);
      renderApp(path);
      await screen.findByRole('heading', { name: oldHeading });

      const field = screen.getByRole('searchbox');
      await userEvent.clear(field);
      await userEvent.type(field, 'kulak{Enter}');

      expect(await screen.findByText('Ürünler yükleniyor…')).toBeInTheDocument();
      expect(lastQuery()).toMatchObject({ q: 'kulak' });
      // Neither old products nor a number or a "nothing found" that nobody has answered yet.
      const main = within(screen.getByRole('main'));
      expect(main.getAllByRole('heading').map((element) => element.textContent)).toEqual([
        'Ürünler',
      ]);
      expect(main.queryByRole('link')).not.toBeInTheDocument();
      expect(field).toHaveFocus();

      answer.resolve(json(pageOf([product('Kulaklık')])));
      expect(
        await screen.findByRole('heading', { name: '“kulak” için 1 ürün' }),
      ).toBeInTheDocument();
    },
  );

  it.each(['?page=0', '?page=-1', '?page=1e3', '?page=x', '?sort=stock', '?sort=name', '?q=%20'])(
    'ignores the unusable address %s instead of sending it',
    async (search) => {
      renderApp(`/products${search}`);

      await screen.findByRole('heading', { name: 'Henüz ürün yok' });
      expect(lastQuery()).toEqual(DEFAULT_QUERY);
    },
  );

  it('never sends a longer search text than the API accepts', async () => {
    renderApp(`/products?q=${'x'.repeat(150)}`);

    await screen.findByRole('link', { name: 'Aramayı temizle' });
    expect(lastQuery().q).toHaveLength(100);
    expect(screen.getByRole('searchbox')).toHaveAttribute('maxlength', '100');
  });

  it('says that a search found nothing and offers to clear it', async () => {
    const { address } = renderApp('/products?q=bisiklet&sort=name%2Cdesc');

    await screen.findByRole('heading', { name: '“bisiklet” için ürün bulunamadı' });
    await userEvent.click(screen.getByRole('link', { name: 'Aramayı temizle' }));

    expect(address()).toBe('/products?sort=name%2Cdesc');
    // The link is gone; the focus must not be lost with it.
    expect(screen.getByRole('heading', { level: 1 })).toHaveFocus();
    expect(await screen.findByRole('heading', { name: 'Henüz ürün yok' })).toBeInTheDocument();
  });

  it('leads back from a page after the last one', async () => {
    backend.always(LIST_ROUTE, () => json({ ...pageOf([product('Kulaklık')]), items: [] }));
    renderApp('/products?q=kulak&page=9');

    await screen.findByRole('heading', { name: 'Bu sayfada ürün yok' });
    expect(screen.getByRole('link', { name: 'İlk sayfaya git' })).toHaveAttribute(
      'href',
      '/products?q=kulak',
    );
  });

  it('shows the codes of an error and loads again on request', async () => {
    backend.once(LIST_ROUTE, () => problem(500, 'INTERNAL_ERROR'));
    backend.always(LIST_ROUTE, () => json(pageOf([product('Kulaklık')])));
    renderApp('/products');

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Ürünler yüklenemedi');
    expect(alert).toHaveTextContent('Hata kodu:INTERNAL_ERROR');
    expect(alert).toHaveTextContent('Destek kodu:corr-1');
    await userEvent.click(within(alert).getByRole('button', { name: 'Yeniden dene' }));

    expect(await screen.findByRole('link', { name: 'Kulaklık' })).toBeInTheDocument();
  });

  it('names the HTTP status of an error without a problem document', async () => {
    backend.always(LIST_ROUTE, () => new Response('<h1>Bad gateway</h1>', { status: 500 }));
    renderApp('/products');

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Hata kodu:HTTP 500');
    expect(alert).not.toHaveTextContent(/Destek kodu|gateway/);
  });

  it('shows the products after a busy answer without any action', async () => {
    backend.once(LIST_ROUTE, () => problem(503, 'SERVICE_BUSY', { 'Retry-After': '1' }));
    backend.always(LIST_ROUTE, () => json(pageOf([product('Kulaklık')])));
    renderApp('/products');

    expect(await screen.findByText(/Sistem şu anda yoğun/)).toBeInTheDocument();
    expect(
      await screen.findByRole('link', { name: 'Kulaklık' }, { timeout: 3_000 }),
    ).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });
});

describe('product page', () => {
  const title = (name: string) => screen.findByRole('heading', { level: 1, name });

  it('shows a loading state and then the product; its texts are never HTML', async () => {
    const answer = deferred<Response>();
    backend.once(ROUTE, () => answer.promise);
    renderApp(PATH);
    expect(await screen.findByText('Ürün yükleniyor…')).toBeInTheDocument();

    answer.resolve(json(product('Kulaklık', { description: '<b>Hafif</b> ve sağlam' })));

    await title('Kulaklık');
    expect(document.title).toBe('Kulaklık | FlashForge');
    expect(screen.getByText('₺1.299,90')).toBeInTheDocument();
    expect(screen.getByText('Ürün kodu: FF-1001')).toBeInTheDocument();
    expect(screen.getByText('<b>Hafif</b> ve sağlam')).toBeInTheDocument();
    expect(screen.getByText('Ürün görseli yok')).toBeInTheDocument();
    const path = screen.getByRole('navigation', { name: 'İçerik yolu' });
    expect(within(path).getByRole('link', { name: 'Ürünler' })).toHaveAttribute(
      'href',
      '/products',
    );
  });

  it('says when a product has no description', async () => {
    backend.always(ROUTE, () => json(product('Kulaklık')));
    renderApp(PATH);

    expect(await screen.findByText('Bu ürün için açıklama eklenmemiş.')).toBeInTheDocument();
  });

  it('has a message of its own for an unknown product', async () => {
    backend.always(ROUTE, () => problem(404, 'PRODUCT_NOT_FOUND'));
    renderApp(PATH);

    await title('Ürün bulunamadı');
    expect(screen.getByRole('link', { name: 'Ürünlere göz at' })).toHaveAttribute(
      'href',
      '/products',
    );
    expect(screen.queryByRole('button', { name: 'Yeniden dene' })).not.toBeInTheDocument();
  });

  it.each(['kulaklik', '1', `${ID}0`, '..%2Fadmin'])(
    'does not ask the server for the invalid ID %s',
    async (id) => {
      renderApp(`/products/${id}`);

      await title('Ürün bağlantısı geçersiz');
      expect(backend.requests.map(({ route }) => route)).not.toContainEqual(
        expect.stringMatching(/products|admin/),
      );
    },
  );

  it('shows the codes of an error and loads again on request', async () => {
    backend.once(ROUTE, () => problem(500, 'INTERNAL_ERROR'));
    backend.always(ROUTE, () => json(product('Kulaklık')));
    renderApp(PATH);

    await title('Ürün yüklenemedi');
    const alert = screen.getByRole('alert');
    expect(alert).toHaveTextContent('Hata kodu:INTERNAL_ERROR');
    expect(alert).toHaveTextContent('Destek kodu:corr-1');
    await userEvent.click(within(alert).getByRole('button', { name: 'Yeniden dene' }));

    await title('Kulaklık');
  });
});

describe('storefront header', () => {
  it.each([
    ['a phone, where the menu is the second row', false, ['Giriş yap', 'Kampanyalar', 'Ürünler', 'Siparişlerim']],
    ['a wide screen', true, ['Kampanyalar', 'Ürünler', 'Siparişlerim', 'Giriş yap']],
  ])('is reached with the Tab key as it is seen on %s', async (_name, matches, expected) => {
    vi.stubGlobal('matchMedia', () => Object.assign(new EventTarget(), { matches }));
    renderApp('/products');
    const header = within(await screen.findByRole('banner'));
    await header.findByRole('link', { name: 'Giriş yap' });

    const names = header.getAllByRole('link').map((link) => link.textContent);

    expect(names).toEqual(['FlashForge', ...expected]);
  });
});

describe('storefront menu', () => {
  const menuLink = async (name: string) =>
    within(await screen.findByRole('navigation', { name: 'Ana menü' })).getByRole('link', { name });

  it.each([
    ['/', 'page', null],
    ['/campaigns/x', 'true', null],
    ['/products', null, 'page'],
    ['/products/x', null, 'true'],
    ['/login', null, null],
  ])('marks the section of %s', async (path, campaigns, products) => {
    renderApp(path);

    expect((await menuLink('Kampanyalar')).getAttribute('aria-current')).toBe(campaigns);
    expect((await menuLink('Ürünler')).getAttribute('aria-current')).toBe(products);
  });

  it('returns to the same list after a login', async () => {
    renderApp('/products?q=kulak&page=2');

    expect(await screen.findByRole('link', { name: 'Giriş yap' })).toHaveAttribute(
      'href',
      `/login?returnTo=${encodeURIComponent('/products?q=kulak&page=2')}`,
    );
  });
});
