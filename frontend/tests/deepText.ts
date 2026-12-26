/**
 * All text reachable from a value, to prove that a secret is nowhere in it. Unlike JSON.stringify
 * and String, it also follows non-enumerable properties, such as the message, stack and cause of
 * errors, and maps, sets and cycles.
 */
export function deepText(value: unknown): string {
  const texts: string[] = [];
  const seen = new Set<object>();

  function visit(current: unknown) {
    if (current instanceof Node) {
      texts.push(current instanceof Element ? current.outerHTML : (current.textContent ?? ''));
    } else if (typeof current === 'function' || (typeof current === 'object' && current !== null)) {
      if (!seen.has(current)) {
        seen.add(current);
        visitObject(current);
      }
    } else {
      texts.push(String(current));
    }
  }

  function visitObject(object: object) {
    if (object instanceof Error || object instanceof DOMException) {
      // Of a DOMException, these are getters of the prototype and not properties of its own.
      [object.message, object.stack, (object as Error).cause].forEach(visit);
    }
    if (object instanceof Map || object instanceof Set || object instanceof Headers) {
      for (const entry of object) {
        visit(entry);
      }
    }
    for (const key of Reflect.ownKeys(object)) {
      texts.push(String(key));
      visit(Object.getOwnPropertyDescriptor(object, key)?.value);
    }
  }

  visit(value);
  return texts.join('\n');
}
