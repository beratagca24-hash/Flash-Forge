import { render } from '@testing-library/react';
import { createMemoryRouter } from 'react-router';

import { AppProviders } from '../src/app/providers';
import { routes } from '../src/app/router';
import { createQueryClient } from '../src/shared/api/queryClient';

/** Opens the whole application at an address, with an empty query cache. */
export function renderApp(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  const { unmount } = render(<AppProviders queryClient={createQueryClient()} router={router} />);
  const address = () => router.state.location.pathname + router.state.location.search;
  return { router, address, unmount };
}
