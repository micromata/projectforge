import type { CalendarOptions } from "@fullcalendar/react";
import { cn } from "@/lib/utils";
import { xxsTextClass } from "./event-calendar-theme-shared";

const dayRowCommonClasses: CalendarOptions = {
  /* Day Row > List-Item Event
  ----------------------------------------------------------------------------------------------- */

  listItemEventClass: (info) =>
    cn(
      "mb-px p-px rounded-sm",
      info.isNarrow ? "mx-px" : "mx-0.5",
      info.isSelected
        ? ["bg-foreground/5", info.isDragging && "shadow-sm"]
        : "hover:bg-foreground/5"
    ),
  listItemEventBeforeClass: (info) =>
    cn("border-4", info.isNarrow ? "mx-px" : "mx-1"),
  listItemEventInnerClass: (info) =>
    cn(
      "flex flex-row items-center py-px gap-0.5",
      info.isNarrow ? xxsTextClass : "text-xs"
    ),
  listItemEventTimeClass: "px-px whitespace-nowrap overflow-hidden shrink-1",
  listItemEventTitleClass:
    "px-px font-bold whitespace-nowrap overflow-hidden shrink-100",

  /* Day Row > Row Event
  ----------------------------------------------------------------------------------------------- */

  rowEventClass: (info) =>
    cn(
      info.isStart && ["rounded-s-sm", info.isNarrow ? "ms-px" : "ms-0.5"],
      info.isEnd && ["rounded-e-sm", info.isNarrow ? "me-px" : "me-0.5"]
    ),
  rowEventInnerClass: "py-px gap-0.5",
  rowEventTimeClass: "px-px",
  rowEventTitleClass: "px-px",

  /* Day Row > More-Link
  ----------------------------------------------------------------------------------------------- */

  rowMoreLinkClass: (info) =>
    cn(
      "mb-px border rounded-sm hover:bg-foreground/5",
      info.isNarrow
        ? "mx-px border-primary"
        : "self-start mx-0.5 border-transparent"
    ),
  rowMoreLinkInnerClass: (info) =>
    cn("p-px", info.isNarrow ? xxsTextClass : "text-xs"),
};

/** The theme's view-specific classes. */
export const VIEW_CLASSES = {
  dayGrid: {
    ...dayRowCommonClasses,
    dayCellBottomClass: "min-h-px",
  },
  multiMonth: {
    ...dayRowCommonClasses,
    dayCellBottomClass: "min-h-px",
    tableClass: (info) => cn(info.multiMonthColumns > 1 && "border"),
  },
  timeGrid: {
    ...dayRowCommonClasses,
    dayCellBottomClass: "min-h-3",

    /* TimeGrid > Week Number Header
          ------------------------------------------------------------------------------------- */

    weekNumberHeaderClass: "items-center justify-end",
    weekNumberHeaderInnerClass: (info) =>
      cn("mx-1 my-0.5", info.isNarrow ? xxsTextClass : "text-sm"),

    /* TimeGrid > All-Day Header
          ------------------------------------------------------------------------------------- */

    allDayHeaderClass: "items-center justify-end",
    allDayHeaderInnerClass: (info) =>
      cn("mx-1 my-2 text-end", info.isNarrow ? xxsTextClass : "text-sm"),
    allDayDividerClass: "border-y pb-0.5 bg-foreground/5",

    /* TimeGrid > Slot Header
          ------------------------------------------------------------------------------------- */

    slotHeaderClass: "justify-end",
    slotHeaderInnerClass: (info) =>
      cn("mx-1 my-0.5", info.isNarrow ? xxsTextClass : "text-sm"),
    slotHeaderDividerClass: "border-e",

    /* TimeGrid > Now-Indicator
          ------------------------------------------------------------------------------------- */

    nowIndicatorHeaderClass:
      "start-0 -mt-[5px] border-y-[5px] border-y-transparent border-s-[6px] border-s-destructive",
    nowIndicatorLineClass: "border-t border-destructive",
  },
  list: {
    listDayClass: (info) => cn(!info.isLast && "border-b", "flex flex-col"),

    /* List-View > List-Item Event
          ------------------------------------------------------------------------------------- */

    listItemEventClass: (info) =>
      cn(
        "group border-t px-3 py-2 gap-3 hover:bg-muted/50",
        info.isInteractive && "focus-visible:bg-muted/50 -outline-offset-3"
      ),
    listItemEventBeforeClass: "border-5",
    listItemEventInnerClass: "[display:contents]",
    listItemEventTimeClass:
      "-order-1 shrink-0 w-1/2 max-w-50 whitespace-nowrap overflow-hidden text-ellipsis text-sm",
    listItemEventTitleClass: (info) =>
      cn(
        "grow min-w-0 whitespace-nowrap overflow-hidden text-sm",
        info.event.url && "group-hover:underline"
      ),

    /* No-Events Screen
          ------------------------------------------------------------------------------------- */

    noEventsClass: "bg-foreground/5 flex flex-col items-center justify-center",
    noEventsInnerClass: "sticky bottom-0 py-15",
  },
} satisfies CalendarOptions["views"];
