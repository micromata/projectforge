"use client";

import { Progress } from "@/components/ui/progress";
import { HintTooltip } from "@/components/shared/hint-tooltip";
import { useFormatContext } from "@/hooks/use-format";
import { cn } from "@/lib/utils";
import { formatHours, formatShare } from "./dashboard-format";

export interface RankedBar {
  key: string;
  label: string;
  millis: number;
  /** Muted, e.g. "others" or "none". */
  muted?: boolean;
  /** Narrows the list's filter to this bar; absent for a bar that can't be filtered by. */
  onClick?: () => void;
}

/**
 * Booked time as a ranked list of horizontal bars: the label, a bar relative to the largest value, the hours and the
 * share of the total. Plain markup rather than a chart: it scrolls within its tile however many rows there are, every
 * label stays readable, and a clickable row is a real button.
 */
export function RankedBars({
  bars,
  total,
  className,
  clickHint,
}: {
  bars: RankedBar[];
  /** What the shares are of. */
  total: number;
  /** The tile's height (see ChartDashboard). */
  className?: string;
  /** The tooltip of a clickable row, below its full label. */
  clickHint?: string;
}) {
  const ctx = useFormatContext();
  const max = Math.max(...bars.map((bar) => bar.millis), 1);
  return (
    <ul className={cn("overflow-auto pr-1 text-sm", className)}>
      {bars.map((bar) => {
        const content = (
          <>
            <span
              className={cn(
                "w-40 shrink-0 truncate @max-md:w-28",
                bar.muted && "italic text-muted-foreground"
              )}
            >
              {bar.label}
            </span>
            <Progress
              value={bar.millis > 0 ? Math.max(1, (100 * bar.millis) / max) : 0}
              aria-hidden
              className={cn(
                "h-3 min-w-8 flex-1",
                bar.muted &&
                  "[&_[data-slot=progress-indicator]]:bg-muted-foreground/50"
              )}
            />
            <span className="w-20 shrink-0 text-right tabular-nums">
              {formatHours(bar.millis, ctx)}
            </span>
            <span className="w-12 shrink-0 text-right tabular-nums text-muted-foreground">
              {formatShare(bar.millis, total, ctx)}
            </span>
          </>
        );
        return (
          <li key={bar.key}>
            {bar.onClick ? (
              <HintTooltip title={bar.label} text={clickHint}>
                <button
                  type="button"
                  onClick={bar.onClick}
                  className="flex w-full items-center gap-2 rounded px-1 py-1 text-left hover:bg-muted focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                >
                  {content}
                </button>
              </HintTooltip>
            ) : (
              <HintTooltip text={bar.label} openOnTap>
                <div className="flex items-center gap-2 px-1 py-1">
                  {content}
                </div>
              </HintTooltip>
            )}
          </li>
        );
      })}
    </ul>
  );
}
