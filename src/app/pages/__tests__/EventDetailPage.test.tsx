import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { describe, expect, it, vi } from 'vitest';
import type { EventResponse } from '../../types/api';
import EventDetailPage from '../EventDetailPage';

const mocks = vi.hoisted(() => ({ events: [] as EventResponse[], deleteOccurrence: vi.fn() }));

vi.mock('../../hooks/queries', () => ({
  useEventQuery: (id: string) => ({ data: mocks.events.find((e) => e.id === id) }),
  useUpdateEvent: () => ({ mutate: vi.fn() }),
  useDeleteEvent: () => ({ mutate: vi.fn() }),
  useDeleteEventOccurrence: () => ({ mutate: mocks.deleteOccurrence }),
}));

function event(overrides: Partial<EventResponse>): EventResponse {
  return {
    id: 'evt-1',
    title: 'Team planning',
    start_time: '2026-10-02T01:00:00Z',
    end_time: '2026-10-02T02:00:00Z',
    created_at: '2026-09-30T00:00:00Z',
    updated_at: '2026-09-30T00:00:00Z',
    ...overrides,
  } as EventResponse;
}

function renderPage(path = '/events/evt-1') {
  return render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter initialEntries={[path]}>
        <Routes>
          <Route path="/events/:eventId" element={<EventDetailPage />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

describe('EventDetailPage', () => {
  it('keeps events from a connected calendar read-only', () => {
    mocks.events = [event({ origin: 'remote', read_only: true })];
    renderPage();
    expect(screen.getByDisplayValue('Team planning')).toHaveAttribute('readonly');
    expect(
      screen.getByText('From a connected calendar. Change it in that calendar.'),
    ).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Delete Event/ })).not.toBeInTheDocument();
  });

  it('lets ClawChat events be edited and deleted', () => {
    mocks.events = [event({ origin: 'local', read_only: false })];
    renderPage();
    expect(screen.getByDisplayValue('Team planning')).not.toHaveAttribute('readonly');
    expect(screen.getByRole('button', { name: /Delete Event/ })).toBeInTheDocument();
  });

  it('deletes the repeat that was opened, not the first day of the series', () => {
    mocks.events = [event({ recurrence_rule: 'RRULE:FREQ=WEEKLY' })];
    renderPage('/events/evt-1?date=2026-10-16');
    fireEvent.click(screen.getByRole('button', { name: /Delete Event/ }));
    fireEvent.click(screen.getByRole('button', { name: /This occurrence only/ }));
    expect(mocks.deleteOccurrence).toHaveBeenCalledWith({
      eventId: 'evt-1',
      date: '2026-10-16',
      mode: 'this_only',
    });
  });
});
