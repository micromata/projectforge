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

import type { VacationExportRef } from '@projectforge/shared/rs/availability';
import { useEffect, useSyncExternalStore } from 'react';

import type { ApiClient } from '../../core/api/apiClient';
import { authController } from '../../core/auth/authController';
import { JsonCache } from '../../core/cache/jsonCache';
import { DEFAULT_WEEKS, Weeks, WEEKS } from './availability';
import { AvailabilityRepository, AvailabilityView } from './availabilityRepository';

/** The persons and the period chosen, remembered per login (in the cache, deleted with it at a logout). */
export interface AvailabilityChoice {
  persons: VacationExportRef[];
  weeks: Weeks;
}

export type AvailabilityState = {
  choice: AvailabilityChoice;
  /** The view of the choice: missing while none is chosen or the first one loads. */
  view: AvailabilityView | null;
  loading: boolean;
  error: unknown;
};

const CHOICE_NAME = 'availabilityChoice';
/** The server shows 30 at most (VacationExportRest.MAX_RESULTS); more than 20 rows are too many for a phone anyway. */
export const MAX_PERSONS = 20;

/** The stored choice, parsed defensively (broken or of an older version: none). */
export function choiceFromJson(json: unknown): AvailabilityChoice {
  const { persons, weeks } = (json as { persons?: unknown; weeks?: unknown } | null) ?? {};
  return {
    persons: Array.isArray(persons)
      ? persons.filter((it): it is VacationExportRef => typeof it?.id === 'number').slice(0, MAX_PERSONS)
      : [],
    weeks: WEEKS.find((it) => it === weeks) ?? DEFAULT_WEEKS,
  };
}

/** [person] added to [persons] (at the end, once). */
export function withPerson(persons: VacationExportRef[], person: VacationExportRef): VacationExportRef[] {
  return persons.some((it) => it.id === person.id) ? persons : [...persons, person].slice(0, MAX_PERSONS);
}

/**
 * The availability of the persons chosen last, one choice per login: shown again when the tab opens, so the usual
 * colleagues are there at once. Loads the view on every change of the choice; a late answer of an older choice is
 * dropped.
 */
class AvailabilityStore {
  private state: AvailabilityState = {
    choice: { persons: [], weeks: DEFAULT_WEEKS },
    view: null,
    loading: false,
    error: null,
  };
  private api: ApiClient | null = null;
  private request = 0;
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
    this.set({ choice: choiceFromJson(JsonCache.readSync(CHOICE_NAME)), view: null, loading: false, error: null });
    void this.refresh();
  }

  add(person: VacationExportRef) {
    this.choose({ ...this.state.choice, persons: withPerson(this.state.choice.persons, person) });
  }

  remove(id: number) {
    this.choose({ ...this.state.choice, persons: this.state.choice.persons.filter((it) => it.id !== id) });
  }

  setWeeks(weeks: Weeks) {
    if (weeks !== this.state.choice.weeks) this.choose({ ...this.state.choice, weeks });
  }

  /** Loads the view of the choice; a failure is kept in the state (the view shown stays). */
  async refresh(): Promise<void> {
    const repository = this.repository();
    const { persons, weeks } = this.state.choice;
    const request = ++this.request;
    if (repository == null || persons.length === 0) {
      this.set({ ...this.state, view: null, loading: false, error: null });
      return;
    }
    this.set({ ...this.state, loading: true, error: null });
    try {
      const view = await repository.view(
        persons.map((it) => it.id),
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
