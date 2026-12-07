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
import { useEffect, useState } from 'react';

import { availability } from './availabilityStore';

/**
 * The user of an address (its mail address [email], its last name [name]) whose availability the user may see: only if
 * the search finds exactly one and its name has [name] (the search matches parts, `jo@x.de` also `maijo@x.de`), else
 * (none, several, another person, offline) null. Asked once per address.
 */
/** [user] has the last name [name] (if the address has one). */
export function isPerson(user: VacationExportRef, name: string | null | undefined): boolean {
  if (!name) return true;
  return (user.displayName ?? '').toLocaleLowerCase().includes(name.toLocaleLowerCase());
}

export function useAvailabilityUser(
  email: string | null | undefined,
  name: string | null | undefined,
): VacationExportRef | null {
  const [user, setUser] = useState<{ email: string; user: VacationExportRef | null } | null>(null);
  useEffect(() => {
    const repository = availability.repository();
    if (!email || repository == null) return;
    let current = true;
    repository.searchUsers(email, 2).then(
      (found) => current && setUser({ email, user: found.length === 1 && isPerson(found[0], name) ? found[0] : null }),
      () => current && setUser({ email, user: null }),
    );
    return () => {
      current = false;
    };
  }, [email, name]);
  return user != null && user.email === email ? user.user : null;
}
