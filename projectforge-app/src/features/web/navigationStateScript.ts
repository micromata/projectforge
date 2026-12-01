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

/** The event next listens to for the navigation state (`APP_NAVIGATION_EVENT` in next's `lib/app-bridge.ts`). */
const EVENT = 'pf-app-navigation';

/**
 * Tells the page shown, a page of the own server, whether the WebView can go back: next then shows its back button
 * (`app-back-button.tsx`), which goes back with `history.back()`. Kept in `window.__pfAppNavigation` for the page's
 * components mounted later, announced by the event for those already shown. Only this boolean goes into the page.
 */
export function navigationStateScript(canGoBack: boolean): string {
  const state = JSON.stringify({ canGoBack });
  return (
    `(function(){try{window.__pfAppNavigation=${state};` +
    `window.dispatchEvent(new CustomEvent(${JSON.stringify(EVENT)},{detail:${state}}));}catch(e){}})();true;`
  );
}
