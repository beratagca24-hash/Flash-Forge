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
      window.clearTimeout(timer);
      setNow(serverClock.now());
      scheduleNext();
    }
    scheduleNext();
    // Also after zero: a clock that was ahead by mistake is put right by the next answer.
    const unsubscribe = serverClock.subscribe(tick);
    return () => {
      unsubscribe();
      window.clearTimeout(timer);
    };
  }, [target]);

  return Math.max(0, target - now);
}
