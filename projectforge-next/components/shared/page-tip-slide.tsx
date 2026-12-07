"use client";

import { useTranslations } from "next-intl";
import { HugeiconsIcon } from "@hugeicons/react";
import type { PageTip } from "@/lib/page-tips";
import { MarkdownText } from "@/components/shared/markdown-text";

/**
 * One card of [PageTipsDialog]: the icon of the tip large on a soft circle (the place of a picture, should a tip
 * get one), then its title and text. The picture area has a fixed height, so the dialog keeps its size while paging.
 */
export function PageTipSlide({ tip }: { tip: PageTip }) {
  const t = useTranslations();
  return (
    <div className="flex flex-col items-center gap-4 text-center">
      <div className="flex h-40 w-full items-center justify-center overflow-hidden rounded-lg bg-primary/5">
        <div className="flex size-24 items-center justify-center rounded-full bg-primary/10 text-primary">
          <HugeiconsIcon icon={tip.icon} size={48} aria-hidden />
        </div>
      </div>
      <h3 className="text-base font-semibold">{t(tip.titleKey)}</h3>
      <MarkdownText
        text={t(tip.textKey)}
        className="min-h-16 text-sm text-muted-foreground [&_strong]:text-foreground"
      />
    </div>
  );
}
