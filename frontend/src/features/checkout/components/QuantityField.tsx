import { type ReactNode, type Ref, useId } from 'react';

import { ErrorText } from '../../../shared/components/ErrorText';
import { MinusIcon, PlusIcon } from '../../../shared/components/icons';

interface QuantityFieldProps {
  productName: string;
  /** As typed. */
  value: string;
  max: number;
  onChange: (value: string) => void;
  error: string | undefined;
  /** The quantity belongs to a request that is running or whose outcome is unknown. */
  isLocked: boolean;
  inputRef: Ref<HTMLInputElement>;
}

/** The quantity as typed text; undefined when it is not a whole number from 1 to max. */
export function parseQuantity(value: string, max: number): number | undefined {
  const quantity = /^\s*\d{1,3}\s*$/.test(value) ? Number(value) : 0;
  return quantity >= 1 && quantity <= max ? quantity : undefined;
}

export function QuantityField(props: QuantityFieldProps) {
  const { productName, value, max, onChange, error, isLocked, inputRef } = props;
  const id = useId();
  const quantity = /^\s*\d{1,3}\s*$/.test(value) ? Number(value) : 1;
  const step = (change: 1 | -1) => () =>
    onChange(String(Math.min(max, Math.max(1, quantity + change))));

  return (
    <div>
      <div className="flex items-center justify-between gap-element">
        <label htmlFor={id} className="text-body">
          <span className="sr-only">{productName}:</span> Adet
        </label>
        <div
          className={`flex rounded-control border border-line-strong has-aria-invalid:border-content has-aria-invalid:ring-1 has-aria-invalid:ring-content ${isLocked ? 'bg-canvas' : 'bg-surface'}`}
        >
          <StepButton
            label={`${productName}: adedi azalt`}
            isDisabled={isLocked || quantity <= 1}
            onClick={step(-1)}
          >
            <MinusIcon className="size-4.5" />
          </StepButton>
          <input
            ref={inputRef}
            id={id}
            inputMode="numeric"
            autoComplete="off"
            readOnly={isLocked}
            aria-invalid={error !== undefined}
            aria-describedby={error !== undefined ? `${id}-error` : undefined}
            value={value}
            onChange={({ target }) => onChange(target.value)}
            className="min-h-11 w-11 rounded-8 bg-transparent focus-visible:-outline-offset-2 text-center font-semibold tabular-nums"
          />
          <StepButton
            label={`${productName}: adedi artır`}
            isDisabled={isLocked || quantity >= max}
            onClick={step(1)}
          >
            <PlusIcon className="size-4.5" />
          </StepButton>
        </div>
      </div>
      {error !== undefined && (
        <p id={`${id}-error`} className="mt-2 text-body leading-normal">
          <ErrorText>{error}</ErrorText>
        </p>
      )}
    </div>
  );
}

/** In the place of the field when there is nothing to choose. */
export function SingleQuantity({ value }: { value: string }) {
  return (
    <dl className="flex min-h-11.5 items-center justify-between text-body">
      <dt>Adet</dt>
      <dd className="w-33.5 text-center text-body-lg font-semibold">{value}</dd>
    </dl>
  );
}

interface StepButtonProps {
  label: string;
  isDisabled: boolean;
  onClick: () => void;
  children: ReactNode;
}

/** aria-disabled instead of disabled: at the limit the button must not lose the focus. */
function StepButton({ label, isDisabled, onClick, children }: StepButtonProps) {
  return (
    <button
      type="button"
      aria-label={label}
      aria-disabled={isDisabled}
      onClick={isDisabled ? undefined : onClick}
      className="grid size-11 cursor-pointer place-items-center rounded-control text-accent focus-visible:-outline-offset-2 transition-colors hover:bg-canvas aria-disabled:cursor-default aria-disabled:bg-transparent aria-disabled:text-line-strong motion-reduce:transition-none"
    >
      {children}
    </button>
  );
}
