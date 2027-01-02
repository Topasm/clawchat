import { create } from 'zustand';

interface TaskPaneListState {
  /** The open list's tasks in the order they are drawn, for the pane's ‹ ›. */
  taskIds: readonly string[];
  setTaskIds: (taskIds: readonly string[]) => void;
}

/** A list says what it shows; the pane beside it steps through the same order. */
export const useTaskPaneListStore = create<TaskPaneListState>()((set) => ({
  taskIds: [],
  setTaskIds: (taskIds) => set({ taskIds }),
}));
