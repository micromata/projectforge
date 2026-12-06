import {
  columnFacetingFeature,
  columnFilteringFeature,
  columnOrderingFeature,
  columnPinningFeature,
  columnResizingFeature,
  columnSizingFeature,
  columnVisibilityFeature,
  createFacetedRowModel,
  createFacetedUniqueValues,
  createFilteredRowModel,
  createPaginatedRowModel,
  createSortedRowModel,
  filterFns,
  rowPaginationFeature,
  rowSelectionFeature,
  rowSortingFeature,
  sortFns,
  tableFeatures,
  type AccessorFnColumnDef as TanStackAccessorFnColumnDef,
  type Cell as TanStackCell,
  type CellContext as TanStackCellContext,
  type CellData,
  type Column as TanStackColumn,
  type ColumnDef as TanStackColumnDef,
  type ColumnPinningState as TanStackColumnPinningState,
  type FilterFn as TanStackFilterFn,
  type Header as TanStackHeader,
  type HeaderContext as TanStackHeaderContext,
  type OnChangeFn,
  type Row as TanStackRow,
  type RowData,
  type Table as TanStackTable,
  type Updater,
} from "@tanstack/react-table";

/**
 * The TanStack Table features of every table of the app (TanStack Table 9 registers them explicitly; v8 had them all).
 *
 * One set for all tables: the row models of a feature a table doesn't use cost nothing (a manual sorting, pagination
 * or filtering skips its model, an empty filter state passes the rows through), and one set keeps the types below
 * the same for every table. The built-in filter and sort functions are registered as a whole, so `"auto"` and the
 * names a column def gives still resolve as they did in v8.
 */
export const appTableFeatures = tableFeatures({
  columnFilteringFeature,
  columnFacetingFeature,
  columnOrderingFeature,
  columnPinningFeature,
  columnSizingFeature,
  columnResizingFeature,
  columnVisibilityFeature,
  rowPaginationFeature,
  rowSelectionFeature,
  rowSortingFeature,
  filteredRowModel: createFilteredRowModel(),
  sortedRowModel: createSortedRowModel(),
  paginatedRowModel: createPaginatedRowModel(),
  facetedRowModel: createFacetedRowModel(),
  facetedUniqueValues: createFacetedUniqueValues(),
  filterFns,
  sortFns,
});

export type AppTableFeatures = typeof appTableFeatures;

// The table types of the app with its features bound, under TanStack's v8 names: a column def or a table reads as
// before (`ColumnDef<Row>`), and the feature parameter TanStack 9 put in front is written once, here.
export type ColumnDef<
  TData extends RowData,
  TValue extends CellData = CellData,
> = TanStackColumnDef<AppTableFeatures, TData, TValue>;
export type AccessorFnColumnDef<
  TData extends RowData,
  TValue extends CellData = CellData,
> = TanStackAccessorFnColumnDef<AppTableFeatures, TData, TValue>;
/**
 * The table instance — the type the header and cell contexts hand out, so a component works with either. Its state
 * is read as `table.store.state` (v8's `getState()`): the instance useDataTable returns re-renders its caller on every
 * state change, and the table's components render below it.
 */
export type Table<TData extends RowData> = TanStackTable<
  AppTableFeatures,
  TData
>;
export type Row<TData extends RowData> = TanStackRow<AppTableFeatures, TData>;
export type Column<
  TData extends RowData,
  TValue extends CellData = CellData,
> = TanStackColumn<AppTableFeatures, TData, TValue>;
export type Cell<
  TData extends RowData,
  TValue extends CellData = CellData,
> = TanStackCell<AppTableFeatures, TData, TValue>;
export type Header<
  TData extends RowData,
  TValue extends CellData = CellData,
> = TanStackHeader<AppTableFeatures, TData, TValue>;
export type CellContext<
  TData extends RowData,
  TValue extends CellData = CellData,
> = TanStackCellContext<AppTableFeatures, TData, TValue>;
export type HeaderContext<
  TData extends RowData,
  TValue extends CellData = CellData,
> = TanStackHeaderContext<AppTableFeatures, TData, TValue>;
export type FilterFn<TData extends RowData> = TanStackFilterFn<
  AppTableFeatures,
  TData
>;

/**
 * Column pinning as the app holds and stores it: by side, `left`/`right` — TanStack 8's shape, which is also the wire
 * format of the stored column state (GridState on the server, lib/rs/column-state) and of the declared columns
 * (`pinned: "left"`). TanStack 9 names the sides logically (`start`/`end`); useDataTable translates at the table, so
 * nothing stored changes.
 */
export interface ColumnPinningState {
  left?: string[];
  right?: string[];
}

/** The app's pinning → TanStack's. */
export function toTanStackPinning(
  pinning: ColumnPinningState
): TanStackColumnPinningState {
  return { start: pinning.left ?? [], end: pinning.right ?? [] };
}

/** TanStack's pinning → the app's. */
export function fromTanStackPinning(
  pinning: TanStackColumnPinningState
): ColumnPinningState {
  return { left: pinning.start ?? [], right: pinning.end ?? [] };
}

/**
 * Wraps a change handler of the app's pinning as one of TanStack's: the updater TanStack hands over works on its
 * shape, so it is applied to the translated previous state and the result translated back.
 */
export function tanStackPinningChange(
  onChange: OnChangeFn<ColumnPinningState>
): OnChangeFn<TanStackColumnPinningState> {
  return (updater: Updater<TanStackColumnPinningState>) =>
    onChange((previous) =>
      fromTanStackPinning(
        typeof updater === "function"
          ? updater(toTanStackPinning(previous))
          : updater
      )
    );
}
