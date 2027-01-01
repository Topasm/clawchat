import { beforeEach, describe, expect, it } from 'vitest';
import { reportsSince, useVisitStore } from '../useVisitStore';

const at = (day: number, hour: number) => new Date(2030, 2, day, hour).getTime();

describe('useVisitStore', () => {
  beforeEach(() => useVisitStore.setState({ lastActive: null, previousVisit: null }));

  it('remembers where the last day ended, for the whole of the next one', () => {
    const { touch } = useVisitStore.getState();
    touch(at(11, 9));
    touch(at(11, 18));
    expect(useVisitStore.getState().previousVisit).toBeNull();
    touch(at(12, 8));
    touch(at(12, 15));
    expect(useVisitStore.getState().previousVisit).toBe(at(11, 18));
  });

  it('reports from midnight when there was no earlier visit', () => {
    expect(reportsSince(null, at(12, 8))).toBe(at(12, 0));
    expect(reportsSince(at(11, 18), at(12, 8))).toBe(at(11, 18));
  });
});
