import type { Money } from '../api/types';
import { formatMoney } from '../lib/money';

export function Price({ value, size = 'card' }: { value: Money; size?: 'card' | 'page' }) {
  return (
    <span
      className={`font-semibold tracking-tight tabular-nums ${size === 'page' ? 'text-title' : 'text-heading'}`}
    >
      {formatMoney(value)}
    </span>
  );
}
