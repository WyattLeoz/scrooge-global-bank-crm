import { useState } from 'react';

/**
 * Spins an icon while `busy`. When the work stops, the turn in progress finishes first, so the icon comes to rest
 * upright instead of snapping back from wherever it was. Spread the result onto the icon.
 */
export function useSpinToRest(busy: boolean) {
  const [spinning, setSpinning] = useState(busy);
  if (busy && !spinning) setSpinning(true);
  const settle = () => {
    if (!busy) setSpinning(false);
  };
  return { className: spinning ? 'animate-spin' : '', onAnimationIteration: settle, onAnimationEnd: settle };
}
