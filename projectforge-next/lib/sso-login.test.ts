import { describe, expect, it } from "vitest";
import {
  SSO_RETURN_URL_KEY,
  SSO_SILENT_TRIED_KEY,
  clearSsoLoginState,
  rememberReturnUrl,
  shouldCheckSsoSilently,
  ssoStartUrl,
  storedReturnUrl,
  type SsoLoginState,
} from "./sso-login";

function memoryStorage(): Storage {
  const map = new Map<string, string>();
  return {
    get length() {
      return map.size;
    },
    clear: () => map.clear(),
    getItem: (key) => map.get(key) ?? null,
    key: (index) => [...map.keys()][index] ?? null,
    removeItem: (key) => void map.delete(key),
    setItem: (key, value) => void map.set(key, value),
  };
}

const notLoggedIn: SsoLoginState = {
  loggedIn: false,
  twoFactorRequired: false,
  ssoLoginUrl: "/oauth2/authorization/authentik",
  ssoAutoLogin: true,
};

describe("sso-login", () => {
  it("checks silently once per tab", () => {
    const storage = memoryStorage();
    const params = new URLSearchParams("returnUrl=%2Fcalendar");
    expect(shouldCheckSsoSilently(notLoggedIn, params, storage)).toBe(true);
    storage.setItem(SSO_SILENT_TRIED_KEY, "1");
    expect(shouldCheckSsoSilently(notLoggedIn, params, storage)).toBe(false);
  });

  it("not after a logout, a failed SSO login, without SSO session or for the emergency access", () => {
    for (const query of [
      "loggedOut",
      "ssoError",
      "ssoSilent",
      "local",
      "switchUser",
    ]) {
      expect(
        shouldCheckSsoSilently(
          notLoggedIn,
          new URLSearchParams(query),
          memoryStorage()
        )
      ).toBe(false);
    }
  });

  it("only if the server asks for it and nobody is logged in", () => {
    const params = new URLSearchParams();
    const check = (state: Partial<SsoLoginState>) =>
      shouldCheckSsoSilently(
        { ...notLoggedIn, ...state },
        params,
        memoryStorage()
      );
    expect(check({ ssoAutoLogin: false })).toBe(false);
    expect(check({ ssoLoginUrl: null })).toBe(false);
    expect(check({ loggedIn: true })).toBe(false);
    expect(check({ twoFactorRequired: true })).toBe(false);
  });

  it("start url", () => {
    const url = "/oauth2/authorization/authentik";
    expect(ssoStartUrl(url, "silent")).toBe(`${url}?silent`);
    expect(ssoStartUrl(url, "login")).toBe(`${url}?login`);
    expect(ssoStartUrl(url, "normal")).toBe(url);
  });

  it("keeps the page to return to through the SSO login", () => {
    const storage = memoryStorage();
    rememberReturnUrl(storage, "/appLogin/abc");
    expect(storedReturnUrl(storage)).toBe("/appLogin/abc");
    rememberReturnUrl(storage, null);
    expect(storedReturnUrl(storage)).toBeNull();
    rememberReturnUrl(storage, "/calendar");
    storage.setItem(SSO_SILENT_TRIED_KEY, "1");
    clearSsoLoginState(storage);
    expect(storage.getItem(SSO_RETURN_URL_KEY)).toBeNull();
    expect(storage.getItem(SSO_SILENT_TRIED_KEY)).toBeNull();
  });
});
