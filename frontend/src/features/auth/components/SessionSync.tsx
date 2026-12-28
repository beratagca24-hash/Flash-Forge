import { useQueryClient } from '@tanstack/react-query';
import { useEffect } from 'react';

import { onSessionEnded, startNewSession } from '../../../shared/api/sessionEvents';
import { clearTabStorage } from '../../../shared/lib/userStorage';
import { forgetUser, recheckCurrentUser, refreshCsrfTokenInBackground } from '../api/session';
import { openSessionChannel } from '../api/sessionChannel';

/**
 * Makes the application anonymous when any request finds the session ended, and follows changes
 * made in other tabs. Pages that need a session then redirect to the login page through
 * RequireRole; public pages stay.
 */
export function SessionSync() {
  const queryClient = useQueryClient();

  useEffect(() => {
    refreshCsrfTokenInBackground();
    return onSessionEnded(() => forgetUser(queryClient));
  }, [queryClient]);

  useEffect(
    // Only asks the backend and announces nothing itself, so tabs cannot trigger each other.
    () =>
      openSessionChannel((change) => {
        if (change === 'logout') {
          // Before the backend answers, a repetition must not write the removed record again.
          startNewSession();
          clearTabStorage();
        }
        void recheckCurrentUser(queryClient);
      }),
    [queryClient],
  );

  return null;
}
