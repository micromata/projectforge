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

/** An automatic retry at most this often, so a server that is really gone doesn't loop. */
export const AUTO_RETRY_INTERVAL = 30_000;

export type AutoRetryAction = 'restart' | 'retry' | null;

/**
 * What a web tab does by itself when it is shown again (the app back in the foreground, the tab chosen): the page that
 * didn't load ([stalled]) is restarted, a failed one ([error]) tried again, as their buttons do. Not a refusal of the SSO
 * proxy, whose retry is the interactive login in the browser; not again within AUTO_RETRY_INTERVAL of [lastAutoRetry].
 */
export function autoRetryAction(state: {
  stalled: boolean;
  error: { proxyRefusal: boolean } | null;
  lastAutoRetry: number | null;
  now: number;
}): AutoRetryAction {
  const { stalled, error, lastAutoRetry, now } = state;
  if (lastAutoRetry != null && now - lastAutoRetry < AUTO_RETRY_INTERVAL) return null;
  if (error) return error.proxyRefusal ? null : 'retry';
  return stalled ? 'restart' : null;
}
