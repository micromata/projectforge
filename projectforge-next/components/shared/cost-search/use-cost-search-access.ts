"use client";

import { useMenuIds } from "@/hooks/use-menu-ids";

/** The id of the menu entry (`MenuItemDefId.COST_SEARCH`). */
export const COST_SEARCH_MENU_ID = "COST_SEARCH";

/**
 * Whether the logged-in user may use the cost search: the backend sends its main menu entry only to
 * those it lets in (MenuCreator: cost 2 access or controlling group), so the floating panel and its
 * button follow the same rule without repeating it here.
 */
export function useCostSearchAccess(): boolean {
  return useMenuIds()?.has(COST_SEARCH_MENU_ID) ?? false;
}
