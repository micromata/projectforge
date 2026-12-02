import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { isAccessDenied } from "@/hooks/use-read-access-guard";
import { rawRequest, request, RsError, setCsrfToken } from "./client";

/**
 * The recovery from a stale CSRF token, as it happens after a server restart: the tab's first requests all
 * log in on their own through the stay-logged-in cookie, so for a moment the token fetched may belong to a
 * session the cookie no longer names. A read refused for that reason must neither fail at once nor be taken
 * for a missing right (which redirected to the start page, i.e. the calendar).
 */
const CSRF_DENIED = () =>
  new Response(JSON.stringify({ csrfTokenRequired: true }), { status: 403 });
const OK = () => new Response(JSON.stringify({ ok: true }), { status: 200 });

type Answer = () => Response | Promise<Response>;

interface MockOptions {
  /** Answers of the calls other than userStatus, in order (per path, or for all paths); OK once used up. */
  answers: Answer[] | Record<string, Answer[]>;
  /** Hold back the userStatus answers: the n-th call waits for the n-th gate. */
  userStatusGates?: Promise<void>[];
}

/** Mocks fetch: userStatus answers token "fresh-<n>", every other call takes the next of `answers`. */
function mockFetch({ answers, userStatusGates = [] }: MockOptions) {
  let tokens = 0;
  let userStatusCalls = 0;
  const fetchMock = vi.fn<
    (url: string, init?: RequestInit) => Promise<Response>
  >(async (url) => {
    if (url !== "/rs/userStatus") {
      const queue = Array.isArray(answers) ? answers : (answers[url] ?? []);
      return (queue.shift() ?? OK)();
    }
    await userStatusGates[userStatusCalls++];
    return new Response(JSON.stringify({ csrfToken: `fresh-${++tokens}` }), {
      status: 200,
    });
  });
  vi.stubGlobal("fetch", fetchMock);
  return fetchMock;
}

const userStatusCalls = (fetchMock: ReturnType<typeof mockFetch>) =>
  fetchMock.mock.calls.filter(([url]) => url === "/rs/userStatus").length;

const post = () => request("/rs/address/list", { method: "POST" });

describe("request: stale CSRF token", () => {
  beforeEach(() => setCsrfToken("old"));
  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
    setCsrfToken(null);
  });

  it("recovers a second time when the first fresh token was already stale", async () => {
    const fetchMock = mockFetch({
      answers: [CSRF_DENIED, CSRF_DENIED, OK],
    });
    await expect(post()).resolves.toEqual({ ok: true });
    expect(userStatusCalls(fetchMock)).toBe(2);
  });

  it("shares one token refresh between calls refused at the same time", async () => {
    let release!: () => void;
    const gate = new Promise<void>((resolve) => (release = resolve));
    const fetchMock = mockFetch({
      answers: [CSRF_DENIED, CSRF_DENIED, CSRF_DENIED],
      userStatusGates: [gate],
    });
    const calls = Promise.all([post(), post(), post()]);
    // All three are refused and waiting for the refresh before it answers.
    await vi.waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(4));
    release();
    await calls;
    expect(userStatusCalls(fetchMock)).toBe(1);
  });

  it("repeats without a refresh of its own when another call has renewed the token meanwhile", async () => {
    const fetchMock = mockFetch({ answers: [CSRF_DENIED, OK] });
    const sent = post();
    setCsrfToken("renewed"); // by another call, while this one was under way
    await expect(sent).resolves.toEqual({ ok: true });
    expect(userStatusCalls(fetchMock)).toBe(0);
    expect(fetchMock.mock.calls[1][1]?.headers).toMatchObject({
      "X-PF-CSRF-Token": "renewed",
    });
  });

  it("doesn't join a refresh after its pause that was started before it", async () => {
    vi.useFakeTimers();
    let releaseA!: () => void;
    const gateA = new Promise<void>((resolve) => (releaseA = resolve));
    let releaseSlow!: () => void;
    const slowRefresh = new Promise<void>((resolve) => (releaseSlow = resolve));
    const fetchMock = mockFetch({
      answers: {
        "/rs/a": [CSRF_DENIED, async () => (await gateA, CSRF_DENIED()), OK],
        "/rs/d": [CSRF_DENIED, OK],
      },
      // The first refresh answers at once, the second (started by D) only at the end.
      userStatusGates: [Promise.resolve(), slowRefresh],
    });
    // A recovers once (refresh 1); its repeat is still under way.
    const a = request("/rs/a", { method: "POST" });
    await vi.waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(3));
    // D is refused meanwhile and starts refresh 2, which takes long.
    const d = request("/rs/d", { method: "POST" });
    await vi.waitFor(() => expect(userStatusCalls(fetchMock)).toBe(2));
    // Later, A's repeat is refused as well: it pauses, and must then fetch a token of its own.
    await vi.advanceTimersByTimeAsync(10);
    releaseA();
    await vi.advanceTimersByTimeAsync(300);
    await expect(a).resolves.toEqual({ ok: true });
    expect(userStatusCalls(fetchMock)).toBe(3);
    releaseSlow();
    await d;
  });

  it("gives up after the bounded recoveries, marked as a CSRF refusal and not as a denied access", async () => {
    mockFetch({ answers: [CSRF_DENIED, CSRF_DENIED, CSRF_DENIED] });
    const error = await post().catch((e: unknown) => e);
    expect(error).toBeInstanceOf(RsError);
    expect((error as RsError).status).toBe(403);
    expect((error as RsError).csrfTokenRequired).toBe(true);
    expect(isAccessDenied(error)).toBe(false);
  });

  it("throws the marked refusal from rawRequest too, for callers building their own errors", async () => {
    mockFetch({ answers: [CSRF_DENIED, CSRF_DENIED, CSRF_DENIED] });
    const error = await rawRequest("/rs/history", { method: "POST" }).catch(
      (e: unknown) => e
    );
    expect((error as RsError).csrfTokenRequired).toBe(true);
  });

  it("still reports a plain 403 as a denied access", async () => {
    mockFetch({ answers: [() => new Response("{}", { status: 403 })] });
    const error = await post().catch((e: unknown) => e);
    expect((error as RsError).csrfTokenRequired).toBe(false);
    expect(isAccessDenied(error)).toBe(true);
  });
});
