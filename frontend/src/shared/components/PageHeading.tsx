import type { ReactNode, Ref } from 'react';

interface PageHeadingProps {
  children: string;
  /** One or two sentences below the heading. */
  intro?: ReactNode;
  ref?: Ref<HTMLHeadingElement>;
}

/** The h1 of a page. It can take the focus, for example after the user went to another page. */
export function PageHeading({ children, intro, ref }: PageHeadingProps) {
  return (
    <div className="mb-8">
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
  );
}
