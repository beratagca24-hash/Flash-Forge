import { type ReactNode, useEffect, useRef } from 'react';

import { CheckIcon } from '../../../shared/components/icons';
import { MessagePanel } from '../../../shared/components/MessagePanel';

interface CreatedPanelProps {
  title: string;
  children: ReactNode;
  /** What usually comes next. */
  actions: ReactNode;
}

/** Takes the place of a form whose record was created, and the focus with it. */
export function CreatedPanel({ title, children, actions }: CreatedPanelProps) {
  const panelRef = useRef<HTMLDivElement>(null);
  useEffect(() => panelRef.current?.focus(), []);
  return (
    <div ref={panelRef} role="group" aria-label={title} tabIndex={-1} className="outline-none">
      <MessagePanel
        title={title}
        headingLevel={1}
        icon={<CheckIcon className="size-6 text-success" />}
        actions={actions}
      >
        {children}
      </MessagePanel>
    </div>
  );
}
