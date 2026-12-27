import { describe, expect, it } from 'vitest';

import type { DecimalString } from '../api/types';
import {
  compareAmounts,
  discountPercent,
  formatAmount,
  formatMoney,
  parseAmount,
  totalAmount,
} from './money';

describe('formatMoney', () => {
  it.each<[DecimalString, string, string]>([
    ['1299.90', 'TRY', '₺1.299,90'],
    ['0.05', 'TRY', '₺0,05'],
    ['5', 'TRY', '₺5,00'],
    ['1299.90', 'USD', '$1.299,90'],
    // More digits than a JavaScript number can hold.
    ['12345678901234567.89', 'TRY', '₺12.345.678.901.234.567,89'],
  ])('writes %s %s as %s', (amount, currency, expected) => {
    expect(formatMoney({ amount, currency })).toBe(expected);
  });
});

describe('discountPercent', () => {
  it.each<[DecimalString, DecimalString, number]>([
    ['100.00', '75.00', 25],
    ['100', '75.00', 25],
    ['1299.90', '899.90', 30], // 30.77
    ['100.00', '0.01', 99], // 99.99
    ['1.00', '0.71', 29], // floating point would give 29.000000000000004
    ['1.10', '0.99', 10], // floating point would give 10.000000000000009
    ['9999999999.99', '4999999999.99', 50],
  ])('of %s to %s is %s, rounded down', (regular, sale, expected) => {
    expect(discountPercent(regular, sale)).toBe(expected);
  });

  it.each<[string, DecimalString, DecimalString]>([
    ['there is none', '100.00', '100.00'],
    ['it is below one percent', '100.00', '99.01'],
    ['the sale price is higher', '100.00', '120.00'],
    ['the product is free', '0.00', '0.00'],
  ])('is null when %s', (_reason, regular, sale) => {
    expect(discountPercent(regular, sale)).toBeNull();
  });
});

describe('parseAmount', () => {
  it.each([
    ['1.299,90', '1299.90'],
    ['1299,9', '1299.90'],
    ['1299', '1299.00'],
    [' 0,05 ', '0.05'],
    ['007,50', '7.50'],
    ['1.234.567,89', '1234567.89'],
    // The largest amount of the API; it must not pass through a number.
    ['9.999.999.999,99', '9999999999.99'],
  ])('reads %s as %s', (text, expected) => {
    expect(parseAmount(text)).toBe(expected);
  });

  it.each([
    ['a dot before the cents', '1299.90'],
    ['a dot at the wrong place', '12.99,90'],
    ['three decimals', '1,999'],
    ['a sign', '-5,00'],
    ['a currency', '5 TL'],
    ['an exponent', '1e3'],
    ['nothing before the comma', ',50'],
    ['nothing after the comma', '5,'],
    ['too many digits', '10.000.000.000,00'],
    ['nothing', ''],
  ])('refuses %s', (_reason, text) => {
    expect(parseAmount(text)).toBeUndefined();
  });
});

describe('formatAmount', () => {
  it.each<[DecimalString]>([['1299.90'], ['0.05'], ['9999999999.99']])(
    'writes %s so that it is read back unchanged',
    (amount) => {
      expect(parseAmount(formatAmount(amount))).toBe(amount);
    },
  );

  it('uses the Turkish form', () => {
    expect(formatAmount('1299.90')).toBe('1.299,90');
  });
});

describe('compareAmounts', () => {
  it.each<[DecimalString, DecimalString, number]>([
    ['10.00', '9.99', 1],
    ['9.99', '10.00', -1],
    ['5', '5.00', 0],
    ['9999999999.99', '9999999999.98', 1],
  ])('compares %s with %s', (a, b, expected) => {
    expect(compareAmounts(a, b)).toBe(expected);
  });
});

describe('totalAmount', () => {
  it.each<[[DecimalString, number][], DecimalString]>([
    // 899.9 * 3 is 2699.7000000000003 with JavaScript numbers.
    [[['899.90', 3]], '2699.70'],
    [[['0.05', 1]], '0.05'],
    [[['0.10', 5]], '0.50'],
    [[['5', 2]], '10'],
    [[['0.1', 1], ['0.25', 2]], '0.60'],
    [[['12345678901234567.89', 5]], '61728394506172839.45'],
    [[], '0'],
  ])('adds %j up to %s', (lines, expected) => {
    expect(totalAmount(lines.map(([unitPrice, quantity]) => ({ unitPrice, quantity })))).toBe(
      expected,
    );
  });
});
