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
import { useEffect, useState } from 'react';
import { ActivityIndicator, Pressable, SectionList, StyleSheet, Text, TextInput, View } from 'react-native';

import { errorText, t } from '../../core/i18n/translations';
import { useColors } from '../../core/ui/colors';
import { TitledTabSheet } from '../../core/ui/TitledTabSheet';
import { availability } from './availabilityStore';

/** The answer waits for a pause in the typing. */
const DEBOUNCE = 250;

type Found = { groups: VacationExportRef[]; persons: VacationExportRef[] };
type Hit = VacationExportRef & { group: boolean };

/**
 * The search for a person to add (the users the user may pick, VacationExportRest.users): names, username or email;
 * with [withGroups] also for a group (VacationExportRest.groups, by its name; listed first, as there are few). The
 * chosen ones ([chosen], [chosenGroups]) are marked, a tap adds ([onPick], [onPickGroup]) and the sheet stays open for
 * the next one.
 */
export function PersonSearchSheet({
  open,
  chosen,
  chosenGroups = [],
  withGroups = false,
  onPick,
  onPickGroup,
  onClose,
}: {
  open: boolean;
  chosen: number[];
  chosenGroups?: number[];
  withGroups?: boolean;
  onPick: (person: VacationExportRef) => void;
  onPickGroup?: (group: VacationExportRef) => void;
  onClose: () => void;
}) {
  const colors = useColors();
  const [input, setInput] = useState('');
  const [result, setResult] = useState<({ term: string } & Found) | { term: string; error: unknown } | null>(null);
  const term = input.trim();

  // Closed, the next search starts empty.
  const [wasOpen, setWasOpen] = useState(open);
  if (wasOpen !== open) {
    setWasOpen(open);
    if (!open) setInput('');
  }

  useEffect(() => {
    if (!open || term.length === 0) return;
    let current = true;
    const timer = setTimeout(() => {
      const repository = availability.repository();
      if (repository == null) return;
      Promise.all([
        withGroups ? repository.searchGroups(term) : Promise.resolve([]),
        repository.searchUsers(term),
      ]).then(
        ([groups, persons]) => current && setResult({ term, groups, persons }),
        (error: unknown) => current && setResult({ term, error }),
      );
    }, DEBOUNCE);
    return () => {
      current = false;
      clearTimeout(timer);
    };
  }, [open, term, withGroups]);

  const shown = result != null && result.term === term ? result : null;
  let body;
  if (term.length === 0)
    body = (
      <Text style={[styles.hint, { color: colors.textMuted }]}>
        {withGroups ? t('vacation.export.selectHint') : t('vacation.quickView.selectHint')}
      </Text>
    );
  else if (shown == null) body = <ActivityIndicator style={styles.hint} />;
  else if ('error' in shown) body = <Text style={[styles.hint, { color: colors.danger }]}>{errorText(shown.error)}</Text>;
  else if (shown.persons.length === 0 && shown.groups.length === 0)
    body = <Text style={[styles.hint, { color: colors.textMuted }]}>{t('nothingFound')}</Text>;
  else {
    const sections = [
      { title: t('app.availability.groups'), data: shown.groups.map((it): Hit => ({ ...it, group: true })) },
      { title: t('vacation.export.persons'), data: shown.persons.map((it): Hit => ({ ...it, group: false })) },
    ].filter((it) => it.data.length > 0);
    body = (
      <SectionList
        sections={sections}
        keyExtractor={(it) => `${it.group ? 'g' : 'u'}${it.id}`}
        keyboardShouldPersistTaps="handled"
        stickySectionHeadersEnabled={false}
        renderSectionHeader={({ section }) =>
          withGroups ? (
            <Text style={[styles.section, { color: colors.textMuted }]}>{section.title}</Text>
          ) : null
        }
        renderItem={({ item }) => {
          const picked = (item.group ? chosenGroups : chosen).includes(item.id);
          return (
            <Pressable
              style={[styles.row, { borderColor: colors.border }]}
              accessibilityRole="button"
              accessibilityState={{ selected: picked }}
              disabled={picked}
              onPress={() => (item.group ? onPickGroup?.(item) : onPick(item))}
            >
              {withGroups && (
                <Ionicons
                  name={item.group ? 'people-outline' : 'person-outline'}
                  size={20}
                  color={colors.textMuted}
                />
              )}
              <Text style={[styles.name, { color: picked ? colors.textMuted : colors.text }]} numberOfLines={1}>
                {item.displayName ?? ''}
              </Text>
              <Ionicons
                name={picked ? 'checkmark' : 'add-circle-outline'}
                size={22}
                color={picked ? colors.textMuted : colors.primary}
              />
            </Pressable>
          );
        }}
      />
    );
  }

  return (
    <TitledTabSheet open={open} title={t('app.availability.add')} onClose={onClose}>
      <View style={[styles.searchBox, { backgroundColor: colors.surface }]}>
        <Ionicons name="search" size={18} color={colors.textMuted} />
        <TextInput
          style={[styles.search, { color: colors.text }]}
          value={input}
          onChangeText={setInput}
          placeholder={t('search')}
          placeholderTextColor={colors.textMuted}
          autoFocus={open}
          autoCorrect={false}
          autoCapitalize="none"
          clearButtonMode="while-editing"
        />
      </View>
      {body}
    </TitledTabSheet>
  );
}

const styles = StyleSheet.create({
  searchBox: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    margin: 12,
    paddingHorizontal: 12,
    borderRadius: 10,
  },
  search: { flex: 1, fontSize: 16, paddingVertical: 10 },
  hint: { padding: 16, textAlign: 'center' },
  section: { paddingHorizontal: 16, paddingTop: 12, paddingBottom: 4, fontSize: 13, fontWeight: '600' },
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    paddingHorizontal: 16,
    paddingVertical: 12,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  name: { flex: 1, fontSize: 16 },
});
