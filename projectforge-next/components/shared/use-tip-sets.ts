"use client";

import { useTranslations } from "next-intl";
import type { PageTip, PageTipSets, TipContext } from "@/lib/page-tips";

export type TipSetKey = keyof PageTipSets;

/** A set of tips as [PageTips] shows it: in the tooltip of the bulb, and as cards of their own in the dialog. */
export interface TipSet {
  key: TipSetKey;
  title: string;
  tips: PageTip[];
}

/** The non-empty sets of tips of a page, titled: its own, the general ones of a list or form, the global ones. */
export function useTipSets(sets: PageTipSets, context: TipContext): TipSet[] {
  const t = useTranslations();
  // Spelled out (no template literals): the i18n generator finds literal keys only.
  const generalTitles: Record<TipContext, string> = {
    list: t("tips.set.list"),
    edit: t("tips.set.edit"),
    // Not used: a page has no general tips of its own kind (CONTEXT_TIPS.page).
    page: t("tips.set.global"),
  };
  const all: TipSet[] = [
    { key: "own", title: t("tips.set.page"), tips: sets.own },
    { key: "general", title: generalTitles[context], tips: sets.general },
    { key: "global", title: t("tips.set.global"), tips: sets.global },
  ];
  return all.filter((set) => set.tips.length > 0);
}
