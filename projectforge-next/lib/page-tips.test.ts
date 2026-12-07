import { readFileSync } from "node:fs";
import path from "node:path";
import { describe, expect, it } from "vitest";
import {
  CONTEXT_TIPS,
  GLOBAL_TIPS,
  PAGE_TIPS,
  TIPS,
  pageTips,
  type TipContext,
} from "./page-tips";

const ALL = Object.values(TIPS);

function read(dir: string, file: string): string {
  return readFileSync(path.resolve(process.cwd(), dir, file), "utf8");
}

/** The keys of a bundle of the backend, where the texts of the tips live. */
function keysOf(file: string): Set<string> {
  const text = read("../projectforge-business/src/main/resources", file);
  return new Set([...text.matchAll(/^([\w.-]+)\s*=/gm)].map((m) => m[1]));
}

describe("TIPS", () => {
  it.each(["I18nResources.properties", "I18nResources_de.properties"])(
    "has every title and text in %s",
    (file) => {
      const keys = keysOf(file);
      const missing = ALL.flatMap((tip) => [tip.titleKey, tip.textKey]).filter(
        (key) => !keys.has(key)
      );
      expect(missing).toEqual([]);
    }
  );

  it.each(["userguide.adoc", "de/userguide.adoc"])(
    "links sections of the chapter in %s",
    (file) => {
      const anchors = new Set(
        [...read("../site/_docs", file).matchAll(/^\[\[([\w-]+)\]\]$/gm)].map(
          (m) => m[1]
        )
      );
      expect(anchors).toContain("tips");
      const missing = ALL.map((tip) => tip.anchor).filter(
        (anchor) => !anchors.has(anchor)
      );
      expect(missing).toEqual([]);
    }
  );

  it("places every tip somewhere", () => {
    const placed = new Set([
      ...Object.values(PAGE_TIPS)
        .flat()
        .map((p) => (typeof p === "string" ? p : p.id)),
      ...Object.values(CONTEXT_TIPS).flat(),
      ...GLOBAL_TIPS,
    ]);
    expect(Object.keys(TIPS).filter((id) => !placed.has(id as never))).toEqual(
      []
    );
  });
});

/** A menu with every feature a tip names. */
const FULL_MENU = new Set(
  ALL.flatMap((tip) => ("menuId" in tip ? [tip.menuId] : []))
);

describe("pageTips", () => {
  const ids = (
    pathname: string,
    context: TipContext,
    menuIds: ReadonlySet<string> | null = FULL_MENU
  ) => {
    const { own, general, global } = pageTips(pathname, context, menuIds);
    return {
      own: own.map((tip) => tip.id),
      general: general.map((tip) => tip.id),
      global: global.map((tip) => tip.id),
    };
  };

  it("keeps the page's own tips apart from those of every form and the global ones", () => {
    const { own, general, global } = ids("/timesheet/12", "edit");
    expect(own[0]).toBe("timesheet.duration");
    expect(own).not.toContain("edit.submit");
    expect(general).toEqual([...CONTEXT_TIPS.edit]);
    expect(global).toEqual([...GLOBAL_TIPS]);
  });

  it("keeps a tip of a form off the list of the same page", () => {
    expect(ids("/timesheet", "list").own).not.toContain("timesheet.duration");
    expect(ids("/timesheet", "list").own).toContain("timesheet.timer");
  });

  it("has only general tips on a list without tips of its own", () => {
    const { own, general, global } = ids("/kunde", "list");
    expect(own).toEqual([]);
    expect(general).toEqual([...CONTEXT_TIPS.list]);
    expect(global).toEqual([...GLOBAL_TIPS]);
  });

  it("has the global tips on any other page", () => {
    expect(ids("/books", "page")).toEqual({
      own: [],
      general: [],
      global: [...GLOBAL_TIPS],
    });
  });

  it("shows each tip once", () => {
    for (const segment of Object.keys(PAGE_TIPS))
      for (const context of ["list", "edit", "page"] as const) {
        const { own, general, global } = ids(`/${segment}`, context);
        const all = [...own, ...general, ...global];
        expect(all.length).toBe(new Set(all).size);
      }
  });

  it("leaves out the tips of a feature the user's menu hasn't", () => {
    expect(ids("/calendar", "page").own).toContain("timesheet.timer");
    expect(ids("/books", "page").global).toContain("global.costSearch");
    const without = new Set(["TIMESHEET_LIST"]);
    expect(ids("/books", "page", without).global).toEqual(["global.menu"]);
    expect(ids("/calendar", "page", new Set()).own).not.toContain(
      "timesheet.timer"
    );
    // Not before the menu is loaded either.
    expect(ids("/books", "page", null).global).toEqual(["global.menu"]);
  });
});
