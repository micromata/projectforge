"use client";

import { useTranslations } from "next-intl";
import { Badge } from "@/components/ui/badge";
import { HintTooltip } from "@/components/shared/hint-tooltip";

/**
 * Marks a file uploaded by somebody else since the user's last visit (see AttachmentList's `newSince`), in the
 * "available" tone: something to look at, nothing wrong.
 */
export function AttachmentNewBadge() {
  const t = useTranslations();
  return (
    <HintTooltip text={t("attachment.new.tooltip")} openOnTap>
      <Badge
        variant="outline"
        // Above the row's own click overlay (see AttachmentRow), so the tooltip can open.
        className="relative z-10 h-4 shrink-0 border-status-available-border bg-status-available-bg px-1 text-[10px] font-medium text-status-available"
      >
        {t("attachment.new._")}
      </Badge>
    </HintTooltip>
  );
}
