import { type ReactNode, useId, useState } from 'react';

import {
  ArrowDownIcon,
  ArrowUpIcon,
  ChevronDownIcon,
  SortIcon,
} from '../../../shared/components/icons';
import { Skeleton } from '../../../shared/components/Skeleton';

export interface Column<T> {
  header: string;
  cell: (row: T) => ReactNode;
  /** The API's field, when the list can be sorted by this column. */
  sortField?: string;
  /** Numbers and amounts. */
  isNumeric?: boolean;
  /** Only where a table has the room; the details of the row show the value everywhere. */
  isSecondary?: boolean;
}

interface DataTableProps<T> {
  /** The name of the table for screen readers. */
  label: string;
  columns: Column<T>[];
  rows: T[];
  rowKey: (row: T) => string;
  /** Names the row in its buttons, for example "FF-2026-000001". */
  rowName: (row: T) => string;
  /** Opens below the row. */
  details?: ((row: T) => ReactNode) | undefined;
  /** Controls at the end of the row. */
  action?: ((row: T) => ReactNode) | undefined;
  /** For example "createdAt,desc"; without onSort, no column can be sorted. */
  sort?: string;
  onSort?: (sort: string) => void;
}

const HEAD = 'px-2 py-3 text-body-sm font-normal text-content-muted first:pl-4 last:pr-4 lg:px-3';
const CELL = 'px-4 md:px-2 md:py-3 md:align-middle md:first:pl-4 md:last:pr-4 lg:px-3';

/**
 * A table from md on. Below, every row is a card of labels and values. The roles are written out,
 * because browsers drop those of a table that is displayed in another way.
 */
export function DataTable<T>(props: DataTableProps<T>) {
  const { label, columns, rows, rowKey, details, action, sort, onSort } = props;
  return (
    <div className="overflow-hidden rounded-panel bg-surface shadow-card">
      <table role="table" aria-label={label} className="block w-full text-left md:table">
        <thead role="rowgroup" className="hidden border-b border-line bg-canvas md:table-header-group">
          <tr role="row">
            {columns.map((column) => (
              <HeaderCell key={column.header} column={column} sort={sort} onSort={onSort} />
            ))}
            {(details ?? action) !== undefined && (
              <th role="columnheader" scope="col" className={HEAD}>
                <span className="sr-only">İşlemler</span>
              </th>
            )}
          </tr>
        </thead>
        <tbody role="rowgroup" className="block divide-y divide-line md:table-row-group">
          {rows.map((row) => (
            <Row key={rowKey(row)} row={row} {...props} />
          ))}
        </tbody>
      </table>
    </div>
  );
}

function visibility(isSecondary: boolean | undefined, display: string): string {
  return isSecondary ? 'hidden xl:table-cell' : display;
}

interface HeaderCellProps<T> {
  column: Column<T>;
  sort: string | undefined;
  onSort: ((sort: string) => void) | undefined;
}

function HeaderCell<T>({ column, sort, onSort }: HeaderCellProps<T>) {
  const { header, sortField, isNumeric, isSecondary } = column;
  const className = `${HEAD} ${isNumeric ? 'text-right' : ''} ${visibility(isSecondary, '')}`;
  if (sortField === undefined || onSort === undefined) {
    return (
      <th role="columnheader" scope="col" className={className}>
        {header}
      </th>
    );
  }
  const direction =
    sort === `${sortField},asc` ? 'asc' : sort === `${sortField},desc` ? 'desc' : null;
  const Sign = direction === null ? SortIcon : direction === 'asc' ? ArrowUpIcon : ArrowDownIcon;
  return (
    <th
      role="columnheader"
      scope="col"
      aria-sort={direction === null ? 'none' : direction === 'asc' ? 'ascending' : 'descending'}
      className={className}
    >
      <button
        type="button"
        // The latest or largest first is what one looks for in a list of records.
        onClick={() => onSort(`${sortField},${direction === 'desc' ? 'asc' : 'desc'}`)}
        className={`-mx-1.5 -my-2 inline-flex min-h-9 cursor-pointer items-center gap-1 rounded-4 px-1.5 hover:text-content ${direction === null ? '' : 'font-semibold text-content'}`}
      >
        {header}
        <Sign className="size-3.5" />
      </button>
    </th>
  );
}

function Row<T>({ row, columns, rowName, details, action }: DataTableProps<T> & { row: T }) {
  const [isOpen, setIsOpen] = useState(false);
  const detailsId = useId();
  const [title, ...others] = columns;
  return (
    <>
      <tr
        role="row"
        className="block py-4 md:table-row md:py-0 md:hover:bg-canvas"
      >
        {title !== undefined && (
          <td role="cell" className={`${CELL} block pb-2 md:table-cell`}>
            {title.cell(row)}
          </td>
        )}
        {others.map(({ header, cell, isNumeric, isSecondary }) => (
          <td
            key={header}
            role="cell"
            className={`${CELL} ${isNumeric ? 'tabular-nums md:text-right' : ''} ${visibility(isSecondary, 'flex items-center justify-between gap-4 py-1 md:table-cell')}`}
          >
            <span className="shrink-0 text-content-muted md:hidden">{header}</span>
            <span className="text-right md:text-inherit">{cell(row)}</span>
          </td>
        ))}
        {(details ?? action) !== undefined && (
          <td role="cell" className={`${CELL} block pt-3 md:table-cell md:text-right`}>
            <span className="flex items-center gap-2 md:justify-end">
              {action?.(row)}
              {details !== undefined && (
                <button
                  type="button"
                  aria-expanded={isOpen}
                  aria-controls={isOpen ? detailsId : undefined}
                  aria-label={`Ayrıntılar: ${rowName(row)}`}
                  onClick={() => setIsOpen(!isOpen)}
                  className="inline-flex min-h-11 cursor-pointer items-center justify-center gap-1 rounded-control border border-line-strong bg-surface px-3 font-semibold hover:bg-canvas max-md:flex-1 md:min-h-9 md:w-9 md:border-transparent md:bg-transparent md:px-0"
                >
                  <span className="md:hidden">Ayrıntılar</span>
                  <ChevronDownIcon
                    className={`size-5 transition-transform motion-reduce:transition-none ${isOpen ? 'rotate-180' : ''}`}
                  />
                </button>
              )}
            </span>
          </td>
        )}
      </tr>
      {isOpen && details !== undefined && (
        <tr role="row" id={detailsId} className="block bg-canvas md:table-row">
          <td role="cell" colSpan={columns.length + 1} className="block px-4 py-4 md:table-cell">
            {details(row)}
          </td>
        </tr>
      )}
    </>
  );
}

/** Loading rows, as high as those of a list with one line per row. */
export function TableSkeleton({ rows }: { rows: number }) {
  return (
    <div className="overflow-hidden rounded-panel bg-surface shadow-card">
      <div className="hidden h-10.5 border-b border-line bg-canvas md:block" />
      <div className="divide-y divide-line">
        {Array.from({ length: rows }, (_, row) => (
          <div key={row} className="flex flex-col gap-3 px-4 py-4 md:h-14.5 md:flex-row md:items-center md:gap-8 md:py-0">
            <Skeleton className="h-4 w-3/5 md:flex-2" />
            <Skeleton className="h-4 w-full md:flex-1" />
            <Skeleton className="h-4 w-full md:flex-1" />
            <Skeleton className="h-4 w-full md:flex-1" />
          </div>
        ))}
      </div>
    </div>
  );
}
