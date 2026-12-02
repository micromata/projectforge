"use client";

import { useEffect } from "react";
import { useRouter } from "next/navigation";
import { useAppStatusSignal } from "@/hooks/use-app-status-signal";
import { useAuth } from "@/hooks/use-auth";
import { Spinner } from "@/components/shared/spinner";
import { BASE_PATH } from "@/lib/config";

export function AuthGuard({ children }: { children: React.ReactNode }) {
  const { isAuthenticated, isLoading } = useAuth();
  const router = useRouter();
  useAppStatusSignal();

  useEffect(() => {
    if (!isLoading && !isAuthenticated) {
      // The page the user is on, path and query string from the address bar at this moment: still the page
      // (this runs before the redirect below), and it is the current one, not the one this guard mounted on
      // (the guard sits in the layout and outlives every navigation inside the app). Not via usePathname /
      // useSearchParams: the latter needs a Suspense boundary above this guard, and a dependency on either
      // would re-run this effect once the redirect has made the address "/login". The query string belongs to
      // the target as well (e.g. the challenge of the app login, /appLogin?…).
      const { pathname, search } = window.location;
      const path =
        pathname === BASE_PATH || pathname.startsWith(`${BASE_PATH}/`)
          ? pathname.slice(BASE_PATH.length) || "/"
          : pathname;
      const returnUrl = encodeURIComponent(path + search);
      router.replace(`/login?returnUrl=${returnUrl}`);
    }
  }, [isLoading, isAuthenticated, router]);

  if (isLoading) {
    return (
      <div className="flex min-h-screen items-center justify-center">
        <Spinner />
      </div>
    );
  }

  if (!isAuthenticated) {
    return null;
  }

  return <>{children}</>;
}
