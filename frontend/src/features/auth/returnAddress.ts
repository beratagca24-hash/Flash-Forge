import type { Location } from 'react-router';

import type { Role } from './api/currentUser';

export const ADMIN_HOME = '/admin/dashboard';
export const RETURN_PARAM = 'returnTo';
const STOREFRONT_HOME = '/';
const MAX_LENGTH = 2000;

/**
 * Returns the address as a normalised path of this application, or null when it is not one. The
 * address comes from the URL, so anyone can put any value there (open redirect).
 */
export function toInternalPath(address: string | null): string | null {
  if (!address || address.length > MAX_LENGTH) {
    return null;
  }
  // Browsers read "\" as "/" and skip tabs and newlines, so "/\t/evil.example" is another origin.
  if (!/^\/(?!\/)/.test(address) || /[\\\p{Cc}]/u.test(address)) {
    return null;
  }
  const url = parseUrl(address);
  if (url?.origin !== window.location.origin) {
    return null;
  }
  // Checked after normalisation, which turns "/..//evil.example" into "//evil.example". Encoded
  // slashes, backslashes, control characters and percent signs have no use in our paths.
  if (url.pathname.includes('//') || /%(?:2f|5c|25|[01][\da-f]|7f)/i.test(url.pathname)) {
    return null;
  }
  const path = decodePath(url.pathname);
  if (path === null || isBelow(path, '/login')) {
    return null;
  }
  return url.pathname + url.search + url.hash;
}

/** Where to go after login: the return address if this role can use it, else the role's home. */
export function destinationAfterLogin(address: string | null, role: Role | null): string {
  const path = toInternalPath(address);
  if (path === null) {
    return role === 'ADMIN' ? ADMIN_HOME : STOREFRONT_HOME;
  }
  const pathname = decodePath(new URL(path, window.location.origin).pathname) ?? '';
  return isBelow(pathname, '/admin') && role !== 'ADMIN' ? STOREFRONT_HOME : path;
}

export function loginPath(from: Pick<Location, 'pathname' | 'search' | 'hash'>): string {
  const path = toInternalPath(from.pathname + from.search + from.hash);
  return path === null || path === STOREFRONT_HOME
    ? '/login'
    : `/login?${RETURN_PARAM}=${encodeURIComponent(path)}`;
}

/** An offer of a campaign: only its link "Giriş yap ve rezerve et" returns to the ID of a product. */
export function isReturnToOffer(address: string | null): boolean {
  return /^\/campaigns\/[^/?#]+#./.test(toInternalPath(address) ?? '');
}

/** Ignores case, as the router does. */
function isBelow(pathname: string, parent: string): boolean {
  return `${pathname.toLowerCase()}/`.startsWith(`${parent}/`);
}

function parseUrl(address: string): URL | null {
  try {
    return new URL(address, window.location.origin);
  } catch {
    return null;
  }
}

function decodePath(pathname: string): string | null {
  try {
    return decodeURIComponent(pathname);
  } catch {
    return null;
  }
}
