"use client";

import { useCallback, useRef, useState } from "react";
import { DialogContent } from "@/components/ui/dialog";
import type { TipSet, TipSetKey } from "@/components/shared/use-tip-sets";
import { PageTipsCarousel } from "@/components/shared/page-tips-carousel";

/**
 * The tips of a page ([PageTips]) as cards to page through, in sets: its own, the general functions of every list or
 * form, and the global ones (the latter two the same everywhere). Below the cards, a link to each other set. Starts
 * with the first set that has tips.
 */
export function PageTipsDialog({
  available,
  seen,
  onShown,
  onClose,
}: {
  /** The non-empty sets ([useTipSets]). */
  available: TipSet[];
  seen: ReadonlySet<string> | null;
  onShown: (id: string) => void;
  onClose: () => void;
}) {
  // The card last shown of each set, so that switching back returns to it.
  const lastShown = useRef<Partial<Record<TipSetKey, string>>>({});
  const [startIds, setStartIds] = useState<Partial<Record<TipSetKey, string>>>(
    {}
  );
  const [current, setCurrent] = useState<TipSetKey>(available[0]?.key ?? "own");
  const set = available.find((each) => each.key === current) ?? available[0];
  // The set shown, not `current`: that one may have dropped out of `available` (the menu reloaded meanwhile).
  const shown = set?.key;
  const onShownInSet = useCallback(
    (id: string) => {
      if (shown) lastShown.current[shown] = id;
      onShown(id);
    },
    [shown, onShown]
  );
  if (!set) return null;

  const switchTo = (next: TipSetKey) => {
    setStartIds((ids) => ({ ...ids, [set.key]: lastShown.current[set.key] }));
    setCurrent(next);
  };
  const others = available.filter((each) => each.key !== set.key);

  return (
    <DialogContent className="sm:max-w-md">
      <PageTipsCarousel
        key={set.key}
        title={set.title}
        tips={set.tips}
        sizeTips={available.flatMap((each) => each.tips)}
        seen={seen}
        onShown={onShownInSet}
        startId={startIds[set.key]}
        onClose={onClose}
        switchLink={
          others.length > 0 && (
            <div className="flex flex-wrap justify-center gap-x-5 gap-y-1">
              {others.map((other) => (
                <button
                  key={other.key}
                  type="button"
                  onClick={() => switchTo(other.key)}
                  className="inline-flex items-center gap-1.5 text-sm text-primary underline-offset-4 hover:underline"
                >
                  {seen !== null &&
                    other.tips.some((tip) => !seen.has(tip.id)) && (
                      <span
                        aria-hidden
                        className="size-1.5 rounded-full bg-primary"
                      />
                    )}
                  {other.title} ({other.tips.length})
                </button>
              ))}
            </div>
          )
        }
      />
    </DialogContent>
  );
}
