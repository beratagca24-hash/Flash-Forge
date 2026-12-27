import { describe, expect, it } from 'vitest';

import { describeWriteError } from './errorMessage';
import { ApiError, InvalidResponseError, NetworkError, RequestTimeoutError } from './errors';

const TEXTS = {
  codes: { PRODUCT_NOT_FOUND: 'Ürün yok.' },
  unknownOutcome: 'Uygulanıp uygulanmadığı bilinmiyor.',
} as const;

describe('describeWriteError', () => {
  it.each([
    ['the text for the code', 404, 'PRODUCT_NOT_FOUND', 'Ürün yok.'],
    ['a common text', 403, 'ACCESS_DENIED', 'Hesabınızın bu işlem için yetkisi yok.'],
  ])('uses %s', (_what, status, code, expected) => {
    expect(describeWriteError(new ApiError({ status, code }), TEXTS)).toBe(expected);
  });

  it('never shows the text of the server', () => {
    const error = new ApiError({ status: 409, code: 'NEW_CODE', detail: 'row 5 is locked' });

    expect(describeWriteError(error, TEXTS)).toMatch(/^Beklenmeyen bir sorun oluştu/);
  });

  it.each([
    ['no answer', new NetworkError('lost'), 'Sunucuya ulaşılamadı.'],
    ['a late answer', new RequestTimeoutError('late'), 'Sunucu zamanında yanıt vermedi.'],
    // The connection to the database can be lost during the commit.
    [
      'a busy server',
      new ApiError({ status: 503, code: 'SERVICE_BUSY' }),
      'Sistem şu anda yoğun.',
    ],
    [
      'a server error',
      new ApiError({ status: 500, code: 'INTERNAL_ERROR' }),
      'Beklenmeyen bir sorun oluştu.',
    ],
    [
      'an unreadable success',
      new InvalidResponseError(201, undefined),
      'Beklenmeyen bir sorun oluştu.',
    ],
  ])('says that the outcome is unknown after %s', (_what, error, cause) => {
    expect(describeWriteError(error, TEXTS)).toBe(`${cause} ${TEXTS.unknownOutcome}`);
  });
});
