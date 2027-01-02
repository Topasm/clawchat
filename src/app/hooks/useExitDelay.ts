import { useEffect, useState } from 'react';

/**
 * Keeps the last value on screen for a moment after it goes away, so a panel
 * can slide shut instead of vanishing. `closing` is true during that moment.
 */
export default function useExitDelay<T>(
  value: T | null,
  ms: number,
): { shown: T | null; closing: boolean } {
  const [held, setHeld] = useState<T | null>(value);
  useEffect(() => {
    if (value !== null) {
      setHeld(value);
      return;
    }
    const timer = window.setTimeout(() => setHeld(null), ms);
    return () => window.clearTimeout(timer);
  }, [ms, value]);
  return { shown: value ?? held, closing: value === null && held !== null };
}
