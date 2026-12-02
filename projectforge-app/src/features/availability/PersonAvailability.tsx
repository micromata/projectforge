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

import type { VacationChartDay, VacationExportRow } from '@projectforge/shared/rs/availability';
import { StyleSheet, Text, View } from 'react-native';

import { t } from '../../core/i18n/translations';
import { useColors } from '../../core/ui/colors';
import { absenceLines, DayCell, dayCells, today } from './availability';

/** The colours of the chart of next (absence-chart-grid.ts): vacations brand yellow, availability entries brand teal. */
const VACATION = '#ffcb00';
const AVAILABILITY = '#009ba3';

/**
 * A person's absences over the period: a bar of the days (weekends and holidays shaded, today marked; a vacation, half
 * a day as half a cell, an entry of not being available as a full cell, of being reachable as a thin line) and below
 * it the absences as text.
 */
export function PersonAvailability({ row, days }: { row: VacationExportRow; days: VacationChartDay[] }) {
  const colors = useColors();
  const cells = dayCells(row, days);
  const lines = absenceLines(row);
  const now = today();
  return (
    <View style={[styles.card, { backgroundColor: colors.surface }]}>
      <Text style={[styles.name, { color: colors.text }]} numberOfLines={1}>
        {row.user.displayName ?? ''}
      </Text>
      <View style={styles.bar} accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
        {cells.map((cell) => (
          <Cell key={cell.date} cell={cell} isToday={cell.date === now} />
        ))}
      </View>
      {lines.length === 0 ? (
        <Text style={[styles.line, { color: colors.textMuted }]}>{t('vacation.quickView.empty')}</Text>
      ) : (
        lines.map((line) => (
          <View key={line.key} style={[styles.lineRow, line.tentative && styles.tentative]}>
            <Text style={[styles.period, { color: colors.text }]}>{line.period}</Text>
            <Text style={[styles.line, styles.lineText, { color: colors.text }]}>{line.text}</Text>
          </View>
        ))
      )}
    </View>
  );
}

function Cell({ cell, isToday }: { cell: DayCell; isToday: boolean }) {
  const colors = useColors();
  return (
    <View
      style={[
        styles.cell,
        cell.off && { backgroundColor: colors.border },
        cell.weekStart && { borderLeftWidth: StyleSheet.hairlineWidth, borderLeftColor: colors.textMuted },
        isToday && { borderColor: colors.primary, borderWidth: 1 },
      ]}
    >
      {cell.absent && <View style={[StyleSheet.absoluteFill, { backgroundColor: AVAILABILITY }]} />}
      {cell.vacation && (
        <View
          style={[
            styles.vacation,
            cell.half && styles.half,
            { backgroundColor: VACATION, opacity: cell.vacation === 'approved' ? 1 : 0.45 },
          ]}
        />
      )}
      {cell.reachable && <View style={[styles.reachable, { backgroundColor: AVAILABILITY }]} />}
    </View>
  );
}

const styles = StyleSheet.create({
  card: { borderRadius: 12, padding: 12, gap: 6 },
  name: { fontSize: 16, fontWeight: '600' },
  bar: { flexDirection: 'row', height: 18, borderRadius: 3, overflow: 'hidden', marginVertical: 2 },
  cell: { flex: 1, justifyContent: 'flex-end' },
  vacation: { position: 'absolute', top: 0, right: 0, bottom: 0, left: 0 },
  half: { top: '50%' },
  reachable: { height: 3 },
  lineRow: { flexDirection: 'row', gap: 10 },
  tentative: { opacity: 0.7 },
  period: { fontSize: 14, minWidth: 96, fontVariant: ['tabular-nums'] },
  line: { fontSize: 14 },
  lineText: { flex: 1 },
});
