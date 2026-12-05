"use client";

import { useRouter } from "next/navigation";
import { useCallback, useEffect, useState } from "react";
import { PageShell } from "@/components/shared/page-shell";
import { GettingStartedCard } from "@/components/features/getting-started/getting-started-card";
import { useGettingStarted } from "@/components/features/getting-started/use-getting-started";
import { useAuth } from "@/hooks/use-auth";
import { useFeatureEnabled } from "@/hooks/use-feature-enabled";
import { useMenu } from "@/hooks/use-menu";
import { resolveMenuUrl } from "@/lib/menu-url";
import type { MenuItem } from "@/lib/rs/types";

/** The feature of the calendar (`MenuItemDefId.CALENDAR`). */
const CALENDAR_FEATURE = "CALENDAR";

/** The first entry of the menu leading to a page of this app. */
function firstPage(items: MenuItem[] | undefined): string | undefined {
  for (const item of items ?? []) {
    if (item.url) {
      const target = resolveMenuUrl(item.url);
      if (target.kind === "internal" && target.href !== "#") return target.href;
    }
    const href = firstPage(item.subMenu);
    if (href) return href;
  }
  return undefined;
}

/**
 * The start page (/next) has no content of its own; it forwards to the calendar, or, with the calendar switched
 * off (projectforge.features.*), to the first page of the user's favourites or main menu. Only an administrator of
 * a fresh installation sees the first steps here first (GettingStartedCard), until they are done or dismissed.
 *
 * A client-side replace is used on purpose: prod ships as a static export with no
 * server, so a runtime `redirect()` is not available. `replace` (not `push`) keeps
 * the empty start page out of the history, and the basePath (/next) is prepended
 * automatically, so the target is the bare "/calendar".
 */
export function HomePageClient() {
  const router = useRouter();
  const calendar = useFeatureEnabled(CALENDAR_FEATURE);
  const { data: menu } = useMenu();
  const { isAdmin, isLoading: authLoading } = useAuth();
  const gettingStarted = useGettingStarted(isAdmin);
  const [continued, setContinued] = useState(false);
  // An administrator waits for the answer; a failed one forwards like for everybody else.
  const deciding = authLoading || (isAdmin && gettingStarted.isPending);
  const showCard = !continued && gettingStarted.data?.show === true;

  const forward = useCallback(() => {
    if (calendar) {
      router.replace("/calendar");
      return;
    }
    if (!menu) return;
    const href =
      firstPage(menu.favoritesMenu?.menuItems) ??
      firstPage(menu.mainMenu?.menuItems);
    if (href) router.replace(href);
  }, [calendar, menu, router]);

  useEffect(() => {
    if (!deciding && !showCard) forward();
  }, [deciding, showCard, forward]);

  return (
    <PageShell>
      {showCard && gettingStarted.data && (
        <GettingStartedCard
          status={gettingStarted.data}
          onContinue={() => setContinued(true)}
        />
      )}
    </PageShell>
  );
}
