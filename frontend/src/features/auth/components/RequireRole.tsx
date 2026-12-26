import type { ReactNode } from 'react';
import { Navigate, useLocation } from 'react-router';

import { describeError } from '../../../shared/api/errorMessage';
import { type Role, useCurrentUser } from '../api/currentUser';
import { AccessDeniedPage } from '../pages/AccessDeniedPage';
import { loginPath } from '../returnAddress';

/**
 * Shows its children to users with the role only. This guides the user and is NOT a security
 * control: anyone can change code in the browser. The backend authorizes every request itself.
 */
export function RequireRole({ role, children }: { role: Role; children: ReactNode }) {
  const { data: user, isError, error, refetch } = useCurrentUser();
  const location = useLocation();

  if (user === undefined) {
    return (
      <main className="mx-auto max-w-page p-4 md:p-8">
        {isError ? (
          <div role="alert" className="rounded-panel bg-surface p-6 shadow-card md:p-8">
            <h1 className="text-title font-semibold tracking-tight">Oturum bilgisi alınamadı</h1>
            <p className="mt-element text-content-muted">{describeError(error)}</p>
            <button
              type="button"
              onClick={() => void refetch()}
              className="mt-6 cursor-pointer rounded-control bg-accent px-5 py-2.5 text-on-accent"
            >
              Yeniden dene
            </button>
          </div>
        ) : (
          <p role="status">Oturum kontrol ediliyor…</p>
        )}
      </main>
    );
  }
  if (user === null) {
    return <Navigate to={loginPath(location)} replace />;
  }
  return user.role === role ? children : <AccessDeniedPage />;
}
