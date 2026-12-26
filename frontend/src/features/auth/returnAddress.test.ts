import { describe, expect, it } from 'vitest';

import { destinationAfterLogin, loginPath, toInternalPath } from './returnAddress';

describe('toInternalPath', () => {
  it.each([
    '/',
    '/orders/42',
    '/products?page=2&sort=name#list',
    '/search?q=a%2Fb&next=https://example.com',
    '/loginhistory',
    '/%C3%BCr%C3%BCn',
  ])('accepts %s', (address) => {
    expect(toInternalPath(address)).toBe(address);
  });

  it.each([
    ['nothing', null],
    ['an empty value', ''],
    ['an absolute URL', 'https://evil.example/'],
    ['an absolute URL of this origin', `${window.location.origin}/orders`],
    ['a scheme', 'javascript:alert(1)'],
    ['a scheme after a space', ' javascript:alert(1)'],
    ['a data URL', 'data:text/html,x'],
    ['a relative path', 'orders'],
    ['a protocol-relative URL', '//evil.example'],
    ['three slashes', '///evil.example'],
    ['slash and backslash', '/\\evil.example'],
    ['a backslash later', '/a\\b'],
    ['only backslashes', '\\\\evil.example'],
    ['a tab between slashes', '/\t/evil.example'],
    ['a newline between slashes', '/\n/evil.example'],
    ['a carriage return', '/a\r\nLocation: x'],
    ['a NUL character', '/a\0b'],
    ['leading white space', ' //evil.example'],
    ['dot segments that leave "//"', '/..//evil.example'],
    ['a dot segment that leaves "//"', '/.//evil.example'],
    ['encoded dot segments that leave "//"', '/%2e%2e//evil.example'],
    ['an encoded slash', '/%2Fevil.example'],
    ['an encoded backslash', '/%5cevil.example'],
    ['a doubly encoded slash', '/%252Fevil.example'],
    ['an encoded tab', '/%09/evil.example'],
    ['a malformed encoding', '/%E0%A4%A'],
    ['the login page', '/login'],
    ['the login page with a query', '/login?returnTo=/login'],
    ['the login page with a slash', '/login/'],
    ['the login page in upper case', '/LOGIN'],
    ['the login page behind dot segments', '/a/../login'],
    ['the encoded login page', '/%6cogin'],
    ['a very long value', `/${'a'.repeat(2000)}`],
  ])('rejects %s', (_name, address) => {
    expect(toInternalPath(address)).toBeNull();
  });
});

describe('destinationAfterLogin', () => {
  it.each([
    ['ADMIN', '/admin/orders?page=2', '/admin/orders?page=2'],
    ['ADMIN', '/orders/1', '/orders/1'],
    ['ADMIN', null, '/admin/dashboard'],
    ['ADMIN', '//evil.example', '/admin/dashboard'],
    ['CUSTOMER', '/orders/1', '/orders/1'],
    ['CUSTOMER', '/administrator', '/administrator'],
    ['CUSTOMER', null, '/'],
    ['CUSTOMER', 'https://evil.example', '/'],
    ['CUSTOMER', '/admin', '/'],
    ['CUSTOMER', '/admin/orders', '/'],
    ['CUSTOMER', '/Admin/orders', '/'],
    ['CUSTOMER', '/%61dmin/orders', '/'],
    ['CUSTOMER', '/a/../admin/orders', '/'],
    [null, '/admin/orders', '/'],
  ] as const)('sends %s with %s to %s', (role, address, expected) => {
    expect(destinationAfterLogin(address, role)).toBe(expected);
  });
});

describe('loginPath', () => {
  it('carries path, query and hash, and is reversible', () => {
    const path = loginPath({ pathname: '/admin/orders', search: '?a=1&b=2', hash: '#x' });

    expect(path).toBe('/login?returnTo=%2Fadmin%2Forders%3Fa%3D1%26b%3D2%23x');
    expect(new URLSearchParams(path.split('?')[1]).get('returnTo')).toBe('/admin/orders?a=1&b=2#x');
  });

  it.each(['/', '/login', '//evil.example'])('has no return address for %s', (pathname) => {
    expect(loginPath({ pathname, search: '', hash: '' })).toBe('/login');
  });
});
