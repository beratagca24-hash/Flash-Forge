import { type RefObject, useEffect, useRef } from 'react';

/**
 * Moves the focus to the element whenever the value changes, but not at first. For example to the
 * heading of a list after the user went to another page of it, where reading continues.
 */
export function useFocusOnChange<T extends HTMLElement>(value: unknown): RefObject<T | null> {
  const elementRef = useRef<T>(null);
  const lastValue = useRef(value);

  useEffect(() => {
    if (lastValue.current !== value) {
      lastValue.current = value;
      elementRef.current?.focus({ preventScroll: true });
    }
  }, [value]);

  return elementRef;
}
