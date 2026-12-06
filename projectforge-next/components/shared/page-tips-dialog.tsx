"use client";

import { useEffect, useRef, useState, type KeyboardEvent } from "react";
import { useTranslations } from "next-intl";
import { useLocale } from "@/i18n/locale-provider";
import type { PageTip } from "@/lib/page-tips";
import { userGuideUrl } from "@/lib/user-guide-url";
import { cn } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import {
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { PageTipSlide } from "@/components/shared/page-tip-slide";

/** How far a finger has to travel sideways before it pages (px). */
const SWIPE_DISTANCE = 50;

/**
 * The tips of a page as cards to page through: "3 / 12", the dots (unread ones in the primary colour), back and
 * next; ←/→ and a swipe page as well. Starts at the first unread tip, and marks each card as read once shown.
 */
export function PageTipsDialog({
  tips,
  seen,
  onShown,
  onClose,
}: {
  tips: PageTip[];
  /** Read when the dialog opens (the start), not followed while paging. */
  seen: ReadonlySet<string> | null;
  onShown: (id: string) => void;
  onClose: () => void;
}) {
  const t = useTranslations();
  const { locale } = useLocale();
  const [index, setIndex] = useState(() =>
    Math.max(
      0,
      tips.findIndex((tip) => !seen?.has(tip.id))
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

  const onKeyDown = (event: KeyboardEvent) => {
    if (event.key === "ArrowRight") goTo(index + 1);
    else if (event.key === "ArrowLeft") goTo(index - 1);
    else return;
    event.preventDefault();
  };

  return (
    <DialogContent className="gap-5 sm:max-w-md" onKeyDown={onKeyDown}>
      <DialogHeader>
        <DialogTitle className="flex items-baseline gap-2">
          {t("tips.title")}
          <span className="text-xs font-normal text-muted-foreground tabular-nums">
            {t("tips.counter", { arg0: index + 1, arg1: tips.length })}
          </span>
        </DialogTitle>
        <DialogDescription className="sr-only">
          {t(tip.titleKey)}
        </DialogDescription>
      </DialogHeader>
      <div
        className="touch-pan-y select-none"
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
        <div
          key={tip.id}
          className={cn(
            "animate-in fade-in-0 duration-200",
            direction === "next"
              ? "slide-in-from-right-6"
              : "slide-in-from-left-6"
          )}
        >
          <PageTipSlide tip={tip} />
        </div>
      </div>
      <div className="flex flex-wrap justify-center gap-1.5">
        {tips.map((each, at) => (
          <button
            key={each.id}
            type="button"
            aria-label={t("tips.counter", { arg0: at + 1, arg1: tips.length })}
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
    </DialogContent>
  );
}
