import { useQueryClient } from '@tanstack/react-query';
import { type ReactNode, type SubmitEvent, useEffect, useId, useRef, useState } from 'react';
import { Navigate, useSearchParams } from 'react-router';

import { describeError } from '../../../shared/api/errorMessage';
import { ApiError } from '../../../shared/api/errors';
import { Button } from '../../../shared/components/Button';
import { ErrorText } from '../../../shared/components/ErrorText';
import { TextField } from '../../../shared/components/fields';
import { Skeleton } from '../../../shared/components/Skeleton';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { useCurrentUser } from '../api/currentUser';
import { login } from '../api/session';
import { destinationAfterLogin, isReturnToOffer, RETURN_PARAM } from '../returnAddress';

export function LoginPage() {
  useDocumentTitle('Giriş yap');
  const [searchParams] = useSearchParams();
  const { data: user, isPending, failureCount, errorUpdateCount } = useCurrentUser();
  // When the check fails, logging in is still possible, so do not wait for its retries.
  const isFirstCheck = isPending && failureCount === 0 && errorUpdateCount === 0;
  const [isFormOpen, setIsFormOpen] = useState(!isFirstCheck);
  if (!isFormOpen && !isFirstCheck) {
    // Stays open: a later check looks like the first one and must not discard what was typed.
    setIsFormOpen(true);
  }

  if (user) {
    // Reached after a successful login and by users who are already logged in.
    return (
      <Navigate to={destinationAfterLogin(searchParams.get(RETURN_PARAM), user.role)} replace />
    );
  }
  return (
    <LoginCard
      reason={
        isReturnToOffer(searchParams.get(RETURN_PARAM))
          ? 'Rezervasyon için giriş yapın; sonra seçtiğiniz ürüne dönersiniz.'
          : undefined
      }
    >
      {isFormOpen ? <LoginForm /> : <FormSkeleton />}
    </LoginCard>
  );
}

function LoginCard({ reason, children }: { reason: string | undefined; children: ReactNode }) {
  const reasonId = useId();
  return (
    <section
      // The focus goes to the first field, past the reason: with this it is read all the same.
      role={reason && 'group'}
      aria-describedby={reason && reasonId}
      className="mx-auto max-w-md rounded-panel bg-surface p-6 shadow-card md:p-8">
      <h1 className="text-title font-semibold tracking-tight">Giriş yap</h1>
      {reason !== undefined && (
        <p id={reasonId} className="mt-2 leading-normal text-content-muted">
          {reason}
        </p>
      )}
      <div className="mt-6">{children}</div>
    </section>
  );
}

/** While the session is checked: a user who is already logged in never needs the form. */
function FormSkeleton() {
  return (
    <>
      <p role="status" className="sr-only">
        Oturum kontrol ediliyor…
      </p>
      <div className="flex flex-col gap-5">
        {['email', 'password'].map((field) => (
          <div key={field}>
            <Skeleton className="h-5.25 w-16" />
            <Skeleton className="mt-1 h-12 rounded-control" />
          </div>
        ))}
        <Skeleton className="h-12 rounded-control" />
      </div>
    </>
  );
}

interface LoginErrors {
  email?: string;
  password?: string;
  form?: string;
}

function LoginForm() {
  const queryClient = useQueryClient();
  const emailRef = useRef<HTMLInputElement>(null);
  const passwordRef = useRef<HTMLInputElement>(null);
  const isRunning = useRef(false);
  const [isPending, setIsPending] = useState(false);
  const [errors, setErrors] = useState<LoginErrors>({});

  useEffect(() => {
    emailRef.current?.focus();
  }, []);

  async function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    const emailInput = emailRef.current;
    const passwordInput = passwordRef.current;
    if (isRunning.current || !emailInput || !passwordInput) {
      return;
    }
    const email = emailInput.value.trim();
    // The password is read from the field when needed and never copied into React state.
    const password = passwordInput.value;
    if (!email || !password) {
      setErrors({
        ...(!email && { email: 'E-posta adresinizi girin.' }),
        ...(!password && { password: 'Parolanızı girin.' }),
      });
      (email ? passwordInput : emailInput).focus();
      return;
    }

    isRunning.current = true;
    setIsPending(true);
    setErrors({});
    try {
      await login(queryClient, { email, password });
    } catch (error) {
      passwordInput.value = '';
      passwordInput.focus();
      setErrors({ form: loginErrorMessage(error) });
      isRunning.current = false;
      setIsPending(false);
    }
  }

  return (
    // method="post": without JavaScript the browser must not put the password into the URL.
    <form
      method="post"
      noValidate
      onSubmit={(event) => void handleSubmit(event)}
      className="flex flex-col gap-5"
    >
      <div role="alert" className="rounded-17 bg-canvas px-4 py-3 text-body empty:hidden">
        {errors.form !== undefined && <ErrorText>{errors.form}</ErrorText>}
      </div>
      <TextField
        ref={emailRef}
        label="E-posta"
        name="email"
        type="email"
        autoComplete="username"
        aria-required
        error={errors.email}
      />
      <TextField
        ref={passwordRef}
        label="Parola"
        name="password"
        type="password"
        autoComplete="current-password"
        aria-required
        error={errors.password}
      />
      <Button type="submit" aria-disabled={isPending} className="min-h-12">
        {isPending ? 'Giriş yapılıyor…' : 'Giriş yap'}
      </Button>
    </form>
  );
}

function loginErrorMessage(error: unknown): string {
  return error instanceof ApiError && error.code === 'INVALID_CREDENTIALS'
    ? 'E-posta veya parola hatalı.'
    : describeError(error);
}
