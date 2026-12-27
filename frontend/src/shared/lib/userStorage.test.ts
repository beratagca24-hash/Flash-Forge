import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearUserStorage, readUserStorage, writeUserStorage } from './userStorage';

afterEach(() => {
  vi.restoreAllMocks();
  localStorage.clear();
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

  it('works without the storage of the browser', () => {
    const blocked = () => {
      throw new DOMException('blocked', 'SecurityError');
    };
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(blocked);
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(blocked);

    expect(() => writeUserStorage('recent', 'a')).not.toThrow();
    expect(readUserStorage('recent')).toBeUndefined();
  });
});
