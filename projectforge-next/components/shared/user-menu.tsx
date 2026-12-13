"use client";

import { useTranslations } from "next-intl";
import { usePathname } from "next/navigation";
import { HugeiconsIcon } from "@hugeicons/react";
import { ArrowDown01Icon, HelpCircleIcon } from "@hugeicons/core-free-icons";
import { cn } from "@/lib/utils";
import { isInApp } from "@/lib/app-mode";
import { userGuideUrl } from "@/lib/user-guide-url";
import { userGuideAnchor } from "@/lib/user-guide-anchors";
import { useLocale } from "@/i18n/locale-provider";
import type { MenuItem } from "@/lib/rs/types";
import { buttonVariants } from "@/components/ui/button";
import {
  MenubarContent,
  MenubarItem,
  MenubarMenu,
  MenubarSeparator,
  MenubarTrigger,
} from "@/components/ui/menubar";
import { GuardedLink } from "@/components/shared/guarded-link";
import { MENU_HOVER_CLASS, MenuLink } from "@/components/shared/menu-link";
import { MenuCounterBadge } from "@/components/shared/menu-counter-badge";
import { ThemeMenu } from "@/components/shared/theme-menu";
import { UserAvatar } from "@/components/shared/user-avatar";
import { useAuth } from "@/hooks/use-auth";
import { useReportMenuUsage } from "@/hooks/use-report-menu-usage";

const MY_ACCOUNT_PATH = "/myAccount";
const COMPANY_URL = "https://www.micromata.de";
/** The section id of the avatar in MyAccountForm. */
const AVATAR_SECTION = "avatar";
const AVATAR_HREF = `${MY_ACCOUNT_PATH}#${AVATAR_SECTION}`;

/**
 * "My account" menu on the right of the nav bar; logout is handled in-app, not as a link.
 * Belongs inside the nav's `Menubar`.
 *
 * MenuRest builds this menu with a single top-level item carrying the user's name and hangs
 * the real entries below it (see MenuRest.getMenu), so the entries are one level down.
 *
 * The avatar in front of the name is no part of the menu but a link to the avatar section of My account;
 * name and chevron open the menu.
 */
export function UserMenu({
  items,
  username,
  userId,
  avatarVersion,
  onLogout,
}: {
  items: MenuItem[];
  username: string;
  /** The own avatar in front of the name (see UserAvatar). */
  userId?: number | null;
  avatarVersion?: number | null;
  onLogout: () => void;
}) {
  const t = useTranslations("menu");
  const tUser = useTranslations("user");
  const report = useReportMenuUsage();
  // Tolerate a flat menu too: the wrapper is MenuRest's doing, not part of the contract.
  const entries = items.flatMap((item) => item.subMenu ?? [item]);
  // Logout is handled in-app, not as a link, and belongs at the bottom below the appearance toggle.
  const isLogout = (item: MenuItem) =>
    item.key === "LOGOUT" || item.url === "logout";
  const linkEntries = entries.filter((item) => !isLogout(item));
  // In the WebView of the app, a logout would be undone at once (the app opens a new session with its token):
  // logging out is the app's own menu.
  const hasLogout = entries.some(isLogout) && !isInApp();
  const pathname = usePathname();

  return (
    <MenubarMenu>
      <GuardedLink
        href={AVATAR_HREF}
        aria-label={`${t("myAccount")}: ${tUser("avatar._")}`}
        className={cn(
          buttonVariants({ variant: "ghost", size: "icon" }),
          "shrink-0 rounded-full"
        )}
        onClick={(event) => {
          // Already on My account, the link would only replace the url: jump by the hash, which the
          // form follows (see EditPageShell). Set to the same hash, it is announced by hand.
          if (pathname !== MY_ACCOUNT_PATH) return;
          event.preventDefault();
          if (window.location.hash === `#${AVATAR_SECTION}`) {
            window.dispatchEvent(new HashChangeEvent("hashchange"));
          } else {
            window.location.hash = AVATAR_SECTION;
          }
        }}
      >
        <UserAvatar
          name={username}
          userId={userId}
          avatarVersion={avatarVersion}
          className="size-6 text-[10px]"
        />
      </GuardedLink>
      <MenubarTrigger
        className={cn(
          buttonVariants({ variant: "ghost", size: "sm" }),
          "max-w-48 shrink-0 cursor-pointer"
        )}
        aria-label={t("myAccount")}
      >
        {/* Below sm the avatar beside it says who it is: the name would push the row off the screen. */}
        <span className="truncate max-sm:hidden">{username}</span>
        {/* Same icon and size as a favourites folder, so both read as openable. */}
        <HugeiconsIcon icon={ArrowDown01Icon} size={14} className="shrink-0" />
      </MenubarTrigger>
      <MenubarContent align="end">
        {linkEntries.map((item) => (
          <MenubarItem key={item.key ?? item.url ?? item.title} asChild>
            <MenuLink
              url={item.url}
              newWindow={item.newWindow}
              onClick={() => report(item.key)}
              className={MENU_HOVER_CLASS}
            >
              <span className="truncate">{item.title}</span>
              {/* "2FA setup" carries a counter; without this it would be lost here. */}
              <MenuCounterBadge badge={item.badge} />
            </MenuLink>
          </MenubarItem>
        ))}
        <MenubarSeparator />
        <ThemeMenu />
        <HelpEntry />
        <StatusEntries />
        {hasLogout && (
          <>
            <MenubarSeparator />
            <MenubarItem className={MENU_HOVER_CLASS} onSelect={onLogout}>
              {entries.find(isLogout)?.title}
            </MenubarItem>
          </>
        )}
      </MenubarContent>
    </MenubarMenu>
  );
}

/** The user guide on the website, at the chapter of the current page, in the user's language and a new tab. */
function HelpEntry() {
  const t = useTranslations("statusBar");
  const { locale } = useLocale();
  const pathname = usePathname();
  return (
    <MenubarItem asChild className={MENU_HOVER_CLASS}>
      <a
        href={userGuideUrl(locale, userGuideAnchor(pathname))}
        target="_blank"
        rel="noreferrer"
      >
        <HugeiconsIcon icon={HelpCircleIcon} />
        <span className="truncate">{t("help")}</span>
      </a>
    </MenubarItem>
  );
}

/**
 * What the status bar shows, for a narrow or low screen, where that bar is hidden (see StatusBar): the changelog with
 * version and build date, and the copyright.
 */
function StatusEntries() {
  const t = useTranslations("statusBar");
  const { systemData } = useAuth();
  if (!systemData?.version) return null;
  return (
    <div className="roomy:hidden">
      <MenubarSeparator />
      <MenubarItem asChild className={MENU_HOVER_CLASS}>
        <GuardedLink href="/changelog" className="flex flex-col items-start">
          <span>{t("changelog")}</span>
          <span className="text-xs text-muted-foreground">
            {t("version", {
              version: systemData.version,
              buildDate: systemData.buildDate,
            })}
          </span>
        </GuardedLink>
      </MenubarItem>
      <MenubarItem asChild className={MENU_HOVER_CLASS}>
        <a
          href={COMPANY_URL}
          target="_blank"
          rel="noreferrer"
          className="text-xs text-muted-foreground"
        >
          {t("copyright", { years: systemData.copyRightYears ?? "" })}
        </a>
      </MenubarItem>
    </div>
  );
}
