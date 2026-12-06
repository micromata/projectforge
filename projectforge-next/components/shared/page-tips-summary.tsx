"use client";

import { useTranslations } from "next-intl";
import type { TipSet } from "@/components/shared/use-tip-sets";

/**
 * The tooltip of the bulb ([PageTips]): one row per set of tips, in columns, so the numbers stand under each other:
 * the title, how many tips there are, and how many of them are new (a dot as on the bulb; empty when none).
 */
export function PageTipsSummary({
  sets,
  seen,
}: {
  sets: TipSet[];
  seen: ReadonlySet<string> | null;
}) {
  const t = useTranslations();
  return (
    <dl className="grid grid-cols-[1fr_auto_auto] items-baseline gap-x-3 gap-y-1">
      {sets.map((set) => {
        const unread =
          seen === null
            ? 0
            : set.tips.filter((tip) => !seen.has(tip.id)).length;
        return (
          <div key={set.key} className="contents">
            <dt>{set.title}</dt>
            <dd className="text-right tabular-nums">{set.tips.length}</dd>
            <dd className="flex items-center gap-1 tabular-nums">
              {unread > 0 && (
                <>
                  <span
                    aria-hidden
                    className="size-1.5 rounded-full bg-primary"
                  />
                  {t("tips.unreadCount", { arg0: unread })}
                </>
              )}
            </dd>
          </div>
        );
      })}
    </dl>
  );
}
