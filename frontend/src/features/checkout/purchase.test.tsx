import { focusManager } from '@tanstack/react-query';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import {
  at,
  CAMPAIGN,
  campaign,
  MINUTE,
  NOW,
  ORDER,
  order,
  PRODUCT,
  RESERVATION,
  reservation,
  SECOND,
} from '../../../tests/checkoutRecords';
import {
  CUSTOMER,
  deferred,
  type FakeBackend,
  installFakeBackend,
  json,
  PASSWORD,
  problem,
} from '../../../tests/fakeBackend';
import { renderApp } from '../../../tests/renderApp';
import { serverClock } from '../../shared/api/serverClock';
import type { Order, PaymentStatus, Reservation } from './api/checkout';

const RESERVATION_PATH = `/reservations/${RESERVATION}`;
const ORDER_PATH = `/orders/${ORDER}`;
const GET_RESERVATION = `GET ${RESERVATION_PATH}`;
const GET_ORDER = `GET ${ORDER_PATH}`;
const CREATE = 'POST /orders';

let backend: FakeBackend;

beforeEach(() => {
  vi.useFakeTimers({ now: NOW, shouldAdvanceTime: true });
  serverClock.synchronize(new Date(NOW).toUTCString(), NOW);
  backend = installFakeBackend();
  backend.user = CUSTOMER;
  backend.always(`GET /campaigns/${CAMPAIGN}`, () => json(campaign()));
  backend.always(`GET /products/${PRODUCT}`, () =>
    json({ id: PRODUCT, sku: 'FF-1001', name: 'Kulaklık', unitPrice: '1299.90', currency: 'TRY', description: null }),
  );
  has(reservation());
  has(order());
  vi.spyOn(window, 'scrollTo').mockImplementation(() => undefined);
});

afterEach(() => {
  focusManager.setFocused(undefined);
  backend.uninstall();
  vi.restoreAllMocks();
  vi.useRealTimers();
  sessionStorage.clear();
});

/** What the server knows from now on. */
function has(record: Reservation | Order) {
  backend.always('orderNumber' in record ? GET_ORDER : GET_RESERVATION, () => json(record));
}

const user = userEvent.setup({ advanceTimers: (ms) => vi.advanceTimersByTime(ms) });
const pass = (milliseconds: number) => act(() => vi.advanceTimersByTimeAsync(milliseconds));
const title = (name: string) => screen.findByRole('heading', { level: 1, name });
const main = () => within(screen.getByRole('main'));
const confirmButton = (name = 'Siparişi onayla') => screen.findByRole('button', { name });
const created = () => json({ ...order(), items: undefined }, 201);
const lost = () => Promise.reject(new TypeError('connection reset'));
const keys = () => backend.to(CREATE).map(({ headers }) => headers.get('Idempotency-Key'));

describe('reservation page', () => {
  it('shows product, exact amounts and the remaining time', async () => {
    renderApp(RESERVATION_PATH);

    await title('Ürün sizin için ayrıldı');
    expect(await screen.findByRole('link', { name: 'Kulaklık' })).toBeInTheDocument();
    const item = within(screen.getByRole('region', { name: 'Ayrılan ürün' })).getByRole('listitem');
    expect(item).toHaveTextContent('3 adet × ₺899,90');
    expect(item).toHaveTextContent('Tutar: ₺2.699,70');
    expect(screen.getByRole('region', { name: 'Özet' })).toHaveTextContent('Toplam₺2.699,70');
    expect(screen.getByRole('timer', { name: 'Onay için kalan süre' })).toHaveTextContent(
      /^(10 dakika 00|09 dakika 5\d) saniye\s*$/,
    );
    expect(screen.getByText(/kart bilgisi istenmez, gerçek para çekilmez/)).toBeInTheDocument();
    expect(main().queryByRole('textbox')).not.toBeInTheDocument();
  });

  it.each([
    ['a phone, the summary with the button first', false, ['Özet', 'Ayrılan ürün']],
    ['a wide screen, as the columns are', true, ['Ayrılan ürün', 'Özet']],
  ])('has the order of %s', async (_what, matches, names) => {
    vi.stubGlobal('matchMedia', () => Object.assign(new EventTarget(), { matches }));
    renderApp(RESERVATION_PATH);
    await confirmButton();

    const headings = screen.getAllByRole('heading', { level: 2 });
    expect(headings.map(({ textContent }) => textContent)).toEqual(names);
  });

  it('has a way back to the campaign while it is active', async () => {
    renderApp(RESERVATION_PATH);
    await confirmButton();

    expect(main().getByRole('link', { name: 'Kampanyaya dön' })).toHaveAttribute(
      'href',
      `/campaigns/${CAMPAIGN}`,
    );
  });

  it('counts by the clock of the server when the clock of the device is wrong', async () => {
    vi.setSystemTime(NOW + 24 * 60 * MINUTE);
    backend.always(
      GET_RESERVATION,
      () =>
        new Response(JSON.stringify(reservation()), {
          headers: { 'Content-Type': 'application/json', Date: new Date(NOW).toUTCString() },
        }),
    );
    renderApp(RESERVATION_PATH);

    expect(await screen.findByRole('timer')).toHaveTextContent(/^(10|09) dakika/);
    expect(await confirmButton()).toBeInTheDocument();
  });

  it('stays usable without the name of the product', async () => {
    backend.always(`GET /products/${PRODUCT}`, () => problem(404, 'PRODUCT_NOT_FOUND'));
    renderApp(RESERVATION_PATH);

    expect(await screen.findByText('Bu ürün artık mağazada listelenmiyor')).toBeInTheDocument();
    expect(await confirmButton()).toBeInTheDocument();
  });

  it('warns once in the last minute, and at zero waits for what the server says', async () => {
    has(reservation({ expiresAt: at(70 * SECOND) }));
    renderApp(RESERVATION_PATH);
    (await confirmButton()).focus();
    expect(screen.queryByText(/bir dakikadan az kaldı/)).not.toBeInTheDocument();
    await pass(12 * SECOND);
    expect(screen.getByText('Rezervasyonun bitmesine bir dakikadan az kaldı.')).toHaveAttribute(
      'role',
      'status',
    );
    const before = backend.to(GET_RESERVATION).length;

    await pass(60 * SECOND);
    expect(screen.getByText('Rezervasyonun son durumu alınıyor…')).toBeInTheDocument();
    expect(
      screen.getByText('Onay süresi bitti. Rezervasyonun son durumu alınıyor…'),
    ).toHaveAttribute('role', 'status');
    expect(screen.queryByRole('timer')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Siparişi onayla' })).not.toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 1, name: 'Onay süresi bitti' })).toHaveFocus();
    expect(screen.queryByText(/süre işlemeye devam eder/)).not.toBeInTheDocument();
    expect(backend.to(GET_RESERVATION).length).toBeGreaterThan(before);

    has(reservation({ status: 'EXPIRED' }));
    await pass(3 * SECOND);
    await title('Rezervasyonun süresi doldu');
    expect(screen.getByRole('link', { name: 'Kampanyaya dön' })).toHaveAttribute(
      'href',
      `/campaigns/${CAMPAIGN}`,
    );
    const after = backend.to(GET_RESERVATION).length;
    await pass(MINUTE);
    expect(backend.to(GET_RESERVATION)).toHaveLength(after);
  });

  it('asks less often when the server does not close the reservation', async () => {
    has(reservation({ expiresAt: at(5 * SECOND) }));
    renderApp(RESERVATION_PATH);
    await confirmButton();
    await pass(45 * SECOND);
    const before = backend.to(GET_RESERVATION).length;
    await pass(5 * MINUTE);

    const requests = backend.to(GET_RESERVATION).length - before;
    expect(requests).toBeGreaterThanOrEqual(18);
    expect(requests).toBeLessThanOrEqual(22);
  });

  it.each([
    ['PAYMENT_PENDING', 'Bu rezervasyon siparişe dönüştü'],
    ['CONFIRMED', 'Sipariş onaylandı'],
    ['RELEASED', 'Ödeme tamamlanamadı, ücret alınmadı'],
  ] as const)('leads from a %s reservation to its order', async (status, name) => {
    has(reservation({ status, orderId: ORDER }));
    renderApp(RESERVATION_PATH);

    await title(name);
    expect(screen.getByRole('link', { name: 'Siparişi görüntüle' })).toHaveAttribute(
      'href',
      ORDER_PATH,
    );
    expect(screen.queryByRole('button', { name: 'Siparişi onayla' })).not.toBeInTheDocument();
  });

  it('has messages of its own for an unknown and for an unusable address', async () => {
    backend.always(GET_RESERVATION, () => problem(404, 'RESERVATION_NOT_FOUND'));
    const { router } = renderApp(RESERVATION_PATH);
    await title('Rezervasyon bulunamadı');
    expect(screen.queryByRole('button', { name: 'Yeniden dene' })).not.toBeInTheDocument();

    await act(() => router.navigate('/reservations/42'));
    await title('Rezervasyon bağlantısı geçersiz');
    expect(backend.to('GET /reservations/42')).toHaveLength(0);
  });
});

describe('ordering', () => {
  it('sends a double click once and leads to the order; back leads past the reservation', async () => {
    const answer = deferred<Response>();
    backend.once(CREATE, () => answer.promise);
    const { router, address } = renderApp(`/campaigns/${CAMPAIGN}`);
    await screen.findByRole('heading', { level: 1, name: 'Kış indirimi' });
    await act(() => router.navigate(RESERVATION_PATH));

    await user.dblClick(await confirmButton());
    expect(await confirmButton('Sipariş oluşturuluyor…')).toHaveAttribute('aria-disabled', 'true');
    answer.resolve(created());

    await title('Ödeme işleniyor');
    expect(address()).toBe(ORDER_PATH);
    expect(backend.to(CREATE)).toHaveLength(1);
    expect(backend.to(CREATE)[0]?.body).toBe(JSON.stringify({ reservationId: RESERVATION }));
    await act(() => router.navigate(-1));
    expect(address()).toBe(`/campaigns/${CAMPAIGN}`);
  });

  it('finds the order through the reservation when its answer is lost', async () => {
    backend.always(CREATE, () => {
      has(reservation({ status: 'PAYMENT_PENDING', orderId: ORDER }));
      return lost();
    });
    const { address } = renderApp(RESERVATION_PATH);
    await user.click(await confirmButton());
    await pass(5 * SECOND);

    await title('Ödeme işleniyor');
    expect(address()).toBe(ORDER_PATH);
    expect(new Set(keys()).size).toBe(1);
  });

  it('repeats with the same key, also when the user asks for it', async () => {
    backend.always(CREATE, () => problem(503, 'SERVICE_BUSY', { 'Retry-After': '1' }));
    const { address } = renderApp(RESERVATION_PATH);
    await user.click(await confirmButton());
    expect(
      await screen.findByText('Sistem şu anda yoğun, yeniden deneniyor…'),
    ).toBeInTheDocument();
    await pass(5 * SECOND);
    expect(main().getByRole('alert')).toHaveTextContent('yalnızca bir sipariş oluşur');

    backend.always(CREATE, created);
    await user.click(await confirmButton('Yeniden dene'));

    await waitFor(() => expect(address()).toBe(ORDER_PATH));
    expect(keys()).toHaveLength(4);
    expect(new Set(keys()).size).toBe(1);
  });

  it('says that nothing was ordered when the time ran out on the way', async () => {
    backend.once(CREATE, () => {
      has(reservation({ status: 'EXPIRED' }));
      return problem(409, 'RESERVATION_EXPIRED');
    });
    renderApp(RESERVATION_PATH);
    await user.click(await confirmButton());

    const heading = await title('Rezervasyonun süresi doldu');
    expect(screen.getByText(/Sipariş oluşturulmadı, ücret alınmadı/)).toBeInTheDocument();
    await waitFor(() => expect(heading).toHaveFocus());
  });

  it('waits for the answer when the countdown ends while the order is on its way', async () => {
    has(reservation({ expiresAt: at(20 * SECOND) }));
    const answer = deferred<Response>();
    renderApp(RESERVATION_PATH);
    await confirmButton();
    await pass(15 * SECOND);
    backend.once(CREATE, () => answer.promise);
    await user.click(await confirmButton());
    await pass(6 * SECOND);

    expect(await confirmButton('Sipariş oluşturuluyor…')).toBeInTheDocument();
    answer.resolve(created());
    await title('Ödeme işleniyor');
  });

  it('leads to the order that another tab has made', async () => {
    renderApp(RESERVATION_PATH);
    await confirmButton();
    has(reservation({ status: 'PAYMENT_PENDING', orderId: ORDER }));
    backend.once(CREATE, () => problem(409, 'RESERVATION_NOT_ACTIVE'));
    await user.click(await confirmButton());

    await title('Ödeme işleniyor');
  });

  it.each([
    ['RESERVATION_EXPIRED', 409, /süresi doldu, sipariş oluşturulmadı/],
    ['RESERVATION_NOT_ACTIVE', 409, /artık onaylanamaz/],
    ['IDEMPOTENCY_KEY_REUSED', 409, /Beklenmeyen bir sorun/],
    ['VALIDATION_FAILED', 400, /Sayfayı yenileyip yeniden deneyin/],
  ])('explains %s while the reservation still looks active', async (code, status, message) => {
    vi.spyOn(console, 'error').mockImplementation(() => undefined);
    backend.once(CREATE, () => problem(status, code));
    renderApp(RESERVATION_PATH);
    await user.click(await confirmButton());

    await waitFor(() => expect(main().getByRole('alert')).toHaveTextContent(message));
  });

  it('shows that the reservation is not there for this user any more', async () => {
    backend.once(CREATE, () => {
      backend.always(GET_RESERVATION, () => problem(404, 'RESERVATION_NOT_FOUND'));
      return problem(404, 'RESERVATION_NOT_FOUND');
    });
    renderApp(RESERVATION_PATH);
    await user.click(await confirmButton());

    await title('Rezervasyon bulunamadı');
  });

  it('logs in again when the session has ended and comes back to the reservation', async () => {
    const { address } = renderApp(RESERVATION_PATH);
    await confirmButton();
    backend.user = null;
    backend.once(CREATE, () => problem(401, 'AUTHENTICATION_REQUIRED'));
    await user.click(await confirmButton());

    await user.type(await screen.findByLabelText('E-posta'), CUSTOMER.email);
    expect(address()).toBe(`/login?returnTo=${encodeURIComponent(RESERVATION_PATH)}`);
    await user.type(screen.getByLabelText('Parola'), PASSWORD);
    await user.click(screen.getByRole('button', { name: 'Giriş yap' }));

    expect(await confirmButton()).toBeInTheDocument();
    expect(address()).toBe(RESERVATION_PATH);
  });

  it('is not repeated and leads nowhere after a logout', async () => {
    backend.always(CREATE, lost);
    const { address } = renderApp(RESERVATION_PATH);
    await user.click(await confirmButton());
    await user.click(screen.getByRole('button', { name: 'Çıkış yap' }));
    await waitFor(() => expect(address()).toBe('/'));
    backend.always(CREATE, created);
    await pass(10 * SECOND);

    expect(backend.to(CREATE)).toHaveLength(1);
    expect(address()).toBe('/');
  });
});

describe('order page', () => {
  const paid = (paymentStatus: PaymentStatus) => has(order({ paymentStatus }));
  const requests = () => backend.to(GET_ORDER).length;

  it('follows a payment until it is decided, more slowly with time', async () => {
    renderApp(ORDER_PATH);
    await title('Ödeme işleniyor');
    expect(screen.getByText('FF-2026-000001')).toBeInTheDocument();
    expect(screen.getByRole('region', { name: 'Özet' })).toHaveTextContent('Toplam₺2.699,70');
    expect(screen.getByText(/bu sayfanın adresini kaydedin/)).toBeInTheDocument();

    await pass(8 * SECOND);
    const early = requests();
    expect(early).toBeGreaterThanOrEqual(4);
    await pass(20 * SECOND);
    expect(requests() - early).toBeLessThanOrEqual(5);

    paid('SUCCEEDED');
    await pass(6 * SECOND);
    await title('Sipariş onaylandı');
    expect(document.title).toBe('Sipariş onaylandı: FF-2026-000001 | FlashForge');
    expect(
      screen.getAllByText('Sipariş onaylandı').some((e) => e.getAttribute('role') === 'status'),
    ).toBe(true);
    const final = requests();
    await pass(5 * MINUTE);
    expect(requests()).toBe(final);
  });

  it('hands over to the user when a payment stays undecided', async () => {
    renderApp(ORDER_PATH);
    await title('Ödeme işleniyor');
    expect(screen.queryByRole('button', { name: 'Yenile' })).not.toBeInTheDocument();
    await pass(4 * MINUTE);

    const paused = requests();
    await pass(5 * MINUTE);
    expect(requests()).toBe(paused);
    paid('FAILED');
    await user.click(screen.getByRole('button', { name: 'Yenile' }));

    await title('Ödeme tamamlanamadı, ücret alınmadı');
    expect(requests()).toBe(paused + 1);
  });

  it('keeps the focus on the page when the pressed button disappears', async () => {
    renderApp(ORDER_PATH);
    await title('Ödeme işleniyor');
    await pass(4 * MINUTE);
    await user.click(screen.getByRole('button', { name: 'Yenile' }));
    await pass(SECOND);

    expect(screen.queryByRole('button', { name: /^Yenile/ })).not.toBeInTheDocument();
    const focused = await title('Ödeme işleniyor');
    await waitFor(() => expect(focused).toHaveFocus());
  });

  it('keeps asking calmly while the payment is being verified', async () => {
    paid('UNKNOWN');
    renderApp(ORDER_PATH);
    await title('Ödeme doğrulanıyor');
    // A second order would be a second payment.
    expect(screen.getByText(/birkaç dakika sürebilir.*yeniden sipariş vermeyin/)).toBeInTheDocument();
    expect(requests()).toBe(1);

    await pass(14 * SECOND);
    expect(requests()).toBe(1);
    await pass(10 * MINUTE);
    expect(requests()).toBeGreaterThanOrEqual(39);
    expect(requests()).toBeLessThanOrEqual(42);

    paid('SUCCEEDED');
    await pass(16 * SECOND);
    await title('Sipariş onaylandı');
  });

  it.each(['FAILED', 'VOIDED'] as const)(
    'says for %s that nothing was charged, and leads to the campaign',
    async (paymentStatus) => {
      paid(paymentStatus);
      has(reservation({ status: 'RELEASED', orderId: ORDER }));
      renderApp(ORDER_PATH);

      await title('Ödeme tamamlanamadı, ücret alınmadı');
      await waitFor(() =>
        expect(screen.getByRole('link', { name: 'Kampanyaya dön' })).toHaveAttribute(
          'href',
          `/campaigns/${CAMPAIGN}`,
        ),
      );
      expect(screen.queryByText(/adresini kaydedin/)).not.toBeInTheDocument();
      await pass(5 * MINUTE);
      expect(requests()).toBe(1);
    },
  );

  it('does not ask from a hidden tab, and asks at once when the user returns', async () => {
    renderApp(ORDER_PATH);
    await title('Ödeme işleniyor');
    act(() => focusManager.setFocused(false));
    const hidden = requests();
    await pass(MINUTE);
    expect(requests()).toBe(hidden);

    paid('SUCCEEDED');
    act(() => focusManager.setFocused(true));
    await title('Sipariş onaylandı');
  });

  it('survives a busy server and goes on by itself', async () => {
    renderApp(ORDER_PATH);
    await title('Ödeme işleniyor');
    backend.always(GET_ORDER, () => problem(503, 'SERVICE_BUSY', { 'Retry-After': '1' }));
    await pass(12 * SECOND);
    expect(screen.getByText('Bilgiler güncellenemedi')).toBeInTheDocument();
    await title('Ödeme işleniyor');

    paid('SUCCEEDED');
    await pass(20 * SECOND);
    await title('Sipariş onaylandı');
    expect(screen.queryByText('Bilgiler güncellenemedi')).not.toBeInTheDocument();
  });

  it('has one button to try again while the order cannot be updated', async () => {
    paid('UNKNOWN');
    renderApp(ORDER_PATH);
    await title('Ödeme doğrulanıyor');
    backend.always(GET_ORDER, () => problem(500, 'INTERNAL_ERROR'));
    await user.click(screen.getByRole('button', { name: 'Yenile' }));
    await pass(5 * SECOND);

    expect(screen.getByRole('button', { name: 'Yeniden dene' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Yenile/ })).not.toBeInTheDocument();
    paid('UNKNOWN');
    await user.click(screen.getByRole('button', { name: 'Yeniden dene' }));
    expect(await screen.findByRole('button', { name: 'Yenile' })).toBeInTheDocument();
  });

  it('gives the same answer for an unknown order and for one of somebody else', async () => {
    backend.always(GET_ORDER, () => problem(404, 'ORDER_NOT_FOUND'));
    const { router } = renderApp(ORDER_PATH);
    await title('Sipariş bulunamadı');
    expect(screen.getByText(/Siparişi veren hesapla giriş yaptığınızdan/)).toBeInTheDocument();

    await act(() => router.navigate('/orders/FF-2026-000001'));
    await title('Sipariş bağlantısı geçersiz');
  });

  it('needs a login and comes back', async () => {
    backend.user = null;
    const { address } = renderApp(ORDER_PATH);

    await screen.findByLabelText('E-posta');
    expect(address()).toBe(`/login?returnTo=${encodeURIComponent(ORDER_PATH)}`);
    expect(requests()).toBe(0);
  });
});
