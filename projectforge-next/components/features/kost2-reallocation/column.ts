import type { RowData } from "@tanstack/react-table";
import type { ColumnDef } from "@/components/data-table/table-types";
import type { ReactNode } from "react";

/** A plain, unsortable, unfiltered column of the small tables of the wizard. */
export function column<T extends RowData>(
  id: string,
  label: string,
  cell: (row: T) => ReactNode,
  size: number,
  align?: "right"
): ColumnDef<T, unknown> {
  return {
    id,
    header: label,
    size,
    enableSorting: false,
    meta: { label, align },
    cell: ({ row }) => cell(row.original),
  };
}
