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

import type { VacationExportRef, VacationExportView } from '@projectforge/shared/rs/availability';

import type { ApiClient } from '../../core/api/apiClient';
import { ApiException } from '../../core/api/apiException';
import { withQuery } from '../../core/api/query';

/** The part of JsonCache the repository uses. */
export interface ViewCache {
  read<T>(name: string): Promise<T | null>;
  write(name: string, json: unknown): void;
}

/** The view of [userIds] over [weeks] weeks; [fromCache]: the server wasn't reachable, it is the one seen last. */
export interface AvailabilityView {
  userIds: number[];
  weeks: number;
  view: VacationExportView;
  fromCache: boolean;
}

/** Not reachable at all (no network, wrong host), unlike an answer of the server. */
const isOffline = (error: unknown) => !(error instanceof ApiException) || error.statusCode == null;

/**
 * The availability of persons (VacationExportRest): the persons the user may pick and their vacations and availability
 * entries of the next weeks, as next's quick view. The view seen last is kept, for a look without network.
 */
export class AvailabilityRepository {
  private static readonly PATH = '/rs/vacationExport';
  private static readonly CACHE_NAME = 'availabilityView';

  constructor(
    private readonly api: Pick<ApiClient, 'get'>,
    private readonly cache: ViewCache,
  ) {}

  /** The persons matching [search] (names, username, email) the user may pick. */
  searchUsers(search: string, maxResults = 20): Promise<VacationExportRef[]> {
    return this.api.get<VacationExportRef[]>(withQuery(`${AvailabilityRepository.PATH}/users`, { search, maxResults }));
  }

  /** The view of [userIds]; without a connection the one seen last for the same persons and weeks, else it throws. */
  async view(userIds: number[], weeks: number): Promise<AvailabilityView> {
    try {
      const view = await this.api.get<VacationExportView>(
        withQuery(`${AvailabilityRepository.PATH}/userView`, { userIds: userIds.join(','), weeks }),
      );
      const result = { userIds, weeks, view, fromCache: false };
      this.cache.write(AvailabilityRepository.CACHE_NAME, result);
      return result;
    } catch (e) {
      if (!isOffline(e)) throw e;
      const cached = await this.cache.read<AvailabilityView>(AvailabilityRepository.CACHE_NAME);
      if (cached == null || cached.weeks !== weeks || cached.userIds.join(',') !== userIds.join(',')) throw e;
      return { ...cached, fromCache: true };
    }
  }
}
