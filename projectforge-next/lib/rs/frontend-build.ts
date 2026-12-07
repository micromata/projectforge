import { useFrontendVersionStore } from "@/store/frontend-version-store";

/**
 * Header carrying the id of a frontend build (scripts/pf-build-id.mjs): sent with every backend call, and answered by
 * the backend with the id of the frontend it serves (FrontendVersionFilter). A tab opened before a deploy thereby
 * learns that it is outdated, and the backend refuses its writes (409), which could otherwise lose data: an old form
 * doesn't know the fields a new backend expects.
 */
export const FRONTEND_BUILD_HEADER = "X-PF-Frontend-Build";

/** The id of this build; empty in dev (`next dev`), where the check is off. */
export const FRONTEND_BUILD_ID = process.env.NEXT_PUBLIC_PF_BUILD_ID ?? "";

/** Body of the 409 the backend refuses a write of an outdated frontend with. */
export interface FrontendOutdatedBody {
  frontendOutdated?: boolean;
}

/** The header to send, empty without a build id. */
export function frontendBuildHeaders(): Record<string, string> {
  return FRONTEND_BUILD_ID
    ? { [FRONTEND_BUILD_HEADER]: FRONTEND_BUILD_ID }
    : {};
}

/**
 * Compares the id of the frontend the backend serves with the own one and marks this tab as outdated if they
 * differ. No id on either side (dev, an older backend, a response from elsewhere): nothing is known, nothing marked.
 */
export function checkServedFrontendBuild(servedBuildId: string | null): void {
  if (
    FRONTEND_BUILD_ID &&
    servedBuildId &&
    servedBuildId !== FRONTEND_BUILD_ID
  ) {
    useFrontendVersionStore.getState().markOutdated(false);
  }
}

/** Marks this tab as outdated after the backend refused one of its writes. */
export function markWriteRefused(): void {
  useFrontendVersionStore.getState().markOutdated(true);
}
