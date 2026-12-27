import type { ReactNode } from 'react';

import { Skeleton } from '../../../shared/components/Skeleton';
import { SummaryLayout } from './Summary';

const PANEL = 'grid grid-cols-1 gap-6 rounded-panel p-5 shadow-card sm:p-8 md:items-center lg:p-10';
const CARD = 'rounded-panel bg-surface p-5 shadow-card lg:p-6';

/** Dark, because a reservation that is opened is usually still running. */
export function ReservationSkeleton() {
  return (
    <>
      <div className={`${PANEL} bg-inverse md:grid-cols-[1fr_auto]`}>
        <div>
          <Skeleton isInverse className="h-7.25 w-4/5 max-w-80" />
          <TextLines isInverse className="mt-3" count={2} />
        </div>
        <Skeleton isInverse className="h-28 w-full rounded-17 md:w-44" />
      </div>
      <SummaryLayout>
        <ProductSkeleton />
        {/* Above the product on a phone, as on the page. */}
        <SummarySkeleton className="max-md:order-first">
          <TotalSkeleton />
          <Skeleton className="mt-5 h-11 rounded-control" />
          <TextLines className="mt-4" count={2} />
          <TextLines className="mt-5" count={2} />
          <Skeleton className="mt-6 h-4 w-32" />
        </SummarySkeleton>
      </SummaryLayout>
    </>
  );
}

/** As high as an order whose payment is being processed: that is how most orders are first seen. */
export function OrderSkeleton() {
  return (
    <>
      <div className={`${PANEL} bg-surface`}>
        <div className="flex flex-col gap-4 sm:flex-row sm:gap-5">
          <Skeleton className="size-12 shrink-0 rounded-pill" />
          <div className="flex-1">
            <Skeleton className="h-7.25 w-3/5 max-w-60" />
            <TextLines className="mt-3" count={2} />
            <Skeleton className="mt-2 h-4 w-2/5 sm:hidden" />
          </div>
        </div>
      </div>
      <SummaryLayout>
        <ProductSkeleton />
        <SummarySkeleton>
          {[1, 2].map((fact) => (
            <div key={fact} className="mt-4 flex justify-between gap-4">
              <Skeleton className="h-4 w-28" />
              <Skeleton className="h-4 w-24" />
            </div>
          ))}
          <TotalSkeleton />
          <TextLines className="mt-5" count={1} />
          <TextLines className="mt-5" count={3} />
        </SummarySkeleton>
      </SummaryLayout>
    </>
  );
}

function ProductSkeleton() {
  return (
    <div className={CARD}>
      <Skeleton className="h-6 w-32" />
      <div className="mt-4 flex items-center gap-4">
        <Skeleton className="size-20 rounded-20" />
        <div className="flex-1">
          <Skeleton className="h-5 w-3/5" />
          <Skeleton className="mt-2 h-4 w-2/5" />
          <Skeleton className="mt-3 h-5 w-1/4 sm:hidden" />
        </div>
      </div>
    </div>
  );
}

function SummarySkeleton({ className = '', children }: { className?: string; children: ReactNode }) {
  return (
    <div className={`${CARD} ${className}`}>
      <Skeleton className="h-6 w-24" />
      {children}
    </div>
  );
}

function TotalSkeleton() {
  return (
    <div className="mt-4 flex justify-between gap-4 border-t border-line pt-4">
      <Skeleton className="h-6 w-20" />
      <Skeleton className="h-6 w-28" />
    </div>
  );
}

interface TextLinesProps {
  count: number;
  className: string;
  isInverse?: boolean;
}

function TextLines({ count, className, isInverse = false }: TextLinesProps) {
  return (
    <div className={`flex max-w-md flex-col gap-1.5 ${className}`}>
      {Array.from({ length: count }, (_, line) => (
        <Skeleton
          key={line}
          isInverse={isInverse}
          className={`h-4 ${line > 0 && line === count - 1 ? 'w-3/5' : 'w-full'}`}
        />
      ))}
    </div>
  );
}
