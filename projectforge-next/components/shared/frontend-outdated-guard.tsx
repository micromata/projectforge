"use client";

import { Suspense, useEffect, useRef } from "react";
import { usePathname, useSearchParams } from "next/navigation";
import { useTranslations } from "next-intl";
import { FrontendOutdatedNotice } from "@/components/shared/frontend-outdated-notice";
import { fetchSystemStatus, setFrontendOutdatedText } from "@/lib/rs/client";
import { FRONTEND_BUILD_ID } from "@/lib/rs/frontend-build";
import { useFrontendVersionStore } from "@/store/frontend-version-store";

/**
 * A navigation that marks the tab as outdated this soon after it started reloads at once: the user has just left
 * the previous page and typed nothing on the new one yet.
 */
const NAVIGATION_GRACE_MS = 3000;
/** A tab coming back into view asks the backend at most this often. */
const VISIBILITY_CHECK_PAUSE_MS = 60_000;

function reload() {
  window.location.reload();
}

/** A lazy chunk of the build this tab runs that the server no longer has (deleted by a deploy). */
function isChunkLoadError(reason: unknown): boolean {
  if (!(reason instanceof Error)) return false;
  return (
    reason.name === "ChunkLoadError" ||
    /Loading (CSS )?chunk .* failed|Failed to load chunk/i.test(reason.message)
  );
}

/**
 * Keeps a tab from running an outdated frontend against a newer backend (a deploy since the tab was loaded, see
 * lib/rs/frontend-build.ts):
 * - a navigation in an outdated tab (path or query) is a full reload, which loads the new frontend under the new url;
 * - otherwise a banner asks for a reload, and a write the backend refused (409) asks in a dialog; the form keeps
 *   its input until then, so it can still be copied. Never reloads by itself where input could be lost;
 * - a tab coming back into view asks the backend, so the banner shows before anything is typed;
 * - a chunk missing after a deploy marks the tab outdated as well.
 *
 * Off in dev, where there is no build id.
 */
export function FrontendOutdatedGuard() {
  // Suspense: useSearchParams in the root layout would otherwise opt the whole static export out of prerendering.
  return (
    <Suspense fallback={null}>
      <Guard />
    </Suspense>
  );
}

function Guard() {
  const t = useTranslations();
  const outdated = useFrontendVersionStore((s) => s.outdated);
  const refusedWrites = useFrontendVersionStore((s) => s.refusedWrites);
  const pathname = usePathname();
  const search = useSearchParams().toString();
  const location = `${pathname}?${search}`;
  const lastLocation = useRef(location);
  const lastNavigation = useRef(0);

  useEffect(() => {
    setFrontendOutdatedText(() => t("frontend.outdated.error"));
    return () => setFrontendOutdatedText(null);
  }, [t]);

  // Navigation: reload into the new frontend instead of rendering the next page with the old one.
  useEffect(() => {
    if (location === lastLocation.current) return;
    lastLocation.current = location;
    if (useFrontendVersionStore.getState().outdated) {
      reload();
    } else {
      lastNavigation.current = Date.now();
    }
  }, [location]);

  // Marked by the requests of a page just navigated to: nothing typed there yet, reload right away.
  useEffect(() => {
    if (
      outdated &&
      refusedWrites === 0 &&
      Date.now() - lastNavigation.current < NAVIGATION_GRACE_MS
    ) {
      reload();
    }
  }, [outdated, refusedWrites]);

  // Back in view: the response of a cheap public call carries the served build id.
  useEffect(() => {
    if (!FRONTEND_BUILD_ID) return;
    let lastCheck = Date.now();
    const onVisibility = () => {
      if (
        document.visibilityState !== "visible" ||
        useFrontendVersionStore.getState().outdated ||
        Date.now() - lastCheck < VISIBILITY_CHECK_PAUSE_MS
      ) {
        return;
      }
      lastCheck = Date.now();
      fetchSystemStatus().catch(() => undefined);
    };
    document.addEventListener("visibilitychange", onVisibility);
    return () => document.removeEventListener("visibilitychange", onVisibility);
  }, []);

  // A chunk of the old build is gone: show the banner rather than reload, a form may hold unsaved input.
  useEffect(() => {
    if (!FRONTEND_BUILD_ID) return;
    const onFailure = (reason: unknown) => {
      if (isChunkLoadError(reason)) {
        useFrontendVersionStore.getState().markOutdated(false);
      }
    };
    const onError = (e: ErrorEvent) => onFailure(e.error);
    const onRejection = (e: PromiseRejectionEvent) => onFailure(e.reason);
    window.addEventListener("error", onError);
    window.addEventListener("unhandledrejection", onRejection);
    return () => {
      window.removeEventListener("error", onError);
      window.removeEventListener("unhandledrejection", onRejection);
    };
  }, []);

  if (!outdated) return null;
  return (
    <FrontendOutdatedNotice refusedWrites={refusedWrites} onReload={reload} />
  );
}
