import type { EventResponse, TodoResponse } from '../types/api';
import { getAppLanguage, translateUi } from '../i18n';
import { isTerminalTaskStatus } from './taskStatus';

const DAY_NAMES = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];
const KO_DAY_NAMES = ['일', '월', '화', '수', '목', '금', '토'];
export const MONTH_NAMES = [
  'January',
  'February',
  'March',
  'April',
  'May',
  'June',
  'July',
  'August',
  'September',
  'October',
  'November',
  'December',
];

export const WEEK_START_HOUR = 7;

export const MAX_VISIBLE_PILLS = 3;

export function isSameDay(a: Date, b: Date): boolean {
  return (
    a.getFullYear() === b.getFullYear() &&
    a.getMonth() === b.getMonth() &&
    a.getDate() === b.getDate()
  );
}

export function toDateKey(d: Date): string {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}

/**
 * The query the server needs to bucket by this device's calendar day: the local
 * date and the UTC offset. Without them the server would use its own clock and
 * "today" would be yesterday until 09:00 KST.
 */
export function localDayQuery(now: Date = new Date()): {
  date: string;
  utc_offset_minutes: number;
} {
  return { date: toDateKey(now), utc_offset_minutes: -now.getTimezoneOffset() };
}

/** Weekday names from Sunday, in the app's language ("일", "월" / "Sun", "Mon"). */
export function dayNames(): string[] {
  return getAppLanguage() === 'ko' ? KO_DAY_NAMES : DAY_NAMES;
}

/** "2030년 3월" / "March 2030". */
export function formatMonthLabel(year: number, month: number): string {
  if (getAppLanguage() === 'ko') return `${year}년 ${month + 1}월`;
  return `${MONTH_NAMES[month]} ${year}`;
}

/** The week from [weekStart]: "2030년 3월 10일 – 16일" / "March 10 - 16, 2030". */
export function formatWeekLabel(weekStart: Date): string {
  const end = new Date(weekStart);
  end.setDate(end.getDate() + 6);
  const sameMonth = weekStart.getMonth() === end.getMonth();
  if (getAppLanguage() === 'ko') {
    const from = `${weekStart.getFullYear()}년 ${weekStart.getMonth() + 1}월 ${weekStart.getDate()}일`;
    if (sameMonth) return `${from} – ${end.getDate()}일`;
    const toYear = end.getFullYear() === weekStart.getFullYear() ? '' : `${end.getFullYear()}년 `;
    return `${from} – ${toYear}${end.getMonth() + 1}월 ${end.getDate()}일`;
  }
  if (sameMonth) {
    return `${MONTH_NAMES[weekStart.getMonth()]} ${weekStart.getDate()} - ${end.getDate()}, ${weekStart.getFullYear()}`;
  }
  return `${MONTH_NAMES[weekStart.getMonth()].slice(0, 3)} ${weekStart.getDate()} - ${MONTH_NAMES[end.getMonth()].slice(0, 3)} ${end.getDate()}, ${end.getFullYear()}`;
}

/** Get the start of the week (Sunday) for a given date. */
export function startOfWeek(d: Date): Date {
  const out = new Date(d);
  out.setDate(out.getDate() - out.getDay());
  out.setHours(0, 0, 0, 0);
  return out;
}

/** The last moment of the week view's week (Saturday 23:59:59.999) that holds `d`. */
export function endOfWeek(d: Date): Date {
  const out = startOfWeek(d);
  out.setDate(out.getDate() + 7);
  out.setMilliseconds(-1);
  return out;
}

/**
 * "This week" as the week view draws it: from now to Saturday night. Today's
 * "Due this week" line counts with this, so what it promises is what the
 * week view shows when it opens.
 */
export function isDueThisWeek(dueDate: string, now: Date = new Date()): boolean {
  const due = new Date(dueDate).getTime();
  return !Number.isNaN(due) && due > now.getTime() && due <= endOfWeek(now).getTime();
}

/** Build an array of dates for the month grid (includes leading/trailing days). */
export function getMonthGrid(year: number, month: number): Date[] {
  const first = new Date(year, month, 1);
  const startDay = first.getDay(); // 0=Sun
  const start = new Date(first);
  start.setDate(start.getDate() - startDay);

  const dates: Date[] = [];
  // Always show 6 rows (42 cells) to keep grid stable
  for (let i = 0; i < 42; i++) {
    const d = new Date(start);
    d.setDate(d.getDate() + i);
    dates.push(d);
  }
  return dates;
}

/** Build array of 7 dates for a week starting from `weekStart`. */
export function getWeekDates(weekStart: Date): Date[] {
  const dates: Date[] = [];
  for (let i = 0; i < 7; i++) {
    const d = new Date(weekStart);
    d.setDate(d.getDate() + i);
    dates.push(d);
  }
  return dates;
}

/**
 * Where an event opens. Repeats share their series' id, so a repeat also
 * carries the day it stands for; deleting "this occurrence" needs it.
 */
export function eventPath(event: EventResponse): string {
  const day = event.is_occurrence ? event.occurrence_date : null;
  return day ? `/events/${event.id}?date=${day}` : `/events/${event.id}`;
}

/**
 * A stored series as it looks on one of its days (`occurrence_date`, which the
 * server counts in UTC). Anything but a date leaves the event as it is.
 */
export function eventOnDay(event: EventResponse, day: string | null): EventResponse {
  if (!day || !event.recurrence_rule || !/^\d{4}-\d{2}-\d{2}$/.test(day)) return event;
  const start = new Date(event.start_time);
  const shift = Date.parse(day) - Date.parse(start.toISOString().slice(0, 10));
  if (!shift) return event;
  const move = (moment: string) => new Date(Date.parse(moment) + shift).toISOString();
  return {
    ...event,
    start_time: move(event.start_time),
    end_time: event.end_time ? move(event.end_time) : event.end_time,
    is_occurrence: true,
    occurrence_date: day,
  };
}

/** Index events by date key for fast lookup. */
export function indexEventsByDate(events: EventResponse[]): Map<string, EventResponse[]> {
  const map = new Map<string, EventResponse[]>();
  for (const ev of events) {
    const d = new Date(ev.start_time);
    const key = toDateKey(d);
    if (!map.has(key)) map.set(key, []);
    map.get(key)!.push(ev);
  }
  // Sort each bucket by start_time
  for (const bucket of map.values()) {
    bucket.sort((a, b) => new Date(a.start_time).getTime() - new Date(b.start_time).getTime());
  }
  return map;
}

/** Compact time display for pills. */
export function pillTime(ev: EventResponse): string {
  if (ev.is_all_day) return translateUi('All day');
  const d = new Date(ev.start_time);
  const h = d.getHours();
  const m = d.getMinutes();
  const suffix = h >= 12 ? 'p' : 'a';
  const h12 = h === 0 ? 12 : h > 12 ? h - 12 : h;
  return m === 0 ? `${h12}${suffix}` : `${h12}:${String(m).padStart(2, '0')}${suffix}`;
}

export interface CalendarTaskSegment {
  todo: TodoResponse;
  /** The due date has passed. */
  isOverdue: boolean;
}

function startOfDay(date: Date): Date {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate());
}

/**
 * Put every open task with a due date on the day it is due.
 *
 * A task used to run as a bar from today through its due date. On a calendar
 * that reads as a multi-day event, and a month of them left rows of unlabelled
 * bars, so a deadline is marked once, on its day.
 */
export function indexTasksByDate(
  todos: TodoResponse[],
  today: Date,
): Map<string, CalendarTaskSegment[]> {
  const map = new Map<string, CalendarTaskSegment[]>();
  const todayStart = startOfDay(today);

  for (const todo of todos) {
    if (!todo.due_date || isTerminalTaskStatus(todo.status)) continue;
    const due = new Date(todo.due_date);
    if (Number.isNaN(due.getTime())) continue;

    const key = toDateKey(due);
    if (!map.has(key)) map.set(key, []);
    map.get(key)!.push({ todo, isOverdue: startOfDay(due).getTime() < todayStart.getTime() });
  }

  // Soonest deadline first, so the most urgent task stays visible when a day
  // holds more than the cell can show.
  for (const bucket of map.values()) {
    bucket.sort((a, b) => {
      const byDue = new Date(a.todo.due_date!).getTime() - new Date(b.todo.due_date!).getTime();
      return byDue !== 0 ? byDue : a.todo.title.localeCompare(b.todo.title);
    });
  }
  return map;
}
