import { describe, expect, it } from "vitest";
import {
  appLoginView,
  connectsWithProof,
  isConnectedAppRenewal,
  isSecondFactorRenewal,
  readAppLoginParams,
} from "./app-login-params";

/** base64url without padding, as the app packs it. */
function pack(json: object): string {
  const bytes = new TextEncoder().encode(JSON.stringify(json));
  return btoa(String.fromCharCode(...bytes))
    .replace(/\+/g, "-")
    .replace(/\//g, "_")
    .replace(/=+$/, "");
}

describe("readAppLoginParams", () => {
  it("reads the packed parameter, also when the proxy dropped the single ones", () => {
    const login = pack({
      challenge: "c",
      state: "s",
      device: "Jörgs iPhone",
      platform: "ios",
      deviceId: 42,
      max2FAAge: 60000,
      deviceProof: "proof",
    });
    expect(
      readAppLoginParams(new URLSearchParams(`login=${login}&challenge=c`))
    ).toEqual({
      challenge: "c",
      state: "s",
      deviceName: "Jörgs iPhone",
      platform: "ios",
      deviceId: 42,
      max2FAAgeMillis: 60000,
      deviceProof: "proof",
    });
  });

  it("prefers the packed parameter of the path, the proxy may drop the query", () => {
    const path = pack({ challenge: "pc", state: "ps", device: "Phone" });
    expect(readAppLoginParams(new URLSearchParams(""), path)).toEqual({
      challenge: "pc",
      state: "ps",
      deviceName: "Phone",
      platform: null,
      deviceId: null,
      max2FAAgeMillis: null,
      deviceProof: null,
    });
    expect(
      readAppLoginParams(
        new URLSearchParams(`login=${pack({ challenge: "c", state: "s" })}`),
        path
      ).challenge
    ).toBe("pc");
  });

  it("falls back to the query if the path holds no readable login", () => {
    expect(
      readAppLoginParams(new URLSearchParams("challenge=c&state=s"), "garbage")
        .challenge
    ).toBe("c");
  });

  it("reads the single parameters of an older app", () => {
    expect(
      readAppLoginParams(
        new URLSearchParams("challenge=c&state=s&device=Phone&platform=android")
      )
    ).toEqual({
      challenge: "c",
      state: "s",
      deviceName: "Phone",
      platform: "android",
      deviceId: null,
      max2FAAgeMillis: null,
      deviceProof: null,
    });
  });

  it("ignores an unreadable packed parameter", () => {
    expect(
      readAppLoginParams(new URLSearchParams("login=%%%&challenge=c"))
    ).toMatchObject({ challenge: "c", state: null });
    expect(
      readAppLoginParams(
        new URLSearchParams(`login=${pack({ deviceId: "x" })}`)
      )
    ).toMatchObject({ challenge: null, deviceId: null });
  });
});

describe("isSecondFactorRenewal", () => {
  const params = (query: string) =>
    readAppLoginParams(new URLSearchParams(query));

  it("is the renewal for a page: device and max age of the second factor", () => {
    expect(isSecondFactorRenewal(params("deviceId=42&max2FAAge=60000"))).toBe(
      true
    );
  });

  it("asks the question for a new login and a plain renewal", () => {
    expect(isSecondFactorRenewal(params("challenge=c&state=s"))).toBe(false);
    expect(isSecondFactorRenewal(params("deviceId=42"))).toBe(false);
    expect(isSecondFactorRenewal(params("max2FAAge=60000"))).toBe(false);
  });
});

describe("isConnectedAppRenewal", () => {
  const params = (query: string) =>
    readAppLoginParams(new URLSearchParams(query));

  it("is the renewal of a connected app: device and proof", () => {
    expect(isConnectedAppRenewal(params("deviceId=42&deviceProof=p"))).toBe(
      true
    );
  });

  it("asks the question without a proof and leaves the second factor renewal to its own page", () => {
    expect(isConnectedAppRenewal(params("deviceId=42"))).toBe(false);
    expect(isConnectedAppRenewal(params("deviceProof=p"))).toBe(false);
    expect(
      isConnectedAppRenewal(params("deviceId=42&deviceProof=p&max2FAAge=60000"))
    ).toBe(false);
  });
});

describe("appLoginView", () => {
  const base = readAppLoginParams(
    new URLSearchParams("challenge=c&state=s&device=d")
  );
  const pageRenewal = { ...base, deviceId: 42, max2FAAgeMillis: 60000 };
  const view = (
    status: Parameters<typeof appLoginView>[0]["status"],
    params = base,
    more: { pending?: boolean; fresh?: boolean; failed?: boolean } = {}
  ) =>
    appLoginView({
      status,
      params,
      secondFactorPending: more.pending ?? false,
      fresh: more.fresh ?? false,
      authorizeFailed: more.failed ?? false,
    });

  it("shows nothing while the second factor is checked, never 'connecting' before the user agreed", () => {
    expect(view("ask", base, { pending: true })).toBe("loading");
    expect(view("ask")).toBe("question");
  });

  it("asks for the second factor of a page, unless it is fresh: then the proof, or the question without one", () => {
    expect(view("ask", pageRenewal)).toBe("secondFactor");
    expect(view("ask", pageRenewal, { fresh: true })).toBe("question");
    const withProof = { ...pageRenewal, deviceProof: "p" };
    expect(connectsWithProof("ask", withProof, true)).toBe(true);
    expect(connectsWithProof("ask", withProof, false)).toBe(false);
    expect(view("ask", withProof, { fresh: true })).toBe("connecting");
    expect(view("ask", withProof, { fresh: true, failed: true })).toBe(
      "question"
    );
  });

  it("connects a connected app after the check, the end states as text", () => {
    expect(view("connecting", base, { pending: true })).toBe("loading");
    expect(view("connecting")).toBe("connecting");
    expect(view("done")).toBe("status");
    expect(view("cancelled", base, { pending: true })).toBe("status");
  });
});
