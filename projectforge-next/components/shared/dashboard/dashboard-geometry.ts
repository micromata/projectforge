import type { ResolvedTile } from "./dashboard-layout";

/** Columns of the dashboard grid (from `lg` up; below, the tiles are stacked). */
export const GRID_COLS = 12;
/** Height of one grid row and the gap between tiles, in pixels. */
export const GRID_ROW_HEIGHT = 32;
export const GRID_GAP = 16;
/** Bounds of a stored position, the same as the server's (`UISettingsRest`): last row, highest tile. */
export const MAX_ROW = 500;
export const MAX_ROWS_HEIGHT = 60;
/** The visible tiles from top to bottom, left to right: the order they are stacked in on small screens. */
export function readingOrder(tiles: ResolvedTile[]): ResolvedTile[] {
  return [...tiles].sort((a, b) => a.y - b.y || a.x - b.x);
}

/**
 * Moves overlapping visible tiles down until none overlaps: `first` (the tile just edited) keeps its place,
 * the others in reading order are pushed below what they collide with. Gaps stay — the dashboard is laid out
 * freely, nothing moves up on its own.
 */
export function resolveCollisions(
  tiles: ResolvedTile[],
  first?: string
): ResolvedTile[] {
  const visible = readingOrder(tiles.filter((tile) => !tile.hidden));
  const ordered = [
    ...visible.filter((tile) => tile.id === first),
    ...visible.filter((tile) => tile.id !== first),
  ];
  const settled: ResolvedTile[] = [];
  for (const tile of ordered) {
    let current = tile;
    let collider = settled.find((other) => overlaps(current, other));
    while (collider) {
      current = { ...current, y: collider.y + collider.h };
      collider = settled.find((other) => overlaps(current, other));
    }
    settled.push(current);
  }
  const byId = new Map(settled.map((tile) => [tile.id, tile]));
  return tiles.map((tile) => byId.get(tile.id) ?? tile);
}

export function overlaps(a: ResolvedTile, b: ResolvedTile): boolean {
  return (
    a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h
  );
}

/** Moves a tile to (x, y), keeping it inside the grid. */
export function place(tile: ResolvedTile, x: number, y: number): ResolvedTile {
  return { ...tile, x: clamp(x, 0, GRID_COLS - tile.w), y };
}

/** The first free row below the given tiles. */
export function bottom(tiles: { y: number; h: number }[]): number {
  return tiles.reduce((max, tile) => Math.max(max, tile.y + tile.h), 0);
}

export function clamp(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, value));
}
