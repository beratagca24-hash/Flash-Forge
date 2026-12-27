import { type ComponentProps, type ReactNode, useId } from 'react';

import { ErrorText } from './ErrorText';
import { ChevronDownIcon, SearchIcon } from './icons';

const CONTROL =
  'block min-h-field w-full rounded-control border border-line-strong bg-surface px-field-x text-content aria-invalid:border-content aria-invalid:ring-1 aria-invalid:ring-content in-data-[area=admin]:aria-invalid:border-danger in-data-[area=admin]:aria-invalid:ring-danger [&[readonly]]:bg-canvas';

interface FieldProps {
  label: string;
  /** Undefined: the value is fine. */
  error?: string | undefined;
  /** What the user has to know before typing. */
  hint?: ReactNode;
  isOptional?: boolean;
}

interface FrameProps extends FieldProps {
  id: string;
  className?: string | undefined;
  children: ReactNode;
}

/** Label above, then the control, its error and its hint. */
function FieldFrame({ id, label, error, hint, isOptional, className, children }: FrameProps) {
  return (
    <div className={className}>
      <label htmlFor={id} className="text-body">
        {label}
        {isOptional && <span className="text-content-muted"> (isteğe bağlı)</span>}
      </label>
      <div className="relative mt-1">{children}</div>
      {error !== undefined && (
        <p id={`${id}-error`} className="mt-1.5 text-body">
          <ErrorText>{error}</ErrorText>
        </p>
      )}
      {hint !== undefined && (
        <p id={`${id}-hint`} className="mt-1.5 text-body-sm leading-normal text-content-muted">
          {hint}
        </p>
      )}
    </div>
  );
}

/** Connects the control with its error and hint for screen readers. */
function description(id: string, { error, hint }: FieldProps) {
  const ids = [error !== undefined && `${id}-error`, hint !== undefined && `${id}-hint`];
  return {
    'aria-invalid': error !== undefined,
    'aria-describedby': ids.filter(Boolean).join(' ') || undefined,
  };
}

export function TextField({
  label,
  error,
  hint,
  isOptional,
  className,
  ...props
}: Omit<ComponentProps<'input'>, 'id'> & FieldProps) {
  const id = useId();
  const frame = { label, error, hint, isOptional };
  return (
    <FieldFrame id={id} className={className} {...frame}>
      <input id={id} className={CONTROL} {...description(id, frame)} {...props} />
    </FieldFrame>
  );
}

export function TextAreaField({
  label,
  error,
  hint,
  isOptional,
  className,
  ...props
}: Omit<ComponentProps<'textarea'>, 'id'> & FieldProps) {
  const id = useId();
  const frame = { label, error, hint, isOptional };
  return (
    <FieldFrame id={id} className={className} {...frame}>
      <textarea
        id={id}
        rows={3}
        className={`${CONTROL} py-2.5 leading-normal`}
        {...description(id, frame)}
        {...props}
      />
    </FieldFrame>
  );
}

export function SelectField({
  label,
  error,
  hint,
  isOptional,
  className,
  ...props
}: Omit<ComponentProps<'select'>, 'id'> & FieldProps) {
  const id = useId();
  const frame = { label, error, hint, isOptional };
  return (
    <FieldFrame id={id} className={className} {...frame}>
      <select
        id={id}
        className={`${CONTROL} cursor-pointer appearance-none pr-11`}
        {...description(id, frame)}
        {...props}
      />
      <ChevronDownIcon className="pointer-events-none absolute inset-y-0 right-4 my-auto size-5" />
    </FieldFrame>
  );
}

/** A choice with its text beside the box; the whole line can be clicked. */
export function ChoiceField({
  type,
  children,
  className = '',
  ...props
}: Omit<ComponentProps<'input'>, 'id' | 'type'> & { type: 'checkbox' | 'radio' }) {
  return (
    <label
      className={`inline-flex min-h-11 cursor-pointer items-center gap-2.5 text-body has-disabled:cursor-default has-disabled:text-content-muted ${className}`}
    >
      <input type={type} className="size-4.5 shrink-0 cursor-pointer accent-accent disabled:cursor-default" {...props} />
      {children}
    </label>
  );
}

/** A text field with its own submit button; belongs into a form with role="search". */
export function SearchField({
  label,
  buttonLabel,
  className,
  ...props
}: Omit<ComponentProps<'input'>, 'id' | 'type'> &
  Pick<FieldProps, 'label'> & { buttonLabel: string }) {
  const id = useId();
  return (
    <FieldFrame id={id} label={label} className={className}>
      {/* The browser's own clear button is hidden: it looks different in every browser. */}
      <input
        id={id}
        type="search"
        className={`${CONTROL} appearance-none pr-14 placeholder:text-content-muted [&::-webkit-search-cancel-button]:hidden`}
        {...props}
      />
      <button
        type="submit"
        aria-label={buttonLabel}
        className="absolute top-0.5 right-0.5 grid size-11 cursor-pointer place-items-center rounded-pill bg-accent text-on-accent shadow-accent transition-colors hover:bg-accent-hover motion-reduce:transition-none"
      >
        <SearchIcon />
      </button>
    </FieldFrame>
  );
}
