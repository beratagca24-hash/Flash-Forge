import type { ReactNode, Ref } from 'react';

interface PageHeadingProps {
  children: string;
  /** One or two sentences below the heading. */
  intro?: ReactNode;
  /** The one main action of the page: right of the heading, on a phone below it. */
  action?: ReactNode;
  ref?: Ref<HTMLHeadingElement>;
}

/** The h1 of a page. It can take the focus, for example after the user went to another page. */
export function PageHeading({ children, intro, action, ref }: PageHeadingProps) {
  return (
    <div className="mb-8 flex flex-col items-start gap-x-6 gap-y-4 md:flex-row">
      <div className="min-w-0 md:flex-1">
        <h1
          ref={ref}
          tabIndex={-1}
          className="text-title font-semibold tracking-tight wrap-anywhere outline-none"
        >
          {children}
        </h1>
        {intro !== undefined && (
          <p className="mt-2 max-w-prose leading-normal text-content-muted">{intro}</p>
        )}
      </div>
      {action !== undefined && <div className="shrink-0">{action}</div>}
    </div>
  );
}
