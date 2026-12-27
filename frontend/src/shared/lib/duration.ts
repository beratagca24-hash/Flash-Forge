export interface DurationPart {
  value: number;
  unit: 'gün' | 'saat' | 'dakika' | 'saniye';
}

/**
 * Splits a remaining time into days, hours, minutes and seconds; days are left out when there are
 * none. A started second counts as a whole one, so zero is shown only when nothing remains.
 */
export function splitDuration(milliseconds: number): DurationPart[] {
  const total = Math.max(0, Math.ceil(milliseconds / 1000));
  const days = Math.floor(total / 86_400);
  const parts: DurationPart[] = [
    { value: Math.floor(total / 3_600) % 24, unit: 'saat' },
    { value: Math.floor(total / 60) % 60, unit: 'dakika' },
    { value: total % 60, unit: 'saniye' },
  ];
  return days > 0 ? [{ value: days, unit: 'gün' }, ...parts] : parts;
}
