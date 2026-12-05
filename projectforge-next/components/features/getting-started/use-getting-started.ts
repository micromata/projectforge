"use client";

import { useQuery } from "@tanstack/react-query";
import { fetchGettingStarted } from "@/lib/rs/getting-started";

export const GETTING_STARTED_KEY = ["gettingStarted"] as const;

/**
 * The first steps of an administrator (GettingStartedRest), asked for administrators only: for everybody else
 * the endpoint refuses, and the start page forwards at once. `undefined` while loading or not asked.
 */
export function useGettingStarted(isAdmin: boolean) {
  return useQuery({
    queryKey: GETTING_STARTED_KEY,
    queryFn: ({ signal }) => fetchGettingStarted(signal),
    enabled: isAdmin,
    staleTime: 60_000,
    retry: false,
  });
}
