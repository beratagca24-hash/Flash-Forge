import { useRef } from 'react';

import { apiRequestWithHeaders } from '../api/client';
import {
  ApiError,
  InvalidResponseError,
  isOutcomeUnknown,
  RequestAbortedError,
} from '../api/errors';
import { isTransient, MAX_RETRIES, retryDelay } from '../api/retry';
import { getCurrentSession } from '../api/sessionEvents';
import { useSingleMutation } from './useSingleMutation';

/** One action of the user, which may take several requests. */
interface Action {
  key: string;
  /** What is asked for. Other content is another action. */
  content: string;
  session: number;
}

interface IdempotentRequestOptions<TContent, TResult> {
  /** The POST request for what the user entered; path below /api/v1. */
  request: (content: TContent) => { path: string; body: unknown };
  /** Also runs for a replayed answer. It must not write into the query cache (clearUserData). */
  onSuccess?: (result: TResult, content: TContent) => void;
  onError?: (error: Error) => void;
}

/**
 * Sends a write that needs an Idempotency-Key (FrontendArchitecture.md §6.2).
 *
 * One action of the user has one key. It is made when the first request starts and used again for
 * every repetition: the automatic ones, at most two after a network error, a timeout or a busy
 * server, and a later submit of the same content while nobody knows whether the action was applied.
 * Other content, or an action the server has answered for good, gets a new key.
 *
 * submit does nothing while a request is running, so a double click is one action.
 */
export function useIdempotentRequest<TContent, TResult>({
  request,
  onSuccess,
  onError,
}: IdempotentRequestOptions<TContent, TResult>) {
  const action = useRef<Action | null>(null);

  const { submit, isPending, isSuccess, error, failureReason, data, reset } = useSingleMutation({
    mutationFn: async (content: TContent) => {
      const { path, body } = request(content);
      action.current = continueAction(action.current, JSON.stringify([path, body]));
      const { key, session } = action.current;
      if (session !== getCurrentSession()) {
        // Keys belong to a user: for another one, the repetition would be a new action.
        throw new RequestAbortedError('The user changed before the request was repeated');
      }
      const answer = await apiRequestWithHeaders<TResult>(path, {
        method: 'POST',
        body,
        headers: { 'Idempotency-Key': key },
      });
      return {
        result: answer.body,
        isReplayed: answer.headers.get('Idempotent-Replayed') === 'true',
      };
    },
    retry: (failureCount, failure) => failureCount < MAX_RETRIES && canRepeat(failure),
    retryDelay,
    onSuccess: ({ result }, content) => {
      action.current = null;
      onSuccess?.(result, content);
    },
    onError: (failure) => {
      if (isFinal(failure)) {
        action.current = null;
      }
      onError?.(failure);
    },
  });

  return {
    submit,
    reset,
    isPending,
    isSuccess,
    /** The answer, and whether it is the stored one of an earlier request with the same key. */
    data,
    /** Set when the action failed and is not being repeated any more. */
    error,
    /** Why the running request is a repetition; null for the first one. */
    repeatReason: isPending ? failureReason : null,
    /** The action may have been applied. Submitting the same content again is safe. */
    isOutcomeUnknown: error !== null && isOutcomeUnknown(error),
  };
}

function continueAction(action: Action | null, content: string): Action {
  return action?.content === content
    ? action
    : { key: crypto.randomUUID(), content, session: getCurrentSession() };
}

/**
 * The action itself was refused. 401 and 403 are about the request only: an earlier one of the same
 * action may have been applied, so its key is kept.
 */
function isFinal(error: Error): boolean {
  return error instanceof ApiError && error.status < 500 && ![401, 403].includes(error.status);
}

/** An unreadable success is repeated as well: the stored answer comes back. */
function canRepeat(error: Error): boolean {
  return isTransient(error) || error instanceof InvalidResponseError;
}
