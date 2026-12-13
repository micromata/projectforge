"use client";

import { useTranslations } from "next-intl";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";

/**
 * The question "connect the app?" of the app login: names the device and the user logged in in this browser, who
 * may be another one than intended (the browser session outlives a logout in the app), with "Other user".
 */
export function AppLoginQuestion({
  deviceName,
  userName,
  busy,
  onConnect,
  onCancel,
  onSwitchUser,
}: {
  deviceName: string | null;
  /** The user logged in in this browser, if known. */
  userName: string | null;
  busy: boolean;
  onConnect: () => void;
  onCancel: () => void;
  onSwitchUser: () => void;
}) {
  const t = useTranslations();
  return (
    <div className="flex flex-col gap-4">
      <p data-testid="app-login-question">
        {deviceName
          ? t("mobileApp.login.question", { arg0: deviceName })
          : t("mobileApp.login.questionUnknownDevice")}
      </p>
      {userName && (
        <p className="text-sm text-muted-foreground">
          <span data-testid="app-login-user">
            {t("mobileApp.login.loggedInAs", { arg0: userName })}
          </span>{" "}
          <Button
            type="button"
            variant="link"
            className="h-auto p-0"
            disabled={busy}
            onClick={onSwitchUser}
          >
            {t("mobileApp.login.otherUser")}
          </Button>
        </p>
      )}
      <Alert>
        <AlertDescription>{t("mobileApp.login.warning")}</AlertDescription>
      </Alert>
      <div className="flex justify-end gap-2">
        <Button
          type="button"
          variant="outline"
          disabled={busy}
          onClick={onCancel}
        >
          {t("cancel")}
        </Button>
        <Button type="button" disabled={busy} onClick={onConnect}>
          {t("mobileApp.login.connect")}
        </Button>
      </div>
    </div>
  );
}
