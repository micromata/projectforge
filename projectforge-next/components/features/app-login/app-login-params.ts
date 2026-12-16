import type { AppLoginStatus } from "./app-login-status";

/**
 * The parameters the ProjectForge app passes to `/appLogin` (AppLogin.login of the app).
 *
 * The app sends them twice: packed into one parameter `login` (base64url of a json object, first in the query)
 * and one by one. An SSO proxy in front of the server may keep only the first parameter when it redirects a
 * browser without a proxy session to its login and back (an unencoded `rd=…?a=1&b=2` loses everything after the
 * first `&`); the packed one survives that. Some proxies bring the browser back without any query: against a server
 * that can (`appLoginPath` of the system status and the token), the app also puts the packed one into the path
 * (`/appLogin/<login>`), which wins. An app of an older version sends the single ones only.
 */
export interface AppLoginParams {
  challenge: string | null;
  state: string | null;
  deviceName: string | null;
  platform: string | null;
  deviceId: number | null;
  /** A page of the app's WebView asked for a second factor fresher than this (ms). */
  max2FAAgeMillis: number | null;
  /**
   * The app connected as [deviceId] proves that it holds its token (AppAuthService.isValidDeviceProof): a renewal,
   * the page doesn't ask to connect the app again (isConnectedAppRenewal).
   */
  deviceProof: string | null;
}

/** The fields of the packed parameter, as the app writes them. */
interface PackedLogin {
  challenge?: unknown;
  state?: unknown;
  device?: unknown;
  platform?: unknown;
  deviceId?: unknown;
  max2FAAge?: unknown;
  deviceProof?: unknown;
}

export function readAppLoginParams(
  params: Pick<URLSearchParams, "get">,
  pathLogin: string | null = null
): AppLoginParams {
  const packed = unpack(pathLogin) ?? unpack(params.get("login"));
  const text = (key: keyof PackedLogin, single: string) => {
    const value = packed?.[key];
    return typeof value === "string" && value
      ? value
      : params.get(single) || null;
  };
  const positive = (key: keyof PackedLogin, single: string) => {
    const value = Number(packed?.[key]);
    return Number.isInteger(value) && value > 0
      ? value
      : Number(params.get(single)) || null;
  };
  return {
    challenge: text("challenge", "challenge"),
    state: text("state", "state"),
    deviceName: text("device", "device"),
    platform: text("platform", "platform"),
    deviceId: positive("deviceId", "deviceId"),
    max2FAAgeMillis: positive("max2FAAge", "max2FAAge"),
    deviceProof: text("deviceProof", "deviceProof"),
  };
}

/**
 * The app renews its login only for the second factor a page of its WebView asked for: the page asks directly for
 * the second factor, whose success is the confirmation (no question "connect the app").
 */
export function isSecondFactorRenewal(params: AppLoginParams): boolean {
  return params.deviceId != null && params.max2FAAgeMillis != null;
}

/**
 * An app already connected renews its login (its SSO proxy session or its second factor expired) and proves that it
 * holds the device's token: the page connects it without asking again, if the server accepts the proof.
 */
export function isConnectedAppRenewal(params: AppLoginParams): boolean {
  return (
    params.deviceId != null &&
    params.deviceProof != null &&
    !isSecondFactorRenewal(params)
  );
}

/**
 * Whether the page connects the app with the device's proof, without asking: the renewal of an app already connected
 * (`connecting`), or a renewal for a page whose second factor is fresh already ([fresh]), if the app sent a proof.
 */
export function connectsWithProof(
  status: AppLoginStatus,
  params: AppLoginParams,
  fresh: boolean
): boolean {
  if (status === "connecting") return true;
  return (
    status === "ask" &&
    isSecondFactorRenewal(params) &&
    params.deviceProof != null &&
    fresh
  );
}

/** What the page shows, see appLoginView. */
export type AppLoginView =
  "loading" | "connecting" | "secondFactor" | "question" | "status";

/**
 * Nothing while the second factor is checked (or the page leaves for the SSO server), "connecting" only for the
 * connection without the user's confirmation (until it failed), the second factor for a renewal of a page that isn't
 * fresh, else the question; the end states as text.
 */
export function appLoginView(opts: {
  status: AppLoginStatus;
  params: AppLoginParams;
  secondFactorPending: boolean;
  fresh: boolean;
  authorizeFailed: boolean;
}): AppLoginView {
  const { status, params, secondFactorPending, fresh, authorizeFailed } = opts;
  if (status !== "ask" && status !== "connecting") return "status";
  if (secondFactorPending) return "loading";
  if (connectsWithProof(status, params, fresh) && !authorizeFailed) {
    return "connecting";
  }
  if (status === "ask" && isSecondFactorRenewal(params) && !fresh) {
    return "secondFactor";
  }
  return status === "ask" ? "question" : "status";
}

/** The json object of the packed parameter, null if there is none or it isn't readable. */
function unpack(value: string | null): PackedLogin | null {
  if (!value) return null;
  try {
    const base64 = value.replace(/-/g, "+").replace(/_/g, "/");
    const binary = atob(base64.padEnd(Math.ceil(base64.length / 4) * 4, "="));
    const bytes = Uint8Array.from(binary, (char) => char.charCodeAt(0));
    const json: unknown = JSON.parse(new TextDecoder().decode(bytes));
    return json && typeof json === "object" ? (json as PackedLogin) : null;
  } catch {
    return null;
  }
}
