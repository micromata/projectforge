"use client";

import { useMemo, useState, type ReactNode } from "react";
import { useTranslations } from "next-intl";
import type { DashboardTileLayout } from "@/lib/rs/ui-settings";
import { cn } from "@/lib/utils";
import {
  applyArranged,
  showTile,
  swapWithNeighbour,
  updateTile,
} from "./dashboard-edits";
import { readingOrder } from "./dashboard-geometry";
import { DashboardGridLayout } from "./dashboard-grid-layout";
import {
  isDefaultLayout,
  resolveTiles,
  type DashboardTileDefaults,
  type ResolvedTile,
} from "./dashboard-layout";
import { DashboardTileCard, TILE_CHART_CLASS } from "./dashboard-tile";
import { DashboardToolbar } from "./dashboard-toolbar";
import {
  useDashboardLayoutPersistence,
  useStoredDashboardLayout,
} from "./use-dashboard-layout";

/** One chart (or other block) of a dashboard. */
export interface DashboardTile extends DashboardTileDefaults {
  title: ReactNode;
  /**
   * The tile's content. `chartClassName` makes the chart fill the tile and belongs on the chart's
   * `ChartContainer`; whatever wraps it is a flex column (`flex min-h-0 flex-1 flex-col`) down to it.
   */
  render: (chartClassName: string) => ReactNode;
  /** Content of its own height (e.g. key figures): the tile offers no height steps. */
  fixedHeight?: boolean;
}

/**
 * The charts of a page as tiles the user can arrange like a dashboard: placed freely on a 12-column grid by
 * drag and drop, resized at the edges (or by the width/height steps of the tile menu), hidden and shown again.
 * The layout is stored per user and per dashboard `id` (see `UISettingsRest`), so it follows the user across
 * devices.
 *
 * Editing is a mode ("Arrange"), so the charts can't be moved by accident while being read. Tiles the page
 * adds later appear below the others with their defaults; tiles it drops vanish from the stored layout.
 */
export function ChartDashboard({
  id,
  tiles,
  className,
}: {
  /** Stable, unique id of the dashboard, e.g. `liquidity.forecast`. */
  id: string;
  tiles: DashboardTile[];
  className?: string;
}) {
  const stored = useStoredDashboardLayout(id);
  // Waiting for the stored layout avoids a visible jump from the default arrangement to the user's. A failed
  // read falls back to the defaults.
  if (stored.isPending) return null;
  return (
    <DashboardGrid
      // Keyed so another dashboard starts from its own stored layout.
      key={id}
      id={id}
      tiles={tiles}
      initialLayout={stored.data?.tiles ?? []}
      className={className}
    />
  );
}

function DashboardGrid({
  id,
  tiles,
  initialLayout,
  className,
}: {
  id: string;
  tiles: DashboardTile[];
  initialLayout: DashboardTileLayout[];
  className?: string;
}) {
  const t = useTranslations("dashboard");
  const [editing, setEditing] = useState(false);
  // The user's layout as stored (empty: the defaults), resolved against the declared tiles on every render.
  const [layout, setLayout] = useState<DashboardTileLayout[]>(initialLayout);
  useDashboardLayoutPersistence(id, { tiles: layout });
  // Rows the content of each fixed-height tile needs, as measured; it follows the content (width, data).
  const [measured, setMeasured] = useState<Record<string, number>>({});

  // The tiles with their place, fixed-height tiles at their measured height: what the grid shows and what
  // every edit works on, so a tile dropped right under such a tile stays there.
  const resolved = useMemo(
    () => resolveTiles(tiles, layout, measured),
    [tiles, layout, measured]
  );
  const byId = new Map(tiles.map((tile) => [tile.id, tile]));
  const fixedHeight = useMemo(
    () =>
      new Set(tiles.filter((tile) => tile.fixedHeight).map((tile) => tile.id)),
    [tiles]
  );
  const visible = resolved.filter((tile) => !tile.hidden);
  const order = readingOrder(visible);

  /** Stores the edited tiles, or nothing (the defaults) when the edit lands on them again. */
  function apply(next: ResolvedTile[]) {
    setLayout(isDefaultLayout(tiles, next, measured) ? [] : next);
  }

  function measure(tileId: string, rows: number) {
    setMeasured((prev) =>
      prev[tileId] === rows ? prev : { ...prev, [tileId]: rows }
    );
  }

  function renderTile(tile: ResolvedTile, draggable: boolean) {
    const declared = byId.get(tile.id);
    const index = order.findIndex((other) => other.id === tile.id);
    return (
      <DashboardTileCard
        tile={tile}
        title={declared?.title}
        fixedHeight={declared?.fixedHeight}
        editing={editing}
        draggable={draggable}
        moves={{
          earlier:
            index > 0
              ? () => apply(swapWithNeighbour(resolved, tile.id, -1))
              : undefined,
          later:
            index < order.length - 1
              ? () => apply(swapWithNeighbour(resolved, tile.id, 1))
              : undefined,
        }}
        onChange={(patch) => apply(updateTile(resolved, tile.id, patch))}
        onMeasure={(rows) => measure(tile.id, rows)}
      >
        {declared?.render(TILE_CHART_CLASS)}
      </DashboardTileCard>
    );
  }

  return (
    <div className={cn("space-y-3", className)}>
      <DashboardToolbar
        editing={editing}
        onEditingChange={setEditing}
        hidden={resolved
          .filter((tile) => tile.hidden)
          .map((tile) => ({ id: tile.id, title: byId.get(tile.id)?.title }))}
        onShow={(tileId) => apply(showTile(resolved, tileId))}
        canReset={layout.length > 0}
        onReset={() => setLayout([])}
      />
      {visible.length === 0 ? (
        <p className="text-sm text-muted-foreground">{t("noTiles")}</p>
      ) : (
        <DashboardGridLayout
          tiles={visible}
          fixedHeight={fixedHeight}
          editing={editing}
          renderTile={renderTile}
          onArranged={(positions) => apply(applyArranged(resolved, positions))}
        />
      )}
    </div>
  );
}
