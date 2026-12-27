import { type QueryClient, queryOptions } from '@tanstack/react-query';

import { apiRequest } from '../../../shared/api/client';
import { hasErrorCode } from '../../../shared/api/errors';
import type { DecimalString, Page } from '../../../shared/api/types';
import { isUuid } from '../../../shared/lib/uuid';
import type { ListDefinition } from './adminList';
import type { ProductStatus } from './statuses';

export interface AdminProduct {
  id: string;
  sku: string;
  name: string;
  description: string | null;
  unitPrice: DecimalString;
  currency: string;
  status: ProductStatus;
}

/** A row of the public list: products on sale only, without their description. */
export type ProductOnSale = Omit<AdminProduct, 'description'>;

export const PRODUCTS_ON_SALE: ListDefinition = {
  path: '/products',
  queryKey: ['products', 'on-sale'],
  filters: [{ kind: 'text', name: 'q', label: 'Ürün adı veya kodu', maxLength: 100 }],
  sorts: [
    { field: 'name', label: 'Ürün', kind: 'text' },
    { field: 'unitPrice', label: 'Normal fiyat', kind: 'number' },
    { field: 'createdAt', label: 'Oluşturulma', kind: 'time' },
  ],
  defaultSort: 'name,asc',
};

export interface StockRow {
  productId: string;
  sku: string;
  name: string;
  productStatus: ProductStatus;
  onHand: number;
  reserved: number;
  /** onHand - reserved. */
  available: number;
  updatedAt: string;
}

export const INVENTORY: ListDefinition = {
  path: '/admin/inventory',
  queryKey: ['admin', 'inventory'],
  filters: [{ kind: 'id', name: 'productId', label: 'Ürün kimliği' }],
  sorts: [
    { field: 'updatedAt', label: 'Güncellenme', kind: 'time' },
    { field: 'onHand', label: 'Eldeki', kind: 'number' },
    { field: 'reserved', label: 'Ayrılan', kind: 'number' },
    { field: 'available', label: 'Kullanılabilir', kind: 'number' },
  ],
  defaultSort: 'updatedAt,desc',
};

/** The stock list as the list of all products: the API has no other one with products off sale. */
export const ALL_PRODUCTS: ListDefinition = {
  ...INVENTORY,
  filters: [],
  sorts: INVENTORY.sorts.map((sort) =>
    sort.field === 'updatedAt' ? { ...sort, label: 'Stok güncellemesi' } : sort,
  ),
};

/**
 * What the API tells about a product. For one that is not on sale, that is only the row of the
 * stock list: its price, currency and description are missing.
 */
export type KnownProduct = Pick<AdminProduct, 'id' | 'sku' | 'name' | 'status'> &
  Partial<Pick<AdminProduct, 'description' | 'unitPrice' | 'currency'>>;

/** @throws ApiError PRODUCT_NOT_FOUND when no product has the ID */
async function fetchProduct(productId: string, signal: AbortSignal): Promise<KnownProduct> {
  try {
    return await apiRequest<AdminProduct>(`/products/${encodeURIComponent(productId)}`, { signal });
  } catch (error) {
    if (!hasErrorCode(error, 'PRODUCT_NOT_FOUND')) {
      throw error;
    }
    const stock = await apiRequest<Page<StockRow>>(
      `/admin/inventory?productId=${encodeURIComponent(productId)}`,
      { signal },
    );
    const row = stock.items[0];
    if (row === undefined) {
      throw error;
    }
    return { id: row.productId, sku: row.sku, name: row.name, status: row.productStatus };
  }
}

/**
 * For the edit form, which starts with these values. So they are always loaded anew and never
 * exchanged while the user is typing.
 */
export function productToEditQuery(productId: string) {
  return queryOptions({
    queryKey: ['admin', 'product', productId],
    queryFn: ({ signal }) => fetchProduct(productId, signal),
    gcTime: 0,
    staleTime: Infinity,
  });
}

const FOUND_PRODUCTS = 5;

/** Finds products to choose from: by name or SKU those on sale, by its ID any product. */
export function productSearchQuery(text: string) {
  return queryOptions({
    queryKey: ['products', 'search', text],
    queryFn: async ({ signal }): Promise<Page<KnownProduct>> => {
      if (!isUuid(text)) {
        const params = new URLSearchParams({ size: String(FOUND_PRODUCTS) });
        if (text !== '') {
          params.set('q', text);
        }
        return apiRequest<Page<ProductOnSale>>(`/products?${params}`, { signal });
      }
      try {
        const product = await fetchProduct(text, signal);
        return { items: [product], page: 0, size: 1, totalElements: 1, totalPages: 1 };
      } catch (error) {
        if (hasErrorCode(error, 'PRODUCT_NOT_FOUND')) {
          return { items: [], page: 0, size: 1, totalElements: 0, totalPages: 0 };
        }
        throw error;
      }
    },
  });
}

export interface NewProduct {
  sku: string;
  name: string;
  description?: string;
  unitPrice: DecimalString;
  currency: string;
}

export function createProduct(product: NewProduct): Promise<AdminProduct> {
  return apiRequest('/admin/products', { method: 'POST', body: product });
}

/** Fields left out stay as they are; an empty description removes it. */
export type ProductChanges = Partial<
  Pick<AdminProduct, 'name' | 'unitPrice' | 'status'> & { description: string }
>;

export function updateProduct(productId: string, changes: ProductChanges): Promise<AdminProduct> {
  return apiRequest(`/admin/products/${encodeURIComponent(productId)}`, {
    method: 'PATCH',
    body: changes,
  });
}

/** The answer to a stock adjustment: the stock right after it, also when it is a stored answer. */
export interface StockAdjustment {
  productId: string;
  delta: number;
  onHand: number;
  reserved: number;
  available: number;
}

/** Everything that shows names, prices or stock of products. */
export function invalidateProducts(queryClient: QueryClient): void {
  for (const queryKey of [['products'], ['campaigns'], ['admin', 'inventory']]) {
    void queryClient.invalidateQueries({ queryKey });
  }
}
