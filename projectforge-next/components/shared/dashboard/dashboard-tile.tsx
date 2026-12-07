"use client";

import { useEffect, useRef, type ReactNode } from "react";
import { HugeiconsIcon } from "@hugeicons/react";
import { DragDropIcon } from "@hugeicons/core-free-icons";
import { useTranslations } from "next-intl";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { cn } from "@/lib/utils";
import { GRID_GAP, GRID_ROW_HEIGHT } from "./dashboard-geometry";
import type { ResolvedTile, TilePatch } from "./dashboard-layout";
import { DashboardTileMenu, type TileMoves } from "./dashboard-tile-menu";

/** Class of the drag handle; the grid starts a drag only there, so the chart's tooltips keep working. */
export const DRAG_HANDLE_CLASS = "pf-dashboard-drag-handle";

/**
 * Class a tile hands its chart: the chart fills the tile below its header, whatever size it is given. The
 * charts keep their own default height outside a dashboard.
 */
export const TILE_CHART_CLASS = "aspect-auto min-h-0 w-full flex-1";

/**
 * One tile of a ChartDashboard: a card filling its grid cell. In edit mode it shows a drag handle and the
 * tile menu; the resize handles are added by the grid. A tile of `fixedHeight` content isn't stretched but
 * reports the rows its content needs (`onMeasure`), so the grid sizes it to fit.
 */
export function DashboardTileCard({
  tile,
  title,
  fixedHeight,
  editing,
  draggable,
  moves,
  onChange,
  onMeasure,
  children,
}: {
  tile: ResolvedTile;
  title: ReactNode;
  fixedHeight?: boolean;
  editing: boolean;
  /** Whether the grid can be dragged at all (not when the tiles are stacked on a small screen). */
  draggable: boolean;
  moves: TileMoves;
  onChange: (patch: TilePatch) => void;
  onMeasure: (rows: number) => void;
  children: ReactNode;
}) {
  const t = useTranslations("dashboard");
  const ref = useRef<HTMLDivElement>(null);
  const report = useRef(onMeasure);
  useEffect(() => {
    report.current = onMeasure;
  }, [onMeasure]);

  useEffect(() => {
    const card = ref.current;
    if (!fixedHeight || !card) return;
    const observer = new ResizeObserver(() => {
      // A tile of h rows is h * row + (h - 1) * gap high.
      report.current(
        Math.max(
          1,
          Math.ceil(
            (card.offsetHeight + GRID_GAP) / (GRID_ROW_HEIGHT + GRID_GAP)
          )
        )
      );
    });
    observer.observe(card);
    return () => observer.disconnect();
  }, [fixedHeight]);

  return (
    <Card
      ref={ref}
      className={cn(
        // Not clipped: a chart's tooltip may be taller than its tile.
        "min-w-0 gap-2 overflow-visible",
        !fixedHeight && "h-full",
        editing && "ring-2 ring-primary/30"
      )}
    >
      <CardHeader className="flex items-center gap-2">
        {editing && draggable && (
          <button
            type="button"
            className={cn(
              DRAG_HANDLE_CLASS,
              "-ml-1 flex cursor-grab touch-none rounded-md bg-orange-500 p-1.5 text-white shadow-sm hover:bg-orange-600 active:cursor-grabbing"
            )}
            aria-label={t("dragHandle")}
            title={t("dragHandle")}
          >
            <HugeiconsIcon icon={DragDropIcon} size={18} />
          </button>
        )}
        <CardTitle className="flex-1 font-semibold">{title}</CardTitle>
        {editing && (
          <DashboardTileMenu
            tile={tile}
            fixedHeight={fixedHeight}
            sizeSteps={draggable}
            moves={moves}
            onChange={onChange}
          />
        )}
      </CardHeader>
      <CardContent className="flex min-h-0 flex-1 flex-col">
        {children}
      </CardContent>
    </Card>
  );
}
