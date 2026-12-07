import {
  GRID_COLS,
  MAX_ROW,
  MAX_ROWS_HEIGHT,
  bottom,
  clamp,
  place,
  readingOrder,
  resolveCollisions,
} from "./dashboard-geometry";
import type { ResolvedTile, TilePatch } from "./dashboard-layout";

/* The edits of a dashboard in edit mode besides dragging and resizing (which the grid does itself). */

/**
 * Replaces the fields of tile `id` and pushes the visible tiles it now overlaps downwards. The edited tile
 * keeps its place; its position and size are cut to the bounds the server accepts.
 */
export function updateTile(
  tiles: ResolvedTile[],
  id: string,
  patch: TilePatch
): ResolvedTile[] {
  const next = tiles.map((tile) => {
    if (tile.id !== id) return tile;
    return bounded({ ...tile, ...patch });
  });
  return resolveCollisions(next, id);
}

/** Shows the hidden tile `id` again, below all visible tiles (its old place may be taken meanwhile). */
export function showTile(tiles: ResolvedTile[], id: string): ResolvedTile[] {
  const y = bottom(tiles.filter((tile) => !tile.hidden));
  return updateTile(tiles, id, { hidden: false, x: 0, y });
}

/**
 * Swaps tile `id` with its neighbour in reading order (top to bottom, left to right): the keyboard
 * alternative to dragging. `direction` -1 is the previous tile, 1 the next one.
 */
export function swapWithNeighbour(
  tiles: ResolvedTile[],
  id: string,
  direction: -1 | 1
): ResolvedTile[] {
  const order = readingOrder(tiles.filter((tile) => !tile.hidden));
  const index = order.findIndex((tile) => tile.id === id);
  const other = order[index + direction];
  if (index < 0 || !other) return tiles;
  const self = order[index];
  const moved = tiles.map((tile) => {
    if (tile.id === self.id) return place(tile, other.x, other.y);
    if (tile.id === other.id) return place(tile, self.x, self.y);
    return tile;
  });
  return resolveCollisions(moved, id);
}

/**
 * Takes the positions the grid reports after a drag or resize (its heights of fixed-height tiles are the
 * measured ones, as in the resolved tiles). Tiles the grid doesn't show (hidden) stay as they are.
 */
export function applyArranged(
  tiles: ResolvedTile[],
  positions: readonly {
    i: string;
    x: number;
    y: number;
    w: number;
    h: number;
  }[]
): ResolvedTile[] {
  const byId = new Map(positions.map((item) => [item.i, item]));
  const next = tiles.map((tile) => {
    const item = byId.get(tile.id);
    if (!item || tile.hidden) return tile;
    return bounded({ ...tile, x: item.x, y: item.y, w: item.w, h: item.h });
  });
  return resolveCollisions(next);
}

/** A tile inside the bounds of a stored position, so the server keeps it (`UISettingsRest.isValidPosition`). */
function bounded(tile: ResolvedTile): ResolvedTile {
  const w = clamp(tile.w, 1, GRID_COLS);
  return {
    ...tile,
    w,
    x: clamp(tile.x, 0, GRID_COLS - w),
    y: clamp(tile.y, 0, MAX_ROW),
    h: clamp(tile.h, 1, MAX_ROWS_HEIGHT),
  };
}
