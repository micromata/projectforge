import { readFileSync } from "node:fs";
import path from "node:path";
import { describe, expect, it } from "vitest";
import { USER_GUIDE_ANCHORS, userGuideAnchor } from "./user-guide-anchors";

/** The anchors `[[id]]` of a guide of the website. */
function anchorsOf(file: string): Set<string> {
  const text = readFileSync(
    path.resolve(process.cwd(), "../site/_docs", file),
    "utf8"
  );
  return new Set([...text.matchAll(/^\[\[([\w-]+)\]\]/gm)].map((m) => m[1]));
}

describe("USER_GUIDE_ANCHORS", () => {
  it.each(["userguide.adoc", "de/userguide.adoc"])(
    "every chapter exists in %s",
    (file) => {
      const anchors = anchorsOf(file);
      const missing = Object.values(USER_GUIDE_ANCHORS).filter(
        (anchor) => !anchors.has(anchor)
      );
      expect(missing).toEqual([]);
    }
  );
});

describe("userGuideAnchor", () => {
  it("takes the first segment of the path", () => {
    expect(userGuideAnchor("/vacation/12")).toBe("leave");
    expect(userGuideAnchor("/calendar")).toBe("calendar");
  });

  it("has nothing for other pages", () => {
    expect(userGuideAnchor("/")).toBeUndefined();
    expect(userGuideAnchor("/books")).toBeUndefined();
    expect(userGuideAnchor(null)).toBeUndefined();
  });
});
