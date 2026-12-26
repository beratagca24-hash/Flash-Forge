import { afterEach, expect, it, vi } from 'vitest';

import { readCsrfToken } from './csrfToken';

afterEach(() => {
  vi.restoreAllMocks();
});

it.each([
  ['no cookies', '', undefined],
  ['only the token', 'XSRF-TOKEN=abc', 'abc'],
  ['other cookies around it', 'a=1; XSRF-TOKEN=abc; b=2', 'abc'],
  ['no space after the separator', 'a=1;XSRF-TOKEN=abc', 'abc'],
  ['"=" in the value', 'XSRF-TOKEN=ab==', 'ab=='],
  ['an encoded value', 'XSRF-TOKEN=a%2Fb', 'a/b'],
  ['names that only contain the name', 'MY-XSRF-TOKEN=x; XSRF-TOKEN-2=y', undefined],
  ['a name in another case', 'xsrf-token=x', undefined],
  ['the name inside another value', 'a=XSRF-TOKEN; b=2', undefined],
  ['an empty value', 'XSRF-TOKEN=', undefined],
  ['a malformed encoding', 'XSRF-TOKEN=%E0%A4%A', undefined],
  ['a line break that would split the header', 'XSRF-TOKEN=a%0D%0Ab', undefined],
])('reads the token with %s', (_name, cookie, expected) => {
  vi.spyOn(document, 'cookie', 'get').mockReturnValue(cookie);

  expect(readCsrfToken()).toBe(expected);
});
