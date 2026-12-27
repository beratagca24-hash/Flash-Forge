import { Fragment } from 'react';
import { Navigate, Outlet, useLocation } from 'react-router';

import { ErrorPanel } from '../../../shared/components/ErrorPanel';
import { RefreshIcon } from '../../../shared/components/icons';
import { useCurrentUser } from '../api/currentUser';
import { loginPath } from '../returnAddress';

/**
 * The pages below it need a user of any role; an anonymous visitor logs in and comes back. As with
 * RequireRole, the backend decides what the user may see.
 */
export function RequireLogin() {
  const { data: user, isError, error, refetch } = useCurrentUser();
  const location = useLocation();

  if (user === undefined) {
    return isError ? (
      <ErrorPanel
        title="Oturum bilgisi alınamadı"
        headingLevel={1}
        error={error}
        onRetry={() => void refetch()}
      />
    ) : (
      <p
        role="status"
        className="flex items-center justify-center gap-2 rounded-panel bg-surface px-6 py-14 text-content-muted shadow-card"
      >
        <RefreshIcon className="size-5 text-accent motion-safe:animate-spin" />
        Oturum kontrol ediliyor…
      </p>
    );
  }
  return user === null ? (
    <Navigate to={loginPath(location)} replace />
  ) : (
    // Another user starts with fresh components.
    <Fragment key={user.id}>
      <Outlet />
    </Fragment>
  );
}
