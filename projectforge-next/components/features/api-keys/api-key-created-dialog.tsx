"use client";

import { useTranslations } from "next-intl";
import {
  Dialog,
  DialogContent,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Button } from "@/components/ui/button";
import { CopyableValue } from "@/components/shared/copyable-value";
import { FormAlert } from "@/components/shared/form-alert";

/**
 * Shows a new api key once, to be copied: the backend stores only its hash, so it can't be shown again.
 */
export function ApiKeyCreatedDialog({
  apiKey,
  onClose,
}: {
  apiKey: string;
  onClose: () => void;
}) {
  const t = useTranslations();
  return (
    <Dialog open onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="sm:max-w-xl">
        <DialogHeader>
          <DialogTitle>{t("user.apiKey.created.title")}</DialogTitle>
        </DialogHeader>
        <FormAlert tone="info">{t("user.apiKey.copy.hint")}</FormAlert>
        <CopyableValue
          value={apiKey}
          label={t("user.apiKeys._")}
          className="font-mono"
        />
        <DialogFooter>
          <Button type="button" onClick={onClose}>
            {t("close")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
