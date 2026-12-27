import { useId } from 'react';

import { useRemainingTime } from '../hooks/useRemainingTime';
import { type DurationPart, splitDuration } from '../lib/duration';
import { ClockIcon } from './icons';

interface CountdownProps {
  /** What the time leads to, for example "Kampanyanın bitmesine". */
  label: string;
  until: string;
}

interface CountdownPanelProps extends CountdownProps {
  /** At zero, for example "Kampanya süresi doldu"; it must not claim a new status. */
  overLabel: string;
  /** For times below one hour: "00 saat" is left out. */
  isShort?: boolean;
}

/**
 * The time until an instant of the API. At zero it only says that the time is over and that the
 * status is being checked: what happens then is decided by the server, and the page asks for it
 * again (statusCheckDelay).
 *
 * role="timer" is not a live region, so a screen reader reads the time when the user goes there and
 * not every second.
 */
export function CountdownPanel({
  label,
  until,
  overLabel,
  isShort = false,
}: CountdownPanelProps) {
  const labelId = useId();
  const remaining = useRemainingTime(until);
  if (remaining === 0) {
    return (
      // As high as the countdown, so that nothing moves.
      <div className="flex min-h-28 items-center gap-3 rounded-17 bg-on-inverse/10 px-5 md:max-w-64">
        <ClockIcon className="size-5 text-on-inverse-accent" />
        <Checking label={overLabel} />
      </div>
    );
  }
  return (
    <div className="min-h-28">
      <p id={labelId} className="text-body text-on-inverse-accent">
        {label}
      </p>
      <div role="timer" aria-labelledby={labelId} className="mt-3 flex gap-2">
        {splitDuration(remaining)
          .filter(({ value, unit }) => !(isShort && unit === 'saat' && value === 0))
          .map((part) => (
            <Unit key={part.unit} {...part} />
          ))}
      </div>
    </div>
  );
}

function Unit({ value, unit }: DurationPart) {
  return (
    <span className="flex h-20 min-w-15 flex-1 flex-col items-center justify-center rounded-17 bg-on-inverse/10 px-2 md:w-16 md:flex-none lg:w-20">
      <span className="text-title leading-none font-semibold tabular-nums">
        {String(value).padStart(2, '0')}
      </span>{' '}
      <span className="mt-1.5 text-body-sm text-on-inverse-accent">{unit}</span>{' '}
    </span>
  );
}

/**
 * One line for cards, for example "2 gün 3 saat 14 dakika kaldı"; seconds are shown on the last day
 * only. The label is for screen readers.
 */
export function CountdownLine({ label, until }: CountdownProps) {
  const remaining = useRemainingTime(until);
  return (
    <div className="flex min-h-5 items-center gap-1.5 text-body text-accent">
      <ClockIcon className="size-4" />
      {remaining > 0 ? (
        <span role="timer">
          <span className="sr-only">{label} </span>
          <span className="font-semibold tabular-nums">
            {splitDuration(remaining)
              .slice(0, 3)
              .map(({ value, unit }) => `${value} ${unit}`)
              .join(' ')}
          </span>{' '}
          kaldı
        </span>
      ) : (
        <Checking label="Süre doldu" />
      )}
    </div>
  );
}

function Checking({ label }: { label: string }) {
  return <p role="status">{label}, durum güncelleniyor…</p>;
}
