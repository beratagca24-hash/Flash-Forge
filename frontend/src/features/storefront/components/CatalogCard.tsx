import type { ReactNode } from 'react';
import { Link } from 'react-router';

import { Skeleton } from '../../../shared/components/Skeleton';
import { ProductTile } from './ProductTile';

interface CatalogCardProps {
  product: { id: string; sku: string; name: string };
  /** On the tile, for example the discount. */
  badge?: ReactNode;
  /** Price and conditions. */
  children: ReactNode;
  /** Controls below the content. They stay usable although the rest of the card is one link. */
  action?: ReactNode;
}

/**
 * From sm on, the parts of all cards in a row share its lines: prices and controls stay level, also
 * when one card has a longer name or a message. The distance between the rows is a margin, because a
 * gap would open between the parts as well.
 */
const CARD =
  'flex flex-wrap rounded-panel bg-surface p-2 shadow-card sm:row-span-3 sm:mb-4 sm:grid sm:grid-cols-1 sm:grid-rows-subgrid md:mb-5';
/** Higher where three cards share a tablet: the badge and the initials need the room. */
const TILE = 'w-26 rounded-20 sm:h-30 sm:w-full md:max-lg:h-33';
const CONTENT = 'flex min-w-0 flex-1 flex-col px-3 py-2 sm:pt-4 sm:pb-3';
/** Over the full width of the card, also on a phone, where the content is a narrow column. */
const ACTION = 'relative basis-full px-3 pt-2 pb-3 sm:basis-auto';

/** The cards of products and campaign offers: rows on a phone, a grid from sm on. */
export function CatalogGrid({ children }: { children: ReactNode }) {
  return (
    <ul className="grid grid-cols-1 gap-4 sm:-mb-4 sm:grid-cols-2 sm:gap-y-0 md:-mb-5 md:grid-cols-3 md:gap-x-5 lg:grid-cols-4">
      {children}
    </ul>
  );
}

export function CatalogCard({ product, badge, children, action }: CatalogCardProps) {
  return (
    <li
      className={`${CARD} relative transition-shadow hover:shadow-floating has-[h3_a:focus-visible]:outline-2 has-[h3_a:focus-visible]:outline-offset-2 has-[h3_a:focus-visible]:outline-accent motion-reduce:transition-none`}
    >
      <ProductTile name={product.name} size="md" className={TILE} badge={badge} />
      <div className={CONTENT}>
        <h3 className="leading-snug font-semibold text-pretty wrap-anywhere">
          {/* The link covers the card; its focus ring is drawn around the card. */}
          <Link
            to={`/products/${product.id}`}
            className="line-clamp-4 outline-none after:absolute after:inset-0 after:rounded-panel"
          >
            {product.name}
          </Link>
        </h3>
        <p className="mt-1 text-body-sm text-content-muted wrap-anywhere">{product.sku}</p>
        <div className="mt-auto pt-3">{children}</div>
      </div>
      {action !== undefined && <div className={ACTION}>{action}</div>}
    </li>
  );
}

interface CatalogSkeletonProps {
  cards: number;
  /** Text lines below the price. */
  lines: number;
  hasAction?: boolean;
}

/** Loading cards of the same size. */
export function CatalogSkeleton({ cards, lines, hasAction = false }: CatalogSkeletonProps) {
  return (
    <CatalogGrid>
      {Array.from({ length: cards }, (_, card) => (
        <li key={card} className={CARD}>
          <Skeleton className={TILE} />
          <div className={CONTENT}>
            <Skeleton className="h-5 w-4/5" />
            <Skeleton className="mt-2 h-3 w-2/5" />
            <Skeleton className="mt-6 h-6 w-1/2" />
            {Array.from({ length: lines }, (_line, line) => (
              <Skeleton key={line} className="mt-1.5 h-4 w-3/4" />
            ))}
          </div>
          {hasAction && (
            <div className={ACTION}>
              <Skeleton className="h-11 rounded-control" />
            </div>
          )}
        </li>
      ))}
    </CatalogGrid>
  );
}
