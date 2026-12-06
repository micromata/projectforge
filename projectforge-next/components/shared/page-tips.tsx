"use client";

import { useCallback, useState } from "react";
import { useTranslations } from "next-intl";
import { usePathname } from "next/navigation";
import { HugeiconsIcon } from "@hugeicons/react";
import { Idea01Icon } from "@hugeicons/core-free-icons";
import { useSeenTips } from "@/hooks/use-seen-tips";
import { pageTips, type TipContext } from "@/lib/page-tips";
import { HintTooltip } from "@/components/shared/hint-tooltip";
import { PageTipsDialog } from "@/components/shared/page-tips-dialog";
import { Dialog, DialogTrigger } from "@/components/ui/dialog";

/**
 * A bulb beside the title of a page, beside its help icon ([PageHelpLink]): opens the tips of the page (PAGE_TIPS),
 * of every list or edit form, and the global ones, as cards to page through ([PageTipsDialog]). A dot marks tips
 * not seen yet.
 */
export function PageTips({ context }: { context: TipContext }) {
  const t = useTranslations();
  const tips = pageTips(usePathname(), context);
  const { seen, markSeen } = useSeenTips();
  const [open, setOpen] = useState(false);
  const onShown = useCallback((id: string) => markSeen([id]), [markSeen]);
  if (tips.length === 0) return null;
  const unread = seen !== null && tips.some((tip) => !seen.has(tip.id));
  const label = t("tips.title");
  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <HintTooltip text={label}>
        <DialogTrigger asChild>
          <button
            type="button"
            aria-label={unread ? t("tips.unread") : label}
            className="relative text-muted-foreground hover:text-foreground print:hidden"
          >
            <HugeiconsIcon icon={Idea01Icon} size={16} aria-hidden />
            {unread && (
              <span
                aria-hidden
                className="absolute -top-0.5 -right-0.5 size-1.5 rounded-full bg-primary"
              />
            )}
          </button>
        </DialogTrigger>
      </HintTooltip>
      {open && (
        <PageTipsDialog
          tips={tips}
          seen={seen}
          onShown={onShown}
          onClose={() => setOpen(false)}
        />
      )}
    </Dialog>
  );
}
