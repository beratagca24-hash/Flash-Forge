/** Whether a value from the address bar can be the ID of a record at all. */
export function isUuid(value: string | undefined): value is string {
  return /^[\da-f]{8}(?:-[\da-f]{4}){3}-[\da-f]{12}$/i.test(value ?? '');
}
