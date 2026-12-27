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
