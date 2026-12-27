import { Fragment, type ReactNode } from 'react';
import { Navigate, useLocation } from 'react-router';

import { ErrorPanel } from '../../../shared/components/ErrorPanel';
import { RefreshIcon } from '../../../shared/components/icons';
import { type Role, useCurrentUser } from '../api/currentUser';
import { AccessDeniedPage } from '../pages/AccessDeniedPage';
import { loginPath } from '../returnAddress';

/**
 * Shows its children to users with the role only. This guides the user and is NOT a security
 * control: anyone can change code in the browser. The backend authorizes every request itself.
 */
export function RequireRole({
  role,
  deniedPage = <AccessDeniedPage />,
  children,
}: {
  role: Role;
  /** For a user with another role, where the message needs a frame of its own. */
  deniedPage?: ReactNode;
  children: ReactNode;
}) {
  const { data: user, isError, error, refetch } = useCurrentUser();
  const location = useLocation();

  if (user === undefined) {
    return (
      <main className="mx-auto max-w-page p-4 md:p-8">
        {isError ? (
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
        )}
      </main>
    );
  }
  if (user === null) {
    return <Navigate to={loginPath(location)} replace />;
  }
  // A new user, also one who logged in through another tab, starts with fresh components: forms and
  // messages of the previous one must not stay.
  return user.role === role ? (
    <Fragment key={user.id}>{children}</Fragment>
  ) : (
    deniedPage
  );
}
