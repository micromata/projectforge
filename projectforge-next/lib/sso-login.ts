// Login via SSO (OIDC) on the login page: the silent check of the SSO session and the page to return to.
//
// The SSO login leaves the app (`/oauth2/authorization/authentik` → SSO server → `/login/oauth2/code/authentik`) and
// comes back as `/next/login?sso` (OAuth2LoginSuccessHandler), `?ssoSilent` (no SSO session on a silent check) or
// `?ssoError` (SsoAuthenticationFailureHandler). The server can't keep the `returnUrl` through it, the login rotates the
// http session; the tab keeps it in its sessionStorage instead.

/** The page to return to after the SSO login, see [rememberReturnUrl]. */
export const SSO_RETURN_URL_KEY = "pf.sso.returnUrl";

/** Set once the silent check ran in this tab: it runs once per tab only (no loop). */
export const SSO_SILENT_TRIED_KEY = "pf.sso.silentTried";

/** Set in the browser, once the user chose the SSO login: the button gets the focus next time. */
export const SSO_PREFERRED_KEY = "pf.sso.preferred";

/** Query parameters of the login page that stop the silent check. */
const NO_SILENT_CHECK_PARAMS = [
  "loggedOut",
  "ssoError",
  "ssoSilent",
  "local",
  "switchUser",
];

type ParamReader = Pick<URLSearchParams, "has">;

export interface SsoLoginState {
  loggedIn: boolean;
  twoFactorRequired: boolean;
  ssoLoginUrl?: string | null;
  ssoAutoLogin?: boolean;
}

/**
 * Whether the login page checks silently (OIDC prompt=none), if the SSO server has a valid session: only if the
 * server says so, the session isn't logged in yet, the user didn't just log out (or come back from an SSO login that
 * failed or found no session), and it didn't run in this tab before.
 */
export function shouldCheckSsoSilently(
  state: SsoLoginState,
  params: ParamReader,
  storage: Pick<Storage, "getItem">
): boolean {
  if (!state.ssoLoginUrl || !state.ssoAutoLogin) return false;
  if (state.loggedIn || state.twoFactorRequired) return false;
  if (NO_SILENT_CHECK_PARAMS.some((name) => params.has(name))) return false;
  return storage.getItem(SSO_SILENT_TRIED_KEY) == null;
}

/**
 * How the SSO login is started: `silent` checks the session without showing anything (prompt=none), `login` asks for
 * the login again although the session is valid, so another user may log in (prompt=login), `normal` asks only if
 * there is no session.
 */
export type SsoStartMode = "normal" | "silent" | "login";

/** The url starting the SSO login, see [SsoStartMode]. */
export function ssoStartUrl(ssoLoginUrl: string, mode: SsoStartMode): string {
  if (mode === "silent") return `${ssoLoginUrl}?silent`;
  if (mode === "login") return `${ssoLoginUrl}?login`;
  return ssoLoginUrl;
}

/** Keeps the (already sanitized) page to return to through the SSO login, or forgets an older one. */
export function rememberReturnUrl(
  storage: Pick<Storage, "setItem" | "removeItem">,
  returnUrl: string | null
): void {
  if (returnUrl) {
    storage.setItem(SSO_RETURN_URL_KEY, returnUrl);
  } else {
    storage.removeItem(SSO_RETURN_URL_KEY);
  }
}

/**
 * The page to return to: the one of the address bar, else the one kept through the SSO login. Not removed here, an
 * SSO login without session (`?ssoSilent`) still needs it for the login that follows; see [clearSsoLoginState].
 */
export function storedReturnUrl(
  storage: Pick<Storage, "getItem">
): string | null {
  return storage.getItem(SSO_RETURN_URL_KEY);
}

/** After a login: the next time the session is gone, the silent check may run again. */
export function clearSsoLoginState(storage: Pick<Storage, "removeItem">): void {
  storage.removeItem(SSO_RETURN_URL_KEY);
  storage.removeItem(SSO_SILENT_TRIED_KEY);
}

/** sessionStorage, or nothing if the browser refuses it (private mode of old browsers, sandboxed frames). */
export function tabStorage(): Storage | null {
  try {
    return typeof window === "undefined" ? null : window.sessionStorage;
  } catch {
    return null;
  }
}

/** localStorage, or nothing if the browser refuses it. */
export function browserStorage(): Storage | null {
  try {
    return typeof window === "undefined" ? null : window.localStorage;
  } catch {
    return null;
  }
}
