"use client";

import { Checkbox } from "@/components/ui/checkbox";
import type { ApiKeyScope } from "@/lib/rs/api-keys";

/** The permissions a new api key may get, each with its description. */
export function ApiKeyScopeCheckboxes({
  scopes,
  value,
  onChange,
}: {
  scopes: ApiKeyScope[];
  value: string[];
  onChange: (value: string[]) => void;
}) {
  const toggle = (scope: string, checked: boolean) =>
    onChange(checked ? [...value, scope] : value.filter((s) => s !== scope));
  return (
    <div className="flex flex-col gap-2">
      {scopes.map((scope) => (
        <label key={scope.value} className="flex items-start gap-2">
          <Checkbox
            className="mt-0.5"
            checked={value.includes(scope.value)}
            onCheckedChange={(checked) => toggle(scope.value, checked === true)}
          />
          <span className="text-sm">
            {scope.label}
            <span className="block text-xs text-muted-foreground">
              {scope.description}
            </span>
          </span>
        </label>
      ))}
    </div>
  );
}
