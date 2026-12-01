"use client";

import { useTranslations } from "next-intl";
import { StatusPill } from "@/components/shared/status-pill";

/** Marks an observed area of the list with uploads of others not seen yet (the menu badge counts them). */
export function DataTransferUnreadPill({
  unread,
}: {
  unread?: boolean | null;
}) {
  const t = useTranslations();
  return unread ? (
    <StatusPill tone="danger" label={t("plugins.datatransfer.unread._")} />
  ) : null;
}
