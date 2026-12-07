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

import { t } from '../../../core/i18n/translations';
import {
  absenceLines,
  chartBars,
  dayLabels,
  groupsSupported,
  monthSpans,
  periodText,
  rowsWithEntries,
  sameIds,
} from '../availability';

/** Monday 7 December 2026 to Sunday 13 December, Tuesday a holiday. */
const DAYS: VacationChartDay[] = [
  { date: '2026-12-07', workingDay: true },
  { date: '2026-12-08', workingDay: false, holiday: 'Holiday' },
  { date: '2026-12-09', workingDay: true },
  { date: '2026-12-10', workingDay: true },
  { date: '2026-12-11', workingDay: true },
  { date: '2026-12-12', workingDay: false },
  { date: '2026-12-13', workingDay: false },
];

const row = (part: Partial<VacationExportRow>): VacationExportRow => ({
  user: { id: 1, displayName: 'Jane Doe' },
  vacations: [],
  ...part,
});

describe('chartBars', () => {
  test('a vacation with a half day at its start, one in progress, none for a rejected one', () => {
    const bars = chartBars(
      row({
        vacations: [
          { startDate: '2026-12-09', endDate: '2026-12-10', halfDayBegin: true, halfDayEnd: false, status: 'APPROVED' },
          { startDate: '2026-12-11', endDate: '2026-12-11', halfDayBegin: false, halfDayEnd: false, status: 'IN_PROGRESS' },
          { startDate: '2026-12-07', endDate: '2026-12-07', halfDayBegin: false, halfDayEnd: false, status: 'REJECTED' },
        ],
      }),
      DAYS,
    );
    expect(bars.map((it) => [it.kind, it.first, it.last, it.halfStart, it.halfEnd])).toEqual([
      ['vacation', 2, 3, true, false],
      ['vacationPending', 4, 4, false, false],
    ]);
  });

  test('cut to the days shown; a half day cut off is no half day', () => {
    const bars = chartBars(
      row({
        vacations: [
          { startDate: '2026-12-01', endDate: '2026-12-08', halfDayBegin: true, halfDayEnd: false, status: 'APPROVED' },
          { startDate: '2026-12-12', endDate: '2026-12-31', halfDayBegin: false, halfDayEnd: true, status: 'APPROVED' },
          { startDate: '2027-01-04', endDate: '2027-01-08', halfDayBegin: false, halfDayEnd: false, status: 'APPROVED' },
        ],
      }),
      DAYS,
    );
    expect(bars.map((it) => [it.first, it.last, it.halfStart, it.halfEnd])).toEqual([
      [0, 1, false, false],
      [5, 6, false, false],
    ]);
  });

  test('availability entries: away or reachable', () => {
    const bars = chartBars(
      row({
        availabilities: [
          { startDate: '2026-12-07', endDate: '2026-12-07', label: 'Away', absent: true, status: 'NOT_AVAILABLE' },
          { startDate: '2026-12-09', endDate: '2026-12-10', label: 'Remote', status: 'REMOTE_REACHABLE' },
        ],
      }),
      DAYS,
    );
    expect(bars.map((it) => [it.kind, it.first, it.last])).toEqual([
      ['absent', 0, 0],
      ['reachable', 2, 3],
    ]);
  });
});

describe('the header of the chart', () => {
  test('a month per run of days', () => {
    const days: VacationChartDay[] = ['2026-11-29', '2026-11-30', '2026-12-01'].map((date) => ({ date, workingDay: true }));
    expect(monthSpans(days).map((it) => [it.key, it.first, it.count])).toEqual([
      ['2026-11', 0, 2],
      ['2026-12', 2, 1],
    ]);
  });

  test('the day of the month and a short weekday', () => {
    const [day, weekday] = dayLabels('2026-12-07');
    expect(day).toBe('7');
    expect(weekday.length).toBeLessThanOrEqual(2);
    expect(weekday.length).toBeGreaterThan(0);
  });
});

describe('absenceLines', () => {
  test('sorted by start, the vacation in progress and the reachable entry tentative', () => {
    const lines = absenceLines(
      row({
        vacations: [
          { startDate: '2026-12-10', endDate: '2026-12-11', halfDayBegin: false, halfDayEnd: true, status: 'IN_PROGRESS' },
        ],
        availabilities: [
          {
            startDate: '2026-12-07',
            endDate: '2026-12-07',
            label: 'Fair',
            comment: 'Booth 12',
            status: 'REMOTE_REACHABLE',
          },
        ],
      }),
    );
    expect(lines.map((it) => [it.period, it.text, it.tentative])).toEqual([
      [
        periodText('2026-12-07', '2026-12-07'),
        `Fair (${t('availability.status.remoteReachable')}): Booth 12`,
        true,
      ],
      [
        periodText('2026-12-10', '2026-12-11'),
        `${t('vacation')} (${t('vacation.status.inProgress')}, ${t('vacation.halfDay')})`,
        true,
      ],
    ]);
  });

  test('no repeated status if the label is the status (the neutral title)', () => {
    const label = t('availability.status.notAvailable');
    const [line] = absenceLines(
      row({ availabilities: [{ startDate: '2026-12-07', endDate: '2026-12-08', label, absent: true, status: 'NOT_AVAILABLE' }] }),
    );
    expect([line.text, line.tentative]).toEqual([label, false]);
  });

  test('a period is one day or a range', () => {
    expect(periodText('2026-12-07', '2026-12-09')).toContain('–');
    expect(periodText('2026-12-07', '2026-12-07')).not.toContain('–');
  });
});

describe('groups and favorites', () => {
  test('groups from server 9.2.18 on (a snapshot counts as its release, an unknown version not)', () => {
    expect(groupsSupported('9.2.18-SNAPSHOT')).toBe(true);
    expect(groupsSupported('9.3')).toBe(true);
    expect(groupsSupported('9.2.17')).toBe(false);
    expect(groupsSupported(null)).toBe(false);
  });

  test('the same ids in any order', () => {
    expect(sameIds([1, 2], [2, 1])).toBe(true);
    expect(sameIds([], [])).toBe(true);
    expect(sameIds([1], [1, 2])).toBe(false);
    expect(sameIds([1, 3], [1, 2])).toBe(false);
  });
});

describe('rowsWithEntries', () => {
  test('only the persons with a bar in the period: neither a rejected vacation nor one outside of it counts', () => {
    const vacation = (startDate: string, status: string) => ({
      startDate,
      endDate: startDate,
      halfDayBegin: false,
      halfDayEnd: false,
      status,
    });
    const rows = [
      row({ user: { id: 1 }, vacations: [vacation('2026-12-09', 'APPROVED')] }),
      row({ user: { id: 2 }, vacations: [vacation('2026-12-09', 'REJECTED')] }),
      row({ user: { id: 3 }, vacations: [vacation('2027-01-04', 'APPROVED')] }),
      row({ user: { id: 4 }, availabilities: [{ startDate: '2026-12-10', endDate: '2026-12-10', label: 'x', absent: true }] }),
      row({ user: { id: 5 } }),
    ];
    expect(rowsWithEntries(rows, DAYS).map((it) => it.user.id)).toEqual([1, 4]);
  });
});
