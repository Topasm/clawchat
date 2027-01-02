import { useEffect, useState } from 'react';

/** The tick stays readable, then the row folds: 220 + 160 in _components.css. */
export const ROW_LEAVE_MS = 380;

interface Row {
  id: string;
  status: string;
}

const signature = (rows: Row[]) => rows.map((row) => `${row.id}:${row.status}`).join('|');

/** Hands a leaving row its own height, which CSS cannot animate from otherwise. */
export function measureLeavingRow(row: HTMLElement | null) {
  row?.style.setProperty('--cc-row-height', `${row.offsetHeight}px`);
}

/**
 * Keeps a row in its place for a moment after its task was completed, cancelled
 * or deleted, so it can fold away. `all` tells these from rows a filter merely
 * hid, which go at once.
 */
export default function useLeavingRows<T extends Row>(
  shown: T[],
  all: T[],
): { rows: T[]; leavingIds: ReadonlySet<string> } {
  const key = signature(shown);
  const [state, setState] = useState<{
    key: string;
    shown: T[];
    order: string[];
    leaving: T[];
  }>({ key, shown, order: shown.map((row) => row.id), leaving: [] });

  let current = state;
  if (state.key !== key) {
    const shownIds = new Set(shown.map((row) => row.id));
    const now = new Map(all.map((row) => [row.id, row]));
    const gone = state.shown
      .filter((row) => !shownIds.has(row.id) && now.get(row.id)?.status !== row.status)
      .map((row) => ({ ...row, status: now.get(row.id)?.status ?? row.status }));
    const leaving = [...state.leaving.filter((row) => !shownIds.has(row.id)), ...gone];
    const leavingById = new Set(leaving.map((row) => row.id));
    const order = shown.map((row) => row.id);
    state.order.forEach((id, index) => {
      if (!leavingById.has(id)) return;
      // After the nearest row above it that is still here.
      const above = state.order
        .slice(0, index)
        .reverse()
        .find((candidate) => order.includes(candidate));
      order.splice(above ? order.indexOf(above) + 1 : 0, 0, id);
    });
    current = { key, shown, order, leaving };
    setState(current);
  }

  const { leaving } = current;
  useEffect(() => {
    if (leaving.length === 0) return;
    const timer = window.setTimeout(
      () =>
        setState((latest) => ({
          ...latest,
          leaving: [],
          order: latest.shown.map((row) => row.id),
        })),
      ROW_LEAVE_MS,
    );
    return () => window.clearTimeout(timer);
  }, [leaving]);

  if (leaving.length === 0) return { rows: shown, leavingIds: NONE };
  const byId = new Map([...leaving, ...shown].map((row) => [row.id, row]));
  return {
    rows: current.order.flatMap((id) => byId.get(id) ?? []),
    leavingIds: new Set(leaving.map((row) => row.id)),
  };
}

const NONE: ReadonlySet<string> = new Set();
