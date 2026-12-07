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

import type { VacationExportRef } from "@projectforge/shared/rs/availability";
import { Ionicons } from "@expo/vector-icons";
import { useEffect, useState } from "react";
import {
  ActivityIndicator,
  Alert,
  Pressable,
  RefreshControl,
  ScrollView,
  useWindowDimensions,
  StyleSheet,
  Text,
  View,
} from "react-native";

import { errorText, t } from "../../core/i18n/translations";
import { useColors } from "../../core/ui/colors";
import { useUserStatus } from "../../core/status/userStatus";
import { ErrorView } from "../../core/ui/ErrorView";
import { HeaderAction, ScreenHeader } from "../../core/ui/ScreenHeader";
import {
  groupsSupported,
  rowsWithEntries,
  Weeks,
  WEEKS,
} from "./availability";
import {
  availability,
  currentFavorite,
  useAvailability,
} from "./availabilityStore";
import { AbsenceList } from "./AbsenceList";
import {
  AvailabilityChartBody,
  AvailabilityChartHeader,
  useChartScroll,
} from "./AvailabilityChart";
import { FavoritesSheet } from "./FavoritesSheet";
import { PersonSearchSheet } from "./PersonSearchSheet";

/**
 * The availability of persons, as next's quick view "Verfügbarkeit auf einen Blick": the persons and groups chosen last
 * (one line of their names; a tap shows them as chips to change them, wrapping so that "+" stays in view; only the ×
 * removes one, "+" searches for more, [me] adds the user with one tap, "remove all" (asked first) all of them; groups only if the server shows their members,
 * from 9.2.18 on) and the period of 4, 8 or 12 weeks, then the chart of the persons' absences (as next's team chart,
 * the members of the groups after the persons; its dates stay at the top when scrolling down) and below it their
 * absences as text. The star opens the favorites of the team vacation calendar (shared with next): choose, save the
 * choice as a new one, delete. The funnel shows only the persons with an entry in the period (the number of the others
 * as a notice). Only the favorites are stored on the server.
 */
export function AvailabilityScreen({ me }: { me: VacationExportRef | null }) {
  const colors = useColors();
  const state = useAvailability();
  const [searching, setSearching] = useState(false);
  const [choosingFavorite, setChoosingFavorite] = useState(false);
  const [refreshing, setRefreshing] = useState(false);
  const [editing, setEditing] = useState(false);
  const scrollX = useChartScroll();
  const { height: windowHeight } = useWindowDimensions();
  const withGroups = groupsSupported(
    useUserStatus().status?.systemData?.version,
  );
  const { persons, weeks } = state.choice;
  const groups = withGroups ? state.choice.groups : [];
  const chosen = persons.map((it) => it.id);
  // Of the choice shown: without the groups a server without them hides.
  const favorite = currentFavorite(state.favorites, {
    ...state.choice,
    groups,
  });
  const nothingChosen = persons.length === 0 && groups.length === 0;
  // Nothing chosen: the chips at once (the hint and "+").
  const expanded = editing || nothingChosen;

  // The server's version known only after the first load: the members of the groups then (only if the view shown
  // lacks them, not a second time on every opening).
  useEffect(() => {
    if (withGroups) availability.refreshIfGroupsMissing();
  }, [withGroups]);

  const removeAll = () =>
    Alert.alert("", t("app.availability.removeAll.question"), [
      { text: t("cancel"), style: "cancel" },
      {
        text: t("app.availability.removeAll"),
        style: "destructive",
        onPress: () => availability.clear(),
      },
    ]);

  const pullToRefresh = async () => {
    setRefreshing(true);
    await availability.refresh();
    setRefreshing(false);
  };

  let body;
  if (nothingChosen) {
    body = (
      <Text style={[styles.hint, { color: colors.textMuted }]}>
        {t("vacation.quickView.selectHint")}
      </Text>
    );
  } else if (state.view == null) {
    body = state.error ? (
      <ErrorView
        message={errorText(state.error)}
        onRetry={() => void availability.refresh()}
      />
    ) : (
      <ActivityIndicator style={styles.fill} />
    );
  } else {
    const { view, fromCache } = state.view;
    const rows = state.choice.onlyWithEntries
      ? rowsWithEntries(view.rows, view.days)
      : view.rows;
    const hidden = view.rows.length - rows.length;
    const notice = fromCache || state.error != null;
    body = (
      <ScrollView
        style={styles.fill}
        // The dates stay at the top while scrolling down, as in next's team chart.
        stickyHeaderIndices={[notice ? 1 : 0]}
        refreshControl={
          <RefreshControl
            refreshing={refreshing}
            onRefresh={() => void pullToRefresh()}
          />
        }
      >
        {notice && (
          <Text style={[styles.notice, { color: colors.danger }]}>
            {fromCache ? t("app.availability.offline") : errorText(state.error)}
          </Text>
        )}
        <AvailabilityChartHeader days={view.days} scrollX={scrollX} />
        <AvailabilityChartBody
          rows={rows}
          days={view.days}
          scrollX={scrollX}
        />
        {hidden > 0 && (
          <Text style={[styles.hidden, { color: colors.textMuted }]}>
            {rows.length === 0
              ? t("vacation.quickView.empty")
              : t("vacation.export.withoutEntriesHidden", hidden)}
          </Text>
        )}
        <AbsenceList rows={rows} />
      </ScrollView>
    );
  }

  return (
    <View style={[styles.fill, { backgroundColor: colors.background }]}>
      <ScreenHeader title={t("availability.title")}>
        {state.loading && <ActivityIndicator />}
        <HeaderAction
          icon={state.choice.onlyWithEntries ? "funnel" : "funnel-outline"}
          label={t("vacation.export.onlyWithEntries")}
          color={state.choice.onlyWithEntries ? colors.primary : undefined}
          onPress={() =>
            availability.setOnlyWithEntries(!state.choice.onlyWithEntries)
          }
        />
        <HeaderAction
          icon={favorite ? "star" : "star-outline"}
          label={t("favorites")}
          onPress={() => setChoosingFavorite(true)}
        />
        <HeaderAction
          icon="refresh"
          label={t("refresh")}
          onPress={() => void availability.refresh()}
        />
      </ScreenHeader>
      <View style={styles.choiceRow}>
        <Pressable
          style={styles.summary}
          accessibilityRole="button"
          accessibilityLabel={t("edit")}
          accessibilityState={{ expanded }}
          disabled={nothingChosen}
          onPress={() => setEditing(!editing)}
        >
          <Ionicons name="people-outline" size={20} color={colors.textMuted} />
          {!nothingChosen && (
            <View style={[styles.count, { backgroundColor: colors.primary }]}>
              <Text style={[styles.countText, { color: colors.onPrimary }]}>
                {persons.length + groups.length}
              </Text>
            </View>
          )}
          <Text
            style={[styles.summaryText, { color: colors.text }]}
            numberOfLines={1}
          >
            {[...groups, ...persons]
              .map((it) => it.displayName ?? "")
              .join(", ")}
          </Text>
          {!nothingChosen && (
            <Ionicons
              name={expanded ? "chevron-up" : "chevron-down"}
              size={18}
              color={colors.textMuted}
            />
          )}
        </Pressable>
        {WEEKS.map((it) => (
          <WeeksButton
            key={it}
            weeks={it}
            selected={it === weeks}
            onPress={() => availability.setWeeks(it)}
          />
        ))}
      </View>
      {expanded && (
        <ScrollView
          // Only as high as the chips (a scroll view grows by default), at most 40 % of the window.
          style={[styles.chipsScroll, { maxHeight: windowHeight * 0.4 }]}
          contentContainerStyle={styles.chips}
        >
          {groups.map((group) => (
            <PersonChip
              key={`group-${group.id}`}
              name={group.displayName ?? ""}
              group
              onRemove={() => availability.removeGroup(group.id)}
            />
          ))}
          {persons.map((person) => (
            <PersonChip
              key={person.id}
              name={person.displayName ?? ""}
              onRemove={() => availability.remove(person.id)}
            />
          ))}
          {me && !chosen.includes(me.id) && (
            <ActionChip
              label={t("app.availability.me")}
              icon="person-add-outline"
              onPress={() => availability.add(me)}
            />
          )}
          <ActionChip
            label={t("app.availability.add")}
            icon="add"
            onPress={() => setSearching(true)}
          />
          {persons.length + groups.length > 1 && (
            <ActionChip
              label={t("app.availability.removeAll")}
              icon="trash-outline"
              destructive
              onPress={removeAll}
            />
          )}
          {!nothingChosen && (
            <ActionChip
              label={t("finish")}
              icon="chevron-up"
              onPress={() => setEditing(false)}
            />
          )}
        </ScrollView>
      )}
      {body}
      <PersonSearchSheet
        open={searching}
        chosen={chosen}
        chosenGroups={groups.map((it) => it.id)}
        withGroups={withGroups}
        onPick={(person) => availability.add(person)}
        onPickGroup={(group) => availability.addGroup(group)}
        onClose={() => setSearching(false)}
      />
      <FavoritesSheet
        open={choosingFavorite}
        favorites={state.favorites}
        current={favorite?.id}
        canCreate={persons.length > 0 || groups.length > 0}
        onClose={() => {
          setChoosingFavorite(false);
          // A favorite chosen: its names in one line again.
          setEditing(false);
        }}
      />
    </View>
  );
}

/** A chosen person or [group] (with its icon): only the × removes it (a tap on the name does nothing). */
function PersonChip({
  name,
  group = false,
  onRemove,
}: {
  name: string;
  group?: boolean;
  onRemove: () => void;
}) {
  const colors = useColors();
  return (
    <View
      style={[
        styles.chip,
        styles.personChip,
        {
          backgroundColor: colors.surface,
          borderColor: colors.border,
          borderWidth: StyleSheet.hairlineWidth,
        },
      ]}
    >
      {group && (
        <Ionicons name="people-outline" size={16} color={colors.textMuted} />
      )}
      <Text style={[styles.chipText, { color: colors.text }]} numberOfLines={1}>
        {name}
      </Text>
      <Pressable
        style={styles.remove}
        hitSlop={8}
        accessibilityRole="button"
        accessibilityLabel={t("app.availability.remove", name)}
        onPress={onRemove}
      >
        <Ionicons name="close" size={16} color={colors.textMuted} />
      </Pressable>
    </View>
  );
}

/** An outlined chip doing [onPress]; [destructive] in the colour of danger. */
function ActionChip({
  label,
  icon,
  destructive = false,
  onPress,
}: {
  label: string;
  icon: "add" | "person-add-outline" | "chevron-up" | "trash-outline";
  destructive?: boolean;
  onPress: () => void;
}) {
  const colors = useColors();
  const color = destructive ? colors.danger : colors.primary;
  return (
    <Pressable
      style={[styles.chip, { borderColor: color, borderWidth: 1 }]}
      accessibilityRole="button"
      accessibilityLabel={label}
      onPress={onPress}
    >
      <Ionicons name={icon} size={16} color={color} />
      <Text
        style={[styles.chipText, { color }]}
        numberOfLines={1}
      >
        {label}
      </Text>
    </Pressable>
  );
}

function WeeksButton({
  weeks,
  selected,
  onPress,
}: {
  weeks: Weeks;
  selected: boolean;
  onPress: () => void;
}) {
  const colors = useColors();
  return (
    <Pressable
      style={[
        styles.weeks,
        { borderColor: selected ? colors.primary : colors.border },
        selected && { backgroundColor: colors.primary },
      ]}
      accessibilityRole="button"
      accessibilityState={{ selected }}
      accessibilityLabel={`${weeks} ${t("vacation.quickView.weeks")}`}
      onPress={onPress}
    >
      <Text
        style={{
          color: selected ? colors.onPrimary : colors.text,
          fontWeight: "600",
        }}
      >
        {weeks}
      </Text>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  fill: { flex: 1 },
  hint: { padding: 24, textAlign: "center", fontSize: 15 },
  notice: { paddingHorizontal: 16, paddingBottom: 8 },
  hidden: { paddingHorizontal: 12, paddingTop: 8, fontSize: 13 },
  choiceRow: {
    flexDirection: "row",
    alignItems: "center",
    gap: 6,
    paddingHorizontal: 12,
    paddingVertical: 8,
  },
  summary: {
    flex: 1,
    flexDirection: "row",
    alignItems: "center",
    gap: 6,
    minHeight: 32,
    marginRight: 4,
  },
  count: {
    minWidth: 20,
    height: 20,
    borderRadius: 10,
    paddingHorizontal: 5,
    alignItems: "center",
    justifyContent: "center",
  },
  countText: { fontSize: 12, fontWeight: "700" },
  summaryText: { flex: 1, fontSize: 14 },
  chipsScroll: { flexGrow: 0 },
  chips: {
    flexDirection: "row",
    flexWrap: "wrap",
    paddingHorizontal: 12,
    paddingBottom: 10,
    gap: 8,
    alignItems: "center",
  },
  chip: {
    flexDirection: "row",
    alignItems: "center",
    gap: 6,
    height: 32,
    paddingHorizontal: 12,
    borderRadius: 16,
  },
  personChip: { paddingRight: 4, gap: 2 },
  remove: {
    width: 28,
    height: 28,
    alignItems: "center",
    justifyContent: "center",
  },
  chipText: { fontSize: 14, maxWidth: 180 },
  weeks: {
    minWidth: 34,
    height: 28,
    borderRadius: 8,
    borderWidth: 1,
    alignItems: "center",
    justifyContent: "center",
  },
});
