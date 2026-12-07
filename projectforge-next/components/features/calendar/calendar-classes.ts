import type { CalendarOptions } from "@fullcalendar/react";

const HOUR_MS = 60 * 60 * 1000;

/**
 * The calendar's own classes on top of the theme (EventCalendarViews adds them to the theme's classes of the same
 * part):
 * - the legacy readability patches that make the semi-transparent event colours legible: a slight blur behind
 *   stacked time-grid events and bold time-grid titles;
 * - the alternate-hours banding of the time-grid views (the user's `alternateHoursBackground` setting): the first
 *   hour of every two-hour band is shaded, whatever the grid size, as the slot knows its own time. The colour is
 *   `--foreground`-derived, so it stays visible on a dark grid.
 *
 * - `pf-event-tinted` (globals.css) on the block of an event with the backend's tinted fill (see toEventInput), not
 *   on a list row;
 * - `pf-allday-divider` on the divider below the all-day row: the handle of useAllDayResizer.
 *
 * The availability and holiday classes the backend sets on an event (`classNames`) are styled in globals.css.
 */
export function calendarClasses({
  alternateHoursBackground,
}: {
  alternateHoursBackground?: boolean;
}): CalendarOptions {
  return {
    allDayDividerClass: "pf-allday-divider",
    blockEventClass: (info) =>
      info.event.extendedProps.tinted === true && "pf-event-tinted",
    columnEventClass: "backdrop-blur-[1px]",
    columnEventTitleClass: "font-semibold",
    slotLaneClass: (info) =>
      alternateHoursBackground &&
      info.time != null &&
      Math.floor(info.time.milliseconds / HOUR_MS) % 2 === 0 &&
      "bg-foreground/[0.03]",
  };
}
