import { afterEach, describe, expect, it, vi } from "vitest";
import { appCanGoBack } from "./app-bridge";

describe("appCanGoBack", () => {
  afterEach(() => vi.unstubAllGlobals());

  it("is false without a state of the app (a browser, an older app)", () => {
    vi.stubGlobal("window", {});
    expect(appCanGoBack()).toBe(false);
  });

  it("follows the state the app told", () => {
    vi.stubGlobal("window", { __pfAppNavigation: { canGoBack: true } });
    expect(appCanGoBack()).toBe(true);
    vi.stubGlobal("window", { __pfAppNavigation: { canGoBack: false } });
    expect(appCanGoBack()).toBe(false);
  });

  it("takes nothing but true", () => {
    vi.stubGlobal("window", { __pfAppNavigation: { canGoBack: "yes" } });
    expect(appCanGoBack()).toBe(false);
  });
});
