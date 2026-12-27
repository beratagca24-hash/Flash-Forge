import type { UseQueryResult } from '@tanstack/react-query';
import { type ReactNode, useRef } from 'react';

import { summarizeError } from '../api/errorMessage';
import { ApiError } from '../api/errors';
import { Button } from './Button';
import { ErrorCodes, ErrorPanel } from './ErrorPanel';
import { AlertIcon, RefreshIcon } from './icons';

interface QueryViewProps<T> {
  query: UseQueryResult<T>;
  /** For example "Ürünler yükleniyor…". */
  loadingLabel: string;
  /** In the layout of the content, so that nothing moves when the content arrives. */
  skeleton: ReactNode;
  errorTitle: string;
  /** 1 when the content brings the heading of the page. */
  errorHeadingLevel: 1 | 2;
  /** A message of its own for an expected error, such as 404; null for any other. */
  renderExpectedError?: (error: Error) => ReactNode;
  children: (data: T) => ReactNode;
}

/**
 * Shows the state of a query in the same way on every screen (DesignSystem.md §4).
 *
 * The page leaves a gap of 32px (mb-8) above it: that is where notices appear.
 */
export function QueryView<T>({
  query,
  loadingLabel,
  skeleton,
  errorTitle,
  errorHeadingLevel,
  renderExpectedError,
  children,
}: QueryViewProps<T>) {
  const viewRef = useRef<HTMLDivElement>(null);
  const { data, error, failureReason, isError, isFetching, isPlaceholderData } = query;

  function retry() {
    // The button is about to disappear, and the focus would be lost with it.
    viewRef.current?.focus();
    void query.refetch();
  }

  function content(): ReactNode {
    const expectedError = isError ? renderExpectedError?.(error) : null;
    if (expectedError) {
      return expectedError;
    }
    if (data !== undefined) {
      return (
        <>
          {isError && <OutdatedNotice error={error} isRetrying={isFetching} onRetry={retry} />}
          {/* Not dimmed: the old content stays readable and usable until the new one arrives. */}
          <div aria-busy={isPlaceholderData}>{children(data)}</div>
        </>
      );
    }
    return isError ? (
      <ErrorPanel
        title={errorTitle}
        headingLevel={errorHeadingLevel}
        error={error}
        onRetry={retry}
      />
    ) : (
      skeleton
    );
  }

  return (
    <div ref={viewRef} tabIndex={-1} className="outline-none">
      {/* In the gap above the content, which the page leaves anyway. So a notice covers nothing and
          moves nothing, however long it stays. */}
      <div
        role="status"
        className="pointer-events-none -mt-8 flex min-h-8 items-center text-body text-content-muted"
      >
        {isFetching && failureReason ? (
          <Progress>
            {isBusy(failureReason) ? 'Sistem şu anda yoğun' : 'Yanıt alınamadı'}, yeniden deneniyor…
          </Progress>
        ) : isPlaceholderData ? (
          <Progress>{loadingLabel}</Progress>
        ) : (
          data === undefined && isFetching && <span className="sr-only">{loadingLabel}</span>
        )}
      </div>
      {content()}
    </div>
  );
}

/** Appears after a moment, so that it does not flash when the answer is quick. */
function Progress({ children }: { children: ReactNode }) {
  return (
    <p className="flex items-center gap-2 transition-opacity delay-300 motion-reduce:transition-none starting:opacity-0">
      <RefreshIcon className="size-4 text-accent motion-safe:animate-spin" />
      <span>{children}</span>
    </p>
  );
}

function isBusy(error: Error): boolean {
  return error instanceof ApiError && error.code === 'SERVICE_BUSY';
}

interface OutdatedNoticeProps {
  error: Error;
  isRetrying: boolean;
  onRetry: () => void;
}

/** The content on the screen is still useful, but could not be brought up to date. */
function OutdatedNotice({ error, isRetrying, onRetry }: OutdatedNoticeProps) {
  return (
    <div
      role="alert"
      className="mb-6 flex flex-col gap-4 rounded-panel bg-surface px-6 py-5 shadow-card md:flex-row md:items-center md:justify-between"
    >
      <div className="flex gap-element">
        <AlertIcon className="mt-px size-5 text-accent" />
        <div>
          <p className="font-semibold">Bilgiler güncellenemedi</p>
          <p className="mt-1 text-body leading-normal text-content-muted">
            Son alınan bilgiler gösteriliyor. {summarizeError(error).message}
          </p>
          <ErrorCodes error={error} />
        </div>
      </div>
      <Button
        variant="secondary"
        className="shrink-0"
        aria-disabled={isRetrying}
        onClick={isRetrying ? undefined : onRetry}
      >
        {isRetrying ? 'Yenileniyor…' : 'Yeniden dene'}
      </Button>
    </div>
  );
}
