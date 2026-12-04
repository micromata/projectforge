import { describe, expect, it } from "vitest";
import { userGuideUrl } from "./user-guide-url";

describe("userGuideUrl", () => {
  it("links the German guide for German", () => {
    expect(userGuideUrl("de")).toBe(
      "https://projectforge.org/de/docs/userguide/"
    );
  });

  it("links the English guide for any other language", () => {
    expect(userGuideUrl("en")).toBe("https://projectforge.org/docs/userguide/");
    expect(userGuideUrl("fr")).toBe("https://projectforge.org/docs/userguide/");
  });
});
