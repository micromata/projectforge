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
import { absenceLines, dayCells, periodText } from '../availability';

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

describe('dayCells', () => {
  test('weekends and holidays are off, Monday starts a week', () => {
    const cells = dayCells(row({}), DAYS);
    expect(cells.map((it) => it.off)).toEqual([false, true, false, false, false, true, true]);
    expect(cells[1].holiday).toBe('Holiday');
    expect(cells.map((it) => it.weekStart)).toEqual([true, false, false, false, false, false, false]);
  });

  test('a vacation with half days at its ends, a pending one lighter, a rejected one not at all', () => {
    const cells = dayCells(
      row({
        vacations: [
          { startDate: '2026-12-09', endDate: '2026-12-10', halfDayBegin: true, halfDayEnd: false, status: 'APPROVED' },
          { startDate: '2026-12-11', endDate: '2026-12-11', halfDayBegin: false, halfDayEnd: false, status: 'IN_PROGRESS' },
          { startDate: '2026-12-07', endDate: '2026-12-07', halfDayBegin: false, halfDayEnd: false, status: 'REJECTED' },
        ],
      }),
      DAYS,
    );
    expect(cells[0].vacation).toBeUndefined();
    expect([cells[2].vacation, cells[2].half]).toEqual(['approved', true]);
    expect([cells[3].vacation, cells[3].half]).toEqual(['approved', false]);
    expect(cells[4].vacation).toBe('pending');
  });

  test('availability entries: away or reachable', () => {
    const cells = dayCells(
      row({
        availabilities: [
          { startDate: '2026-12-07', endDate: '2026-12-07', label: 'Away', absent: true, status: 'NOT_AVAILABLE' },
          { startDate: '2026-12-09', endDate: '2026-12-09', label: 'Remote', status: 'REMOTE_REACHABLE' },
        ],
      }),
      DAYS,
    );
    expect([cells[0].absent, cells[0].reachable]).toEqual([true, undefined]);
    expect([cells[2].absent, cells[2].reachable]).toEqual([undefined, true]);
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
