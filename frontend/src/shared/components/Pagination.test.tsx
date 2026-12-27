import { render, screen, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { expect, it } from 'vitest';

import { Pagination } from './Pagination';

function show(page: number, totalPages: number) {
  render(
    <MemoryRouter initialEntries={[`/liste?q=a%26b&page=${page + 1}`]}>
      <Pagination page={page} totalPages={totalPages} />
    </MemoryRouter>,
  );
}

it.each([0, 1])('shows nothing for %s pages', (totalPages) => {
  show(0, totalPages);

  expect(screen.queryByRole('navigation')).not.toBeInTheDocument();
});

it.each([
  [0, 2, '1 2'],
  [0, 5, '1 2 … 5'],
  [2, 5, '1 2 3 4 5'],
  [3, 7, '1 2 3 4 5 6 7'],
  [5, 11, '1 … 5 6 7 … 11'],
  [10, 11, '1 … 10 11'],
])('shows on page index %s of %s: %s', (page, totalPages, expected) => {
  show(page, totalPages);

  const items = within(screen.getByRole('list')).getAllByRole('listitem', { hidden: true });
  expect(items.map((item) => item.textContent).join(' ')).toBe(expected);
  expect(screen.getByText(`Sayfa ${page + 1} / ${totalPages}`)).toBeInTheDocument();
  expect(screen.getByRole('link', { current: 'page' })).toHaveTextContent(String(page + 1));
});

it('keeps the rest of the address and offers no step beyond the ends', () => {
  show(1, 2);

  expect(screen.getByRole('link', { name: 'Önceki sayfa' })).toHaveAttribute(
    'href',
    '/liste?q=a%26b',
  );
  expect(screen.queryByRole('link', { name: 'Sonraki sayfa' })).not.toBeInTheDocument();
  expect(screen.getByText('Sonraki')).toBeInTheDocument();
});
