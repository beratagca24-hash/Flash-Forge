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
    writeTabStorage('u1', 'a', '1');
    writeTabStorage('u1', 'b', '2');
    expect(localStorage).toHaveLength(0);

    writeTabStorage('u1', 'a', undefined);
    expect(readTabStorage('u1', 'a')).toBeUndefined();
    expect(readTabStorage('u1', 'b')).toBe('2');

    clearUserStorage();
    expect(readTabStorage('u1', 'b')).toBeUndefined();
  });

  it('gives a value of this tab to its owner only, and can keep it when the rest is cleared', () => {
    writeUserStorage('recent', 'a');
    writeTabStorage('u1', 'a:b', '1');
    writeTabStorage('u2', 'a:b', '2');
    expect(readTabStorage('u1', 'a:b')).toBe('1');
    expect(readTabStorage('u3', 'a:b')).toBeUndefined();

    clearUserStorage((owner) => owner === 'u1');

    expect(readUserStorage('recent')).toBeUndefined();
    expect(readTabStorage('u1', 'a:b')).toBe('1');
    expect(readTabStorage('u2', 'a:b')).toBeUndefined();
  });

  it('works without the storage of the browser', () => {
    const blocked = () => {
      throw new DOMException('blocked', 'SecurityError');
    };
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(blocked);
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(blocked);

    expect(() => writeUserStorage('recent', 'a')).not.toThrow();
    expect(readUserStorage('recent')).toBeUndefined();
    expect(() => writeTabStorage('u1', 'recent', 'a')).not.toThrow();
    expect(readTabStorage('u1', 'recent')).toBeUndefined();
  });
});
