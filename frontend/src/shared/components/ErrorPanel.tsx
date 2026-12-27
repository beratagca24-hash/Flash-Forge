import { summarizeError } from '../api/errorMessage';
import { Button } from './Button';
import { AlertIcon, RefreshIcon } from './icons';
import { MessagePanel } from './MessagePanel';

interface ErrorPanelProps {
  title: string;
  headingLevel: 1 | 2;
  error: unknown;
  onRetry: () => void;
}

/** A failed request with nothing to show instead: what happened, the support code and a retry. */
export function ErrorPanel({ title, headingLevel, error, onRetry }: ErrorPanelProps) {
  return (
    <MessagePanel
      role="alert"
      title={title}
      headingLevel={headingLevel}
      icon={<AlertIcon className="size-6" />}
      actions={
        <Button onClick={onRetry}>
          <RefreshIcon />
          Yeniden dene
        </Button>
      }
    >
      <p>{summarizeError(error).message}</p>
      <ErrorCodes error={error} className="justify-center" />
    </MessagePanel>
  );
}

export function ErrorCodes({ error, className = '' }: { error: unknown; className?: string }) {
  const { code, correlationId } = summarizeError(error);
  if (code === undefined && correlationId === undefined) {
    return null;
  }
  return (
    <dl className={`mt-2 flex flex-wrap gap-x-5 gap-y-1 text-body text-content-muted ${className}`}>
      {code !== undefined && <Code name="Hata kodu" value={code} />}
      {correlationId !== undefined && <Code name="Destek kodu" value={correlationId} />}
    </dl>
  );
}

function Code({ name, value }: { name: string; value: string }) {
  return (
    <div className="flex flex-wrap gap-x-1.5 [justify-content:inherit]">
      <dt>{name}:</dt>
      <dd className="font-semibold text-content wrap-anywhere">{value}</dd>
    </div>
  );
}
