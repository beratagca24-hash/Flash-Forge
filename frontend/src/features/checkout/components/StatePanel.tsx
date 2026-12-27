import { type ReactNode, useEffect, useRef, useState } from 'react';

interface StatePanelProps {
  /** Dark while a time is running, as for campaigns (DesignBrief.md §3). */
  isInverse?: boolean;
  /** On the light panel; the dark one has the countdown instead. */
  icon?: ReactNode;
  /** Only a success is violet; waiting, expired and failed are neutral. */
  isSuccess?: boolean;
  title: string;
  children: ReactNode;
  /** Right of the text from md on, below it on a phone. */
  aside?: ReactNode;
  /** Changes when a control of the page may have disappeared. */
  state: string;
}

/** The top of the reservation and order pages: what state it is in and what comes next. */
export function StatePanel(props: StatePanelProps) {
  const { isInverse = false, icon, isSuccess = false, title, children, aside, state } = props;
  const headingRef = useRef<HTMLHeadingElement>(null);
  useEffect(() => {
    if (document.activeElement === document.body) {
      headingRef.current?.focus({ preventScroll: true });
    }
  }, [state]);

  return (
    <header
      className={`grid grid-cols-1 gap-6 rounded-panel p-5 shadow-card sm:p-8 md:grid-cols-[1fr_auto] md:items-center md:gap-8 lg:p-10 ${isInverse ? 'bg-inverse text-on-inverse' : 'bg-surface'}`}
    >
      <div className="flex flex-col gap-4 sm:flex-row sm:gap-5">
        {icon !== undefined && (
          <span
            className={`grid size-12 shrink-0 place-items-center rounded-pill ${isSuccess ? 'bg-accent-soft text-accent' : 'bg-canvas text-content-muted'}`}
          >
            {icon}
          </span>
        )}
        <div className="min-w-0">
          <h1
            ref={headingRef}
            tabIndex={-1}
            className="text-title font-semibold tracking-tight text-balance wrap-anywhere outline-none"
          >
            {title}
          </h1>
          <div
            className={`mt-2 max-w-prose leading-normal ${isInverse ? 'text-on-inverse-accent' : 'text-content-muted'}`}
          >
            {children}
          </div>
        </div>
      </div>
      {aside}
    </header>
  );
}

/** Tells screen readers about a change on the open page; the first state is simply read. */
export function Announcement({ children }: { children: string }) {
  const [first] = useState(children);
  return (
    <p role="status" className="sr-only">
      {children === first ? '' : children}
    </p>
  );
}
