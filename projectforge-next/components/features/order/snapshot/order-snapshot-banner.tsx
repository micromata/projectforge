"use client";

import type { ReactNode } from "react";
import { useTranslations } from "next-intl";
import { HugeiconsIcon } from "@hugeicons/react";
import { WorkHistoryIcon } from "@hugeicons/core-free-icons";
import { Button } from "@/components/ui/button";
import { useFormatContext } from "@/hooks/use-format";
import { formatDate } from "@/lib/format";

/**
 * The unmistakable mark of a historical state of the order book (Stichtag filter, see `OrderSnapshotList`): a wide,
 * coloured band naming the day, so nobody takes the numbers below it for today's. Used above the list and on the
 * read-only view of one order (see OrderSnapshotPage).
 *
 * @param snapshotDate The day of the snapshot shown (ISO).
 * @param requestedDate The day asked for, if it differs: no snapshot exists for it, so the newest one before it is
 *   shown, and the band says so.
 */
export function OrderSnapshotBanner({
  title,
  snapshotDate,
  requestedDate,
  hint,
  action,
}: {
  title: string;
  snapshotDate: string;
  requestedDate?: string | null;
  hint?: string;
  action?: ReactNode;
}) {
  const t = useTranslations();
  const format = useFormatContext();
  const nearest = requestedDate && requestedDate !== snapshotDate;
  return (
    <div
      // A status of the whole page rather than an event: read in order, not announced.
      className="mx-4 mb-2 flex flex-wrap items-center gap-3 rounded-md border-2 border-warning bg-warning/15 px-4 py-2.5 text-sm text-foreground"
      data-testid="order-snapshot-banner"
    >
      <HugeiconsIcon
        icon={WorkHistoryIcon}
        size={22}
        className="shrink-0 text-warning"
        aria-hidden
      />
      <div className="flex min-w-0 flex-1 flex-col gap-0.5">
        <span className="font-semibold">{title}</span>
        {nearest && (
          <span className="text-xs">
            {t("fibu.auftrag.snapshotBannerNearest", {
              arg0: formatDate(requestedDate, format),
              arg1: formatDate(snapshotDate, format),
            })}
          </span>
        )}
        {hint && <span className="text-xs opacity-80">{hint}</span>}
      </div>
      {action}
    </div>
  );
}

/** The banner of the order list while the Stichtag filter is set, with the way back to the current order book. */
export function OrderListSnapshotBanner({
  snapshotDate,
  requestedDate,
  onBackToCurrent,
}: {
  snapshotDate: string;
  /** The day asked for, if it has no snapshot of its own: the band then says the newest one before it is shown. */
  requestedDate?: string | null;
  onBackToCurrent: () => void;
}) {
  const t = useTranslations();
  const format = useFormatContext();
  return (
    <OrderSnapshotBanner
      title={t("fibu.auftrag.snapshotBanner", {
        arg0: formatDate(snapshotDate, format),
      })}
      snapshotDate={snapshotDate}
      requestedDate={requestedDate}
      action={
        <Button
          type="button"
          size="sm"
          variant="outline"
          onClick={onBackToCurrent}
        >
          {t("fibu.auftrag.snapshotBackToCurrent")}
        </Button>
      }
    />
  );
}
