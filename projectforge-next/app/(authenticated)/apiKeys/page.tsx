"use client";

import { ApiKeysAdminPage } from "@/components/features/api-keys/api-keys-admin-page";

/** The api keys of all users (`/next/apiKeys`), for admins. */
export default function ApiKeysRoute() {
  return <ApiKeysAdminPage />;
}
