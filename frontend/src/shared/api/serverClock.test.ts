import { afterEach, beforeEach, expect, it, vi } from 'vitest';

import { ServerClock } from './serverClock';

const SERVER_TIME = Date.parse('2026-12-27T12:00:00Z');
const HOUR = 3_600_000;

let clock: ServerClock;

beforeEach(() => {
  vi.useFakeTimers({ now: SERVER_TIME });
  clock = new ServerClock();
});

afterEach(() => vi.useRealTimers());

/** An answer that the server dated now, whatever the device believes, and that took latencyMs. */
function answer(serverNow: number, latencyMs = 0) {
  const sentAt = Date.now();
  vi.advanceTimersByTime(latencyMs);
  clock.synchronize(new Date(serverNow).toUTCString(), sentAt);
}

it('uses the clock of the device before the first answer', () => {
  expect(clock.now()).toBe(SERVER_TIME);
});

it.each([
  ['behind', -5 * HOUR],
  ['ahead', 5 * HOUR],
])('corrects a device clock that is %s', (_name, error) => {
  vi.setSystemTime(SERVER_TIME + error);

  answer(SERVER_TIME);

  expect(clock.now()).toBe(SERVER_TIME);
  vi.advanceTimersByTime(90_000);
  expect(clock.now()).toBe(SERVER_TIME + 90_000);
});

it('keeps an estimate that the answer does not contradict, so countdowns do not jump', () => {
  answer(SERVER_TIME + 700); // the header says :00
  const before = clock.now();

  answer(SERVER_TIME, 400);

  expect(clock.now()).toBe(before + 400);
});

it('is never ahead of the server, however long an answer took', () => {
  vi.setSystemTime(SERVER_TIME + HOUR);

  answer(SERVER_TIME + 900, 3_000);

  expect(clock.now()).toBeLessThanOrEqual(SERVER_TIME + 900 + 3_000);
});

it('follows when the clock of the device is changed', () => {
  answer(SERVER_TIME);
  vi.setSystemTime(SERVER_TIME - HOUR);

  answer(SERVER_TIME + 5_000);

  expect(clock.now()).toBe(SERVER_TIME + 5_000);
});

it.each([null, '', 'yesterday'])('ignores the Date header %j', (header) => {
  vi.setSystemTime(SERVER_TIME - HOUR);
  answer(SERVER_TIME);

  clock.synchronize(header, Date.now());

  expect(clock.now()).toBe(SERVER_TIME);
});
