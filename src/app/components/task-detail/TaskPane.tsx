import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { translateUi } from '../../i18n';
import { useToastStore } from '../../stores/useToastStore';
import ChatPanel from '../chat-panel/ChatPanel';
import { ChevronLeftIcon, ChevronRightIcon } from '../shared/Icons';
import { useTaskPaneListStore } from '../../stores/useTaskPaneListStore';
import TaskDetail from './TaskDetail';
import TaskMoreMenu, { type TaskMenuItem } from './TaskMoreMenu';

export type TaskPaneMode = 'task' | 'chat';

interface TaskPaneProps {
  taskId: string;
  mode: TaskPaneMode;
  onOpenTask: (taskId: string, options?: { replace?: boolean }) => void;
  /** Back from the conversation to the task itself. */
  onShowTask: () => void;
  onClose: () => void;
  /** The task is gone; defaults to closing. */
  onDeleted?: () => void;
  /** In chat mode: the same conversation the chat panel would show. */
  chat: {
    conversationId: string | null;
    onSetConversationId: (id: string | null) => void;
    title: string;
    subtitle?: string;
  };
}

/**
 * The right-hand pane on desktop: the task picked from a list, or the AI
 * conversation about it. The header steps through the list it was picked from;
 * the buttons that switch to AI and close the pane are the window's own, in
 * the corner they never leave. Escape closes it.
 */
export default function TaskPane({
  taskId,
  mode,
  onOpenTask,
  onShowTask,
  onClose,
  onDeleted = onClose,
  chat,
}: TaskPaneProps) {
  const navigate = useNavigate();
  const listed = useTaskPaneListStore((state) => state.taskIds);
  const position = listed.indexOf(taskId);
  const step = (offset: number) => onOpenTask(listed[position + offset], { replace: true });
  // In task mode the task's own ⋮ renders here, with the pane's entries first.
  const [menuSlot, setMenuSlot] = useState<HTMLElement | null>(null);

  useEffect(() => {
    const handler = (event: KeyboardEvent) => {
      if (event.key !== 'Escape' || event.defaultPrevented) return;
      // A dialog, the palette or an open menu owns Escape while it is up.
      if (document.querySelector('[role="dialog"], [cmdk-root], .cc-detail-pane [role="menu"]'))
        return;
      onClose();
    };
    window.addEventListener('keydown', handler);
    return () => window.removeEventListener('keydown', handler);
  }, [onClose]);

  const chatMenuItems: TaskMenuItem[] = [
    {
      label: translateUi('Open full chat view'),
      onSelect: () => navigate(chat.conversationId ? `/chats/${chat.conversationId}` : '/projects'),
    },
  ];
  const taskMenuItems: TaskMenuItem[] = [
    { label: translateUi('Open as page'), onSelect: () => navigate(`/tasks/${taskId}`) },
    {
      label: translateUi('Copy link'),
      onSelect: () => {
        navigator.clipboard
          .writeText(`${window.location.origin}/tasks/${taskId}`)
          .then(() => useToastStore.getState().addToast('info', translateUi('Link copied')))
          .catch(() => useToastStore.getState().addToast('error', translateUi('Failed')));
      },
    },
  ];

  return (
    <aside className="cc-detail-pane" aria-label={translateUi('Task pane')}>
      <div className="cc-detail-pane__header">
        {mode === 'chat' ? (
          <button type="button" className="cc-detail-pane__back" onClick={onShowTask}>
            <ChevronLeftIcon size={16} />
            {translateUi('Task')}
          </button>
        ) : (
          position >= 0 &&
          listed.length > 1 && (
            <div className="cc-detail-pane__steps">
              <span>
                {position + 1} / {listed.length}
              </span>
              <button
                type="button"
                className="cc-detail-pane__btn"
                aria-label={translateUi('Previous')}
                title={translateUi('Previous')}
                disabled={position === 0}
                onClick={() => step(-1)}
              >
                <ChevronLeftIcon size={16} />
              </button>
              <button
                type="button"
                className="cc-detail-pane__btn"
                aria-label={translateUi('Next')}
                title={translateUi('Next')}
                disabled={position === listed.length - 1}
                onClick={() => step(1)}
              >
                <ChevronRightIcon size={16} />
              </button>
            </div>
          )
        )}
        <span className="cc-detail-pane__spacer" />
        {mode === 'chat' ? <TaskMoreMenu items={chatMenuItems} /> : <span ref={setMenuSlot} />}
      </div>
      <div className="cc-detail-pane__body">
        {mode === 'task' ? (
          <TaskDetail
            key={taskId}
            taskId={taskId}
            onOpenTask={onOpenTask}
            onDeleted={onDeleted}
            menuSlot={menuSlot}
            extraMenuItems={taskMenuItems}
          />
        ) : (
          <ChatPanel
            isOpen
            variant="side"
            hideHeader
            conversationId={chat.conversationId}
            onToggle={onShowTask}
            onSetConversationId={chat.onSetConversationId}
            title={chat.title}
            subtitle={chat.subtitle}
          />
        )}
      </div>
    </aside>
  );
}
