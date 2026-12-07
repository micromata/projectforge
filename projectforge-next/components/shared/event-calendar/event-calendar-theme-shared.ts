import { cn } from "@/lib/utils";

// Pieces of the theme used by several of its parts (event-calendar-theme*.ts).

export const xxsTextClass = "text-[0.6875rem]/[1.090909]";

export const blockPointerResizerClass = "absolute hidden group-hover:block";
export const rowPointerResizerClass = `${blockPointerResizerClass} inset-y-0 w-2`;
export const columnPointerResizerClass = `${blockPointerResizerClass} inset-x-0 h-2`;

export const blockTouchResizerClass =
  "absolute size-2 border border-(--fc-event-color) bg-background rounded-full";
export const rowTouchResizerClass = `${blockTouchResizerClass} top-1/2 -mt-1`;
export const columnTouchResizerClass = `${blockTouchResizerClass} left-1/2 -ml-1`;

export const getDayClass = (info: {
  isMajor: boolean;
  isToday: boolean;
  isDisabled: boolean;
}) =>
  cn(
    "border",
    info.isMajor && "border-foreground/20",
    info.isDisabled
      ? "bg-foreground/3"
      : info.isToday && "not-print:bg-yellow-400/15 dark:bg-yellow-200/10"
  );

export const getSlotClass = (info: { isMinor: boolean }) =>
  cn("border", info.isMinor && "border-dotted");
