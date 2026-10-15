import { useCallback, useRef } from 'react';
import { ApiError, newId } from '@/api/http';

/**
 * One key per logical mutation. The same key is reused only when retrying the same input
 * after an uncertain outcome (network failure or 5xx); any definitive answer, or a retry
 * with different input, rotates it. A reused key with edited input would replay the
 * original request and silently drop the edit.
 */
export function useIdempotencyKey() {
  const key = useRef(newId());
  const fingerprint = useRef<string | undefined>(undefined);

  const current = useCallback((input?: unknown) => {
    const next = input === undefined ? undefined : JSON.stringify(input);
    if (fingerprint.current !== undefined && next !== fingerprint.current) key.current = newId();
    fingerprint.current = next;
    return key.current;
  }, []);

  const settle = useCallback((error?: unknown) => {
    if (error instanceof ApiError && error.isUncertain) return;
    key.current = newId();
    fingerprint.current = undefined;
  }, []);

  return { current, settle };
}
