import {
  ApiError,
  InvalidResponseError,
  isOutcomeUnknown,
  type KnownApiErrorCode,
  NetworkError,
  RequestTimeoutError,
} from './errors';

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

/** While a request is repeated automatically. */
export function describeRetry(reason: unknown): string {
  return isBusy(reason)
    ? 'Sistem şu anda yoğun, yeniden deneniyor…'
    : 'Yanıt alınamadı, yeniden deneniyor…';
}

export interface WriteErrorTexts {
  /** For the refusals this write can get, by the code of the error catalogue. */
  codes?: Partial<Record<KnownApiErrorCode, string>>;
  /** Follows the cause when nobody knows whether the write was applied: what that means here. */
  unknownOutcome: string;
}

const REFUSED: Partial<Record<string, string>> = {
  ACCESS_DENIED: 'Hesabınızın bu işlem için yetkisi yok.',
  CSRF_TOKEN_INVALID: 'Güvenlik doğrulaması yapılamadı. Sayfayı yenileyip yeniden deneyin.',
  VALIDATION_FAILED: 'Girilen bilgiler kabul edilmedi. Alanları kontrol edin.',
};

/** What a failed write means for the user. Server texts are not shown. */
export function describeWriteError(error: unknown, texts: WriteErrorTexts): string {
  if (isOutcomeUnknown(error)) {
    return `${causeOf(error)} ${texts.unknownOutcome}`;
  }
  const code = error instanceof ApiError ? (error.code ?? '') : '';
  const known: Partial<Record<string, string>> = { ...REFUSED, ...texts.codes };
  return known[code] ?? summarizeError(error).message;
}

function causeOf(error: unknown): string {
  if (error instanceof NetworkError) {
    return 'Sunucuya ulaşılamadı.';
  }
  if (error instanceof RequestTimeoutError) {
    return 'Sunucu zamanında yanıt vermedi.';
  }
  return isBusy(error) ? 'Sistem şu anda yoğun.' : 'Beklenmeyen bir sorun oluştu.';
}

function isBusy(error: unknown): boolean {
  return error instanceof ApiError && error.code === 'SERVICE_BUSY';
}
