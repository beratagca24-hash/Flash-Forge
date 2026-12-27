const PAGE_PARAM = 'page';

/**
 * The 0-based page of a list from the address, which counts from 1 as the user sees it. Anything
 * that is not a page number means the first page.
 */
export function readPage(params: URLSearchParams): number {
  const page = params.get(PAGE_PARAM) ?? '';
  return /^[1-9]\d{0,8}$/.test(page) ? Number(page) - 1 : 0;
}

/** The query string of another page of the same list. The first page is not written. */
export function pageSearch(params: URLSearchParams, page: number): string {
  const search = new URLSearchParams(params);
  if (page === 0) {
    search.delete(PAGE_PARAM);
  } else {
    search.set(PAGE_PARAM, String(page + 1));
  }
  return search.toString();
}
