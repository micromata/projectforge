import { describe, expect, it } from "vitest";
import {
  applyArranged,
  showTile,
  swapWithNeighbour,
  updateTile,
} from "./dashboard-edits";
import {
  isDefaultLayout,
  resolveTiles,
  type DashboardTileDefaults,
  type ResolvedTile,
} from "./dashboard-layout";

const DEFAULTS: DashboardTileDefaults[] = [
  { id: "a", defaultWidth: "half" },
  { id: "b", defaultWidth: "half", defaultHeight: "S" },
  { id: "c" },
];

const pos = (tile: ResolvedTile) => [tile.x, tile.y, tile.w, tile.h];

describe("resolveTiles", () => {
  it("flows the defaults into rows", () => {
    const tiles = resolveTiles(DEFAULTS, undefined);
    expect(tiles).toEqual([
      { id: "a", x: 0, y: 0, w: 6, h: 11, hidden: false },
      { id: "b", x: 6, y: 0, w: 6, h: 8, hidden: false },
      // The row is as high as its highest tile.
      { id: "c", x: 0, y: 11, w: 12, h: 11, hidden: false },
    ]);
  });

  it("keeps stored positions, drops unknown ids and places new tiles below", () => {
    const tiles = resolveTiles(DEFAULTS, [
      { id: "b", x: 4, y: 2, w: 8, h: 6, hidden: true },
      { id: "gone", x: 0, y: 0, w: 4, h: 4 },
      { id: "a", x: 0, y: 10, w: 4, h: 5 },
      { id: "a", x: 8, y: 0, w: 4, h: 5 }, // duplicate
    ]);
    // Declared order, whatever the stored one.
    expect(tiles.map((tile) => tile.id)).toEqual(["a", "b", "c"]);
    expect(pos(tiles[0])).toEqual([0, 10, 4, 5]);
    expect(tiles[1]).toMatchObject({ x: 4, y: 2, w: 8, h: 6, hidden: true });
    // New tile c starts below everything stored.
    expect(pos(tiles[2])).toEqual([0, 15, 12, 11]);
  });

  it("converts a layout of before free placement in its stored order and sizes", () => {
    const tiles = resolveTiles(DEFAULTS, [
      { id: "c", width: "third", height: "L" },
      { id: "a", width: "twoThirds" },
      { id: "b", width: "full", height: "S" },
    ]);
    const byId = Object.fromEntries(tiles.map((tile) => [tile.id, pos(tile)]));
    expect(byId.c).toEqual([0, 0, 4, 14]);
    expect(byId.a).toEqual([4, 0, 8, 11]);
    expect(byId.b).toEqual([0, 14, 12, 8]);
  });

  it("ignores positions outside the grid and unknown sizes", () => {
    const [a] = resolveTiles(DEFAULTS, [
      // Values of a newer or tampered client.
      { id: "a", x: 8, y: 0, w: 6, h: 4, width: "toString" as never },
    ]);
    expect(pos(a)).toEqual([0, 0, 6, 11]);
  });

  it("pushes overlapping stored tiles down", () => {
    const tiles = resolveTiles(DEFAULTS, [
      { id: "a", x: 0, y: 0, w: 6, h: 10 },
      { id: "b", x: 3, y: 4, w: 6, h: 8 },
      { id: "c", x: 0, y: 30, w: 12, h: 5 },
    ]);
    expect(pos(tiles[1])).toEqual([3, 10, 6, 8]);
    // A gap stays a gap: nothing moves up.
    expect(pos(tiles[2])).toEqual([0, 30, 12, 5]);
  });
});

describe("editing", () => {
  const defaults = () => resolveTiles(DEFAULTS, undefined);

  it("widens a tile, keeps it in the grid and pushes the overlapped tile down", () => {
    const tiles = updateTile(defaults(), "b", { w: 12 });
    expect(pos(tiles[1])).toEqual([0, 0, 12, 8]);
    expect(pos(tiles[0])).toEqual([0, 8, 6, 11]);
    expect(pos(tiles[2])).toEqual([0, 19, 12, 11]);
    expect(isDefaultLayout(DEFAULTS, tiles)).toBe(false);
  });

  it("detects the default layout", () => {
    expect(isDefaultLayout(DEFAULTS, defaults())).toBe(true);
    // Back on the defaults after an edit, as stored positions (another key order than flowed tiles).
    const halved = updateTile(defaults(), "c", { w: 6 });
    const stored = resolveTiles(DEFAULTS, halved);
    expect(isDefaultLayout(DEFAULTS, updateTile(stored, "c", { w: 12 }))).toBe(
      true
    );
  });

  it("swaps with the neighbour in reading order", () => {
    const tiles = swapWithNeighbour(defaults(), "b", -1);
    expect(pos(tiles[1])).toEqual([0, 0, 6, 8]);
    expect(pos(tiles[0])).toEqual([6, 0, 6, 11]);
    expect(swapWithNeighbour(tiles, "c", 1)).toEqual(tiles);
  });

  it("shows a hidden tile below the visible ones", () => {
    const hidden = updateTile(defaults(), "a", { hidden: true });
    const tiles = showTile(hidden, "a");
    expect(tiles[0]).toMatchObject({ x: 0, y: 22, hidden: false });
  });

  it("takes the grid's positions and keeps them inside the stored bounds", () => {
    const tiles = applyArranged(defaults(), [
      { i: "a", x: 6, y: 3, w: 6, h: 9 },
      { i: "b", x: 0, y: 0, w: 6, h: 70 }, // higher than the server stores
    ]);
    expect(pos(tiles[0])).toEqual([6, 3, 6, 9]);
    expect(pos(tiles[1])).toEqual([0, 0, 6, 60]);
    // c overlapped a and b now and is pushed below them.
    expect(tiles[2].y).toBe(60);
  });
});

describe("fixed-height tiles", () => {
  const FIXED: DashboardTileDefaults[] = [
    { id: "kpis", defaultWidth: "full" },
    { id: "chart", defaultWidth: "full" },
  ];
  const measured = { kpis: 4 };

  it("flow the tiles below at the measured height, without a gap", () => {
    const tiles = resolveTiles(FIXED, undefined, measured);
    expect(pos(tiles[0])).toEqual([0, 0, 12, 4]);
    expect(pos(tiles[1])).toEqual([0, 4, 12, 11]);
    expect(isDefaultLayout(FIXED, tiles, measured)).toBe(true);
  });

  it("keep a tile dropped right under them", () => {
    const start = resolveTiles(FIXED, undefined, measured);
    // The chart is dragged to the top; the grid pushes the KPIs below it.
    const dropped = applyArranged(start, [
      { i: "chart", x: 0, y: 0, w: 12, h: 11 },
      { i: "kpis", x: 0, y: 11, w: 12, h: 4 },
    ]);
    const stored = resolveTiles(FIXED, dropped, measured);
    expect(pos(stored[1])).toEqual([0, 0, 12, 11]);
    expect(pos(stored[0])).toEqual([0, 11, 12, 4]);
  });
});

describe("hidden tiles of a layout of before free placement", () => {
  it("take no room in the flow", () => {
    const tiles = resolveTiles(DEFAULTS, [
      { id: "a", width: "half", hidden: true },
      { id: "b", width: "half" },
      { id: "c", width: "half" },
    ]);
    expect(pos(tiles[1])).toEqual([0, 0, 6, 8]);
    expect(pos(tiles[2])).toEqual([6, 0, 6, 11]);
  });
});
