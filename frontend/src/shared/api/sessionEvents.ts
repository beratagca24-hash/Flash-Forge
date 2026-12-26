/**
 * Connects the API client, which sees that a session has ended, with the code that owns the user
 * state. The number identifies the session a request was sent in, so that a late 401 of an earlier
 * session cannot end a newer one.
 */
let currentSession = 0;
const listeners = new Set<() => void>();

export function getCurrentSession(): number {
  return currentSession;
}

/** Call this whenever the user changed: after login, logout and the end of a session. */
export function startNewSession(): void {
  currentSession += 1;
}

export function reportSessionEnded(session: number): void {
  if (session === currentSession) {
    listeners.forEach((listener) => listener());
  }
}

export function onSessionEnded(listener: () => void): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}
