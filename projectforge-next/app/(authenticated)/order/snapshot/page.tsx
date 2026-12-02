"use client";

import { OrderSnapshotPage } from "@/components/features/order/snapshot/order-snapshot-page";

/**
 * One order as it was on a past day (`/order/snapshot?date=…&id=…`), read only — opened from the order book while
 * its Stichtag filter is set. Query parameters rather than path segments: the app is a static export.
 */
export default function OrderSnapshotRoute() {
  return <OrderSnapshotPage />;
}
