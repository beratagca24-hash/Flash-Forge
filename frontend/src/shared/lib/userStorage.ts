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

/** The same for this tab only; it outlives a reload, but not the tab. */
export function readTabStorage(name: string): string | undefined {
  try {
    return sessionStorage.getItem(PREFIX + name) ?? undefined;
  } catch {
    return undefined;
  }
}

/** Undefined removes the value. */
export function writeTabStorage(name: string, value: string | undefined): void {
  try {
    if (value === undefined) {
      sessionStorage.removeItem(PREFIX + name);
    } else {
      sessionStorage.setItem(PREFIX + name, value);
    }
  } catch {
    // Blocked or full.
  }
}

export function clearUserStorage(): void {
  clear(() => localStorage);
  clear(() => sessionStorage);
}

/** Even the access to a blocked storage throws, so it happens in here. */
function clear(open: () => Storage): void {
  try {
    const storage = open();
    Object.keys(storage)
      .filter((key) => key.startsWith(PREFIX))
      .forEach((key) => storage.removeItem(key));
  } catch {
    // Blocked: then nothing was stored either.
  }
}
