import { Link, ScrollRestoration } from 'react-router';

import { MainContent } from './MainContent';
import { SkipLink } from './SkipLink';

export function StorefrontLayout() {
  return (
    <div className="flex min-h-dvh flex-col">
      <SkipLink />
      <header className="border-b px-4 py-3 md:px-8">
        <Link to="/" className="text-lg font-semibold">
          FlashForge
        </Link>
      </header>
      <MainContent />
      <footer className="border-t px-4 py-3 text-sm md:px-8">FlashForge</footer>
      <ScrollRestoration />
    </div>
  );
}
