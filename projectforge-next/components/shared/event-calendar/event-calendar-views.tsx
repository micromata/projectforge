"use client";

/*
 * FullCalendar 7 themed with Tailwind classes on the shadcn tokens: the "classic" flavour of FullCalendar's shadcn
 * registry (`@fullcalendar/classic-event-calendar`, ui/event-calendar-views.tsx), copied rather than installed through
 * the CLI, which would also overwrite components/ui/button and tabs and pull in lucide. FullCalendar 7 has no stable
 * `fc-*` classes in its DOM any more: every part is styled through its `*Class` option, here and in the calendar's
 * own additions (components/features/calendar/calendar-classes.ts). The theme itself is event-calendar-theme.ts.
 */
import { useMemo } from "react";
import FullCalendar, { type CalendarOptions } from "@fullcalendar/react";
import "@fullcalendar/react/skeleton.css";
import { eventCalendarTheme } from "./event-calendar-theme";

export type EventCalendarViewProps = CalendarOptions &
  Required<Pick<CalendarOptions, "popoverCloseContent">>; // ensure callers define icons

/**
 * FullCalendar with the theme (a plugin, see eventCalendarTheme): a caller's `*Class` option is joined with the
 * theme's class of the same part, every other option overrides.
 */
export function EventCalendarViews({
  plugins,
  ...options
}: EventCalendarViewProps) {
  // A stable array, as every option: a new one per render makes FullCalendar update itself again.
  const allPlugins = useMemo(
    () => [...(plugins ?? []), eventCalendarTheme],
    [plugins]
  );
  return <FullCalendar {...options} plugins={allPlugins} />;
}
