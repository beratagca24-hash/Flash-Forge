import type { AdminApi, CreatedProduct } from '../support/admin';

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;

/** sku → name, price and description. The products are created once and used again by later runs. */
const PRODUCTS = {
  'FF-SES-101': [
    'Kablosuz Kulak Üstü Kulaklık',
    '3499.90',
    'Etkin gürültü engelleme ve tek şarjla 40 saate kadar kullanım.\n\nKatlanabilir gövdesi ve taşıma çantası sayesinde yolculuklarda kolayca taşınır. Aynı anda iki cihaza bağlanır; telefonla görüşürken bilgisayardaki sesi otomatik olarak durdurur.',
  ],
  'FF-SES-102': ['Taşınabilir Bluetooth Hoparlör', '1899.00', 'Suya dayanıklı, 12 saat pil ömrü.'],
  'FF-SES-103': [
    'Kablosuz Kulak İçi Kulaklık',
    '1249.90',
    'Şarj kutusuyla birlikte 24 saat kullanım.',
  ],
  'FF-GYM-110': ['Akıllı Spor Saati', '5299.00', 'Nabız, uyku ve GPS takibi; 7 gün pil ömrü.'],
  'FF-GYM-111': ['Fitness Bilekliği', '899.90', 'Adım, nabız ve uyku takibi.'],
  'FF-BLG-120': [
    'Mekanik Klavye, Türkçe Q',
    '2749.00',
    'Değiştirilebilir anahtarlar, alüminyum gövde.',
  ],
  'FF-BLG-121': ['Ergonomik Kablosuz Fare', '1149.50', 'Dikey tutuş, sessiz tıklama.'],
  'FF-BLG-122': ['27 inç 4K Monitör', '12999.00', 'IPS panel, USB-C ile tek kablo bağlantı.'],
  'FF-BLG-123': ['Alüminyum Dizüstü Bilgisayar Standı', '749.90', 'Altı kademeli yükseklik ayarı.'],
  'FF-BLG-124': ['1 TB Taşınabilir SSD', '3199.00', 'Saniyede 1050 MB okuma hızı.'],
  'FF-EV-201': ['Akıllı LED Ampul, 3’lü Paket', '649.90', 'Uygulamadan renk ve parlaklık ayarı.'],
  'FF-EV-202': [
    'Robot Süpürge ve Paspas',
    '14499.00',
    'Lazer haritalama, otomatik boşaltma istasyonu.',
  ],
  'FF-EV-203': ['Hava Temizleyici', '6299.90', 'HEPA filtre; 45 m² alana kadar.'],
  'FF-EV-204': ['Akıllı Priz', '329.90', 'Enerji ölçümü ve zamanlayıcı.'],
  'FF-MTF-210': [
    'Espresso Makinesi',
    '8999.00',
    '15 bar basınç, süt köpürtücü, ayrılabilir su haznesi.',
  ],
  'FF-MTF-211': ['Seramik Kahve Değirmeni', '1099.00', '18 kademeli öğütme ayarı.'],
  'FF-MTF-212': ['French Press, 1 Litre', '549.90', 'Çift cidarlı paslanmaz çelik.'],
  'FF-MTF-213': ['Döküm Demir Tava, 28 cm', '1299.00', 'İndüksiyon dahil tüm ocaklarla uyumlu.'],
  'FF-MTF-214': ['Şef Bıçağı', '979.90', 'Yüksek karbonlu çelik, dengeli sap.'],
  'FF-MTF-215': [
    'Ayarlanabilir Sıcaklıklı Su Isıtıcısı',
    '1799.90',
    '40–100 °C arasında beşer derece.',
  ],
  'FF-SPR-301': ['Yoga Matı, 6 mm', '599.90', 'Kaymaz yüzey, taşıma askısı.'],
  'FF-SPR-302': [
    'Ayarlanabilir Dambıl Seti, 24 kg',
    '7499.00',
    'Tek hareketle 2–24 kg arasında 15 kademe.',
  ],
  'FF-SPR-303': ['Kayak Gözlüğü', '1649.00', 'Buğu önleyici çift cam.'],
  'FF-SYH-401': ['Kabin Boy Valiz', '2899.00', 'Polikarbon gövde, sessiz tekerlek, TSA kilidi.'],
  'FF-SYH-402': ['Su Geçirmez Sırt Çantası', '1999.90', '25 litre; 16 inç dizüstü bölmesi.'],
  'FF-SYH-403': ['Termos Bardak, 450 ml', '449.90', '6 saat sıcak, 12 saat soğuk.'],
  'FF-OFS-501': ['Ergonomik Çalışma Koltuğu', '9799.00', 'Ayarlanabilir bel ve kol desteği.'],
  'FF-OFS-502': ['Yükseklik Ayarlı Çalışma Masası', '11499.00', 'Çift motor, dört hafıza konumu.'],
  'FF-OFS-503': ['Kitap Okuma Lambası', '389.90'],
} satisfies Record<string, [name: string, price: string, description?: string]>;

type Sku = keyof typeof PRODUCTS;
type Terms = [sku: Sku, salePrice: string, maxQuantityPerCustomer?: number];

const HIDDEN: Sku = 'FF-SYH-403';

/** Active campaigns: name, how long they still run and their products. */
const CAMPAIGNS: [name: string, remaining: number, terms: Terms[]][] = [
  [
    'Yıl Sonu Elektronik Fırsatları',
    5 * HOUR + 42 * MINUTE,
    [
      ['FF-SES-101', '2449.90', 1],
      ['FF-GYM-110', '4239.00', 2],
      ['FF-BLG-122', '9999.00', 1],
      ['FF-BLG-120', '2199.00', 2],
      ['FF-SES-102', '1329.00', 3],
      ['FF-BLG-124', '2549.90'],
      ['FF-GYM-111', '899.90', 2],
    ],
  ],
  [
    'Akıllı Ev Günleri',
    11 * HOUR + 18 * MINUTE,
    [
      ['FF-EV-202', '10999.00', 1],
      ['FF-EV-201', '449.90', 4],
      ['FF-EV-203', '4899.90', 1],
      ['FF-EV-204', '229.90'],
    ],
  ],
  [
    'Kahve Tutkunlarına Özel',
    23 * HOUR + 5 * MINUTE,
    [
      ['FF-MTF-210', '6749.00', 1],
      ['FF-MTF-211', '799.00', 2],
      ['FF-MTF-212', '399.90', 2],
    ],
  ],
  [
    'Evden Çalışanlar İçin Ofis ve Çalışma Masası Yenileme Kampanyası',
    DAY + 9 * HOUR,
    [
      ['FF-OFS-501', '7349.00', 1],
      ['FF-OFS-502', '8999.00', 1],
      ['FF-BLG-123', '524.90', 2],
      ['FF-BLG-121', '899.50', 2],
      ['FF-OFS-503', '299.90'],
    ],
  ],
  [
    'Hafta Sonu Mutfak İndirimi',
    2 * DAY + 3 * HOUR,
    [
      ['FF-MTF-213', '949.00', 2],
      ['FF-MTF-214', '689.90', 1],
      ['FF-MTF-215', '1349.90', 1],
    ],
  ],
  [
    'Kış Sporları Haftası',
    3 * DAY + 14 * HOUR,
    [
      ['FF-SPR-303', '1149.00', 2],
      ['FF-SPR-301', '419.90'],
    ],
  ],
  [
    'Oyuncu Ekipmanları',
    4 * DAY + HOUR,
    [
      ['FF-BLG-120', '2349.00', 1],
      ['FF-BLG-122', '10499.00', 1],
      ['FF-SES-101', '2799.90', 1],
    ],
  ],
  [
    'Seyahat Hazırlığı',
    5 * DAY + 6 * HOUR,
    [
      ['FF-SYH-401', '2029.00', 2],
      ['FF-SYH-402', '1499.90', 1],
    ],
  ],
  [
    'Evde Spor',
    6 * DAY + 2 * HOUR,
    [
      ['FF-SPR-302', '5999.00', 1],
      ['FF-SPR-301', '449.90'],
      ['FF-GYM-111', '719.90', 2],
    ],
  ],
  [
    'Yeni Yıl Hediyeleri',
    8 * DAY + 4 * HOUR,
    [
      ['FF-SES-103', '999.90', 2],
      ['FF-OFS-503', '319.90', 3],
      ['FF-MTF-212', '439.90', 2],
    ],
  ],
  [
    'Uzun Pil Ömrü Seçkisi',
    9 * DAY + 7 * HOUR,
    [
      ['FF-SES-102', '1519.00', 1],
      ['FF-GYM-110', '4499.00', 1],
    ],
  ],
];

export interface DemoData {
  activeCampaign: string;
  scheduledCampaign: string;
  endedCampaign: string;
  campaignWithoutProducts: string;
  product: string;
  productWithoutDescription: string;
}

interface Page<T> {
  items: T[];
}

/** Ends every active campaign. The stack holds test data only, so this also covers other tests. */
export async function endActiveCampaigns(admin: AdminApi): Promise<void> {
  const active = () => admin.client.get<Page<{ id: string }>>('/campaigns/active?size=100');
  for (let page = await active(); page.items.length > 0; page = await active()) {
    for (const { id } of page.items) {
      await admin.endCampaign(id);
    }
  }
}

/** Makes the demo products the only visible ones, with the same names, prices and order each run. */
export async function prepareProducts(admin: AdminApi): Promise<Record<Sku, string>> {
  const visible = () => admin.client.get<Page<CreatedProduct>>('/products?size=100');
  const isDemo = ({ sku }: CreatedProduct) => sku in PRODUCTS;
  const demo = new Map<string, CreatedProduct>();
  for (;;) {
    const { items } = await visible();
    items.filter(isDemo).forEach((product) => demo.set(product.sku, product));
    const others = items.filter((product) => !isDemo(product));
    if (others.length === 0) {
      break;
    }
    for (const { id } of others) {
      await admin.updateProduct(id, { status: 'ARCHIVED' });
    }
  }
  const ids: [string, string][] = [];
  for (const [sku, [name, unitPrice, description]] of Object.entries(PRODUCTS)) {
    const product =
      demo.get(sku) ??
      (await findHidden(admin, sku)) ??
      (await create(admin, { sku, name, unitPrice, ...(description && { description }) }));
    ids.push([sku, product.id]);
  }
  return Object.fromEntries(ids) as Record<Sku, string>;
}

async function create(
  admin: AdminApi,
  product: Parameters<AdminApi['createProduct']>[0],
): Promise<CreatedProduct> {
  const created = await admin.createProduct(product);
  await admin.addStock(created.id, 50);
  return created;
}

/** A demo product that an earlier run left inactive. Only the stock list still shows it. */
async function findHidden(admin: AdminApi, sku: string): Promise<CreatedProduct | undefined> {
  for (let page = 0; ; page += 1) {
    const { items } = await admin.client.get<Page<{ productId: string; sku: string }>>(
      `/admin/inventory?size=100&page=${page}`,
    );
    const found = items.find((item) => item.sku === sku);
    if (found) {
      return admin.updateProduct(found.productId, { status: 'ACTIVE' });
    }
    if (items.length === 0) {
      return undefined;
    }
  }
}

export async function prepareCampaigns(
  admin: AdminApi,
  products: Record<Sku, string>,
): Promise<DemoData> {
  const now = Date.now();
  const publish = (name: string, start: number, end: number, terms: Terms[]) =>
    admin.publishCampaign({
      name,
      startsAt: new Date(now + start),
      endsAt: new Date(now + end),
      offers: terms.map(([sku, salePrice, maxQuantityPerCustomer]) => ({
        productId: products[sku],
        salePrice,
        ...(maxQuantityPerCustomer !== undefined && { maxQuantityPerCustomer }),
      })),
    });

  await endActiveCampaigns(admin);
  const active: string[] = [];
  for (const [name, remaining, terms] of CAMPAIGNS) {
    active.push(await publish(name, -DAY, remaining, terms));
  }
  const terms = CAMPAIGNS[1]?.[2] ?? [];
  const data: DemoData = {
    activeCampaign: active[0] ?? '',
    scheduledCampaign: await publish('Ocak Akıllı Ev Haftası', 2 * DAY + 7 * HOUR, 9 * DAY, terms),
    endedCampaign: await publish('Kasım Akıllı Ev Haftası', -30 * DAY, -23 * DAY, terms),
    campaignWithoutProducts: await publish('Termos Günü', -30 * DAY, 60 * DAY, [
      [HIDDEN, '349.90'],
    ]),
    product: products['FF-SES-101'],
    productWithoutDescription: products['FF-OFS-503'],
  };
  await admin.updateProduct(products[HIDDEN], { status: 'INACTIVE' });
  return data;
}
