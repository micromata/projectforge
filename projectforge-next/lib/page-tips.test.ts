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

describe("pageTips", () => {
  const ids = (pathname: string, context: TipContext) =>
    pageTips(pathname, context).map((tip) => tip.id);

  it("puts the page's own tips first, then those of the context and the global ones", () => {
    const tips = ids("/timesheet/12", "edit");
    expect(tips[0]).toBe("timesheet.duration");
    expect(tips).toContain("edit.submit");
    expect(tips.at(-1)).toBe("global.costSearch");
  });

  it("keeps a tip of a form off the list of the same page", () => {
    expect(ids("/timesheet", "list")).not.toContain("timesheet.duration");
    expect(ids("/timesheet", "list")).toContain("timesheet.timer");
  });

  it("has the global tips on any other page", () => {
    expect(ids("/books", "page")).toEqual([...GLOBAL_TIPS]);
  });

  it("shows each tip once", () => {
    for (const segment of Object.keys(PAGE_TIPS))
      for (const context of ["list", "edit", "page"] as const) {
        const tips = ids(`/${segment}`, context);
        expect(tips.length).toBe(new Set(tips).size);
      }
  });
});
