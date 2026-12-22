"use client";

import { useTranslations } from "next-intl";
import { Button } from "@/components/ui/button";

/** The states of the app login page (AppLoginPage). */
export type AppLoginStatus =
  "connecting" | "ask" | "done" | "cancelled" | "invalid";

/**
 * The text of a state without the question: while a connected app is connected without asking (with Cancel, which
 * declines the login towards the app), and the end states.
 */
export function AppLoginStatusText({
  status,
  onCancel,
}: {
  status: Exclude<AppLoginStatus, "ask">;
  onCancel: () => void;
}) {
  const t = useTranslations();
  if (status === "connecting") {
    return (
      <div className="flex flex-col gap-4">
        <p data-testid="app-login-status">{t("mobileApp.login.connecting")}</p>
        <div className="flex justify-end">
          <Button type="button" variant="outline" onClick={onCancel}>
            {t("cancel")}
          </Button>
        </div>
      </div>
    );
  }
  return (
    <p data-testid="app-login-status">
      {status === "done"
        ? t("mobileApp.login.done")
        : status === "cancelled"
          ? t("mobileApp.login.cancelled")
          : t("mobileApp.login.invalid")}
    </p>
  );
}
