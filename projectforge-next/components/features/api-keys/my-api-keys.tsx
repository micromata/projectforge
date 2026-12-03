"use client";

import { useState } from "react";
import { useTranslations } from "next-intl";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { HugeiconsIcon } from "@hugeicons/react";
import { Add01Icon } from "@hugeicons/core-free-icons";
import { Button } from "@/components/ui/button";
import { ConfirmDialog } from "@/components/shared/confirm-dialog";
import {
  fetchMyApiKeys,
  MY_API_KEYS_QUERY_KEY,
  revokeMyApiKey,
  type ApiKey,
  type MyApiKeys as MyApiKeysData,
} from "@/lib/rs/api-keys";
import { ApiKeyCreateDialog } from "./api-key-create-dialog";
import { ApiKeyCreatedDialog } from "./api-key-created-dialog";
import { ApiKeyTable } from "./api-key-table";
import { useRevokeApiKey } from "./use-revoke-api-key";

/**
 * The api keys of the logged-in user, for the My account page: listed, created (shown once) and revoked,
 * each with its own immediate call; nothing of it belongs to the account form around it.
 */
export function MyApiKeys() {
  const t = useTranslations();
  const queryClient = useQueryClient();
  const { data } = useQuery({
    queryKey: MY_API_KEYS_QUERY_KEY,
    queryFn: ({ signal }) => fetchMyApiKeys(signal),
  });
  const [creating, setCreating] = useState(false);
  const [createdKey, setCreatedKey] = useState<string | null>(null);
  const setKeys = (keys: ApiKey[]) =>
    queryClient.setQueryData<MyApiKeysData>(MY_API_KEYS_QUERY_KEY, (old) =>
      old ? { ...old, keys } : old
    );
  const { pending, setPending, busy, revoke } = useRevokeApiKey(
    revokeMyApiKey,
    setKeys
  );
  if (!data) return null;
  const canWrite = data.writeAccess;

  return (
    // Keeps Return inside the dialogs from saving the account form around them (see BookingGrantDialog).
    <div
      className="flex flex-col gap-3"
      onKeyDown={(event) => event.stopPropagation()}
    >
      <p className="text-sm text-muted-foreground">
        {t("user.apiKey.tooltip")}
      </p>
      <ApiKeyTable
        keys={data.keys}
        canRevoke={canWrite}
        busy={busy}
        onRevoke={setPending}
      />
      {canWrite && data.scopes.length > 0 && (
        <div>
          <Button
            type="button"
            variant="outline"
            onClick={() => setCreating(true)}
          >
            <HugeiconsIcon icon={Add01Icon} size={14} aria-hidden />
            {t("user.apiKey.new")}
          </Button>
        </div>
      )}
      {creating && (
        <ApiKeyCreateDialog
          init={data}
          onClose={() => setCreating(false)}
          onCreated={(key, keys) => {
            setKeys(keys);
            setCreating(false);
            setCreatedKey(key);
          }}
        />
      )}
      {createdKey && (
        <ApiKeyCreatedDialog
          apiKey={createdKey}
          onClose={() => setCreatedKey(null)}
        />
      )}
      <ConfirmDialog
        open={pending != null}
        onOpenChange={(open) => !open && setPending(null)}
        title={t("user.apiKey.revoke._")}
        description={t("user.apiKey.revoke.question")}
        confirmLabel={t("user.apiKey.revoke._")}
        destructive
        onConfirm={() => {
          if (pending) void revoke(pending);
          setPending(null);
        }}
      />
    </div>
  );
}
