import type { CalendarOptions, PluginInput } from "@fullcalendar/react";
import { cn } from "@/lib/utils";
import {
  getDayClass,
  getSlotClass,
  xxsTextClass,
} from "./event-calendar-theme-shared";
import { EVENT_CLASSES } from "./event-calendar-theme-events";
import { VIEW_CLASSES } from "./event-calendar-theme-views";

/** The theme's classes of the grid: more-links, day headers and cells, popover, lanes, list days, months, tables. */
const GRID_CLASSES: CalendarOptions = {
  /* More-Link
      ----------------------------------------------------------------------------------------- */
  moreLinkClass: "focus-visible:outline-3 outline-ring/50",
  moreLinkInnerClass: "whitespace-nowrap overflow-hidden",
  columnMoreLinkClass:
    "mb-px rounded-sm border border-transparent print:border-black bg-[color-mix(in_oklab,var(--foreground)_10%,var(--background))] hover:bg-[color-mix(in_oklab,var(--foreground)_13%,var(--background))] print:bg-white ring ring-background",
  columnMoreLinkInnerClass: (info) =>
    cn("p-0.5", info.isNarrow ? xxsTextClass : "text-xs"),
  /* Day Header
      ----------------------------------------------------------------------------------------- */
  dayHeaderAlign: (info) => (info.inPopover ? "start" : "center"),
  dayHeaderClass: (info) =>
    cn(
      "justify-center",
      info.isDisabled && "bg-foreground/3",
      info.inPopover
        ? "border-b bg-foreground/5"
        : ["border", info.isMajor && "border-foreground/20"]
    ),
  dayHeaderInnerClass: (info) =>
    cn("mx-1 my-0.5 flex flex-col", info.isNarrow ? xxsTextClass : "text-sm"),
  dayHeaderDividerClass: "border-b",
  /* Day Cell
      ----------------------------------------------------------------------------------------- */
  dayCellClass: getDayClass,
  dayCellTopClass: (info) =>
    cn(info.isNarrow ? "min-h-px" : "min-h-0.5", "flex flex-row justify-end"),
  dayCellTopInnerClass: (info) =>
    cn(
      "mx-1 whitespace-nowrap",
      info.isNarrow ? `my-0.5 ${xxsTextClass}` : "my-1 text-sm",
      info.isOther && "text-muted-foreground",
      info.monthText && "font-bold"
    ),
  dayCellInnerClass: (info) => cn(info.inPopover && "p-2"),
  /* Popover
      ----------------------------------------------------------------------------------------- */
  popoverClass:
    "border rounded-md overflow-hidden shadow-lg m-1 bg-popover text-popover-foreground [--fc-popover-z:50] pointer-events-auto min-w-55",
  popoverCloseClass:
    "group absolute top-0.5 end-0.5 focus-visible:outline-3 outline-ring/50",
  /* Lane
      ----------------------------------------------------------------------------------------- */
  dayLaneClass: getDayClass,
  dayLaneInnerClass: (info) =>
    info.isStack ? "m-1" : info.isNarrow ? "mx-px" : "ms-0.5 me-[2.5%]",
  slotLaneClass: getSlotClass,
  /* List Day
      ----------------------------------------------------------------------------------------- */
  listDayHeaderClass:
    "-mb-px border-b bg-muted flex flex-row items-center justify-between",
  listDayHeaderInnerClass: "px-3 py-2 text-sm font-bold",
  /* Single Month (in Multi-Month)
      ----------------------------------------------------------------------------------------- */
  singleMonthClass: (info) =>
    cn(
      info.multiMonthColumns > 1 && "m-4",
      info.multiMonthColumns === 1 && !info.isLast && "border-b"
    ),
  singleMonthHeaderClass: (info) =>
    cn(
      info.multiMonthColumns > 1 ? "pb-4" : "py-2 border-b bg-background",
      "items-center"
    ),
  singleMonthHeaderInnerClass: "text-base font-bold",
  /* Misc Table
      ----------------------------------------------------------------------------------------- */
  tableHeaderClass: "bg-background",
  fillerClass: "border opacity-50",
  dayHeaderRowClass: "border",
  dayRowClass: "border",
  slotHeaderRowClass: "border",
  slotHeaderClass: getSlotClass,
  /* Misc Content
      ----------------------------------------------------------------------------------------- */
  navLinkClass:
    "hover:underline focus-visible:outline-3 -outline-offset-3 outline-ring/50",
  inlineWeekNumberClass: (info) =>
    cn(
      "absolute top-0 start-0 rounded-ee-sm p-0.5 text-center text-muted-foreground bg-foreground/5",
      info.isNarrow ? xxsTextClass : "text-sm"
    ),
  nonBusinessHoursClass: "bg-foreground/3",
  highlightClass: "bg-chart-1/20",
  /* View-Specific Options
      ----------------------------------------------------------------------------------------- */
};

/**
 * The theme as a FullCalendar plugin: its options are defaults, so FullCalendar joins a caller's `*Class` option with
 * the theme's of the same part (top level and per view type) instead of replacing it, as its own themes do.
 */
export const eventCalendarTheme: PluginInput = {
  name: "pf-event-calendar-theme",
  optionDefaults: { ...EVENT_CLASSES, ...GRID_CLASSES },
  // Per view type at the plugin, not inside optionDefaults: there FullCalendar takes them as defaults of the view
  // types, joined with a caller's classes of the same view (as its own themes do).
  views: VIEW_CLASSES,
};
