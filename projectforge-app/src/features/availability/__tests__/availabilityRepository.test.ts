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

import type { VacationExportView } from '@projectforge/shared/rs/availability';

import { ApiException } from '../../../core/api/apiException';
import { choiceFromJson, withPerson } from '../availabilityStore';
import { AvailabilityRepository } from '../availabilityRepository';
import { isPerson } from '../useAvailabilityUser';

// The store follows the login: not here.
jest.mock('../../../core/auth/authController', () => ({ authController: { subscribe: jest.fn(), getState: jest.fn() } }));

const VIEW: VacationExportView = { days: [{ date: '2026-12-07', workingDay: true }], rows: [] };

function memoryCache(entries: Record<string, unknown> = {}) {
  const files = new Map(Object.entries(entries));
  return {
    read: async <T,>(name: string) => (files.get(name) as T) ?? null,
    write: (name: string, json: unknown) => void files.set(name, json),
    files,
  };
}

describe('AvailabilityRepository', () => {
  test('asks the quick view of the persons and keeps it', async () => {
    const get = jest.fn(async () => VIEW);
    const cache = memoryCache();
    const result = await new AvailabilityRepository({ get } as never, cache).view([3, 1], 8);
    expect(get).toHaveBeenCalledWith('/rs/vacationExport/userView?userIds=3%2C1&weeks=8');
    expect(result).toEqual({ userIds: [3, 1], weeks: 8, view: VIEW, fromCache: false });
    expect(cache.files.get('availabilityView')).toEqual(result);
  });

  test('offline: the view seen last of the same choice, marked', async () => {
    const offline = { get: jest.fn(async () => Promise.reject(new TypeError('Network request failed'))) };
    const cache = memoryCache({ availabilityView: { userIds: [3, 1], weeks: 8, view: VIEW, fromCache: false } });
    const repository = new AvailabilityRepository(offline as never, cache);
    expect(await repository.view([3, 1], 8)).toEqual({ userIds: [3, 1], weeks: 8, view: VIEW, fromCache: true });
    await expect(repository.view([3], 8)).rejects.toThrow(TypeError);
    await expect(repository.view([3, 1], 4)).rejects.toThrow(TypeError);
  });

  test('an error of the server is thrown, not hidden by the cache', async () => {
    const failing = { get: jest.fn(async () => Promise.reject(new ApiException('HTTP 500', 500))) };
    const cache = memoryCache({ availabilityView: { userIds: [1], weeks: 8, view: VIEW, fromCache: false } });
    await expect(new AvailabilityRepository(failing as never, cache).view([1], 8)).rejects.toThrow('HTTP 500');
  });

  test('searches the persons the user may pick', async () => {
    const get = jest.fn(async () => [{ id: 1, displayName: 'Jane Doe' }]);
    await new AvailabilityRepository({ get } as never, memoryCache()).searchUsers('jane doe', 2);
    expect(get).toHaveBeenCalledWith('/rs/vacationExport/users?search=jane%20doe&maxResults=2');
  });
});

describe('the choice', () => {
  test('restored defensively', () => {
    expect(choiceFromJson(null)).toEqual({ persons: [], weeks: 8 });
    expect(choiceFromJson({ persons: [{ id: 1, displayName: 'A' }, { name: 'broken' }], weeks: 12 })).toEqual({
      persons: [{ id: 1, displayName: 'A' }],
      weeks: 12,
    });
    expect(choiceFromJson({ weeks: 5 }).weeks).toBe(8);
  });

  test('a person is added once, at the end', () => {
    const a = { id: 1, displayName: 'A' };
    const b = { id: 2, displayName: 'B' };
    expect(withPerson([a], b)).toEqual([a, b]);
    expect(withPerson([a, b], a)).toEqual([a, b]);
  });
});

describe('the user of an address', () => {
  test('only with its last name (the search matches parts of the mail address)', () => {
    const jane = { id: 1, displayName: 'Jane Doe' };
    expect(isPerson(jane, 'Doe')).toBe(true);
    expect(isPerson(jane, 'doe')).toBe(true);
    expect(isPerson(jane, 'Maier')).toBe(false);
    expect(isPerson(jane, null)).toBe(true);
  });
});
