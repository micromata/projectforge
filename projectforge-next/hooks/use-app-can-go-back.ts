"use client";

import { useSyncExternalStore } from "react";
import { APP_NAVIGATION_EVENT, appCanGoBack } from "@/lib/app-bridge";

function subscribe(onChange: () => void) {
  window.addEventListener(APP_NAVIGATION_EVENT, onChange);
  return () => window.removeEventListener(APP_NAVIGATION_EVENT, onChange);
}

/** Whether the app showing these pages can go back (false in a browser and with an older app). */
export function useAppCanGoBack(): boolean {
  return useSyncExternalStore(subscribe, appCanGoBack, () => false);
}
