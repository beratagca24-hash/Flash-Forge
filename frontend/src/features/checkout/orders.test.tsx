import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ORDER, order } from '../../../tests/checkoutRecords';
import {
  ADMIN,
  CUSTOMER,
  deferred,
  type FakeBackend,
  installFakeBackend,
  json,
  pageOf,
  PASSWORD,
  problem,
} from '../../../tests/fakeBackend';
import { renderApp } from '../../../tests/renderApp';
import type { OrderSummary } from './api/checkout';

const LIST = 'GET /orders';

let backend: FakeBackend;

beforeEach(() => {
  vi.stubEnv('TZ', 'Europe/Istanbul');
  backend = installFakeBackend();
  backend.user = CUSTOMER;
  vi.spyOn(window, 'scrollTo').mockImplementation(() => undefined);
});

afterEach(() => {
  backend.uninstall();
  vi.unstubAllEnvs();
  vi.restoreAllMocks();
});

const row = (overrides: Partial<OrderSummary> = {}): OrderSummary => ({
  orderId: ORDER,
  orderNumber: 'FF-2026-000001',
  status: 'CONFIRMED',
  totalAmount: '2699.70',
  currency: 'TRY',
  createdAt: '2026-12-27T16:43:00Z',
  ...overrides,
});
const rows = () =>
  within(screen.getByRole('main'))
    .getAllByRole('listitem')
    .map((item) => item.textContent);
const menuLink = async () =>
  within(await screen.findByRole('navigation', { name: 'Ana menü' })).getByRole('link', {
    name: 'Siparişlerim',
  });

describe('my orders', () => {
  it('is reached from the menu and leads to an order and back', async () => {
    backend.always(LIST, () => json(pageOf([row()])));
    backend.always(`GET /orders/${ORDER}`, () => json(order({ paymentStatus: 'SUCCEEDED' })));
    const { address } = renderApp('/');

    await userEvent.click(await menuLink());
    expect(await screen.findByRole('heading', { level: 1, name: 'Siparişlerim' })).toBeVisible();
    expect(await menuLink()).toHaveAttribute('aria-current', 'page');
    expect(document.title).toContain('Siparişlerim');

    await userEvent.click(await screen.findByRole('link', { name: /FF-2026-000001/ }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Sipariş onaylandı' })).toBeVisible();
    expect(address()).toBe(`/orders/${ORDER}`);
    expect(await menuLink()).toHaveAttribute('aria-current', 'true');

    const path = within(screen.getByRole('navigation', { name: 'İçerik yolu' }));
    await userEvent.click(path.getByRole('link', { name: 'Siparişlerim' }));
    expect(address()).toBe('/orders');
  });

  it('shows number, total, time and state of each order in the order of the answer', async () => {
    backend.always(LIST, () =>
      json(
        pageOf([
          row({ orderId: 'o3', orderNumber: 'FF-3', status: 'PENDING_PAYMENT' }),
          row({ orderId: 'o2', orderNumber: 'FF-2', status: 'PAYMENT_FAILED' }),
          row({ orderId: 'o1', orderNumber: 'FF-1', totalAmount: '99.90' }),
        ]),
      ),
    );
    renderApp('/orders');

    expect(await screen.findByRole('heading', { name: '3 sipariş' })).toBeVisible();
    expect(rows()).toEqual([
      'FF-3 ₺2.699,70 27 Ara 2026 19:43 Ödeme işleniyor',
      'FF-2 ₺2.699,70 27 Ara 2026 19:43 Ödeme tamamlanamadı',
      'FF-1 ₺99,90 27 Ara 2026 19:43 Onaylandı',
    ]);
    // Whose orders is decided by the session alone.
    expect(backend.to('GET /orders?page=0&size=10')).toHaveLength(1);
  });

  it('says that it is loading', async () => {
    const answer = deferred<Response>();
    backend.once(LIST, () => answer.promise);
    renderApp('/orders');

    expect(await screen.findByText('Siparişler yükleniyor…')).toBeInTheDocument();
    expect(screen.queryByText('Henüz siparişiniz yok')).not.toBeInTheDocument();
    answer.resolve(json(pageOf([row()])));

    expect(await screen.findByText('FF-2026-000001')).toBeInTheDocument();
    expect(screen.queryByText('Siparişler yükleniyor…')).not.toBeInTheDocument();
  });

  it.each([['a new customer', CUSTOMER], ['an administrator', ADMIN]])(
    'shows %s the way to the campaigns when there is no order',
    async (_who, user) => {
      backend.user = user;
      renderApp('/orders');

      expect(await screen.findByRole('heading', { name: 'Henüz siparişiniz yok' })).toBeVisible();
      expect(screen.getByRole('link', { name: 'Aktif kampanyalara göz at' })).toHaveAttribute(
        'href',
        '/',
      );
    },
  );

  it('shows an error that can be repeated', async () => {
    backend.once(LIST, () => problem(500, 'INTERNAL_ERROR'));
    renderApp('/orders');
    expect(await screen.findByRole('heading', { name: 'Siparişler yüklenemedi' })).toBeVisible();
    backend.always(LIST, () => json(pageOf([row()])));

    await userEvent.click(screen.getByRole('button', { name: 'Yeniden dene' }));

    expect(await screen.findByText('FF-2026-000001')).toBeInTheDocument();
  });

  it('goes to another page, where reading continues at the top of the list', async () => {
    backend.always('GET /orders?page=0&size=10', () => json(pageOf([row()], { totalPages: 2 })));
    backend.always('GET /orders?page=1&size=10', () =>
      json(pageOf([row({ orderNumber: 'FF-ESKI' })], { page: 1, totalPages: 2 })),
    );
    const { address } = renderApp('/orders');

    await userEvent.click(await screen.findByRole('link', { name: 'Sonraki sayfa' }));

    expect(await screen.findByText('FF-ESKI')).toBeInTheDocument();
    expect(address()).toBe('/orders?page=2');
    await waitFor(() => expect(screen.getByRole('heading', { name: '2 sipariş' })).toHaveFocus());
  });

  it('leads back from a page after the end', async () => {
    backend.always(LIST, () => json({ ...pageOf([], { page: 4 }), totalElements: 3, totalPages: 1 }));
    renderApp('/orders?page=5');

    expect(await screen.findByRole('heading', { name: 'Bu sayfada sipariş yok' })).toBeVisible();
    expect(screen.getByRole('link', { name: 'İlk sayfaya git' })).toHaveAttribute('href', '/orders');
  });

  it('asks for the login first and returns', async () => {
    backend.user = null;
    backend.always(LIST, () => json(pageOf([row()])));
    const { address } = renderApp('/');
    await userEvent.click(await menuLink());

    await userEvent.type(await screen.findByLabelText('E-posta'), CUSTOMER.email);
    expect(address()).toBe('/login?returnTo=%2Forders');
    expect(backend.to('GET /orders?page=0&size=10')).toHaveLength(0);
    await userEvent.type(screen.getByLabelText('Parola'), PASSWORD);
    await userEvent.click(screen.getByRole('button', { name: 'Giriş yap' }));

    expect(await screen.findByText('FF-2026-000001')).toBeInTheDocument();
    expect(address()).toBe('/orders');
  });
});
