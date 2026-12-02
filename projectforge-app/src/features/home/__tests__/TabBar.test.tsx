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

import { fireEvent, render, screen } from '@testing-library/react-native';

import { TabBar, TabBarProps } from '../TabBar';

// The icons need the fonts of expo-asset, not there in the tests.
jest.mock('@expo/vector-icons', () => ({ Ionicons: () => null }));
const mockWidth = { current: 393 };
const mockHeight = { current: 800 };
jest.mock('react-native/Libraries/Utilities/useWindowDimensions', () => ({
  __esModule: true,
  default: () => ({ width: mockWidth.current, height: mockHeight.current, scale: 2, fontScale: 1 }),
}));
jest.mock('expo-router', () => ({ Tabs: () => null }));
jest.mock('react-native-safe-area-context', () => ({ useSafeAreaInsets: () => ({ bottom: 0 }) }));
jest.mock('../../../core/settings/appSettings', () => ({
  APP_TABS: ['addresses', 'timesheets', 'availability', 'pages', 'chat'],
  appSettings: { setLastTab: jest.fn() },
}));
jest.mock('../../../core/status/userStatus', () => ({
  chatEnabled: () => true,
  userStatus: { refresh: jest.fn(async () => {}) },
  useUserStatus: () => ({ status: null }),
}));
jest.mock('../../../core/status/otherServers', () => ({ useOtherServers: () => [] }));

const mockWeb = {
  states: { pages: { canGoBack: false, canGoForward: false, hasPage: true } },
  handle: { goBack: jest.fn(), goForward: jest.fn() },
};
jest.mock('../../web/webTabs', () => ({
  CHAT_PATH: '/next/chat',
  useWebMenuOpen: () => false,
  useWebTabStates: () => ({ pages: mockWeb.states.pages, chat: mockWeb.states.pages }),
  webTabs: { handle: () => mockWeb.handle, setMenu: jest.fn() },
}));

const ROUTES = ['addresses', 'timesheets', 'availability', 'pages', 'chat'].map((name) => ({ key: name, name }));

/** The bar (or the [rail]) on the tab [focused] in a window [width] wide. */
async function renderBar(focused: string, width = 393, rail: 'left' | 'right' | null = null) {
  mockWidth.current = width;
  const props = {
    state: { routes: ROUTES, index: ROUTES.findIndex((it) => it.name === focused) },
    navigateToTab: jest.fn(),
    issue: null,
    rail,
  } as unknown as TabBarProps & { issue: null };
  await render(<TabBar {...props} />);
}

beforeEach(() => {
  mockHeight.current = 800;
  mockWeb.states.pages = { canGoBack: false, canGoForward: false, hasPage: true };
  jest.clearAllMocks();
});

test('no back on a native tab', async () => {
  await renderBar('addresses');
  expect(screen.queryByLabelText('Back')).toBeNull();
});

test('back on a web tab, dimmed without history', async () => {
  await renderBar('pages');
  expect(screen.getByLabelText('Back')).toBeDisabled();
});

test('back goes back in the pages of the tab', async () => {
  mockWeb.states.pages = { canGoBack: true, canGoForward: false, hasPage: true };
  await renderBar('pages');
  fireEvent.press(screen.getByLabelText('Back'));
  expect(mockWeb.handle.goBack).toHaveBeenCalled();
});

test('forward only if the bar has room for it', async () => {
  // Five tabs, back, forward, bell and menu: 9 × 44 + 8 = 404 pt (Pro Max, iPad).
  await renderBar('pages', 402);
  expect(screen.queryByLabelText('Forward')).toBeNull();
  await renderBar('pages', 430);
  expect(screen.getByLabelText('Forward')).toBeTruthy();
});

test('in the rail forward only if the height has room for it', async () => {
  mockHeight.current = 375;
  await renderBar('pages', 800, 'left');
  expect(screen.getByLabelText('Back')).toBeTruthy();
  expect(screen.queryByLabelText('Forward')).toBeNull();
  mockHeight.current = 1000;
  await renderBar('pages', 1300, 'left');
  expect(screen.getByLabelText('Forward')).toBeTruthy();
});
