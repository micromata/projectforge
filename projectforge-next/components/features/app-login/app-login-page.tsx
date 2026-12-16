"use client";

import { useEffect, useRef, useState } from "react";
import { useSearchParams } from "next/navigation";
import { useTranslations } from "next-intl";
import { useMutation } from "@tanstack/react-query";
import { AuthCard } from "@/components/shared/auth-card";
import { useAuth } from "@/hooks/use-auth";
import { RsError } from "@/lib/rs/client";
import { appCancelUrl, authorizeApp } from "@/lib/rs/app-auth";
import { toast } from "@/lib/toast";
import {
  appLoginView,
  connectsWithProof,
  isConnectedAppRenewal,
  readAppLoginParams,
} from "./app-login-params";
import { AppLoginQuestion } from "./app-login-question";
import { AppLoginSecondFactor } from "./app-login-second-factor";
import { AppLoginStatus, AppLoginStatusText } from "./app-login-status";
import { useAppLoginSecondFactor } from "./use-app-login-second-factor";
import { useAppLoginSwitchUser } from "./use-app-login-switch-user";

/**
 * Opened by the ProjectForge app in the system browser (`/appLogin?login=…&challenge=…&state=…`, see
 * readAppLoginParams): after the normal login (AuthGuard) the user confirms the app, the server demands a
 * fresh second factor, and the browser hands the one-time code to the app via its callback url
 * (AppAuthService). The explicit
 * confirmation keeps a link sent by somebody else (or another app on the device) from connecting an app unnoticed.
 * For the second factor of a page of the app (isSecondFactorRenewal) the second factor itself is that confirmation;
 * for the renewal of an app already connected (isConnectedAppRenewal) its proof of the device's token, which the
 * server checks (409 otherwise: then the question).
 *
 * Before that, the second factor of the SSO server may serve (useAppLoginSecondFactor); one fresh enough already needs
 * none of the form: a renewal for a page then connects with the proof, or asks the question as confirmation.
 *
 * The browser session outlives a logout in the app, so the page names the user logged in here and offers
 * "Other user": it ends the browser session and shows the login, which returns here with the same parameters.
 */
export function AppLoginPage({
  packedLogin = null,
}: {
  /** The packed parameters of the path (`/appLogin/<login>`), see readAppLoginParams. */
  packedLogin?: string | null;
} = {}) {
  const t = useTranslations();
  const params = readAppLoginParams(useSearchParams(), packedLogin);
  const {
    challenge,
    state,
    deviceName,
    platform,
    deviceId,
    max2FAAgeMillis,
    deviceProof,
  } = params;
  const [status, setStatus] = useState<AppLoginStatus>(
    !challenge || !state
      ? "invalid"
      : isConnectedAppRenewal(params)
        ? "connecting"
        : "ask"
  );
  const active = status === "ask" || status === "connecting";
  const secondFactor = useAppLoginSecondFactor(
    active ? challenge : null,
    max2FAAgeMillis
  );
  const { user } = useAuth();
  const switchUser = useAppLoginSwitchUser();

  const authorize = useMutation({
    /** @param withProof The connected app's proof instead of the user's confirmation (isConnectedAppRenewal). */
    mutationFn: (withProof: boolean) =>
      authorizeApp({
        challenge: challenge!,
        state: state!,
        deviceName,
        platform,
        deviceId,
        max2FAAgeMillis,
        deviceProof: withProof ? deviceProof : null,
      }),
    onSuccess: ({ redirectUrl }) => {
      setStatus("done");
      window.location.assign(redirectUrl);
    },
    onError: (error) => {
      if (error instanceof RsError && error.status === 400) {
        setStatus("invalid");
        return;
      }
      // 409: the proof wasn't accepted (e.g. the app was logged out meanwhile), the user is asked.
      const proofRefused =
        error instanceof RsError &&
        error.status === 409 &&
        !error.frontendOutdated;
      if (!proofRefused) {
        toast.error(error instanceof Error ? error.message : String(error));
      }
      setStatus("ask");
    },
  });

  // The renewal of a connected app: no question, the proof is the confirmation (once, also under StrictMode). Also a
  // renewal for a page, if the second factor is fresh already. Only after the check of the second factor, which may
  // leave for the SSO server first.
  const autoConnectStarted = useRef(false);
  const connectWithProof = connectsWithProof(
    status,
    params,
    secondFactor.fresh
  );
  useEffect(() => {
    if (!connectWithProof || secondFactor.pending) return;
    if (autoConnectStarted.current) return;
    autoConnectStarted.current = true;
    authorize.mutate(true);
  }, [connectWithProof, secondFactor.pending, authorize]);

  const cancel = () => {
    setStatus("cancelled");
    window.location.assign(appCancelUrl(state!));
  };

  const question = (
    <AppLoginQuestion
      deviceName={deviceName}
      userName={user ? (user.fullname ?? user.username) : null}
      busy={authorize.isPending || switchUser.isPending}
      onConnect={() => authorize.mutate(false)}
      onCancel={cancel}
      onSwitchUser={() => switchUser.mutate()}
    />
  );

  const view = appLoginView({
    status,
    params,
    secondFactorPending: secondFactor.pending,
    fresh: secondFactor.fresh,
    authorizeFailed: authorize.isError,
  });

  return (
    <AuthCard title={t("mobileApp.login.title")}>
      {view === "loading" ? null : view === "connecting" ? (
        <AppLoginStatusText status="connecting" onCancel={cancel} />
      ) : view === "secondFactor" ? (
        <AppLoginSecondFactor
          maxAgeMillis={max2FAAgeMillis!}
          exemptFallback={question}
          onSuccess={() => authorize.mutate(false)}
          onCancel={cancel}
        />
      ) : view === "question" ? (
        question
      ) : (
        <AppLoginStatusText
          status={status as Exclude<AppLoginStatus, "ask">}
          onCancel={cancel}
        />
      )}
    </AuthCard>
  );
}
