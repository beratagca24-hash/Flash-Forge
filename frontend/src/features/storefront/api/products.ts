import { queryOptions } from '@tanstack/react-query';

import { apiRequest } from '../../../shared/api/client';
import type { DecimalString, Page } from '../../../shared/api/types';
import { readPage } from '../../../shared/lib/pageAddress';

/** Full rows with 2, 3 and 4 columns. */
const PRODUCTS_PER_PAGE = 12;
export const MAX_SEARCH_LENGTH = 100;

/** The API also sends the status, which is always ACTIVE for products that customers see. */
export interface ProductSummary {
  id: string;
  sku: string;
  name: string;
  unitPrice: DecimalString;
  currency: string;
}

export interface Product extends ProductSummary {
  description: string | null;
}

/** Every order the API allows, with its name for the user. The first is the default. */
export const PRODUCT_SORTS = [
  { value: 'name,asc', label: 'Ada göre (A–Z)' },
  { value: 'name,desc', label: 'Ada göre (Z–A)' },
  { value: 'unitPrice,asc', label: 'Fiyat: düşükten yükseğe' },
  { value: 'unitPrice,desc', label: 'Fiyat: yüksekten düşüğe' },
  { value: 'createdAt,desc', label: 'Önce en yeni' },
  { value: 'createdAt,asc', label: 'Önce en eski' },
] as const;
const DEFAULT_SORT = PRODUCT_SORTS[0].value;
export type ProductSort = (typeof PRODUCT_SORTS)[number]['value'];

export interface ProductListRequest {
  /** Empty: no search. */
  text: string;
  sort: ProductSort;
  /** 0-based. */
  page: number;
}

/** Reads the list from the address. Unusable values fall back to the default. */
export function readProductList(params: URLSearchParams): ProductListRequest {
  const sort = PRODUCT_SORTS.find(({ value }) => value === params.get('sort'));
  return {
    text: (params.get('q') ?? '').trim().slice(0, MAX_SEARCH_LENGTH),
    sort: sort?.value ?? DEFAULT_SORT,
    page: readPage(params),
  };
}

/** The address of the first page of a list. Default values are not written. */
export function firstPageParams({ text, sort }: Omit<ProductListRequest, 'page'>): URLSearchParams {
  const params = new URLSearchParams();
  if (text !== '') {
    params.set('q', text);
  }
  if (sort !== DEFAULT_SORT) {
    params.set('sort', sort);
  }
  return params;
}

export function productsQuery({ text, sort, page }: ProductListRequest) {
  const params = new URLSearchParams({ page: String(page), size: String(PRODUCTS_PER_PAGE), sort });
  if (text !== '') {
    params.set('q', text);
  }
  return queryOptions({
    queryKey: ['products', 'list', { text, sort, page }] as const,
    queryFn: ({ signal }) =>
      apiRequest<Page<ProductSummary>>(`/products?${params.toString()}`, { signal }),
    // Another page or order of the same products may be shown until the answer arrives. The result
    // of another search may not: its products and its count would be wrong.
    placeholderData: (previous: Page<ProductSummary> | undefined, previousQuery) =>
      previousQuery?.queryKey[2].text === text ? previous : undefined,
  });
}

export function productQuery(productId: string) {
  return queryOptions({
    queryKey: ['products', 'detail', productId],
    queryFn: ({ signal }) =>
      apiRequest<Product>(`/products/${encodeURIComponent(productId)}`, { signal }),
  });
}
