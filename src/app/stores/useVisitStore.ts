import { create } from 'zustand';
import { persist } from 'zustand/middleware';
import { toDateKey } from '../utils/calendarUtils';

interface VisitState {
  /** When someone was last at this window. */
  lastActive: number | null;
  /** When they were last here before today: where yesterday's look ended. */
  previousVisit: number | null;
  touch: (now?: number) => void;
}

/**
 * When this window was last looked at, kept on this machine. Today uses it to
 * show what was settled overnight instead of dropping it at midnight.
 */
export const useVisitStore = create<VisitState>()(
  persist(
    (set) => ({
      lastActive: null,
      previousVisit: null,
      touch: (now = Date.now()) =>
        set((state) => ({
          lastActive: now,
          previousVisit:
            state.lastActive !== null &&
            toDateKey(new Date(state.lastActive)) !== toDateKey(new Date(now))
              ? state.lastActive
              : state.previousVisit,
        })),
    }),
    {
      name: 'cc-last-visit',
      partialize: ({ lastActive, previousVisit }) => ({ lastActive, previousVisit }),
    },
  ),
);

/** From when Today reports results: the last visit before today, or midnight. */
export function reportsSince(previousVisit: number | null, now: number = Date.now()): number {
  const midnight = new Date(now).setHours(0, 0, 0, 0);
  return previousVisit === null ? midnight : Math.min(previousVisit, midnight);
}
