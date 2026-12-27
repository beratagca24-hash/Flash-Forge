import { useQuery } from '@tanstack/react-query';
import { type ReactNode, useRef } from 'react';
import { useSearchParams } from 'react-router';

import type { Page } from '../../../shared/api/types';
import { ButtonLink, TextLink } from '../../../shared/components/Button';
import { SelectField } from '../../../shared/components/fields';
import { SearchIcon } from '../../../shared/components/icons';
import { MessagePanel } from '../../../shared/components/MessagePanel';
import { Pagination } from '../../../shared/components/Pagination';
import { QueryView } from '../../../shared/components/QueryView';
import { Skeleton } from '../../../shared/components/Skeleton';
import { useFocusOnChange } from '../../../shared/hooks/useFocusOnChange';
import {
  firstPageParams,
  type ListDefinition,
  listQuery,
  type ListRequest,
  readList,
  type SortField,
} from '../api/adminList';
import { type Column, DataTable, type SecondLine, TableSkeleton } from './DataTable';
import { FilterPanel } from './FilterPanel';

interface AdminListProps<T> {
  definition: ListDefinition;
  /** One record, for example "sipariş" in "24 sipariş". */
  noun: string;
  /** The list as a whole, for example "Siparişler". */
  title: string;
  /** Shown when there is no record at all. */
  empty: { title: string; text: string; action?: ReactNode };
  columns: Column<T>[];
  secondLine?: SecondLine;
  rowKey: (row: T) => string;
  rowName: (row: T) => string;
  details?: (row: T) => ReactNode;
  action?: (row: T) => ReactNode;
}

/** A list of the admin area: filters, order and page are in the address (AdminScreens.md §2). */
export function AdminList<T>(props: AdminListProps<T>) {
  const { definition, title, noun } = props;
  const [params, setParams] = useSearchParams();
  const request = readList(definition, params);
  const query = useQuery(listQuery<T>(definition, request));
  const listRef = useRef<HTMLDivElement>(null);

  function show(change: Partial<ListRequest>) {
    setParams(firstPageParams(definition, { ...request, ...change }), { preventScrollReset: true });
  }

  return (
    <div ref={listRef} tabIndex={-1} className="outline-none">
      {definition.filters.length > 0 && (
        <FilterPanel
          filters={definition.filters}
          applied={request.filters}
          onApply={(filters) => show({ filters })}
        />
      )}
      <p role="status" className="sr-only">
        {query.isSuccess && !query.isPlaceholderData && `${query.data.totalElements} ${noun}`}
      </p>
      <QueryView
        query={query}
        loadingLabel={`${title} yükleniyor…`}
        skeleton={
          <>
            <div className={HEAD}>
              <div className="flex min-h-11 items-center">
                <Skeleton className="h-5 w-32" />
              </div>
              <Skeleton className="h-16 w-full md:w-64 xl:hidden" />
            </div>
            <TableSkeleton
              rows={8}
              columns={props.columns}
              secondLine={props.secondLine}
              hasAction={props.action !== undefined}
            />
          </>
        }
        errorTitle={`${title} yüklenemedi`}
        errorHeadingLevel={2}
      >
        {(page) => (
          <Result
            {...props}
            page={page}
            request={request}
            onSort={(sort) => show({ sort })}
            // The link disappears together with the filters; the focus would be lost.
            onClear={() => listRef.current?.focus({ preventScroll: true })}
          />
        )}
      </QueryView>
    </div>
  );
}

/** The count and, always at the right end from md on, the choice of the order. */
const HEAD =
  'mb-3 flex min-h-11 flex-wrap items-end justify-between gap-x-6 gap-y-2 md:flex-nowrap';

interface ResultProps<T> extends AdminListProps<T> {
  page: Page<T>;
  request: ListRequest;
  onSort: (sort: string) => void;
  onClear: () => void;
}

function Result<T>({ page, request, onSort, onClear, ...list }: ResultProps<T>) {
  const { definition, noun, title, empty } = list;
  const headingRef = useFocusOnChange<HTMLHeadingElement>(request.page);
  const isFiltered = Object.keys(request.filters).length > 0;
  const withoutFilters = {
    search: firstPageParams(definition, { ...request, filters: {} }).toString(),
  };

  if (page.totalElements === 0) {
    return isFiltered ? (
      <MessagePanel
        title={`Filtreye uyan ${noun} yok`}
        headingLevel={2}
        icon={<SearchIcon className="size-6" />}
        actions={
          <ButtonLink to={withoutFilters} onClick={onClear}>
            Filtreleri temizle
          </ButtonLink>
        }
      >
        <p>Filtreleri değiştirin veya temizleyin.</p>
      </MessagePanel>
    ) : (
      <MessagePanel title={empty.title} headingLevel={2} actions={empty.action}>
        <p>{empty.text}</p>
      </MessagePanel>
    );
  }
  if (page.items.length === 0) {
    return (
      <MessagePanel
        title="Bu sayfada kayıt yok"
        headingLevel={2}
        actions={
          <ButtonLink to={{ search: firstPageParams(definition, request).toString() }}>
            İlk sayfaya git
          </ButtonLink>
        }
      >
        <p>Liste bu sayfadan önce bitiyor.</p>
      </MessagePanel>
    );
  }
  return (
    <>
      <div className={HEAD}>
        <div className="flex min-h-11 min-w-0 flex-1 flex-wrap items-center gap-x-4">
          <h2
            ref={headingRef}
            tabIndex={-1}
            className="text-heading font-semibold tracking-tight outline-none"
          >
            {isFiltered && 'Filtreye uyan '}
            {page.totalElements} {noun}
          </h2>
          {isFiltered && (
            <TextLink to={withoutFilters} onClick={onClear}>
              Filtreleri temizle
            </TextLink>
          )}
        </div>
        <SortSelect sorts={definition.sorts} sort={request.sort} onSort={onSort} />
      </div>
      <DataTable
        label={title}
        columns={list.columns}
        rows={page.items}
        rowKey={list.rowKey}
        rowName={list.rowName}
        details={list.details}
        action={list.action}
        sort={request.sort}
        onSort={onSort}
      />
      <Pagination page={page.page} totalPages={page.totalPages} />
    </>
  );
}

const DIRECTIONS: Record<SortField['kind'], Record<'asc' | 'desc', string>> = {
  time: { desc: 'önce en yeni', asc: 'önce en eski' },
  deadline: { desc: 'önce en uzak', asc: 'önce en yakın' },
  number: { desc: 'azalan', asc: 'artan' },
  text: { desc: 'Z–A', asc: 'A–Z' },
};

interface SortSelectProps {
  sorts: readonly SortField[];
  sort: string;
  onSort: (sort: string) => void;
}

/** Where not every column has the room, the order is chosen here instead of in the table's head. */
function SortSelect({ sorts, sort, onSort }: SortSelectProps) {
  return (
    <SelectField
      label="Sıralama"
      value={sort}
      onChange={({ target }) => onSort(target.value)}
      className="w-full shrink-0 md:w-64 xl:hidden"
    >
      {sorts.flatMap(({ field, label, kind }) =>
        (['desc', 'asc'] as const).map((direction) => (
          <option key={`${field},${direction}`} value={`${field},${direction}`}>
            {label}: {DIRECTIONS[kind][direction]}
          </option>
        )),
      )}
    </SelectField>
  );
}
