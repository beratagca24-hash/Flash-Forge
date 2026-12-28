import { type Page, type Route, test } from '@playwright/test';

import { AdminApi } from '../support/admin';
import { answerRequest, captureInto, heading, NO_ANSWER, problem, text } from './capture';
import {
  lease,
  type OperationsData,
  prepareOperationsData,
  restoreDeadEvent,
} from './operationsData';

/** The catalogue of documents/Design/AdminScreens.md §9: failed events and unknown payments. */
const capture = captureInto('operations');

test.use({
  contextOptions: { reducedMotion: 'reduce' },
  launchOptions: { args: ['--lang=tr-TR'] },
});
// In order: some captures change the records that others show.
test.describe.configure({ mode: 'default' });

let admin: AdminApi;
let data: OperationsData;

test.beforeAll(async () => {
  test.setTimeout(240_000);
  admin = await AdminApi.login();
  data = await prepareOperationsData(admin);
});
test.afterAll(() => admin.close());

test.beforeEach(async ({ context, baseURL }) => {
  const cookies = await admin.client.sessionCookies();
  await context.addCookies(cookies.map((cookie) => ({ ...cookie, url: baseURL ?? '' })));
});

const LOST = (route: Route) => route.abort('connectionreset');
const button = (page: Page, name: string) => page.getByRole('button', { name, exact: true });
const inDialog = (page: Page, name: string) =>
  page.getByRole('dialog').getByRole('button', { name, exact: true });
const openDetails = (page: Page) =>
  page.getByRole('button', { name: 'Ayrıntılar: ' }).first().click();

// ---------------------------------------------------------------------------------- overview

capture('dashboard', 'numbers', () => ({
  path: '/admin/dashboard',
  ready: heading('İlgilenilmesi gerekenler'),
}));
capture('dashboard', 'focus', () => ({
  path: '/admin/dashboard',
  ready: heading('İlgilenilmesi gerekenler'),
  act: async (page) => {
    await page.getByRole('link', { name: /^Sonuç belirsiz/ }).focus();
    // The menu is sticky and would be drawn at the scrolled position.
    await page.evaluate(() => window.scrollTo(0, 0));
  },
}));
capture('dashboard', 'loading', () => ({
  path: '/admin/dashboard',
  ready: text('Sayılar yükleniyor…'),
  prepare: answerRequest('/admin/operations/summary', {}, NO_ANSWER),
}));

// ---------------------------------------------------------------------------------- events

const oneEvent = heading('Filtreye uyan 1 olay');
const eventPath = (orderId: string) =>
  `/admin/events?aggregateId=${orderId}&eventType=OrderCreated`;

capture('events', 'retry-scheduled', () => ({
  path: eventPath(data.retriedOrder),
  ready: oneEvent,
  act: async (page) => {
    await openDetails(page);
    return page.getByText('Son deneme hata verdi.');
  },
}));
capture('events', 'view-dead', () => ({
  path: '/admin/events?status=DEAD_LETTER',
  ready: heading(/^Filtreye uyan \d+ olay$/),
}));
capture('events', 'dead-letter', () => ({
  path: eventPath(data.deadOrder),
  ready: oneEvent,
  act: async (page) => {
    await openDetails(page);
    return button(page, 'Yeniden işle');
  },
}));

async function openReplay(page: Page) {
  await restoreDeadEvent(data.deadOrder);
  await page.reload();
  await openDetails(page);
  await button(page, 'Yeniden işle').click();
}
const answerReplay = (answer: (route: Route) => unknown) => (page: Page) =>
  page.route('**/api/v1/admin/events/*/replay', answer);

capture('replay', 'dialog', () => ({
  path: eventPath(data.deadOrder),
  ready: oneEvent,
  act: async (page) => {
    await openReplay(page);
    return page.getByRole('dialog');
  },
}));
capture('replay', 'pending', () => ({
  path: eventPath(data.deadOrder),
  ready: oneEvent,
  prepare: answerReplay(NO_ANSWER),
  act: async (page) => {
    await openReplay(page);
    await inDialog(page, 'Yeniden işle').click();
    return inDialog(page, 'Kuyruğa alınıyor…');
  },
}));
capture('replay', 'refused', () => ({
  path: eventPath(data.deadOrder),
  ready: oneEvent,
  act: async (page) => {
    await openReplay(page);
    // Another administrator is faster.
    const { items } = await admin.client.get<{ items: { eventId: string }[] }>(
      `/admin/events?aggregateId=${data.deadOrder}&eventType=OrderCreated`,
    );
    await admin.client.send('POST', `/admin/events/${items[0]?.eventId}/replay`);
    await inDialog(page, 'Yeniden işle').click();
    return page.getByText('Olay kuyruğa alınmadı');
  },
}));
capture('replay', 'outcome-unknown', () => ({
  path: eventPath(data.deadOrder),
  ready: oneEvent,
  prepare: answerReplay(LOST),
  act: async (page) => {
    await openReplay(page);
    await inDialog(page, 'Yeniden işle').click();
    return page.getByText('kuyruğa alınıp alınmadığı bilinmiyor');
  },
}));
capture('replay', 'done', () => ({
  path: eventPath(data.deadOrder),
  ready: oneEvent,
  act: async (page) => {
    await openReplay(page);
    await inDialog(page, 'Yeniden işle').click();
    return page.getByText('kuyruğa alındı');
  },
}));

// ---------------------------------------------------------------------------------- payments

const onePayment = heading('Filtreye uyan 1 ödeme');
const paymentPath = (orderId: string | undefined) => `/admin/payments?orderId=${orderId}`;

async function openReconcile(page: Page) {
  await openDetails(page);
  await button(page, 'Mutabakatı tetikle').click();
}
const answerReconcile = (answer: (route: Route) => unknown) => (page: Page) =>
  page.route('**/api/v1/admin/payments/*/reconcile', answer);

capture('payments', 'view-unknown', () => ({
  path: '/admin/payments?status=UNKNOWN',
  ready: heading(/^Filtreye uyan \d+ ödeme$/),
}));
capture('payments', 'view-overdue', () => ({
  path: '/admin/payments?status=UNKNOWN&overdue=true',
  ready: heading(/^Filtreye uyan \d+ ödeme$/),
}));
capture('payments', 'unknown', () => ({
  path: paymentPath(data.heldOrder),
  ready: onePayment,
  act: async (page) => {
    await openDetails(page);
    return button(page, 'Mutabakatı tetikle');
  },
}));
capture('payments', 'overdue', () => ({
  path: paymentPath(data.overdueOrder),
  ready: onePayment,
  act: async (page) => {
    await openDetails(page);
    return page.getByText('Mutabakat süresi geçti');
  },
}));
capture('reconcile', 'dialog', () => ({
  path: paymentPath(data.heldOrder),
  ready: onePayment,
  act: async (page) => {
    await openReconcile(page);
    return page.getByRole('dialog');
  },
}));
capture('reconcile', 'dialog-overdue', () => ({
  path: paymentPath(data.overdueOrder),
  ready: onePayment,
  act: async (page) => {
    await openReconcile(page);
    return page.getByRole('dialog');
  },
}));
capture('reconcile', 'pending', () => ({
  path: paymentPath(data.heldOrder),
  ready: onePayment,
  prepare: answerReconcile(NO_ANSWER),
  act: async (page) => {
    await openReconcile(page);
    await inDialog(page, 'Mutabakatı tetikle').click();
    return page.getByText('Sağlayıcının yanıtı bekleniyor…');
  },
}));
capture('reconcile', 'in-progress', () => ({
  path: paymentPath(data.heldOrder),
  ready: onePayment,
  act: async (page) => {
    await openReconcile(page);
    await lease(data.heldOrder, true);
    await inDialog(page, 'Mutabakatı tetikle').click();
    await page.getByText('başka bir işlemde sürüyor').waitFor();
    await lease(data.heldOrder, false);
  },
}));
capture('reconcile', 'outcome-unknown', () => ({
  path: paymentPath(data.heldOrder),
  ready: onePayment,
  prepare: answerReconcile(LOST),
  act: async (page) => {
    await openReconcile(page);
    await inDialog(page, 'Mutabakatı tetikle').click();
    return page.getByText('tamamlanıp tamamlanmadığı bilinmiyor');
  },
}));
capture('reconcile', 'server-error', () => ({
  path: paymentPath(data.heldOrder),
  ready: onePayment,
  prepare: answerReconcile(problem(500, 'INTERNAL_ERROR')),
  act: async (page) => {
    await openReconcile(page);
    await inDialog(page, 'Mutabakatı tetikle').click();
    return page.getByText('INTERNAL_ERROR');
  },
}));
capture('reconcile', 'still-unknown', () => ({
  path: paymentPath(data.heldOrder),
  ready: onePayment,
  act: async (page) => {
    await openReconcile(page);
    await inDialog(page, 'Mutabakatı tetikle').click();
    return page.getByText('Sonuç hâlâ belirsiz.');
  },
}));

/** A real outcome, with another payment for every width. */
function captureOutcome(
  state: string,
  ordersOf: (all: OperationsData) => string[],
  done: string,
  action = 'Mutabakatı tetikle',
) {
  capture('reconcile', state, () => {
    const orders = [...ordersOf(data)];
    return {
      path: '/admin/payments?status=UNKNOWN',
      ready: heading(/^Filtreye uyan \d+ ödeme$/),
      act: async (page) => {
        await page.goto(paymentPath(orders.shift()));
        await openReconcile(page);
        await inDialog(page, action).click();
        return page.getByText(done);
      },
    };
  });
}
captureOutcome('succeeded', ({ succeededOrders }) => succeededOrders, 'Ödeme başarılı.');
captureOutcome('failed', ({ failedOrders }) => failedOrders, 'Ödeme başarısız.');
captureOutcome('voided', ({ voidedOrders }) => voidedOrders, 'Ödeme iptal edildi.', 'İptal iste');
