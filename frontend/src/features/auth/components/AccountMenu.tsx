import { useQueryClient } from '@tanstack/react-query';
import { useRef, useState } from 'react';
import { Link, useLocation, useNavigate } from 'react-router';

import { describeError } from '../../../shared/api/errorMessage';
import { useCurrentUser } from '../api/currentUser';
import { forgetUser, requestLogout } from '../api/session';
import { loginPath } from '../returnAddress';

const CONTROL =
  'cursor-pointer rounded-control border border-content-muted px-4 py-1.5 whitespace-nowrap hover:bg-canvas';

/** The user's name with a logout button, or a login link. */
export function AccountMenu() {
  const { data: user, isError, refetch } = useCurrentUser();
  const location = useLocation();

  if (user === undefined) {
    return isError ? (
      <div className="flex flex-wrap items-center gap-element text-body">
        <p role="alert">Oturum bilgisi alınamadı.</p>
        <button type="button" onClick={() => void refetch()} className={CONTROL}>
          Yeniden dene
        </button>
      </div>
    ) : null;
  }
  if (user === null) {
    return location.pathname === '/login' ? null : (
      <Link to={loginPath(location)} className={`${CONTROL} text-body`}>
        Giriş yap
      </Link>
    );
  }
  return <LoggedIn displayName={user.displayName} />;
}

function LoggedIn({ displayName }: { displayName: string }) {
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const isRunning = useRef(false);
  const [isPending, setIsPending] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function handleLogout() {
    if (isRunning.current) {
      return;
    }
    isRunning.current = true;
    setIsPending(true);
    setError(null);
    try {
      await requestLogout();
    } catch (failure) {
      // The session may still be valid, so the user stays visibly logged in.
      setError(`Çıkış yapılamadı. ${describeError(failure)}`);
      isRunning.current = false;
      setIsPending(false);
      return;
    }
    try {
      // Leave first: on a protected page the anonymous user would be redirected to the login page.
      await navigate('/', { flushSync: true });
    } finally {
      forgetUser(queryClient);
    }
  }

  return (
    <div className="flex min-w-0 flex-wrap items-center justify-end gap-x-element gap-y-1 text-body">
      <span className="max-w-40 truncate md:max-w-80" title={displayName}>
        {displayName}
      </span>
      <button
        type="button"
        onClick={() => void handleLogout()}
        aria-disabled={isPending}
        className={CONTROL}
      >
        {isPending ? 'Çıkış yapılıyor…' : 'Çıkış yap'}
      </button>
      <div role="alert" className="basis-full text-right empty:hidden">
        {error}
      </div>
    </div>
  );
}
