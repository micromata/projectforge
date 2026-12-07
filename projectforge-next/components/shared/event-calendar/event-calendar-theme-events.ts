import type { CalendarOptions } from "@fullcalendar/react";
import { cn } from "@/lib/utils";
import {
  columnPointerResizerClass,
  columnTouchResizerClass,
  rowPointerResizerClass,
  rowTouchResizerClass,
  xxsTextClass,
} from "./event-calendar-theme-shared";

/** The theme's classes (and colours) of the events: abstract, background, list-item, block, row and column events. */
export const EVENT_CLASSES: CalendarOptions = {
  /* Abstract Event
      ----------------------------------------------------------------------------------------- */
  eventColor: "var(--primary)",
  eventContrastColor: "var(--primary-foreground)",
  eventClass: (info) =>
    cn(
      info.isSelected
        ? ["outline-3", info.isDragging ? "shadow-lg" : "shadow-md"]
        : "focus-visible:outline-3",
      "outline-ring/50"
    ),
  /* Background Event
      ----------------------------------------------------------------------------------------- */
  backgroundEventColor: "var(--chart-3)",
  backgroundEventClass:
    "not-print:bg-[color-mix(in_oklab,var(--fc-event-color)_10%,transparent)] print:border-1 print:border-(--fc-event-color)",
  backgroundEventTitleClass: (info) =>
    cn(
      "opacity-50 italic",
      info.isNarrow ? `p-0.5 ${xxsTextClass}` : "p-1.5 text-xs"
    ),
  /* List-Item Event
      ----------------------------------------------------------------------------------------- */
  listItemEventClass: "items-center",
  listItemEventBeforeClass: "border-(--fc-event-color) rounded-full",
  /* Block Event
      ----------------------------------------------------------------------------------------- */
  blockEventClass: (info) =>
    cn(
      "group relative border-transparent print:border-(--fc-event-color) bg-(--fc-event-color) print:bg-white",
      info.isDragging && !info.isSelected && "opacity-75"
    ),
  blockEventInnerClass: "text-(--fc-event-contrast-color) print:text-black",
  blockEventTimeClass: "whitespace-nowrap overflow-hidden shrink-1",
  blockEventTitleClass: "whitespace-nowrap overflow-hidden shrink-100",
  /* Row Event
      ----------------------------------------------------------------------------------------- */
  rowEventClass: (info) =>
    cn("mb-px border-y", info.isStart && "border-s", info.isEnd && "border-e"),
  rowEventBeforeClass: (info) =>
    cn(
      info.isStartResizable && [
        info.isSelected ? rowTouchResizerClass : rowPointerResizerClass,
        "-start-1",
      ]
    ),
  rowEventAfterClass: (info) =>
    cn(
      info.isEndResizable && [
        info.isSelected ? rowTouchResizerClass : rowPointerResizerClass,
        "-end-1",
      ]
    ),
  rowEventInnerClass: (info) =>
    cn("flex flex-row items-center", info.isNarrow ? xxsTextClass : "text-xs"),
  rowEventTimeClass: "font-bold",
  /* Column Event
      ----------------------------------------------------------------------------------------- */
  columnEventClass: (info) =>
    cn(
      "border-x ring ring-background",
      info.isStart && "border-t rounded-t-sm",
      info.isEnd && "mb-px border-b rounded-b-sm"
    ),
  columnEventBeforeClass: (info) =>
    cn(
      info.isStartResizable && [
        info.isSelected ? columnTouchResizerClass : columnPointerResizerClass,
        "-top-1",
      ]
    ),
  columnEventAfterClass: (info) =>
    cn(
      info.isEndResizable && [
        info.isSelected ? columnTouchResizerClass : columnPointerResizerClass,
        "-bottom-1",
      ]
    ),
  columnEventInnerClass: (info) =>
    cn(
      "flex",
      info.isShort ? "p-0.5 flex-row items-center gap-1" : "px-0.5 flex-col"
    ),
  columnEventTimeClass: (info) => cn(!info.isShort && "pt-0.5", xxsTextClass),
  columnEventTitleClass: (info) =>
    cn(
      !info.isShort && "py-0.5",
      info.isShort || info.isNarrow ? xxsTextClass : "text-xs"
    ),
};
