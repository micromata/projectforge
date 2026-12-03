"use client";

import { useMemo, type ReactNode } from "react";
import ReactGridLayout, {
  noCompactor,
  useContainerWidth,
  type Layout,
  type LayoutItem,
} from "react-grid-layout";
import { cn } from "@/lib/utils";
import {
  GRID_COLS,
  GRID_GAP,
  GRID_ROW_HEIGHT,
  MAX_ROW,
  MAX_ROWS_HEIGHT,
  readingOrder,
} from "./dashboard-geometry";
import { MIN_TILE_H, MIN_TILE_W, type ResolvedTile } from "./dashboard-layout";
import { DRAG_HANDLE_CLASS } from "./dashboard-tile";

/** Below this width of the dashboard the tiles are stacked in reading order, one per row. */
const STACK_BELOW_PX = 768;

/**
 * The visible tiles of a ChartDashboard on the 12-column grid of react-grid-layout. Placed freely: nothing
 * moves up to close a gap (`noCompactor`), a tile dropped onto others pushes them aside. In edit mode a tile
 * is dragged by its handle and resized at its right edge, bottom edge or corner; a tile of fixed height only
 * in width. On a narrow screen the tiles are stacked and can't be dragged.
 */
export function DashboardGridLayout({
  tiles,
  fixedHeight,
  editing,
  renderTile,
  onArranged,
}: {
  /** The visible tiles, without overlaps. */
  tiles: ResolvedTile[];
  /** Ids of the tiles whose content has its own height. */
  fixedHeight: Set<string>;
  editing: boolean;
  renderTile: (tile: ResolvedTile, draggable: boolean) => ReactNode;
  /** The positions after the user dragged or resized a tile. */
  onArranged: (positions: Layout) => void;
}) {
  const { width, containerRef, mounted } = useContainerWidth();
  const stacked = width < STACK_BELOW_PX;
  const editable = editing && !stacked;

  const layout = useMemo<LayoutItem[]>(() => {
    if (stacked) {
      let y = 0;
      return readingOrder(tiles).map((tile) => {
        const item = { i: tile.id, x: 0, y, w: 1, h: tile.h };
        y += tile.h;
        return item;
      });
    }
    return tiles.map((tile) => {
      const fixed = fixedHeight.has(tile.id);
      return {
        i: tile.id,
        x: tile.x,
        y: tile.y,
        w: tile.w,
        h: tile.h,
        minW: Math.min(MIN_TILE_W, tile.w),
        minH: fixed ? tile.h : Math.min(MIN_TILE_H, tile.h),
        maxH: fixed ? tile.h : MAX_ROWS_HEIGHT,
        resizeHandles: fixed ? ["e"] : ["e", "s", "se"],
      };
    });
  }, [tiles, fixedHeight, stacked]);

  return (
    <div
      ref={containerRef}
      className={cn("pf-dashboard", editable && "pf-dashboard-editing")}
    >
      {mounted && (
        <ReactGridLayout
          className="pf-dashboard"
          width={width}
          layout={layout}
          gridConfig={{
            cols: stacked ? 1 : GRID_COLS,
            rowHeight: GRID_ROW_HEIGHT,
            margin: [GRID_GAP, GRID_GAP],
            containerPadding: [0, 0],
            // Nothing beyond the bounds the server stores (UISettingsRest.isValidPosition).
            maxRows: MAX_ROW + MAX_ROWS_HEIGHT,
          }}
          dragConfig={{
            enabled: editable,
            handle: `.${DRAG_HANDLE_CLASS}`,
            enableUserSelectHack: false,
          }}
          resizeConfig={{ enabled: editable, enableUserSelectHack: false }}
          compactor={noCompactor}
          onDragStop={(next) => onArranged(next)}
          onResizeStop={(next) => onArranged(next)}
        >
          {tiles.map((tile) => (
            <div key={tile.id}>{renderTile(tile, !stacked)}</div>
          ))}
        </ReactGridLayout>
      )}
    </div>
  );
}
