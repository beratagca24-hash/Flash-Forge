import { useMutation, type UseMutationOptions } from '@tanstack/react-query';
import { useRef } from 'react';

/**
 * A mutation that runs once at a time: submit does nothing while a request is running. The state of
 * React is too slow for that, because the second click of a double click can come before the next
 * render.
 *
 * As everywhere, a success handler must not write into the query cache (clearUserData).
 */
export function useSingleMutation<TData, TVariables = void>(
  options: Omit<UseMutationOptions<TData, Error, TVariables>, 'onSettled'>,
) {
  const isRunning = useRef(false);
  const { mutate, ...mutation } = useMutation({
    ...options,
    onSettled: () => {
      isRunning.current = false;
    },
  });

  function submit(variables: TVariables) {
    if (!isRunning.current) {
      isRunning.current = true;
      mutate(variables);
    }
  }

  return { ...mutation, submit };
}
