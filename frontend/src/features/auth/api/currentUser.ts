import { queryOptions, useQuery } from '@tanstack/react-query';

import { apiRequest } from '../../../shared/api/client';
import { ApiError, InvalidResponseError } from '../../../shared/api/errors';
import { startNewSession } from '../../../shared/api/sessionEvents';
import { clearTabStorage } from '../../../shared/lib/userStorage';
import { clearUserData, keepsActionsOf } from './userData';

const ROLES = ['CUSTOMER', 'ADMIN'] as const;
export type Role = (typeof ROLES)[number];

export interface CurrentUser {
  id: string;
  email: string;
  displayName: string;
  /** Null for a role this frontend does not know; such a user gets no privileges. */
  role: Role | null;
}

/** Query data: the user, or null for an anonymous visitor. A failed request stays an error. */
export const currentUserQuery = queryOptions({
  queryKey: ['auth', 'me'],
  queryFn: async ({ client, signal }): Promise<CurrentUser | null> => {
    const user = await fetchCurrentUser(signal);
    // Cancelled by a login or logout meanwhile: this answer is about the previous session.
    signal.throwIfAborted();
    // The session cookie is shared by all tabs, so another tab may have changed the user, also from
    // anonymous (null) to a user. Undefined is the first answer: there is nothing to end yet.
    const previous = client.getQueryData<CurrentUser | null>(['auth', 'me']);
    if (previous !== undefined && (previous?.id !== user?.id || previous?.role !== user?.role)) {
      startNewSession();
      clearUserData(client, user);
    } else {
      // Also when the page was loaded for another user than the one who left something in this tab.
      clearTabStorage(keepsActionsOf(user));
    }
    return user;
  },
  staleTime: Infinity,
  gcTime: Infinity,
  refetchOnWindowFocus: 'always',
});

export function useCurrentUser() {
  return useQuery(currentUserQuery);
}

async function fetchCurrentUser(signal: AbortSignal): Promise<CurrentUser | null> {
  try {
    return parseCurrentUser(await apiRequest('/auth/me', { signal, endsSessionOn401: false }));
  } catch (error) {
    if (error instanceof ApiError && error.code === 'AUTHENTICATION_REQUIRED') {
      return null;
    }
    throw error;
  }
}

export function parseCurrentUser(body: unknown): CurrentUser {
  const { id, email, displayName, role } = (body ?? {}) as Record<string, unknown>;
  if (
    typeof id !== 'string' ||
    !id ||
    typeof email !== 'string' ||
    typeof displayName !== 'string'
  ) {
    throw new InvalidResponseError(200, undefined);
  }
  return { id, email, displayName, role: ROLES.find((known) => known === role) ?? null };
}
