"use client";

import { useEffect, useRef, useState, type ReactNode } from "react";
import { useTranslations } from "next-intl";
import { useLocale } from "@/i18n/locale-provider";
import type { PageTip } from "@/lib/page-tips";
import { userGuideUrl } from "@/lib/user-guide-url";
import { cn } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import {
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { PageTipSlide } from "@/components/shared/page-tip-slide";
import { PageTipArrow } from "@/components/shared/page-tip-arrow";

/** How far a finger has to travel sideways before it pages (px). */
const SWIPE_DISTANCE = 50;

/**
 * One set of tips of [PageTipsDialog] as cards to page through: "3 / 12", the dots (unread ones in the primary
 * colour), back and next; ←/→ and a swipe page as well. Starts at `startId` or the first unread tip, and marks each
 * card as read once shown. `switchLink` (to the other set) sits below the dots.
 */
export function PageTipsCarousel({
  title,
  tips,
  seen,
  onShown,
  onClose,
  switchLink,
  startId,
  sizeTips,
}: {
  title: string;
  tips: PageTip[];
  seen: ReadonlySet<string> | null;
  onShown: (id: string) => void;
  onClose: () => void;
  switchLink?: ReactNode;
  /** The card to start at (where the set was left), else the first unread one. */
  startId?: string;
  /** The tips whose tallest card sets the height (both sets of the dialog, so switching keeps it too). */
  sizeTips?: PageTip[];
}) {
  const t = useTranslations();
  const { locale } = useLocale();
  // The start is taken once, when the set is shown; the dots follow `seen` while paging.
  const [index, setIndex] = useState(() =>
    Math.max(
      0,
      tips.findIndex((tip) =>
        startId ? tip.id === startId : !seen?.has(tip.id)
      )
    )
  );
  const [direction, setDirection] = useState<"next" | "back">("next");
  const swipeStart = useRef<number | null>(null);
  const tip = tips[index];
  const last = index === tips.length - 1;

  useEffect(() => {
    onShown(tip.id);
  }, [tip.id, onShown]);

  const goTo = (next: number) => {
    if (next < 0 || next >= tips.length || next === index) return;
    setDirection(next > index ? "next" : "back");
    setIndex(next);
  };

  // On the window, not the dialog: after switching sets, the focused link is gone (focus on the body).
  const goToRef = useRef(goTo);
  useEffect(() => {
    goToRef.current = goTo;
  });
  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      // With a modifier it's the browser's (Alt+← back, Cmd+← on macOS).
      if (event.altKey || event.metaKey || event.ctrlKey || event.shiftKey)
        return;
      if (event.key === "ArrowRight") goToRef.current(index + 1);
      else if (event.key === "ArrowLeft") goToRef.current(index - 1);
      else return;
      event.preventDefault();
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [index]);

  return (
    <div className="grid gap-5">
      <DialogHeader>
        <DialogTitle className="flex items-baseline gap-2">
          {title}
          <span className="text-xs font-normal text-muted-foreground tabular-nums">
            {t("tips.counter", { arg0: index + 1, arg1: tips.length })}
          </span>
        </DialogTitle>
        <DialogDescription className="sr-only">
          {t(tip.titleKey)}
        </DialogDescription>
      </DialogHeader>
      <div
        className="relative grid touch-pan-y select-none"
        onPointerDown={(event) => {
          swipeStart.current = event.clientX;
        }}
        onPointerUp={(event) => {
          if (swipeStart.current === null) return;
          const distance = event.clientX - swipeStart.current;
          swipeStart.current = null;
          if (distance <= -SWIPE_DISTANCE) goTo(index + 1);
          else if (distance >= SWIPE_DISTANCE) goTo(index - 1);
        }}
      >
        {/* Every card of the dialog, invisible in the same cell: the dialog keeps the height of the tallest, so it
            doesn't grow and shrink (it is centred) and the arrows stay where the pointer is. */}
        {(sizeTips ?? tips).map((each) => (
          <div
            key={each.id}
            aria-hidden
            inert
            className="invisible [grid-area:1/1]"
          >
            <PageTipSlide tip={each} />
          </div>
        ))}
        <div
          key={tip.id}
          className={cn(
            "animate-in fade-in-0 duration-200 [grid-area:1/1]",
            direction === "next"
              ? "slide-in-from-right-6"
              : "slide-in-from-left-6"
          )}
        >
          <PageTipSlide tip={tip} />
        </div>
        {/* Beside the icon area (h-40 of PageTipSlide), centred on it. */}
        <PageTipArrow
          side="back"
          label={t("back")}
          hidden={index === 0}
          onClick={() => goTo(index - 1)}
        />
        <PageTipArrow
          side="next"
          label={t("next")}
          hidden={last}
          onClick={() => goTo(index + 1)}
        />
      </div>
      <div className="grid justify-items-center gap-3">
        {/* Only with something to page through: a single dot would look like an empty bullet of the links below. */}
        {tips.length > 1 && (
          <div className="flex flex-wrap justify-center gap-1.5">
            {tips.map((each, at) => (
              <button
                key={each.id}
                type="button"
                aria-label={t("tips.counter", {
                  arg0: at + 1,
                  arg1: tips.length,
                })}
                aria-current={at === index ? "step" : undefined}
                onClick={() => goTo(at)}
                className={cn(
                  "size-2 rounded-full transition-colors",
                  at === index
                    ? "bg-primary"
                    : seen?.has(each.id)
                      ? "bg-muted-foreground/30"
                      : "bg-primary/40"
                )}
              />
            ))}
          </div>
        )}
        {switchLink}
      </div>
      <DialogFooter className="items-center sm:justify-between">
        <a
          href={userGuideUrl(locale, tip.anchor)}
          target="_blank"
          rel="noreferrer"
          className="text-primary underline-offset-4 hover:underline"
        >
          {t("tips.more")}
        </a>
        <div className="flex gap-2">
          <Button
            variant="outline"
            disabled={index === 0}
            onClick={() => goTo(index - 1)}
          >
            {t("back")}
          </Button>
          {last ? (
            <Button onClick={onClose}>{t("close")}</Button>
          ) : (
            <Button onClick={() => goTo(index + 1)}>{t("next")}</Button>
          )}
        </div>
      </DialogFooter>
    </div>
  );
}
