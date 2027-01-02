import { act, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import useLeavingRows, { ROW_LEAVE_MS } from '../useLeavingRows';

const row = (id: string, status = 'pending') => ({ id, status });
const open = [row('a'), row('b'), row('c')];

const setup = () =>
  renderHook(({ shown, all }) => useLeavingRows(shown, all), {
    initialProps: { shown: open, all: open },
  });
const ids = (rows: { id: string }[]) => rows.map((item) => item.id);

describe('useLeavingRows', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  it('keeps a completed row in place, ticked, until it has folded', () => {
    const { result, rerender } = setup();
    rerender({ shown: [row('a'), row('c')], all: [row('a'), row('b', 'completed'), row('c')] });
    expect(ids(result.current.rows)).toEqual(['a', 'b', 'c']);
    expect(result.current.rows[1].status).toBe('completed');
    expect([...result.current.leavingIds]).toEqual(['b']);
    act(() => vi.advanceTimersByTime(ROW_LEAVE_MS));
    expect(ids(result.current.rows)).toEqual(['a', 'c']);
  });

  it('keeps the order when neighbours, the last rows included, go together', () => {
    const { result, rerender } = setup();
    rerender({ shown: [], all: [] });
    expect(ids(result.current.rows)).toEqual(['a', 'b', 'c']);
    act(() => vi.advanceTimersByTime(ROW_LEAVE_MS));
    expect(result.current.rows).toEqual([]);
  });

  it('lets a row a filter hid go at once', () => {
    const { result, rerender } = setup();
    rerender({ shown: [row('a')], all: open });
    expect(ids(result.current.rows)).toEqual(['a']);
  });

  it('shows a row once when it is reopened while leaving', () => {
    const { result, rerender } = setup();
    rerender({ shown: [row('a'), row('c')], all: [row('a'), row('b', 'completed'), row('c')] });
    rerender({ shown: open, all: open });
    expect(ids(result.current.rows)).toEqual(['a', 'b', 'c']);
    expect(result.current.leavingIds.size).toBe(0);
  });
});
