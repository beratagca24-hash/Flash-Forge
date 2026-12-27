import { type ReactNode, useId, useLayoutEffect, useRef } from 'react';

interface DialogProps {
  title: string;
  /** While a request is running the dialog stays: its result has to be seen. */
  isBusy: boolean;
  onClose: () => void;
  /** The ID of the text that explains what is asked, read out together with the title. */
  describedBy?: string | undefined;
  children: ReactNode;
}

/**
 * A modal dialog, open as long as it is rendered. The browser keeps the focus inside, puts it on
 * the first control, and gives it back to the element that had it before. When that one is gone,
 * because the action changed its record, the content of the page gets it.
 */
export function Dialog({ title, isBusy, onClose, describedBy, children }: DialogProps) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const titleId = useId();

  // A layout effect: its cleanup runs while the element is still in the page, as close() needs.
  useLayoutEffect(() => {
    const dialog = dialogRef.current;
    const opener = document.activeElement;
    dialog?.showModal();
    return () => {
      dialog?.close();
      if (opener?.isConnected === false) {
        document.querySelector('main')?.focus({ preventScroll: true });
      }
    };
  }, []);

  return (
    <dialog
      ref={dialogRef}
      aria-labelledby={titleId}
      aria-describedby={describedBy}
      onCancel={(event) => {
        event.preventDefault();
        if (!isBusy) {
          onClose();
        }
      }}
      // Browsers close a dialog at the second Escape in a row without asking.
      onClose={() => {
        if (dialogRef.current?.open !== false) {
          return;
        }
        if (isBusy) {
          dialogRef.current.showModal();
        } else {
          onClose();
        }
      }}
      className="m-auto max-h-[calc(100dvh-2rem)] w-[calc(100%-2rem)] max-w-120 scroll-pb-36 overflow-y-auto rounded-panel bg-surface px-5 pt-5 text-content shadow-floating backdrop:bg-inverse/50 md:px-6 md:pt-6"
    >
      <h2 id={titleId} className="text-title font-semibold tracking-tight wrap-anywhere">
        {title}
      </h2>
      {children}
    </dialog>
  );
}

/**
 * The end of every dialog: the way back first, then the action. They stay in view while the rest
 * scrolls, so this must be a direct child of what scrolls or of a form that fills it.
 */
export function DialogActions({ children }: { children: ReactNode }) {
  return (
    <div className="sticky bottom-0 -mx-5 mt-5 flex flex-col gap-element border-t border-line bg-surface px-5 py-4 sm:flex-row sm:justify-end md:-mx-6 md:px-6">
      {children}
    </div>
  );
}
