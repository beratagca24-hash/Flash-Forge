/** The Date header has whole seconds; the answer was created up to this much later. */
const HEADER_PRECISION_MS = 1000;

/**
 * Estimates the server's clock, because times such as endsAt are decided by the server and the
 * clock of the device can be wrong. Before the first answer it equals the device's clock.
 *
 * An answer dated D that took T to arrive proves that the server's clock is now between D and
 * D + precision + T. An estimate inside that range is kept, since replacing it would only make a
 * countdown jump. Otherwise the estimate becomes D: it can be late by a moment but never early, so
 * a countdown that reaches zero really is over.
 */
export class ServerClock {
  private offsetMs = 0;
  private readonly listeners = new Set<() => void>();

  now(): number {
    return Date.now() + this.offsetMs;
  }

  /** Reports a new estimate, for example after the clock of the device has jumped. */
  subscribe(listener: () => void): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }

  /**
   * @param dateHeader the Date header of an answer; a missing or unreadable one is ignored
   * @param sentAt Date.now() when the request was sent
   */
  synchronize(dateHeader: string | null, sentAt: number): void {
    const serverTime = dateHeader === null ? NaN : Date.parse(dateHeader);
    if (Number.isNaN(serverTime)) {
      return;
    }
    const receivedAt = Date.now();
    const earliest = serverTime - receivedAt;
    const latest = earliest + HEADER_PRECISION_MS + Math.max(0, receivedAt - sentAt);
    if (this.offsetMs < earliest || this.offsetMs > latest) {
      this.offsetMs = earliest;
      this.listeners.forEach((listener) => listener());
    }
  }
}

/** The clock of the backend behind the API client, which synchronizes it with every answer. */
export const serverClock = new ServerClock();
