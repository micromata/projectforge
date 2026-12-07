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

import type {
  VacationChartDay,
  VacationExportAvailability,
  VacationExportRow,
  VacationExportVacation,
} from '@projectforge/shared/rs/availability';

import { compareVersions, parseVersion } from '../../core/compat/compatibility';
import { i18n, t } from '../../core/i18n/translations';

/** The periods offered, in weeks from Monday of this week on (the server shows 12 at most). */
export const WEEKS = [4, 8, 12] as const;
export type Weeks = (typeof WEEKS)[number];
export const DEFAULT_WEEKS: Weeks = 8;

/** The first server version whose quick view (`userView`) takes groups. */
export const GROUPS_SERVER_VERSION = '9.2.18';

/** True if a server of [serverVersion] shows the members of groups (an unknown version: no, groups would be lost). */
export function groupsSupported(serverVersion?: string | null): boolean {
  const version = parseVersion(serverVersion);
  return version != null && compareVersions(version, parseVersion(GROUPS_SERVER_VERSION)!) >= 0;
}

/** The same ids, in any order (as next's team calendar tells whether its choice is a favorite's). */
export function sameIds(a: readonly number[], b: readonly number[]): boolean {
  const set = new Set(a);
  return set.size === new Set(b).size && b.every((it) => set.has(it));
}

/** The rows with a bar in the period of [days] ("only persons with entries"; a rejected vacation isn't one). */
export function rowsWithEntries(rows: VacationExportRow[], days: VacationChartDay[]): VacationExportRow[] {
  return rows.filter((row) => chartBars(row, days).length > 0);
}

/** The kind of a bar: a vacation (approved or in progress), not available, reachable (remote, if needed). */
export type BarKind = 'vacation' | 'vacationPending' | 'absent' | 'reachable';

/**
 * A bar of a person's row over the days [first] to [last] (indices of the days shown, inclusive); [halfStart] /
 * [halfEnd]: a half vacation day at that end (the bar starts or ends in the middle of the day).
 */
export interface ChartBar {
  key: string;
  kind: BarKind;
  first: number;
  last: number;
  halfStart: boolean;
  halfEnd: boolean;
}

/** A month above the days: its name and the days of it shown ([first], [count]). */
export interface MonthSpan {
  key: string;
  label: string;
  first: number;
  count: number;
}

/** An absence as a line of text below the bar, sorted by its start. */
export interface AbsenceLine {
  key: string;
  start: string;
  period: string;
  text: string;
  /** A vacation in progress or an entry of being reachable: shown lighter. */
  tentative: boolean;
}

const isoOf = (date: Date) =>
  `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`;

const shown = (vacation: VacationExportVacation) => vacation.status !== 'REJECTED';

/** The day `yyyy-MM-dd` in the language of the user, short: "12.12." (de), "12/12" (en). */
function shortDay(iso: string): string {
  const [year, month, day] = iso.split('-').map(Number);
  return new Date(year, month - 1, day).toLocaleDateString(i18n.locale, { day: '2-digit', month: '2-digit' });
}

/** "12.12." or "12.12.–16.12." */
export function periodText(start: string, end: string): string {
  return start === end ? shortDay(start) : `${shortDay(start)}–${shortDay(end)}`;
}

/** The indices of the days from [start] to [end] within [days] (cut to them), null if outside. */
function span(days: VacationChartDay[], start?: string | null, end?: string | null): [number, number] | null {
  if (start == null || end == null || days.length === 0) return null;
  const first = days.findIndex((day) => day.date >= start);
  if (first < 0 || days[first].date > end) return null;
  let last = first;
  while (last + 1 < days.length && days[last + 1].date <= end) last++;
  return [first, last];
}

/** The bars of [row] over [days]: its vacations (not the rejected ones) and its availability entries. */
export function chartBars(row: VacationExportRow, days: VacationChartDay[]): ChartBar[] {
  const bars: ChartBar[] = [];
  row.vacations.filter(shown).forEach((vacation, index) => {
    const range = span(days, vacation.startDate, vacation.endDate);
    if (range == null) return;
    bars.push({
      key: `v${index}`,
      kind: vacation.status === 'APPROVED' ? 'vacation' : 'vacationPending',
      first: range[0],
      last: range[1],
      halfStart: vacation.halfDayBegin && vacation.startDate === days[range[0]].date,
      halfEnd: vacation.halfDayEnd && vacation.endDate === days[range[1]].date,
    });
  });
  (row.availabilities ?? []).forEach((availability, index) => {
    const range = span(days, availability.startDate, availability.endDate);
    if (range == null) return;
    bars.push({
      key: `a${index}`,
      kind: availability.absent ? 'absent' : 'reachable',
      first: range[0],
      last: range[1],
      halfStart: false,
      halfEnd: false,
    });
  });
  return bars;
}

/** The months of [days], each with its days shown: "Dezember 2026". */
export function monthSpans(days: VacationChartDay[]): MonthSpan[] {
  const spans: MonthSpan[] = [];
  days.forEach((day, index) => {
    const key = day.date.slice(0, 7);
    const current = spans[spans.length - 1];
    if (current?.key === key) {
      current.count++;
      return;
    }
    const [year, month] = key.split('-').map(Number);
    const label = new Date(year, month - 1, 1).toLocaleDateString(i18n.locale, { month: 'long', year: 'numeric' });
    spans.push({ key, label, first: index, count: 1 });
  });
  return spans;
}

/** The day of the month and the short weekday of [iso]: ["7", "Mo"]. */
export function dayLabels(iso: string): [string, string] {
  const [year, month, day] = iso.split('-').map(Number);
  const weekday = new Date(year, month - 1, day).toLocaleDateString(i18n.locale, { weekday: 'short' });
  return [String(day), weekday.replace(/\.$/, '').slice(0, 2)];
}

function statusText(status?: string | null): string | null {
  switch (status) {
    case 'NOT_AVAILABLE':
      return t('availability.status.notAvailable');
    case 'REMOTE_REACHABLE':
      return t('availability.status.remoteReachable');
    case 'REACHABLE_IF_NEEDED':
      return t('availability.status.reachableIfNeeded');
    default:
      return null;
  }
}

function vacationLine(vacation: VacationExportVacation, index: number): AbsenceLine | null {
  const { startDate: start, endDate: end } = vacation;
  if (start == null || end == null) return null;
  const notes: string[] = [];
  if (vacation.status !== 'APPROVED') notes.push(t('vacation.status.inProgress'));
  if (vacation.halfDayBegin || vacation.halfDayEnd) notes.push(t('vacation.halfDay'));
  const text = notes.length ? `${t('vacation')} (${notes.join(', ')})` : t('vacation');
  return { key: `v${index}`, start, period: periodText(start, end), text, tentative: vacation.status !== 'APPROVED' };
}

function availabilityLine(availability: VacationExportAvailability, index: number): AbsenceLine | null {
  const { startDate: start, endDate: end } = availability;
  if (start == null || end == null) return null;
  const status = statusText(availability.status);
  const parts = [availability.label];
  if (status && status !== availability.label) parts[0] = `${availability.label} (${status})`;
  if (availability.comment) parts.push(availability.comment);
  return { key: `a${index}`, start, period: periodText(start, end), text: parts.join(': '), tentative: !availability.absent };
}

/** The absences of [row] as lines, by their start. */
export function absenceLines(row: VacationExportRow): AbsenceLine[] {
  return [
    ...row.vacations.filter(shown).map(vacationLine),
    ...(row.availabilities ?? []).map(availabilityLine),
  ]
    .filter((it): it is AbsenceLine => it != null)
    .sort((a, b) => a.start.localeCompare(b.start));
}

/** Today as `yyyy-MM-dd`. */
export const today = () => isoOf(new Date());
