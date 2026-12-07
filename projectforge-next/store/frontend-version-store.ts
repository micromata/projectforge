import { create } from "zustand";

interface FrontendVersionState {
  /**
   * The backend serves a newer frontend than the one running in this tab (a deploy since the tab was
   * loaded). Set by the request layer (lib/rs/frontend-build.ts), read by FrontendOutdatedGuard.
   */
  outdated: boolean;
  /**
   * How many writes of this outdated frontend the backend refused (409): each one asks for a reload again, also
   * after the user chose "later" for the one before.
   */
  refusedWrites: number;
  markOutdated: (writeRefused: boolean) => void;
}

/** Global: the request layer sets it outside of React, the guard in the root layout shows it. */
export const useFrontendVersionStore = create<FrontendVersionState>((set) => ({
  outdated: false,
  refusedWrites: 0,
  // Unchanged state for a repeated mark: every response of an outdated tab marks it again.
  markOutdated: (writeRefused) =>
    set((s) =>
      writeRefused
        ? { outdated: true, refusedWrites: s.refusedWrites + 1 }
        : s.outdated
          ? s
          : { outdated: true }
    ),
}));
