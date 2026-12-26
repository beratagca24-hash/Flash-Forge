import { MAIN_CONTENT_ID } from './mainContentId';

export function SkipLink() {
  return (
    <a
      href={`#${MAIN_CONTENT_ID}`}
      className="sr-only focus:not-sr-only focus:absolute focus:left-4 focus:top-4 focus:z-10 focus:bg-white focus:px-4 focus:py-2"
    >
      İçeriğe geç
    </a>
  );
}
