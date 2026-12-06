"use client";

import { useMemo } from "react";
import { useMenu } from "@/hooks/use-menu";
import type { MenuItem } from "@/lib/rs/types";

function collect(items: MenuItem[] | undefined, ids: Set<string>) {
  for (const item of items ?? []) {
    if (item.id) ids.add(item.id);
    collect(item.subMenu, ids);
  }
}

/**
 * The ids of the entries of the logged-in user's main menu (`MenuItemDefId`, e.g. `COST_SEARCH`), `null` while it
 * loads. The backend sends an entry only to those it lets in (rights, groups, switched off features), so whether a
 * feature exists for the user follows from it without repeating its rule here.
 */
export function useMenuIds(): ReadonlySet<string> | null {
  const { data: menu } = useMenu();
  return useMemo(() => {
    if (!menu) return null;
    const ids = new Set<string>();
    collect(menu.mainMenu?.menuItems, ids);
    return ids;
  }, [menu]);
}
