import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import {
  ADMIN,
  type FakeBackend,
  installFakeBackend,
  json,
  pageOf,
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

const total = (totalElements: number) => () => json({ ...pageOf([]), totalElements });

describe('dashboard', () => {
  it('shows the totals of the lists, each leading to the list with the same filter', async () => {
    backend.always('GET /admin/payments?status=UNKNOWN&size=1', total(4));
    backend.always('GET /admin/payments?status=UNKNOWN&overdue=true&size=1', total(1));
    backend.always('GET /admin/events?status=DEAD_LETTER&size=1', total(0));
    backend.always('GET /admin/orders?status=CONFIRMED&size=1', total(1234));
    backend.always('GET /products?size=1', total(28));
    renderApp('/admin/dashboard');

    const attention = within(await screen.findByRole('region', { name: /İlgilenilmesi/ }));
    const cards = attention.getAllByRole('link');
    expect(cards.map((card) => card.getAttribute('href'))).toEqual([
      '/admin/payments?status=UNKNOWN&overdue=true',
      '/admin/payments?status=UNKNOWN',
      '/admin/events?status=DEAD_LETTER',
    ]);
    expect(cards[0]).toHaveTextContent(/^Gecikmiş ödeme\s*Mutabakat süresi geçti\s*1$/);
    expect(cards[1]).toHaveTextContent(/^Sonucu belirsiz ödeme\s*Mutabakat bekliyor\s*4$/);
    expect(cards[2]).toHaveTextContent(/^İşlenemeyen olay\s*Kayıt yok\s*0$/);
    expect(screen.getByRole('link', { name: /Onaylanan sipariş/ })).toHaveTextContent('1.234');
    expect(screen.getByRole('link', { name: /Satıştaki ürün/ })).toHaveAttribute(
      'href',
      '/admin/products',
    );
  });

  it('counts the payments and the events by status, with a link to each', async () => {
    backend.always('GET /admin/payments?status=VOIDED&size=1', total(7));
    backend.always('GET /admin/events?status=PROCESSED&size=1', total(2150));
    renderApp('/admin/dashboard');

    const rows = async (panel: string) =>
      within(await screen.findByRole('region', { name: panel }))
        .getAllByRole('link')
        .map((row) => [row.textContent, row.getAttribute('href')]);
    expect(await rows('Ödemeler')).toEqual([
      ['İşleniyor 0', '/admin/payments?status=PENDING'],
      ['Sonuç belirsiz 0', '/admin/payments?status=UNKNOWN'],
      ['Başarılı 0', '/admin/payments?status=SUCCEEDED'],
      ['Başarısız 0', '/admin/payments?status=FAILED'],
      ['İptal edildi 7', '/admin/payments?status=VOIDED'],
    ]);
    expect(await rows('Olaylar')).toEqual([
      ['Bekliyor 0', '/admin/events?status=PENDING'],
      ['İşleniyor 0', '/admin/events?status=PROCESSING'],
      ['İşlendi 2.150', '/admin/events?status=PROCESSED'],
      ['Yeniden denenecek 0', '/admin/events?status=RETRY_SCHEDULED'],
      ['İşlenemedi 0', '/admin/events?status=DEAD_LETTER'],
    ]);
  });

  it('shows no number when one is missing, and loads all again on request', async () => {
    backend.once('GET /admin/orders', () => problem(500, 'INTERNAL_ERROR'));
    renderApp('/admin/dashboard');
    expect(await screen.findByRole('heading', { name: 'Sayılar yüklenemedi' })).toBeVisible();
    expect(screen.queryByText('Onaylanan sipariş')).not.toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Yeniden dene' }));

    expect(await screen.findByText('Onaylanan sipariş')).toBeInTheDocument();
  });
});

describe('admin menu', () => {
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
