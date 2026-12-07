"use client";

import { useRef, type CSSProperties, type ReactNode } from "react";
import { HintTooltip } from "@/components/shared/hint-tooltip";
import { useFormatContext } from "@/hooks/use-format";
import { formatWeekdayShort, formatYearMonth } from "@/lib/format";
import { todayOf } from "@/lib/user-zone";
import { cn } from "@/lib/utils";
import { monthSpans } from "./absence-chart-model";
import { dayClassName, GRID_CELL, gridCell } from "./absence-chart-grid";
import type { ChartDay } from "./absence-chart-model";
import {
  DAY_COLUMN_MIN_WIDTH,
  type ChartDayWidth,
} from "./absence-chart-width";

/** The longest period printed with day numbers: a quarter, whose days are still 2–3mm wide on A4 landscape. */
const PRINT_NUMBERS_MAX_DAYS = 92;

/** Rows 1–2 (months, days) of the names' column. */
const STICKY_CORNER = {
  "--chart-row": "1 / 3",
  "--chart-col": "1 / 2",
} as CSSProperties;

/**
 * The grid of a vacation chart with its axis — the months in row 1, the days in row 2 — and the rows passed as
 * [children] from grid row 3 on (see AbsenceChartRow). Scrolls sideways with the names' column staying at the
 * left. Shared by the chart of the vacation form (VacationOverlapChart) and the team calendar
 * (VacationTeamChart).
 *
 * @param dayWidth The width of the day columns (see ChartWidth): `narrow` without the weekday, `fit` in
 * the width of the window without the day numbers either (the holiday's tooltip stays). Printed, the chart is
 * always laid out in the width of the page, whatever the width on screen: with small day numbers and without
 * weekdays up to a quarter, with the months only beyond (a year's days would be too narrow for a number).
 * @param role `img` (the form's chart, whose text alternative is the table of the substitutes' vacations below
 * it) or `group` for a chart that is its own text: the names and the labelled, focusable bars of the rows are
 * read, the axis is hidden from screen readers then (each bar names its dates).
 * @param rowCount The rows passed as [children] (grid rows 3 to `rowCount + 2`): today's red line runs from the
 * days' row down through all of them on the left edge of today's column, above the bars and below the names staying at the left.
 * @param stickyAxis The months and days stay at the top while the page scrolls down a long list of rows (the team
 * calendar). The rows' box scrolls sideways, which makes it a scroll container in both directions: a sticky axis
 * inside it would stick to that box, which never scrolls down — the page's <main> does. So the axis is a strip of its
 * own above the rows, sticky in <main>, and scrolled sideways with the rows. (Not the rows' box scrolling down as
 * well: nested scrolling fails on iOS, see PageShell.)
 */
export function AbsenceChartFrame({
  days,
  ariaLabel,
  dayWidth = "normal",
  role = "img",
  rowCount,
  stickyAxis = false,
  children,
}: {
  days: ChartDay[];
  ariaLabel: string;
  dayWidth?: ChartDayWidth;
  role?: "img" | "group";
  rowCount: number;
  stickyAxis?: boolean;
  children: ReactNode;
}) {
  const stripRef = useRef<HTMLDivElement>(null);
  const rowsRef = useRef<HTMLDivElement>(null);
  const axisHidden = role === "group" ? true : undefined;
  const ctx = useFormatContext();
  const columns = {
    "--chart-days": days.length,
    "--chart-day-width": DAY_COLUMN_MIN_WIDTH[dayWidth],
  } as CSSProperties;
  const fit = dayWidth === "fit";
  const weekday = dayWidth === "normal" || dayWidth === "wide";
  const printNumbers = days.length <= PRINT_NUMBERS_MAX_DAYS;
  // In the user's zone: near midnight another day than the machine's.
  const today = todayOf(ctx);
  const todayIndex = days.findIndex((day) => day.date === today);
  // The names' column has a fixed width (`--chart-names`): the month labels stop right beside it.
  // `fit`: as wide as the window, not as its content (the month labels clip their names then).
  // The same for the axis strip and the rows (stickyAxis): both grids get the same columns.
  const gridClassName = cn(
    "grid [--chart-names:7rem] [grid-template-columns:var(--chart-names)_repeat(var(--chart-days),minmax(var(--chart-day-width),1fr))] leading-tight sm:[--chart-names:10rem]",
    fit ? "w-full" : "min-w-max",
    weekday ? "text-xs" : "text-[10px]",
    // Not the variable: the screen's width is set inline, which no class overrides.
    "print:w-full print:min-w-0 print:text-[7px] print:[grid-template-columns:var(--chart-names)_repeat(var(--chart-days),minmax(0,1fr))]"
  );
  // Room beneath the rows for the scrollbar: an overlay one (macOS) is drawn over the content and would hide the
  // last row's bars. `fit` needs no scrolling at all: clipped, a rounding remainder of the columns would show a
  // scrollbar there, too.
  const scrollerClassName = cn(
    "print:overflow-visible print:pb-0",
    fit ? "overflow-x-clip" : "overflow-x-auto pb-3"
  );
  /** Today's red line on the left edge of today's column, over the grid rows [rows] (CSS `grid-row`). */
  const todayLine = (rows: string) =>
    todayIndex >= 0 && (
      <div
        aria-hidden
        data-testid="absence-chart-today"
        className="pointer-events-none z-[15] flex justify-start [grid-column:var(--chart-col)] [grid-row:var(--chart-row)]"
        style={
          {
            "--chart-row": rows,
            "--chart-col": `${todayIndex + 2} / ${todayIndex + 3}`,
          } as CSSProperties
        }
      >
        <div className="w-0.5 -translate-x-1/2 rounded-full bg-destructive" />
      </div>
    );
  const axis = (
    <>
      {/* The corner above the names, covering the months and days that scroll beneath it. */}
      <div
        aria-hidden={axisHidden}
        className={cn(GRID_CELL, "chart-panel-sticky sticky left-0 z-20")}
        style={STICKY_CORNER}
      />
      {monthSpans(days).map((span) => (
        <div
          key={span.month}
          aria-hidden={axisHidden}
          // `overflow-clip`, not `hidden`: clipping without becoming a scroll container of its own, so
          // the label inside still sticks to the chart's scrolling.
          className={cn(
            GRID_CELL,
            "overflow-clip text-ellipsis whitespace-nowrap border-b border-l text-xs font-medium"
          )}
          style={gridCell(1, span.first + 2, span.last + 2)}
        >
          {/* Stays beside the names while its month is in view; the next month pushes it away. */}
          <span className="sticky left-[var(--chart-names)] px-1">
            {formatYearMonth(span.month, ctx)}
          </span>
        </div>
      ))}
      {days.map((day, i) => (
        <HintTooltip key={day.date} text={day.holiday} plain>
          <div
            className={cn(
              GRID_CELL,
              "flex flex-col items-center border-b tabular-nums",
              dayClassName(day),
              (day.uncovered || i === todayIndex) &&
                "font-semibold text-destructive"
            )}
            style={gridCell(2, i + 2)}
            aria-hidden={axisHidden}
          >
            {/* Hidden, not left out, without the number: it keeps the row's height. */}
            <span
              className={cn(
                fit && "invisible",
                printNumbers ? "print:visible" : "print:invisible"
              )}
            >
              {Number(day.date.slice(8, 10))}
            </span>
            {weekday && (
              <span className="text-[9px] text-muted-foreground print:hidden">
                {formatWeekdayShort(day.date, ctx).slice(0, 2)}
              </span>
            )}
          </div>
        </HintTooltip>
      ))}
    </>
  );
  if (stickyAxis) {
    return (
      <div role={role} aria-label={ariaLabel}>
        {/* The axis: sticky in <main>, clipped and scrolled by the rows' box below (no scrollbar of its own).
            A sideways wheel or swipe over it scrolls the rows. Opaque, the rows pass beneath it. */}
        <div
          ref={stripRef}
          className="chart-panel-sticky sticky top-0 z-30 overflow-hidden print:static print:overflow-visible"
          onWheel={(event) => {
            if (rowsRef.current && event.deltaX !== 0) {
              rowsRef.current.scrollLeft += event.deltaX;
            }
          }}
        >
          <div className={gridClassName} style={columns}>
            {axis}
            {todayLine("2 / 3")}
          </div>
        </div>
        <div
          ref={rowsRef}
          className={scrollerClassName}
          onScroll={(event) => {
            if (stripRef.current) {
              stripRef.current.scrollLeft = event.currentTarget.scrollLeft;
            }
          }}
        >
          {/* Rows 1–2 stay empty here (no height): the rows keep their grid rows from 3 on. */}
          <div className={gridClassName} style={columns}>
            {children}
            {todayLine(`3 / ${rowCount + 3}`)}
          </div>
        </div>
      </div>
    );
  }
  return (
    <div className={scrollerClassName}>
      <div
        role={role}
        aria-label={ariaLabel}
        className={gridClassName}
        style={columns}
      >
        {axis}
        {children}
        {todayLine(`2 / ${rowCount + 3}`)}
      </div>
    </div>
  );
}
