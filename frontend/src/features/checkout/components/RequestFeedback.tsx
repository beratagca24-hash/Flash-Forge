import { describeRetry } from '../../../shared/api/errorMessage';
import { ErrorCodes } from '../../../shared/components/ErrorPanel';
import { ErrorText } from '../../../shared/components/ErrorText';
import { ChevronDownIcon } from '../../../shared/components/icons';
import { Progress } from '../../../shared/components/QueryView';
import { isUnexpected } from './refusals';

interface RequestFeedbackProps {
  message: string | undefined;
  repeatReason: Error | null;
}

/** What became of a request, above its button. Both regions always exist, so changes are announced. */
export function RequestFeedback({ message, repeatReason }: RequestFeedbackProps) {
  // The first sentence says what happened, the rest what it means and what to do.
  const [, cause = '', advice] = /^(.*?[.!?])(?:\s+(.*))?$/s.exec(message ?? '') ?? [];
  return (
    <>
      <div
        role="alert"
        className="mb-3 rounded-17 bg-canvas px-4 py-3 text-body leading-normal wrap-anywhere empty:hidden"
      >
        {message !== undefined && <ErrorText advice={advice}>{cause || message}</ErrorText>}
      </div>
      <div role="status" className="mb-3 text-body text-content-muted empty:hidden">
        {repeatReason !== null && <Progress>{describeRetry(repeatReason)}</Progress>}
      </div>
    </>
  );
}

/** The codes for the support, below the button. Closed, because they are long and rarely needed. */
export function RequestErrorCodes({ error }: { error: Error | null }) {
  if (error === null || !isUnexpected(error)) {
    return null;
  }
  return (
    <details className="group mt-1 text-body">
      <summary className="flex min-h-11 cursor-pointer list-none items-center gap-1.5 rounded-8 text-content-muted hover:text-content">
        Hata ayrıntıları
        <ChevronDownIcon className="size-4 group-open:rotate-180" />
      </summary>
      <ErrorCodes error={error} className="mb-2" />
    </details>
  );
}
