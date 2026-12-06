"use client";

import { useCallback, useSyncExternalStore } from "react";

/** The ids of the tips the user has seen (see [PageTips]), in the browser's local storage: one device only. */
export const SEEN_TIPS_KEY = "pf.tips.seen";

const listeners = new Set<() => void>();

function read(): string {
  try {
    return window.localStorage.getItem(SEEN_TIPS_KEY) ?? "";
  } catch {
    return "";
  }
}

function subscribe(onChange: () => void) {
  listeners.add(onChange);
  // Another tab marking tips as seen.
  window.addEventListener("storage", onChange);
  return () => {
    listeners.delete(onChange);
    window.removeEventListener("storage", onChange);
  };
}

function parse(raw: string): Set<string> {
  return new Set(raw ? raw.split(",") : []);
}

/**
 * Which tips were seen, and `markSeen` for those just shown. Nothing counts as seen while rendering on the
 * server and in the first client render, so the dot of unread tips may appear a moment late, never wrongly gone.
 */
export function useSeenTips() {
  const raw = useSyncExternalStore(subscribe, read, () => null);
  const markSeen = useCallback((ids: readonly string[]) => {
    const seen = parse(read());
    const before = seen.size;
    ids.forEach((id) => seen.add(id));
    if (seen.size === before) return;
    try {
      window.localStorage.setItem(SEEN_TIPS_KEY, [...seen].join(","));
    } catch {
      // Private mode or full storage: the dot just stays.
      return;
    }
    listeners.forEach((listener) => listener());
  }, []);
  return { seen: raw === null ? null : parse(raw), markSeen };
}
