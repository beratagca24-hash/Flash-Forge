import { formatDateTime, formatShortDateTime } from '../lib/dateTime';

interface DateTimeProps {
  instant: string;
  /** For tables. In a narrow column the time goes below the date. */
  isShort?: boolean;
}

/** An instant of the API in the time zone of the user. */
export function DateTime({ instant, isShort = false }: DateTimeProps) {
  return (
    <time dateTime={instant} className="tabular-nums">
      {isShort ? <ShortDateTime instant={instant} /> : formatDateTime(instant)}
    </time>
  );
}

function ShortDateTime({ instant }: { instant: string }) {
  const { date, time } = formatShortDateTime(instant);
  return (
    <>
      <span className="whitespace-nowrap">{date}</span>{' '}
      <span className="whitespace-nowrap">{time}</span>
    </>
  );
}
