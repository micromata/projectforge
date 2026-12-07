"use client";

import { useTranslations } from "next-intl";
import { UnreadBadge } from "@/components/shared/unread-badge";

/**
 * The number of uploads of others not seen yet in an observed area of the list (the menu badge counts the areas);
 * nothing for none.
 */
export function DataTransferUnreadBadge({ count }: { count?: number | null }) {
  const t = useTranslations();
  if (!count) return null;
  return (
    <span
      title={t("plugins.datatransfer.unread._")}
      aria-label={t("plugins.datatransfer.unread._")}
    >
      <UnreadBadge count={count} />
    </span>
  );
}
