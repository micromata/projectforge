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
import { choiceFromJson, currentFavorite, withPerson } from '../availabilityStore';
import { AvailabilityRepository } from '../availabilityRepository';
import { isPerson } from '../useAvailabilityUser';

// The store follows the login: not here.
jest.mock('../../../core/auth/authController', () => ({ authController: { subscribe: jest.fn(), getState: jest.fn() } }));
jest.mock('../../../core/status/userStatus', () => ({ userStatus: { get: () => ({ status: null }) } }));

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
    const result = await new AvailabilityRepository({ get } as never, cache).view([3, 1], [], 8);
    expect(get).toHaveBeenCalledWith('/rs/vacationExport/userView?userIds=3%2C1&weeks=8');
    expect(result).toEqual({ userIds: [3, 1], groupIds: [], weeks: 8, view: VIEW, fromCache: false });
    expect(cache.files.get('availabilityView')).toEqual(result);
  });

  test('asks the members of the groups too', async () => {
    const get = jest.fn(async () => VIEW);
    await new AvailabilityRepository({ get } as never, memoryCache()).view([], [5, 6], 4);
    expect(get).toHaveBeenCalledWith('/rs/vacationExport/userView?groupIds=5%2C6&weeks=4');
  });

  test('offline: the view seen last of the same choice, marked', async () => {
    const offline = { get: jest.fn(async () => Promise.reject(new TypeError('Network request failed'))) };
    const cache = memoryCache({ availabilityView: { userIds: [3, 1], weeks: 8, view: VIEW, fromCache: false } });
    const repository = new AvailabilityRepository(offline as never, cache);
    // Cached by an older version, without groups.
    expect(await repository.view([3, 1], [], 8)).toEqual({ userIds: [3, 1], weeks: 8, view: VIEW, fromCache: true });
    await expect(repository.view([3], [], 8)).rejects.toThrow(TypeError);
    await expect(repository.view([3, 1], [], 4)).rejects.toThrow(TypeError);
    await expect(repository.view([3, 1], [2], 8)).rejects.toThrow(TypeError);
  });

  test('an error of the server is thrown, not hidden by the cache', async () => {
    const failing = { get: jest.fn(async () => Promise.reject(new ApiException('HTTP 500', 500))) };
    const cache = memoryCache({ availabilityView: { userIds: [1], weeks: 8, view: VIEW, fromCache: false } });
    await expect(new AvailabilityRepository(failing as never, cache).view([1], [], 8)).rejects.toThrow('HTTP 500');
  });

  test('searches the persons the user may pick', async () => {
    const get = jest.fn(async () => [{ id: 1, displayName: 'Jane Doe' }]);
    await new AvailabilityRepository({ get } as never, memoryCache()).searchUsers('jane doe', 2);
    expect(get).toHaveBeenCalledWith('/rs/vacationExport/users?search=jane%20doe&maxResults=2');
  });

  test('searches the groups the user may pick', async () => {
    const get = jest.fn(async () => []);
    await new AvailabilityRepository({ get } as never, memoryCache()).searchGroups('team');
    expect(get).toHaveBeenCalledWith('/rs/vacationExport/groups?search=team&maxResults=20');
  });

  test('the favorites of the team calendar, kept for offline', async () => {
    const favorites = [{ id: 1, name: 'Team', userIds: [3], groupIds: [5] }];
    const get = jest.fn(async () => ({ users: [], groups: [], favorites }));
    const post = jest.fn(async () => favorites);
    const cache = memoryCache();
    const repository = new AvailabilityRepository({ get, post } as never, cache);
    expect(await repository.favorites()).toEqual(favorites);
    expect(get).toHaveBeenCalledWith('/rs/vacationExport/initial');
    expect(cache.files.get('availabilityFavorites')).toEqual(favorites);

    await repository.createFavorite('Team A', { userIds: [3], groupIds: [5] });
    expect(post).toHaveBeenCalledWith('/rs/vacationExport/favorites/create?name=Team%20A', {
      body: { userIds: [3], groupIds: [5] },
    });
    await repository.deleteFavorite(1);
    expect(post).toHaveBeenCalledWith('/rs/vacationExport/favorites/delete?id=1');
    await repository.selectFavorite(1);
    expect(post).toHaveBeenCalledWith('/rs/vacationExport/favorites/select?id=1');

    const offline = { get: jest.fn(async () => Promise.reject(new TypeError('Network request failed'))) };
    expect(await new AvailabilityRepository(offline as never, cache).favorites()).toEqual(favorites);
    await expect(new AvailabilityRepository(offline as never, memoryCache()).favorites()).rejects.toThrow(TypeError);
  });
});

describe('the choice', () => {
  test('restored defensively', () => {
    expect(choiceFromJson(null)).toEqual({ persons: [], groups: [], weeks: 8, onlyWithEntries: false });
    expect(choiceFromJson({ onlyWithEntries: true }).onlyWithEntries).toBe(true);
    expect(choiceFromJson({ onlyWithEntries: 'yes' }).onlyWithEntries).toBe(false);
    // Stored by an older version: no groups.
    expect(choiceFromJson({ persons: [{ id: 1, displayName: 'A' }, { name: 'broken' }], weeks: 12 })).toEqual({
      persons: [{ id: 1, displayName: 'A' }],
      groups: [],
      weeks: 12,
      onlyWithEntries: false,
    });
    expect(choiceFromJson({ groups: [{ id: 5, displayName: 'Team' }, 7] }).groups).toEqual([{ id: 5, displayName: 'Team' }]);
    expect(choiceFromJson({ weeks: 5 }).weeks).toBe(8);
  });

  test('a person is added once, at the end', () => {
    const a = { id: 1, displayName: 'A' };
    const b = { id: 2, displayName: 'B' };
    expect(withPerson([a], b)).toEqual([a, b]);
    expect(withPerson([a, b], a)).toEqual([a, b]);
    expect(withPerson([a], b, 1)).toEqual([a]);
  });

  test('the favorite of the choice: the same persons and groups, in any order', () => {
    const favorites = [
      { id: 1, name: 'Persons', userIds: [1, 2], groupIds: [] },
      { id: 2, name: 'Team', userIds: [2], groupIds: [5] },
    ];
    const ref = (id: number) => ({ id });
    expect(currentFavorite(favorites, { persons: [ref(2), ref(1)], groups: [], weeks: 8, onlyWithEntries: false })?.id).toBe(1);
    expect(currentFavorite(favorites, { persons: [ref(2)], groups: [ref(5)], weeks: 4, onlyWithEntries: false })?.id).toBe(2);
    expect(currentFavorite(favorites, { persons: [ref(2)], groups: [], weeks: 8, onlyWithEntries: false })).toBeUndefined();
    expect(currentFavorite(null, { persons: [], groups: [], weeks: 8, onlyWithEntries: false })).toBeUndefined();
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
