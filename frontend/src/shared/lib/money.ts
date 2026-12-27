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

/**
 * Reads an amount typed in the Turkish way, "1.299,90", "1299,9" or "1299", as "1299.90". Only text
 * is rearranged. A dot separates thousands and nothing else, so "1299.90" is refused: it could be
 * meant either way. Undefined as well for more than 10 digits before or 2 after the comma, which is
 * the limit of the API.
 */
export function parseAmount(text: string): DecimalString | undefined {
  const match = /^(\d+|\d{1,3}(?:\.\d{3})+)(?:,(\d{1,2}))?$/.exec(text.trim());
  const whole = match?.[1]?.replaceAll('.', '').replace(/^0+(?=\d)/, '');
  if (whole === undefined || whole.length > 10) {
    return undefined;
  }
  return `${whole}.${(match?.[2] ?? '').padEnd(2, '0')}` as DecimalString;
}

/** The amount as parseAmount reads it, for the initial value of a field: "1.299,90". */
export function formatAmount(amount: DecimalString): string {
  return new Intl.NumberFormat('tr-TR', { minimumFractionDigits: 2 }).format(amount);
}

/** The exact sum of price times quantity. The quantity is a whole number. */
export function totalAmount(lines: { unitPrice: DecimalString; quantity: number }[]): DecimalString {
  const scale = Math.max(0, ...lines.map(({ unitPrice }) => fractionDigits(unitPrice)));
  const total = lines.reduce(
    (sum, { unitPrice, quantity }) => sum + toUnits(unitPrice, scale) * BigInt(quantity),
    0n,
  );
  const digits = String(total).padStart(scale + 1, '0');
  const whole = digits.slice(0, digits.length - scale);
  return (scale === 0 ? whole : `${whole}.${digits.slice(-scale)}`) as DecimalString;
}

/** Negative, zero or positive, as a sort function returns it. */
export function compareAmounts(a: DecimalString, b: DecimalString): number {
  const scale = Math.max(fractionDigits(a), fractionDigits(b));
  const difference = toUnits(a, scale) - toUnits(b, scale);
  return difference === 0n ? 0 : difference > 0n ? 1 : -1;
}

function fractionDigits(amount: DecimalString): number {
  return amount.split('.')[1]?.length ?? 0;
}

/** "12.5" with scale 2 is 1250n. */
function toUnits(amount: DecimalString, scale: number): bigint {
  const [whole = '', fraction = ''] = amount.split('.');
  return BigInt(whole + fraction.padEnd(scale, '0'));
}
