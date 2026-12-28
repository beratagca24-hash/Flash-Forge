import { useQueryClient } from '@tanstack/react-query';
import { useRef, useState } from 'react';
import { useLocation, useNavigate } from 'react-router';

import { describeError } from '../../../shared/api/errorMessage';
import { Button, ButtonLink } from '../../../shared/components/Button';
import { ErrorText } from '../../../shared/components/ErrorText';
import { AlertIcon } from '../../../shared/components/icons';
import { useCurrentUser } from '../api/currentUser';
import { forgetLoggedOutUser, requestLogout } from '../api/session';
import { loginPath } from '../returnAddress';

/** The user's name with a logout button, or a login link. */
export function AccountMenu() {
  const { data: user, isError, refetch } = useCurrentUser();
  const location = useLocation();

  if (user === undefined) {
    return isError ? (
      <div className="flex items-center gap-element text-body">
        {/* Without room for the sentence the button has to explain itself. */}
        <p role="alert" className="max-lg:sr-only">
          Oturum bilgisi alınamadı.
        </p>
        <Button variant="secondary" onClick={() => void refetch()} className="text-body">
          <AlertIcon />
          Oturumu yenile
        </Button>
      </div>
    ) : null;
  }
  if (user === null) {
    return location.pathname === '/login' ? null : (
      <ButtonLink to={loginPath(location)} variant="secondary" className="text-body">
        Giriş yap
      </ButtonLink>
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
      forgetLoggedOutUser(queryClient);
    }
  }

  return (
    <div className="flex min-w-0 flex-wrap items-center justify-end gap-x-element gap-y-1 text-body">
      {/* Short at md, where it shares the row with the menu of the storefront. */}
      <span className="max-w-40 truncate max-sm:sr-only md:max-w-28 lg:max-w-60" title={displayName}>
        {displayName}
      </span>
      <Button
        variant="secondary"
        onClick={() => void handleLogout()}
        aria-disabled={isPending}
        className="text-body"
      >
        {isPending ? 'Çıkış yapılıyor…' : 'Çıkış yap'}
      </Button>
      <div role="alert" className="flex basis-full justify-end empty:hidden">
        {error !== null && <ErrorText>{error}</ErrorText>}
      </div>
    </div>
  );
}
