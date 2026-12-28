import { useEffect, useRef, useState } from 'react';

import { apiRequestWithHeaders } from '../api/client';
import {
  ApiError,
  hasErrorCode,
  InvalidResponseError,
  isOutcomeUnknown,
  RequestAbortedError,
} from '../api/errors';
import { isTransient, MAX_RETRIES, retryDelay } from '../api/retry';
import { getCurrentSession } from '../api/sessionEvents';
import { readTabStorage, writeTabStorage } from '../lib/userStorage';
import { isUuid } from '../lib/uuid';
import { useSingleMutation } from './useSingleMutation';

/** One action of the user, which may take several requests. */
interface Action {
  key: string;
  /** What is asked for, sent unchanged with every repetition. Other content is another action. */
  path: string;
  body: unknown;
  session: number;
  /** A request of it had no usable answer, so the action may have been applied. */
  isUncertain: boolean;
}

interface IdempotentRequestOptions<TContent, TResult> {
  /** The POST request for what the user entered; path below /api/v1. */
  request: (content: TContent) => PostRequest;
  /** Also runs for a replayed answer. It must not write into the query cache (clearUserData). */
  onSuccess?: (result: TResult, content: TContent) => void;
  onError?: (error: Error) => void;
  /** Keeps an action without a known outcome when the user leaves the page and comes back. */
  remember?: Remember<TContent>;
}

interface Remember<TContent> {
  /** The ID of the user who acts. Nobody else can continue the action. */
  owner: string;
  /** Of the form: "<what>:<record>". */
  name: string;
  /** Checks what was stored; undefined when it is not usable. */
  restore: (content: unknown) => TContent | undefined;
}

/**
 * Sends a write that needs an Idempotency-Key (FrontendArchitecture.md §6.2).
 *
 * One action of the user has one key. It is made when the first request starts and used again for
 * every repetition: the automatic ones, at most two after a network error, a timeout or a busy
 * server, and a later submit of the same content while nobody knows whether the action was applied.
 * Other content, another user, or an action the server has answered for good, gets a new key.
 *
 * submit does nothing while a request is running, so a double click is one action.
 *
 * When the user has left the page, the handlers do not run: a late answer must not take the user
 * away from another page. With "remember", such an answer counts as not seen. The key stays, and the
 * next submit gets the stored answer.
 */
export function useIdempotentRequest<TContent, TResult>({
  request,
  onSuccess,
  onError,
  remember,
}: IdempotentRequestOptions<TContent, TResult>) {
  /** Until the first submit of this visit. */
  const [unfinished, setUnfinished] = useState(() => remember && readUnfinished(remember, request));
  const [isUndecided, setIsUndecided] = useState(false);
  const action = useRef<Action | null>(unfinished?.action ?? null);
  const isOnPage = useRef(false);

  useEffect(() => {
    isOnPage.current = true;
    return () => {
      isOnPage.current = false;
    };
  }, []);

  function forgetAction() {
    if (remember && readRecord(remember)?.key === action.current?.key) {
      writeTabStorage(remember.owner, remember.name, undefined);
    }
    action.current = null;
  }

  const { submit, status, isPending, isSuccess, error, failureReason, data, reset } =
    useSingleMutation({
      // Once per submit, before the first request. So only a submit of the user can start an action,
      // and a repetition always belongs to the action it repeats.
      onMutate: (content: TContent) => {
        setUnfinished(undefined);
        action.current = continueAction(action.current, request(content));
        if (remember) {
          writeRecord(remember, { key: action.current.key, content, sentAt: Date.now() });
        }
      },
      // Not request(content) again: by now the page may show another record.
      mutationFn: async () => {
        const current = action.current;
        if (current?.session !== getCurrentSession()) {
          // Keys belong to a user: for another one, the repetition would be a new action.
          throw new RequestAbortedError('The user changed before the request was repeated');
        }
        if (remember) {
          noteRepetition(remember, current.key);
        }
        try {
          const answer = await apiRequestWithHeaders<TResult>(current.path, {
            method: 'POST',
            body: current.body,
            headers: { 'Idempotency-Key': current.key },
          });
          return {
            result: answer.body,
            isReplayed: answer.headers.get('Idempotent-Replayed') === 'true',
          };
        } catch (failure) {
          current.isUncertain ||= isOutcomeUnknown(failure);
          throw failure;
        }
      },
      retry: (failureCount, failure) => failureCount < MAX_RETRIES && canRepeat(failure),
      retryDelay,
      onSuccess: ({ result }, content) => {
        if (isOnPage.current) {
          forgetAction();
          onSuccess?.(result, content);
        }
      },
      onError: (failure) => {
        const isDecided = isFinal(failure, action.current?.isUncertain ?? false);
        setIsUndecided(
          isOutcomeUnknown(failure) || (failure instanceof ApiError && !isDecided),
        );
        if (isDecided) {
          forgetAction();
        }
        if (hasErrorCode(failure, 'IDEMPOTENCY_KEY_REUSED')) {
          // A defect of this frontend; the ID leads to the log of the server.
          console.error('Idempotency-Key reused', (failure as ApiError).correlationId);
        }
        if (isOnPage.current) {
          onError?.(failure);
        }
      },
    });

  const restored = status === 'idle' ? unfinished?.content : undefined;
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
    isOutcomeUnknown: restored !== undefined || (error !== null && isUndecided),
    /** What was asked for on an earlier visit, when its outcome is unknown and nothing was sent since. */
    restored,
  };
}

interface PostRequest {
  path: string;
  body: unknown;
}

function continueAction(action: Action | null, { path, body }: PostRequest): Action {
  const session = getCurrentSession();
  return action?.session === session && isSameRequest(action, { path, body })
    ? action
    : { key: crypto.randomUUID(), path, body, session, isUncertain: false };
}

function isSameRequest(one: PostRequest, other: PostRequest): boolean {
  return one.path === other.path && JSON.stringify(one.body) === JSON.stringify(other.body);
}

/**
 * The longest a reservation can last. It counts from the last request, because each one may be the
 * first to arrive. After it, the action has no effect left that a new one could double.
 */
const REMEMBERED_MS = 30 * 60_000;

interface StoredAction {
  key: string;
  content: unknown;
  /** When the last request with this key was sent. */
  sentAt: number;
}

type ActionName = Pick<Remember<unknown>, 'owner' | 'name'>;

function writeRecord({ owner, name }: ActionName, record: StoredAction): void {
  writeTabStorage(owner, name, JSON.stringify({ owner, ...record }));
}

/** The record stays valid from now on. One that a logout has removed does not come back. */
function noteRepetition(action: ActionName, key: string): void {
  const record = parseRecord(action);
  if (record?.key === key) {
    writeRecord(action, { ...record, sentAt: Date.now() });
  }
}

function readRecord(action: ActionName): StoredAction | undefined {
  const record = parseRecord(action);
  const age = record ? Date.now() - record.sentAt : -1;
  return age >= 0 && age < REMEMBERED_MS ? record : undefined;
}

function parseRecord({ owner, name }: ActionName): StoredAction | undefined {
  let stored: Partial<Record<string, unknown>> | null;
  try {
    stored = JSON.parse(readTabStorage(owner, name) ?? 'null') as typeof stored;
  } catch {
    return undefined;
  }
  const { key, content, sentAt } = stored ?? {};
  if (
    stored?.owner !== owner ||
    typeof key !== 'string' ||
    !isUuid(key) ||
    typeof sentAt !== 'number'
  ) {
    return undefined;
  }
  return { key, content, sentAt };
}

/** Whether an action of this name has no known outcome yet, in this tab. */
export function hasUnfinishedAction(name: ActionName): boolean {
  return readRecord(name) !== undefined;
}

function readUnfinished<TContent>(
  { owner, name, restore }: Remember<TContent>,
  request: (content: TContent) => PostRequest,
): { action: Action; content: TContent } | undefined {
  const record = readRecord({ owner, name });
  const content = record && restore(record.content);
  if (!record || content === undefined) {
    return undefined;
  }
  const session = getCurrentSession();
  return {
    action: { key: record.key, ...request(content), session, isUncertain: true },
    content,
  };
}

/**
 * The action was not applied. 401 and 403 are about the request only: when an earlier one of the
 * same action may have been applied, its key is kept.
 */
function isFinal(error: Error, isUncertain: boolean): boolean {
  const isRefusal = error instanceof ApiError && error.status < 500;
  return isRefusal && !(isUncertain && [401, 403].includes(error.status));
}

/** An unreadable success is repeated as well: the stored answer comes back. */
function canRepeat(error: Error): boolean {
  return isTransient(error) || error instanceof InvalidResponseError;
}
