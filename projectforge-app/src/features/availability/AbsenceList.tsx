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

import type { VacationExportRow } from '@projectforge/shared/rs/availability';
import { StyleSheet, Text, View } from 'react-native';

import { t } from '../../core/i18n/translations';
import { useColors } from '../../core/ui/colors';
import { absenceLines } from './availability';

/** Below the chart, per person the absences as text: period and kind (a vacation in progress, being reachable lighter). */
export function AbsenceList({ rows }: { rows: VacationExportRow[] }) {
  const colors = useColors();
  return (
    <View style={styles.list}>
      {rows.map((row) => {
        const lines = absenceLines(row);
        return (
          <View key={row.user.id} style={styles.person}>
            <Text style={[styles.name, { color: colors.text }]}>{row.user.displayName ?? ''}</Text>
            {lines.length === 0 ? (
              <Text style={[styles.text, { color: colors.textMuted }]}>{t('vacation.quickView.empty')}</Text>
            ) : (
              lines.map((line) => (
                <View key={line.key} style={[styles.line, line.tentative && styles.tentative]}>
                  <Text style={[styles.period, { color: colors.text }]}>{line.period}</Text>
                  <Text style={[styles.text, styles.kind, { color: colors.text }]}>{line.text}</Text>
                </View>
              ))
            )}
          </View>
        );
      })}
    </View>
  );
}

const styles = StyleSheet.create({
  list: { padding: 16, gap: 16 },
  person: { gap: 4 },
  name: { fontSize: 15, fontWeight: '600' },
  line: { flexDirection: 'row', gap: 12 },
  tentative: { opacity: 0.7 },
  period: { fontSize: 14, minWidth: 104, fontVariant: ['tabular-nums'] },
  text: { fontSize: 14 },
  kind: { flex: 1 },
});
