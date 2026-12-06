"use client";

import { useMemo } from "react";
import type { ColumnDef } from "@/components/data-table/table-types";
import { useTranslations } from "next-intl";
import { DataTable } from "@/components/data-table";
import { useFormatContext } from "@/hooks/use-format";
import { compareText, formatNumber, type FormatContext } from "@/lib/format";
import { cn } from "@/lib/utils";
import { hoursOf } from "./hours-format";

/** A row of the matrix: a person and their millis per column. */
export interface MatrixRow {
  id: number;
  name: string;
  values: number[];
  total: number;
}

/**
 * Booked hours of the persons (rows, by name) per column (months or sub tasks), with the sums of each row and each column.
 * Every cell is shaded by its share of the largest cell, so where the effort went shows at a glance; empty cells
 * stay blank. The person column stays while the columns are scrolled.
 */
export function HoursMatrix({
  rows,
  columns,
  className,
}: {
  rows: MatrixRow[];
  /** The headers of the value columns. */
  columns: string[];
  className?: string;
}) {
  const t = useTranslations("hoursDashboard");
  const ctx = useFormatContext();
  // The persons by name, so a person is found quickly (the bars beside rank them by hours).
  const sorted = useMemo(
    () => [...rows].sort((a, b) => compareText(a.name, b.name, ctx)),
    [rows, ctx]
  );
  const max = useMemo(
    () => Math.max(1, ...rows.flatMap((row) => row.values)),
    [rows]
  );
  const columnTotals = useMemo(
    () =>
      columns.map((_, index) =>
        rows.reduce((sum, row) => sum + row.values[index], 0)
      ),
    [rows, columns]
  );
  const defs = useMemo<ColumnDef<MatrixRow, unknown>[]>(
    () => [
      {
        id: "name",
        accessorKey: "name",
        header: t("person"),
        size: 180,
        meta: { label: t("person") },
        footer: () => <span className="font-semibold">{t("total")}</span>,
      },
      ...columns.map((label, index): ColumnDef<MatrixRow, unknown> => ({
        id: `c${index}`,
        accessorFn: (row) => row.values[index],
        header: label,
        size: 88,
        meta: { label, align: "right" },
        cell: ({ getValue }) => (
          <HeatCell millis={getValue() as number} max={max} ctx={ctx} />
        ),
        footer: () => hoursText(columnTotals[index], ctx),
      })),
      {
        id: "total",
        accessorKey: "total",
        header: t("total"),
        size: 96,
        meta: { label: t("total"), align: "right" },
        cell: ({ getValue }) => (
          <span className="font-semibold">
            {hoursText(getValue() as number, ctx)}
          </span>
        ),
        footer: () => (
          <span className="font-semibold">
            {hoursText(
              columnTotals.reduce((sum, value) => sum + value, 0),
              ctx
            )}
          </span>
        ),
      },
    ],
    [columns, columnTotals, max, ctx, t]
  );
  return (
    <div className={cn("flex min-h-0 flex-col", className)}>
      <DataTable<MatrixRow>
        columns={defs}
        data={sorted}
        manualSorting={false}
        manualPagination
        showPagination={false}
        columnPinning={{ left: ["name"] }}
        columnLines
        dense
        getRowId={(row) => String(row.id)}
      />
    </div>
  );
}

function hoursText(millis: number, ctx: FormatContext): string {
  return millis > 0 ? formatNumber(hoursOf(millis), ctx, 1) : "";
}

/** A value shaded by its share of the largest cell of the matrix. */
function HeatCell({
  millis,
  max,
  ctx,
}: {
  millis: number;
  max: number;
  ctx: FormatContext;
}) {
  if (millis <= 0) return null;
  // 8 % for the smallest value up to 60 % for the largest: readable text on every shade.
  const percent = Math.round(8 + (52 * millis) / max);
  return (
    <span
      className="-mx-2 -my-1 block px-2 py-1 tabular-nums"
      style={{
        background: `color-mix(in oklch, var(--chart-series-2) ${percent}%, transparent)`,
      }}
    >
      {hoursText(millis, ctx)}
    </span>
  );
}
