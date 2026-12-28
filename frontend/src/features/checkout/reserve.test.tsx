import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import {
  at,
  CAMPAIGN,
  campaign,
  MINUTE,
  NOW,
  offer,
  PRODUCT,
  RESERVATION,
  reservation,
  SECOND,
} from '../../../tests/checkoutRecords';
import {
  ADMIN,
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

const PATH = `/campaigns/${CAMPAIGN}`;
const RESERVE = 'POST /reservations';
const RESERVED_PATH = `/reservations/${RESERVATION}`;

let backend: FakeBackend;

beforeEach(() => {
  vi.useFakeTimers({ now: NOW, shouldAdvanceTime: true });
  serverClock.synchronize(new Date(NOW).toUTCString(), NOW);
  backend = installFakeBackend();
  backend.user = CUSTOMER;
  backend.always(`GET /campaigns/${CAMPAIGN}`, () => json(campaign()));
  backend.always(`GET /reservations/${RESERVATION}`, () => json(reservation()));
  backend.always(`GET /products/${PRODUCT}`, () =>
    json({ id: PRODUCT, sku: 'FF-1001', name: 'Kulaklık', unitPrice: '1299.90', currency: 'TRY', description: null }),
  );
  vi.spyOn(window, 'scrollTo').mockImplementation(() => undefined);
});

afterEach(() => {
  backend.uninstall();
  vi.restoreAllMocks();
  vi.useRealTimers();
  sessionStorage.clear();
  localStorage.clear();
});

const user = userEvent.setup({ advanceTimers: (ms) => vi.advanceTimersByTime(ms) });
const pass = (milliseconds: number) => act(() => vi.advanceTimersByTimeAsync(milliseconds));
const created = () => json(reservation(), 201);
const lost = () => Promise.reject(new TypeError('connection reset'));
const busy = () => problem(503, 'SERVICE_BUSY', { 'Retry-After': '1' });
const button = (name = 'Rezerve et') => screen.findByRole('button', { name: `Kulaklık: ${name}` });
const quantity = () => screen.getByRole<HTMLInputElement>('textbox', { name: 'Kulaklık: Adet' });
const keys = () => backend.to(RESERVE).map(({ headers }) => headers.get('Idempotency-Key'));
const offerAlert = () => {
  const card = screen.getByRole('heading', { level: 3, name: 'Kulaklık' }).closest('li');
  return within(card ?? document.body).getByRole('alert');
};

async function typeQuantity(value: string) {
  await user.clear(quantity());
  await user.type(quantity(), value);
}

describe('who can reserve', () => {
  it('sends an anonymous visitor to the login page and back to the offer', async () => {
    backend.user = null;
    const { address } = renderApp(PATH);

    await user.click(await screen.findByRole('link', { name: 'Kulaklık: Giriş yap ve rezerve et' }));
    expect(address()).toBe(`/login?returnTo=${encodeURIComponent(`${PATH}#${PRODUCT}`)}`);
    expect(
      await screen.findByRole('group', {
        description: 'Rezervasyon için giriş yapın; sonra seçtiğiniz ürüne dönersiniz.',
      }),
    ).toBeInTheDocument();
    await user.type(await screen.findByLabelText('E-posta'), CUSTOMER.email);
    await user.type(screen.getByLabelText('Parola'), PASSWORD);
    await user.click(screen.getByRole('button', { name: 'Giriş yap' }));

    const focused = await button();
    await waitFor(() => expect(focused).toHaveFocus());
    expect(address()).toBe(PATH);
    expect(backend.to(RESERVE)).toHaveLength(0);
  });

  it('gives no reason on a login page that was opened for something else', async () => {
    backend.user = null;
    renderApp(`/login?returnTo=${encodeURIComponent(PATH)}`);

    await screen.findByLabelText('E-posta');
    expect(screen.queryByText(/Rezervasyon için giriş yapın/)).not.toBeInTheDocument();
  });

  it('tells an administrator why it is not possible, without a control', async () => {
    backend.user = ADMIN;
    renderApp(PATH);

    expect(await screen.findByText(/Bu hesapla rezervasyon yapılamaz/)).toBeInTheDocument();
    const main = within(screen.getByRole('main'));
    expect(main.queryByRole('button')).not.toBeInTheDocument();
    expect(main.queryByRole('link', { name: /rezerve/ })).not.toBeInTheDocument();
  });

  it('says so when the session cannot be checked', async () => {
    backend.always('GET /auth/me', () => problem(500, 'INTERNAL_ERROR'));
    renderApp(PATH);

    expect(await screen.findByText(/Oturum bilgisi alınamadığı için/)).toBeInTheDocument();
  });

  it.each(['SCHEDULED', 'ENDED'] as const)('offers nothing while a campaign is %s', async (effectiveStatus) => {
    backend.always(`GET /campaigns/${CAMPAIGN}`, () =>
      json(campaign({ effectiveStatus, startsAt: at(MINUTE) })),
    );
    renderApp(PATH);
    await screen.findByRole('button', { name: 'Çıkış yap' });
    await screen.findByRole('heading', { name: 'Kulaklık' });

    expect(within(screen.getByRole('main')).queryByRole('button')).not.toBeInTheDocument();
  });
});

describe('quantity', () => {
  it.each([
    [2, 2],
    [9, 5],
    [null, 5],
  ])('with a customer limit of %s goes up to %s', async (maxQuantityPerCustomer, max) => {
    backend.always(`GET /campaigns/${CAMPAIGN}`, () =>
      json(campaign({ offers: [offer({ maxQuantityPerCustomer })] })),
    );
    renderApp(PATH);
    await button();

    const more = screen.getByRole('button', { name: 'Kulaklık: adedi artır' });
    for (let step = 0; step < 7; step += 1) {
      await user.click(more);
    }
    expect(quantity()).toHaveValue(String(max));
    expect(more).toHaveAttribute('aria-disabled', 'true');
    await typeQuantity(String(max + 1));
    await user.click(await button());

    expect(screen.getByText(`1 ile ${max} arasında bir tam sayı girin.`)).toBeInTheDocument();
    expect(backend.to(RESERVE)).toHaveLength(0);
  });

  it('needs no field when only one can be reserved', async () => {
    backend.always(`GET /campaigns/${CAMPAIGN}`, () =>
      json(campaign({ offers: [offer({ maxQuantityPerCustomer: 1 })] })),
    );
    backend.once(RESERVE, created);
    renderApp(PATH);
    await user.click(await button());

    expect(screen.queryByRole('textbox')).not.toBeInTheDocument();
    expect(JSON.parse(backend.to(RESERVE)[0]?.body ?? '')).toEqual({
      campaignId: CAMPAIGN,
      items: [{ productId: PRODUCT, quantity: 1 }],
    });
  });

  it.each(['0', '-1', '1.5', '1,5', 'iki', ' '])('refuses "%s" at the field', async (value) => {
    renderApp(PATH);
    await button();
    await typeQuantity(value);
    await user.click(await button());

    expect(quantity()).toHaveAccessibleDescription('1 ile 3 arasında bir tam sayı girin.');
    expect(quantity()).toBeInvalid();
    expect(quantity()).toHaveFocus();
    expect(backend.to(RESERVE)).toHaveLength(0);
  });
});

describe('reserving', () => {
  it('sends a double click once, reads the reservation again and shows it', async () => {
    const answer = deferred<Response>();
    backend.once(RESERVE, () => answer.promise);
    const { address } = renderApp(PATH);
    await button();
    await typeQuantity('3');

    await user.dblClick(await button());
    expect(await button('Rezerve ediliyor…')).toHaveAttribute('aria-disabled', 'true');
    expect(quantity()).toHaveAttribute('readonly');
    answer.resolve(created());

    await screen.findByRole('heading', { level: 1, name: 'Ürün sizin için ayrıldı' });
    expect(address()).toBe(RESERVED_PATH);
    expect(backend.to(RESERVE)).toHaveLength(1);
    expect(JSON.parse(backend.to(RESERVE)[0]?.body ?? '')).toMatchObject({
      items: [{ productId: PRODUCT, quantity: 3 }],
    });
    expect(backend.to(`GET /reservations/${RESERVATION}`)).not.toHaveLength(0);
  });

  it('shows the current state, not the old one of a replayed answer', async () => {
    backend.once(RESERVE, () => {
      const answer = created();
      answer.headers.set('Idempotent-Replayed', 'true');
      return answer;
    });
    backend.always(`GET /reservations/${RESERVATION}`, () => json(reservation({ status: 'EXPIRED' })));
    renderApp(PATH);
    await user.click(await button());

    expect(
      await screen.findByRole('heading', { level: 1, name: 'Rezervasyonun süresi doldu' }),
    ).toBeInTheDocument();
  });

  it.each([
    ['a lost connection', lost, 'Yanıt alınamadı, yeniden deneniyor…'],
    ['a busy server', busy, 'Sistem şu anda yoğun, yeniden deneniyor…'],
  ])('repeats after %s with the same key and says so', async (_what, failure, notice) => {
    backend.once(RESERVE, failure);
    backend.once(RESERVE, created);
    const { address } = renderApp(PATH);
    await user.click(await button());

    expect(await screen.findByText(notice)).toBeInTheDocument();
    await pass(3 * SECOND);

    await waitFor(() => expect(address()).toBe(RESERVED_PATH));
    expect(keys()).toHaveLength(2);
    expect(new Set(keys()).size).toBe(1);
  });

  it.each([
    ['Sunucuya ulaşılamadı.', lost],
    ['Sistem şu anda yoğun.', busy],
  ])('keeps quantity and key for a manual repetition after "%s"', async (cause, failure) => {
    backend.always(RESERVE, failure);
    const { address } = renderApp(PATH);
    await button();
    await typeQuantity('2');
    await user.click(await button());
    await pass(10 * SECOND);

    expect(offerAlert()).toHaveTextContent(cause);
    expect(offerAlert()).toHaveTextContent('ikinci bir rezervasyon oluşmaz');
    // Another quantity would be another action, although the first one may have been applied.
    expect(quantity()).toHaveAttribute('readonly');
    backend.always(RESERVE, created);
    await user.click(await button('Yeniden dene'));

    await waitFor(() => expect(address()).toBe(RESERVED_PATH));
    expect(keys()).toHaveLength(4);
    expect(new Set(keys()).size).toBe(1);
  });

  it('explains a timeout', async () => {
    vi.spyOn(AbortSignal, 'timeout').mockImplementation((milliseconds) => {
      const controller = new AbortController();
      setTimeout(() => controller.abort(new DOMException('late', 'TimeoutError')), milliseconds);
      return controller.signal;
    });
    backend.always(RESERVE, () => deferred<Response>().promise);
    renderApp(PATH);
    await user.click(await button());
    await pass(40 * SECOND);

    expect(offerAlert()).toHaveTextContent('Sunucu zamanında yanıt vermedi.');
    expect(keys()).toHaveLength(3);
    expect(new Set(keys()).size).toBe(1);
  });

  it('continues an action without a known outcome when the user left and comes back', async () => {
    const answer = deferred<Response>();
    backend.once(RESERVE, () => answer.promise);
    const { router, address } = renderApp(PATH);
    await button();
    await typeQuantity('2');
    await user.click(await button());
    await act(() => router.navigate('/products'));

    // The late answer must not take the user away from the other page.
    answer.resolve(created());
    await pass(SECOND);
    expect(address()).toBe('/products');

    await act(() => router.navigate(PATH));
    await button('Yeniden dene');
    expect(offerAlert()).toHaveTextContent('2 adetlik önceki isteğinizin sonucu alınamadı');
    expect(quantity()).toHaveValue('2');
    backend.once(RESERVE, created);
    await user.click(await button('Yeniden dene'));

    await waitFor(() => expect(address()).toBe(RESERVED_PATH));
    expect(new Set(keys()).size).toBe(1);
  });

  it('is an ordinary form again when the continued action was refused', async () => {
    backend.always(RESERVE, lost);
    const { router, address } = renderApp(PATH);
    await button();
    await typeQuantity('2');
    await user.click(await button());
    await pass(10 * SECOND);
    await act(() => router.navigate('/products'));
    await act(() => router.navigate(PATH));
    backend.always(RESERVE, () => problem(409, 'INSUFFICIENT_STOCK'));
    await user.click(await button('Yeniden dene'));
    await waitFor(() => expect(offerAlert()).not.toHaveTextContent('önceki isteğinizin'));

    await typeQuantity('1');
    expect(quantity()).toHaveValue('1');
    expect(offerAlert()).toBeEmptyDOMElement();
    backend.always(RESERVE, created);
    await user.click(await button());

    await waitFor(() => expect(address()).toBe(RESERVED_PATH));
    expect(new Set(keys()).size).toBe(2);
  });

  it('does not go on in another campaign with the same product', async () => {
    const other = '9a1d0f8e-2b4a-4c55-9a77-0c1f6e2d9b11';
    backend.always(`GET /campaigns/${other}`, () => json(campaign({ id: other, name: 'Bahar' })));
    const { router } = renderApp(`/campaigns/${other}`);
    await button();
    await act(() => router.navigate(PATH));
    await screen.findByRole('heading', { level: 1, name: 'Kış indirimi' });
    await typeQuantity('3');

    // Its offers are in the cache, so nothing but the address changes.
    await act(() => router.navigate(`/campaigns/${other}`));
    await screen.findByRole('heading', { level: 1, name: 'Bahar' });
    expect(quantity()).toHaveValue('1');
  });

  it('ignores a click after the answer, until the next page is shown', async () => {
    backend.always(RESERVE, created);
    const { address } = renderApp(PATH);
    const reserve = await button();
    const form = reserve.closest('form');
    // As soon as the answer is there, and before React has rendered anything.
    backend.once(RESERVE, () => {
      const answer = created();
      const read = answer.text.bind(answer);
      vi.spyOn(answer, 'text').mockImplementation(async () => {
        const body = await read();
        for (let turn = 1; turn <= 20; turn += 1) {
          setTimeout(() => form?.requestSubmit(), turn);
        }
        return body;
      });
      return answer;
    });
    await user.click(reserve);
    await waitFor(() => expect(address()).toBe(RESERVED_PATH));
    await pass(SECOND);

    expect(backend.to(RESERVE)).toHaveLength(1);
  });

  it('can still be sent when the limit has become 1 after more was entered', async () => {
    backend.once(RESERVE, () => problem(409, 'CAMPAIGN_NOT_ACTIVE'));
    backend.once(RESERVE, created);
    const { address } = renderApp(PATH);
    await button();
    await typeQuantity('3');
    backend.always(`GET /campaigns/${CAMPAIGN}`, () =>
      json(campaign({ offers: [offer({ maxQuantityPerCustomer: 1 })] })),
    );
    await user.click(await button());
    await waitFor(() => expect(screen.queryByRole('textbox')).not.toBeInTheDocument());
    await user.click(await button());

    await waitFor(() => expect(address()).toBe(RESERVED_PATH));
    expect(JSON.parse(backend.to(RESERVE)[1]?.body ?? '')).toMatchObject({
      items: [{ quantity: 1 }],
    });
  });

  it('starts a new action after the back button', async () => {
    backend.always(RESERVE, created);
    const { router, address } = renderApp(PATH);
    await user.click(await button());
    await waitFor(() => expect(address()).toBe(RESERVED_PATH));

    await act(() => router.navigate(-1));
    await user.click(await button());

    await waitFor(() => expect(address()).toBe(RESERVED_PATH));
    expect(new Set(keys()).size).toBe(2);
  });
});

describe('refusals', () => {
  it.each([
    [409, 'CUSTOMER_LIMIT_EXCEEDED', /Bu adetle müşteri sınırı aşılıyor\. Açık rezervasyonlarınız ve siparişleriniz de sayılır/],
    [409, 'INSUFFICIENT_STOCK', /Stokta 2 adet yok\. Daha az adetle yeniden deneyin/],
    [400, 'VALIDATION_FAILED', /Adedi kontrol edip yeniden deneyin/],
    [403, 'ACCESS_DENIED', /Müşteri hesabıyla giriş yapın/],
    [409, 'IDEMPOTENCY_KEY_REUSED', /Beklenmeyen bir sorun oluştu/],
  ])('explains %s %s; the next try is a new action', async (status, code, message) => {
    vi.spyOn(console, 'error').mockImplementation(() => undefined);
    backend.once(RESERVE, () => problem(status, code));
    backend.once(RESERVE, created);
    const { address } = renderApp(PATH);
    await button();
    await typeQuantity('2');
    await user.click(await button());

    await waitFor(() => expect(offerAlert()).toHaveTextContent(message));
    expect(address()).toBe(PATH);
    await typeQuantity('1');
    expect(offerAlert()).toBeEmptyDOMElement();
    await user.click(await button());

    await waitFor(() => expect(address()).toBe(RESERVED_PATH));
    expect(new Set(keys()).size).toBe(2);
  });

  it.each([
    ['CUSTOMER_LIMIT_EXCEEDED', /Müşteri sınırına ulaştınız/],
    ['INSUFFICIENT_STOCK', /Ürün şu anda tükendi\. Biraz sonra yeniden bakabilirsiniz/],
  ])('does not suggest fewer than one for %s', async (code, message) => {
    backend.once(RESERVE, () => problem(409, code));
    renderApp(PATH);
    await user.click(await button());

    await waitFor(() => expect(offerAlert()).toHaveTextContent(message));
    expect(offerAlert()).not.toHaveTextContent(/adetle/);
  });

  it.each([
    ['an unknown outcome', () => problem(500, 'INTERNAL_ERROR')],
    ['a defect', () => problem(409, 'IDEMPOTENCY_KEY_REUSED')],
  ])('keeps the codes for the support at hand after %s', async (_what, answer) => {
    vi.spyOn(console, 'error').mockImplementation(() => undefined);
    backend.always(RESERVE, answer);
    renderApp(PATH);
    await user.click(await button());
    await pass(10 * SECOND);

    expect(screen.getByText('corr-1')).not.toBeVisible();
    await user.click(screen.getByText('Hata ayrıntıları'));
    expect(screen.getByText('corr-1')).toBeVisible();
  });

  it.each([
    [409, 'CAMPAIGN_NOT_ACTIVE', /Kampanya şu anda rezervasyona açık değil/, { effectiveStatus: 'ENDED' as const }],
    [409, 'PRODUCT_NOT_IN_CAMPAIGN', /artık kampanyada satılmıyor/, { offers: [] }],
    [404, 'PRODUCT_NOT_FOUND', /Bu ürün artık yok/, { offers: [] }],
  ])('explains %s %s where the offer has disappeared', async (status, code, message, change) => {
    backend.once(RESERVE, () => problem(status, code));
    renderApp(PATH);
    await button();
    backend.always(`GET /campaigns/${CAMPAIGN}`, () => json(campaign(change)));
    await user.click(await button());

    const alert = await screen.findByText('Rezervasyon yapılmadı: Kulaklık');
    await waitFor(() => expect(screen.queryByRole('button', { name: /Rezerve et/ })).toBeNull());
    expect(alert.closest('[role="alert"]')).toHaveTextContent(message);
    await waitFor(() => expect(alert.closest('[role="alert"]')).toHaveFocus());
  });

  it('shows that the campaign is gone', async () => {
    backend.once(RESERVE, () => problem(404, 'CAMPAIGN_NOT_FOUND'));
    renderApp(PATH);
    await button();
    backend.always(`GET /campaigns/${CAMPAIGN}`, () => problem(404, 'CAMPAIGN_NOT_FOUND'));
    await user.click(await button());

    expect(await screen.findByRole('heading', { name: 'Kampanya bulunamadı' })).toBeInTheDocument();
  });

  it('leads to the login page when the session has ended, and back', async () => {
    const { address } = renderApp(PATH);
    await button();
    backend.once(RESERVE, () => problem(401, 'AUTHENTICATION_REQUIRED'));
    backend.user = null;
    await user.click(await button());

    await screen.findByLabelText('E-posta');
    expect(address()).toBe(`/login?returnTo=${encodeURIComponent(`${PATH}#${PRODUCT}`)}`);
  });

  it('starts fresh for a customer who logged in through another tab', async () => {
    backend.always(RESERVE, lost);
    renderApp(PATH);
    await user.click(await button());
    await pass(10 * SECOND);
    await button('Yeniden dene');

    backend.user = { ...CUSTOMER, id: 'c2' };
    backend.always(RESERVE, created);
    await act(async () => {
      new BroadcastChannel('flashforge-session').postMessage('changed');
      await vi.advanceTimersByTimeAsync(SECOND);
    });
    await user.click(await button());

    await waitFor(() => expect(keys()).toHaveLength(4));
    expect(keys()[3]).not.toBe(keys()[0]);
  });
});

describe('a reservation without an answer, when the session ends before it is repeated', () => {
  const expired = () => problem(401, 'AUTHENTICATION_REQUIRED');

  /** The first request is applied, but its answer is lost; the repetition finds the session ended. */
  async function loseAnswerAndSession() {
    backend.once(RESERVE, lost);
    backend.once(RESERVE, expired);
    const app = renderApp(PATH);
    await button();
    await typeQuantity('2');
    backend.user = null;
    await user.click(await button());
    await pass(5 * SECOND);
    await screen.findByLabelText('E-posta');
    expect(keys()).toHaveLength(2);
    return app;
  }

  async function logIn(account: typeof CUSTOMER) {
    backend.account = account;
    await user.type(await screen.findByLabelText('E-posta'), account.email);
    await user.type(screen.getByLabelText('Parola'), PASSWORD);
    await user.click(screen.getByRole('button', { name: 'Giriş yap' }));
  }

  it('is repeated with its key by the same customer after the next login', async () => {
    const { address } = await loseAnswerAndSession();
    await logIn(CUSTOMER);

    await button('Yeniden dene');
    expect(address()).toBe(PATH);
    expect(offerAlert()).toHaveTextContent('2 adetlik önceki isteğinizin sonucu alınamadı');
    backend.once(RESERVE, created);
    await user.click(await button('Yeniden dene'));

    await waitFor(() => expect(address()).toBe(RESERVED_PATH));
    expect(keys()).toHaveLength(3);
    expect(new Set(keys()).size).toBe(1);
    expect(sessionStorage).toHaveLength(0);
  });

  it('is still known when the page was loaded again before the login', async () => {
    const { unmount } = await loseAnswerAndSession();
    unmount();
    backend.user = CUSTOMER;
    renderApp(PATH);

    backend.once(RESERVE, created);
    await user.click(await button('Yeniden dene'));
    await waitFor(() => expect(keys()).toHaveLength(3));
    expect(new Set(keys()).size).toBe(1);
  });

  it.each(['after the login page', 'after a new page load'])(
    'is never continued by another customer, %s',
    async (when) => {
      const other = { ...CUSTOMER, id: 'c2', email: 'baska@example.test' };
      const { unmount } = await loseAnswerAndSession();
      expect(sessionStorage).toHaveLength(1);
      if (when === 'after the login page') {
        await logIn(other);
      } else {
        unmount();
        backend.user = other;
        renderApp(PATH);
      }

      await button();
      expect(quantity()).toHaveValue('1');
      expect(sessionStorage).toHaveLength(0);
      backend.once(RESERVE, created);
      await user.click(await button());
      await waitFor(() => expect(keys()).toHaveLength(3));
      expect(keys()[2]).not.toBe(keys()[0]);
    },
  );

  it.each(['this tab', 'another tab'])('is forgotten by a logout in %s', async (where) => {
    backend.always(RESERVE, lost);
    renderApp(PATH);
    await user.click(await button());
    await pass(10 * SECOND);
    await button('Yeniden dene');
    expect(sessionStorage).toHaveLength(1);

    if (where === 'this tab') {
      await user.click(screen.getByRole('button', { name: 'Çıkış yap' }));
    } else {
      backend.user = null;
      await act(async () => {
        new BroadcastChannel('flashforge-session').postMessage('logout');
        await vi.advanceTimersByTimeAsync(SECOND);
      });
    }

    await screen.findByRole('link', { name: 'Giriş yap' });
    expect(sessionStorage).toHaveLength(0);
  });

  it('does not come back when the customer tries again before the tab knows about the logout', async () => {
    backend.always(RESERVE, lost);
    renderApp(PATH);
    await user.click(await button());
    await pass(10 * SECOND);
    const repeat = await button('Yeniden dene');
    expect(keys()).toHaveLength(3);

    backend.user = null;
    backend.always(RESERVE, expired);
    // Only in this case does the tab stay on the page with the old user.
    backend.always('GET /auth/me', lost);
    await act(async () => {
      new BroadcastChannel('flashforge-session').postMessage('logout');
      await vi.advanceTimersByTimeAsync(10);
    });
    await user.click(repeat);
    await waitFor(() => expect(keys()).toHaveLength(4));
    await pass(SECOND);

    expect(sessionStorage).toHaveLength(0);
  });

  it('leaves nothing behind when the first request was already refused', async () => {
    backend.once(RESERVE, expired);
    renderApp(PATH);
    await button();
    backend.user = null;
    await user.click(await button());

    await screen.findByLabelText('E-posta');
    expect(sessionStorage).toHaveLength(0);
  });
});
