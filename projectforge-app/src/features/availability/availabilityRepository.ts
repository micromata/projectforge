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
  VacationExportChoice,
  VacationExportFavoriteInfo,
  VacationExportInitial,
  VacationExportRef,
  VacationExportSelection,
  VacationExportView,
} from '@projectforge/shared/rs/availability';

import type { ApiClient } from '../../core/api/apiClient';
import { ApiException } from '../../core/api/apiException';
import { withQuery } from '../../core/api/query';

/** The part of JsonCache the repository uses. */
export interface ViewCache {
  read<T>(name: string): Promise<T | null>;
  write(name: string, json: unknown): void;
}

/**
 * The view of [userIds] and the members of [groupIds] over [weeks] weeks; [fromCache]: the server wasn't reachable, it
 * is the one seen last.
 */
export interface AvailabilityView {
  userIds: number[];
  /** Missing in a view cached by an older app version (none). */
  groupIds?: number[];
  weeks: number;
  view: VacationExportView;
  fromCache: boolean;
}

/** Not reachable at all (no network, wrong host), unlike an answer of the server. */
export const isOffline = (error: unknown) => !(error instanceof ApiException) || error.statusCode == null;

/**
 * The availability of persons (VacationExportRest): the persons the user may pick and their vacations and availability
 * entries of the next weeks, as next's quick view. The view seen last is kept, for a look without network.
 */
export class AvailabilityRepository {
  private static readonly PATH = '/rs/vacationExport';
  private static readonly CACHE_NAME = 'availabilityView';
  private static readonly FAVORITES_NAME = 'availabilityFavorites';

  constructor(
    private readonly api: Pick<ApiClient, 'get' | 'post'>,
    private readonly cache: ViewCache,
  ) {}

  /** The persons matching [search] (names, username, email) the user may pick. */
  searchUsers(search: string, maxResults = 20): Promise<VacationExportRef[]> {
    return this.api.get<VacationExportRef[]>(withQuery(`${AvailabilityRepository.PATH}/users`, { search, maxResults }));
  }

  /** The groups matching [search] (their name) the user may pick (own groups, all for HR and finance staff). */
  searchGroups(search: string, maxResults = 20): Promise<VacationExportRef[]> {
    return this.api.get<VacationExportRef[]>(withQuery(`${AvailabilityRepository.PATH}/groups`, { search, maxResults }));
  }

  /**
   * The view of [userIds] and the members of [groupIds] (a server before 9.2.18 ignores them); without a connection the
   * one seen last for the same choice, else it throws.
   */
  async view(userIds: number[], groupIds: number[], weeks: number): Promise<AvailabilityView> {
    try {
      const view = await this.api.get<VacationExportView>(
        withQuery(`${AvailabilityRepository.PATH}/userView`, {
          // Both optional from 9.2.18 on; asked for without groups only before.
          userIds: userIds.length > 0 || groupIds.length === 0 ? userIds.join(',') : undefined,
          groupIds: groupIds.length > 0 ? groupIds.join(',') : undefined,
          weeks,
        }),
      );
      const result = { userIds, groupIds, weeks, view, fromCache: false };
      this.cache.write(AvailabilityRepository.CACHE_NAME, result);
      return result;
    } catch (e) {
      if (!isOffline(e)) throw e;
      const cached = await this.cache.read<AvailabilityView>(AvailabilityRepository.CACHE_NAME);
      if (
        cached == null ||
        cached.weeks !== weeks ||
        cached.userIds.join(',') !== userIds.join(',') ||
        (cached.groupIds ?? []).join(',') !== groupIds.join(',')
      )
        throw e;
      return { ...cached, fromCache: true };
    }
  }

  /** The favorites of the team calendar (shared with next's page); without a connection the ones seen last. */
  async favorites(): Promise<VacationExportFavoriteInfo[]> {
    try {
      const { favorites } = await this.api.get<VacationExportInitial>(`${AvailabilityRepository.PATH}/initial`);
      return this.keep(favorites ?? []);
    } catch (e) {
      if (!isOffline(e)) throw e;
      const cached = await this.cache.read<VacationExportFavoriteInfo[]>(AvailabilityRepository.FAVORITES_NAME);
      if (cached == null) throw e;
      return cached;
    }
  }

  /** Saves [choice] as a new favorite [name] (the server makes a taken name unique); the favorites then. */
  async createFavorite(name: string, choice: VacationExportChoice): Promise<VacationExportFavoriteInfo[]> {
    const favorites = await this.api.post<VacationExportFavoriteInfo[]>(
      withQuery(`${AvailabilityRepository.PATH}/favorites/create`, { name }),
      { body: choice },
    );
    return this.keep(favorites);
  }

  async deleteFavorite(id: number): Promise<VacationExportFavoriteInfo[]> {
    const favorites = await this.api.post<VacationExportFavoriteInfo[]>(
      withQuery(`${AvailabilityRepository.PATH}/favorites/delete`, { id }),
    );
    return this.keep(favorites);
  }

  /** The persons and groups of the favorite [id], only those the user may still pick. */
  selectFavorite(id: number): Promise<VacationExportSelection> {
    return this.api.post<VacationExportSelection>(withQuery(`${AvailabilityRepository.PATH}/favorites/select`, { id }));
  }

  private keep(favorites: VacationExportFavoriteInfo[]): VacationExportFavoriteInfo[] {
    this.cache.write(AvailabilityRepository.FAVORITES_NAME, favorites);
    return favorites;
  }
}
