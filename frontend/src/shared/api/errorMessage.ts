import { ApiError, InvalidResponseError, NetworkError, RequestTimeoutError } from './errors';

/** A message for the user. Server texts are not shown; the support code leads to the server log. */
export function describeError(error: unknown): string {
  if (error instanceof ApiError && error.code === 'SERVICE_BUSY') {
    return 'Sistem şu anda yoğun. Lütfen biraz sonra yeniden deneyin.';
  }
  if (error instanceof NetworkError) {
    return 'Sunucuya ulaşılamadı. İnternet bağlantınızı kontrol edip yeniden deneyin.';
  }
  if (error instanceof RequestTimeoutError) {
    return 'Sunucu zamanında yanıt vermedi. Lütfen yeniden deneyin.';
  }
  const message = 'Beklenmeyen bir sorun oluştu. Lütfen daha sonra yeniden deneyin.';
  const correlationId =
    error instanceof ApiError || error instanceof InvalidResponseError
      ? error.correlationId
      : undefined;
  return correlationId ? `${message} Destek kodu: ${correlationId}` : message;
}
