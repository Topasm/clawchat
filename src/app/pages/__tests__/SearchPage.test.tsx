import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { useAuthStore } from '../../stores/useAuthStore';
import type { TodoResponse } from '../../types/api';
import SearchPage from '../SearchPage';

const mocks = vi.hoisted(() => ({ get: vi.fn(), todos: [] as TodoResponse[] }));

vi.mock('../../services/apiClient', () => ({ default: { get: mocks.get } }));
vi.mock('../../hooks/queries', async () => ({
  useSearchQuery: (await import('../../hooks/queries/useSearchQuery')).useSearchQuery,
  useTodosQuery: () => ({ data: mocks.todos }),
  useToggleTodoComplete: () => ({ mutate: vi.fn() }),
}));
vi.mock('../../components/shared/TaskCard', () => ({
  default: ({ task }: { task: TodoResponse }) => <div>{task.title}</div>,
}));

function hit(type: string, id: string, title: string, extra = {}) {
  return { type, id, title, preview: title, rank: 1, created_at: '2027-01-01T00:00:00Z', ...extra };
}

function searchFor(query: string) {
  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter>
        <SearchPage />
      </MemoryRouter>
    </QueryClientProvider>,
  );
  fireEvent.change(screen.getByRole('textbox'), { target: { value: query } });
}

describe('SearchPage', () => {
  beforeEach(() => {
    mocks.get.mockReset();
    mocks.todos = [
      { id: 't1', title: '연구실회의 준비' },
      { id: 't2', title: '교수님 면담' },
    ] as TodoResponse[];
    useAuthStore.setState({ serverUrl: 'http://localhost:8000' });
  });

  it('shows the tasks and events the server found', async () => {
    const items = [
      hit('todo', 't2', '교수님 면담'),
      hit('event', 'e1', '주간', {
        preview: '연구실회의실',
        start_time: '2027-01-04T05:00:00Z',
      }),
    ];
    mocks.get.mockResolvedValue({ data: { items, total: 2, page: 1, limit: 100 } });
    searchFor('교수님과');

    expect(await screen.findByText('교수님 면담')).toBeInTheDocument();
    expect(screen.getByText('주간')).toBeInTheDocument();
    expect(screen.getByText(/· 연구실회의실$/)).toBeInTheDocument();
    expect(mocks.get).toHaveBeenCalledTimes(1);
    expect(mocks.get.mock.calls[0][1].params).toMatchObject({
      q: '교수님과',
      types: 'todos,events',
    });
  });

  it('searches the loaded tasks when the server cannot be asked', async () => {
    mocks.get.mockRejectedValue(new Error('offline'));
    searchFor('회의');

    expect(await screen.findByText('연구실회의 준비')).toBeInTheDocument();
    expect(screen.queryByText('교수님 면담')).not.toBeInTheDocument();
  });
});
