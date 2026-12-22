"use client";

import { useEffect, useMemo } from "react";
import { usePathname } from "next/navigation";
import { useQuery } from "@tanstack/react-query";
import { fetchTwoFactorState } from "@/lib/rs/auth";
import {
  rememberReturnUrl,
  shouldTrySsoSecondFactor,
  SSO_SECOND_FACTOR_TRIED_KEY,
  ssoStartUrl,
  tabStorage,
} from "@/lib/sso-login";

/**
 * The 2FA state of the session for the app login (shared by the page and its form): `fresh` by the age the server
 * accepts, [maxAgeMillis] (a page of the app asked for it) capped at its maximum, null for the maximum.
 */
export function useAppLoginTwoFactorState(
  maxAgeMillis: number | null,
  enabled = true
) {
  return useQuery({
    queryKey: ["appLogin", "twoFactorState", maxAgeMillis],
    queryFn: () => fetchTwoFactorState(maxAgeMillis, undefined, true),
    enabled,
    // A refetch would only replace the methods while the user enters a code.
    staleTime: Infinity,
    refetchOnWindowFocus: false,
  });
}

/**
 * The second factor of the app login before anything is asked: is the session's one too old and does an SSO login
 * count as one, the page asks the SSO server silently first (once per login of the app, see shouldTrySsoSecondFactor)
 * and comes back via the login page. The browser may still be logged in to ProjectForge from earlier while the user
 * just authenticated at the SSO server (its proxy): without this, ProjectForge would ask for its own second factor.
 *
 * @param attempt The challenge of the app's login.
 * @return `pending` while the state loads or the page leaves for the SSO server (nothing to show then); `fresh` if no
 * new second factor is needed (a failed request counts as not fresh: the server decides then).
 */
export function useAppLoginSecondFactor(
  attempt: string | null,
  maxAgeMillis: number | null
): { pending: boolean; fresh: boolean } {
  const pathname = usePathname();
  const state = useAppLoginTwoFactorState(maxAgeMillis, attempt != null);
  const data = state.data;
  // Decided during render, so no other effect of the page (e.g. connecting the app) starts before the redirect; once
  // per loaded state: the marker set below doesn't end `pending` while the browser leaves (the state is loaded again
  // only by the page coming back).
  const trySso = useMemo(() => {
    const storage = tabStorage();
    return (
      data != null &&
      attempt != null &&
      storage != null &&
      shouldTrySsoSecondFactor(data, attempt, storage)
    );
  }, [data, attempt]);

  useEffect(() => {
    const storage = tabStorage();
    if (!trySso || !data?.ssoLoginUrl || !attempt || !storage) return;
    storage.setItem(SSO_SECOND_FACTOR_TRIED_KEY, attempt);
    rememberReturnUrl(storage, pathname + window.location.search);
    window.location.assign(ssoStartUrl(data.ssoLoginUrl, "silent"));
  }, [trySso, data, attempt, pathname]);

  // Back from the SSO server (back button, back/forward cache): this page would wait for the redirect for good. Loaded
  // again, it finds the marker and goes on without SSO.
  useEffect(() => {
    if (!trySso) return;
    const onPageShow = (event: PageTransitionEvent) => {
      if (event.persisted) window.location.reload();
    };
    window.addEventListener("pageshow", onPageShow);
    return () => window.removeEventListener("pageshow", onPageShow);
  }, [trySso]);

  return {
    pending: attempt != null && (state.isPending || trySso),
    fresh: data?.fresh === true,
  };
}
