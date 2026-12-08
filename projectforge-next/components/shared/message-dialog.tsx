"use client";

import { useTranslations } from "next-intl";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";

export interface MessageDialogProps {
  /** The message; the dialog is open while it is set. */
  message: string | null | undefined;
  title: string;
  onClose: () => void;
}

/**
 * A message to be acknowledged with "OK", e.g. why a choice was refused, while the page under it stays as
 * it is. For a yes/no question use [ConfirmDialog].
 */
export function MessageDialog({ message, title, onClose }: MessageDialogProps) {
  const t = useTranslations();
  return (
    <AlertDialog
      open={message != null}
      onOpenChange={(open) => !open && onClose()}
    >
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>{title}</AlertDialogTitle>
          <AlertDialogDescription>{message}</AlertDialogDescription>
        </AlertDialogHeader>
        <AlertDialogFooter>
          <AlertDialogAction onClick={onClose}>{t("ok")}</AlertDialogAction>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );
}
