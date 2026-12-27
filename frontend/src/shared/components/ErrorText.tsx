import { AlertIcon } from './icons';

/**
 * An error in one line. The icon marks it, because the storefront has no colour for errors; the
 * admin area has one. A longer message has its cause in bold and the advice after it in regular type.
 */
export function ErrorText({ children, advice }: { children: string; advice?: string | undefined }) {
  return (
    <span className="flex items-start gap-1.5 font-semibold in-data-[area=admin]:text-danger">
      {/* As high as the first line, whatever its line height. */}
      <span className="flex h-lh items-center">
        <AlertIcon className="size-4" />
      </span>
      {advice === undefined ? (
        children
      ) : (
        <span>
          {children} <span className="font-normal">{advice}</span>
        </span>
      )}
    </span>
  );
}

/** A message whose first sentence says what happened, and the rest what it means and what to do. */
export function ErrorMessage({ children }: { children: string }) {
  const [, cause = children, advice] = /^(.*?[.!?])(?:\s+(.*))?$/s.exec(children) ?? [];
  return <ErrorText advice={advice}>{cause}</ErrorText>;
}
