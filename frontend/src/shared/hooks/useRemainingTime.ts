import { useEffect, useState } from 'react';

import { serverClock } from '../api/serverClock';

/** Milliseconds until the instant on the server's clock, updated every second; 0 once it passed. */
export function useRemainingTime(instant: string): number {
  const target = Date.parse(instant);
  const [now, setNow] = useState(() => serverClock.now());

  useEffect(() => {
    let timer: number | undefined;
    function scheduleNext() {
      const remaining = target - serverClock.now();
      if (remaining > 0) {
        // Up to the next whole second of the remaining time, so that no second is skipped.
        timer = window.setTimeout(tick, remaining % 1000 || 1000);
      }
    }
    function tick() {
      setNow(serverClock.now());
      scheduleNext();
    }
    scheduleNext();
    return () => window.clearTimeout(timer);
  }, [target]);

  return Math.max(0, target - now);
}
