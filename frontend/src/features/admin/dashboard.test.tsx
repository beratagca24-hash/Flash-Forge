import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { summary } from '../../../tests/adminRecords';
import {
  ADMIN,
  type FakeBackend,
  installFakeBackend,
  json,
  problem,
} from '../../../tests/fakeBackend';
import { renderApp } from '../../../tests/renderApp';

let backend: FakeBackend;

beforeEach(() => {
  backend = installFakeBackend();
  backend.user = ADMIN;
  vi.spyOn(window, 'scrollTo').mockImplementation(() => undefined);
});

afterEach(() => {
  backend.uninstall();
  vi.restoreAllMocks();
});

const SUMMARY = 'GET /admin/operations/summary';

describe('dashboard', () => {
  it('shows every number of the one summary, each leading to the list with the same filter', async () => {
    backend.always(SUMMARY, () =>
      json(
        summary({
          overduePayments: 1,
          payments: { PENDING: 2, UNKNOWN: 4, SUCCEEDED: 5, FAILED: 6, VOIDED: 7 },
          events: { PENDING: 8, PROCESSING: 9, PROCESSED: 2150, RETRY_SCHEDULED: 11, DEAD_LETTER: 0 },
          orders: { PENDING_PAYMENT: 12, CONFIRMED: 1234, PAYMENT_FAILED: 14 },
          reservations: { ACTIVE: 15, PAYMENT_PENDING: 16, CONFIRMED: 0, EXPIRED: 0, RELEASED: 0 },
          campaigns: { DRAFT: 0, SCHEDULED: 0, ACTIVE: 17, ENDED: 0 },
          products: { ACTIVE: 28, INACTIVE: 0, ARCHIVED: 0 },
        }),
      ),
    );
    renderApp('/admin/dashboard');

    const attention = within(await screen.findByRole('region', { name: /İlgilenilmesi/ }));
    const cards = attention.getAllByRole('link');
    expect(cards[0]).toHaveTextContent(/^Gecikmiş ödeme\s*Mutabakat süresi geçti\s*1$/);
    expect(cards[1]).toHaveTextContent(/^Sonucu belirsiz ödeme\s*Mutabakat bekliyor\s*4$/);
    expect(cards[2]).toHaveTextContent(/^İşlenemeyen olay\s*Kayıt yok\s*0$/);

    const rows = (region: string) =>
      within(screen.getByRole('region', { name: region }))
        .getAllByRole('link')
        .map((row) => [row.textContent, row.getAttribute('href')]);
    expect(cards.map((card) => card.getAttribute('href'))).toEqual([
      '/admin/payments?status=UNKNOWN&overdue=true',
      '/admin/payments?status=UNKNOWN',
      '/admin/events?status=DEAD_LETTER',
    ]);
    expect(rows('Siparişler')).toEqual([
      ['Ödeme bekleyen sipariş 12', '/admin/orders?status=PENDING_PAYMENT'],
      ['Onaylanan sipariş 1.234', '/admin/orders?status=CONFIRMED'],
      ['Ödemesi başarısız sipariş 14', '/admin/orders?status=PAYMENT_FAILED'],
    ]);
    expect(rows('Ödemeler')).toEqual([
      ['İşleniyor 2', '/admin/payments?status=PENDING'],
      ['Sonuç belirsiz 4', '/admin/payments?status=UNKNOWN'],
      ['Başarılı 5', '/admin/payments?status=SUCCEEDED'],
      ['Başarısız 6', '/admin/payments?status=FAILED'],
      ['İptal edildi 7', '/admin/payments?status=VOIDED'],
    ]);
    expect(rows('Olaylar')).toEqual([
      ['Bekliyor 8', '/admin/events?status=PENDING'],
      ['İşleniyor 9', '/admin/events?status=PROCESSING'],
      ['İşlendi 2.150', '/admin/events?status=PROCESSED'],
      ['Yeniden denenecek 11', '/admin/events?status=RETRY_SCHEDULED'],
      ['İşlenemedi 0', '/admin/events?status=DEAD_LETTER'],
    ]);
    expect(rows('Rezervasyonlar ve katalog')).toEqual([
      ['Aktif rezervasyon 15', '/admin/reservations?status=ACTIVE'],
      ['Ödeme bekleyen rezervasyon 16', '/admin/reservations?status=PAYMENT_PENDING'],
      ['Aktif kampanya 17', '/admin/campaigns?effectiveStatus=ACTIVE'],
      ['Satıştaki ürün 28', '/admin/products'],
    ]);
    // One request, not one for each number.
    expect(backend.requests.filter(({ route }) => !route.includes('/auth/'))).toHaveLength(1);
  });

  it('shows no number when the summary is missing, and loads it again on request', async () => {
    backend.once(SUMMARY, () => problem(500, 'INTERNAL_ERROR'));
    backend.always(SUMMARY, () => json(summary()));
    renderApp('/admin/dashboard');
    expect(await screen.findByRole('heading', { name: 'Sayılar yüklenemedi' })).toBeVisible();
    expect(screen.queryByText('Onaylanan sipariş')).not.toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Yeniden dene' }));

    expect(await screen.findByText('Onaylanan sipariş')).toBeInTheDocument();
  });
});

describe('admin menu', () => {
  beforeEach(() => backend.always(SUMMARY, () => json(summary())));

  it.each([
    ['Ürünler', '/admin/products', 'Ürünler'],
    ['Kampanyalar', '/admin/campaigns', 'Kampanyalar'],
    ['Stok', '/admin/inventory', 'Stok'],
    ['Rezervasyonlar', '/admin/reservations', 'Rezervasyonlar'],
    ['Siparişler', '/admin/orders', 'Siparişler'],
    ['Ödemeler', '/admin/payments', 'Ödemeler'],
    ['Olaylar', '/admin/events', 'Olaylar'],
  ])('leads to %s and marks it', async (label, path, heading) => {
    const { address } = renderApp('/admin/dashboard');
    const menu = within(await screen.findByRole('navigation', { name: 'Yönetim menüsü' }));

    await userEvent.click(menu.getByRole('link', { name: label }));

    expect(await screen.findByRole('heading', { level: 1, name: heading })).toBeVisible();
    expect(address()).toBe(path);
    expect(menu.getByRole('link', { current: 'page' })).toHaveTextContent(label);
  });

  it('keeps the section marked on the pages below it', async () => {
    renderApp('/admin/products/new');
    const menu = within(await screen.findByRole('navigation', { name: 'Yönetim menüsü' }));

    await waitFor(() =>
      expect(menu.getByRole('link', { current: 'page' })).toHaveTextContent('Ürünler'),
    );
    expect(document.title).toBe('Yeni ürün | FlashForge');
  });
});
