import { fireEvent, render, screen, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { AgentRunResponse, ReviewItemResponse } from '../../types/api';
import AttentionPage from '../AttentionPage';

const queryMocks = vi.hoisted(() => ({
  updateJob: vi.fn(),
  awaitingInput: vi.fn(),
  reviews: vi.fn(),
  runs: vi.fn(),
  decide: vi.fn(),
  resume: vi.fn(),
  retry: vi.fn(),
  runNext: vi.fn(),
  decideTool: vi.fn(),
}));
const routerMocks = vi.hoisted(() => ({ navigate: vi.fn() }));

vi.mock('../../hooks/queries', () => ({
  queryKeys: { reviews: ['reviews'] },
  useUpdateScheduledJob: () => ({ mutate: queryMocks.updateJob, isPending: false }),
  useRunsAwaitingInputQuery: queryMocks.awaitingInput,
  useReviewsQuery: queryMocks.reviews,
  useAgentRunsQuery: queryMocks.runs,
  useTodosQuery: () => ({ data: [] }),
  useDecideReview: () => ({ mutate: queryMocks.decide, isPending: false }),
  useResumeAgentRun: () => ({ mutate: queryMocks.resume, isPending: false }),
  useDecideToolCall: () => ({ mutate: queryMocks.decideTool, isPending: false }),
  useRetryAgentRun: () => ({ mutate: queryMocks.retry, isPending: false }),
  useCancelAgentRun: () => ({ mutate: vi.fn(), isPending: false }),
  useLandAgentRun: () => ({ mutate: vi.fn(), isPending: false }),
  useReturnAgentRunToReady: () => ({ mutate: vi.fn(), isPending: false }),
  useAgentRunEventsQuery: () => ({ data: [], isLoading: false }),
  useRunReadyTaskWithProjectDefaults: () => ({
    runTask: queryMocks.runNext,
    canRunTask: () => true,
    isPending: false,
    isPreparing: false,
  }),
}));

vi.mock('../../components/runs/CliSessionsPanel', () => ({
  default: () => <section aria-label="CLI sessions" />,
}));

vi.mock('react-router-dom', async () => {
  const actual = await vi.importActual<typeof import('react-router-dom')>('react-router-dom');
  return { ...actual, useNavigate: () => routerMocks.navigate };
});

function run(overrides: Partial<AgentRunResponse>): AgentRunResponse {
  return {
    id: 'run-1',
    agent_task_id: 'agent-task-1',
    project_id: 'project-1',
    project_title: 'Research',
    todo_id: 'task-1',
    todo_title: 'Compare vendors',
    todo_status: 'in_progress',
    conversation_id: 'conv-1',
    task_type: 'research',
    instruction: 'Compare vendors',
    instruction_snapshot: 'Compare vendors',
    attempt: 1,
    provider: 'openclaw',
    model: null,
    host_id: null,
    workspace_id: null,
    external_run_id: null,
    status: 'waiting_input',
    progress: 50,
    progress_message: 'Include used equipment?',
    result_summary: null,
    error: null,
    usage: null,
    is_adopted: false,
    created_at: '2026-09-04T10:00:00Z',
    started_at: '2026-09-04T10:00:00Z',
    heartbeat_at: '2026-09-04T10:05:00Z',
    completed_at: null,
    cancel_requested_at: null,
    updated_at: '2026-09-04T10:05:00Z',
    ...overrides,
  };
}

const reviewItem = {
  id: 'review-1',
  project_id: 'project-1',
  project_title: 'Research',
  subject_type: 'agent_run',
  subject_id: 'run-2',
  subject_title: 'Draft the summary',
  subject_description: 'Here is the summary.',
  subject_href: '/chats/conv-2',
  status: 'pending',
  summary: 'Review draft result',
  risk_level: 'medium',
  requested_at: '2026-09-04T10:10:00Z',
  reviewed_at: null,
  review_note: null,
  metadata: { run_id: 'run-2' },
} as ReviewItemResponse;

function page(path = '/attention') {
  return (
    <MemoryRouter initialEntries={[path]}>
      <AttentionPage />
    </MemoryRouter>
  );
}

function renderPage(path?: string) {
  return render(page(path));
}

describe('AttentionPage', () => {
  beforeEach(() => {
    queryMocks.decide.mockReset();
    queryMocks.resume.mockReset();
    queryMocks.runNext.mockReset();
    queryMocks.decideTool.mockReset();
    routerMocks.navigate.mockReset();
    queryMocks.awaitingInput.mockReturnValue({ data: [], isLoading: false });
    queryMocks.reviews.mockReturnValue({ data: [], isLoading: false });
    queryMocks.runs.mockReturnValue({ data: [], isLoading: false });
  });

  it('says so when nothing has stopped for the user, and lists what is running and just ended', () => {
    queryMocks.runs.mockReturnValue({
      data: [
        run({ id: 'run-9', status: 'running', todo_title: 'Draft the abstract' }),
        run({
          id: 'run-8',
          status: 'completed',
          is_adopted: true,
          todo_title: 'Summarize notes',
        }),
      ],
      isLoading: false,
    });
    renderPage();
    expect(screen.getByText('Nothing needs you right now.')).toBeInTheDocument();
    const running = screen.getByRole('region', { name: 'Running' });
    expect(within(running).getByText('Draft the abstract')).toBeInTheDocument();
    const recent = screen.getByRole('region', { name: 'Recent runs' });
    expect(within(recent).getByText('Summarize notes')).toBeInTheDocument();
  });

  it('groups questions, reviews and failed runs, each acted on in place', () => {
    const waiting = run({});
    const failed = run({
      id: 'run-3',
      status: 'failed',
      todo_id: 'task-3',
      todo_title: 'Sync the vault',
      error: 'No heartbeat for 10 minutes',
      conversation_id: 'conv-3',
      host_label: 'ubuntu-lab',
    });
    queryMocks.awaitingInput.mockReturnValue({ data: [waiting], isLoading: false });
    queryMocks.reviews.mockReturnValue({ data: [reviewItem], isLoading: false });
    queryMocks.runs.mockReturnValue({ data: [waiting, failed], isLoading: false });
    renderPage();

    expect(screen.getByRole('region', { name: 'Needs your input' })).toHaveTextContent(
      'Compare vendors',
    );
    expect(screen.getByRole('region', { name: 'Needs your review' })).toHaveTextContent(
      'Draft the summary',
    );
    expect(screen.getByRole('region', { name: 'Needs a decision' })).toHaveTextContent(
      'Sync the vault',
    );
    // Where it ran is part of deciding what to do about it.
    expect(screen.getByRole('region', { name: 'Needs a decision' })).toHaveTextContent(
      'on ubuntu-lab',
    );

    fireEvent.change(screen.getByLabelText('Your answer'), {
      target: { value: 'Yes, include used' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Send answer' }));
    expect(queryMocks.resume).toHaveBeenCalledWith({
      runId: 'run-1',
      followUp: 'Yes, include used',
    });

    fireEvent.click(screen.getByRole('button', { name: 'Approve' }));
    expect(queryMocks.decide).toHaveBeenCalledWith(
      { reviewId: 'review-1', decision: 'approved', note: undefined },
      expect.objectContaining({ onSuccess: expect.any(Function) }),
    );

    fireEvent.click(screen.getByRole('button', { name: 'Retry' }));
    expect(queryMocks.retry).toHaveBeenCalledWith({ runId: 'run-3' });

    fireEvent.click(screen.getAllByRole('button', { name: 'Open thread' })[0]);
    expect(routerMocks.navigate).toHaveBeenCalledWith('/chats/conv-1');
  });

  it('moves on to the next item when the one in hand is settled, then back to Today', () => {
    const waiting = run({});
    queryMocks.awaitingInput.mockReturnValue({ data: [waiting], isLoading: false });
    queryMocks.reviews.mockReturnValue({ data: [reviewItem], isLoading: false });
    const { rerender, container } = renderPage();
    const item = (id: string) => container.querySelector(`[data-queue-item="${id}"]`);

    screen.getByLabelText('Your answer').focus();
    queryMocks.awaitingInput.mockReturnValue({ data: [], isLoading: false });
    rerender(page());
    expect(item('review-1')).toHaveFocus();

    queryMocks.reviews.mockReturnValue({ data: [], isLoading: false });
    rerender(page());
    const back = screen.getByRole('button', { name: 'Back to Today' });
    expect(back).toHaveFocus();
    fireEvent.click(back);
    expect(routerMocks.navigate).toHaveBeenCalledWith('/schedule/today');
  });

  it('leaves focus alone when the list changes by itself', () => {
    queryMocks.awaitingInput.mockReturnValue({ data: [run({})], isLoading: false });
    queryMocks.reviews.mockReturnValue({ data: [reviewItem], isLoading: false });
    const { rerender } = renderPage();
    queryMocks.awaitingInput.mockReturnValue({ data: [], isLoading: false });
    rerender(page());
    expect(document.body).toHaveFocus();
  });

  it('opens at the item Today named', () => {
    queryMocks.awaitingInput.mockReturnValue({ data: [run({})], isLoading: false });
    queryMocks.reviews.mockReturnValue({ data: [reviewItem], isLoading: false });
    const { container } = renderPage('/attention?item=review-1');
    expect(container.querySelector('[data-queue-item="review-1"]')).toHaveFocus();
  });

  it('asks before a tool runs instead of offering a follow-up', () => {
    queryMocks.awaitingInput.mockReturnValue({
      data: [
        run({
          progress_message: 'Wants to use notes__read',
          pending_tool_call: {
            id: 'tcall-1',
            tool_name: 'notes__read',
            arguments: { path: 'a.md' },
          },
        }),
      ],
      isLoading: false,
    });
    renderPage();

    expect(screen.getByText('The agent wants to use read from notes.')).toBeInTheDocument();
    expect(screen.getByText(/"path": "a.md"/)).toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: 'Your answer' })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Allow' }));
    expect(queryMocks.decideTool).toHaveBeenCalledWith({
      runId: 'run-1',
      callId: 'tcall-1',
      decision: 'allow',
    });
  });

  it('lets an automation stop asking, right on its result card', () => {
    queryMocks.reviews.mockReturnValue({
      data: [
        {
          ...reviewItem,
          risk_level: 'low',
          metadata: {
            run_id: 'run-2',
            automation: {
              scheduled_job_id: 'sjob-1',
              title: 'Course notices digest',
              auto_approve_low_risk: false,
              offer_skip_review: true,
            },
          },
        },
      ],
      isLoading: false,
    });
    renderPage();
    expect(screen.getByText('Automation · Course notices digest')).toBeInTheDocument();
    const skip = screen.getByRole('checkbox', { name: "Don't ask next time" });
    expect(skip).not.toBeChecked();
    fireEvent.click(skip);
    expect(queryMocks.updateJob).toHaveBeenCalledWith({
      id: 'sjob-1',
      changes: { auto_approve_low_risk: true },
    });
    // The result on the card still needs this decision; the setting is for next time.
    expect(screen.getByRole('button', { name: 'Approve' })).toBeInTheDocument();
  });

  it('does not offer to stop asking until the server says two results went through untouched', () => {
    queryMocks.reviews.mockReturnValue({
      data: [
        {
          ...reviewItem,
          risk_level: 'low',
          metadata: {
            run_id: 'run-2',
            automation: {
              scheduled_job_id: 'sjob-1',
              title: 'Course notices digest',
              auto_approve_low_risk: false,
              offer_skip_review: false,
            },
          },
        },
      ],
      isLoading: false,
    });
    renderPage();
    expect(screen.getByText('Automation · Course notices digest')).toBeInTheDocument();
    expect(screen.queryByRole('checkbox', { name: "Don't ask next time" })).not.toBeInTheDocument();
  });

  it('keeps the log and the history as views of the same page', () => {
    renderPage();
    fireEvent.click(screen.getByRole('tab', { name: 'All runs' }));
    expect(screen.getByRole('region', { name: 'CLI sessions' })).toBeInTheDocument();
    expect(screen.getByLabelText('Run filters')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('tab', { name: 'Review history' }));
    expect(screen.getByLabelText('Review status filters')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Approved' })).toBeInTheDocument();

    fireEvent.click(screen.getByRole('tab', { name: /Needs you/ }));
    expect(screen.getByText('Nothing needs you right now.')).toBeInTheDocument();
    expect(routerMocks.navigate).not.toHaveBeenCalled();
  });
});
