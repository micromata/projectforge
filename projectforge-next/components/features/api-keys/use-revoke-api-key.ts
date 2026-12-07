"use client";

import { useState } from "react";
import { useTranslations } from "next-intl";
import { RsError } from "@/lib/rs/client";
import type { ApiKey } from "@/lib/rs/api-keys";
import { toast } from "@/lib/toast";

/**
 * The revocation of a key behind a confirmation: `pending` is the key to be confirmed, `revoke` calls the
 * backend and hands the remaining keys to `onRevoked`.
 */
export function useRevokeApiKey(
  revokeCall: (id: number) => Promise<ApiKey[]>,
  onRevoked: (remaining: ApiKey[]) => void
) {
  const t = useTranslations();
  const [pending, setPending] = useState<ApiKey | null>(null);
  const [busy, setBusy] = useState(false);
  const revoke = async (key: ApiKey) => {
    setBusy(true);
    try {
      onRevoked(await revokeCall(key.id));
      toast.success(t("user.apiKey.revoke.successful"));
    } catch (error) {
      toast.error(error instanceof RsError ? error.message : String(error));
    } finally {
      setBusy(false);
    }
  };
  return { pending, setPending, busy, revoke };
}
