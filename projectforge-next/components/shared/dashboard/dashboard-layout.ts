import type {
  DashboardTileHeight,
  DashboardTileLayout,
  DashboardTileWidth,
} from "@/lib/rs/ui-settings";
import {
  GRID_COLS,
  MAX_ROW,
  MAX_ROWS_HEIGHT,
  bottom,
  resolveCollisions,
} from "./dashboard-geometry";

/** The smallest tile that still shows a chart. */
export const MIN_TILE_W = 3;
export const MIN_TILE_H = 5;

/** What a page declares about one of its tiles; the user's layout overrides position, size and visibility. */
export interface DashboardTileDefaults {
  id: string;
  defaultWidth?: DashboardTileWidth;
  defaultHeight?: DashboardTileHeight;
}

/**
 * Rows the content of fixed-height tiles needs, as measured, by tile id. They replace the stored height of
 * such a tile everywhere (flowing, collisions), so the tiles below sit right under its content.
 */
export type MeasuredRows = Readonly<Record<string, number>>;

/** A tile as rendered: its place in the grid (`x, y, w, h` in grid units) and whether it is hidden. */
export interface ResolvedTile {
  id: string;
  x: number;
  y: number;
  w: number;
  h: number;
  hidden: boolean;
}

/** The fields of a tile an edit may change. */
export type TilePatch = Partial<Omit<ResolvedTile, "id">>;

/** Columns per width step of the tile menu (and of layouts stored before tiles could be placed freely). */
export const WIDTH_COLS: Record<DashboardTileWidth, number> = {
  third: 4,
  half: 6,
  twoThirds: 8,
  full: 12,
};
/** Rows per height step; M is about the height the charts had before they were placed freely. */
export const HEIGHT_ROWS: Record<DashboardTileHeight, number> = {
  S: 8,
  M: 11,
  L: 14,
};
export const TILE_WIDTHS = Object.keys(WIDTH_COLS) as DashboardTileWidth[];
export const TILE_HEIGHTS = Object.keys(HEIGHT_ROWS) as DashboardTileHeight[];

/**
 * The tiles in declared order with their place in the grid. A stored tile keeps its position; a tile stored
 * without one (a layout of before free placement) and a declared tile the layout doesn't know yet are flowed
 * into rows below the placed ones — the former in their stored order with their stored size steps, so such a
 * layout keeps its arrangement. Hidden tiles take no room in the flow. Stored ids the page no longer declares
 * are dropped, so tiles can come and go without a migration.
 */
export function resolveTiles(
  defaults: DashboardTileDefaults[],
  stored: DashboardTileLayout[] | undefined,
  measured: MeasuredRows = {}
): ResolvedTile[] {
  const byId = new Map(defaults.map((tile) => [tile.id, tile]));
  const placed = new Map<string, ResolvedTile>();
  const toFlow: { id: string; w: number; h: number; hidden: boolean }[] = [];
  const seen = new Set<string>();
  for (const entry of stored ?? []) {
    const tile = byId.get(entry.id);
    if (!tile || seen.has(entry.id)) continue;
    seen.add(entry.id);
    const hidden = entry.hidden === true;
    const position = validPosition(entry);
    if (position) {
      placed.set(entry.id, { id: entry.id, ...position, hidden });
    } else {
      toFlow.push({
        id: entry.id,
        w: widthCols(entry.width) ?? defaultW(tile),
        h: heightRows(entry.height) ?? defaultH(tile),
        hidden,
      });
    }
  }
  for (const tile of defaults) {
    if (seen.has(tile.id)) continue;
    toFlow.push({
      id: tile.id,
      w: defaultW(tile),
      h: defaultH(tile),
      hidden: false,
    });
  }
  for (const [id, tile] of placed) {
    if (measured[id]) placed.set(id, { ...tile, h: measured[id] });
  }
  // Flowing starts below everything visible placed, so it can't overlap a stored position.
  let x = 0;
  let y = bottom([...placed.values()].filter((tile) => !tile.hidden));
  let rowHeight = 0;
  for (const flowed of toFlow) {
    const tile = measured[flowed.id]
      ? { ...flowed, h: measured[flowed.id] }
      : flowed;
    if (tile.hidden) {
      // Kept aside; showing it again places it below the visible tiles (showTile).
      placed.set(tile.id, { ...tile, x: 0, y });
      continue;
    }
    if (x + tile.w > GRID_COLS) {
      x = 0;
      y += rowHeight;
      rowHeight = 0;
    }
    placed.set(tile.id, { ...tile, x, y });
    x += tile.w;
    rowHeight = Math.max(rowHeight, tile.h);
  }
  const result = defaults.map((tile) => placed.get(tile.id)!);
  return resolveCollisions(result);
}

/** Whether the tiles are exactly the defaults; then nothing needs to be stored (an empty layout). */
export function isDefaultLayout(
  defaults: DashboardTileDefaults[],
  tiles: ResolvedTile[],
  measured: MeasuredRows = {}
): boolean {
  const initial = resolveTiles(defaults, undefined, measured);
  return (
    initial.length === tiles.length &&
    initial.every((tile, index) => sameTile(tile, tiles[index]))
  );
}

/** Field by field: the key order of tiles differs between flowed and stored ones. */
function sameTile(a: ResolvedTile, b: ResolvedTile): boolean {
  return (
    a.id === b.id &&
    a.x === b.x &&
    a.y === b.y &&
    a.w === b.w &&
    a.h === b.h &&
    a.hidden === b.hidden
  );
}

/** The width/height step a size matches exactly, if any (for the radio items of the tile menu). */
export function widthStep(w: number): DashboardTileWidth | undefined {
  return TILE_WIDTHS.find((step) => WIDTH_COLS[step] === w);
}
export function heightStep(h: number): DashboardTileHeight | undefined {
  return TILE_HEIGHTS.find((step) => HEIGHT_ROWS[step] === h);
}

function validPosition(
  entry: DashboardTileLayout
): Pick<ResolvedTile, "x" | "y" | "w" | "h"> | undefined {
  const { x, y, w, h } = entry;
  if (![x, y, w, h].every((value) => Number.isInteger(value))) return undefined;
  const pos = { x: x!, y: y!, w: w!, h: h! };
  const valid =
    pos.x >= 0 &&
    pos.w >= 1 &&
    pos.x + pos.w <= GRID_COLS &&
    pos.y >= 0 &&
    pos.y <= MAX_ROW &&
    pos.h >= 1 &&
    pos.h <= MAX_ROWS_HEIGHT;
  return valid ? pos : undefined;
}

function widthCols(width: DashboardTileLayout["width"]): number | undefined {
  return width && Object.hasOwn(WIDTH_COLS, width)
    ? WIDTH_COLS[width]
    : undefined;
}

function heightRows(height: DashboardTileLayout["height"]): number | undefined {
  return height && Object.hasOwn(HEIGHT_ROWS, height)
    ? HEIGHT_ROWS[height]
    : undefined;
}

function defaultW(tile: DashboardTileDefaults): number {
  return WIDTH_COLS[tile.defaultWidth ?? "full"];
}

function defaultH(tile: DashboardTileDefaults): number {
  return HEIGHT_ROWS[tile.defaultHeight ?? "M"];
}
