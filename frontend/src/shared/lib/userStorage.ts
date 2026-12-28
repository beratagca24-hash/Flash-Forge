/** Everything below this prefix belongs to a user. When it is removed: clearUserStorage. */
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

/**
 * The same for this tab only; it outlives a reload, but not the tab. The value belongs to the user
 * with the ID "owner", because it can also outlive the session: nobody else must ever get it.
 */
export function readTabStorage(owner: string, name: string): string | undefined {
  try {
    return sessionStorage.getItem(tabKey(owner, name)) ?? undefined;
  } catch {
    return undefined;
  }
}

/** Undefined removes the value. */
export function writeTabStorage(owner: string, name: string, value: string | undefined): void {
  try {
    if (value === undefined) {
      sessionStorage.removeItem(tabKey(owner, name));
    } else {
      sessionStorage.setItem(tabKey(owner, name), value);
    }
  } catch {
    // Blocked or full.
  }
}

/** User IDs are UUIDs, so the first colon ends the owner. */
function tabKey(owner: string, name: string): string {
  return `${PREFIX}${owner}:${name}`;
}

/** Removes everything, except the values of this tab whose owner is to be kept. */
export function clearUserStorage(isKept: (owner: string) => boolean = () => false): void {
  clear(() => localStorage);
  clearTabStorage(isKept);
}

export function clearTabStorage(isKept: (owner: string) => boolean = () => false): void {
  clear(
    () => sessionStorage,
    (key) => isKept(key.slice(PREFIX.length).split(':', 1)[0] ?? ''),
  );
}

/** Even the access to a blocked storage throws, so it happens in here. */
function clear(open: () => Storage, isKept: (key: string) => boolean = () => false): void {
  try {
    const storage = open();
    Object.keys(storage)
      .filter((key) => key.startsWith(PREFIX) && !isKept(key))
      .forEach((key) => storage.removeItem(key));
  } catch {
    // Blocked: then nothing was stored either.
  }
}
