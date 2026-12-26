import { expect, it } from 'vitest';

import { deepText } from './deepText';

const cyclic: Record<string, unknown> = { inner: { password: 'gizli' } };
cyclic.self = cyclic;

it.each<[string, unknown]>([
  ['an object', [{ credentials: { password: 'gizli' } }]],
  ['the message of an error', [new Error('failed with gizli')]],
  ['the cause of an error', new Error('failed', { cause: { body: 'gizli' } })],
  ['the message of a nested cause', new Error('a', { cause: new TypeError('gizli') })],
  ['the message of a DOMException', new DOMException('gizli', 'AbortError')],
  ['a non-enumerable property', Object.defineProperty({}, 'x', { value: 'gizli' })],
  ['a key', { gizli: true }],
  ['a map', new Map([['a', { b: 'gizli' }]])],
  ['headers', new Headers({ 'X-Test': 'gizli' })],
  ['an element', Object.assign(document.createElement('p'), { textContent: 'gizli' })],
  ['a cyclic object', cyclic],
])('finds a secret in %s', (_name, value) => {
  expect(deepText(value)).toContain('gizli');
});

it('does not find what is not there', () => {
  expect(deepText([new Error('failed'), { a: 1 }, null])).not.toContain('gizli');
});
