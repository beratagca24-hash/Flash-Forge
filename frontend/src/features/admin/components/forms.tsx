import { type ReactNode, type Ref, type SubmitEvent, useEffect, useRef, useState } from 'react';

import { describeRetry, describeWriteError, type WriteErrorTexts } from '../../../shared/api/errorMessage';
import { ErrorCodes } from '../../../shared/components/ErrorPanel';
import { ErrorMessage } from '../../../shared/components/ErrorText';
import { AlertIcon, CheckIcon, WarningIcon } from '../../../shared/components/icons';
import { Progress } from '../../../shared/components/QueryView';

export type FieldErrors<F extends string> = Partial<Record<F, string>>;

interface FormProblem<F extends string> {
  fields: FieldErrors<F>;
  /** Above the form; the errors of the fields are explained there. */
  message?: string | undefined;
  /** The answer of the server, for its codes. */
  cause?: unknown;
}

/** For what went wrong, above or instead of what caused it. It can take the focus. */
export const MESSAGE_BOX =
  'rounded-control border border-danger bg-surface px-4 py-3 leading-normal outline-none empty:hidden';

const NONE = { fields: {} };
const CHECK_FIELDS = 'Kaydedilmedi. İşaretli alanları düzeltin.';

/**
 * The errors of a form, with the focus on what has to be corrected: the first wrong field in the
 * order of the form, or the message when no field is to blame.
 */
export function useFormErrors<F extends string>() {
  const formRef = useRef<HTMLFormElement>(null);
  const messageRef = useRef<HTMLDivElement>(null);
  const [problem, setProblem] = useState<FormProblem<F>>(NONE);

  useEffect(() => {
    const field = [...(formRef.current?.elements ?? [])].find(
      (element) => element instanceof HTMLElement && (element as HTMLInputElement).name in problem.fields,
    ) as HTMLElement | undefined;
    if (field) {
      field.focus();
    } else if (problem.message !== undefined) {
      messageRef.current?.focus();
    }
  }, [problem]);

  return {
    formRef,
    messageRef,
    problem,
    clear: () => setProblem(NONE),
    /** Returns whether there is one. */
    showFieldErrors: (fields: FieldErrors<F>): boolean => {
      const hasErrors = Object.keys(fields).length > 0;
      setProblem(hasErrors ? { fields, message: CHECK_FIELDS } : NONE);
      return hasErrors;
    },
    showMessage: (message: string) => setProblem({ fields: {}, message }),
    /** field: the one the answer is about, if any. */
    showFailure: (error: unknown, texts: WriteErrorTexts, field?: F) => {
      const message = describeWriteError(error, texts);
      setProblem(
        field === undefined
          ? { fields: {}, message, cause: error }
          : {
              fields: { [field]: message } as FieldErrors<F>,
              message: CHECK_FIELDS,
              cause: error,
            },
      );
    },
  };
}

interface FormMessageProps {
  problem: FormProblem<string>;
  messageRef: Ref<HTMLDivElement>;
}

/** The summary above the fields. The container is always there, so that screen readers notice it. */
export function FormMessage({ problem: { message, cause }, messageRef }: FormMessageProps) {
  return (
    <div
      ref={messageRef}
      role="alert"
      tabIndex={-1}
      className={MESSAGE_BOX}
    >
      {message !== undefined && (
        <>
          <ErrorMessage>{message}</ErrorMessage>
          {cause !== undefined && <ErrorCodes error={cause} />}
        </>
      )}
    </div>
  );
}

/** While an idempotent request is repeated; belongs into DialogActions. */
export function RepeatNotice({ reason }: { reason: Error | null }) {
  return (
    <FooterStatus>{reason !== null && <Progress>{describeRetry(reason)}</Progress>}</FooterStatus>
  );
}

/** What is going on, beside the buttons of a dialog. */
export function FooterStatus({ children }: { children: ReactNode }) {
  return (
    <div
      role="status"
      // Empty it takes no room, also not that of the gap below it on a phone.
      className="flex min-w-0 flex-1 items-center text-content-muted empty:-mb-3 sm:empty:mb-0"
    >
      {children}
    </div>
  );
}

export function SuccessNotice({ children }: { children: ReactNode }) {
  return <Notice tone="success">{children}</Notice>;
}

const NOTICES = {
  success: { Sign: CheckIcon, border: 'border-success', sign: 'text-success' },
  /** Done, but not with the result one hopes for. */
  info: { Sign: AlertIcon, border: 'border-info', sign: 'text-info' },
  warning: { Sign: WarningIcon, border: 'border-warning', sign: 'text-warning' },
};

interface NoticeProps {
  tone: keyof typeof NOTICES;
  children: ReactNode;
}

/** What was done. It takes the focus, because the control that did it is often gone. */
export function Notice({ tone, children }: NoticeProps) {
  const { Sign, border, sign } = NOTICES[tone];
  const noticeRef = useRef<HTMLDivElement>(null);
  useEffect(() => noticeRef.current?.focus(), []);
  return (
    <div
      ref={noticeRef}
      role="status"
      tabIndex={-1}
      className={`mb-6 flex items-start gap-2 rounded-panel border ${border} bg-surface px-4 py-3 leading-normal outline-none`}
    >
      <Sign className={`mt-0.5 size-4.5 ${sign}`} />
      <div className="min-w-0 wrap-anywhere">{children}</div>
    </div>
  );
}

/** Reads the fields of a submitted form as trimmed texts. */
export function readForm(event: SubmitEvent<HTMLFormElement>): (name: string) => string {
  event.preventDefault();
  const data = new FormData(event.currentTarget);
  return (name) => {
    const value = data.get(name);
    return typeof value === 'string' ? value.trim() : '';
  };
}

/** For a required text with the API's limit; undefined when it is fine. */
export function textError(value: string, name: string, maxLength: number): string | undefined {
  if (value === '') {
    return `${name} girin.`;
  }
  return value.length > maxLength
    ? `En fazla ${maxLength} karakter girin (şu an ${value.length}).`
    : undefined;
}

/** Drops the fields without an error. */
export function onlyErrors<F extends string>(errors: Partial<Record<F, string | undefined>>) {
  return Object.fromEntries(
    Object.entries(errors).filter(([, error]) => error !== undefined),
  ) as FieldErrors<F>;
}
