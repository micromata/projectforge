/**
 * Pure FullCalendar configuration derived from the user's filter — no React, no i18n, so it is unit
 * tested (see `view-config.test.ts`). The i18n button labels and the click handlers are added on top in
 * `use-view-buttons.ts`.
 */

import { addMonths, parseISO, startOfMonth } from "date-fns";
import type { CalendarOptions } from "@fullcalendar/react";
import type { CalendarViewKey } from "@/lib/rs/calendar-types";

/** Longest range `POST /rs/calendar/events` serves before a `BadRequestException` (CalendarServicesRest). */
export const MAX_EVENT_RANGE_DAYS = 50;

const DAY_MS = 24 * 60 * 60 * 1000;
const MONTH_VIEWS: ReadonlySet<string> = new Set([
  "dayGridMonth",
  "dayGridWorkingMonth",
]);

function pad(value: number): string {
  return String(value).padStart(2, "0");
}

/** FullCalendar `slotDuration` for a grid size in minutes: 30 → "00:30:00", 60 → "01:00:00", 5 → "00:05:00". */
export function slotDuration(gridSize: number): string {
  const size =
    Number.isFinite(gridSize) && gridSize > 0 ? Math.trunc(gridSize) : 30;
  return `${pad(Math.floor(size / 60))}:${pad(size % 60)}:00`;
}

/** FullCalendar `scrollTime` for the first hour to show (clamped 0..23): 8 → "08:00:00". */
export function scrollTime(firstHour: number): string {
  const hour = Number.isFinite(firstHour)
    ? Math.min(23, Math.max(0, Math.trunc(firstHour)))
    : 8;
  return `${pad(hour)}:00:00`;
}

/**
 * The date FullCalendar should open at. In a month view `init.date` is the first *visible* day, which
 * belongs to the previous month whenever the month does not start on the week's first day — passing it
 * verbatim would open that previous month. Snap to the first of the intended month (the month after the
 * leading day), which is exactly what the legacy panel did.
 */
export function normalizeInitialDate(
  date: string | null | undefined,
  view: CalendarViewKey | null | undefined
): Date | undefined {
  if (!date) return undefined;
  const parsed = parseISO(date);
  if (Number.isNaN(parsed.getTime())) return undefined;
  if (view && MONTH_VIEWS.has(view) && parsed.getDate() !== 1) {
    return startOfMonth(addMonths(parsed, 1));
  }
  return parsed;
}

/**
 * Clamps a visible range's end so it never exceeds {@link MAX_EVENT_RANGE_DAYS} from its start — an
 * unusual `firstDay` combined with `listMonth` can otherwise span wider than `POST /events` accepts.
 */
export function clampVisibleEnd(start: Date, end: Date): Date {
  const maxEnd = new Date(start.getTime() + MAX_EVENT_RANGE_DAYS * DAY_MS);
  return end.getTime() > maxEnd.getTime() ? maxEnd : end;
}

/**
 * The view switch of the calendar's header (CalendarNavToolbar), one toggle group per span: the month views, the week
 * views, the day; the labels come from `use-view-buttons.ts`. The "new entry" button is not here: it lives in the page
 * header as the shared AddEntryButton (see CalendarPage), so it carries the same icon, tooltip and `N`/`+` shortcut as
 * every list page.
 */
export const TOOLBAR_VIEW_GROUPS: readonly (readonly CalendarViewKey[])[] = [
  ["dayGridMonth", "dayGridWorkingMonth", "listMonth"],
  ["timeGridWeek", "timeGridWorkingWeek", "dayGridWeek", "listWeek"],
  ["timeGridDay"],
];

/** Per-view labels for the header buttons (resolved from i18n in `use-view-buttons.ts`). */
export interface ViewLabels {
  month: string;
  week: string;
  day: string;
  /** The "5/7" working-days variant. */
  workDays: string;
  /** `dayGridWeek` — a week at a glance. */
  overview: string;
  /** The list views. */
  agenda: string;
}

/**
 * All-day event ordering by category (calendar weeks first, then birthdays, holidays, vacations, availabilities, then
 * the rest). Lower rank sorts higher in the all-day row. The categories are `FullCalendarEvent.Category`
 * strings, carried in each event's `extendedProps.category`.
 */
const ALL_DAY_CATEGORY_RANK: Readonly<Record<string, number>> = {
  "timesheet-stats": 0, // the "KW36: 40:00h" week header and the daily sums
  address: 1, // birthdays
  holiday: 2,
  vacation: 3,
  availability: 4,
};
/** Categories not in {@link ALL_DAY_CATEGORY_RANK} (teamEvent, calEvent, timesheet) sort after the ranked ones. */
const UNRANKED_CATEGORY = 100;

/**
 * The object FullCalendar's `eventOrder` comparator is actually handed: its internal seg-compare object,
 * not an `EventApi`. The event's `extendedProps` are spread onto it (so `category` is top-level) and
 * `allDay` arrives as a number (0/1). Typed loosely here because the public option types it as `EventApi`.
 */
interface EventOrderArg {
  allDay?: number;
  category?: string;
}

/**
 * Orders all-day events by {@link ALL_DAY_CATEGORY_RANK}. Returns 0 for timed events so their
 * chronological stacking in the time grid is untouched — used as the first `eventOrder` criterion,
 * with FullCalendar's own defaults ("start,-duration,allDay,title") following as tie-breaks.
 */
export function compareAllDayByCategory(
  a: EventOrderArg,
  b: EventOrderArg
): number {
  if (!a.allDay || !b.allDay) return 0;
  const rankA = ALL_DAY_CATEGORY_RANK[a.category ?? ""] ?? UNRANKED_CATEGORY;
  const rankB = ALL_DAY_CATEGORY_RANK[b.category ?? ""] ?? UNRANKED_CATEGORY;
  return rankA - rankB;
}

/**
 * FullCalendar's `eventOrder`: the category rank first (all-day events only), then FullCalendar's own
 * defaults as tie-breaks. Passing `eventOrder` replaces the built-in default entirely, so those fields
 * are repeated here. The cast bridges the loose runtime object (see {@link EventOrderArg}) to the
 * `EventApi`-typed public option.
 */
export const EVENT_ORDER = [
  compareAllDayByCategory,
  "start",
  "-duration",
  "allDay",
  "title",
] as unknown as CalendarOptions["eventOrder"];

/** The label of each view's button in the view switch (CalendarNavToolbar). */
export function viewButtonLabels(
  labels: ViewLabels
): Record<CalendarViewKey, string> {
  return {
    dayGridMonth: labels.month,
    dayGridWorkingMonth: labels.workDays,
    listMonth: labels.agenda,
    timeGridWeek: labels.week,
    timeGridWorkingWeek: labels.workDays,
    dayGridWeek: labels.overview,
    listWeek: labels.agenda,
    timeGridDay: labels.day,
  };
}

/** The column headers of the week and day views: weekday, day and month. */
const DAY_HEADER_FORMAT = {
  weekday: "short",
  day: "numeric",
  month: "numeric",
  omitCommas: true,
} as const;

/**
 * The `views` map, including the two weekend-less "working" variants the backend can send and
 * FullCalendar does not know out of the box. Time-grid views get their slot size and scroll position
 * from the current filter, month views drop the trailing empty week.
 */
export function buildViews(opts: {
  gridSize: number;
  firstHour: number;
  hour12?: boolean;
}): CalendarOptions["views"] {
  const timeGrid = {
    slotDuration: slotDuration(opts.gridSize),
    scrollTime: scrollTime(opts.firstHour),
    slotEventOverlap: false,
  };
  return {
    dayGrid: {
      titleFormat: { year: "numeric", month: "long", day: "2-digit" },
    },
    timeGrid: {
      titleFormat: { year: "numeric", month: "long", day: "2-digit" },
      // Weekday with day and month ("Mo. 19.10."), as FullCalendar 6 showed it; 7 shows the day only.
      dayHeaderFormat: DAY_HEADER_FORMAT,
      slotHeaderFormat: {
        hour: "2-digit",
        minute: "2-digit",
        hour12: opts.hour12,
      },
    },
    dayGridMonth: { fixedWeekCount: false },
    dayGridWorkingMonth: {
      type: "dayGridMonth",
      weekends: false,
      fixedWeekCount: false,
    },
    timeGridWeek: { ...timeGrid },
    timeGridWorkingWeek: {
      type: "timeGridWeek",
      weekends: false,
      ...timeGrid,
    },
    timeGridDay: { ...timeGrid },
    dayGridWeek: { dayHeaderFormat: DAY_HEADER_FORMAT },
    listMonth: {},
    listWeek: {},
  };
}
