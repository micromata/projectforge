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

import type { VacationExportFavoriteInfo, VacationExportRef } from '@projectforge/shared/rs/availability';
import { useEffect, useSyncExternalStore } from 'react';

import type { ApiClient } from '../../core/api/apiClient';
import { authController } from '../../core/auth/authController';
import { JsonCache } from '../../core/cache/jsonCache';
import { userStatus } from '../../core/status/userStatus';
import { DEFAULT_WEEKS, groupsSupported, sameIds, Weeks, WEEKS } from './availability';
import { AvailabilityRepository, AvailabilityView } from './availabilityRepository';

/**
 * The persons, groups (their members are shown after the persons) and the period chosen, remembered per login (in the
 * cache, deleted with it at a logout).
 */
export interface AvailabilityChoice {
  persons: VacationExportRef[];
  groups: VacationExportRef[];
  weeks: Weeks;
  /** Only the persons with an entry in the period (filtered here: the server answers all). */
  onlyWithEntries: boolean;
}

export type AvailabilityState = {
  choice: AvailabilityChoice;
  /** The view of the choice: missing while none is chosen or the first one loads. */
  view: AvailabilityView | null;
  loading: boolean;
  error: unknown;
  /** The favorites of the team calendar (shared with next's page): null until loaded (or if they can't be). */
  favorites: VacationExportFavoriteInfo[] | null;
};

const CHOICE_NAME = 'availabilityChoice';
/** The server shows 30 at most (VacationExportRest.MAX_RESULTS); more than 20 rows are too many for a phone anyway. */
export const MAX_PERSONS = 20;
export const MAX_GROUPS = 10;

const refs = (json: unknown, max: number): VacationExportRef[] =>
  Array.isArray(json) ? json.filter((it): it is VacationExportRef => typeof it?.id === 'number').slice(0, max) : [];

/** The stored choice, parsed defensively (broken or of an older version: none; without groups: none of them). */
export function choiceFromJson(json: unknown): AvailabilityChoice {
  const { persons, groups, weeks, onlyWithEntries } =
    (json as { persons?: unknown; groups?: unknown; weeks?: unknown; onlyWithEntries?: unknown } | null) ?? {};
  return {
    persons: refs(persons, MAX_PERSONS),
    groups: refs(groups, MAX_GROUPS),
    weeks: WEEKS.find((it) => it === weeks) ?? DEFAULT_WEEKS,
    onlyWithEntries: onlyWithEntries === true,
  };
}

/** [person] added to [persons] (at the end, once, at most [max]). */
export function withPerson(
  persons: VacationExportRef[],
  person: VacationExportRef,
  max = MAX_PERSONS,
): VacationExportRef[] {
  return persons.some((it) => it.id === person.id) ? persons : [...persons, person].slice(0, max);
}

/** The favorite whose persons and groups are those of [choice] (in any order), if any. */
export function currentFavorite(
  favorites: VacationExportFavoriteInfo[] | null,
  choice: AvailabilityChoice,
): VacationExportFavoriteInfo | undefined {
  const userIds = choice.persons.map((it) => it.id);
  const groupIds = choice.groups.map((it) => it.id);
  return favorites?.find((it) => sameIds(it.userIds ?? [], userIds) && sameIds(it.groupIds ?? [], groupIds));
}

/** What choosing a favorite did, see [AvailabilityStore.selectFavorite]. */
export type FavoriteChoice = 'applied' | 'nothing' | 'groupsUnsupported';

/** True if the server of the active login shows the members of groups (see [groupsSupported]). */
export const serverHasGroups = () => groupsSupported(userStatus.get().status?.systemData?.version);

/**
 * The availability of the persons chosen last, one choice per login: shown again when the tab opens, so the usual
 * colleagues are there at once. Loads the view on every change of the choice; a late answer of an older choice is
 * dropped.
 */
class AvailabilityStore {
  private state: AvailabilityState = {
    choice: { persons: [], groups: [], weeks: DEFAULT_WEEKS, onlyWithEntries: false },
    view: null,
    loading: false,
    error: null,
    favorites: null,
  };
  private api: ApiClient | null = null;
  private request = 0;
  /** The groups of the request sent last (running or answered). */
  private requestedGroupIds: number[] = [];
  private listeners = new Set<() => void>();

  getState = () => this.state;

  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  };

  /** The repository of the active login (null while logged out). */
  repository(): AvailabilityRepository | null {
    const api = authController.api;
    return api == null ? null : new AvailabilityRepository(api, JsonCache);
  }

  /** Restores the choice of the active login and loads its view, once per login. */
  ensureLoaded() {
    const api = authController.api;
    if (api === this.api) return;
    this.api = api;
    this.set({
      choice: choiceFromJson(JsonCache.readSync(CHOICE_NAME)),
      view: null,
      loading: false,
      error: null,
      favorites: null,
    });
    void this.refresh();
    void this.loadFavorites().catch(() => undefined);
  }

  add(person: VacationExportRef) {
    this.choose({ ...this.state.choice, persons: withPerson(this.state.choice.persons, person) });
  }

  remove(id: number) {
    this.choose({ ...this.state.choice, persons: this.state.choice.persons.filter((it) => it.id !== id) });
  }

  /** Removes all persons and groups (the weeks stay). */
  clear() {
    this.choose({ ...this.state.choice, persons: [], groups: [] });
  }

  addGroup(group: VacationExportRef) {
    this.choose({ ...this.state.choice, groups: withPerson(this.state.choice.groups, group, MAX_GROUPS) });
  }

  removeGroup(id: number) {
    this.choose({ ...this.state.choice, groups: this.state.choice.groups.filter((it) => it.id !== id) });
  }

  /** Shows only the persons with an entry, or all again: stored, nothing loaded (the view has them all). */
  setOnlyWithEntries(onlyWithEntries: boolean) {
    const choice = { ...this.state.choice, onlyWithEntries };
    this.set({ ...this.state, choice });
    JsonCache.write(CHOICE_NAME, choice);
  }

  setWeeks(weeks: Weeks) {
    if (weeks !== this.state.choice.weeks) this.choose({ ...this.state.choice, weeks });
  }

  /** Loads the favorites (offline the ones seen last); throws if there are none to show. */
  async loadFavorites(): Promise<void> {
    const repository = this.repository();
    if (repository == null) return;
    this.setFavorites(await repository.favorites());
  }

  /**
   * Chooses the persons and groups of the favorite [id] (the weeks stay), only those the user may still pick:
   * `nothing` if none of them are left, `groupsUnsupported` if only groups are, which the server doesn't show yet
   * (both: nothing changed).
   */
  async selectFavorite(id: number): Promise<FavoriteChoice> {
    const repository = this.repository();
    if (repository == null) return 'nothing';
    const selection = await repository.selectFavorite(id);
    const groups = serverHasGroups() ? selection.groups.slice(0, MAX_GROUPS) : [];
    const persons = selection.users.slice(0, MAX_PERSONS);
    if (persons.length === 0 && groups.length === 0) {
      return selection.groups.length > 0 ? 'groupsUnsupported' : 'nothing';
    }
    this.choose({ ...this.state.choice, persons, groups });
    return 'applied';
  }

  /** Saves the persons and groups chosen as a new favorite [name]. */
  async createFavorite(name: string): Promise<void> {
    const repository = this.repository();
    if (repository == null) return;
    const { persons, groups } = this.state.choice;
    this.setFavorites(
      await repository.createFavorite(name, {
        userIds: persons.map((it) => it.id),
        // Not the groups a server without them doesn't show (the favorite would hold what isn't seen).
        groupIds: serverHasGroups() ? groups.map((it) => it.id) : [],
      }),
    );
  }

  async deleteFavorite(id: number): Promise<void> {
    const repository = this.repository();
    if (repository == null) return;
    this.setFavorites(await repository.deleteFavorite(id));
  }

  /**
   * Loads the view again if the groups chosen weren't asked for (the server's version known only after the request,
   * see [serverHasGroups]); not a second time otherwise.
   */
  refreshIfGroupsMissing() {
    const groups = serverHasGroups() ? this.state.choice.groups : [];
    if (groups.some((it) => !this.requestedGroupIds.includes(it.id))) void this.refresh();
  }

  /** Loads the view of the choice; a failure is kept in the state (the view shown stays). */
  async refresh(): Promise<void> {
    const repository = this.repository();
    const { persons, weeks } = this.state.choice;
    // A server without groups would show none of their members: then they aren't asked for (nor offered).
    const groups = serverHasGroups() ? this.state.choice.groups : [];
    const request = ++this.request;
    this.requestedGroupIds = groups.map((it) => it.id);
    if (repository == null || (persons.length === 0 && groups.length === 0)) {
      this.set({ ...this.state, view: null, loading: false, error: null });
      return;
    }
    this.set({ ...this.state, loading: true, error: null });
    try {
      const view = await repository.view(
        persons.map((it) => it.id),
        groups.map((it) => it.id),
        weeks,
      );
      if (request === this.request) this.set({ ...this.state, view, loading: false });
    } catch (e) {
      if (request === this.request) this.set({ ...this.state, loading: false, error: e });
    }
  }

  private choose(choice: AvailabilityChoice) {
    this.set({ ...this.state, choice });
    JsonCache.write(CHOICE_NAME, choice);
    void this.refresh();
  }

  private setFavorites(favorites: VacationExportFavoriteInfo[]) {
    this.set({ ...this.state, favorites });
  }

  private set(state: AvailabilityState) {
    this.state = state;
    this.listeners.forEach((it) => it());
  }
}

export const availability = new AvailabilityStore();

/** The availability of the persons chosen, restored and loaded on first use. */
export function useAvailability(): AvailabilityState {
  useEffect(() => availability.ensureLoaded());
  return useSyncExternalStore(availability.subscribe, availability.getState);
}
