"use client";

import type { RowData } from "@tanstack/react-table";
import { GuardedLink } from "@/components/shared/guarded-link";
import type { ReactNode } from "react";
import type { ColumnDef, Row } from "@/components/data-table/table-types";
import {
  formatCurrency,
  formatDate,
  formatNumber,
  type FormatContext,
} from "@/lib/format";
import { cn } from "@/lib/utils";
import {
  CostText,
  NumericText,
} from "@/components/data-table/cells/number-text";

/**
 * Column builders of the data tables of the order statistics (forecast and contribution margin): the
 * tables are read like the sheets of their Excel exports, so they share the look of their cells — amounts
 * right-aligned with a red minus, dates and links — and a sum under the amount columns.
 *
 * Each builder names the filter its column offers (see StatisticsTable). A missing value stays undefined, so
 * the filters see it as blank and sorting puts it last.
 */

type Col<T extends RowData> = ColumnDef<T, unknown>;

/** An amount, red if negative; `className` e.g. marks a preliminary value. */
export function Money({
  value,
  ctx,
  className,
}: {
  value: number | null | undefined;
  ctx: FormatContext;
  className?: string;
}) {
  if (value == null) return null;
  return (
    <NumericText className={cn(value < 0 && "text-destructive", className)}>
      {formatCurrency(value, ctx)}
    </NumericText>
  );
}

/** The sum of `value` over the given rows, e.g. those left by the column filters. */
export function sumOfFiltered<T extends RowData>(
  rows: Row<T>[],
  value: (row: T) => number | null | undefined
): number {
  return rows.reduce((acc, row) => acc + (value(row.original) ?? 0), 0);
}

export function textColumn<T extends RowData>(
  id: string,
  label: string,
  value: (row: T) => string | null | undefined,
  size = 160,
  footer?: string
): Col<T> {
  return {
    id,
    accessorFn: (row) => value(row) ?? "",
    header: label,
    size,
    meta: { label, filterKind: "text" },
    cell: ({ row }) => value(row.original) ?? "",
    footer,
  };
}

/** A cost unit number column (`5.100.01.02`), left-aligned and monospaced like every cost number. */
export function costColumn<T extends RowData>(
  id: string,
  label: string,
  value: (row: T) => string | null | undefined,
  size = 110
): Col<T> {
  return {
    id,
    accessorFn: (row) => value(row) ?? "",
    header: label,
    size,
    meta: { label, filterKind: "text" },
    cell: ({ row }) => <CostText>{value(row.original) ?? ""}</CostText>,
  };
}

/** Whether one of the rows belongs to a project group. */
export function hasProjectGroup(
  rows: readonly { projectGroup?: string | null }[]
): boolean {
  return rows.some((row) => !!row.projectGroup);
}

/**
 * The project group column, placed behind the project. Only few projects belong to a group, so it is only
 * there if one of the rows has one (`withProjectGroup`, see {@link hasProjectGroup}); filtering it by a
 * group sums the group up in the footers.
 */
export function projectGroupColumns<T extends { projectGroup?: string | null }>(
  withProjectGroup: boolean,
  label: string,
  size = 160
): Col<T>[] {
  return withProjectGroup
    ? [textColumn<T>("projectGroup", label, (row) => row.projectGroup, size)]
    : [];
}

/**
 * An amount column, summed up in the footer over the rows left by the column filters (all pages, not only
 * the current one). `className` styles single cells, e.g. preliminary values.
 */
export function moneyColumn<T extends RowData>(
  id: string,
  label: string,
  value: (row: T) => number | null | undefined,
  ctx: FormatContext,
  options: {
    size?: number;
    sum?: boolean;
    className?: (row: T) => string | undefined;
  } = {}
): Col<T> {
  const { size = 120, sum = true, className } = options;
  return {
    id,
    accessorFn: (row) => value(row) ?? undefined,
    header: label,
    size,
    sortDescFirst: true,
    sortUndefined: "last",
    meta: { label, align: "right", filterKind: "number" },
    cell: ({ row }) => (
      <Money
        value={value(row.original)}
        ctx={ctx}
        className={className?.(row.original)}
      />
    ),
    footer: sum
      ? ({ table }) => (
          <Money
            value={sumOfFiltered(table.getFilteredRowModel().rows, value)}
            ctx={ctx}
          />
        )
      : undefined,
  };
}

/** A plain number (person days, hours, probability), right-aligned and not summed. */
export function numberColumn<T extends RowData>(
  id: string,
  label: string,
  value: (row: T) => number | null | undefined,
  ctx: FormatContext,
  size = 90,
  fractionDigits = 2
): Col<T> {
  return {
    id,
    accessorFn: (row) => value(row) ?? undefined,
    header: label,
    size,
    sortDescFirst: true,
    sortUndefined: "last",
    meta: { label, align: "right", filterKind: "number" },
    cell: ({ row }) => (
      <NumericText>
        {formatNumber(value(row.original), ctx, fractionDigits)}
      </NumericText>
    ),
  };
}

export function dateColumn<T extends RowData>(
  id: string,
  label: string,
  value: (row: T) => string | null | undefined,
  ctx: FormatContext,
  size = 100
): Col<T> {
  return {
    id,
    accessorFn: (row) => value(row) ?? undefined,
    header: label,
    size,
    sortUndefined: "last",
    meta: { label, filterKind: "date" },
    cell: ({ row }) => formatDate(value(row.original), ctx),
  };
}

/**
 * A text linking to `href` of the row (e.g. the order or invoice); plain text without one. An `action`
 * (e.g. an icon button opening details) stands at the right edge of the cell.
 */
export function linkColumn<T extends RowData>(
  id: string,
  label: string,
  value: (row: T) => string | number | null | undefined,
  href: (row: T) => string | null,
  size = 90,
  action?: (row: T) => ReactNode
): Col<T> {
  return {
    id,
    accessorFn: (row) => value(row) ?? "",
    header: label,
    size,
    meta: { label, filterKind: "text" },
    cell: ({ row }) => {
      const text = value(row.original);
      const target = href(row.original);
      if (text == null || text === "") return null;
      const content = target ? (
        <GuardedLink href={target} className="hover:underline">
          {text}
        </GuardedLink>
      ) : (
        text
      );
      const extra = action?.(row.original);
      return extra ? (
        <span className="flex w-full items-center justify-between gap-1">
          {content}
          {extra}
        </span>
      ) : (
        content
      );
    },
  };
}
