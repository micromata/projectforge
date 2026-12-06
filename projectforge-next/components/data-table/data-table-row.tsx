"use client";

import { type RowData, flexRender } from "@tanstack/react-table";
import type { Column, Row } from "@/components/data-table/table-types";
import { TableCell, TableRow } from "@/components/ui/table";
import { cn } from "@/lib/utils";

/**
 * Sticky offsets for pinned columns. Uses getStart/getAfter so several columns can
 * be pinned to the same side without overlapping.
 *
 * A pinned header cell sticks on both axes, so it needs `top` as well — this
 * inline style would otherwise override the class that pins the header vertically,
 * and the pinned columns' headers would scroll away while the others stayed.
 */
/**
 * Which pinned columns lose their horizontal stick because they would fill a narrow viewport (see
 * DataTable): the left ones go first, so the right ones (typically the actions) stay reachable for longer.
 */
export type PinningSuspension = "none" | "left" | "all";

/** Whether the column is pinned and keeps its stick under [suspension]. */
export function isStuck<TData extends RowData>(
  column: Column<TData, unknown>,
  suspension: PinningSuspension = "none"
): boolean {
  const pinned = column.getIsPinned();
  if (!pinned || suspension === "all") return false;
  return !(suspension === "left" && pinned === "start");
}

export function pinnedStyle<TData extends RowData>(
  column: Column<TData, unknown>,
  isHeader = false,
  suspension: PinningSuspension = "none"
): React.CSSProperties {
  const pinned = column.getIsPinned();
  // When suspended, drop the horizontal stick so the column flows and scrolls — the header keeps its
  // vertical stick from its own class, exactly as an unpinned column does.
  if (!isStuck(column, suspension)) return {};
  return {
    position: "sticky",
    left: pinned === "start" ? column.getStart("start") : undefined,
    right: pinned === "end" ? column.getAfter("end") : undefined,
    top: isHeader ? 0 : undefined,
    // Header above everything, pinned body cells above the scrolling ones.
    zIndex: isHeader ? 30 : 1,
  };
}

/** Marks the boundary between pinned and scrolling columns. */
export function pinnedClass<TData extends RowData>(
  column: Column<TData, unknown>,
  suspension: PinningSuspension = "none"
): string | undefined {
  const pinned = column.getIsPinned();
  if (!isStuck(column, suspension)) return undefined;
  return cn(
    pinned === "start" && column.getIsLastColumn("start") && "border-r",
    pinned === "end" && column.getIsFirstColumn("end") && "border-l"
  );
}

interface DataTableRowProps<TData extends RowData> {
  row: Row<TData>;
  onRowClick?: (row: TData) => void;
  /** Which column was clicked, when that is what decides the action (see DataTableProps). */
  onCellClick?: (row: TData, columnId: string) => void;
  /**
   * A click while the rows can be picked, with the modifier keys — they are what tells a plain click
   * (select only this row) from Ctrl/Cmd (toggle) and Shift (extend the range).
   *
   * Answers whether it took the click. A plain click on a list where nothing is picked yet is *not* a
   * selection but the usual "open this entry", so the caller declines it and [onRowClick] runs instead
   * (see DataTable) — otherwise a list that offers a mass update could no longer be browsed.
   */
  onSelectClick?: (rowId: string, event: React.MouseEvent) => boolean;
  rowActions?: (row: TData) => React.ReactNode;
  /** Highlight class for the whole row, e.g. "row-red" (see globals.css). */
  className?: string;
  /** Drop the horizontal pinning stick (pinned columns would fill a narrow viewport — see DataTable). */
  suspendPinning?: PinningSuspension;
  /** Vertical lines between the columns (see DataTable). */
  columnLines?: boolean;
  /** Measures the rendered row for the row virtualizer, with its [virtualIndex] (see DataTable.virtualizeRows). */
  measureRef?: (element: HTMLTableRowElement | null) => void;
  virtualIndex?: number;
}

export function DataTableRow<TData extends RowData>({
  row,
  onRowClick,
  onCellClick,
  onSelectClick,
  rowActions,
  className,
  suspendPinning,
  columnLines = false,
  measureRef,
  virtualIndex,
}: DataTableRowProps<TData>) {
  return (
    <TableRow
      ref={measureRef}
      data-index={virtualIndex}
      // The entity's id on both list paths (both set `getRowId` to it), which is what makes the row
      // addressable from outside the table — see useHighlightedRow, and the e2e specs.
      data-row-id={row.id}
      aria-selected={onSelectClick ? row.getIsSelected() : undefined}
      className={cn(
        "group",
        (onRowClick || onCellClick || onSelectClick) && "cursor-pointer",
        // Shift-clicking would otherwise select the text between the two rows.
        onSelectClick && "select-none",
        className
      )}
      onClick={
        onSelectClick || onRowClick
          ? (event) => {
              if (onSelectClick?.(row.id, event)) return;
              onRowClick?.(row.original);
            }
          : undefined
      }
    >
      {row.getVisibleCells().map((cell, index) => (
        <TableCell
          key={cell.id}
          style={pinnedStyle(cell.column, false, suspendPinning)}
          // stopPropagation, or a row-level handler would fire for the same click and both
          // meanings of the cell would happen at once.
          onClick={
            onCellClick
              ? (e) => {
                  e.stopPropagation();
                  onCellClick(row.original, cell.column.id);
                }
              : undefined
          }
          className={cn(
            // border-b per cell: with border-separate the row's own border-b
            // doesn't render. Opaque background so columns scrolling past don't
            // show through the pinned ones, which sit in the same stacking layer —
            // which also means the row's hover colour has to be applied per cell.
            // Fully opaque (no /50): a translucent hover would undo exactly the
            // coverage the background provides. A highlighted row keeps it and
            // tints it as a background *image* instead (see globals.css).
            "border-b bg-background group-hover:bg-muted",
            // Clipped to one line, unless the column is one whose value is a sentence or a list — then
            // the cell wraps and the row grows (see ColumnMeta.wrap). `align-top`, because a row as tall
            // as its longest cell would otherwise centre every short one in the middle of nothing.
            cell.column.columnDef.meta?.wrap
              ? "whitespace-normal break-words align-top"
              : "truncate",
            // Hover marker as a pseudo element on the first cell: a dedicated <td>
            // would occupy a column slot and shift every cell out of its column.
            index === 0 &&
              "relative before:pointer-events-none before:absolute before:inset-y-0 before:left-0 before:w-[3px] before:bg-primary before:opacity-0 before:transition-opacity group-hover:before:opacity-100",
            // On the cell rather than in each cell renderer: it is the column that is a column of
            // numbers, and both column paths write it (useDeclaredColumns, columnDefAdapter).
            cell.column.columnDef.meta?.align === "right" && "text-right",
            columnLines && "border-r",
            pinnedClass(cell.column, suspendPinning),
            cell.column.columnDef.meta?.cellClassName
          )}
        >
          {flexRender(cell.column.columnDef.cell, cell.getContext())}
        </TableCell>
      ))}
      {rowActions && (
        <TableCell>
          <div
            className="flex items-center justify-end gap-1 opacity-0 transition-opacity group-hover:opacity-100"
            onClick={(e) => e.stopPropagation()}
          >
            {rowActions(row.original)}
          </div>
        </TableCell>
      )}
      <TableCell aria-hidden />
    </TableRow>
  );
}
