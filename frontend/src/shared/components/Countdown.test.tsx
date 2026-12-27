import { act, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';

import { serverClock } from '../api/serverClock';
import { CountdownLine, CountdownPanel } from './Countdown';

const NOW = Date.parse('2026-12-27T12:00:00Z');
const at = (offset: number) => new Date(NOW + offset).toISOString();
function pass(milliseconds: number) {
  act(() => {
    vi.advanceTimersByTime(milliseconds);
  });
}

beforeEach(() => vi.useFakeTimers({ now: NOW }));
afterEach(() => {
  vi.useRealTimers();
  serverClock.synchronize(new Date().toUTCString(), Date.now());
});

it('counts every second and stops at zero without a word about the result', () => {
  render(<CountdownPanel overLabel="Süre doldu" label="Bitmesine" until={at(2_400)} />);
  const timer = screen.getByRole('timer', { name: 'Bitmesine' });
  expect(timer).toHaveTextContent('00 saat 00 dakika 03 saniye');

  pass(400);
  expect(timer).toHaveTextContent('00 saat 00 dakika 02 saniye');
  pass(1_000);
  expect(timer).toHaveTextContent('00 saat 00 dakika 01 saniye');

  pass(1_000);
  expect(screen.queryByRole('timer')).not.toBeInTheDocument();
  expect(screen.getByRole('status')).toHaveTextContent(/^Süre doldu, durum güncelleniyor…$/);
  expect(screen.queryByText('Bitmesine')).not.toBeInTheDocument();
  expect(vi.getTimerCount()).toBe(0);
});

it('is not announced every second', () => {
  render(<CountdownPanel overLabel="Süre doldu" label="Bitmesine" until={at(60_000)} />);

  // A timer is silent by default; it and everything around it must stay that way.
  expect(
    screen.getByRole('timer').closest('[aria-live], [role="status"], [role="alert"]'),
  ).toBeNull();
  expect(screen.queryByRole('status')).not.toBeInTheDocument();
});

it('stops when it is no longer shown', () => {
  const { unmount } = render(<CountdownLine label="Bitmesine" until={at(60_000)} />);
  expect(vi.getTimerCount()).toBe(1);

  unmount();

  expect(vi.getTimerCount()).toBe(0);
});

it('follows a new time, also after it had stopped', () => {
  const { rerender } = render(<CountdownLine label="Bitmesine" until={at(1_000)} />);
  pass(5_000);
  expect(screen.queryByRole('timer')).not.toBeInTheDocument();
  expect(screen.getByRole('status')).toHaveTextContent('Süre doldu, durum güncelleniyor…');

  rerender(<CountdownLine label="Bitmesine" until={at(65_000)} />);
  pass(1_000);

  expect(screen.getByRole('timer')).toHaveTextContent('Bitmesine 0 saat 0 dakika 59 saniye kaldı');
});

it('goes on when the next answer shows that the clock of the device had jumped ahead', () => {
  render(<CountdownPanel overLabel="Süre doldu" label="Bitmesine" until={at(60_000)} />);
  vi.setSystemTime(NOW + 24 * 3_600_000);
  pass(1_000);
  expect(screen.queryByRole('timer')).not.toBeInTheDocument();

  act(() => serverClock.synchronize(new Date(NOW + 5_000).toUTCString(), Date.now()));
  expect(screen.getByRole('timer')).toHaveTextContent('00 saat 00 dakika 55 saniye');
  pass(1_000);
  expect(screen.getByRole('timer')).toHaveTextContent('00 saat 00 dakika 54 saniye');
});

it('leaves out the seconds of more than a day in one line', () => {
  render(<CountdownLine label="Bitmesine" until={at(50 * 3_600_000 + 61_000)} />);

  expect(screen.getByRole('timer')).toHaveTextContent('Bitmesine 2 gün 2 saat 1 dakika kaldı');
});
