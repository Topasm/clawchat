import { act, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import useExitDelay from '../useExitDelay';

beforeEach(() => vi.useFakeTimers());
afterEach(() => vi.useRealTimers());

it('keeps the last value while it closes, then lets go', () => {
  const { result, rerender } = renderHook(({ value }) => useExitDelay(value, 180), {
    initialProps: { value: 'task-1' as string | null },
  });
  expect(result.current).toEqual({ shown: 'task-1', closing: false });
  rerender({ value: null });
  expect(result.current).toEqual({ shown: 'task-1', closing: true });
  act(() => vi.advanceTimersByTime(180));
  expect(result.current).toEqual({ shown: null, closing: false });
});

it('reopens at once when something new comes before it has closed', () => {
  const { result, rerender } = renderHook(({ value }) => useExitDelay(value, 180), {
    initialProps: { value: 'task-1' as string | null },
  });
  rerender({ value: null });
  rerender({ value: 'task-2' });
  act(() => vi.advanceTimersByTime(500));
  expect(result.current).toEqual({ shown: 'task-2', closing: false });
});
