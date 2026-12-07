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

import { BusinessCardsState, cardsTarget } from '../businessCardsStore';

// The store loads the cards (and their photos) from the server: not here.
jest.mock('../../../core/auth/authController', () => ({ authController: { subscribe: jest.fn(), getState: jest.fn() } }));

/** The state with cards of [ids]. */
function withCards(...ids: (string | undefined)[]): BusinessCardsState {
  return {
    status: 'data',
    cards: { data: { cards: ids.map((id) => ({ card: { id }, preview: {} })) }, fromCache: false },
  } as unknown as BusinessCardsState;
}

test('the only card opens at once', () => {
  expect(cardsTarget(withCards('a1'))).toEqual({ card: 'a1' });
});

test('several, none or not loaded: the list', () => {
  expect(cardsTarget(withCards('a1', 'b2'))).toBe('list');
  expect(cardsTarget(withCards())).toBe('list');
  expect(cardsTarget(withCards(undefined))).toBe('list');
  expect(cardsTarget({ status: 'loading' })).toBe('list');
  expect(cardsTarget({ status: 'error', error: new Error('x') })).toBe('list');
});
