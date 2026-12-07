import type { CellData, RowData, TableFeatures } from "@tanstack/react-table";
import type { FilterKind } from "./column-filter-types";
import type { CellSpec } from "./cells/cell-types";

/* eslint-disable @typescript-eslint/no-unused-vars -- the type parameters are required by the module's signature */
declare module "@tanstack/react-table" {
  interface TableMeta<TFeatures extends TableFeatures, TData extends RowData> {
    /**
     * The active search term, highlighted wherever it matched in a cell's text (see HighlightedText
     * and renderCell). Set once on the table (see useDataTable), so every cell of every DataTable
     * reads the same term without each column builder threading it through.
     */
    highlight?: string;
  }

  interface ColumnMeta<
    TFeatures extends TableFeatures,
    TData extends RowData,
    TValue extends CellData = CellData,
  > {
    /**
     * Plain-text column name. `header` renders a component (sort button, filter
     * popover), so it can't be reused where only text works — the column panel,
     * aria labels, an export.
     */
    label?: string;
    /** Right-align numeric columns. */
    align?: "left" | "right";
    /**
     * How the cell renders its value. Set by the adapter of server column defs
     * (lib/dynamic/grid); hand-built columns write their `cell` directly and leave this empty.
     */
    cellSpec?: CellSpec;
    /** Which filter UI the header offers. */
    filterKind?: FilterKind;
    /**
     * The cell wraps its text over several lines instead of clipping it, and the row grows with it
     * (AG-Grid's `wrapText`, which implies its `autoHeight` — see UIAgGrid.add).
     *
     * For a column whose value is a sentence or a list rather than a name: a group's description and
     * its members are what the legacy list wraps. Only where the declaration asks for it, because a
     * wrapped column makes every row as tall as its longest cell.
     */
    wrap?: boolean;
    /** Tooltip of the header itself (UIAgGridColumnDef.headerTooltip). */
    headerTooltip?: string;
    /**
     * The column is pinned by the layout, not by the user, and must not be
     * unpinned or dragged (AG-Grid's `lockPosition`).
     */
    pinnedLocked?: boolean;
    /** Extra classes of the cell (`<td>`) itself, e.g. a tinted background (see ColumnBase.cellClassName). */
    cellClassName?: string;
    /**
     * The plain text of a cell for the clipboard copy of the table (see CopyTableButton): the value as
     * the cell shows it (formatted date, amount, enum text), without markup. Absent → the raw value as text.
     */
    exportText?: (value: unknown, row: TData) => string;
  }
}
/* eslint-enable @typescript-eslint/no-unused-vars */

export {};
