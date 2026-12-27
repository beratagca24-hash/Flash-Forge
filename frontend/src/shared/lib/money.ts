import type { DecimalString, Money } from '../api/types';

/** For example "₺1.299,90". The amount stays a string, so no digit is lost. */
export function formatMoney({ amount, currency }: Money): string {
  return new Intl.NumberFormat('tr-TR', { style: 'currency', currency }).format(amount);
}

/**
 * The discount in whole percent, calculated exactly and rounded down, so that it is never
 * overstated. Null when the sale price saves less than one percent.
 */
export function discountPercent(regular: DecimalString, sale: DecimalString): number | null {
  const scale = Math.max(fractionDigits(regular), fractionDigits(sale));
  const regularUnits = toUnits(regular, scale);
  const saleUnits = toUnits(sale, scale);
  if (regularUnits <= 0n || saleUnits >= regularUnits) {
    return null;
  }
  const percent = Number(((regularUnits - saleUnits) * 100n) / regularUnits);
  return percent === 0 ? null : percent;
}

function fractionDigits(amount: DecimalString): number {
  return amount.split('.')[1]?.length ?? 0;
}

/** "12.5" with scale 2 is 1250n. */
function toUnits(amount: DecimalString, scale: number): bigint {
  const [whole = '', fraction = ''] = amount.split('.');
  return BigInt(whole + fraction.padEnd(scale, '0'));
}
