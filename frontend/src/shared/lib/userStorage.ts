/** Everything below this prefix belongs to the current user and is removed with the session. */
const PREFIX = 'flashforge:user:';

/** Undefined when there is nothing, or when the browser does not allow storage. */
export function readUserStorage(name: string): string | undefined {
  try {
    return localStorage.getItem(PREFIX + name) ?? undefined;
  } catch {
    return undefined;
  }
}

/** Stores a convenience for later visits; without storage, the application works without it. */
export function writeUserStorage(name: string, value: string): void {
  try {
    localStorage.setItem(PREFIX + name, value);
  } catch {
    // Blocked or full.
  }
}

export function clearUserStorage(): void {
  try {
    Object.keys(localStorage)
      .filter((key) => key.startsWith(PREFIX))
      .forEach((key) => localStorage.removeItem(key));
  } catch {
    // Blocked: then nothing was stored either.
  }
}
