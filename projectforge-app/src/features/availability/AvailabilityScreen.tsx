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

import type { VacationExportRef } from '@projectforge/shared/rs/availability';
import { Ionicons } from '@expo/vector-icons';
import { useState } from 'react';
import { ActivityIndicator, FlatList, Pressable, RefreshControl, ScrollView, StyleSheet, Text, View } from 'react-native';

import { errorText, t } from '../../core/i18n/translations';
import { useColors } from '../../core/ui/colors';
import { ErrorView } from '../../core/ui/ErrorView';
import { HeaderAction, ScreenHeader } from '../../core/ui/ScreenHeader';
import { Weeks, WEEKS } from './availability';
import { availability, useAvailability } from './availabilityStore';
import { PersonAvailability } from './PersonAvailability';
import { PersonSearchSheet } from './PersonSearchSheet';

/**
 * The availability of persons, as next's quick view "Verfügbarkeit auf einen Blick": the persons chosen last (chips,
 * × removes one; "+" searches for more, [me] adds the user with one tap) and the period of 4, 8 or 12 weeks, then per
 * person the bar of the days and the absences as text. Nothing of it is stored on the server.
 */
export function AvailabilityScreen({ me }: { me: VacationExportRef | null }) {
  const colors = useColors();
  const state = useAvailability();
  const [searching, setSearching] = useState(false);
  const [refreshing, setRefreshing] = useState(false);
  const { persons, weeks } = state.choice;
  const chosen = persons.map((it) => it.id);

  const pullToRefresh = async () => {
    setRefreshing(true);
    await availability.refresh();
    setRefreshing(false);
  };

  let body;
  if (persons.length === 0) {
    body = <Text style={[styles.hint, { color: colors.textMuted }]}>{t('vacation.quickView.selectHint')}</Text>;
  } else if (state.view == null) {
    body = state.error ? (
      <ErrorView message={errorText(state.error)} onRetry={() => void availability.refresh()} />
    ) : (
      <ActivityIndicator style={styles.fill} />
    );
  } else {
    const { view, fromCache } = state.view;
    body = (
      <FlatList
        data={view.rows}
        keyExtractor={(row) => String(row.user.id)}
        contentContainerStyle={styles.list}
        refreshControl={<RefreshControl refreshing={refreshing} onRefresh={() => void pullToRefresh()} />}
        ListHeaderComponent={
          fromCache || state.error ? (
            <Text style={[styles.notice, { color: colors.danger }]}>
              {fromCache ? t('app.availability.offline') : errorText(state.error)}
            </Text>
          ) : undefined
        }
        renderItem={({ item }) => <PersonAvailability row={item} days={view.days} />}
      />
    );
  }

  return (
    <View style={[styles.fill, { backgroundColor: colors.background }]}>
      <ScreenHeader title={t('availability.title')}>
        {state.loading && <ActivityIndicator />}
        <HeaderAction icon="refresh" label={t('refresh')} onPress={() => void availability.refresh()} />
      </ScreenHeader>
      <ScrollView
        horizontal
        style={styles.chipsScroll}
        contentContainerStyle={styles.chips}
        showsHorizontalScrollIndicator={false}
        keyboardShouldPersistTaps="handled"
      >
        {persons.map((person) => (
          <Chip
            key={person.id}
            label={person.displayName ?? ''}
            icon="close"
            accessibilityLabel={t('app.availability.remove', person.displayName ?? '')}
            onPress={() => availability.remove(person.id)}
          />
        ))}
        {me && !chosen.includes(me.id) && (
          <Chip label={t('app.availability.me')} icon="person-add-outline" onPress={() => availability.add(me)} outlined />
        )}
        <Chip label={t('app.availability.add')} icon="add" onPress={() => setSearching(true)} outlined />
      </ScrollView>
      <View style={styles.weeksRow}>
        <Text style={[styles.weeksLabel, { color: colors.textMuted }]}>{t('vacation.quickView.weeks')}</Text>
        {WEEKS.map((it) => (
          <WeeksButton key={it} weeks={it} selected={it === weeks} onPress={() => availability.setWeeks(it)} />
        ))}
      </View>
      {body}
      <PersonSearchSheet
        open={searching}
        chosen={chosen}
        onPick={(person) => availability.add(person)}
        onClose={() => setSearching(false)}
      />
    </View>
  );
}

function Chip({
  label,
  icon,
  onPress,
  outlined = false,
  accessibilityLabel,
}: {
  label: string;
  icon: 'close' | 'add' | 'person-add-outline';
  onPress: () => void;
  outlined?: boolean;
  accessibilityLabel?: string;
}) {
  const colors = useColors();
  return (
    <Pressable
      style={[
        styles.chip,
        outlined
          ? { borderColor: colors.primary, borderWidth: 1 }
          : { backgroundColor: colors.surface, borderColor: colors.border, borderWidth: StyleSheet.hairlineWidth },
      ]}
      accessibilityRole="button"
      accessibilityLabel={accessibilityLabel ?? label}
      onPress={onPress}
    >
      {outlined && <Ionicons name={icon} size={16} color={colors.primary} />}
      <Text style={[styles.chipText, { color: outlined ? colors.primary : colors.text }]} numberOfLines={1}>
        {label}
      </Text>
      {!outlined && <Ionicons name={icon} size={16} color={colors.textMuted} />}
    </Pressable>
  );
}

function WeeksButton({ weeks, selected, onPress }: { weeks: Weeks; selected: boolean; onPress: () => void }) {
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
      accessibilityLabel={`${weeks} ${t('vacation.quickView.weeks')}`}
      onPress={onPress}
    >
      <Text style={{ color: selected ? colors.onPrimary : colors.text, fontWeight: '600' }}>{weeks}</Text>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  fill: { flex: 1 },
  hint: { padding: 24, textAlign: 'center', fontSize: 15 },
  list: { padding: 12, gap: 12 },
  notice: { paddingBottom: 4 },
  chipsScroll: { flexGrow: 0 },
  chips: { paddingHorizontal: 12, paddingTop: 10, gap: 8, alignItems: 'center' },
  chip: { flexDirection: 'row', alignItems: 'center', gap: 6, height: 32, paddingHorizontal: 12, borderRadius: 16 },
  chipText: { fontSize: 14, maxWidth: 180 },
  weeksRow: { flexDirection: 'row', alignItems: 'center', gap: 8, paddingHorizontal: 12, paddingVertical: 10 },
  weeksLabel: { fontSize: 14, marginRight: 4 },
  weeks: { minWidth: 40, height: 32, borderRadius: 8, borderWidth: 1, alignItems: 'center', justifyContent: 'center' },
});
