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

import { render, screen } from '@testing-library/react-native';

import { MoreMenu } from '../MoreMenu';

jest.mock('@expo/vector-icons', () => ({ Ionicons: () => null }));
jest.mock('react-native-gesture-handler', () => ({ GestureDetector: ({ children }: { children: unknown }) => children }));
jest.mock('expo-router', () => ({ usePathname: () => '/pages', useRouter: () => ({ navigate: jest.fn() }) }));
jest.mock('../../../core/auth/authController', () => ({ authController: { getState: () => ({ session: null }) } }));
jest.mock('../../../core/platform', () => ({ appVersion: '1.0.0' }));
jest.mock('../../../core/status/otherServers', () => ({ useOtherServers: () => [] }));
jest.mock('../../../core/ui/tabSheets', () => ({ tabSheets: { close: jest.fn(), open: jest.fn() }, useTabSheet: () => 'more' }));
// The sheet and the list without their animations: only the labels of the items.
jest.mock('../../../core/ui/TabSheet', () => ({
  TabSheet: ({ children }: { children: (pull: unknown) => unknown }) => children(null),
}));
jest.mock('../../../core/ui/MenuSheet', () => ({
  MenuList: ({ items }: { items: { key: string; label: string }[] }) => {
    const { Text } = jest.requireActual('react-native');
    return items.map((it) => <Text key={it.key}>{it.label}</Text>);
  },
}));
jest.mock('../../web/webTabs', () => ({
  useWebTabStates: () => ({ pages: { canGoBack: true, canGoForward: true, hasPage: true } }),
  webTabs: { handle: () => undefined, open: jest.fn() },
}));
jest.mock('../TabBar', () => ({ compatibilityText: () => '' }));

test('back and forward in the menu only if the bar has no room for them', async () => {
  await render(<MoreMenu issue={null} />);
  expect(screen.queryByText('Back')).toBeNull();
  expect(screen.queryByText('Forward')).toBeNull();
  await render(<MoreMenu issue={null} withForward />);
  expect(screen.queryByText('Back')).toBeNull();
  expect(screen.getByText('Forward')).toBeTruthy();
  await render(<MoreMenu issue={null} withBack withForward />);
  expect(screen.getByText('Back')).toBeTruthy();
  expect(screen.getByText('Forward')).toBeTruthy();
});
