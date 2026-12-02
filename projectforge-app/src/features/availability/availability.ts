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

import { i18n, t } from '../../core/i18n/translations';

/** The periods offered, in weeks from Monday of this week on (the server shows 12 at most). */
export const WEEKS = [4, 8, 12] as const;
export type Weeks = (typeof WEEKS)[number];
export const DEFAULT_WEEKS: Weeks = 8;

/** A day of a person's bar: the day itself and what lies on it. */
export interface DayCell {
  date: string;
  /** Not a working day: a weekend or ([holiday]) a holiday. */
  off: boolean;
  holiday?: string;
  /** A vacation on the day, approved or still in progress; [half] only half the day. */
  vacation?: 'approved' | 'pending';
  half?: boolean;
  /** An availability entry of not being available (away as on vacation). */
  absent?: boolean;
  /** An availability entry of being reachable (remote, if needed): there, but maybe not at the desk. */
  reachable?: boolean;
  /** The first day of a week (a line in the bar). */
  weekStart: boolean;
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

/** The days `yyyy-MM-dd` are compared as strings. */
const within = (date: string, start?: string | null, end?: string | null) =>
  start != null && end != null && start <= date && date <= end;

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

/** The bar of [row] over [days]. */
export function dayCells(row: VacationExportRow, days: VacationChartDay[]): DayCell[] {
  const vacations = row.vacations.filter(shown);
  const availabilities = row.availabilities ?? [];
  return days.map((day) => {
    const date = new Date(`${day.date}T12:00:00`);
    const cell: DayCell = {
      date: day.date,
      off: !day.workingDay || day.holiday != null,
      holiday: day.holiday ?? undefined,
      weekStart: date.getDay() === 1,
    };
    const vacation = vacations.find((it) => within(day.date, it.startDate, it.endDate));
    if (vacation) {
      cell.vacation = vacation.status === 'APPROVED' ? 'approved' : 'pending';
      cell.half =
        (vacation.halfDayBegin && vacation.startDate === day.date) ||
        (vacation.halfDayEnd && vacation.endDate === day.date);
    }
    for (const availability of availabilities) {
      if (!within(day.date, availability.startDate, availability.endDate)) continue;
      if (availability.absent) cell.absent = true;
      else cell.reachable = true;
    }
    return cell;
  });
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
