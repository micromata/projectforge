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

import type { VacationExportFavoriteInfo } from '@projectforge/shared/rs/availability';
import { Ionicons } from '@expo/vector-icons';
import { useEffect, useState } from 'react';
import { ActivityIndicator, Alert, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';

import { errorText, t } from '../../core/i18n/translations';
import { useColors } from '../../core/ui/colors';
import { PromptDialog } from '../../core/ui/PromptDialog';
import { TitledTabSheet } from '../../core/ui/TitledTabSheet';
import { availability } from './availabilityStore';

/**
 * The favorites of the team vacation calendar (shared with next's page): a tap chooses the persons and groups of one
 * (as far as they may still be picked) and closes the sheet, the trash deletes one (asked first), at the bottom the
 * choice shown is saved as a new one ([canCreate]: something is chosen). [current] is marked: the choice is its.
 * Renaming and changing a favorite stay in the web.
 */
export function FavoritesSheet({
  open,
  favorites,
  current,
  canCreate,
  onClose,
}: {
  open: boolean;
  favorites: VacationExportFavoriteInfo[] | null;
  current?: number;
  canCreate: boolean;
  onClose: () => void;
}) {
  const colors = useColors();
  const [naming, setNaming] = useState(false);
  const [error, setError] = useState<unknown>(null);

  // Opened, the favorites are loaded again (changed in the web meanwhile), without the error of the last time.
  const [wasOpen, setWasOpen] = useState(open);
  if (wasOpen !== open) {
    setWasOpen(open);
    if (open) setError(null);
  }
  useEffect(() => {
    if (!open) return;
    availability.loadFavorites().catch((e: unknown) => setError(e));
  }, [open]);

  const select = (favorite: VacationExportFavoriteInfo) => {
    availability.selectFavorite(favorite.id).then(
      (result) => {
        if (result === 'applied') onClose();
        else if (result === 'groupsUnsupported') Alert.alert(t('app.availability.favorite.groupsUnsupported'));
        else Alert.alert(t('vacation.export.favorite.nothingPickable'));
      },
      (e: unknown) => Alert.alert(errorText(e)),
    );
  };

  const remove = (favorite: VacationExportFavoriteInfo) =>
    Alert.alert('', t('app.availability.favorite.delete.question', favorite.name), [
      { text: t('cancel'), style: 'cancel' },
      {
        text: t('delete'),
        style: 'destructive',
        onPress: () => {
          availability.deleteFavorite(favorite.id).catch((e: unknown) => Alert.alert(errorText(e)));
        },
      },
    ]);

  let list;
  if (favorites == null)
    list =
      error != null ? (
        <Text style={[styles.hint, { color: colors.danger }]}>{errorText(error)}</Text>
      ) : (
        <ActivityIndicator style={styles.hint} />
      );
  else if (favorites.length === 0)
    list = <Text style={[styles.hint, { color: colors.textMuted }]}>{t('app.availability.favorites.none')}</Text>;
  else
    list = favorites.map((favorite) => {
      const selected = favorite.id === current;
      return (
        <View key={favorite.id} style={[styles.row, { borderColor: colors.border }]}>
          <Pressable
            style={styles.name}
            accessibilityRole="button"
            accessibilityState={{ selected }}
            onPress={() => select(favorite)}
          >
            <Ionicons
              name={selected ? 'star' : 'star-outline'}
              size={20}
              color={selected ? colors.primary : colors.textMuted}
            />
            <Text style={[styles.nameText, { color: colors.text }]} numberOfLines={1}>
              {favorite.name}
            </Text>
          </Pressable>
          <Pressable
            style={styles.delete}
            hitSlop={8}
            accessibilityRole="button"
            accessibilityLabel={`${t('delete')}: ${favorite.name}`}
            onPress={() => remove(favorite)}
          >
            <Ionicons name="trash-outline" size={20} color={colors.danger} />
          </Pressable>
        </View>
      );
    });

  return (
    <TitledTabSheet open={open} title={t('favorites')} onClose={onClose}>
      <ScrollView style={styles.fill}>
        {list}
        <Pressable
          style={[styles.create, { opacity: canCreate ? 1 : 0.4 }]}
          accessibilityRole="button"
          accessibilityState={{ disabled: !canCreate }}
          disabled={!canCreate}
          onPress={() => setNaming(true)}
        >
          <Ionicons name="add-circle-outline" size={22} color={colors.primary} />
          <Text style={[styles.createText, { color: colors.primary }]}>{t('app.availability.favorite.new')}</Text>
        </Pressable>
      </ScrollView>
      <PromptDialog
        visible={naming}
        title={t('app.availability.favorite.new')}
        label={t('name')}
        initial=""
        onDone={(name) => {
          setNaming(false);
          availability.createFavorite(name).catch((e: unknown) => Alert.alert(errorText(e)));
        }}
        onCancel={() => setNaming(false)}
      />
    </TitledTabSheet>
  );
}

const styles = StyleSheet.create({
  fill: { flex: 1 },
  hint: { padding: 16, textAlign: 'center' },
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingRight: 16,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  name: { flex: 1, flexDirection: 'row', alignItems: 'center', gap: 12, paddingHorizontal: 16, paddingVertical: 14 },
  nameText: { flex: 1, fontSize: 16 },
  delete: { width: 32, height: 32, alignItems: 'center', justifyContent: 'center' },
  create: { flexDirection: 'row', alignItems: 'center', gap: 12, paddingHorizontal: 16, paddingVertical: 16 },
  createText: { fontSize: 16, fontWeight: '500' },
});
