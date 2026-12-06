"use client";

import { useTranslations } from "next-intl";
import { usePathname } from "next/navigation";
import { HugeiconsIcon } from "@hugeicons/react";
import { HelpCircleIcon } from "@hugeicons/core-free-icons";
import { useLocale } from "@/i18n/locale-provider";
import { userGuideAnchor } from "@/lib/user-guide-anchors";
import { userGuideUrl } from "@/lib/user-guide-url";
import { HintTooltip } from "@/components/shared/hint-tooltip";

/**
 * A small help icon beside the title of a page (on lists behind the search field, see ListToolbar) that the user guide explains (USER_GUIDE_ANCHORS): opens its
 * chapter on the website in a new tab, like the help entry of the user menu. Nothing for other pages.
 */
export function PageHelpLink() {
  const t = useTranslations("statusBar");
  const { locale } = useLocale();
  const anchor = userGuideAnchor(usePathname());
  if (!anchor) return null;
  return (
    <HintTooltip text={t("help")}>
      <a
        href={userGuideUrl(locale, anchor)}
        target="_blank"
        rel="noreferrer"
        aria-label={t("help")}
        className="text-muted-foreground hover:text-foreground print:hidden"
      >
        <HugeiconsIcon icon={HelpCircleIcon} size={16} aria-hidden />
      </a>
    </HintTooltip>
  );
}
