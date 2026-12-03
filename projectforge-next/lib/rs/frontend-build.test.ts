import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

/**
 * An outdated frontend (a tab opened before a deploy): the request layer sends its build id, learns from every answer
 * which build the backend serves, and turns the backend's refusal of a write (409) into an error the guard shows.
 * The id is read when the module loads, so each test imports the modules anew with the id stubbed.
 */
async function load(buildId: string) {
  vi.resetModules();
  vi.stubEnv("NEXT_PUBLIC_PF_BUILD_ID", buildId);
  const client = await import("./client");
  const { useFrontendVersionStore } =
    await import("@/store/frontend-version-store");
  return { ...client, store: useFrontendVersionStore };
}

function answer(status: number, body: unknown, servedBuildId?: string) {
  const fetchMock = vi.fn<
    (url: string, init?: RequestInit) => Promise<Response>
  >(
    async () =>
      new Response(JSON.stringify(body), {
        status,
        headers: servedBuildId ? { "X-PF-Frontend-Build": servedBuildId } : {},
      })
  );
  vi.stubGlobal("fetch", fetchMock);
  return fetchMock;
}

describe("request: outdated frontend", () => {
  beforeEach(() => vi.unstubAllEnvs());
  afterEach(() => {
    vi.unstubAllGlobals();
    vi.unstubAllEnvs();
  });

  it("sends the own build id", async () => {
    const { request } = await load("own");
    const fetchMock = answer(200, {}, "own");
    await request("/rs/address/1", { method: "GET" });
    const headers = fetchMock.mock.calls[0][1]?.headers as Record<
      string,
      string
    >;
    expect(headers["X-PF-Frontend-Build"]).toBe("own");
  });

  it("marks the tab outdated when the backend serves another build", async () => {
    const { request, store } = await load("own");
    answer(200, {}, "newer");
    await request("/rs/address/1", { method: "GET" });
    expect(store.getState().outdated).toBe(true);
    expect(store.getState().refusedWrites).toBe(0);
  });

  it("stays current for the same build", async () => {
    const { request, store } = await load("own");
    answer(200, {}, "own");
    await request("/rs/address/1", { method: "GET" });
    expect(store.getState().outdated).toBe(false);
  });

  it("throws a marked error for a refused write", async () => {
    const { rawRequest, RsError, store } = await load("own");
    answer(409, { frontendOutdated: true }, "newer");
    const error = await rawRequest("/rs/address/save", { method: "PUT" }).catch(
      (e: unknown) => e
    );
    expect(error).toBeInstanceOf(RsError);
    expect((error as InstanceType<typeof RsError>).frontendOutdated).toBe(true);
    expect(store.getState().refusedWrites).toBe(1);
  });

  it("counts every refused write, so each one asks again", async () => {
    const { rawRequest, store } = await load("own");
    answer(409, { frontendOutdated: true }, "newer");
    await rawRequest("/rs/address/save", { method: "PUT" }).catch(() => null);
    answer(409, { frontendOutdated: true }, "newer");
    await rawRequest("/rs/address/save", { method: "PUT" }).catch(() => null);
    expect(store.getState().refusedWrites).toBe(2);
  });

  it("leaves any other 409 to the caller", async () => {
    const { rawRequest, store } = await load("own");
    answer(409, { message: "conflict" });
    const res = await rawRequest("/rs/address/save", { method: "PUT" });
    expect(res.status).toBe(409);
    expect(store.getState().outdated).toBe(false);
  });

  it("is off without an own build id (dev)", async () => {
    const { request, store } = await load("");
    const fetchMock = answer(200, {}, "newer");
    await request("/rs/address/1", { method: "GET" });
    const headers = fetchMock.mock.calls[0][1]?.headers as Record<
      string,
      string
    >;
    expect(headers["X-PF-Frontend-Build"]).toBeUndefined();
    expect(store.getState().outdated).toBe(false);
  });
});
