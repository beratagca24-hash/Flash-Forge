import { AlertIcon } from './icons';

/** An error in one line. The icon marks it, because the storefront has no colour for errors. */
export function ErrorText({ children }: { children: string }) {
  return (
    <span className="flex items-start gap-1.5 font-semibold">
      <AlertIcon className="mt-px size-4" />
      {children}
    </span>
  );
}
