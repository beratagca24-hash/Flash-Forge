import type { Query, QueryClient } from '@tanstack/react-query';

import { clearUserStorage } from '../../../shared/lib/userStorage';

/**
 * Drops everything kept for the previous user, in the cache and in the browser's storage, except the
 * user query itself, and cancels running queries. All query data goes, not only data known to be
 * personal, so that a new query cannot be forgotten here. Queries on the visible page are emptied
 * and, if enabled, loaded again.
 *
 * Running mutations are NOT cancelled: clearing the mutation cache only forgets them, and their
 * success handlers still run. A handler must therefore not write its response into the query cache;
 * it either only invalidates queries, or compares getCurrentSession() with the value at its start.
 */
export function clearUserData(queryClient: QueryClient): void {
  const isUserData = ({ queryKey }: Query) => !(queryKey[0] === 'auth' && queryKey[1] === 'me');
  // Not type: 'inactive', which includes mounted queries that are disabled: once removed, those
  // would keep showing the old data. What is on screen has to be reset instead.
  queryClient.removeQueries({
    predicate: (query) => isUserData(query) && query.getObserversCount() === 0,
  });
  void queryClient.resetQueries({ predicate: isUserData });
  queryClient.getMutationCache().clear();
  clearUserStorage();
}
