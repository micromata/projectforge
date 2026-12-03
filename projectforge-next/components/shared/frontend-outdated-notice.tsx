"use client";

import { useState } from "react";
import { useTranslations } from "next-intl";
import { HugeiconsIcon } from "@hugeicons/react";
import { RefreshIcon } from "@hugeicons/core-free-icons";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";

interface FrontendOutdatedNoticeProps {
  /** How many writes the backend refused: each one asks in a dialog, not only in the banner. */
  refusedWrites: number;
  onReload: () => void;
}

/**
 * What an outdated tab shows (see FrontendOutdatedGuard): a banner with a reload button, and a dialog once a write
 * was refused. "Later" closes the dialog and leaves the form as it is, so its input can still be copied.
 */
export function FrontendOutdatedNotice({
  refusedWrites,
  onReload,
}: FrontendOutdatedNoticeProps) {
  const t = useTranslations();
  // The refusals the user has answered with "later": the next one opens the dialog again.
  const [dismissedRefusals, setDismissedRefusals] = useState(0);
  return (
    <>
      <div
        role="status"
        className="fixed bottom-4 left-1/2 z-50 max-w-[calc(100vw-2rem)] -translate-x-1/2 rounded-md bg-background shadow-lg"
      >
        <div className="flex flex-wrap items-center gap-3 rounded-md border-2 border-warning bg-warning/15 px-4 py-2 text-sm text-foreground">
          <span>{t("frontend.outdated.banner")}</span>
          <Button size="sm" onClick={onReload}>
            <HugeiconsIcon icon={RefreshIcon} size={14} aria-hidden />
            {t("frontend.outdated.reload")}
          </Button>
        </div>
      </div>
      <AlertDialog
        open={refusedWrites > dismissedRefusals}
        onOpenChange={(open) => !open && setDismissedRefusals(refusedWrites)}
      >
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>{t("frontend.outdated.title")}</AlertDialogTitle>
            <AlertDialogDescription>
              {t("frontend.outdated.writeRefused")}
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>
              {t("frontend.outdated.later")}
            </AlertDialogCancel>
            <AlertDialogAction onClick={onReload}>
              {t("frontend.outdated.reload")}
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </>
  );
}
