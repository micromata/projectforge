"use client";

import { useMemo } from "react";
import type { ColumnDef } from "@/components/data-table/table-types";
import { useTranslations } from "next-intl";
import { Progress } from "@/components/ui/progress";
import { MenuLink } from "@/components/shared/menu-link";
import { formatHours } from "@/components/shared/hours-dashboard/hours-format";
import { formatCurrency, formatNumber, type FormatContext } from "@/lib/format";
import type { OrderDashboardPosition } from "@/lib/rs/order-dashboard";
import { timesheetStatisticsHref } from "@/lib/timesheet-links";
import { cn } from "@/lib/utils";

type Column = ColumnDef<OrderDashboardPosition, unknown>;

/** A value against its target as text above a bar, red beyond 100 %. */
function RatioCell({ text, ratio }: { text: string; ratio: number | null }) {
  return (
    <div className="flex min-w-32 flex-col gap-1">
      <span className="tabular-nums">{text}</span>
      {ratio != null && (
        <Progress
          value={Math.min(100, 100 * ratio)}
          aria-hidden
          className={cn(
            "h-1.5",
            ratio > 1 && "[&_[data-slot=progress-indicator]]:bg-destructive"
          )}
        />
      )}
    </div>
  );
}

/** The columns of the position table of the order's statistics. */
export function usePositionColumns(ctx: FormatContext): Column[] {
  const t = useTranslations();
  return useMemo<Column[]>(() => {
    const label = (key: string, align?: "right") => ({ label: key, align });
    const pos = t("fibu.auftrag.position._");
    const task = t("task._");
    const hours = t("fibu.auftrag.dashboard.posHours");
    const invoiced = t("fibu.auftrag.dashboard.posInvoiced");
    const performed = t("fibu.auftrag.dashboard.performedSum");
    return [
      {
        id: "number",
        header: pos,
        size: 220,
        meta: label(pos),
        cell: ({ row: { original: p } }) => (
          <div className="flex flex-col">
            <span>{`#${p.number ?? ""} ${p.title ?? ""}`}</span>
            <span className="text-xs text-muted-foreground">{p.status}</span>
          </div>
        ),
      },
      {
        id: "task",
        header: task,
        size: 200,
        meta: label(task),
        cell: ({ row: { original: p } }) =>
          p.taskId != null ? (
            <MenuLink
              url={timesheetStatisticsHref(p.taskId, p.taskTitle ?? undefined)}
              className="text-primary hover:underline"
            >
              {p.taskTitle}
            </MenuLink>
          ) : (
            <span className="text-muted-foreground">–</span>
          ),
      },
      {
        id: "hours",
        header: hours,
        size: 200,
        meta: label(hours),
        cell: ({ row: { original: p } }) => (
          <div className="flex flex-col gap-0.5">
            <RatioCell
              text={`${formatHours(p.bookedMillis, ctx)} / ${p.budgetMillis ? formatHours(p.budgetMillis, ctx) : "–"}`}
              ratio={p.budgetMillis ? p.bookedMillis / p.budgetMillis : null}
            />
            {p.sharedWith.length > 0 && (
              <span className="text-xs text-muted-foreground">
                {t("fibu.auftrag.dashboard.sharedWith", {
                  arg0: p.sharedWith.map((n) => `#${n}`).join(", "),
                })}
              </span>
            )}
          </div>
        ),
      },
      {
        id: "personDays",
        header: t("projectmanagement.personDays.short"),
        size: 72,
        meta: label(t("projectmanagement.personDays.short"), "right"),
        cell: ({ row: { original: p } }) => formatNumber(p.personDays, ctx, 2),
      },
      {
        id: "invoiced",
        header: invoiced,
        size: 220,
        meta: label(invoiced),
        cell: ({ row: { original: p } }) => (
          <RatioCell
            text={`${formatCurrency(p.invoicedSum, ctx, 0)} / ${formatCurrency(p.netSum, ctx, 0)}`}
            ratio={p.netSum > 0 ? p.invoicedSum / p.netSum : null}
          />
        ),
      },
      {
        id: "performed",
        header: performed,
        size: 120,
        meta: label(performed, "right"),
        cell: ({ row: { original: p } }) => (
          <span
            className={cn(
              "tabular-nums",
              !p.measurable && "text-muted-foreground"
            )}
          >
            {formatCurrency(p.performedSum, ctx, 0)}
          </span>
        ),
      },
    ];
  }, [t, ctx]);
}
