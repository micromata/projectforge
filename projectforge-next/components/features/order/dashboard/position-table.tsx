"use client";

import { useMemo } from "react";
import { DataTable } from "@/components/data-table";
import { useFormatContext } from "@/hooks/use-format";
import type { OrderDashboardPosition } from "@/lib/rs/order-dashboard";
import { usePositionColumns } from "./position-columns";

/**
 * The positions of the order with their hours against the ordered person days and their invoices against their net
 * sum; the structure element opens its time sheet statistics.
 */
export function PositionTable({
  positions,
  className,
}: {
  positions: OrderDashboardPosition[];
  className?: string;
}) {
  const ctx = useFormatContext();
  const columns = usePositionColumns(ctx);
  const data = useMemo(() => positions, [positions]);
  return (
    <div className={className}>
      <DataTable<OrderDashboardPosition>
        columns={columns}
        data={data}
        manualSorting={false}
        manualPagination
        showPagination={false}
        columnLines
        dense
        getRowId={(row) => String(row.id)}
      />
    </div>
  );
}
