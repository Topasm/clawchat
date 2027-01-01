import { useState, useEffect, useCallback } from 'react';
import { useParams, useNavigate, useSearchParams } from 'react-router-dom';
import { useQueryClient } from '@tanstack/react-query';
import { useDebouncedPersist } from '../hooks/useDebouncedPersist';
import {
  useEventQuery,
  useUpdateEvent,
  useDeleteEvent,
  useDeleteEventOccurrence,
} from '../hooks/queries';
import { patchCachedEvent } from '../hooks/queries/eventCache';
import { eventOnDay } from '../utils/calendarUtils';
import { formatDateTime } from '../utils/formatters';
import type { EventResponse, EventUpdate } from '../types/api';
import { translateUi } from '../i18n';
function describeRecurrence(rule: string): string {
  const clean = rule.replace('RRULE:', '');
  const params = Object.fromEntries(clean.split(';').map((p) => p.split('=')));
  const freq = params.FREQ?.toLowerCase() ?? '';
  let desc =
    freq === 'daily'
      ? 'Every day'
      : freq === 'weekly'
        ? 'Every week'
        : freq === 'monthly'
          ? 'Every month'
          : freq === 'yearly'
            ? 'Every year'
            : `Every ${freq}`;
  if (params.BYDAY) desc += ` on ${params.BYDAY}`;
  if (params.COUNT) desc += `, ${params.COUNT} times`;
  if (params.UNTIL) desc += `, until ${params.UNTIL.slice(0, 8)}`;
  return desc;
}
export default function EventDetailPage() {
  const { eventId } = useParams<{
    eventId: string;
  }>();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [searchParams] = useSearchParams();
  const { data: stored, isLoading } = useEventQuery(eventId);
  const updateEventMutation = useUpdateEvent();
  const deleteEventMutation = useDeleteEvent();
  const deleteOccurrenceMutation = useDeleteEventOccurrence();
  const event = stored && eventOnDay(stored, searchParams.get('date'));
  const storedTitle = stored?.title;
  const [title, setTitle] = useState(event?.title ?? '');
  const [showDeleteMode, setShowDeleteMode] = useState(false);
  useEffect(() => {
    if (storedTitle !== undefined) setTitle(storedTitle);
  }, [storedTitle]);
  const serverUpdateEvent = useCallback(
    (id: string, data: EventUpdate) => {
      updateEventMutation.mutate({ id, data });
    },
    [updateEventMutation],
  );
  const localUpdateEvent = useCallback(
    (id: string, updates: EventUpdate) => {
      patchCachedEvent(queryClient, id, updates as Partial<EventResponse>);
    },
    [queryClient],
  );
  const persistField = useDebouncedPersist<EventUpdate>(
    eventId,
    serverUpdateEvent,
    localUpdateEvent,
  );
  const handleTitleChange = (val: string) => {
    setTitle(val);
    persistField({ title: val });
  };
  const handleDelete = async () => {
    if (!eventId) return;
    if (event?.recurrence_rule) {
      setShowDeleteMode(true);
      return;
    }
    deleteEventMutation.mutate(eventId);
    navigate('/schedule/today');
  };
  const handleDeleteMode = async (mode: 'this_only' | 'this_and_future' | 'all') => {
    if (!eventId || !event) return;
    setShowDeleteMode(false);
    if (mode === 'all') {
      deleteEventMutation.mutate(eventId);
    } else {
      const occDate =
        event.occurrence_date ?? new Date(event.start_time).toISOString().slice(0, 10);
      deleteOccurrenceMutation.mutate({ eventId, date: occDate, mode });
    }
    navigate('/schedule/today');
  };
  if (isLoading) return <div className="cc-detail" aria-busy="true" />;
  if (!event) {
    return (
      <div className="cc-detail">
        <div className="cc-page-header__subtitle">{translateUi('Event not found')}</div>
        <button
          type="button"
          className="cc-btn cc-btn--secondary cc-mt-16"
          onClick={() => navigate('/schedule/today')}
        >
          {translateUi('\n          Back to today\n        ')}
        </button>
      </div>
    );
  }
  return (
    <div className="cc-detail">
      <input
        className="cc-detail__title-input"
        value={title}
        readOnly={event.read_only}
        onChange={(e) => handleTitleChange(e.target.value)}
        placeholder={translateUi('Event title')}
      />

      {event.read_only && (
        <p className="cc-page-header__subtitle">
          {translateUi('From a connected calendar. Change it in that calendar.')}
        </p>
      )}

      <div className="cc-detail__field">
        <span className="cc-detail__field-label">{translateUi('Start')}</span>
        <div className="cc-detail__field-value">{formatDateTime(event.start_time)}</div>
      </div>

      {event.end_time && (
        <div className="cc-detail__field">
          <span className="cc-detail__field-label">{translateUi('End')}</span>
          <div className="cc-detail__field-value">{formatDateTime(event.end_time)}</div>
        </div>
      )}

      {event.recurrence_rule && (
        <div className="cc-detail__field">
          <span className="cc-detail__field-label">{translateUi('Repeats')}</span>
          <div className="cc-detail__field-value">{describeRecurrence(event.recurrence_rule)}</div>
        </div>
      )}

      {!event.read_only && (
        <button
          type="button"
          className="cc-btn cc-btn--danger cc-detail__delete-btn"
          onClick={handleDelete}
        >
          {translateUi('\n        Delete Event\n      ')}
        </button>
      )}

      {showDeleteMode && (
        <div className="cc-detail__delete-mode">
          <p className="cc-detail__field-label">
            {translateUi('This is a recurring event. Delete:')}
          </p>
          <button
            type="button"
            className="cc-btn cc-btn--secondary cc-mb-8"
            onClick={() => handleDeleteMode('this_only')}
          >
            {translateUi('\n            This occurrence only\n          ')}
          </button>
          <button
            type="button"
            className="cc-btn cc-btn--secondary cc-mb-8"
            onClick={() => handleDeleteMode('this_and_future')}
          >
            {translateUi('\n            This and future events\n          ')}
          </button>
          <button
            type="button"
            className="cc-btn cc-btn--danger"
            onClick={() => handleDeleteMode('all')}
          >
            {translateUi('\n            All events in series\n          ')}
          </button>
        </div>
      )}
    </div>
  );
}
