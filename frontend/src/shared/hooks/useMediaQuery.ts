import { useSyncExternalStore } from 'react';

/**
 * Whether the media query matches. Only for what CSS cannot do, such as the order of elements for
 * the keyboard; everything visual uses the breakpoints of Tailwind.
 */
export function useMediaQuery(query: string): boolean {
  return useSyncExternalStore(
    (onChange) => {
      const list = window.matchMedia(query);
      list.addEventListener('change', onChange);
      return () => list.removeEventListener('change', onChange);
    },
    () => window.matchMedia(query).matches,
  );
}
