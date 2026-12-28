import type { QueryClient } from '@tanstack/react-query';

import { apiRequest, refreshCsrfToken } from '../../../shared/api/client';
import {
  ApiError,
  InvalidResponseError,
  NetworkError,
  RequestTimeoutError,
} from '../../../shared/api/errors';
import { startNewSession } from '../../../shared/api/sessionEvents';
import { clearTabStorage } from '../../../shared/lib/userStorage';
import { type CurrentUser, currentUserQuery, parseCurrentUser } from './currentUser';
import { announceSessionChange, type SessionChange } from './sessionChannel';
import { clearUserData } from './userData';

/**
 * Logs in and makes the user known to the application. This is deliberately not a TanStack
 * mutation: the mutation cache would keep the password as the mutation's variables.
 */
export async function login(
  queryClient: QueryClient,
  credentials: { email: string; password: string },
): Promise<void> {
  await refreshCsrfToken();
  let user: CurrentUser;
  try {
    user = parseCurrentUser(await apiRequest('/auth/login', { method: 'POST', body: credentials }));
  } catch (error) {
    if (isAnswerLost(error)) {
      void findLostSession(queryClient);
    }
    throw error;
  }
  changeUser(queryClient, user);
  refreshCsrfTokenInBackground();
}

/** Without a usable answer, the backend may or may not have opened the session. */
function isAnswerLost(error: unknown): boolean {
  return (
    error instanceof NetworkError ||
    error instanceof RequestTimeoutError ||
    error instanceof InvalidResponseError
  );
}

/** Runs in the background, so that the user sees the error of the login without waiting. */
async function findLostSession(queryClient: QueryClient): Promise<void> {
  await recheckCurrentUser(queryClient);
  if (queryClient.getQueryData(currentUserQuery.queryKey)) {
    announceSessionChange();
  }
}

/** Asks the backend again who the user is. An answer already on its way may be outdated. */
export async function recheckCurrentUser(queryClient: QueryClient): Promise<void> {
  const { queryKey } = currentUserQuery;
  await queryClient.cancelQueries({ queryKey });
  await queryClient.refetchQueries({ queryKey });
}

/** Ends the session on the server. Resolves as well when it had already ended. */
export async function requestLogout(): Promise<void> {
  try {
    await apiRequest<void>('/auth/logout', { method: 'POST', endsSessionOn401: false });
  } catch (error) {
    if (!(error instanceof ApiError && error.code === 'AUTHENTICATION_REQUIRED')) {
      throw error;
    }
  }
  startNewSession();
  refreshCsrfTokenInBackground();
}

/** Makes the application anonymous after the user asked for it: nothing of the user stays. */
export function forgetLoggedOutUser(queryClient: QueryClient): void {
  changeUser(queryClient, null, 'logout');
  clearTabStorage();
}

/** Makes the application anonymous after the session ended on the server. */
export function forgetUser(queryClient: QueryClient): void {
  // Already anonymous: nothing to clear, and refetching would only cause more 401 answers.
  if (queryClient.getQueryData(currentUserQuery.queryKey) !== null) {
    changeUser(queryClient, null);
  }
}

/**
 * Login and logout invalidate the CSRF token. A failure is not reported: the next state-changing
 * request fetches a missing token itself.
 */
export function refreshCsrfTokenInBackground(): void {
  refreshCsrfToken().catch(() => undefined);
}

function changeUser(
  queryClient: QueryClient,
  user: CurrentUser | null,
  change: SessionChange = 'changed',
): void {
  startNewSession();
  // An answer about the previous session must not overwrite the new user.
  void queryClient.cancelQueries({ queryKey: currentUserQuery.queryKey });
  queryClient.setQueryData(currentUserQuery.queryKey, user);
  clearUserData(queryClient, user);
  announceSessionChange(change);
}
