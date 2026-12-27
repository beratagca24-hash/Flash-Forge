import type { ReactNode } from 'react';
import { Link, useSearchParams } from 'react-router';

import { pageSearch } from '../lib/pageAddress';
import { ChevronLeftIcon, ChevronRightIcon } from './icons';

interface PaginationProps {
  /** 0-based, as in the API. */
  page: number;
  totalPages: number;
}

const ITEM = 'inline-flex min-h-11 min-w-11 items-center justify-center gap-1 rounded-control px-3';

/** Links to the other pages of the list on this address. Nothing is shown for a single page. */
export function Pagination({ page, totalPages }: PaginationProps) {
  if (totalPages <= 1) {
    return null;
  }
  return (
    <nav
      aria-label="Sayfalama"
      className="mt-8 flex items-center justify-between gap-2 md:justify-center"
    >
      <Step page={page - 1} isAvailable={page > 0} label="Önceki">
        <ChevronLeftIcon />
        Önceki
      </Step>
      <p className="text-body text-content-muted tabular-nums md:hidden">
        Sayfa {page + 1} / {totalPages}
      </p>
      <ol className="hidden items-center gap-1 tabular-nums md:flex">
        {pageNumbers(page, totalPages).map((number, index) =>
          number === null ? (
            <li key={`gap-${index}`} aria-hidden="true" className="px-1 text-content-muted">
              …
            </li>
          ) : (
            <li key={number}>
              <PageLink page={number} isCurrent={number === page} />
            </li>
          ),
        )}
      </ol>
      <Step page={page + 1} isAvailable={page < totalPages - 1} label="Sonraki">
        Sonraki
        <ChevronRightIcon />
      </Step>
    </nav>
  );
}

interface StepProps {
  page: number;
  isAvailable: boolean;
  label: string;
  children: ReactNode;
}

function Step({ page, isAvailable, label, children }: StepProps) {
  const [params] = useSearchParams();
  const className = `${ITEM} px-4 text-body font-semibold`;
  return isAvailable ? (
    <Link
      to={{ search: pageSearch(params, page) }}
      aria-label={`${label} sayfa`}
      className={`${className} border border-line-strong bg-surface hover:bg-canvas`}
    >
      {children}
    </Link>
  ) : (
    // Plain text without a border: not a control. It keeps its place, so that nothing moves.
    <span
      aria-hidden="true"
      className={`${className} border border-transparent text-content-muted`}
    >
      {children}
    </span>
  );
}

function PageLink({ page, isCurrent }: { page: number; isCurrent: boolean }) {
  const [params] = useSearchParams();
  return (
    <Link
      to={{ search: pageSearch(params, page) }}
      aria-label={`Sayfa ${page + 1}`}
      aria-current={isCurrent ? 'page' : undefined}
      className={`${ITEM} text-body hover:bg-surface aria-[current=page]:bg-inverse aria-[current=page]:font-semibold aria-[current=page]:text-on-inverse`}
    >
      {page + 1}
    </Link>
  );
}

/** First, last and the neighbours of the current page; null is a gap. */
function pageNumbers(page: number, totalPages: number): (number | null)[] {
  const shown = [...new Set([0, page - 1, page, page + 1, totalPages - 1])]
    .filter((number) => number >= 0 && number < totalPages)
    .sort((a, b) => a - b);
  return shown.flatMap((number, index) => {
    const previous = shown[index - 1] ?? -1;
    if (number - previous === 2) {
      return [number - 1, number]; // a gap of one page is not shorter than its number
    }
    return number - previous > 2 ? [null, number] : [number];
  });
}
