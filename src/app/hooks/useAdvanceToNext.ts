import { useCallback, useEffect, useRef } from 'react';
import type { SyntheticEvent } from 'react';

/** Marks an item's element, so a resolved one can hand focus to the next. */
export const QUEUE_ITEM_ATTRIBUTE = 'data-queue-item';
/** Marks what takes focus once the queue is empty. */
export const QUEUE_CLEAR_ATTRIBUTE = 'data-queue-clear';

/**
 * Work through a list without reaching for it each time: when the item the
 * user last touched leaves the list, focus moves to the one that took its
 * place, and to the way out once none is left.
 *
 * Only the user's own item counts, and only while nothing else has focus, so
 * a list changing by itself never pulls the page from under someone typing.
 */
export default function useAdvanceToNext(ids: string[]) {
  const containerRef = useRef<HTMLDivElement>(null);
  const touched = useRef<{ id: string; index: number } | null>(null);
  const key = ids.join('\n');
  const idsRef = useRef(ids);
  idsRef.current = ids;

  const onTouch = useCallback((event: SyntheticEvent) => {
    const id = (event.target as HTMLElement)
      .closest(`[${QUEUE_ITEM_ATTRIBUTE}]`)
      ?.getAttribute(QUEUE_ITEM_ATTRIBUTE);
    touched.current = id ? { id, index: idsRef.current.indexOf(id) } : null;
  }, []);

  useEffect(() => {
    const last = touched.current;
    const current = idsRef.current;
    if (!last || current.includes(last.id)) return;
    touched.current = null;
    const active = document.activeElement;
    if (active && active !== document.body) return;
    const nextId = current[Math.min(Math.max(last.index, 0), current.length - 1)];
    const items = Array.from(
      containerRef.current?.querySelectorAll<HTMLElement>(`[${QUEUE_ITEM_ATTRIBUTE}]`) ?? [],
    );
    const next = nextId
      ? items.find((element) => element.getAttribute(QUEUE_ITEM_ATTRIBUTE) === nextId)
      : containerRef.current?.querySelector<HTMLElement>(`[${QUEUE_CLEAR_ATTRIBUTE}]`);
    next?.focus();
  }, [key]);

  return { containerRef, onFocusCapture: onTouch, onClickCapture: onTouch };
}
