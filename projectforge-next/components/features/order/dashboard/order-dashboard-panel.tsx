"use client";

import { useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { ChartDashboard } from "@/components/shared/dashboard/chart-dashboard";
import { HintTooltip } from "@/components/shared/hint-tooltip";
import { ListNotice } from "@/components/shared/list/list-notice";
import { Spinner } from "@/components/shared/spinner";
import { useFormatContext } from "@/hooks/use-format";
import { formatCurrency, formatNumber } from "@/lib/format";
import {
  fetchOrderDashboard,
  type OrderDashboardData,
} from "@/lib/rs/order-dashboard";
// The bare constant, not ORDER_PAGE: the declaration names this component as a tab, so reading a property off it
// here would close an import cycle (see OrderForecastPanel).
import { ORDER_ENTITY } from "../order.page";
import { OrderDashboardKpis } from "./order-dashboard-kpis";
import { useOrderDashboardTiles } from "./use-order-dashboard-tiles";

/**
 * The statistics tab of an order (`?tab=statistics`): the hours on its positions' structure elements against the
 * ordered person days, the performance status against the invoices, the invoicing per month
 * (`OrderEntityRest.dashboard`). A tab beside the form and read-only: computed over the *saved* order, rendered only
 * while open, so it is requested when looked at.
 */
export function OrderDashboardPanel({ id }: { id: number }) {
  const t = useTranslations();
  const query = useQuery({
    queryKey: [ORDER_ENTITY, id, "dashboard"],
    queryFn: ({ signal }) => fetchOrderDashboard(id, signal),
  });
  if (query.isError) {
    return (
      <p className="text-sm text-destructive">
        {query.error instanceof Error
          ? query.error.message
          : String(query.error)}
      </p>
    );
  }
  if (query.isPending) {
    return (
      <div className="flex items-center justify-center p-8">
        <Spinner />
      </div>
    );
  }
  if (query.data.positions.length === 0) {
    return (
      <p className="text-sm text-muted-foreground">
        {t("fibu.auftrag.dashboard.empty")}
      </p>
    );
  }
  return <DashboardContent data={query.data} />;
}

function DashboardContent({ data }: { data: OrderDashboardData }) {
  const t = useTranslations();
  const ctx = useFormatContext();
  const tiles = useOrderDashboardTiles(data);
  return (
    <div className="space-y-4">
      <HintTooltip text={t("fibu.auftrag.dashboard.performanceInfo")} openOnTap>
        <p className="text-sm text-muted-foreground">
          {t("fibu.auftrag.dashboard.savedOnlyHint")}
        </p>
      </HintTooltip>
      {!data.hoursComplete && (
        <ListNotice tone="warning">
          {t("fibu.auftrag.dashboard.hoursIncomplete")}
        </ListNotice>
      )}
      <OrderDashboardKpis data={data} />
      {data.personDaysWithoutTask > 0 && (
        <p className="text-xs text-muted-foreground">
          {t("fibu.auftrag.dashboard.personDaysWithoutTask", {
            arg0: formatNumber(data.personDaysWithoutTask, ctx, 2),
          })}
        </p>
      )}
      {data.unscheduledSum > 0 && (
        <p className="text-xs text-muted-foreground">
          {t("fibu.auftrag.dashboard.unscheduled", {
            arg0: formatCurrency(data.unscheduledSum, ctx),
          })}
        </p>
      )}
      <ChartDashboard id="order.dashboard" tiles={tiles} />
    </div>
  );
}
