import { useRef } from 'react';

/**
 * Which items arrived after a list first loaded, so only what the person just added animates in and a page never plays
 * an entrance on load. `keys` is undefined while loading; `scope` is the list's owner (a client, a case), so moving to
 * another one starts afresh.
 */
export function useArrivals(keys: readonly string[] | undefined, scope: string): (key: string) => boolean {
  const first = useRef<{ scope: string; keys: ReadonlySet<string> }>(undefined);
  if (keys && first.current?.scope !== scope) first.current = { scope, keys: new Set(keys) };
  const known = first.current?.scope === scope ? first.current.keys : undefined;
  return (key) => known !== undefined && !known.has(key);
}
