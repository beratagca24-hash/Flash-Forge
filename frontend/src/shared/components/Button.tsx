import type { ComponentProps } from 'react';
import { Link } from 'react-router';

interface ButtonStyle {
  /** At most one primary per region; inverse is for the dark campaign panel; danger: Admin only. */
  variant?: 'primary' | 'secondary' | 'inverse' | 'danger';
  /** sm is below the 44px touch target and only for dense rows next to other controls. */
  size?: 'md' | 'sm';
}

const VARIANTS = {
  primary: 'bg-accent text-on-accent hover:bg-accent-hover active:bg-accent-hover',
  secondary: 'border border-line-strong bg-surface text-content hover:bg-canvas active:bg-canvas aria-disabled:bg-canvas aria-disabled:text-content-muted',
  /** For what cannot be undone. The darker hover is a layer, so that it needs no colour of its own. */
  danger: 'bg-danger text-on-accent hover:brightness-90 active:brightness-90',
  inverse: 'bg-on-inverse text-inverse hover:bg-accent-soft focus-visible:outline-on-inverse',
};
const SIZES = {
  md: 'min-h-11 px-5 py-2',
  sm: 'min-h-9 px-4 py-1.5 text-body',
};

function buttonClass({ variant = 'primary', size = 'md' }: ButtonStyle, className = ''): string {
  return `inline-flex cursor-pointer items-center justify-center gap-2 rounded-control text-center font-semibold transition-colors motion-reduce:transition-none aria-disabled:cursor-progress ${VARIANTS[variant]} ${SIZES[size]} ${className}`;
}

export function Button({
  variant,
  size,
  className,
  type = 'button',
  ...props
}: ComponentProps<'button'> & ButtonStyle) {
  return <button type={type} className={buttonClass({ variant, size }, className)} {...props} />;
}

/** Looks like a button but navigates. */
export function ButtonLink({
  variant,
  size,
  className,
  ...props
}: Omit<ComponentProps<typeof Link>, 'className'> & ButtonStyle & { className?: string }) {
  return <Link className={buttonClass({ variant, size }, className)} {...props} />;
}

/** A link that stands alone. Its height is a touch target, although it looks like a line of text. */
export function TextLink({
  className = '',
  ...props
}: Omit<ComponentProps<typeof Link>, 'className'> & { className?: string }) {
  return (
    <Link
      className={`inline-flex min-h-11 items-center rounded-4 text-accent underline underline-offset-4 hover:text-accent-hover ${className}`}
      {...props}
    />
  );
}
