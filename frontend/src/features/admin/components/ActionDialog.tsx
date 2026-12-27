import { type ReactNode, useEffect, useId, useRef } from 'react';

import { describeWriteError, type WriteErrorTexts } from '../../../shared/api/errorMessage';
import { isOutcomeUnknown } from '../../../shared/api/errors';
import { Button } from '../../../shared/components/Button';
import { ErrorCodes } from '../../../shared/components/ErrorPanel';
import { ErrorMessage } from '../../../shared/components/ErrorText';
import { Progress } from '../../../shared/components/QueryView';
import { useSingleMutation } from '../../../shared/hooks/useSingleMutation';
import { Dialog, DialogActions } from './Dialog';
import { FooterStatus, MESSAGE_BOX } from './forms';

interface ActionDialogProps<T> {
  title: string;
  /** The record it is about. It stays when the action failed. */
  subject: ReactNode;
  /** What will happen. */
  children: ReactNode;
  /** The verb of the action, for example "Kampanyayı yayınla". */
  action: string;
  pending: string;
  /** Where the answer may take some seconds. */
  pendingNote?: string;
  isDangerous?: boolean;
  /**
   * Whether the dialog offers the action again after a failure. Otherwise it can only be closed:
   * the state on the page behind it decides whether the action still makes sense.
   */
  canRepeat?: boolean;
  perform: () => Promise<T>;
  errorTexts: WriteErrorTexts;
  onDone: (result: T) => void;
  /** For bringing the page behind the dialog up to date, whatever happened. */
  onFailed: () => void;
  onClose: () => void;
}

/** Asks before an action, sends it once, and tells why it failed. */
export function ActionDialog<T>({
  title,
  subject,
  children,
  action,
  pending,
  pendingNote,
  isDangerous = false,
  canRepeat = false,
  perform,
  errorTexts,
  onDone,
  onFailed,
  onClose,
}: ActionDialogProps<T>) {
  const messageRef = useRef<HTMLDivElement>(null);
  const descriptionId = useId();
  const { submit, isPending, error } = useSingleMutation({
    mutationFn: perform,
    onSuccess: onDone,
    onError: onFailed,
  });

  useEffect(() => {
    if (error !== null) {
      messageRef.current?.focus();
    }
  }, [error]);

  // Nothing is asked any more: the dialog tells the result, and what would have happened goes.
  const isOver = error !== null && !canRepeat;
  const result = isOutcomeUnknown(error) ? 'Sonuç bilinmiyor' : 'İşlem yapılmadı';
  return (
    <Dialog
      title={isOver ? result : title}
      isBusy={isPending}
      onClose={onClose}
      describedBy={descriptionId}
    >
      <div id={descriptionId}>
        <div className="mt-3 font-semibold wrap-anywhere">{subject}</div>
        {!isOver && children}
      </div>
      <div ref={messageRef} role="alert" tabIndex={-1} className={`${MESSAGE_BOX} mt-4`}>
        {error !== null && (
          <>
            <ErrorMessage>{describeWriteError(error, errorTexts)}</ErrorMessage>
            <ErrorCodes error={error} />
          </>
        )}
      </div>
      <DialogActions>
        <FooterStatus>
          {isPending && pendingNote !== undefined && <Progress>{pendingNote}</Progress>}
        </FooterStatus>
        <Button
          variant="secondary"
          aria-disabled={isPending}
          onClick={isPending ? undefined : onClose}
        >
          {error === null ? 'Vazgeç' : 'Kapat'}
        </Button>
        {!isOver && (
          <Button
            variant={isDangerous ? 'danger' : 'primary'}
            aria-disabled={isPending}
            onClick={() => submit()}
          >
            {isPending ? pending : action}
          </Button>
        )}
      </DialogActions>
    </Dialog>
  );
}
