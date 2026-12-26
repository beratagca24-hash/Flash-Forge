import { useQueryClient } from '@tanstack/react-query';
import { type SubmitEvent, useEffect, useRef, useState } from 'react';
import { Navigate, useSearchParams } from 'react-router';

import { describeError } from '../../../shared/api/errorMessage';
import { ApiError } from '../../../shared/api/errors';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { useCurrentUser } from '../api/currentUser';
import { login } from '../api/session';
import { destinationAfterLogin, RETURN_PARAM } from '../returnAddress';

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
  return isFormOpen ? <LoginForm /> : <p role="status">Oturum kontrol ediliyor…</p>;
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
    <section className="mx-auto max-w-md rounded-panel bg-surface p-6 shadow-card md:p-8">
      <h1 className="text-title font-semibold tracking-tight">Giriş yap</h1>
      {/* method="post": without JavaScript the browser must not put the password into the URL. */}
      <form
        method="post"
        noValidate
        onSubmit={(event) => void handleSubmit(event)}
        className="mt-6 flex flex-col gap-5"
      >
        <div role="alert" className="font-semibold empty:hidden">
          {errors.form}
        </div>
        <TextField
          ref={emailRef}
          label="E-posta"
          name="email"
          type="email"
          autoComplete="username"
          error={errors.email}
        />
        <TextField
          ref={passwordRef}
          label="Parola"
          name="password"
          type="password"
          autoComplete="current-password"
          error={errors.password}
        />
        <button
          type="submit"
          aria-disabled={isPending}
          className="cursor-pointer rounded-control bg-accent px-5 py-2.5 text-on-accent aria-disabled:cursor-progress"
        >
          {isPending ? 'Giriş yapılıyor…' : 'Giriş yap'}
        </button>
      </form>
    </section>
  );
}

interface TextFieldProps {
  ref: React.Ref<HTMLInputElement>;
  label: string;
  name: string;
  type: 'email' | 'password';
  autoComplete: string;
  error: string | undefined;
}

function TextField({ ref, label, name, type, autoComplete, error }: TextFieldProps) {
  const errorId = `${name}-error`;
  return (
    <div>
      <label htmlFor={name}>{label}</label>
      <input
        ref={ref}
        id={name}
        name={name}
        type={type}
        autoComplete={autoComplete}
        aria-required
        aria-invalid={error !== undefined}
        aria-describedby={error === undefined ? undefined : errorId}
        className="mt-1 block w-full rounded-control border border-content-muted bg-surface px-5 py-2.5"
      />
      {error !== undefined && (
        <p id={errorId} className="mt-1 text-body">
          {error}
        </p>
      )}
    </div>
  );
}

function loginErrorMessage(error: unknown): string {
  return error instanceof ApiError && error.code === 'INVALID_CREDENTIALS'
    ? 'E-posta veya parola hatalı.'
    : describeError(error);
}
