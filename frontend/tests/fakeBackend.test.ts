import { afterEach, beforeEach, expect, it } from 'vitest';

import { type FakeBackend, installFakeBackend, json, setCsrfCookie } from './fakeBackend';

let backend: FakeBackend;

beforeEach(() => {
  backend = installFakeBackend();
  backend.always('POST /x', () => json({}));
  setCsrfCookie('token-12');
});

afterEach(() => backend.uninstall());

it.each([
  ['token-12', 200],
  ['token-1', 403],
  ['token-123', 403],
  ['', 403],
])('answers a write with the CSRF header "%s" with %s', async (token, status) => {
  const response = await fetch('/api/v1/x', {
    method: 'POST',
    headers: { 'X-XSRF-TOKEN': token },
  });

  expect(response.status).toBe(status);
});
