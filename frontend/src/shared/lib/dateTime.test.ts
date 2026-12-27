import { afterEach, describe, expect, it, vi } from 'vitest';

import { formatDateTime } from './dateTime';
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
