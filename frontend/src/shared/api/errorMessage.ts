import { ApiError, InvalidResponseError, NetworkError, RequestTimeoutError } from './errors';

const UNEXPECTED =
  'Beklenmeyen bir sorun oluştu. Lütfen yeniden deneyin veya birkaç dakika bekleyin.';

export interface ErrorSummary {
  /** What happened and what the user can do. Server texts are not shown. */
  message: string;
  /** The code of the API's error catalogue, or the HTTP status when there is no problem document. */
  code: string | undefined;
  /** Leads to the server log. */
  correlationId: string | undefined;
}

export function summarizeError(error: unknown): ErrorSummary {
  if (error instanceof ApiError) {
    return {
      message:
        error.code === 'SERVICE_BUSY'
          ? 'Sistem şu anda yoğun. Birkaç saniye bekleyip yeniden deneyin.'
          : UNEXPECTED,
      code: error.code ?? `HTTP ${error.status}`,
      correlationId: error.correlationId,
    };
  }
  return {
    message: messageWithoutAnswer(error),
    code: undefined,
    correlationId: error instanceof InvalidResponseError ? error.correlationId : undefined,
  };
}

/** The summary as one text. The support code is left out where the message explains the cause. */
export function describeError(error: unknown): string {
  const { message, correlationId } = summarizeError(error);
  return message === UNEXPECTED && correlationId
    ? `${message} Destek kodu: ${correlationId}`
    : message;
}

function messageWithoutAnswer(error: unknown): string {
  if (error instanceof NetworkError) {
    return 'Sunucuya ulaşılamadı. İnternet bağlantınızı kontrol edip yeniden deneyin.';
  }
  if (error instanceof RequestTimeoutError) {
    return 'Sunucu zamanında yanıt vermedi. Lütfen yeniden deneyin.';
  }
  return UNEXPECTED;
}
