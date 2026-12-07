import type {
  FilterFavoritesResponse,
  ListMetaData,
  ListPageRequest,
  MagicFilter,
  MenuData,
  ResultSet,
  SystemStatus,
  UserStatus,
} from "./types";
import {
  checkServedFrontendBuild,
  FRONTEND_BUILD_HEADER,
  FrontendOutdatedBody,
  frontendBuildHeaders,
  markWriteRefused,
} from "./frontend-build";

export class RsError extends Error {
  constructor(
    public status: number,
    message: string,
    /**
     * A 403 for a stale or missing CSRF token that rawRequest could not recover: the session is in flux (e.g.
     * after a server restart, see refreshCsrfToken), not an access the user lacks.
     */
    public csrfTokenRequired = false,
    /**
     * A 409 of the backend refusing a write of this outdated frontend (a tab opened before a deploy, see
     * lib/rs/frontend-build.ts). FrontendOutdatedGuard asks for a reload; the form keeps its input until then.
     */
    public frontendOutdated = false
  ) {
    super(message);
    this.name = "RsError";
  }
}

let networkErrorText: (() => string) | null = null;
let frontendOutdatedText: (() => string) | null = null;

/** The localized text for a write the backend refused because this frontend is outdated (registered by the shell). */
export function setFrontendOutdatedText(text: (() => string) | null): void {
  frontendOutdatedText = text;
}

/**
 * The error for a write the backend refused because this frontend is outdated (409 `frontendOutdated`, see
 * lib/rs/frontend-build.ts); marks the tab, so that FrontendOutdatedGuard asks for a reload.
 */
export function frontendOutdatedError(path: string): RsError {
  markWriteRefused();
  return new RsError(
    409,
    frontendOutdatedText?.() ?? `409 frontend outdated: ${path}`,
    false,
    true
  );
}

/** The localized text for a request that never reached the server (registered by the app shell). */
export function setNetworkErrorText(text: (() => string) | null): void {
  networkErrorText = text;
}

/**
 * A fetch that never reached the server rejects with the browser's own text ("NetworkError when attempting
 * to fetch resource."), English and technical: replace it by the user's language where the shell has
 * registered one. An abort stays an AbortError, which callers rely on.
 */
function rethrowNetworkError(e: unknown): never {
  if (e instanceof TypeError && networkErrorText) {
    throw new RsError(0, networkErrorText());
  }
  throw e;
}

// Body Spring sends (403) when My2FARequestHandler demands a second factor for a
// protected action, see RestAuthenticationUtils.doFilter / TwoFactorRequired.
interface TwoFactorRequiredBody {
  twoFactorRequired?: boolean;
  expiryMillis?: number;
}

/**
 * Asks the user for a second factor and resolves to true once it succeeded.
 * Registered by the app shell (see components/shared/two-factor-provider.tsx) so
 * request() can transparently repeat the interrupted call.
 */
export type TwoFactorHandler = (expiryMillis?: number) => Promise<boolean>;

let twoFactorHandler: TwoFactorHandler | null = null;

export function setTwoFactorHandler(handler: TwoFactorHandler | null): void {
  twoFactorHandler = handler;
}

/**
 * Asks for a second factor without a request having been refused, e.g. before a WebAuthn registration
 * (its challenge is spent by the attempt, so it can't simply be repeated after a 403).
 *
 * @returns true once the 2FA succeeded, false if it was cancelled (or no dialog is registered).
 */
export function requestSecondFactor(expiryMillis?: number): Promise<boolean> {
  return twoFactorHandler
    ? twoFactorHandler(expiryMillis)
    : Promise.resolve(false);
}

// --- CSRF token ---

/**
 * CSRF token of the session, sent with every state-changing call (see RestCsrfProtection).
 *
 * Kept in a module variable rather than localStorage on purpose: an XSS must not be able to read it,
 * and a reload fetches userStatus anyway.
 */
let csrfToken: string | null = null;

export function setCsrfToken(token: string | null | undefined): void {
  csrfToken = token ?? null;
}

/** For the one caller that cannot go through rawRequest: the XHR upload in ./upload.ts. */
export function getCsrfToken(): string | null {
  return csrfToken;
}

/** Body Spring sends (403) when the CSRF token was missing or stale (RestCsrfProtection.deny). */
interface CsrfRequiredBody {
  csrfTokenRequired?: boolean;
}

/** How often one call may recover from a stale CSRF token, see refreshCsrfToken. */
const MAX_CSRF_RECOVERIES = 2;

/** The pause before a further recovery, for the parallel cookie logins to settle (see refreshCsrfToken). */
const CSRF_SETTLE_MS = 250;

/** The refresh under way, shared by all calls refused at the same time, and when it was started. */
let csrfRefresh: { promise: Promise<boolean>; startedAt: number } | null = null;

/**
 * Re-fetches the session's token after a 403 with `csrfTokenRequired`: the token rotates when the session
 * changes (login, session timeout), and the caller shouldn't have to care.
 *
 * After a server restart a tab's first requests arrive without a session, at once (refetch on focus). Each of
 * them logs in on its own through the stay-logged-in cookie, so each gets a session of its own, and the browser
 * keeps the cookie of whichever answer comes last. A token fetched in that moment may belong to a session the
 * cookie no longer names, which is why a call may recover more than once, the later time after a pause. A
 * burst of refused calls shares one refresh.
 *
 * @param notBefore A refresh under way is joined only if it was started at or after this time: one started
 * before the caller's pause would bring the very token the pause was meant to get past.
 */
function refreshCsrfToken(notBefore = 0): Promise<boolean> {
  if (csrfRefresh && csrfRefresh.startedAt >= notBefore) {
    return csrfRefresh.promise;
  }
  const refresh = {
    startedAt: Date.now(),
    promise: fetchUserStatus()
      // fetchUserStatus stores the token itself.
      .then((status) => !!status.csrfToken)
      .catch(() => false)
      .finally(() => {
        if (csrfRefresh === refresh) csrfRefresh = null;
      }),
  };
  csrfRefresh = refresh;
  return refresh.promise;
}

function delay(ms: number, signal?: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(signal.reason);
      return;
    }
    const onAbort = () => {
      clearTimeout(timer);
      reject(signal?.reason);
    };
    const timer = setTimeout(() => {
      signal?.removeEventListener("abort", onAbort);
      resolve();
    }, ms);
    signal?.addEventListener("abort", onAbort, { once: true });
  });
}

/** GET/HEAD are not checked for a token, mirroring RestCsrfProtection.isStateChangingMethod. */
function isStateChangingMethod(method?: string): boolean {
  const upper = (method ?? "GET").toUpperCase();
  return upper !== "GET" && upper !== "HEAD" && upper !== "OPTIONS";
}

/** Internal: which one-shot recoveries a request has already used up. */
interface RetriesUsed {
  twoFactor?: boolean;
  /** The number of CSRF recoveries made, at most MAX_CSRF_RECOVERIES. */
  csrf?: number;
}

/**
 * Sends a request and hands back the raw Response, 2FA and CSRF retry included.
 *
 * A 403 for a stale CSRF token that could not be recovered is not handed back but thrown, as an
 * [RsError] marked `csrfTokenRequired`: it is never data for the caller, and every caller would otherwise
 * have to tell it from a denied access itself (see isAccessDenied).
 *
 * Action calls need this instead of request() (see lib/rs/dynamic.ts): their protocol uses the status
 * code (406 carries validation errors) and the content type (octet-stream is a download) as data.
 */
export async function rawRequest(
  path: string,
  init: RequestInit,
  signal?: AbortSignal,
  // Internal: each recovery may only be attempted a bounded number of times per call,
  // or a permanently failing check would loop.
  retriesUsed: RetriesUsed = {}
): Promise<Response> {
  // Backend paths (/rs, /rsPublic) are root-relative, NOT prefixed with the
  // app's basePath: Spring serves them at the origin root, not under /next.
  // Dev: next.config.ts rewrites proxy them to :8080. Prod: same Spring origin.
  const url = path;
  // The token this call is sent with: a refusal of it needs no refresh if another call has renewed it meanwhile.
  const sentCsrfToken = isStateChangingMethod(init.method) ? csrfToken : null;
  const res = await fetch(url, {
    credentials: "include",
    ...init,
    signal,
    headers: {
      // A multipart body (file upload) must keep the Content-Type the browser builds: it carries
      // the boundary, which we cannot know here. Setting it would make Spring's part parser fail.
      ...(init.body instanceof FormData
        ? {}
        : { "Content-Type": "application/json" }),
      // Identifies this app (RestAuthenticationUtils.isNextClient): lists answer with the lean rows of
      // the page instead of the full DTO. Not a security feature, the backend checks every client alike.
      "X-PF-Frontend": "next",
      // The id of this build: the backend refuses writes of an outdated frontend (lib/rs/frontend-build.ts).
      ...frontendBuildHeaders(),
      // Central CSRF protection: no call site can forget it. Only sent where the
      // backend checks it, so a stale token can't break a read.
      ...(sentCsrfToken ? { "X-PF-CSRF-Token": sentCsrfToken } : {}),
      ...(init.headers ?? {}),
    },
  }).catch(rethrowNetworkError);
  checkServedFrontendBuild(res.headers.get(FRONTEND_BUILD_HEADER));
  if (res.status === 409) {
    const body = (await res
      .clone()
      .json()
      .catch(() => null)) as FrontendOutdatedBody | null;
    if (body?.frontendOutdated) {
      // Thrown here rather than handed to the caller: a write protocol (entity.ts) would read the 409 as an answer.
      throw frontendOutdatedError(path);
    }
  }
  if (res.status === 403) {
    const body = (await res
      .clone()
      .json()
      .catch(() => null)) as (TwoFactorRequiredBody & CsrfRequiredBody) | null;
    if (body?.twoFactorRequired && !retriesUsed.twoFactor && twoFactorHandler) {
      if (await twoFactorHandler(body.expiryMillis)) {
        return rawRequest(path, init, signal, {
          ...retriesUsed,
          twoFactor: true,
        });
      }
    }
    if (body?.csrfTokenRequired) {
      // Stale or missing token (e.g. the session was renewed): fetch a fresh one and repeat.
      const csrfRecoveries = retriesUsed.csrf ?? 0;
      if (
        csrfRecoveries < MAX_CSRF_RECOVERIES &&
        (await recoverCsrfToken(sentCsrfToken, csrfRecoveries, signal))
      ) {
        return rawRequest(path, init, signal, {
          ...retriesUsed,
          csrf: csrfRecoveries + 1,
        });
      }
      throw new RsError(
        res.status,
        `${res.status} ${res.statusText}: ${path}`,
        true
      );
    }
  }
  return res;
}

/**
 * Gets a token for repeating a call refused for its CSRF token, see refreshCsrfToken.
 *
 * @param sentCsrfToken The token the refused call was sent with.
 * @param recoveries The recoveries the call has made so far; from the second one on it pauses first.
 * @returns true if there is a token to repeat the call with.
 */
async function recoverCsrfToken(
  sentCsrfToken: string | null,
  recoveries: number,
  signal?: AbortSignal
): Promise<boolean> {
  // Renewed by another call since this one was sent: repeat with that one, no refresh of its own.
  if (csrfToken && csrfToken !== sentCsrfToken) return true;
  let notBefore = 0;
  if (recoveries > 0) {
    notBefore = Date.now();
    await delay(CSRF_SETTLE_MS, signal);
  }
  return refreshCsrfToken(notBefore);
}

export async function request<O>(
  path: string,
  init: RequestInit,
  signal?: AbortSignal
): Promise<O> {
  const res = await rawRequest(path, init, signal);
  if (!res.ok) {
    throw new RsError(res.status, `${res.status} ${res.statusText}: ${path}`);
  }
  return (await res.json()) as O;
}

// Same-origin POST so the Next.js mock route handler at /rs/{entity}/list
// can intercept it. When the real Spring backend is wired in, swap this
// for a rewrite in next.config.ts rather than changing call sites.
export function fetchList<O>(
  entity: string,
  filter: MagicFilter,
  signal?: AbortSignal,
  doNotStore = false
): Promise<ResultSet<O>> {
  // A query parameter, not a body field: the body stays the plain MagicFilter the legacy app posts too.
  return request<ResultSet<O>>(
    `/rs/${entity}/list${doNotStore ? "?doNotStore=true" : ""}`,
    { method: "POST", body: JSON.stringify(filter) },
    signal
  );
}

/**
 * One server-side page of a list: the backend materializes the ordered id list once per (user, filter)
 * in the session, then serves `[offset, offset+limit)` of it (see `AbstractEntityRest.listPage`). Unlike
 * {@link fetchList} — which returns the whole result set for the client to page — this returns just the
 * page, and `ResultSet.totalSize` carries the size of the whole result.
 *
 * @param refresh Drop the cached id list and rebuild it, for the reload right after the client's own
 *   write; a stale list can only yield a short page, never a forbidden row (access is re-checked per row).
 */
export function fetchListPage<O>(
  entity: string,
  filter: MagicFilter,
  offset: number,
  limit: number,
  refresh = false,
  signal?: AbortSignal,
  doNotStore = false
): Promise<ResultSet<O>> {
  const body: ListPageRequest = { filter, offset, limit, refresh, doNotStore };
  return request<ResultSet<O>>(
    `/rs/${entity}/listPage`,
    { method: "POST", body: JSON.stringify(body) },
    signal
  );
}

export function fetchOne<O>(
  entity: string,
  id: number,
  signal?: AbortSignal
): Promise<O> {
  return request<O>(`/rs/${entity}/${id}`, { method: "GET" }, signal);
}

/**
 * The entity an "add" starts from, as the backend presets it: `OrderEntityRest.newBaseDTO` puts today
 * into the date of entry and the date of offer of a new order (but not into the date of decision, which
 * is only known once the customer has decided), the logged-in project manager in as contact person and
 * `IN_ERSTELLUNG` as its status — and `AuftragDao` refuses to save an order without one.
 *
 * `{entity}/newEntry` answers with that preset and nothing else
 * (`AbstractEntityRest.getNewEntry`). Its predecessor `{entity}/edit` wrapped it in the
 * server-rendered edit layout, which a hand-built page has no use for.
 *
 * @param params Query parameters for the preset. `newBaseDO` is handed the request, so an entity may
 *   read one: `TaskEntityRest` takes `parentTaskId` and presets the parent of a new subtask, which is
 *   the only way the tree can say "add below *this* task". Null and undefined are dropped, so a
 *   caller may pass an unresolved id without special-casing it.
 * @throws RsError with status 406 and the backend's message as its message if the parameters ask for a
 *   preset that can't be built (`NewEntryPresetException`).
 */
export async function fetchNew<O>(
  entity: string,
  params?: Record<string, string | number | boolean | null | undefined>,
  signal?: AbortSignal
): Promise<O> {
  const query = new URLSearchParams();
  for (const [key, value] of Object.entries(params ?? {})) {
    if (value !== undefined && value !== null) query.set(key, String(value));
  }
  const suffix = query.size > 0 ? `?${query}` : "";
  const path = `/rs/${entity}/newEntry${suffix}`;
  const res = await rawRequest(path, { method: "GET" }, signal);
  if (res.status === 406) {
    // A preset the parameters can't produce (e.g. an order position of another order, see
    // NewEntryPresetException): the backend's message, which the edit page shows instead of the form.
    const body = (await res.json().catch(() => null)) as {
      validationErrors?: { message?: string }[];
    } | null;
    const message = body?.validationErrors
      ?.map((error) => error.message)
      .filter(Boolean)
      .join(" ");
    throw new RsError(406, message || `406 ${res.statusText}: ${path}`);
  }
  if (!res.ok) {
    throw new RsError(res.status, `${res.status} ${res.statusText}: ${path}`);
  }
  return (await res.json()) as O;
}

// Entity writes (insert, update, markAsDeleted, …) live in ./entity.ts: they speak the
// ResponseAction protocol, where 406 carries the validation errors, so they need the raw
// Response rather than request()'s parsed body.

// The change history of an entity lives in ./history.ts.

// --- Authentication ---

export function fetchSystemStatus(signal?: AbortSignal): Promise<SystemStatus> {
  return request<SystemStatus>(
    "/rsPublic/systemStatus",
    { method: "GET" },
    signal
  );
}

// Login, 2FA and password reset live in ./auth.ts (they speak the next-only
// JSON contract, not the UILayout ResponseAction protocol).

/**
 * Also refreshes the CSRF token: this is the one call every app start makes, and the token belongs to
 * the same session as the user it returns. Doing it here means no caller has to remember to.
 */
export async function fetchUserStatus(
  signal?: AbortSignal
): Promise<UserStatus> {
  const status = await request<UserStatus>(
    "/rs/userStatus",
    { method: "GET" },
    signal
  );
  setCsrfToken(status.csrfToken);
  return status;
}

export async function logout(signal?: AbortSignal): Promise<unknown> {
  try {
    return await request<unknown>("/rs/logout", { method: "POST" }, signal);
  } finally {
    // The token belonged to the session that just ended; the next login fetches a new one.
    setCsrfToken(null);
  }
}

// --- Saved list filters (AbstractEntityRest "filter/*", stored in the user's prefs) ---

/**
 * Applies a saved filter and returns the list page state for it.
 *
 * The endpoint also makes it the user's current filter server-side, so the answer is the same payload
 * the page loaded initially (see `AbstractEntityRest.selectFavoriteFilter`). Only the filter fields are
 * read here.
 */
export function selectFilterFavorite(
  entity: string,
  id: number,
  signal?: AbortSignal
): Promise<FilterFavoritesResponse> {
  return request<FilterFavoritesResponse>(
    `/rs/${entity}/filter/select?id=${id}`,
    { method: "POST" },
    signal
  );
}

/** Saves the given filter under a new name. `filter.id` must be unset. */
export function createFilterFavorite(
  entity: string,
  filter: MagicFilter,
  signal?: AbortSignal
): Promise<FilterFavoritesResponse> {
  return request<FilterFavoritesResponse>(
    `/rs/${entity}/filter/create`,
    { method: "POST", body: JSON.stringify(filter) },
    signal
  );
}

/** Overwrites the saved filter identified by `filter.id` with the given values. */
export function updateFilterFavorite(
  entity: string,
  filter: MagicFilter,
  signal?: AbortSignal
): Promise<FilterFavoritesResponse> {
  return request<FilterFavoritesResponse>(
    `/rs/${entity}/filter/update`,
    { method: "POST", body: JSON.stringify(filter) },
    signal
  );
}

export function renameFilterFavorite(
  entity: string,
  id: number,
  newName: string,
  signal?: AbortSignal
): Promise<FilterFavoritesResponse> {
  return request<FilterFavoritesResponse>(
    `/rs/${entity}/filter/rename?id=${id}&newName=${encodeURIComponent(newName)}`,
    { method: "POST" },
    signal
  );
}

/** Deletes a saved filter. */
export function deleteFilterFavorite(
  entity: string,
  id: number,
  signal?: AbortSignal
): Promise<FilterFavoritesResponse> {
  return request<FilterFavoritesResponse>(
    `/rs/${entity}/filter/delete?id=${id}`,
    { method: "POST" },
    signal
  );
}

// --- Menu ---

export function fetchMenu(signal?: AbortSignal): Promise<MenuData> {
  return request<MenuData>("/rs/menu", { method: "GET" }, signal);
}

/**
 * Reports a menu entry the user just opened, so `MenuData.recentMenu` offers it again. All three
 * frontends do this; the server owns the history (RecentMenuEntriesService).
 *
 * @param key `MenuItem.key` as this client received it — the server normalizes and ignores anything
 * that is no menu entry, so a caller needs to know none of those rules.
 */
export async function reportMenuUsage(key: string): Promise<void> {
  try {
    // `keepalive`, because most menu entries still point at Wicket or the legacy app: the document
    // is being torn down while this is in flight, which would cancel an ordinary fetch.
    // The answer is 204, so there is no body to read.
    await rawRequest("/rs/menu/recent", {
      method: "POST",
      body: JSON.stringify({ key }),
      keepalive: true,
    });
  } catch {
    // A history is worth no interruption of the navigation the user asked for.
  }
}

// --- List pages ---

/**
 * Everything a hand built list page needs beside its rows: the filter fields of the entity, the filter
 * the user left the page with, and their saved filters (`AbstractEntityRest.requestListMeta`).
 */
export function fetchListMeta(
  entity: string,
  signal?: AbortSignal
): Promise<ListMetaData> {
  return request<ListMetaData>(
    `/rs/${entity}/listMeta`,
    { method: "GET" },
    signal
  );
}
