"use client";

import { HugeiconsIcon } from "@hugeicons/react";
import { MoreVerticalIcon } from "@hugeicons/core-free-icons";
import { useTranslations } from "next-intl";
import { Button } from "@/components/ui/button";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuRadioGroup,
  DropdownMenuRadioItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import type {
  DashboardTileHeight,
  DashboardTileWidth,
} from "@/lib/rs/ui-settings";
import {
  HEIGHT_ROWS,
  TILE_HEIGHTS,
  TILE_WIDTHS,
  WIDTH_COLS,
  heightStep,
  widthStep,
  type ResolvedTile,
  type TilePatch,
} from "./dashboard-layout";

/** Swapping a tile with its neighbour in reading order; `undefined` where there is none. */
export interface TileMoves {
  earlier?: () => void;
  later?: () => void;
}

/**
 * The ⋮ menu of a tile in edit mode: width and height steps, swapping with the neighbouring tile (the
 * keyboard alternative to dragging) and hiding. A size set by dragging the edge matches no step, so then
 * no radio item is checked.
 */
export function DashboardTileMenu({
  tile,
  fixedHeight,
  sizeSteps,
  moves,
  onChange,
}: {
  tile: ResolvedTile;
  /** Hides the height steps, for content of its own height. */
  fixedHeight?: boolean;
  /** Offers the width and height steps; not while the tiles are stacked, where sizes don't show. */
  sizeSteps: boolean;
  moves: TileMoves;
  onChange: (patch: TilePatch) => void;
}) {
  const t = useTranslations("dashboard");
  return (
    <DropdownMenu>
      <DropdownMenuTrigger asChild>
        {/* Solid orange like the drag handle, so both controls of edit mode stand out from the chart. */}
        <Button
          variant="outline"
          size="icon"
          className="h-8 w-8 border-orange-500 bg-orange-500 text-white shadow-sm hover:bg-orange-600 hover:text-white aria-expanded:bg-orange-600 aria-expanded:text-white dark:bg-orange-500 dark:hover:bg-orange-600"
          aria-label={t("tileMenu")}
          title={t("tileMenu")}
        >
          <HugeiconsIcon icon={MoreVerticalIcon} size={18} />
        </Button>
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end" className="w-44">
        {sizeSteps && (
          <>
            <DropdownMenuLabel>{t("width._")}</DropdownMenuLabel>
            <DropdownMenuRadioGroup
              value={widthStep(tile.w) ?? ""}
              onValueChange={(value) =>
                onChange({ w: WIDTH_COLS[value as DashboardTileWidth] })
              }
            >
              {TILE_WIDTHS.map((width) => (
                <DropdownMenuRadioItem key={width} value={width}>
                  {/* The family is exported as a whole (PREFIXES of the i18n generator). */}
                  {t(`width.${width}`)}
                </DropdownMenuRadioItem>
              ))}
            </DropdownMenuRadioGroup>
            {!fixedHeight && (
              <>
                <DropdownMenuSeparator />
                <DropdownMenuLabel>{t("height._")}</DropdownMenuLabel>
                <DropdownMenuRadioGroup
                  value={heightStep(tile.h) ?? ""}
                  onValueChange={(value) =>
                    onChange({ h: HEIGHT_ROWS[value as DashboardTileHeight] })
                  }
                >
                  {TILE_HEIGHTS.map((height) => (
                    <DropdownMenuRadioItem key={height} value={height}>
                      {t(`height.${height}`)}
                    </DropdownMenuRadioItem>
                  ))}
                </DropdownMenuRadioGroup>
              </>
            )}
            <DropdownMenuSeparator />
          </>
        )}
        <DropdownMenuItem disabled={!moves.earlier} onSelect={moves.earlier}>
          {t("swapEarlier")}
        </DropdownMenuItem>
        <DropdownMenuItem disabled={!moves.later} onSelect={moves.later}>
          {t("swapLater")}
        </DropdownMenuItem>
        <DropdownMenuSeparator />
        <DropdownMenuItem onSelect={() => onChange({ hidden: true })}>
          {t("hide")}
        </DropdownMenuItem>
      </DropdownMenuContent>
    </DropdownMenu>
  );
}
