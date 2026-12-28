import { act, screen, waitFor, within } from '@testing-library/react';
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
import { serverClock } from '../../shared/api/serverClock';
import type { Campaign, CampaignOffer } from './api/campaigns';

const NOW = Date.parse('2026-12-27T12:00:00Z');
const SECOND = 1_000;
const HOUR = 3_600_000;
const ID = '5d1c0f8e-2b4a-4c55-9a77-0c1f6e2d9b10';
const PATH = `/campaigns/${ID}`;
const ROUTE = `GET /campaigns/${ID}`;
const LIST_ROUTE = 'GET /campaigns/active';

let backend: FakeBackend;

beforeEach(() => {
  // The clock also moves on by itself, so that waiting for elements works as usual.
  vi.useFakeTimers({ now: NOW, shouldAdvanceTime: true });
  // The estimate of the server's clock belongs to the whole application and outlives a test.
  serverClock.synchronize(new Date(NOW).toUTCString(), NOW);
  backend = installFakeBackend();
  vi.spyOn(window, 'scrollTo').mockImplementation(() => undefined);
});

afterEach(() => {
  backend.uninstall();
  vi.restoreAllMocks();
  vi.useRealTimers();
});

const user = userEvent.setup({ advanceTimers: (ms) => vi.advanceTimersByTime(ms) });
const pass = (milliseconds: number) => act(() => vi.advanceTimersByTimeAsync(milliseconds));
const at = (offset: number) => new Date(NOW + offset).toISOString();

function offer(name: string, overrides: Partial<CampaignOffer> = {}): CampaignOffer {
  return {
    productId: '7b84b7a2-8f17-4d93-ae3c-9cf7a1d128d1',
    sku: `FF-${name}`,
    name,
    unitPrice: '1299.90',
    salePrice: '899.90',
    currency: 'TRY',
    maxQuantityPerCustomer: 2,
    ...overrides,
  };
}

function campaign(overrides: Partial<Campaign> = {}): Campaign {
  return {
    id: ID,
    name: 'Kış indirimi',
    startsAt: at(-HOUR),
    endsAt: at(5 * HOUR),
    effectiveStatus: 'ACTIVE',
    offers: [offer('Kulaklık')],
    ...overrides,
  };
}

/** Everything a user reads about an element, with single spaces. */
const textOf = (element: HTMLElement) => element.textContent.replace(/\s+/g, ' ').trim();
const status = () => screen.getByText(/^(Aktif|Yakında|Sona erdi)$/).textContent;

describe('home page', () => {
  const INTRO = /^Önce biten kampanya en üstte/;

  it('shows a loading state and then the campaigns, the first one featured', async () => {
    const answer = deferred<Response>();
    backend.once(LIST_ROUTE, () => answer.promise);
    renderApp('/');
    expect(await screen.findByText('Kampanyalar yükleniyor…')).toBeInTheDocument();
    expect(screen.getByText(INTRO)).toBeInTheDocument();

    answer.resolve(
      json(
        pageOf([
          campaign({ name: 'Elektronik' }),
          campaign({ id: 'c2', name: 'Mutfak', endsAt: at(26 * HOUR), offers: [offer('Tava')] }),
        ]),
      ),
    );

    const featured = await screen.findByRole('region', { name: 'Elektronik' });
    expect(within(featured).getByText('İlk bitecek')).toBeInTheDocument();
    expect(textOf(within(featured).getByRole('timer'))).toMatch(
      /^0[45] saat \d\d dakika \d\d saniye$/,
    );
    // One link covers the panel, so there is no second one on the products.
    const link = within(featured).getByRole('link');
    expect(link).toHaveAccessibleName('Elektronik: Kampanyayı incele');
    expect(link).toHaveAttribute('href', PATH);
    const other = screen.getByRole('link', { name: 'Mutfak' });
    expect(other).toHaveAttribute('href', '/campaigns/c2');
    expect(textOf(screen.getAllByRole('timer')[1] ?? document.body)).toMatch(
      /^Bitmesine 1 gün [12] saat \d+ dakika kaldı$/,
    );
    expect(screen.queryByText('Kampanyalar yükleniyor…')).not.toBeInTheDocument();
    expect(Object.fromEntries(backend.queriesTo(LIST_ROUTE)[0] ?? [])).toEqual({
      page: '0',
      size: '9',
    });
  });

  it('shows both prices and the exact discount, and at most three products per campaign', async () => {
    const offers = [
      offer('Kulaklık'),
      offer('Kılıf', { unitPrice: '100.00', salePrice: '100.00' }),
      offer('Saat'),
      offer('Kablo'),
    ].map((item, index) => ({ ...item, productId: String(index) }));
    backend.always(LIST_ROUTE, () => json(pageOf([campaign({ offers })])));
    renderApp('/');

    const [discounted, regular, ...others] = await within(
      await screen.findByRole('region', { name: 'Kış indirimi' }),
    ).findAllByRole('listitem');

    expect(discounted).toHaveTextContent(
      /%30 indirim.*Kulaklık.*Kampanya fiyatı: ₺899,90.*Normal fiyat ₺1\.299,90/,
    );
    expect(regular).toHaveTextContent(/Kılıf.*₺100,00/);
    expect(regular).not.toHaveTextContent(/Normal fiyat|indirim/);
    expect(others).toHaveLength(1);
    expect(screen.getByText('Kampanyada 4 ürün')).toBeInTheDocument();
  });

  it('leads to the products when there is no active campaign', async () => {
    const { address } = renderApp('/');

    await screen.findByRole('heading', { name: 'Şu anda aktif kampanya yok' });
    expect(screen.queryByText(INTRO)).not.toBeInTheDocument();
    await user.click(screen.getByRole('link', { name: 'Ürünlere göz at' }));

    expect(address()).toBe('/products');
  });

  it('shows the codes of an error and loads again on request', async () => {
    backend.once(LIST_ROUTE, () => problem(500, 'INTERNAL_ERROR'));
    backend.always(LIST_ROUTE, () => json(pageOf([campaign()])));
    renderApp('/');

    const alert = await screen.findByRole('alert');
    expect(within(alert).getByRole('heading')).toHaveTextContent('Kampanyalar yüklenemedi');
    expect(screen.queryByText(INTRO)).not.toBeInTheDocument();
    expect(alert).toHaveTextContent('Hata kodu:INTERNAL_ERROR');
    expect(alert).toHaveTextContent('Destek kodu:corr-1');
    await user.click(within(alert).getByRole('button', { name: 'Yeniden dene' }));

    expect(await screen.findByRole('region', { name: 'Kış indirimi' })).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    // The button is gone; the focus must not be lost with it.
    expect(document.body).not.toHaveFocus();
  });

  it('says that the system is busy, waits as asked and then shows the campaigns', async () => {
    backend.once(LIST_ROUTE, () => problem(503, 'SERVICE_BUSY', { 'Retry-After': '5' }));
    backend.always(LIST_ROUTE, () => json(pageOf([campaign()])));
    renderApp('/');

    expect(await screen.findByText(/Sistem şu anda yoğun.*yeniden deneniyor/)).toBeInTheDocument();
    await pass(4 * SECOND);
    expect(backend.queriesTo(LIST_ROUTE)).toHaveLength(1);
    await pass(2 * SECOND);

    expect(await screen.findByRole('region', { name: 'Kış indirimi' })).toBeInTheDocument();
    expect(screen.queryByText(/Sistem şu anda yoğun/)).not.toBeInTheDocument();
    expect(backend.queriesTo(LIST_ROUTE)).toHaveLength(2);
  });

  it('gives up after two repetitions and offers a retry', async () => {
    backend.always(LIST_ROUTE, () => problem(503, 'SERVICE_BUSY', { 'Retry-After': '1' }));
    renderApp('/');
    await screen.findByText(/Sistem şu anda yoğun/);

    await pass(10 * SECOND);

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent(
      'Sistem şu anda yoğun. Birkaç saniye bekleyip yeniden deneyin.',
    );
    expect(alert).toHaveTextContent('Hata kodu:SERVICE_BUSY');
    expect(within(alert).getByRole('button', { name: 'Yeniden dene' })).toBeInTheDocument();
    expect(backend.queriesTo(LIST_ROUTE)).toHaveLength(3);
  });

  it('pages through the address and moves the focus to the heading', async () => {
    const pages = [
      pageOf([campaign({ name: 'Birinci' })], { page: 0, totalPages: 2 }),
      pageOf([campaign({ name: 'İkinci' })], { page: 1, totalPages: 2 }),
    ];
    backend.always(LIST_ROUTE, ({ route }) => json(pages[route.includes('page=1') ? 1 : 0]));
    const { address } = renderApp('/?page=2');

    await screen.findByRole('link', { name: 'İkinci' });
    // Only the first campaign of the first page is the one that ends first.
    expect(screen.queryByText('İlk bitecek')).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Sayfa 2' })).toHaveAttribute('aria-current', 'page');
    await user.click(screen.getByRole('link', { name: 'Önceki sayfa' }));

    expect(await screen.findByRole('region', { name: 'Birinci' })).toBeInTheDocument();
    expect(address()).toBe('/');
    expect(backend.queriesTo(LIST_ROUTE).map((query) => query.get('page'))).toEqual(['1', '0']);
    await waitFor(() => expect(screen.getByRole('heading', { level: 1 })).toHaveFocus());
  });

  it('keeps the old page and says so while a busy server is asked again for the next one', async () => {
    backend.once(LIST_ROUTE, () =>
      json(pageOf([campaign({ name: 'Birinci' })], { totalPages: 2 })),
    );
    backend.once(LIST_ROUTE, () => problem(503, 'SERVICE_BUSY', { 'Retry-After': '5' }));
    backend.always(LIST_ROUTE, () =>
      json(pageOf([campaign({ name: 'İkinci' })], { page: 1, totalPages: 2 })),
    );
    renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'Sonraki sayfa' }));

    expect(await screen.findByText('Sistem şu anda yoğun, yeniden deneniyor…')).toBeInTheDocument();
    expect(screen.getByRole('region', { name: 'Birinci' })).toBeInTheDocument();
    expect(screen.getByText('İlk bitecek')).toBeInTheDocument();
    await pass(6 * SECOND);
    expect(await screen.findByRole('link', { name: 'İkinci' })).toBeInTheDocument();
    expect(screen.queryByText(/Sistem şu anda yoğun/)).not.toBeInTheDocument();
  });

  it('leads back from a page after the last one', async () => {
    backend.always(LIST_ROUTE, () => json({ ...pageOf([campaign()]), items: [], page: 6 }));
    renderApp('/?page=7');

    await screen.findByRole('heading', { name: 'Bu sayfada kampanya yok' });
    expect(screen.getByRole('link', { name: 'İlk sayfaya git' })).toHaveAttribute('href', '/');
  });

  it('asks for the list again when the time of a campaign is over', async () => {
    const ending = campaign({ id: 'c2', name: 'Bitmek üzere', endsAt: at(30 * SECOND) });
    backend.once(LIST_ROUTE, () => json(pageOf([ending, campaign()])));
    backend.always(LIST_ROUTE, () => json(pageOf([campaign()])));
    renderApp('/');
    await screen.findByRole('region', { name: 'Bitmek üzere' });
    await pass(20 * SECOND);
    expect(backend.queriesTo(LIST_ROUTE)).toHaveLength(1);

    await pass(11 * SECOND);

    expect(await screen.findByRole('region', { name: 'Kış indirimi' })).toBeInTheDocument();
    expect(screen.queryByText('Bitmek üzere')).not.toBeInTheDocument();
    expect(backend.queriesTo(LIST_ROUTE)).toHaveLength(2);
  });
});

describe('campaign page', () => {
  const show = (...answers: Campaign[]) => {
    answers.slice(0, -1).forEach((answer) => backend.once(ROUTE, () => json(answer)));
    backend.always(ROUTE, () => json(answers.at(-1)));
    return renderApp(PATH);
  };
  const title = (name = 'Kış indirimi') => screen.findByRole('heading', { level: 1, name });

  it('shows an active campaign with its prices, limits and remaining time', async () => {
    show(
      campaign({
        offers: [
          offer('Kulaklık'),
          offer('Kablo', { productId: 'p2', maxQuantityPerCustomer: null }),
          offer('Adaptör', { productId: 'p3', maxQuantityPerCustomer: 8 }),
        ],
      }),
    );

    await title();
    expect(document.title).toBe('Kış indirimi | FlashForge');
    expect(status()).toBe('Aktif');
    expect(screen.getByRole('timer', { name: 'Kampanyanın bitmesine' })).toBeInTheDocument();
    const [first, second, third] = within(
      screen.getByRole('region', { name: 'Kampanya ürünleri (3)' }),
    ).getAllByRole('listitem');
    expect(first).toHaveTextContent(/₺899,90.*Normal fiyat ₺1\.299,90/);
    expect(first).toHaveTextContent('%30 indirim');
    expect(first).toHaveTextContent('Müşteri başına en fazla 2 adet');
    expect(first).not.toHaveTextContent('Tek seferde');
    expect(second).toHaveTextContent(/Müşteri başına sınır yok\s*Tek seferde en fazla 5 adet/);
    expect(third).toHaveTextContent(/en fazla 8 adet\s*Tek seferde en fazla 5 adet/);
    expect(screen.getByRole('link', { name: 'Kulaklık' })).toHaveAttribute(
      'href',
      '/products/7b84b7a2-8f17-4d93-ae3c-9cf7a1d128d1',
    );
    // An anonymous visitor cannot reserve, so nothing may look as if it were possible.
    expect(within(screen.getByRole('main')).queryByRole('button')).not.toBeInTheDocument();
  });

  it('counts down to the start of a scheduled campaign and then shows what the server says', async () => {
    const scheduled = campaign({ effectiveStatus: 'SCHEDULED', startsAt: at(10 * SECOND) });
    show(scheduled, scheduled, campaign({ startsAt: at(10 * SECOND) }));

    await title();
    expect(status()).toBe('Yakında');
    expect(screen.getByRole('timer', { name: 'Kampanyanın başlamasına' })).toBeInTheDocument();
    expect(screen.getByText('Fiyatlar kampanya başladığında geçerli olacak.')).toBeInTheDocument();
    await pass(10.5 * SECOND);
    expect(status()).toBe('Yakında');
    expect(screen.getByText('Başlangıç zamanı geldi, durum güncelleniyor…')).toBeInTheDocument();
    await pass(3 * SECOND);

    expect(await screen.findByRole('timer', { name: 'Kampanyanın bitmesine' })).toBeInTheDocument();
    expect(status()).toBe('Aktif');
    // Announced, because it changed while the user was on the page.
    expect(screen.getByText('Aktif').closest('[role="status"]')).not.toBeNull();
  });

  it('puts the regular price first when the campaign has ended, without a countdown', async () => {
    // Ended early: the planned end is still ahead.
    show(campaign({ effectiveStatus: 'ENDED' }));

    await title();
    expect(status()).toBe('Sona erdi');
    expect(screen.queryByRole('timer')).not.toBeInTheDocument();
    expect(screen.getByText('Planlanan bitiş')).toBeInTheDocument();
    expect(screen.getByText('Kampanya fiyatları artık geçerli değil.')).toBeInTheDocument();
    const card = within(screen.getByRole('region', { name: /^Kampanya ürünleri/ })).getByRole(
      'listitem',
    );
    expect(card).toHaveTextContent(/Normal fiyat: ₺1\.299,90.*Kampanyada ₺899,90/);
    expect(card).not.toHaveTextContent(/indirim|Müşteri başına/);
    await pass(6 * HOUR);
    expect(backend.to(ROUTE)).toHaveLength(1);
  });

  it('never changes the status itself: it asks until the server reports the end', async () => {
    const endsAt = at(10 * SECOND);
    show(
      campaign({ endsAt }),
      campaign({ endsAt }),
      campaign({ endsAt, effectiveStatus: 'ENDED' }),
    );
    await title();

    await pass(10.5 * SECOND);
    expect(status()).toBe('Aktif');
    expect(screen.getByText('Kampanya süresi doldu, durum güncelleniyor…')).toBeInTheDocument();
    expect(screen.queryByText('Kampanyanın bitmesine')).not.toBeInTheDocument();
    expect(backend.to(ROUTE)).toHaveLength(2);

    await pass(3 * SECOND);
    expect(status()).toBe('Sona erdi');
    expect(screen.queryByText(/durum güncelleniyor/)).not.toBeInTheDocument();
    expect(backend.to(ROUTE)).toHaveLength(3);
  });

  it('keeps the campaign and says so when it cannot be updated', async () => {
    backend.once(ROUTE, () => json(campaign({ endsAt: at(10 * SECOND) })));
    backend.once(ROUTE, () => problem(500, 'INTERNAL_ERROR'));
    backend.always(ROUTE, () => json(campaign({ effectiveStatus: 'ENDED' })));
    renderApp(PATH);
    await title();
    await pass(11 * SECOND);

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Bilgiler güncellenemedi');
    expect(alert).toHaveTextContent('Destek kodu:corr-1');
    expect(screen.getByRole('heading', { level: 1, name: 'Kış indirimi' })).toBeInTheDocument();
    await user.click(within(alert).getByRole('button', { name: 'Yeniden dene' }));

    expect(await screen.findByText('Sona erdi')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('counts by the clock of the server when the clock of the device is wrong', async () => {
    vi.setSystemTime(NOW + 24 * HOUR);
    backend.always(
      ROUTE,
      () =>
        new Response(JSON.stringify(campaign({ endsAt: at(2 * HOUR) })), {
          headers: { 'Content-Type': 'application/json', Date: new Date(NOW).toUTCString() },
        }),
    );
    renderApp(PATH);

    expect(textOf(await screen.findByRole('timer'))).toMatch(/^0[12] saat \d\d dakika/);
  });

  it('has a message of its own for an unknown campaign', async () => {
    backend.always(ROUTE, () => problem(404, 'CAMPAIGN_NOT_FOUND'));
    renderApp(PATH);

    await title('Kampanya bulunamadı');
    expect(
      within(screen.getByRole('main')).getByRole('link', { name: 'Aktif kampanyalara göz at' }),
    ).toHaveAttribute('href', '/');
    expect(screen.queryByRole('button', { name: 'Yeniden dene' })).not.toBeInTheDocument();
  });

  it('does not ask the server for an address without a valid ID', async () => {
    renderApp('/campaigns/kis-indirimi');

    await title('Kampanya bağlantısı geçersiz');
    const path = screen.getByRole('navigation', { name: 'İçerik yolu' });
    expect(within(path).getByRole('link', { name: 'Kampanyalar' })).toHaveAttribute('href', '/');
    expect(backend.requests.map(({ route }) => route)).not.toContainEqual(
      expect.stringContaining('/campaigns'),
    );
  });

  it('shows the codes of an error and loads again on request', async () => {
    backend.once(ROUTE, () => problem(500, 'INTERNAL_ERROR'));
    backend.always(ROUTE, () => json(campaign()));
    renderApp(PATH);

    await title('Kampanya yüklenemedi');
    const alert = screen.getByRole('alert');
    expect(alert).toHaveTextContent('Hata kodu:INTERNAL_ERROR');
    expect(alert).toHaveTextContent('Destek kodu:corr-1');
    await user.click(within(alert).getByRole('button', { name: 'Yeniden dene' }));

    await title();
  });

  it.each(['ACTIVE', 'ENDED'] as const)(
    'leads from an %s campaign without products to the active ones, with a single link',
    async (effectiveStatus) => {
      show(campaign({ offers: [], effectiveStatus }));

      await title();
      expect(
        screen.getByRole('heading', { name: 'Bu kampanyada gösterilecek ürün yok' }),
      ).toBeInTheDocument();
      expect(screen.getByRole('link', { name: 'Aktif kampanyalara göz at' })).toHaveAttribute(
        'href',
        '/',
      );
    },
  );
});
