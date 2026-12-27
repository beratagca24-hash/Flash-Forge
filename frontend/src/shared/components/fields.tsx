import { type ComponentProps, useId } from 'react';

import { ErrorText } from './ErrorText';
import { ChevronDownIcon, SearchIcon } from './icons';

const CONTROL =
  'block min-h-12 w-full rounded-control border border-line-strong bg-surface px-5 text-content aria-invalid:border-content aria-invalid:ring-1 aria-invalid:ring-content';

interface Labelled {
  label: string;
}

interface TextFieldProps extends Omit<ComponentProps<'input'>, 'id'>, Labelled {
  name: string;
  error: string | undefined;
}

export function TextField({ label, name, error, ...props }: TextFieldProps) {
  const errorId = `${name}-error`;
  return (
    <div>
      <label htmlFor={name} className="text-body">
        {label}
      </label>
      <input
        id={name}
        name={name}
        aria-invalid={error !== undefined}
        aria-describedby={error === undefined ? undefined : errorId}
        className={`${CONTROL} mt-1`}
        {...props}
      />
      {error !== undefined && (
        <p id={errorId} className="mt-1.5 text-body">
          <ErrorText>{error}</ErrorText>
        </p>
      )}
    </div>
  );
}

export function SelectField({
  label,
  className,
  ...props
}: Omit<ComponentProps<'select'>, 'id'> & Labelled) {
  const id = useId();
  return (
    <div className={className}>
      <label htmlFor={id} className="text-body">
        {label}
      </label>
      <div className="relative mt-1">
        <select id={id} className={`${CONTROL} cursor-pointer appearance-none pr-11`} {...props} />
        <ChevronDownIcon className="pointer-events-none absolute top-3.5 right-4 size-5" />
      </div>
    </div>
  );
}

/** A text field with its own submit button; belongs into a form with role="search". */
export function SearchField({
  label,
  buttonLabel,
  className,
  ...props
}: Omit<ComponentProps<'input'>, 'id' | 'type'> & Labelled & { buttonLabel: string }) {
  const id = useId();
  return (
    <div className={className}>
      <label htmlFor={id} className="text-body">
        {label}
      </label>
      <div className="relative mt-1">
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
      </div>
    </div>
  );
}
