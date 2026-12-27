import { useQuery } from '@tanstack/react-query';
import { type ReactNode, useId } from 'react';
import { Link } from 'react-router';

import { hasErrorCode } from '../../../shared/api/errors';
import type { DecimalString, Money } from '../../../shared/api/types';
import { BookmarkIcon } from '../../../shared/components/icons';
import { Price } from '../../../shared/components/Price';
import { Skeleton } from '../../../shared/components/Skeleton';
import { formatMoney } from '../../../shared/lib/money';
import { productQuery } from '../../storefront/api/products';
import { ProductTile } from '../../storefront/components/ProductTile';

/** Products left, total and action right from md on; one column on a phone. */
export function SummaryLayout({ children }: { children: ReactNode }) {
  return (
    <div className="mt-4 grid grid-cols-1 items-start gap-4 md:mt-5 md:grid-cols-[1fr_18rem] md:gap-5 lg:grid-cols-[1fr_22rem]">
      {children}
    </div>
  );
}

const CARD = 'rounded-panel bg-surface p-5 shadow-card lg:p-6';

export function SummaryCard({ title, children }: { title: string; children: ReactNode }) {
  const headingId = useId();
  return (
    <section aria-labelledby={headingId} className={CARD}>
      <h2 id={headingId} className="text-heading font-semibold tracking-tight">
        {title}
      </h2>
      {children}
    </section>
  );
}

export interface Line {
  productId: string;
  quantity: number;
  unitPrice: DecimalString;
  lineTotal: DecimalString;
  currency: string;
}

export function ProductLines({ lines }: { lines: Line[] }) {
  return (
    <ul className="mt-4 flex flex-col gap-4">
      {lines.map((line) => (
        <ProductLine key={line.productId} line={line} />
      ))}
    </ul>
  );
}

/** Reservations and orders name a product by its ID only; its name is loaded and may be missing. */
function ProductLine({ line }: { line: Line }) {
  const { productId, quantity, unitPrice, lineTotal, currency } = line;
  const { data: product, isError, error } = useQuery(productQuery(productId));
  return (
    <li className="flex gap-4">
      {product ? (
        <ProductTile name={product.name} size="md" className="size-20 rounded-20" />
      ) : isError ? (
        <ProductTile name="?" size="md" className="size-20 rounded-20" />
      ) : (
        <Skeleton className="size-20 rounded-20" />
      )}
      <div className="flex min-w-0 flex-1 flex-col justify-center gap-x-6 gap-y-2 sm:flex-row sm:items-center sm:justify-between">
        <div className="min-w-0">
          {product ? (
            <p className="leading-snug font-semibold wrap-anywhere">
              <Link
                to={`/products/${productId}`}
                // The target is higher than the line, without moving what is below it.
                className="relative rounded-4 underline-offset-4 after:absolute after:inset-x-0 after:-inset-y-3 hover:text-accent hover:underline"
              >
                {product.name}
              </Link>
            </p>
          ) : isError ? (
            <p className="leading-snug font-semibold">
              {hasErrorCode(error, 'PRODUCT_NOT_FOUND')
                ? 'Bu ürün artık mağazada listelenmiyor'
                : 'Ürünün adı şu anda gösterilemiyor'}
            </p>
          ) : (
            <>
              <Skeleton className="h-5.5 w-40" />
              <span className="sr-only">Ürün yükleniyor…</span>
            </>
          )}
          <p className="mt-1 text-body text-content-muted tabular-nums">
            {quantity} adet × {formatMoney({ amount: unitPrice, currency })}
          </p>
        </div>
        <p className="font-semibold tabular-nums">
          <span className="sr-only">Tutar: </span>
          {formatMoney({ amount: lineTotal, currency })}
        </p>
      </div>
    </li>
  );
}

export function Total({ value }: { value: Money }) {
  return (
    <dl className="mt-4 flex items-baseline justify-between gap-4 border-t border-line pt-4">
      <dt>Toplam</dt>
      <dd>
        <Price value={value} />
      </dd>
    </dl>
  );
}

/** There is no list of reservations or orders, so the address is the only way back. */
export function AddressNote({ children }: { children: string }) {
  return (
    <p className="mt-4 flex gap-2 text-body leading-normal text-content-muted">
      <BookmarkIcon className="mt-px size-4.5 text-accent" />
      {children}
    </p>
  );
}
