"use client";

import { HugeiconsIcon } from "@hugeicons/react";
import { ArrowLeft01Icon, ArrowRight01Icon } from "@hugeicons/core-free-icons";
import { cn } from "@/lib/utils";
import { Button } from "@/components/ui/button";

/** A round arrow beside the card of [PageTipsCarousel], to page back or on; none at the ends. */
export function PageTipArrow({
  side,
  label,
  hidden,
  onClick,
}: {
  side: "back" | "next";
  label: string;
  hidden: boolean;
  onClick: () => void;
}) {
  if (hidden) return null;
  return (
    <Button
      variant="outline"
      size="icon-lg"
      aria-label={label}
      onClick={onClick}
      className={cn(
        "absolute top-20 -translate-y-1/2 rounded-full bg-background/80 shadow-sm",
        side === "back" ? "left-2" : "right-2"
      )}
    >
      <HugeiconsIcon
        icon={side === "back" ? ArrowLeft01Icon : ArrowRight01Icon}
      />
    </Button>
  );
}
