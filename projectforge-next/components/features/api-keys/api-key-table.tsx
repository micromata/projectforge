"use client";

import { useTranslations } from "next-intl";
import { HugeiconsIcon } from "@hugeicons/react";
import { Delete02Icon } from "@hugeicons/core-free-icons";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import type { ApiKey } from "@/lib/rs/api-keys";

/**
 * The api keys of a user (My account) or of all users (admin page, `withUser`). Plain rows rather than a
 * DataTable, like the devices of My account: a handful of keys per user, nothing to sort, filter or page.
 * Never shows a key itself, only its first characters.
 */
export function ApiKeyTable({
  keys,
  withUser = false,
  canRevoke,
  busy,
  onRevoke,
}: {
  keys: ApiKey[];
  withUser?: boolean;
  canRevoke: boolean;
  busy: boolean;
  onRevoke: (key: ApiKey) => void;
}) {
  const t = useTranslations();
  if (keys.length === 0) {
    return <p className="text-sm">{t("user.apiKey.none")}</p>;
  }
  return (
    <div className="overflow-x-auto">
      <table className="w-full text-left text-sm">
        <thead className="text-xs text-muted-foreground">
          <tr>
            {withUser && (
              <th className="py-1 pr-3 font-medium">{t("user.apiKey.user")}</th>
            )}
            <th className="py-1 pr-3 font-medium">{t("user.apiKey.name._")}</th>
            <th className="py-1 pr-3 font-medium">{t("user.apiKey.scopes")}</th>
            <th className="py-1 pr-3 font-medium">
              {t("user.apiKey.validUntil._")}
            </th>
            <th className="py-1 pr-3 font-medium">
              {t("user.apiKey.allowedIps._")}
            </th>
            <th className="py-1 pr-3 font-medium">
              {t("user.apiKey.lastUsed")}
            </th>
            <th className="py-1 pr-3 font-medium">
              {t("user.apiKey.created._")}
            </th>
            <th className="py-1" />
          </tr>
        </thead>
        <tbody>
          {keys.map((key) => (
            <tr
              key={key.id}
              data-testid="api-key"
              className="border-t border-border align-top"
            >
              {withUser && (
                <td className="py-1.5 pr-3">{key.userDisplayName}</td>
              )}
              <td className="py-1.5 pr-3">
                <div className="break-all">{key.name}</div>
                <code className="text-xs text-muted-foreground">
                  {key.keyPrefix}…
                </code>
              </td>
              <td className="py-1.5 pr-3">{key.scopeLabels.join(", ")}</td>
              <td className="py-1.5 pr-3 whitespace-nowrap">
                {key.validUntilFormatted}
                {key.expired && (
                  <Badge variant="destructive" className="ml-2">
                    {t("user.apiKey.expired")}
                  </Badge>
                )}
              </td>
              <td className="py-1.5 pr-3 break-all">
                {key.allowedIps || t("user.apiKey.anyIp")}
              </td>
              <td className="py-1.5 pr-3">
                {key.lastUsedFormatted ?? "–"}
                {key.lastUsedIp && (
                  <div className="text-xs text-muted-foreground">
                    {key.lastUsedIp}
                  </div>
                )}
              </td>
              <td className="py-1.5 pr-3">{key.createdFormatted}</td>
              <td className="py-1 text-right">
                {canRevoke && (
                  <Button
                    type="button"
                    variant="outline"
                    className="text-destructive"
                    disabled={busy}
                    aria-label={`${t("user.apiKey.revoke._")}: ${key.name}`}
                    onClick={() => onRevoke(key)}
                  >
                    <HugeiconsIcon icon={Delete02Icon} size={14} aria-hidden />
                    {t("user.apiKey.revoke._")}
                  </Button>
                )}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
