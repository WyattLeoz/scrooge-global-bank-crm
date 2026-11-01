import { useEffect, useRef, useState } from 'react';

/**
 * What a closing dialog or panel still shows: its last open content, for as long as it takes to fade out, so it doesn't
 * empty before it has gone. Nothing once closed. The caller's own state may already be cleared, so the content is the
 * last one rendered while open, not a fresh render.
 */
export function useLingering<T>(open: boolean, content: T, ms: number): T | null {
  const kept = useRef(content);
  const [lingering, setLingering] = useState(false);
  const [wasOpen, setWasOpen] = useState(open);
  if (open !== wasOpen) {
    setWasOpen(open);
    setLingering(!open);
  }
  if (open) kept.current = content;

  useEffect(() => {
    if (!lingering) return;
    const timer = setTimeout(() => setLingering(false), ms);
    return () => clearTimeout(timer);
  }, [lingering, ms]);

  if (open) return content;
  return lingering ? kept.current : null;
}
