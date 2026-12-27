import { queryOptions } from '@tanstack/react-query';

import { apiRequest } from '../../../shared/api/client';
import type { Page } from '../../../shared/api/types';
import { toInstant } from '../../../shared/lib/dateTime';
import { readPage } from '../../../shared/lib/pageAddress';
import { isUuid } from '../../../shared/lib/uuid';

const ROWS_PER_PAGE = 20;

export interface Choice {
  value: string;
  label: string;
}

/** A filter of a list. The name is the query parameter, in the API and in the address bar. */
export type Filter = { name: string; label: string } & (
  | { kind: 'choice'; choices: readonly Choice[] }
  | { kind: 'id' }
  /** An instant in the address and for the API; a local time for the user. */
  | { kind: 'time' }
  /** On ("true") or left out: the API has no opposite. */
  | { kind: 'flag' }
  | { kind: 'text'; maxLength: number }
);

export interface SortField {
  /** The API's name. */
  field: string;
  /** The head of the column that shows it. */
  label: string;
  /** A deadline is a time that is still to come. */
  kind: 'time' | 'deadline' | 'number' | 'text';
}

export interface ListDefinition {
  /** Below /api/v1. */
  path: string;
  /** The first parts of the query key; the area comes first, for invalidation. */
  queryKey: readonly [area: string, list: string];
  filters: readonly Filter[];
  sorts: readonly SortField[];
  /** For example "createdAt,desc". */
  defaultSort: string;
}

export interface ListRequest {
  /** Only filters that are set, with values the API accepts. */
  filters: Record<string, string>;
  sort: string;
  /** 0-based. */
  page: number;
}

/** The filters of every list with a creation time. */
export const CREATED_RANGE: readonly Filter[] = [
  { kind: 'time', name: 'createdFrom', label: 'Oluşturulma, başlangıç' },
  { kind: 'time', name: 'createdTo', label: 'Oluşturulma, bitiş (hariç)' },
];

/** Reads the list from the address. Unusable values are left out, as they are in the fields. */
export function readList({ filters, sorts, defaultSort }: ListDefinition, params: URLSearchParams) {
  const values: Record<string, string> = {};
  for (const filter of filters) {
    const value = readFilter(filter, params.get(filter.name) ?? '');
    if (value !== undefined) {
      values[filter.name] = value;
    }
  }
  const { createdFrom, createdTo } = values;
  if (createdFrom !== undefined && createdTo !== undefined && createdFrom >= createdTo) {
    delete values.createdTo;
  }
  const sort = params.get('sort') ?? '';
  const isAllowed = sorts.some(({ field }) => sort === `${field},asc` || sort === `${field},desc`);
  const request: ListRequest = {
    filters: values,
    sort: isAllowed ? sort : defaultSort,
    page: readPage(params),
  };
  return request;
}

function readFilter(filter: Filter, value: string): string | undefined {
  switch (filter.kind) {
    case 'choice':
      return filter.choices.find((choice) => choice.value === value)?.value;
    case 'id':
      return isUuid(value) ? value : undefined;
    case 'time':
      return toInstant(value);
    case 'flag':
      return value === 'true' ? value : undefined;
    case 'text':
      return value.trim().slice(0, filter.maxLength) || undefined;
  }
}

/** The address of the first page of a list. The default order is not written. */
export function firstPageParams(
  { defaultSort }: ListDefinition,
  { filters, sort }: Pick<ListRequest, 'filters' | 'sort'>,
): URLSearchParams {
  const params = new URLSearchParams(filters);
  if (sort !== defaultSort) {
    params.set('sort', sort);
  }
  return params;
}

export function listQuery<T>(definition: ListDefinition, { filters, sort, page }: ListRequest) {
  const [area, list] = definition.queryKey;
  const params = new URLSearchParams({
    ...filters,
    sort,
    page: String(page),
    size: String(ROWS_PER_PAGE),
  });
  return queryOptions({
    queryKey: [area, list, { filters, sort, page }] as const,
    queryFn: ({ signal }) => apiRequest<Page<T>>(`${definition.path}?${params}`, { signal }),
    // Another page or order may be shown until the answer arrives; the result of other filters not.
    placeholderData: (previous: Page<T> | undefined, previousQuery) =>
      previousQuery && isSame(previousQuery.queryKey[2].filters, filters) ? previous : undefined,
  });
}

function isSame(a: Record<string, string>, b: Record<string, string>): boolean {
  return new URLSearchParams(a).toString() === new URLSearchParams(b).toString();
}

/** The address of a list with filters set, for links from other screens. */
export function listAddress(path: string, filters: Record<string, string>): string {
  return `${path}?${new URLSearchParams(filters)}`;
}
