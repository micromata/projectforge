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

import { navigationStateScript } from '../navigationStateScript';

/** Runs the script against a page; its window and the events it announced. */
function run(canGoBack: boolean) {
  const events: { type: string; detail: unknown }[] = [];
  const window: Record<string, unknown> = {
    dispatchEvent: (event: { type: string; init: { detail: unknown } }) =>
      events.push({ type: event.type, detail: event.init.detail }),
  };
  const CustomEvent = class {
    constructor(
      public type: string,
      public init: { detail: unknown },
    ) {}
  };
  new Function('window', 'CustomEvent', navigationStateScript(canGoBack))(window, CustomEvent);
  return { state: window.__pfAppNavigation, events };
}

test.each([true, false])('the page is told whether the WebView can go back (%s)', (canGoBack) => {
  expect(run(canGoBack)).toEqual({
    state: { canGoBack },
    events: [{ type: 'pf-app-navigation', detail: { canGoBack } }],
  });
});
