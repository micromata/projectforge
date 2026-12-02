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

import { useLocalSearchParams, useRouter } from 'expo-router';
import { useEffect } from 'react';
import { View } from 'react-native';

import { useAuth } from '../../core/auth/authController';
import { AvailabilityScreen } from '../../features/availability/AvailabilityScreen';
import { availability } from '../../features/availability/availabilityStore';
import { AlertBanner } from '../../features/home/AlertBanner';

/**
 * The availability of persons. [userId] (with [name]): a person to add, e.g. of an address opened before; taken once,
 * then removed from the route.
 */
export default function AvailabilityTab() {
  const { userId, name } = useLocalSearchParams<{ userId?: string; name?: string }>();
  const router = useRouter();
  const session = useAuth().session;
  useEffect(() => {
    const id = Number(userId);
    if (!userId || !Number.isFinite(id)) return;
    availability.ensureLoaded();
    availability.add({ id, displayName: name ?? null });
    router.setParams({ userId: undefined, name: undefined });
  }, [userId, name, router]);
  const me = session ? { id: session.userId, displayName: session.fullname ?? session.username ?? null } : null;
  return (
    <View style={{ flex: 1 }}>
      <AlertBanner />
      <AvailabilityScreen me={me} />
    </View>
  );
}
