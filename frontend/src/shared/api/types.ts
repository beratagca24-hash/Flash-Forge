/**
 * A decimal amount exactly as the API sends it, for example "1299.90". It stays a string: a
 * JavaScript number cannot hold every decimal value, so amounts are calculated by the backend only.
 */
export type DecimalString = `${number}`;

export interface Money {
  amount: DecimalString;
  /** ISO 4217 code, for example "TRY". */
  currency: string;
}
