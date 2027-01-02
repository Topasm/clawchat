import { useEffect, useMemo, useState } from 'react';
import {
  useProjectsQuery,
  useTaskExecutionTelemetryQuery,
  useTodosQuery,
  useToggleTodoComplete,
} from '../../hooks/queries';
import useProjectRootIds from '../../hooks/useProjectRootIds';
import useTaskFilters from '../../hooks/useTaskFilters';
import useLeavingRows from '../../hooks/useLeavingRows';
import { useOpenTask, useSelectedTaskId } from '../../hooks/useTaskPane';
import useNeedsYou from '../../hooks/useNeedsYou';
import { useTaskPaneListStore } from '../../stores/useTaskPaneListStore';
import { useModuleStore } from '../../stores/useModuleStore';
import TasksHeader, {
  matchesTasksStatusFilter,
  type TasksStatusFilter,
} from '../tasks/TasksHeader';
import TaskListView from './TaskListView';
import { ChevronRightIcon, PlusIcon } from '../shared/Icons';
import { useQuickCaptureStore } from '../../stores/useQuickCaptureStore';
import { translateUi } from '../../i18n';
import type { TodoResponse } from '../../types/api';
import { latestRunNotes } from '../../utils/taskTimeline';
import { isTaskTodo } from '../../utils/inboxState';
import useExperimentCompletionGate from '../../hooks/useExperimentCompletionGate';

interface TaskListPageProps {
  statusFilter: TasksStatusFilter;
  onStatusFilterChange: (filter: TasksStatusFilter) => void;
}

/** The list as given, with each task's steps moved directly under it. */
function withStepsUnderParents(todos: TodoResponse[]): TodoResponse[] {
  const todoById = new Map(todos.map((todo) => [todo.id, todo]));
  const childrenById = new Map<string, TodoResponse[]>();
  todos.forEach((todo) => {
    if (!todo.parent_id || !todoById.has(todo.parent_id)) return;
    childrenById.set(todo.parent_id, [...(childrenById.get(todo.parent_id) ?? []), todo]);
  });
  const ordered: TodoResponse[] = [];
  const visited = new Set<string>();
  const visit = (todo: TodoResponse) => {
    if (visited.has(todo.id)) return;
    visited.add(todo.id);
    ordered.push(todo);
    childrenById.get(todo.id)?.forEach(visit);
  };
  todos.filter((todo) => !todo.parent_id || !todoById.has(todo.parent_id)).forEach(visit);
  todos.forEach(visit); // retain malformed/cyclic records
  return ordered;
}

export default function TaskListPage({ statusFilter, onStatusFilterChange }: TaskListPageProps) {
  const openTask = useOpenTask();
  const selectedTaskId = useSelectedTaskId();
  const { data: todos = [] } = useTodosQuery();
  const filters = useModuleStore((state) => state.kanbanFilters);
  const { data: projects = [] } = useProjectsQuery();
  const { data: telemetry = [] } = useTaskExecutionTelemetryQuery();
  const projectRootIds = useProjectRootIds();
  const taskTodos = useMemo(
    () => todos.filter((todo) => isTaskTodo(todo) && !projectRootIds.has(todo.id)),
    [projectRootIds, todos],
  );
  const projectTitles = useMemo(
    () => new Map(projects.map((project) => [project.id, project.title])),
    [projects],
  );
  const telemetryByTaskId = useMemo(
    () => new Map(telemetry.map((entry) => [entry.task_id, entry])),
    [telemetry],
  );
  const scopedTodos = useMemo(
    () => taskTodos.filter((todo) => matchesTasksStatusFilter(todo.status, statusFilter)),
    [statusFilter, taskTodos],
  );
  const { rows, leavingIds } = useLeavingRows(scopedTodos, todos);
  const filteredTodos = useTaskFilters(rows, filters);
  const toggleTodo = useToggleTodoComplete();
  const { requestStatusChange, confirmationDialog } = useExperimentCompletionGate();
  const { taskIds: needsYouIds, runs } = useNeedsYou();
  const noteByTaskId = useMemo(() => latestRunNotes(runs), [runs]);
  const [closed, setClosed] = useState<ReadonlySet<string>>(new Set());
  const sections = useMemo(() => {
    const waiting = filteredTodos.filter((todo) => needsYouIds.has(todo.id));
    // One group needs no heading.
    if (waiting.length === 0 || waiting.length === filteredTodos.length) {
      return [{ id: 'all', label: null, todos: withStepsUnderParents(filteredTodos) }];
    }
    return [
      { id: 'needs-you', label: translateUi('Needs you'), todos: withStepsUnderParents(waiting) },
      {
        id: 'other',
        label: translateUi('Other tasks'),
        todos: withStepsUnderParents(filteredTodos.filter((todo) => !needsYouIds.has(todo.id))),
      },
    ];
  }, [filteredTodos, needsYouIds]);
  // The pane steps through what is on screen: a folded group is passed over.
  const setPaneList = useTaskPaneListStore((state) => state.setTaskIds);
  useEffect(() => {
    setPaneList(
      sections
        .filter((section) => !section.label || !closed.has(section.id))
        .flatMap((section) => section.todos.map((todo) => todo.id))
        .filter((id) => !leavingIds.has(id)),
    );
  }, [closed, leavingIds, sections, setPaneList]);
  useEffect(() => () => setPaneList([]), [setPaneList]);
  const toggleSection = (id: string) =>
    setClosed((current) => {
      const next = new Set(current);
      if (!next.delete(id)) next.add(id);
      return next;
    });
  const handleToggleTask = (taskId: string) => {
    const todo = todos.find((candidate) => candidate.id === taskId);
    if (!todo) return;
    const nextStatus = todo.status === 'completed' ? 'pending' : 'completed';
    requestStatusChange(todo, nextStatus, () =>
      toggleTodo.mutate({ id: taskId, currentStatus: todo.status }),
    );
  };

  return (
    <div>
      <TasksHeader statusFilter={statusFilter} onStatusFilterChange={onStatusFilterChange} />
      <button
        type="button"
        className="cc-task-add"
        onClick={() => useQuickCaptureStore.getState().open()}
      >
        <PlusIcon size={16} />
        {translateUi('Add a task…')}
      </button>
      {sections.map((section) => {
        const open = !closed.has(section.id);
        return (
          <section key={section.id} className="cc-task-section">
            {section.label && (
              <h2 className="cc-task-section__heading">
                <button
                  type="button"
                  className="cc-task-section__toggle"
                  aria-expanded={open}
                  onClick={() => toggleSection(section.id)}
                >
                  {section.label}
                  <span className="cc-task-section__count">
                    {section.todos.filter((todo) => !leavingIds.has(todo.id)).length}
                  </span>
                  <ChevronRightIcon
                    size={14}
                    className={`cc-section__chevron${open ? ' cc-section__chevron--open' : ''}`}
                  />
                </button>
              </h2>
            )}
            {(open || !section.label) && (
              <TaskListView
                todos={section.todos}
                allTodos={todos}
                projectTitles={projectTitles}
                telemetryByTaskId={telemetryByTaskId}
                noteByTaskId={noteByTaskId}
                selectedTaskId={selectedTaskId}
                leavingIds={leavingIds}
                onOpenTask={openTask}
                onToggleTask={handleToggleTask}
              />
            )}
          </section>
        );
      })}
      {confirmationDialog}
    </div>
  );
}
