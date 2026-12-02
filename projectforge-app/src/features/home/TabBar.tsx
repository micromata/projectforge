/////////////////////////////////////////////////////////////////////////////
//
// Project ProjectForge Community Edition
//         www.projectforge.org
//
// Copyright (C) 2001-2026 Micromata GmbH, Germany (www.micromata.com)
//
// ProjectForge is dual-licensed.
//
// This community edition is free software; you can redistribute it and/or
// modify it under the terms of the GNU General Public License as published
// by the Free Software Foundation; version 3 of the License.
//
// This community edition is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General
// Public License for more details.
//
// You should have received a copy of the GNU General Public License along
// with this program; if not, see http://www.gnu.org/licenses/.
//
/////////////////////////////////////////////////////////////////////////////

import { Ionicons, MaterialCommunityIcons } from "@expo/vector-icons";
import { Tabs } from "expo-router";
import { ComponentProps, useEffect } from "react";
import {
  Pressable,
  StyleSheet,
  Text,
  useWindowDimensions,
  View,
} from "react-native";
import { useSafeAreaInsets } from "react-native-safe-area-context";

import { CompatibilityIssue } from "../../core/compat/compatibility";
import {
  APP_TABS,
  appSettings,
  RailSide,
} from "../../core/settings/appSettings";
import { t } from "../../core/i18n/translations";
import { useOtherServers } from "../../core/status/otherServers";
import {
  chatEnabled,
  userStatus,
  useUserStatus,
} from "../../core/status/userStatus";
import { severityColor, useColors } from "../../core/ui/colors";
import { buttonOf, tabSheets, useTabSheet } from "../../core/ui/tabSheets";
import { TIMESHEETS_TAB_ENABLED } from "../../core/web/nativePage";
import {
  CHAT_PATH,
  useWebMenuOpen,
  useWebTabStates,
  WebTab,
  webTabs,
} from "../web/webTabs";

/** An icon of Ionicons, or of MaterialCommunityIcons where Ionicons has none matching next's (as the person search). */
type IconName =
  | ComponentProps<typeof Ionicons>["name"]
  | { mci: ComponentProps<typeof MaterialCommunityIcons>["name"] };

/**
 * The width of a field of the bar: the window shared by the fields, but no wider than the maximum and no narrower than
 * the minimum (the height stays 44, Apple's touch target). Below the minimum forward and then back go into the menu.
 */
const MAX_ITEM_WIDTH = 52;
const MIN_ITEM_WIDTH = 38;
/** The height of a field of the rail. */
const RAIL_ITEM_HEIGHT = 44;
/** The horizontal padding of the bar, the top padding of the rail. */
const BAR_PADDING = 4;
const RAIL_PADDING = 4;

/** The browser buttons the bar shows (the menu shows the others). */
export type BrowserButtons = { back: boolean; forward: boolean };

/** The props of a tab bar of expo-router's Tabs (its React Navigation is bundled, not a dependency of its own). */
export type TabBarProps = Parameters<
  NonNullable<ComponentProps<typeof Tabs>["tabBar"]>
>[0];

/** The tabs of the app: route name → icon, label and the web tab it shows (if it is one). */
export const TABS: Record<
  string,
  { icon: IconName; label: () => string; webTab?: WebTab }
> = {
  addresses: { icon: "people-outline", label: () => t("menu.addressList") },
  timesheets: {
    icon: "time-outline",
    label: () => t("timesheet.title.heading"),
  },
  availability: {
    icon: { mci: "account-search-outline" },
    label: () => t("availability.title"),
  },
  pages: { icon: "globe-outline", label: () => t("app.web"), webTab: "pages" },
  chat: {
    icon: "chatbubbles-outline",
    label: () => t("chat.title"),
    webTab: "chat",
  },
};

function TabIcon({ icon, color }: { icon: IconName; color: string }) {
  return typeof icon === "string" ? (
    <Ionicons name={icon} size={24} color={color} />
  ) : (
    <MaterialCommunityIcons name={icon.mci} size={26} color={color} />
  );
}

export function compatibilityText(issue: CompatibilityIssue): string {
  return issue.kind === "appTooOld"
    ? t("app.compatibility.appTooOld", issue.minVersion)
    : t("app.compatibility.serverTooOld", issue.minVersion);
}

/**
 * The navigation of the app: slim, icons only (the label is their accessibility label), with the bell and the "more"
 * menu at its end (on a web tab with the browser functions first), so they are there on every tab (the pages bring
 * their own header). Before the bell, on a web tab, back and forward of its pages (the WebView has no browser buttons;
 * only as far as the bar has room for them at the minimum width, forward first, else they are in the menu), dimmed if
 * there is nothing to go to; on the other tabs their places stay empty. The fields share the width of the window (a
 * grid between a minimum and a maximum width); how many there are depends on the window only, not on the tab, so no
 * icon moves when changing the tab. The bell and the menu open a sheet over the tabs
 * ([tabSheets]), the bar stays below it (also below the settings and the server switch of the menu); the button again or a tab closes it. The "more" button counts the open notifications of the other logins (their servers push too).
 * The chat tab is missing if the chat is switched off on the server; tapped again it leads back to its rooms. The
 * pages tab shows its page (the globe turns into a menu icon, which opens the menu; the globe then closes it again).
 * [rail]: in landscape a column at this side (as the Flutter app's navigation rail; left or right as chosen in the
 * settings), the bell and the menu at its bottom. [onSize]: the size of the bar, the sheets leave it free.
 * [onBrowserButtons]: the browser buttons the bar shows (the menu shows the others).
 */
export function TabBar({
  state,
  navigateToTab,
  issue,
  rail = null,
  onSize,
  onBrowserButtons,
}: TabBarProps & {
  issue: CompatibilityIssue | null;
  rail?: RailSide | null;
  onSize?: (size: { width: number; height: number }) => void;
  onBrowserButtons?: (buttons: BrowserButtons) => void;
}) {
  const colors = useColors();
  const insets = useSafeAreaInsets();
  const { status } = useUserStatus();
  const webMenu = useWebMenuOpen();
  const sheet = buttonOf(useTabSheet());
  const focused = state.routes[state.index]?.name;
  const webTab = focused ? TABS[focused]?.webTab : undefined;
  const webState = useWebTabStates()[webTab ?? "pages"];
  const { width, height } = useWindowDimensions();
  const unread = status?.chatUnread ?? 0;
  const openNotifications = status?.notifications?.openCount ?? 0;
  // The other logins' open notifications, at the menu with the server switch.
  const otherOpen = useOtherServers().reduce(
    (sum, it) => sum + it.openCount,
    0,
  );

  // The chat switched off on the server while it is shown: back to the address book.
  const chatOff = focused === "chat" && status != null && !chatEnabled(status);
  const addressesKey = state.routes.find((it) => it.name === "addresses")?.key;
  useEffect(() => {
    if (chatOff && addressesKey) navigateToTab(addressesKey);
  }, [chatOff, addressesKey, navigateToTab]);

  // The app starts with the tab shown last, also if it was reached by a link or a push.
  useEffect(() => {
    const tab = APP_TABS.find((it) => it === focused);
    if (tab) appSettings.setLastTab(tab);
  }, [focused]);

  const routes = state.routes.filter(
    (route) =>
      TABS[route.name] &&
      (route.name !== "chat" || chatEnabled(status)) &&
      (route.name !== "timesheets" || TIMESHEETS_TAB_ENABLED),
  );

  // As many browser buttons (back, then forward) as fit with the tabs, the bell and the menu at the minimum size: side by
  // side in the bar, one below the other in the rail.
  const fits = (fields: number) =>
    rail != null
      ? fields * RAIL_ITEM_HEIGHT + RAIL_PADDING + insets.bottom <= height
      : fields * MIN_ITEM_WIDTH + BAR_PADDING <= width;
  const browserCount =
    [2, 1].find((count) => fits(routes.length + 2 + count)) ?? 0;
  const withBack = browserCount >= 1;
  const withForward = browserCount >= 2;
  useEffect(
    () => onBrowserButtons?.({ back: withBack, forward: withForward }),
    [withBack, withForward, onBrowserButtons],
  );
  const fields = routes.length + 2 + browserCount;
  const itemWidth =
    rail != null
      ? MAX_ITEM_WIDTH
      : Math.max(
          MIN_ITEM_WIDTH,
          Math.min(MAX_ITEM_WIDTH, Math.floor((width - BAR_PADDING) / fields)),
        );
  const item =
    rail != null
      ? [styles.item, { minWidth: itemWidth }]
      : [styles.item, { width: itemWidth }];
  // The badges at the icon (24 wide in the middle of the field), however wide the field is.
  const badge = [styles.badge, { left: itemWidth / 2 + 4 }];
  const browserButton = (key: "back" | "forward") => {
    const back = key === "back";
    if (webTab == null)
      return <View key={key} testID="browser-placeholder" style={item} />;
    const enabled = back ? webState.canGoBack : webState.canGoForward;
    return (
      <Pressable
        key={key}
        style={item}
        accessibilityRole="button"
        accessibilityLabel={back ? t("back") : t("app.web.forward")}
        accessibilityState={{ disabled: !enabled }}
        disabled={!enabled}
        onPress={() => {
          // Not behind a menu or sheet: they close, the page is shown.
          tabSheets.close();
          if (webTab === "pages") webTabs.setMenu(false);
          const handle = webTabs.handle(webTab);
          if (back) handle?.goBack();
          else handle?.goForward();
        }}
      >
        <Ionicons
          name={back ? "chevron-back" : "chevron-forward"}
          size={24}
          color={colors.textMuted}
          style={enabled ? undefined : styles.disabled}
        />
      </Pressable>
    );
  };

  return (
    <View
      style={[
        rail
          ? [styles.rail, rail === "left" ? styles.railLeft : styles.railRight]
          : styles.bar,
        {
          backgroundColor: colors.surface,
          borderColor: colors.border,
          paddingBottom: insets.bottom,
        },
      ]}
      onLayout={(event) => onSize?.(event.nativeEvent.layout)}
    >
      {routes.map((route) => {
        const tab = TABS[route.name];
        const active = route.name === focused;
        return (
          <Pressable
            key={route.key}
            style={item}
            accessibilityRole="tab"
            accessibilityLabel={
              route.name === "pages" && active && !webMenu
                ? t("menu.main.title")
                : tab.label()
            }
            accessibilityState={{ selected: active }}
            onPress={() => {
              // A sheet over the tabs closes, whichever tab is tapped.
              tabSheets.close();
              if (active && route.name === "chat") {
                webTabs.open("chat", CHAT_PATH);
                return;
              }
              // The pages tab shows its page (the menu only if there is none yet); on the page the button is the
              // menu button, opening the menu, and the globe closes it again.
              if (route.name === "pages") {
                if (active) {
                  webTabs.toggleMenu();
                  return;
                }
                if (webTabs.getStates().pages.hasPage) webTabs.setMenu(false);
              }
              if (active) return;
              navigateToTab(route.key);
              // The badges at once (e.g. leaving the chat), not after the next poll.
              void userStatus.refresh();
            }}
          >
            <TabIcon
              icon={
                route.name === "pages" && active
                  ? webMenu
                    ? "globe"
                    : "menu"
                  : tab.icon
              }
              color={active ? colors.primary : colors.textMuted}
            />
            {route.name === "chat" && unread > 0 && (
              <View style={[...badge, { backgroundColor: colors.badge }]}>
                <Text style={styles.badgeText}>
                  {unread > 99 ? "99+" : unread}
                </Text>
              </View>
            )}
          </Pressable>
        );
      })}
      <View style={styles.spacer} />
      {withBack && browserButton("back")}
      {withForward && browserButton("forward")}
      <Pressable
        style={item}
        accessibilityLabel={t("notification.center")}
        onPress={() => tabSheets.toggle("notifications")}
      >
        <Ionicons
          name={
            openNotifications > 0 ? "notifications" : "notifications-outline"
          }
          size={24}
          color={sheet === "notifications" ? colors.primary : colors.textMuted}
        />
        {openNotifications > 0 && (
          <View
            style={[
              ...badge,
              {
                backgroundColor:
                  severityColor(colors, status?.notifications?.maxSeverity) ??
                  colors.badge,
              },
            ]}
          >
            <Text style={styles.badgeText}>
              {openNotifications > 99 ? "99+" : openNotifications}
            </Text>
          </View>
        )}
      </Pressable>
      <Pressable
        style={item}
        accessibilityLabel={t("app.menu.more")}
        onPress={() => tabSheets.toggle("more")}
      >
        <Ionicons
          name="ellipsis-horizontal-circle-outline"
          size={24}
          color={
            issue
              ? colors.danger
              : sheet === "more"
                ? colors.primary
                : colors.textMuted
          }
        />
        {otherOpen > 0 && (
          <View style={[...badge, { backgroundColor: colors.badge }]}>
            <Text style={styles.badgeText}>
              {otherOpen > 99 ? "99+" : otherOpen}
            </Text>
          </View>
        )}
      </Pressable>
    </View>
  );
}

const styles = StyleSheet.create({
  bar: {
    flexDirection: "row",
    alignItems: "center",
    borderTopWidth: StyleSheet.hairlineWidth,
    paddingHorizontal: BAR_PADDING / 2,
  },
  rail: {
    flexDirection: "column",
    alignItems: "center",
    paddingTop: RAIL_PADDING,
  },
  railLeft: { borderRightWidth: StyleSheet.hairlineWidth },
  railRight: { borderLeftWidth: StyleSheet.hairlineWidth },
  item: { height: 44, alignItems: "center", justifyContent: "center" },
  disabled: { opacity: 0.35 },
  spacer: { flex: 1 },
  badge: {
    position: "absolute",
    top: 4,
    minWidth: 18,
    height: 18,
    borderRadius: 9,
    paddingHorizontal: 4,
    alignItems: "center",
    justifyContent: "center",
  },
  badgeText: { color: "#fff", fontSize: 11, fontWeight: "600" },
});
