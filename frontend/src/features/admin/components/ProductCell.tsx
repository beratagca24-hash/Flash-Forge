import type { ProductStatus } from '../api/statuses';
import { PRODUCT_STATUSES } from '../api/statuses';
import { StatusBadge } from './StatusBadge';

interface ProductCellProps {
  name: string;
  sku: string;
  /** Left out where every product has the same one. */
  status?: ProductStatus;
}

/** A product in a table: its name, and its SKU with its status below. */
export function ProductCell({ name, sku, status }: ProductCellProps) {
  return (
    <>
      <span className="font-semibold wrap-anywhere">{name}</span>
      <span className="mt-1 flex flex-wrap items-center gap-x-2 gap-y-1 text-body-sm text-content-muted">
        <span className="wrap-anywhere">{sku}</span>
        {status !== undefined && <StatusBadge look={PRODUCT_STATUSES[status]} />}
      </span>
    </>
  );
}
