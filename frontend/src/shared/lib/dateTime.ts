/** For example "27 Aralık 2026 19:43", in the time zone of the user. */
export function formatDateTime(instant: string): string {
  return new Intl.DateTimeFormat('tr-TR', {
    day: 'numeric',
    month: 'long',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  }).format(new Date(instant));
}

/** For example "27 Ara 2026" and "19:43", for tables. */
export function formatShortDateTime(instant: string): { date: string; time: string } {
  const value = new Date(instant);
  return {
    date: new Intl.DateTimeFormat('tr-TR', { dateStyle: 'medium' }).format(value),
    time: new Intl.DateTimeFormat('tr-TR', { timeStyle: 'short' }).format(value),
  };
}

/** The value of a datetime-local field for an instant, in the time zone of the user. */
export function toLocalInput(instant: string): string {
  const value = new Date(instant);
  const pad = (part: number, length = 2) => String(part).padStart(length, '0');
  const date = [pad(value.getFullYear(), 4), pad(value.getMonth() + 1), pad(value.getDate())];
  return `${date.join('-')}T${pad(value.getHours())}:${pad(value.getMinutes())}`;
}

/** The instant of a datetime-local value as the API reads it; undefined when it is not a time. */
export function fromLocalInput(value: string): string | undefined {
  return /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}/.test(value) ? toInstant(value) : undefined;
}

/** A time in one normal form, "2026-12-27T16:43:00.000Z"; undefined when it is not a time. */
export function toInstant(value: string): string | undefined {
  const time = new Date(value);
  return Number.isNaN(time.getTime()) ? undefined : time.toISOString();
}

/** For example "Europe/Istanbul". */
export function userTimeZone(): string {
  return new Intl.DateTimeFormat().resolvedOptions().timeZone;
}
