import { afterEach, describe, expect, it, vi } from 'vitest';

import { formatDateTime, fromLocalInput, toInstant, toLocalInput } from './dateTime';
import { splitDuration } from './duration';

describe('formatDateTime', () => {
  afterEach(() => vi.unstubAllEnvs());

  it.each([
    ['Europe/Istanbul', '1 Ocak 2027 00:30'],
    ['America/New_York', '31 Aralık 2026 16:30'],
  ])('uses the time zone of the user: %s', (timeZone, expected) => {
    vi.stubEnv('TZ', timeZone);

    expect(formatDateTime('2026-12-31T21:30:00Z')).toBe(expected);
  });
});

describe('the value of a datetime-local field', () => {
  afterEach(() => vi.unstubAllEnvs());

  it.each([
    ['Europe/Istanbul', '2027-01-01T00:30'],
    ['America/New_York', '2026-12-31T16:30'],
  ])('is in the time zone of the user: %s', (timeZone, local) => {
    vi.stubEnv('TZ', timeZone);

    expect(toLocalInput('2026-12-31T21:30:00Z')).toBe(local);
    expect(fromLocalInput(local)).toBe('2026-12-31T21:30:00.000Z');
  });

  it.each(['', '2026-12-31', '2026-13-01T10:00', 'yarın'])('is not a time: "%s"', (value) => {
    expect(fromLocalInput(value)).toBeUndefined();
  });
});

describe('toInstant', () => {
  it('brings an instant into one form', () => {
    expect(toInstant('2026-12-27T19:43:00+03:00')).toBe('2026-12-27T16:43:00.000Z');
  });

  it('is undefined for anything else', () => {
    expect(toInstant('dün')).toBeUndefined();
    expect(toInstant('')).toBeUndefined();
  });
});

describe('splitDuration', () => {
  const text = (milliseconds: number) =>
    splitDuration(milliseconds)
      .map(({ value, unit }) => `${value} ${unit}`)
      .join(' ');

  it.each([
    [2 * 86_400_000 + 3 * 3_600_000 + 4 * 60_000 + 5_000, '2 gün 3 saat 4 dakika 5 saniye'],
    [86_400_000, '1 gün 0 saat 0 dakika 0 saniye'],
    [86_399_000, '23 saat 59 dakika 59 saniye'],
    [1, '0 saat 0 dakika 1 saniye'],
    [0, '0 saat 0 dakika 0 saniye'],
    [-5_000, '0 saat 0 dakika 0 saniye'],
  ])('splits %s ms into %s', (milliseconds, expected) => {
    expect(text(milliseconds)).toBe(expected);
  });
});
