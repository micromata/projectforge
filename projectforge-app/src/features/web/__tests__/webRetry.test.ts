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

import { AUTO_RETRY_INTERVAL, autoRetryAction } from '../webRetry';

const NOW = 1_000_000;
const state = { stalled: false, error: null, lastAutoRetry: null, now: NOW };

test('a page shown: nothing to do', () => {
  expect(autoRetryAction(state)).toBeNull();
});

test('a page that did not load is restarted', () => {
  expect(autoRetryAction({ ...state, stalled: true })).toBe('restart');
});

test('a failed page is tried again', () => {
  expect(autoRetryAction({ ...state, error: { proxyRefusal: false } })).toBe('retry');
});

test('a refusal of the SSO proxy waits for the tap (interactive login)', () => {
  expect(autoRetryAction({ ...state, error: { proxyRefusal: true } })).toBeNull();
});

test('not again right after an automatic retry', () => {
  const error = { proxyRefusal: false };
  expect(autoRetryAction({ ...state, error, lastAutoRetry: NOW - AUTO_RETRY_INTERVAL + 1 })).toBeNull();
  expect(autoRetryAction({ ...state, error, lastAutoRetry: NOW - AUTO_RETRY_INTERVAL })).toBe('retry');
});
