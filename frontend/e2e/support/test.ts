import { type Page, test as base } from '@playwright/test';

import { AdminApi, uniqueName } from './admin';
import { ApiClient } from './api';

export { expect } from '@playwright/test';

export interface SaleProduct {
  stock: number;
  /** At most so many for one customer; no limit when it is left out. */
  limit?: number;
}

export interface Sale {
  campaign: { id: string; name: string; path: string };
  products: { id: string; name: string }[];
}

interface TestFixtures {
  /** Publishes an active campaign with new products; it ends with the test. */
  createSale: (...products: SaleProduct[]) => Promise<Sale>;
  /** Opens the application as the demo customer, without the login form. */
  customerPage: Page;
  /** The same for the administrator, in a browser of its own. */
  adminPage: Page;
}

interface WorkerFixtures {
  admin: AdminApi;
  customer: ApiClient;
}

/** The prices of every product of a sale. */
export const UNIT_PRICE = '1299.90';
export const SALE_PRICE = '899.90';

const HOUR = 3_600_000;

/**
 * One session per role and worker, because checking a password is slow on purpose. They exist only in memory.
 * A test that logs out uses the login form, so it ends its own session and not this one.
 */
export const test = base.extend<TestFixtures, WorkerFixtures>({
  admin: [
    // eslint-disable-next-line no-empty-pattern -- Playwright reads the fixtures from this pattern
    async ({}, use) => {
      const admin = await AdminApi.login();
      await use(admin);
      await admin.close();
    },
    { scope: 'worker' },
  ],
  customer: [
    // eslint-disable-next-line no-empty-pattern -- a fixture without dependencies needs the empty pattern
    async ({}, use) => {
      const customer = await ApiClient.login('CUSTOMER');
      await use(customer);
      await customer.close();
    },
    { scope: 'worker' },
  ],
  createSale: async ({ admin }, use) => {
    const campaigns: string[] = [];
    await use(async (...products) => {
      const created: { id: string; name: string }[] = [];
      for (const { stock } of products) {
        const { id, name } = await admin.createProduct({
          name: uniqueName('Test Kulaklığı'),
          unitPrice: UNIT_PRICE,
        });
        if (stock > 0) {
          await admin.addStock(id, stock);
        }
        created.push({ id, name });
      }
      const name = uniqueName('Test Kampanyası');
      const id = await admin.publishCampaign({
        name,
        startsAt: new Date(Date.now() - HOUR),
        endsAt: new Date(Date.now() + HOUR),
        offers: created.map((product, index) => ({
          productId: product.id,
          salePrice: SALE_PRICE,
          ...(products[index]?.limit !== undefined && {
            maxQuantityPerCustomer: products[index].limit,
          }),
        })),
      });
      campaigns.push(id);
      return { campaign: { id, name, path: `/campaigns/${id}` }, products: created };
    });
    for (const id of campaigns) {
      await admin.endCampaign(id);
    }
  },
  customerPage: async ({ page, baseURL, customer }, use) => {
    await signIn(page, customer, baseURL);
    await use(page);
  },
  adminPage: async ({ browser, contextOptions, baseURL, locale, timezoneId, admin }, use) => {
    const context = await browser.newContext({ ...contextOptions, baseURL, locale, timezoneId });
    const page = await context.newPage();
    await signIn(page, admin.client, baseURL);
    await use(page);
    await context.close();
  },
});

async function signIn(page: Page, client: ApiClient, url = '') {
  const cookies = await client.sessionCookies();
  await page.context().addCookies(cookies.map((cookie) => ({ ...cookie, url })));
}
