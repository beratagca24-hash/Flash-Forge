import { MAIN_CONTENT_ID } from './mainContentId';

export function SkipLink() {
  return (
    <a
      href={`#${MAIN_CONTENT_ID}`}
      className="sr-only rounded-control bg-surface shadow-floating focus:not-sr-only focus:absolute focus:top-2 focus:left-4 focus:z-10 focus:px-4 focus:py-2"
    >
      İçeriğe geç
    </a>
  );
}
