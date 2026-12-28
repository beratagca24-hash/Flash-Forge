import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { product, PRODUCT_ID, stock } from '../../../tests/adminRecords';
import {
  ADMIN,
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
  backend = installFakeBackend();
  backend.user = ADMIN;
  vi.spyOn(window, 'scrollTo').mockImplementation(() => undefined);
});

afterEach(() => {
  backend.uninstall();
  vi.useRealTimers();
  vi.restoreAllMocks();
});

const field = (label: string) => screen.getByLabelText(label);
/** The account menu has one as well. */
const formAlert = () => within(screen.getByRole('main')).getByRole('alert');
const bodies = (route: string): unknown[] =>
  backend.to(route).map(({ body }) => JSON.parse(body ?? 'null') as unknown);
async function fill(label: string, value: string) {
  await userEvent.clear(field(label));
  if (value !== '') {
    await userEvent.type(field(label), value);
  }
}
const lost = () => Promise.reject(new TypeError('connection reset'));

describe('new product', () => {
  const CREATE = 'POST /admin/products';
  const submit = () => userEvent.click(screen.getByRole('button', { name: 'Ürünü oluştur' }));

  async function openFilled() {
    renderApp('/admin/products/new');
    await screen.findByRole('heading', { level: 1, name: 'Yeni ürün' });
    await fill('Ürün kodu (SKU)', ' FF-9 ');
    await fill('Ürün adı', 'Şarj Standı');
    await fill('Normal fiyat', '1.299,90');
  }

  it('creates the product with the amount as text, and offers the next steps', async () => {
    const created = product({ sku: 'FF-9', name: 'Şarj Standı' });
    backend.once(CREATE, () => json(created, 201));
    await openFilled();
    await submit();

    const done = await screen.findByRole('group', { name: 'Ürün oluşturuldu' });
    await waitFor(() => expect(done).toHaveFocus());
    // No description: the field is optional and an empty one is not sent.
    expect(bodies(CREATE)).toEqual([
      { sku: 'FF-9', name: 'Şarj Standı', unitPrice: '1299.90', currency: 'TRY' },
    ]);
    expect(within(done).getByRole('link', { name: 'Stok ekle' })).toHaveAttribute(
      'href',
      `/admin/inventory?productId=${PRODUCT_ID}`,
    );

    await userEvent.click(within(done).getByRole('button', { name: 'Yeni ürün ekle' }));
    expect(field('Ürün kodu (SKU)')).toHaveValue('');
  });

  it('marks every wrong field, puts the focus on the first and sends nothing', async () => {
    renderApp('/admin/products/new');
    await screen.findByRole('heading', { name: 'Yeni ürün' });
    await fill('Ürün adı', 'x'.repeat(201));
    await fill('Normal fiyat', '1299.90');
    await fill('Para birimi', 'lira');
    await submit();

    expect(formAlert()).toHaveTextContent('Kaydedilmedi. İşaretli alanları düzeltin.');
    expect(field('Ürün kodu (SKU)')).toHaveFocus();
    expect(field('Ürün kodu (SKU)')).toHaveAccessibleDescription(/Ürün kodunu girin\./);
    expect(field('Ürün adı')).toHaveAccessibleDescription(
      'En fazla 200 karakter girin (şu an 201).',
    );
    expect(field('Normal fiyat')).toHaveAccessibleDescription(/kuruş için virgül/);
    expect(field('Para birimi')).toHaveAccessibleDescription(/Üç harfli kodu girin/);
    expect(backend.to(CREATE)).toHaveLength(0);
  });

  it.each([
    ['PRODUCT_SKU_ALREADY_EXISTS', 409, 'Ürün kodu (SKU)', /Bu ürün kodu kayıtlı/],
    ['VALIDATION_FAILED', 400, 'Para birimi', /Bu para birimi tanınmıyor/],
  ])('shows %s at its field and keeps the input', async (code, status, label, message) => {
    backend.once(CREATE, () => problem(status, code));
    await openFilled();
    await submit();

    await waitFor(() => expect(field(label)).toHaveFocus());
    expect(field(label)).toHaveAccessibleDescription(message);
    expect(formAlert()).toHaveTextContent(code);
    expect(field('Ürün adı')).toHaveValue('Şarj Standı');
    expect(field('Normal fiyat')).toHaveValue('1.299,90');
  });

  it('is sent once by a double click and is not repeated after a lost answer', async () => {
    const answer = deferred<Response>();
    backend.once(CREATE, () => answer.promise.then(lost));
    await openFilled();
    await userEvent.dblClick(screen.getByRole('button', { name: 'Ürünü oluştur' }));
    expect(await screen.findByRole('button', { name: 'Oluşturuluyor…' })).toHaveAttribute(
      'aria-disabled',
      'true',
    );
    answer.resolve(json({}));

    // This request has no idempotency key.
    const message = await screen.findByText(/oluşturulup oluşturulmadığı bilinmiyor/);
    await waitFor(() => expect(message.closest('[role=alert]')).toHaveFocus());
    expect(backend.to(CREATE)).toHaveLength(1);
  });
});

describe('product to edit', () => {
  const PATH = `/admin/products/${PRODUCT_ID}`;
  const PATCH = `PATCH ${PATH}`;
  const submit = () => userEvent.click(screen.getByRole('button', { name: 'Değişiklikleri kaydet' }));

  function onSale() {
    backend.always(`GET /products/${PRODUCT_ID}`, () => json(product()));
  }

  function offSale() {
    backend.always(`GET /products/${PRODUCT_ID}`, () => problem(404, 'PRODUCT_NOT_FOUND'));
    backend.always('GET /admin/inventory', () =>
      json(pageOf([stock({ productStatus: 'INACTIVE' })])),
    );
  }

  it('starts with the current values and sends only what was changed', async () => {
    onSale();
    backend.once(PATCH, () => json(product({ unitPrice: '1350.00', status: 'INACTIVE' })));
    renderApp(PATH);
    await screen.findByRole('heading', { level: 1, name: 'Kulaklık' });
    expect(field('Ürün adı')).toHaveValue('Kulaklık');
    expect(field('Açıklama (isteğe bağlı)')).toHaveValue('Hafif');
    expect(field('Normal fiyat')).toHaveValue('1.299,90');
    // They cannot be changed.
    expect(screen.queryByLabelText(/Ürün kodu/)).not.toBeInTheDocument();
    expect(screen.queryByLabelText('Para birimi')).not.toBeInTheDocument();

    await fill('Normal fiyat', '1.350');
    await userEvent.selectOptions(field('Durum'), 'Satışta değil');
    await submit();

    const notice = await screen.findByText('Değişiklikler kaydedildi.');
    await waitFor(() => expect(notice.closest('[role=status]')).toHaveFocus());
    expect(bodies(PATCH)).toEqual([{ unitPrice: '1350.00', status: 'INACTIVE' }]);
    // The answer has every value, although the product is not public any more.
    expect(field('Normal fiyat')).toHaveValue('1.350,00');
  });

  it('removes a description, and sends nothing without a change', async () => {
    onSale();
    backend.once(PATCH, () => json(product({ description: null })));
    renderApp(PATH);
    await screen.findByRole('heading', { level: 1, name: 'Kulaklık' });

    // The same amount in another form is no change.
    await fill('Normal fiyat', '1299,9');
    await submit();
    expect(formAlert()).toHaveTextContent('Değişiklik yok.');
    expect(backend.to(PATCH)).toHaveLength(0);

    await fill('Açıklama (isteğe bağlı)', '');
    await submit();
    await screen.findByText('Değişiklikler kaydedildi.');
    expect(bodies(PATCH)).toEqual([{ description: '' }]);
  });

  it('never overwrites what the API does not tell about a product off sale', async () => {
    offSale();
    backend.once(PATCH, () => json(product()));
    renderApp(PATH);
    await screen.findByRole('heading', { level: 1, name: 'Kulaklık' });
    expect(field('Normal fiyat')).toHaveValue('');
    expect(field('Normal fiyat')).toHaveAccessibleDescription(
      'Kayıtlı fiyat gösterilemiyor. Boş bırakırsanız değişmez.',
    );
    expect(field('Açıklama (isteğe bağlı)')).toHaveAccessibleDescription(
      'Kayıtlı açıklama gösterilemiyor. Boş bırakırsanız değişmez.',
    );

    await userEvent.selectOptions(field('Durum'), 'Satışta');
    await submit();

    await screen.findByText('Değişiklikler kaydedildi.');
    expect(bodies(PATCH)).toEqual([{ status: 'ACTIVE' }]);
  });

  it('shows a refused price at its field and keeps it', async () => {
    onSale();
    backend.once(PATCH, () => problem(400, 'VALIDATION_FAILED'));
    renderApp(PATH);
    await screen.findByRole('heading', { level: 1, name: 'Kulaklık' });
    await fill('Normal fiyat', '10');
    await submit();

    await waitFor(() => expect(field('Normal fiyat')).toHaveFocus());
    expect(field('Normal fiyat')).toHaveAccessibleDescription(/kampanya fiyatının altına inemez/);
    expect(field('Normal fiyat')).toHaveValue('10');
  });

  it('says when no product has the ID, and when the address has none', async () => {
    backend.always(`GET /products/${PRODUCT_ID}`, () => problem(404, 'PRODUCT_NOT_FOUND'));
    const { router } = renderApp(PATH);
    expect(await screen.findByRole('heading', { name: 'Ürün bulunamadı' })).toBeVisible();

    await router.navigate('/admin/products/5');
    expect(await screen.findByRole('heading', { name: 'Ürün bağlantısı geçersiz' })).toBeVisible();
  });
});

describe('stock adjustment', () => {
  const ADJUST = `POST /admin/inventory/${PRODUCT_ID}/adjustments`;
  const LIST = 'GET /admin/inventory';
  const adjusted = (delta: number) =>
    json({ productId: PRODUCT_ID, delta, onHand: 50 + delta, reserved: 5, available: 45 + delta });
  const keys = () => backend.to(ADJUST).map(({ headers }) => headers.get('Idempotency-Key'));
  const opener = () => screen.getByRole('button', { name: 'Stok düzelt: Kulaklık' });
  const dialog = () => screen.getByRole('dialog', { name: 'Stok düzelt' });

  async function open() {
    backend.always(LIST, () => json(pageOf([stock()])));
    renderApp('/admin/inventory');
    await userEvent.click(await screen.findByRole('button', { name: 'Stok düzelt: Kulaklık' }));
  }

  async function openFilled(quantity = '7') {
    await open();
    await userEvent.type(field('Adet'), quantity);
    await userEvent.type(field('Gerekçe'), 'Sayım farkı');
  }

  const submit = (name = 'Stoğu düzelt') =>
    userEvent.click(within(dialog()).getByRole('button', { name }));

  it('removes stock with a reason and a key, and shows the new numbers', async () => {
    backend.once(ADJUST, () => adjusted(-7));
    await openFilled();
    await userEvent.click(field('Stok düş'));
    expect(field('Adet')).toHaveAccessibleDescription('Eldeki stok 50 iken 43 olur.');
    const loads = backend.queriesTo(LIST).length;
    await submit();

    const notice = await screen.findByText(/stoğu 7 adet azaltıldı/);
    expect(notice).toHaveTextContent('Eldeki: 43, ayrılan: 5, kullanılabilir: 38.');
    await waitFor(() => expect(notice.closest('[role=status]')).toHaveFocus());
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(bodies(ADJUST)).toEqual([{ delta: -7, reason: 'Sayım farkı' }]);
    expect(keys()).toEqual([expect.stringMatching(/^[0-9a-f-]{36}$/)]);
    await waitFor(() => expect(backend.queriesTo(LIST).length).toBe(loads + 1));
  });

  it('checks the quantity and the reason first', async () => {
    await open();
    await userEvent.type(field('Adet'), '0');
    await submit();

    expect(field('Adet')).toHaveFocus();
    expect(field('Adet')).toHaveAccessibleDescription(/1 veya daha büyük bir tam sayı/);
    expect(field('Gerekçe')).toHaveAccessibleDescription(/Gerekçeyi girin\./);
    expect(backend.to(ADJUST)).toHaveLength(0);
  });

  it('shows a conflict at the quantity, keeps the input and takes a new key', async () => {
    backend.once(ADJUST, () => problem(409, 'INVENTORY_ADJUSTMENT_CONFLICT'));
    backend.once(ADJUST, () => adjusted(-4));
    await openFilled('49');
    await userEvent.click(field('Stok düş'));
    await submit();
    await waitFor(() => expect(field('Adet')).toHaveFocus());
    expect(field('Adet')).toHaveAccessibleDescription(/ayrılan adedin altına inemez/);
    expect(field('Adet')).toHaveValue('49');
    expect(field('Gerekçe')).toHaveValue('Sayım farkı');

    await fill('Adet', '4');
    await submit();

    await screen.findByText(/stoğu 4 adet azaltıldı/);
    expect(new Set(keys()).size).toBe(2);
  });

  it('is repeated by itself and by hand with one key while the outcome is unknown', async () => {
    await openFilled();
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const user = userEvent.setup({ advanceTimers: (ms) => vi.advanceTimersByTime(ms) });
    backend.always(ADJUST, lost);
    await user.click(within(dialog()).getByRole('button', { name: 'Stoğu düzelt' }));
    expect(await screen.findByText('Yanıt alınamadı, yeniden deneniyor…')).toBeInTheDocument();
    // While it runs, the dialog stays: its result has to be seen.
    await user.keyboard('{Escape}');
    expect(dialog()).toBeInTheDocument();
    await vi.advanceTimersByTimeAsync(5_000);

    const message = await screen.findByText(/uygulanıp uygulanmadığı bilinmiyor/);
    expect(message).toHaveTextContent('Yeniden denemek güvenlidir');
    await waitFor(() => expect(message.closest('[role=alert]')).toHaveFocus());
    expect(keys()).toHaveLength(3);
    // Only the same action can be repeated.
    expect(field('Adet')).toHaveAttribute('readonly');
    expect(field('Stok düş')).toBeDisabled();
    expect(field('Stok ekle')).toBeEnabled();
    expect(field('Stok ekle')).toBeChecked();

    backend.always(ADJUST, () => {
      const answer = adjusted(7);
      answer.headers.set('Idempotent-Replayed', 'true');
      return answer;
    });
    await user.click(within(dialog()).getByRole('button', { name: 'Yeniden dene' }));

    expect(await screen.findByText(/stoğu 7 adet artırıldı/)).toBeInTheDocument();
    expect(keys()).toHaveLength(4);
    expect(new Set(keys()).size).toBe(1);
  });

  it('is sent once by a double click', async () => {
    const answer = deferred<Response>();
    backend.once(ADJUST, () => answer.promise);
    await openFilled();
    await userEvent.dblClick(within(dialog()).getByRole('button', { name: 'Stoğu düzelt' }));
    await userEvent.click(within(dialog()).getByRole('button', { name: 'Kaydediliyor…' }));
    answer.resolve(adjusted(7));

    await screen.findByText(/stoğu 7 adet artırıldı/);
    expect(backend.to(ADJUST)).toHaveLength(1);
  });

  it('takes the focus into the dialog and gives it back with Escape and "Vazgeç"', async () => {
    await open();
    expect(field('Stok ekle')).toHaveFocus();
    await userEvent.keyboard('{Escape}');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(opener()).toHaveFocus();

    await userEvent.click(opener());
    await submit('Vazgeç');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(opener()).toHaveFocus();
    expect(backend.to(ADJUST)).toHaveLength(0);
  });
});
