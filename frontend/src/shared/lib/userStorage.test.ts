import { afterEach, describe, expect, it, vi } from 'vitest';

import {
  clearUserStorage,
  readTabStorage,
  readUserStorage,
  writeTabStorage,
  writeUserStorage,
} from './userStorage';

afterEach(() => {
  vi.restoreAllMocks();
  localStorage.clear();
  sessionStorage.clear();
});

describe('user storage', () => {
  it('keeps a value until the data of the user is cleared, and touches nothing else', () => {
    localStorage.setItem('other', 'stays');
    writeUserStorage('recent', 'a,b');
    expect(readUserStorage('recent')).toBe('a,b');

    clearUserStorage();

    expect(readUserStorage('recent')).toBeUndefined();
    expect(localStorage.getItem('other')).toBe('stays');
  });

  it('keeps a value for this tab until it is removed or the data of the user is cleared', () => {
    writeTabStorage('a', '1');
    writeTabStorage('b', '2');
    expect(localStorage).toHaveLength(0);

    writeTabStorage('a', undefined);
    expect(readTabStorage('a')).toBeUndefined();
    expect(readTabStorage('b')).toBe('2');

    clearUserStorage();
    expect(readTabStorage('b')).toBeUndefined();
  });

  it('works without the storage of the browser', () => {
    const blocked = () => {
      throw new DOMException('blocked', 'SecurityError');
    };
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(blocked);
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(blocked);

    expect(() => writeUserStorage('recent', 'a')).not.toThrow();
    expect(readUserStorage('recent')).toBeUndefined();
    expect(() => writeTabStorage('recent', 'a')).not.toThrow();
    expect(readTabStorage('recent')).toBeUndefined();
  });
});
