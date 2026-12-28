import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import {
  campaign,
  CAMPAIGN_ID,
  product,
  PRODUCT_ID,
  uuid,
} from '../../../tests/adminRecords';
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

const STORED = 'flashforge:user:recent-campaigns';
const PATH = `/admin/campaigns/${CAMPAIGN_ID}`;
const ROUTE = `GET ${PATH}`;
const OFFER = `PUT ${PATH}/products/${PRODUCT_ID}`;

let backend: FakeBackend;

beforeEach(() => {
  vi.stubEnv('TZ', 'Europe/Istanbul');
  backend = installFakeBackend();
  backend.user = ADMIN;
  vi.spyOn(window, 'scrollTo').mockImplementation(() => undefined);
});

afterEach(() => {
  backend.uninstall();
  localStorage.clear();
  vi.unstubAllEnvs();
  vi.restoreAllMocks();
});

const field = (label: string) => screen.getByLabelText(label);
/** The account menu has one as well. */
const formAlert = () => within(screen.getByRole('main')).getByRole('alert');
const formAlerts = () => within(screen.getByRole('main')).getAllByRole('alert');
const button = (name: string) => screen.getByRole('button', { name });
const bodies = (route: string): unknown[] =>
  backend.to(route).map(({ body }) => JSON.parse(body ?? 'null') as unknown);
async function fill(label: string, value: string) {
  await userEvent.clear(field(label));
  if (value !== '') {
    await userEvent.type(field(label), value);
  }
}
const lost = () => Promise.reject(new TypeError('connection reset'));

describe('campaign list', () => {
  it('says what it contains, and shows the active campaigns', async () => {
    backend.always('GET /campaigns/active', () =>
      json(pageOf([{ ...campaign({ effectiveStatus: 'ACTIVE' }), offers: [{}, {}] }])),
    );
    renderApp('/admin/campaigns');

    expect(await screen.findByRole('heading', { name: '1 aktif kampanya' })).toBeVisible();
    expect(
      screen.getByText(/Sistem taslak, yaklaşan ve bitmiş kampanyaları listelemez/),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Yönet: Yıl Sonu' })).toHaveAttribute('href', PATH);
    expect(Object.fromEntries(backend.queriesTo('GET /campaigns/active').at(-1) ?? [])).toEqual({
      page: '0',
      size: '20',
      sort: 'endsAt,asc',
    });
  });

  it('opens a campaign by its ID, and only by a whole one', async () => {
    backend.always(ROUTE, () => json(campaign()));
    const { address } = renderApp('/admin/campaigns');
    await userEvent.type(await screen.findByLabelText('Kampanya kimliği'), 'abc{Enter}');
    expect(field('Kampanya kimliği')).toHaveFocus();
    expect(field('Kampanya kimliği')).toHaveAccessibleDescription(/Kimliğin tamamını girin/);
    expect(address()).toBe('/admin/campaigns');

    await fill('Kampanya kimliği', ` ${CAMPAIGN_ID} `);
    await userEvent.click(button('Kampanyayı aç'));

    expect(await screen.findByRole('heading', { level: 1, name: 'Yıl Sonu' })).toBeVisible();
    expect(address()).toBe(PATH);
  });
});

describe('recently opened campaigns', () => {
  const recent = async () =>
    within(await screen.findByRole('region', { name: 'Son açılanlar' }));

  it('remembers an opened campaign by its ID only, the newest first and at most ten', async () => {
    const older = Array.from({ length: 10 }, (_, index) => uuid(100 + index));
    localStorage.setItem(STORED, older.join(','));
    backend.always(ROUTE, () => json(campaign()));
    renderApp(PATH);
    await screen.findByRole('heading', { level: 1, name: 'Yıl Sonu' });

    expect(localStorage.getItem(STORED)).toBe([CAMPAIGN_ID, ...older.slice(0, 9)].join(','));
  });

  it('loads every remembered campaign and ignores what is not an ID', async () => {
    localStorage.setItem(STORED, `../orders,${CAMPAIGN_ID},<b>,${CAMPAIGN_ID},${uuid(9)}`);
    backend.always(ROUTE, () => json(campaign()));
    // Of another database, for example after a reset.
    backend.always(`GET /admin/campaigns/${uuid(9)}`, () => problem(404, 'CAMPAIGN_NOT_FOUND'));
    renderApp('/admin/campaigns');

    const link = await (await recent()).findByRole('link', { name: 'Yıl Sonu' });
    expect(link).toHaveAttribute('href', PATH);
    expect((await recent()).getByText('Taslak')).toBeInTheDocument();
    await waitFor(async () => expect((await recent()).getAllByRole('listitem')).toHaveLength(1));
    expect(backend.to(ROUTE)).toHaveLength(1);
  });

  it('does not remember an unknown campaign', async () => {
    backend.always(ROUTE, () => problem(404, 'CAMPAIGN_NOT_FOUND'));
    renderApp(PATH);

    expect(await screen.findByRole('heading', { name: 'Kampanya bulunamadı' })).toBeVisible();
    expect(localStorage.getItem(STORED)).toBeNull();
  });

  it('forgets them at logout', async () => {
    localStorage.setItem(STORED, CAMPAIGN_ID);
    backend.always(ROUTE, () => json(campaign()));
    renderApp('/admin/campaigns');
    await (await recent()).findByRole('link', { name: 'Yıl Sonu' });

    await userEvent.click(button('Çıkış yap'));

    await waitFor(() => expect(localStorage.getItem(STORED)).toBeNull());
  });
});

describe('new campaign', () => {
  const CREATE = 'POST /admin/campaigns';
  const submit = () => userEvent.click(button('Taslağı oluştur'));

  async function openFilled() {
    renderApp('/admin/campaigns/new');
    await screen.findByRole('heading', { level: 1, name: 'Yeni kampanya' });
    await fill('Kampanya adı', 'Yıl Sonu');
    await fill('Başlangıç', '2027-01-01T10:00');
    await fill('Bitiş', '2027-01-06T00:00');
  }

  it('creates a draft with the local times as instants, and remembers it', async () => {
    backend.once(CREATE, () => json(campaign(), 201));
    await openFilled();
    expect(screen.getByText(/saat dilimindedir \(Europe\/Istanbul\)/)).toBeInTheDocument();
    await submit();

    const focused = await screen.findByRole('group', { name: 'Taslak oluşturuldu' });
    await waitFor(() => expect(focused).toHaveFocus());
    expect(bodies(CREATE)).toEqual([
      {
        name: 'Yıl Sonu',
        startsAt: '2027-01-01T07:00:00.000Z',
        endsAt: '2027-01-05T21:00:00.000Z',
      },
    ]);
    expect(screen.getByRole('link', { name: 'Kampanyaya ürün ekle' })).toHaveAttribute(
      'href',
      PATH,
    );
    expect(localStorage.getItem(STORED)).toBe(CAMPAIGN_ID);
  });

  it('checks the name and the order of the times', async () => {
    await openFilled();
    await fill('Kampanya adı', '  ');
    await fill('Bitiş', '2027-01-01T10:00');
    await submit();

    expect(field('Kampanya adı')).toHaveFocus();
    expect(field('Kampanya adı')).toHaveAccessibleDescription('Kampanya adını girin.');
    expect(field('Bitiş')).toHaveAccessibleDescription('Bitiş, başlangıçtan sonra olmalı.');
    expect(backend.to(CREATE)).toHaveLength(0);
  });

  it('warns after a lost answer that a second draft may be created', async () => {
    backend.once(CREATE, lost);
    await openFilled();
    await submit();

    expect(await screen.findByText(/ikinci bir taslak oluşabilir/)).toBeInTheDocument();
    expect(backend.to(CREATE)).toHaveLength(1);
    expect(field('Kampanya adı')).toHaveValue('Yıl Sonu');
  });
});

describe('draft', () => {
  const PATCH = `PATCH ${PATH}`;

  async function open() {
    backend.always(ROUTE, () => json(campaign()));
    renderApp(PATH);
    await screen.findByRole('heading', { level: 1, name: 'Yıl Sonu' });
  }

  it('sends only the changed values', async () => {
    await open();
    expect(field('Başlangıç')).toHaveValue('2027-01-01T10:00');
    await userEvent.click(button('Değişiklikleri kaydet'));
    expect(formAlert()).toHaveTextContent('Değişiklik yok.');

    const moved = campaign({ endsAt: '2027-01-06T21:00:00Z' });
    backend.once(PATCH, () => json(moved));
    backend.always(ROUTE, () => json(moved));
    await fill('Bitiş', '2027-01-07T00:00');
    await userEvent.click(button('Değişiklikleri kaydet'));

    expect(await screen.findByText('Değişiklikler kaydedildi.')).toBeInTheDocument();
    expect(bodies(PATCH)).toEqual([{ endsAt: '2027-01-06T21:00:00.000Z' }]);
    await waitFor(() => expect(field('Bitiş')).toHaveValue('2027-01-07T00:00'));
  });

  it('shows the real state when the campaign is not a draft any more', async () => {
    await open();
    backend.once(PATCH, () => problem(409, 'CAMPAIGN_INVALID_TRANSITION'));
    backend.always(ROUTE, () =>
      json(campaign({ status: 'PUBLISHED', effectiveStatus: 'SCHEDULED' })),
    );
    backend.always(`GET /campaigns/${CAMPAIGN_ID}`, () => json({ ...campaign(), offers: [] }));
    await fill('Kampanya adı', 'Başka');
    await userEvent.click(button('Değişiklikleri kaydet'));

    expect(await screen.findByText('Yakında')).toBeInTheDocument();
    expect(screen.queryByLabelText('Kampanya adı')).not.toBeInTheDocument();
  });

  it('says that saved products are not listed, and shows those of this visit', async () => {
    await open();
    expect(
      screen.getByText(/Sistem bir taslağın kayıtlı ürünlerini listelemez/),
    ).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Bu ziyarette ürün kaydedilmedi' })).toBeVisible();
    backend.always('GET /products', () => json(pageOf([product()])));
    backend.once(OFFER, () => problem(400, 'VALIDATION_FAILED'));
    backend.once(OFFER, () =>
      json({
        campaignId: CAMPAIGN_ID,
        productId: PRODUCT_ID,
        salePrice: '899.90',
        maxQuantityPerCustomer: 2,
      }),
    );

    await userEvent.click(button('Ürün ekle'));
    const search = field('Ürün adı, kodu veya kimliği');
    expect(search).toHaveFocus();
    await userEvent.type(search, 'kulak{Enter}');
    await waitFor(() =>
      expect(backend.queriesTo('GET /products').at(-1)?.get('q')).toBe('kulak'),
    );
    await userEvent.click(await screen.findByRole('button', { name: 'Seç: Kulaklık' }));
    expect(field('Kampanya fiyatı')).toHaveFocus();
    expect(screen.getByText('Normal fiyat: ₺1.299,90')).toBeInTheDocument();

    // Checked before anything is sent.
    await fill('Kampanya fiyatı', '1.299,91');
    await fill('Müşteri başına en fazla adet (isteğe bağlı)', '0');
    await userEvent.click(button('Ürünü kaydet'));
    expect(field('Kampanya fiyatı')).toHaveAccessibleDescription(/normal fiyattan yüksek olamaz/);
    expect(field('Müşteri başına en fazla adet (isteğe bağlı)')).toBeInvalid();
    await fill('Kampanya fiyatı', '0');
    await userEvent.click(button('Ürünü kaydet'));
    expect(field('Kampanya fiyatı')).toHaveAccessibleDescription(/0’dan büyük olmalı/);
    expect(backend.to(OFFER)).toHaveLength(0);

    // Refused by the server: the input stays.
    await fill('Kampanya fiyatı', '899,90');
    await fill('Müşteri başına en fazla adet (isteğe bağlı)', '2');
    await userEvent.click(button('Ürünü kaydet'));
    expect(await screen.findByText(/ürünün normal fiyatını aşamaz/)).toBeInTheDocument();
    expect(field('Kampanya fiyatı')).toHaveValue('899,90');
    await userEvent.click(button('Ürünü kaydet'));

    expect(await screen.findByText('“Kulaklık” kaydedildi.')).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(bodies(OFFER).at(-1)).toEqual({ salePrice: '899.90', maxQuantityPerCustomer: 2 });
    const offers = within(screen.getByRole('table', { name: 'Kampanya ürünleri' }));
    expect(offers.getByText('₺899,90')).toBeInTheDocument();
  });

  it('finds a product off sale by its ID only', async () => {
    await open();
    backend.always(`GET /products/${PRODUCT_ID}`, () => problem(404, 'PRODUCT_NOT_FOUND'));
    await userEvent.click(button('Ürün ekle'));
    await userEvent.type(field('Ürün adı, kodu veya kimliği'), `${PRODUCT_ID}{Enter}`);

    expect(await screen.findByText(/yalnızca kimlikleriyle bulunur/)).toBeInTheDocument();
  });

  it('is not published while the form holds unsaved changes', async () => {
    const PUBLISH = `POST ${PATH}/publish`;
    await open();
    const publish = () => userEvent.click(button('Yayınla'));
    const start = () => within(screen.getByRole('dialog')).getByText('Başlangıç').nextSibling;

    await userEvent.type(field('Kampanya adı'), ' 2');
    await publish();
    const notice = formAlerts().find((alert) => alert.textContent.includes('yayınlanmadı'));
    expect(notice).toHaveTextContent('kaydedilmemiş değişiklikler var');
    expect(notice).toHaveFocus();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();

    // Undoing them opens the way, with the saved values.
    await userEvent.click(button('Değişiklikleri geri al'));
    expect(field('Kampanya adı')).toHaveValue('Yıl Sonu');
    expect(screen.queryByText(/kaydedilmemiş değişiklikler var/)).not.toBeInTheDocument();
    await publish();
    expect(start()).toHaveTextContent('1 Ocak 2027 10:00');
    await userEvent.click(button('Vazgeç'));

    // Saving them does so as well, with the new values.
    await fill('Başlangıç', '2027-01-02T10:00');
    await publish();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    const moved = campaign({ startsAt: '2027-01-02T07:00:00Z' });
    backend.once(PATCH, () => json(moved));
    backend.always(ROUTE, () => json(moved));
    await userEvent.click(button('Değişiklikleri kaydet'));
    await screen.findByText('Değişiklikler kaydedildi.');
    await waitFor(async () => {
      await publish();
      expect(screen.getByRole('dialog')).toBeInTheDocument();
    });
    expect(start()).toHaveTextContent('2 Ocak 2027 10:00');
    expect(backend.to(PUBLISH)).toHaveLength(0);
  });

  it('is published although only spaces were typed around the name', async () => {
    await open();
    await userEvent.type(field('Kampanya adı'), '  ');
    await userEvent.click(button('Yayınla'));

    const dialog = within(screen.getByRole('dialog', { name: 'Kampanya yayınlansın mı?' }));
    expect(dialog.getByText('Bitiş').nextSibling).toHaveTextContent('6 Ocak 2027 00:00');
  });

  it('is published after a confirmation', async () => {
    await open();
    const PUBLISH = `POST ${PATH}/publish`;
    backend.once(PUBLISH, () => problem(409, 'CAMPAIGN_INVALID_TRANSITION'));
    backend.once(PUBLISH, () => json(campaign({ status: 'PUBLISHED' })));
    await userEvent.click(button('Yayınla'));
    const dialog = screen.getByRole('dialog', { name: 'Kampanya yayınlansın mı?' });
    expect(within(dialog).getByText('Yıl Sonu')).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Vazgeç' })).toHaveFocus();
    expect(backend.to(PUBLISH)).toHaveLength(0);

    await userEvent.click(within(dialog).getByRole('button', { name: 'Kampanyayı yayınla' }));
    expect(await within(dialog).findByText(/en az bir ürün olmalı/)).toBeInTheDocument();
    await waitFor(() => expect(within(dialog).getByRole('alert')).toHaveFocus());

    backend.always(ROUTE, () =>
      json(campaign({ status: 'PUBLISHED', effectiveStatus: 'SCHEDULED' })),
    );
    backend.always(`GET /campaigns/${CAMPAIGN_ID}`, () => json({ ...campaign(), offers: [] }));
    await userEvent.click(within(dialog).getByRole('button', { name: 'Kampanyayı yayınla' }));

    expect(await screen.findByText('Kampanya yayınlandı.')).toBeInTheDocument();
    expect(await screen.findByText('Yakında')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Yayınla' })).not.toBeInTheDocument();
  });
});

describe('published campaign', () => {
  const END = `POST ${PATH}/end`;
  const published = (effectiveStatus: 'ACTIVE' | 'ENDED') =>
    campaign({ status: effectiveStatus === 'ENDED' ? 'ENDED' : 'PUBLISHED', effectiveStatus });

  async function open(effectiveStatus: 'ACTIVE' | 'ENDED') {
    backend.always(ROUTE, () => json(published(effectiveStatus)));
    backend.always(`GET /campaigns/${CAMPAIGN_ID}`, () =>
      json({
        ...published(effectiveStatus),
        offers: [
          {
            productId: PRODUCT_ID,
            sku: 'FF-1001',
            name: 'Kulaklık',
            unitPrice: '1299.90',
            currency: 'TRY',
            salePrice: '899.90',
            maxQuantityPerCustomer: null,
          },
        ],
      }),
    );
    renderApp(PATH);
    await screen.findByRole('table', { name: 'Kampanya ürünleri' });
  }

  it('lists its products and changes the price of one', async () => {
    await open('ACTIVE');
    expect(screen.queryByLabelText('Kampanya adı')).not.toBeInTheDocument();
    backend.once(OFFER, () =>
      json({
        campaignId: CAMPAIGN_ID,
        productId: PRODUCT_ID,
        salePrice: '799.90',
        maxQuantityPerCustomer: null,
      }),
    );

    await userEvent.click(button('Değiştir: Kulaklık'));
    expect(field('Kampanya fiyatı')).toHaveValue('899,90');
    await fill('Kampanya fiyatı', '799,90');
    const loads = backend.to(`GET /campaigns/${CAMPAIGN_ID}`).length;
    await userEvent.click(button('Ürünü kaydet'));

    expect(await screen.findByText('“Kulaklık” kaydedildi.')).toBeInTheDocument();
    expect(bodies(OFFER)).toEqual([{ salePrice: '799.90', maxQuantityPerCustomer: null }]);
    // The list comes from the server again.
    await waitFor(() =>
      expect(backend.to(`GET /campaigns/${CAMPAIGN_ID}`)).toHaveLength(loads + 1),
    );
  });

  it('is ended only after a confirmation, and once', async () => {
    await open('ACTIVE');
    const answer = deferred<Response>();
    backend.once(END, () => answer.promise);

    await userEvent.click(button('Kampanyayı bitir'));
    await userEvent.keyboard('{Escape}');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(button('Kampanyayı bitir')).toHaveFocus();
    expect(backend.to(END)).toHaveLength(0);

    await userEvent.click(button('Kampanyayı bitir'));
    const dialog = within(screen.getByRole('dialog', { name: 'Kampanya bitirilsin mi?' }));
    await userEvent.dblClick(dialog.getByRole('button', { name: 'Kampanyayı bitir' }));
    expect(await dialog.findByRole('button', { name: 'Bitiriliyor…' })).toBeInTheDocument();
    backend.always(ROUTE, () => json(published('ENDED')));
    answer.resolve(json(published('ENDED')));

    expect(await screen.findByText('Kampanya bitirildi.')).toBeInTheDocument();
    expect(await screen.findByText('Sona erdi')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Kampanyayı bitir' })).not.toBeInTheDocument();
    expect(backend.to(END)).toHaveLength(1);
  });

  it('leads to the current state when nobody knows whether it was ended', async () => {
    await open('ACTIVE');
    backend.once(END, lost);
    await userEvent.click(button('Kampanyayı bitir'));
    const dialog = within(screen.getByRole('dialog'));
    await userEvent.click(dialog.getByRole('button', { name: 'Kampanyayı bitir' }));

    expect(await dialog.findByText(/tamamlanıp tamamlanmadığı bilinmiyor/)).toBeInTheDocument();
    expect(backend.to(END)).toHaveLength(1);
  });

  it('offers no changes once it has ended', async () => {
    await open('ENDED');

    expect(screen.getByText('₺899,90')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Değiştir|Ürün ekle|bitir|Yayınla/ })).toBeNull();
  });
});
