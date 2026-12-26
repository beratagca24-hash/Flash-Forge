const CSRF_COOKIE = 'XSRF-TOKEN';

/** The current CSRF token, or undefined when the cookie is missing or unusable as a header value. */
export function readCsrfToken(): string | undefined {
  for (const pair of document.cookie.split(';')) {
    const separator = pair.indexOf('=');
    if (separator >= 0 && pair.slice(0, separator).trim() === CSRF_COOKIE) {
      return decodeToken(pair.slice(separator + 1).trim());
    }
  }
  return undefined;
}

function decodeToken(value: string): string | undefined {
  try {
    const token = decodeURIComponent(value);
    return /^[\x21-\x7e]+$/.test(token) ? token : undefined;
  } catch {
    return undefined;
  }
}
