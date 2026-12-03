"use client";

import { useTranslations } from "next-intl";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ConfirmDialog } from "@/components/shared/confirm-dialog";
import { FormAlert } from "@/components/shared/form-alert";
import { PageShell } from "@/components/shared/page-shell";
import { PageTitleRow } from "@/components/shared/page-title-row";
import {
  ALL_API_KEYS_QUERY_KEY,
  fetchAllApiKeys,
  revokeApiKey,
} from "@/lib/rs/api-keys";
import { ApiKeyTable } from "./api-key-table";
import { useRevokeApiKey } from "./use-revoke-api-key";

/**
 * The api keys of all users (`/next/apiKeys`, admins only; the backend refuses everybody else): who has
 * which key with which permissions, and the revocation of any of them. A key can neither be shown nor
 * created here.
 */
export function ApiKeysAdminPage() {
  const t = useTranslations();
  const queryClient = useQueryClient();
  const { data, isError } = useQuery({
    queryKey: ALL_API_KEYS_QUERY_KEY,
    queryFn: ({ signal }) => fetchAllApiKeys(signal),
  });
  const { pending, setPending, busy, revoke } = useRevokeApiKey(
    revokeApiKey,
    (keys) => queryClient.setQueryData(ALL_API_KEYS_QUERY_KEY, keys)
  );

  return (
    <PageShell>
      <PageTitleRow
        category={t("menu.administration")}
        title={t("user.apiKeys._")}
      />
      <div className="flex flex-col gap-3 px-4 pb-6 pt-2">
        <p className="text-sm text-muted-foreground">
          {t("user.apiKeys.admin.tooltip")}
        </p>
        {/* Not an empty list on a failed request: the admin would believe there were no keys to revoke. */}
        {isError && <FormAlert tone="error">{t("errorpage.title")}</FormAlert>}
        {data && (
          <ApiKeyTable
            keys={data}
            withUser
            canRevoke
            busy={busy}
            onRevoke={setPending}
          />
        )}
      </div>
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
    </PageShell>
  );
}
