import type { ReactNode } from 'react';

const TONES = {
  accent: 'bg-accent-soft text-accent',
  /** On a product tile, where the soft one would disappear. */
  solid: 'bg-accent text-on-accent',
  neutral: 'bg-canvas text-content-muted',
  inverse: 'bg-on-inverse/10 text-on-inverse-accent',
};

export function Badge({ tone, children }: { tone: keyof typeof TONES; children: ReactNode }) {
  return (
    <span
      className={`inline-flex items-center gap-1 rounded-pill px-2.5 py-1 text-body-sm font-semibold whitespace-nowrap ${TONES[tone]}`}
    >
      {children}
    </span>
  );
}
