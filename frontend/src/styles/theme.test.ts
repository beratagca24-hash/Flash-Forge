import { describe, expect, it } from 'vitest';

const THEME_PATH = '/src/styles/theme.css';

const allFiles = import.meta.glob<string>(
  ['/src/**/*.{css,ts,tsx}', '/index.html', '/vite.config.ts', '!/src/styles/theme.test.ts'],
  { query: '?raw', import: 'default', eager: true },
);
const theme = withoutComments(allFiles[THEME_PATH] ?? '');
const otherFiles = Object.entries(allFiles).filter(([path]) => path !== THEME_PATH);

function withoutComments(css: string) {
  return css.replace(/\/\*[\s\S]*?\*\//g, '');
}

/** The body of the block that starts with the given text. Theme blocks contain no nested blocks. */
function block(start: string): string {
  const from = theme.indexOf(`${start} {`);
  if (from < 0) {
    throw new Error(`theme.css has no "${start}" block`);
  }
  return theme.slice(theme.indexOf('{', from) + 1, theme.indexOf('}', from));
}

function declarations(css: string): [name: string, value: string][] {
  return [...css.matchAll(/(--[\w*-]+)\s*:\s*([^;]+);/g)].map((m) => [m[1] ?? '', m[2] ?? '']);
}

const blocks = {
  base: declarations(block('@theme')),
  semantic: declarations(block('@theme inline')),
  storefront: declarations(block("[data-area='storefront']")),
  admin: declarations(block("[data-area='admin']")),
};

function filesMatching(pattern: RegExp) {
  return otherFiles.filter(([, content]) => pattern.test(content)).map(([path]) => path);
}

describe('single source of design tokens', () => {
  it('sees the theme and the files that could compete with it', () => {
    expect(blocks.base.length).toBeGreaterThan(20);
    expect(otherFiles.map(([path]) => path)).toEqual(
      expect.arrayContaining(['/index.html', '/src/styles/index.css', '/src/app/router.tsx']),
    );
  });

  it('defines theme blocks, custom properties and raw colours only in theme.css', () => {
    expect(filesMatching(/@theme\b/)).toEqual([]);
    expect(filesMatching(/--[\w-]+['"`]?\]?\s*:/)).toEqual([]);
    expect(
      filesMatching(/#(?:[\da-f]{8}|[\da-f]{6}|[\da-f]{3,4})\b|\b(?:rgb|hsl|oklch)a?\(/i),
    ).toEqual([]);
  });

  it('never weakens a text colour with an opacity, which the contrasts below would not notice', () => {
    expect(filesMatching(/\btext-[a-z][a-z-]*\/[\d[(]/)).toEqual([]);
    // Fading in from nothing is fine; staying half transparent is not.
    expect(filesMatching(/\bopacity-(?:[1-9]\d?|\[|\()(?!\d)/)).toEqual([]);
  });

  it.each(Object.entries(blocks))('defines every token once in the %s block', (_name, tokens) => {
    const names = tokens.map(([name]) => name);
    expect(names).toEqual([...new Set(names)]);
  });

  it('never loads the reference export variables.css', () => {
    expect(filesMatching(/variables\.css/)).toEqual([]);
    expect(theme).not.toMatch(/@import|variables\.css/);
  });

  it('contains no brand name, commercial font or font download', () => {
    const forbidden = /gt[\s-]?standard|shopify|\bshop\b|@font-face|fonts\.(?:googleapis|gstatic)/i;
    expect(filesMatching(forbidden)).toEqual([]);
    expect(theme).not.toMatch(forbidden);
  });

  it('has no numeric spacing token that would change utilities such as p-4', () => {
    expect(blocks.base.filter(([name]) => /^--spacing(-\d.*)?$/.test(name))).toEqual([]);
  });
});

describe('areas', () => {
  const STATUS = ['--area-success', '--area-warning', '--area-danger', '--area-info'];

  it('gives both areas the same roles, and status colours to the admin area only', () => {
    const storefront = blocks.storefront.map(([name]) => name);
    expect(blocks.admin.map(([name]) => name)).toEqual([...storefront, ...STATUS]);
  });

  const CONTRAST_PAIRS: [foreground: string, background: string, minimum: number][] = [
    ['content', 'canvas', 4.5],
    ['content', 'surface', 4.5],
    ['content-muted', 'canvas', 4.5],
    ['content-muted', 'surface', 4.5],
    ['on-accent', 'accent', 4.5],
    ['on-accent', 'accent-hover', 4.5],
    ['accent', 'surface', 4.5],
    ['accent', 'canvas', 4.5],
    ['accent', 'accent-soft', 4.5],
    ['on-inverse', 'inverse', 4.5],
    ['on-inverse-accent', 'inverse', 4.5],
    ['line-strong', 'surface', 3],
    ['line-strong', 'canvas', 3],
    ['focus', 'canvas', 3],
    ['focus', 'surface', 3],
  ];
  const STATUS_PAIRS = ['success', 'warning', 'danger', 'info'].flatMap(
    (status): typeof CONTRAST_PAIRS => [
      [status, 'canvas', 4.5],
      [status, 'surface', 4.5],
    ],
  );

  it.each([
    ...CONTRAST_PAIRS.map((pair) => ['storefront', ...pair] as const),
    ...[...CONTRAST_PAIRS, ...STATUS_PAIRS].map((pair) => ['admin', ...pair] as const),
  ])('%s: %s on %s has a contrast of at least %s', (area, foreground, background, minimum) => {
    const ratio = contrast(
      resolveColor(area, `--area-${foreground}`),
      resolveColor(area, `--area-${background}`),
    );
    expect(ratio).toBeGreaterThanOrEqual(minimum);
  });
});

function resolveColor(area: 'storefront' | 'admin', name: string): string {
  const value = new Map([...blocks.base, ...blocks[area]]).get(name);
  const reference = value?.match(/^var\((--[\w-]+)\)$/)?.[1];
  if (reference) {
    return resolveColor(area, reference);
  }
  if (!value || !/^#[\da-f]{6}$/i.test(value)) {
    throw new Error(`${name} does not resolve to a #rrggbb colour in the ${area} area`);
  }
  return value;
}

/** WCAG 2 contrast ratio. */
function contrast(a: string, b: string): number {
  const [light = 0, dark = 0] = [luminance(a), luminance(b)].sort((x, y) => y - x);
  return (light + 0.05) / (dark + 0.05);
}

function luminance(hex: string): number {
  const channel = (start: number) => {
    const value = parseInt(hex.slice(start, start + 2), 16) / 255;
    return value <= 0.04045 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4;
  };
  return 0.2126 * channel(1) + 0.7152 * channel(3) + 0.0722 * channel(5);
}
