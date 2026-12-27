import { formatDateTime } from '../lib/dateTime';

/** An instant of the API in the time zone of the user. */
export function DateTime({ instant }: { instant: string }) {
  return (
    <time dateTime={instant} className="tabular-nums">
      {formatDateTime(instant)}
    </time>
  );
}
