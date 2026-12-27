import type { ComponentType } from 'react';

import {
  AlertIcon,
  BanIcon,
  BoxIcon,
  CheckIcon,
  ClockIcon,
  CrossIcon,
  PencilIcon,
  RefreshIcon,
} from '../../../shared/components/icons';
import type { StatusLook, StatusSign, Tone } from '../api/statuses';

const TONES: Record<Tone, string> = {
  success: 'border-success text-success',
  warning: 'border-warning text-warning',
  danger: 'border-danger text-danger',
  info: 'border-info text-info',
  neutral: 'border-line-strong text-content-muted',
};

const SIGNS: Record<StatusSign, ComponentType<{ className?: string }>> = {
  check: CheckIcon,
  clock: ClockIcon,
  cross: CrossIcon,
  alert: AlertIcon,
  ban: BanIcon,
  pencil: PencilIcon,
  refresh: RefreshIcon,
  box: BoxIcon,
};

/** The state of a record: text, sign and colour together. */
export function StatusBadge({ look: { label, tone, sign } }: { look: StatusLook }) {
  const Sign = SIGNS[sign];
  return (
    <span
      className={`inline-flex items-center gap-1 rounded-pill border bg-surface px-2 py-0.5 text-body-sm font-semibold whitespace-nowrap ${TONES[tone]}`}
    >
      <Sign className="size-3.5" />
      {label}
    </span>
  );
}
