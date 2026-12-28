import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import {
  event,
  EVENT_ID,
  ORDER_ID,
  payment,
  PAYMENT_ID,
  RESERVATION_ID,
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

const lost = () => Promise.reject(new TypeError('connection reset'));
const button = (name: string) => screen.getByRole('button', { name });
const dialog = () => screen.getByRole('dialog');
const inDialog = (name: string) => within(dialog()).getByRole('button', { name });
const openDetails = async () =>
  userEvent.click(await screen.findByRole('button', { name: /^Ayrıntılar: / }));
/** What browsers do at the second Escape in a row. */
function closeWithoutAsking() {
  const element = dialog();
  element.removeAttribute('open');
  fireEvent(element, new Event('close'));
}
const notice = async (text: RegExp) => (await screen.findByText(text)).closest('[role=status]');

describe('replay of an event', () => {
  const EVENTS = 'GET /admin/events';
  const REPLAY = `POST /admin/events/${EVENT_ID}/replay`;
  const dead = event({
    status: 'DEAD_LETTER',
    attemptCount: 10,
    processedAt: null,
    lastError: 'PaymentRequestNotSentException',
  });
  const queued = event({ status: 'PENDING', attemptCount: 0, processedAt: null });
  const replayed = () =>
    json({
      eventId: EVENT_ID,
      eventType: 'OrderCreated',
      status: 'PENDING',
      attemptCount: 0,
      nextAttemptAt: '2026-12-27T17:00:00Z',
    });

  async function openDialog() {
    backend.always(EVENTS, () => json(pageOf([dead])));
    renderApp('/admin/events');
    await openDetails();
    await userEvent.click(button('Yeniden işle'));
  }

  it('is offered for a given up event only', async () => {
    backend.always(EVENTS, () =>
      json(
        pageOf([event({ status: 'RETRY_SCHEDULED', nextAttemptAt: '2026-12-27T17:00:00Z' })]),
      ),
    );
    renderApp('/admin/events');
    await openDetails();

    expect(screen.getByText(/Sistem olayı kendiliğinden yeniden dener/)).toHaveTextContent(
      'en erken 27 Aralık 2026 20:00',
    );
    expect(screen.queryByRole('button', { name: 'Yeniden işle' })).not.toBeInTheDocument();
  });

  it('asks first, sends one request and shows the new state', async () => {
    const answer = deferred<Response>();
    backend.once(REPLAY, () => answer.promise);
    await openDialog();
    expect(dialog()).toHaveAccessibleName('Olay yeniden işlensin mi?');
    expect(dialog()).toHaveAccessibleDescription(/Olayın etkisi iki kez uygulanmaz/);
    expect(inDialog('Vazgeç')).toHaveFocus();
    expect(backend.to(REPLAY)).toHaveLength(0);

    await userEvent.dblClick(inDialog('Yeniden işle'));
    await userEvent.click(inDialog('Kuyruğa alınıyor…'));
    // Its result has to be seen, also where the browser closes the dialog without asking.
    await userEvent.keyboard('{Escape}');
    expect(dialog()).toBeInTheDocument();
    closeWithoutAsking();
    expect(dialog()).toHaveAttribute('open');
    backend.always(EVENTS, () => json(pageOf([queued])));
    answer.resolve(replayed());

    const focused = await notice(/Durumu “Bekliyor” oldu/);
    await waitFor(() => expect(focused).toHaveFocus());
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(await screen.findByRole('cell', { name: /Bekliyor/ })).toBeInTheDocument();
    expect(backend.to(REPLAY)).toHaveLength(1);
    expect(backend.to(REPLAY)[0]?.body).toBeUndefined();
    expect(backend.to(REPLAY)[0]?.headers.has('Idempotency-Key')).toBe(false);

    // The event is processed a moment later.
    backend.always(EVENTS, () => json(pageOf([event()])));
    await userEvent.click(button('Listeyi yenile'));
    expect(await screen.findByRole('cell', { name: /İşlendi/ })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Kaydın olaylarını göster' })).toHaveAttribute(
      'href',
      `/admin/events?aggregateId=${ORDER_ID}`,
    );
  });

  it.each([
    [409, 'EVENT_NOT_REPLAYABLE', /artık “İşlenemedi” durumunda değil/],
    [404, 'EVENT_NOT_FOUND', /Bu olay bulunamadı/],
    [403, 'ACCESS_DENIED', /yetkisi yok/],
    [503, 'SERVICE_BUSY', /yoğun.*kuyruğa alınıp alınmadığı bilinmiyor/],
  ])('explains %i %s, shows the real state and does not offer it again', async (status, code, text) => {
    backend.once(REPLAY, () => problem(status, code));
    await openDialog();
    backend.always(EVENTS, () => json(pageOf([queued])));
    await userEvent.click(inDialog('Yeniden işle'));

    const message = await within(dialog()).findByRole('alert');
    await waitFor(() => expect(message).toHaveTextContent(text));
    expect(message).toHaveTextContent(code);
    await waitFor(() => expect(message).toHaveFocus());
    expect(within(dialog()).queryByRole('button', { name: 'Yeniden işle' })).toBeNull();
    // The question and its consequences are over; the event is still named.
    expect(dialog()).toHaveAccessibleName(status < 500 ? 'İşlem yapılmadı' : 'Sonuç bilinmiyor');
    expect(dialog()).toHaveAccessibleDescription(new RegExp(EVENT_ID.slice(0, 8)));
    expect(within(dialog()).queryByText(/iki kez uygulanmaz/)).toBeNull();
    expect(await screen.findByRole('cell', { name: /Bekliyor/ })).toBeInTheDocument();

    // The button that opened the dialog is gone with the old state.
    await userEvent.click(inDialog('Kapat'));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getByRole('main')).toHaveFocus();
    expect(backend.to(REPLAY)).toHaveLength(1);
  });

  it('is not repeated when the answer is lost', async () => {
    backend.once(REPLAY, lost);
    await openDialog();
    const loads = backend.queriesTo(EVENTS).length;
    await userEvent.click(inDialog('Yeniden işle'));

    expect(await within(dialog()).findByText(/olayın durumuna bakın/)).toBeInTheDocument();
    await waitFor(() => expect(backend.queriesTo(EVENTS)).toHaveLength(loads + 1));
    expect(backend.to(REPLAY)).toHaveLength(1);

    // It was not applied after all, so the button is still there and gets the focus back.
    await userEvent.click(inDialog('Kapat'));
    expect(button('Yeniden işle')).toHaveFocus();
  });

  it('names the event, and does not leave its result up for the next one', async () => {
    const other = event({ ...dead, eventId: uuid(8) });
    backend.once(REPLAY, replayed);
    backend.once(`POST /admin/events/${other.eventId}/replay`, lost);
    await openDialog();
    backend.always(EVENTS, () => json(pageOf([other])));
    await userEvent.click(inDialog('Yeniden işle'));
    expect(await notice(/kuyruğa alındı/)).toHaveTextContent(EVENT_ID.slice(0, 8));

    await openDetails();
    await userEvent.click(button('Yeniden işle'));
    await userEvent.click(inDialog('Yeniden işle'));
    await within(dialog()).findByText(/alınıp alınmadığı bilinmiyor/);
    await userEvent.click(inDialog('Kapat'));

    expect(screen.queryByText(/kuyruğa alındı/)).not.toBeInTheDocument();
  });

  it.each(['PENDING', 'PROCESSING', 'PROCESSED'] as const)('is not offered for %s', async (status) => {
    backend.always(EVENTS, () => json(pageOf([event({ status })])));
    renderApp('/admin/events');
    await openDetails();
    expect(screen.queryByRole('button', { name: 'Yeniden işle' })).not.toBeInTheDocument();
  });

  it('is left with Escape without a request', async () => {
    await openDialog();
    await userEvent.keyboard('{Escape}');

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(button('Yeniden işle')).toHaveFocus();
    expect(backend.to(REPLAY)).toHaveLength(0);
  });

  it('is left when the browser closes the dialog without asking', async () => {
    await openDialog();
    closeWithoutAsking();

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });
});

describe('reconciliation of a payment', () => {
  const PAYMENTS = 'GET /admin/payments';
  const RECONCILE = `POST /admin/payments/${PAYMENT_ID}/reconcile`;
  const unknown = payment({
    status: 'UNKNOWN',
    nextReconcileAt: '2998-12-31T21:00:00Z',
    reconcileDeadlineAt: '2999-01-01T00:00:00Z',
  });
  const overdue = payment({ status: 'UNKNOWN', reconcileDeadlineAt: '2020-01-01T00:00:00Z' });
  const result = (outcome: string, nextReconcileAt: string | null = null) =>
    json({ paymentAttemptId: PAYMENT_ID, outcome, nextReconcileAt });

  async function openDialog(record = unknown) {
    backend.always(PAYMENTS, () => json(pageOf([record])));
    renderApp('/admin/payments');
    await openDetails();
    await userEvent.click(button('Mutabakatı tetikle'));
  }

  it('is offered for an unknown payment only', async () => {
    const finished = payment({ nextReconcileAt: '2026-12-27T17:00:30Z' });
    backend.always(PAYMENTS, () => json(pageOf([finished])));
    renderApp('/admin/payments');
    await openDetails();

    expect(screen.queryByRole('button', { name: 'Mutabakatı tetikle' })).not.toBeInTheDocument();
    expect(screen.queryByText('Sonraki mutabakat')).not.toBeInTheDocument();
  });

  it.each(['PENDING', 'SUCCEEDED', 'FAILED', 'VOIDED'] as const)(
    'is not offered for %s',
    async (status) => {
      backend.always(PAYMENTS, () => json(pageOf([payment({ status })])));
      renderApp('/admin/payments');
      await openDetails();
      expect(screen.queryByRole('button', { name: 'Mutabakatı tetikle' })).not.toBeInTheDocument();
    },
  );

  it('names the payment, and does not leave its result up for the next one', async () => {
    const other = payment({ ...unknown, paymentAttemptId: uuid(8) });
    backend.once(RECONCILE, () => result('SUCCEEDED'));
    backend.once(`POST /admin/payments/${other.paymentAttemptId}/reconcile`, lost);
    await openDialog();
    backend.always(PAYMENTS, () => json(pageOf([other])));
    await userEvent.click(inDialog('Mutabakatı tetikle'));
    const message = await notice(/Sipariş onaylandı/);
    expect(message).toHaveTextContent(`₺1.799,80 ${PAYMENT_ID.slice(0, 8)}`);

    await openDetails();
    await userEvent.click(button('Mutabakatı tetikle'));
    await userEvent.click(inDialog('Mutabakatı tetikle'));
    await within(dialog()).findByText(/tamamlanıp tamamlanmadığı bilinmiyor/);
    await userEvent.click(inDialog('Kapat'));

    expect(screen.queryByText(/Sipariş onaylandı/)).not.toBeInTheDocument();
  });

  it('says what happens before the deadline and after it', async () => {
    await openDialog();
    expect(within(dialog()).getByText(/sonucu sağlayıcıya hemen sorulur/)).toBeInTheDocument();
    expect(within(dialog()).getByText(/bu sırada dolarsa/)).toBeInTheDocument();
  });

  it('asks for the void of an overdue payment', async () => {
    backend.once(RECONCILE, () => result('VOIDED'));
    await openDialog(overdue);
    expect(dialog()).toHaveAccessibleName('Ödemenin iptali istensin mi?');
    expect(within(dialog()).getByText(/geri alınamaz/)).toBeInTheDocument();
    await userEvent.click(inDialog('İptal iste'));

    await notice(/Ödeme iptal edildi/);
    expect(backend.to(RECONCILE)).toHaveLength(1);
  });

  it('can be looked up again while the outcome is unknown', async () => {
    backend.always(PAYMENTS, () => json(pageOf([unknown])));
    renderApp('/admin/payments');
    await openDetails();
    backend.always(PAYMENTS, () => json(pageOf([payment()])));
    await userEvent.click(button('Listeyi yenile'));

    expect(await screen.findByRole('cell', { name: /Başarılı/ })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Mutabakatı tetikle' })).not.toBeInTheDocument();
  });

  it.each([
    ['SUCCEEDED', /Sipariş onaylandı/, 'Başarılı'],
    ['FAILED', /Sipariş kapandı, ayrılan stok serbest bırakıldı/, 'Başarısız'],
    ['VOIDED', /Ödeme iptal edildi/, 'İptal edildi'],
  ] as const)('shows the outcome %s and the new state', async (outcome, text, badge) => {
    backend.once(RECONCILE, () => result(outcome));
    await openDialog();
    const done = payment({
      status: outcome,
      failureCode: outcome === 'FAILED' ? 'CARD_DECLINED' : null,
    });
    backend.always(PAYMENTS, () => json(pageOf([done])));
    await userEvent.click(inDialog('Mutabakatı tetikle'));

    const focused = await notice(text);
    await waitFor(() => expect(focused).toHaveFocus());
    expect(screen.queryByText(/yeniden sorar/)).not.toBeInTheDocument();
    expect(await screen.findByRole('cell', { name: new RegExp(badge) })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Mutabakatı tetikle' })).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Ödemeyi göster' })).toHaveAttribute(
      'href',
      `/admin/payments?orderId=${ORDER_ID}`,
    );
    expect(backend.to(RECONCILE)[0]?.headers.has('Idempotency-Key')).toBe(false);
  });

  it('tells when the system asks again while the outcome stays unknown', async () => {
    backend.once(RECONCILE, () => result('STILL_UNKNOWN', '2026-12-27T17:00:30Z'));
    await openDialog();
    await userEvent.click(inDialog('Mutabakatı tetikle'));

    const message = await notice(/Sonuç hâlâ belirsiz/);
    await waitFor(() => expect(message).toHaveFocus());
    expect(message).toHaveTextContent('en erken 27 Aralık 2026 20:00 zamanında yeniden sorar');
  });

  it('is sent once by a double click and says that it is waiting', async () => {
    const answer = deferred<Response>();
    backend.once(RECONCILE, () => answer.promise);
    await openDialog();
    await userEvent.dblClick(inDialog('Mutabakatı tetikle'));

    expect(within(dialog()).getByText('Sağlayıcının yanıtı bekleniyor…')).toBeInTheDocument();
    await userEvent.click(inDialog('Vazgeç'));
    expect(dialog()).toBeInTheDocument();
    answer.resolve(result('SUCCEEDED'));

    await notice(/Sipariş onaylandı/);
    expect(backend.to(RECONCILE)).toHaveLength(1);
  });

  it('waits longer than other requests for the provider', async () => {
    const limits = vi.spyOn(AbortSignal, 'timeout');
    backend.once(RECONCILE, () => result('SUCCEEDED'));
    await openDialog();
    limits.mockClear();
    await userEvent.click(inDialog('Mutabakatı tetikle'));

    await notice(/Sipariş onaylandı/);
    expect(limits.mock.calls[0]).toEqual([20_000]);
  });

  it.each([
    [409, 'PAYMENT_NOT_RECONCILABLE', /ödemenin sonucu artık belli/],
    [409, 'RECONCILIATION_IN_PROGRESS', /başka bir işlemde sürüyor/],
    [404, 'PAYMENT_NOT_FOUND', /Bu ödeme bulunamadı/],
    [500, 'INTERNAL_ERROR', /tamamlanıp tamamlanmadığı bilinmiyor/],
  ])('explains %i %s and loads the list again', async (status, code, text) => {
    backend.once(RECONCILE, () => problem(status, code));
    await openDialog();
    const loads = backend.queriesTo(PAYMENTS).length;
    await userEvent.click(inDialog('Mutabakatı tetikle'));

    const message = within(dialog()).getByRole('alert');
    await waitFor(() => expect(message).toHaveTextContent(text));
    expect(message).toHaveTextContent(code);
    await waitFor(() => expect(message).toHaveFocus());
    await waitFor(() => expect(backend.queriesTo(PAYMENTS)).toHaveLength(loads + 1));
    expect(within(dialog()).queryByRole('button', { name: 'Mutabakatı tetikle' })).toBeNull();
    expect(backend.to(RECONCILE)).toHaveLength(1);
  });

  it('is not repeated when the answer is lost', async () => {
    backend.once(RECONCILE, lost);
    await openDialog();
    await userEvent.click(inDialog('Mutabakatı tetikle'));

    expect(
      await within(dialog()).findByText(/yeniden tetiklemek güvenlidir/),
    ).toBeInTheDocument();
    expect(backend.to(RECONCILE)).toHaveLength(1);
  });
});

describe('views', () => {
  it('leads to the overdue payments directly and marks the view', async () => {
    const { address } = renderApp('/admin/payments');
    const views = within(await screen.findByRole('navigation', { name: 'Ödeme görünümleri' }));
    expect(views.getByRole('link', { current: 'page' })).toHaveTextContent('Tümü');

    await userEvent.click(views.getByRole('link', { name: 'Gecikmiş' }));

    expect(address()).toBe('/admin/payments?status=UNKNOWN&overdue=true');
    expect(views.getByRole('link', { current: 'page' })).toHaveTextContent('Gecikmiş');
    await waitFor(() =>
      expect(backend.queriesTo('GET /admin/payments').at(-1)?.get('overdue')).toBe('true'),
    );
  });

  it('leads to the events that need attention, and marks none for other filters', async () => {
    const { router } = renderApp('/admin/events');
    const views = within(await screen.findByRole('navigation', { name: 'Olay görünümleri' }));

    await userEvent.click(views.getByRole('link', { name: 'İşlenemeyen' }));
    expect(views.getByRole('link', { current: 'page' })).toHaveTextContent('İşlenemeyen');

    await router.navigate('/admin/events?status=DEAD_LETTER&eventType=OrderCreated');
    await waitFor(() => expect(views.queryByRole('link', { current: 'page' })).toBeNull());
  });
});

describe('related records of an event', () => {
  it.each([
    [{ aggregateType: 'PAYMENT', payload: { orderId: ORDER_ID } }, `payments?orderId=${ORDER_ID}`],
    [
      { aggregateType: 'RESERVATION', aggregateId: RESERVATION_ID },
      `orders?reservationId=${RESERVATION_ID}`,
    ],
    // Not what a payment event holds: no link instead of a wrong one.
    [{ aggregateType: 'PAYMENT', payload: { orderId: '../x' } }, `events?aggregateId=${ORDER_ID}`],
  ])('links %o', async (record, target) => {
    backend.always('GET /admin/events', () => json(pageOf([event(record)])));
    renderApp('/admin/events');
    await openDetails();

    const links = within(screen.getByRole('list', { name: 'İlgili kayıtlar' }));
    expect(links.getAllByRole('link')[0]).toHaveAttribute('href', `/admin/${target}`);
  });
});

it.each(['/admin/events?status=DEAD_LETTER', '/admin/payments?status=UNKNOWN&overdue=true'])(
  'shows a customer nothing of %s',
  async (path) => {
    backend.user = CUSTOMER;
    renderApp(path);

    expect(await screen.findByRole('heading', { name: 'Erişim izni yok' })).toBeVisible();
    expect(backend.requests.filter(({ route }) => !route.includes('/auth/'))).toEqual([]);
  },
);
