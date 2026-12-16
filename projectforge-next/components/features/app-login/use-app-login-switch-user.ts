"use client";

import { usePathname, useRouter } from "next/navigation";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { logout } from "@/lib/rs/client";
import { toast } from "@/lib/toast";

/**
 * "Other user" of the app login: the browser session outlives the logout in the app and would log the same user in
 * again. This ends it and shows the login, which brings the user back here (the query holds the challenge of the app).
 */
export function useAppLoginSwitchUser() {
  const router = useRouter();
  const pathname = usePathname();
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: () => logout(),
    onSuccess: () => {
      queryClient.clear();
      const returnUrl = encodeURIComponent(pathname + window.location.search);
      // ?loggedOut: no silent SSO check, it would log the same user in again; ?switchUser: the SSO button asks the SSO
      // server for the login again (prompt=login).
      router.replace(`/login?returnUrl=${returnUrl}&loggedOut&switchUser`);
    },
    onError: (error) =>
      toast.error(error instanceof Error ? error.message : String(error)),
  });
}
