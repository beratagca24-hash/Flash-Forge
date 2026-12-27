import { randomUUID } from 'node:crypto';

import { ApiClient } from './api';

export interface NewProduct {
  name: string;
  /** For example "1299.90". */
  unitPrice: string;
  /** A unique one is made up when it is left out. */
  sku?: string;
  description?: string;
}

export interface CreatedProduct {
  id: string;
  sku: string;
  name: string;
  description: string | null;
  unitPrice: string;
  currency: string;
  status: 'ACTIVE' | 'INACTIVE' | 'ARCHIVED';
}

export interface NewCampaign {
  name: string;
  startsAt: Date;
  endsAt: Date;
  offers: { productId: string; salePrice: string; maxQuantityPerCustomer?: number }[];
}

/** A name that no other test and no earlier run used. */
export function uniqueName(name: string): string {
  return `${name} ${randomUUID().slice(0, 8)}`;
}

/** Creates data through the admin API, as an administrator would. */
export class AdminApi {
  readonly client: ApiClient;

  private constructor(client: ApiClient) {
    this.client = client;
  }

  static async login(): Promise<AdminApi> {
    return new AdminApi(await ApiClient.login('ADMIN'));
  }

  close(): Promise<void> {
    return this.client.close();
  }

  createProduct({ sku = `E2E-${randomUUID()}`, ...product }: NewProduct): Promise<CreatedProduct> {
    return this.client.send('POST', '/admin/products', {
      body: { ...product, sku, currency: 'TRY' },
    });
  }

  updateProduct(
    productId: string,
    changes: Partial<Pick<CreatedProduct, 'name' | 'description' | 'unitPrice' | 'status'>>,
  ): Promise<CreatedProduct> {
    return this.client.send('PATCH', `/admin/products/${productId}`, { body: changes });
  }

  /** A new product has no stock. */
  async addStock(productId: string, quantity: number): Promise<void> {
    await this.client.send('POST', `/admin/inventory/${productId}/adjustments`, {
      headers: { 'Idempotency-Key': randomUUID() },
      body: { delta: quantity, reason: 'Browser test data' },
    });
  }

  /** Creates and publishes a campaign and returns its ID. Its times decide whether it is active. */
  async publishCampaign({ name, startsAt, endsAt, offers }: NewCampaign): Promise<string> {
    const { id } = await this.client.send<{ id: string }>('POST', '/admin/campaigns', {
      body: { name, startsAt, endsAt },
    });
    for (const { productId, ...terms } of offers) {
      await this.client.send('PUT', `/admin/campaigns/${id}/products/${productId}`, {
        body: terms,
      });
    }
    await this.client.send('POST', `/admin/campaigns/${id}/publish`);
    return id;
  }

  /** Decides the payments that follow (ApiSpecification.md §5). Set it back to SUCCEED afterwards. */
  async setPaymentScenario(scenario: 'SUCCEED' | 'FAIL' | 'HOLD'): Promise<void> {
    await this.client.send('PUT', '/admin/simulator/default-scenario', { body: { scenario } });
  }

  async endCampaign(campaignId: string): Promise<void> {
    await this.client.send('POST', `/admin/campaigns/${campaignId}/end`);
  }
}
