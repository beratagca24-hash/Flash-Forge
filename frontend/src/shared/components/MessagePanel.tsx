import type { ReactNode } from 'react';

import { BoxIcon } from './icons';

interface MessagePanelProps {
  title: string;
  /** 1 when the message is the whole page, 2 below the heading of a page. */
  headingLevel: 1 | 2;
  icon?: ReactNode;
  /** One or more paragraphs. */
  children: ReactNode;
  actions?: ReactNode;
  role?: 'alert';
}

/** What is shown instead of content: nothing found, no permission or an error. */
export function MessagePanel({
  title,
  headingLevel,
  icon = <BoxIcon className="size-6" />,
  children,
  actions,
  role,
}: MessagePanelProps) {
  const Heading = `h${headingLevel}` as const;
  return (
    <section
      role={role}
      className="flex flex-col items-center rounded-panel bg-surface px-6 py-10 text-center shadow-card md:py-14"
    >
      <span className="grid size-14 place-items-center rounded-pill bg-canvas text-content-muted">
        {icon}
      </span>
      <Heading
        className={`mt-5 font-semibold tracking-tight wrap-anywhere ${headingLevel === 1 ? 'text-title' : 'text-heading'}`}
      >
        {title}
      </Heading>
      <div className="mt-2 max-w-prose leading-normal text-balance text-content-muted">{children}</div>
      {actions !== undefined && (
        <div className="mt-6 flex flex-wrap justify-center gap-element">{actions}</div>
      )}
    </section>
  );
}
