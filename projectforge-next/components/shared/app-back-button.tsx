"use client";

import { useTranslations } from "next-intl";
import { HugeiconsIcon } from "@hugeicons/react";
import { ArrowLeft01Icon } from "@hugeicons/core-free-icons";
import { Button } from "@/components/ui/button";
import { useAppCanGoBack } from "@/hooks/use-app-can-go-back";
import { isInApp } from "@/lib/app-mode";

/**
 * The back button of the app, whose WebView has no browser buttons: at the start of the top bar, only if the app
 * told that there is something to go back to. A plain history step back, which the app follows like its own back.
 */
export function AppBackButton() {
  const t = useTranslations();
  const canGoBack = useAppCanGoBack();
  if (!canGoBack || !isInApp()) return null;
  return (
    <Button
      variant="ghost"
      size="sm"
      className="shrink-0"
      aria-label={t("back")}
      data-testid="app-back"
      onClick={() => window.history.back()}
    >
      <HugeiconsIcon icon={ArrowLeft01Icon} size={18} />
    </Button>
  );
}
