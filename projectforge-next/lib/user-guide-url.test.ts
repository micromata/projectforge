import { describe, expect, it } from "vitest";
import { quickStartUrl, userGuideUrl } from "./user-guide-url";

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

  it("links a chapter by its anchor", () => {
    expect(userGuideUrl("de", "leave")).toBe(
      "https://projectforge.org/de/docs/userguide/#leave"
    );
  });
});

describe("quickStartUrl", () => {
  it("links the quick start in the user's language", () => {
    expect(quickStartUrl("en")).toBe(
      "https://projectforge.org/docs/quickstart/"
    );
    expect(quickStartUrl("de", "quick_way_wizards")).toBe(
      "https://projectforge.org/de/docs/quickstart/#quick_way_wizards"
    );
  });
});
