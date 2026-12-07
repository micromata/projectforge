import { describe, expect, it } from "vitest";
import {
  socialProfileHref,
  socialProfilesToText,
  toSocialProfileType,
} from "./social-profiles";

describe("socialProfileHref", () => {
  it("takes http(s) urls as they are and adds the scheme to one without", () => {
    expect(socialProfileHref("OTHER", " https://example.org/jane ")).toBe(
      "https://example.org/jane"
    );
    expect(socialProfileHref("XING", "www.xing.com/profile/x")).toBe(
      "https://www.xing.com/profile/x"
    );
  });

  it("expands handles by the network", () => {
    expect(socialProfileHref("LINKEDIN", "@jane-doe")).toBe(
      "https://www.linkedin.com/in/jane-doe"
    );
    expect(socialProfileHref("YOUTUBE", "jane")).toBe(
      "https://www.youtube.com/@jane"
    );
    expect(socialProfileHref("MASTODON", "@jane@mastodon.social")).toBe(
      "https://mastodon.social/@jane"
    );
    expect(socialProfileHref("BLUESKY", "jane.bsky.social")).toBe(
      "https://bsky.app/profile/jane.bsky.social"
    );
  });

  it("links nothing else", () => {
    expect(socialProfileHref("LINKEDIN", "javascript:alert(1)")).toBeNull();
    expect(socialProfileHref("OTHER", "jane")).toBeNull();
    expect(socialProfileHref("MASTODON", "jane")).toBeNull();
    expect(socialProfileHref("LINKEDIN", "jane doe")).toBeNull();
    expect(socialProfileHref("LINKEDIN", "  ")).toBeNull();
  });
});

describe("socialProfilesToText", () => {
  it("writes one line per profile, without blank ones and duplicates", () => {
    expect(
      socialProfilesToText([
        { type: "LINKEDIN", value: " jane-doe " },
        { type: "XING", value: "" },
        { type: "LINKEDIN", value: "jane-doe" },
        { type: "OTHER", value: "https://example.org" },
      ])
    ).toBe("linkedin: jane-doe\nother: https://example.org");
    expect(socialProfilesToText(null)).toBe("");
  });

  it("takes a user name and its link as one profile", () => {
    expect(
      socialProfilesToText([
        { type: "LINKEDIN", value: "jane-doe" },
        { type: "LINKEDIN", value: "https://www.linkedin.com/in/jane-doe/" },
        { type: "XING", value: "jane-doe" },
      ])
    ).toBe("linkedin: jane-doe\nxing: jane-doe");
  });

  it("shows unknown networks as other", () => {
    expect(toSocialProfileType("MYSPACE")).toBe("OTHER");
    expect(toSocialProfileType("XING")).toBe("XING");
  });
});
