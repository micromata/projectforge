/**
 * The "First steps" card of an administrator on a fresh installation (`org.projectforge.rest.GettingStartedRest`,
 * administrators only).
 */

import { request } from "./client";

export interface GettingStartedStatus {
  /** The installation is fresh and the card wasn't dismissed. */
  show: boolean;
  /** Somebody besides the administrator has an active account. */
  usersDone: boolean;
  /** A structure element exists below the root. */
  structureDone: boolean;
}

const BASE = "/rs/gettingStarted";

export function fetchGettingStarted(
  signal?: AbortSignal
): Promise<GettingStartedStatus> {
  return request<GettingStartedStatus>(BASE, { method: "GET" }, signal);
}

/** Hides the card for good (for the logged-in administrator). */
export function dismissGettingStarted(): Promise<GettingStartedStatus> {
  return request<GettingStartedStatus>(`${BASE}/dismiss`, { method: "POST" });
}
