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
  /** A badge: on a phone it stands beside the first column instead of on a line of its own. */
  isStatus?: boolean;
  /** Only where a table has the room (from xl on). Below, the details of the row show it, if any. */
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
const CELL =
  'px-4 md:px-2 md:py-1.5 md:align-middle md:first:pl-4 md:last:pr-4 lg:px-3 ' +
  // Room for a date and its time on one line, before a long name gets more than it needs.
  'md:not-first:has-[time]:w-33 lg:not-first:has-[time]:w-35';

/**
 * A table from md on. Below, every row is a card of labels and values. The roles are written out,
 * because browsers drop those of a table that is displayed in another way.
 */
export function DataTable<T>(props: DataTableProps<T>) {
  const { label, columns, rows, rowKey, details, action, sort, onSort } = props;
  return (
    <div className="overflow-hidden rounded-panel bg-surface shadow-card">
      <table role="table" aria-label={label} className="block w-full text-left md:table">
        <thead role="rowgroup" className="hidden border-b border-line-strong md:table-header-group">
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

/** The cells of a card on a phone, which are those of a table row from md on. */
const LINE = 'flex basis-full items-center justify-between gap-4 py-1 md:table-cell';
const BESIDE_TITLE = 'py-1 md:table-cell';
/** The label is above the value: a date and its time stay on one line however long the label is. */
const BESIDE_ACTION = 'flex flex-col py-1 max-md:pr-0 md:table-cell';

const CARD = 'flex flex-wrap items-center';
/** With one line only: the title and its badge, below them that line and the action. */
const SHORT_CARD = 'grid grid-cols-[minmax(0,1fr)_auto] items-center';

/** The columns that are lines of a card on a phone. */
function cardLines<T>(columns: Column<T>[]): Column<T>[] {
  return columns.slice(1).filter(({ isStatus, isSecondary }) => !isStatus && !isSecondary);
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
        className={`-mx-1.5 -my-2 inline-flex min-h-9 cursor-pointer items-center gap-1 rounded-4 px-1.5 text-left whitespace-nowrap hover:text-content ${direction === null ? '' : 'font-semibold text-content'}`}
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
  const isShortCard = action !== undefined && cardLines(columns).length === 1;
  const hasTitleLine = !columns.some(({ isStatus }) => isStatus);
  return (
    <>
      <tr
        role="row"
        className={`relative ${isShortCard ? SHORT_CARD : CARD} py-1.5 md:table-row md:hover:bg-canvas ${isOpen ? 'border-b-0' : ''}`}
      >
        {title !== undefined && (
          // On a phone, the button for the details is at the right end of this line.
          <td
            role="cell"
            className={`${CELL} py-1.5 max-md:pr-2 md:table-cell ${hasTitleLine ? 'col-span-full' : ''} ${details === undefined ? '' : 'max-md:min-h-11 max-md:max-w-[calc(100%-3.5rem)] max-md:content-center'}`}
          >
            {title.cell(row)}
          </td>
        )}
        {others.map(({ header, cell, isNumeric, isStatus, isSecondary }) => (
          <td
            key={header}
            role="cell"
            className={`${CELL} ${isNumeric ? 'tabular-nums md:text-right' : ''} ${visibility(isSecondary, isStatus ? BESIDE_TITLE : isShortCard ? BESIDE_ACTION : LINE)} ${isStatus ? (isShortCard ? 'max-md:text-right' : 'mr-10 max-md:pr-0') : ''}`}
          >
            <span
              className={`md:hidden ${isStatus ? 'sr-only' : 'shrink-0 text-content-muted'} ${isShortCard ? 'text-body-sm' : ''}`}
            >
              {header}
            </span>
            <span className={isShortCard ? '' : 'text-right md:text-inherit'}>{cell(row)}</span>
          </td>
        ))}
        {(details ?? action) !== undefined && (
          <td
            role="cell"
            className={`${CELL} block md:table-cell md:text-right ${isShortCard ? 'max-md:py-1' : 'basis-full'} ${action === undefined || isShortCard ? '' : 'max-md:pt-2 max-md:pb-1.5'}`}
          >
            <span className="flex items-center justify-end gap-2">
              {action?.(row)}
              {details !== undefined && (
                <button
                  type="button"
                  aria-expanded={isOpen}
                  aria-controls={isOpen ? detailsId : undefined}
                  aria-label={`Ayrıntılar: ${rowName(row)}`}
                  onClick={() => setIsOpen(!isOpen)}
                  className="grid size-11 cursor-pointer place-items-center rounded-control hover:bg-canvas max-md:absolute max-md:top-1.5 max-md:right-1.5 md:size-9"
                >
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
        <tr role="row" id={detailsId} className="block md:table-row">
          <td role="cell" colSpan={columns.length + 1} className="block px-4 pt-1 pb-5 md:table-cell">
            <div className="border-l-2 border-accent pl-4">{details(row)}</div>
          </td>
        </tr>
      )}
    </>
  );
}

/** What the first column shows below its text, such as a SKU: it decides how high a row is. */
export type SecondLine = 'text' | 'badge';
const ROW_HEIGHTS = { none: 'md:h-12.25', text: 'md:h-13', badge: 'md:h-14.5' };

interface TableSkeletonProps<T> {
  rows: number;
  columns: Column<T>[];
  secondLine?: SecondLine | undefined;
  hasAction?: boolean;
}

/** Loading rows with the measures of the real ones. */
export function TableSkeleton<T>(props: TableSkeletonProps<T>) {
  const { rows, columns, secondLine, hasAction = false } = props;
  const lines = cardLines(columns);
  const isShortCard = hasAction && lines.length === 1;
  return (
    <div className="overflow-hidden rounded-panel bg-surface shadow-card">
      <div className="hidden h-11.25 border-b border-line-strong md:block" />
      <div className="divide-y divide-line">
        {Array.from({ length: rows }, (_, row) => (
          <div
            key={row}
            className={`px-4 py-1.5 md:flex md:flex-row md:items-center md:gap-8 md:py-0 ${isShortCard ? SHORT_CARD : 'flex flex-col'} ${ROW_HEIGHTS[secondLine ?? 'none']}`}
          >
            <div
              className={`flex flex-col justify-center gap-2 py-1.5 md:min-h-0 md:flex-2 ${isShortCard ? 'col-span-full' : ''} ${hasAction ? 'min-h-8' : 'min-h-11'}`}
            >
              <Skeleton className="h-4 w-3/5" />
              {secondLine !== undefined && (
                <Skeleton className={`w-2/5 ${secondLine === 'badge' ? 'h-5' : 'h-3'}`} />
              )}
            </div>
            {lines.map(({ header }) => (
              <div key={header} className="flex h-6.75 flex-col justify-center gap-2 md:flex-1">
                {isShortCard && <Skeleton className="h-3 w-2/5 md:hidden" />}
                <Skeleton className={`h-4 md:w-4/5 ${isShortCard ? 'w-3/5' : 'w-full'}`} />
              </div>
            ))}
            {hasAction && (
              <Skeleton
                className={`h-11 md:my-0 md:h-9 md:w-24 ${isShortCard ? 'my-1 w-24' : 'my-2'}`}
              />
            )}
          </div>
        ))}
      </div>
    </div>
  );
}
