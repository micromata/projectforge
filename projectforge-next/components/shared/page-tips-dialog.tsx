"use client";

import { useCallback, useRef, useState } from "react";
import { useTranslations } from "next-intl";
import { HugeiconsIcon } from "@hugeicons/react";
import { ArrowLeft01Icon, ArrowRight01Icon } from "@hugeicons/core-free-icons";
import type { PageTipSets, TipContext } from "@/lib/page-tips";
import { DialogContent } from "@/components/ui/dialog";
import { PageTipsCarousel } from "@/components/shared/page-tips-carousel";

type TipSet = "own" | "general";

/**
 * The tips of a page ([PageTips]): its own as cards to page through, the general ones of every list, form or page
 * (the same everywhere) behind a link below the cards, as cards of their own. Without tips of its own, a page shows
 * the general ones at once.
 */
export function PageTipsDialog({
  sets,
  context,
  seen,
  onShown,
  onClose,
}: {
  sets: PageTipSets;
  context: TipContext;
  seen: ReadonlySet<string> | null;
  onShown: (id: string) => void;
  onClose: () => void;
}) {
  const t = useTranslations();
  // The card last shown of each set, so that switching back returns to it.
  const lastShown = useRef<Partial<Record<TipSet, string>>>({});
  const [startIds, setStartIds] = useState<Partial<Record<TipSet, string>>>({});
  const [set, setSet] = useState<TipSet>(
    sets.own.length > 0 ? "own" : "general"
  );
  // Spelled out (no template literals): the i18n generator finds literal keys only.
  const generalTitles: Record<TipContext, string> = {
    list: t("tips.general.list"),
    edit: t("tips.general.edit"),
    page: t("tips.general.page"),
  };
  const generalTitle = generalTitles[context];
  const allTips = [...sets.own, ...sets.general];
  const onShownInSet = useCallback(
    (id: string) => {
      lastShown.current[set] = id;
      onShown(id);
    },
    [set, onShown]
  );
  const generalUnread =
    seen !== null && sets.general.some((tip) => !seen.has(tip.id));

  const switchTo = (next: TipSet) => {
    setStartIds((ids) => ({ ...ids, [set]: lastShown.current[set] }));
    setSet(next);
  };

  let switchLink = null;
  if (set === "own" && sets.general.length > 0) {
    switchLink = (
      <SwitchLink onClick={() => switchTo("general")}>
        {generalUnread && (
          <span aria-hidden className="size-1.5 rounded-full bg-primary" />
        )}
        {generalTitle} ({sets.general.length})
        <HugeiconsIcon icon={ArrowRight01Icon} size={14} aria-hidden />
      </SwitchLink>
    );
  } else if (set === "general" && sets.own.length > 0) {
    switchLink = (
      <SwitchLink onClick={() => switchTo("own")}>
        <HugeiconsIcon icon={ArrowLeft01Icon} size={14} aria-hidden />
        {t("tips.backToPage")}
      </SwitchLink>
    );
  }

  return (
    <DialogContent className="sm:max-w-md">
      <PageTipsCarousel
        key={set}
        title={set === "own" ? t("tips.title") : generalTitle}
        tips={set === "own" ? sets.own : sets.general}
        sizeTips={allTips}
        seen={seen}
        onShown={onShownInSet}
        startId={startIds[set]}
        onClose={onClose}
        switchLink={switchLink}
      />
    </DialogContent>
  );
}

function SwitchLink({
  onClick,
  children,
}: {
  onClick: () => void;
  children: React.ReactNode;
}) {
  return (
    <button
      type="button"
      onClick={onClick}
      className="inline-flex items-center gap-1.5 text-sm text-primary underline-offset-4 hover:underline"
    >
      {children}
    </button>
  );
}
