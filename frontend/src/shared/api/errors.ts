/** Error catalogue of documents/ApiSpecification.md §7. */
export type KnownApiErrorCode =
  | 'VALIDATION_FAILED'
  | 'IDEMPOTENCY_KEY_MISSING'
  | 'IDEMPOTENCY_KEY_INVALID'
  | 'AUTHENTICATION_REQUIRED'
  | 'INVALID_CREDENTIALS'
  | 'ACCESS_DENIED'
  | 'CSRF_TOKEN_INVALID'
  | 'RESOURCE_NOT_FOUND'
  | 'PRODUCT_NOT_FOUND'
  | 'CAMPAIGN_NOT_FOUND'
  | 'RESERVATION_NOT_FOUND'
  | 'ORDER_NOT_FOUND'
  | 'PAYMENT_NOT_FOUND'
  | 'EVENT_NOT_FOUND'
  | 'METHOD_NOT_ALLOWED'
  | 'NOT_ACCEPTABLE'
  | 'PRODUCT_SKU_ALREADY_EXISTS'
  | 'INSUFFICIENT_STOCK'
  | 'CUSTOMER_LIMIT_EXCEEDED'
  | 'CAMPAIGN_NOT_ACTIVE'
  | 'PRODUCT_NOT_IN_CAMPAIGN'
  | 'RESERVATION_EXPIRED'
  | 'RESERVATION_NOT_ACTIVE'
  | 'IDEMPOTENCY_KEY_REUSED'
  | 'INVENTORY_ADJUSTMENT_CONFLICT'
  | 'CAMPAIGN_INVALID_TRANSITION'
  | 'PAYMENT_NOT_RECONCILABLE'
  | 'RECONCILIATION_IN_PROGRESS'
  | 'EVENT_NOT_REPLAYABLE'
  | 'UNSUPPORTED_MEDIA_TYPE'
  | 'SERVICE_BUSY'
  | 'INTERNAL_ERROR';

/** Known codes with editor support; a code added by a newer backend is still accepted. */
export type ApiErrorCode = KnownApiErrorCode | (string & {});

interface ApiErrorDetails {
  status: number;
  code?: ApiErrorCode | undefined;
  title?: string | undefined;
  detail?: string | undefined;
  correlationId?: string | undefined;
  retryAfterSeconds?: number | undefined;
}

/** The server answered with an error status. */
export class ApiError extends Error {
  override readonly name = 'ApiError';
  readonly status: number;
  /** Undefined when the body was not a valid problem document, e.g. a proxy's HTML error page. */
  readonly code: ApiErrorCode | undefined;
  readonly title: string | undefined;
  readonly detail: string | undefined;
  readonly correlationId: string | undefined;
  readonly retryAfterSeconds: number | undefined;

  constructor(details: ApiErrorDetails) {
    super(`API request failed: ${details.status} ${details.code ?? '(no problem document)'}`);
    this.status = details.status;
    this.code = details.code;
    this.title = details.title;
    this.detail = details.detail;
    this.correlationId = details.correlationId;
    this.retryAfterSeconds = details.retryAfterSeconds;
  }
}

/** The server reported success, but the body is not the JSON the contract promises. */
export class InvalidResponseError extends Error {
  override readonly name = 'InvalidResponseError';
  readonly status: number;
  readonly correlationId: string | undefined;

  constructor(status: number, correlationId: string | undefined, options?: ErrorOptions) {
    super(`API response is not valid JSON (status ${status})`, options);
    this.status = status;
    this.correlationId = correlationId;
  }
}

/** No complete response arrived. The server may still have processed the request. */
export class NetworkError extends Error {
  override readonly name = 'NetworkError';
}

/** The client stopped waiting. The server may still process the request. */
export class RequestTimeoutError extends Error {
  override readonly name = 'RequestTimeoutError';
}

/** The caller cancelled the request; this is not a failure to show to the user. */
export class RequestAbortedError extends Error {
  override readonly name = 'RequestAbortedError';
}

export function hasErrorCode(error: unknown, code: KnownApiErrorCode): boolean {
  return error instanceof ApiError && error.code === code;
}

/**
 * Whether a failed write may have been processed all the same: there was no answer, no readable one,
 * or a server error. SERVICE_BUSY belongs here, because the connection can be lost during the commit
 * (ApiSpecification.md §7). Only an answer below 500 says that nothing happened.
 */
export function isOutcomeUnknown(error: unknown): boolean {
  return !(error instanceof ApiError && error.status < 500);
}
