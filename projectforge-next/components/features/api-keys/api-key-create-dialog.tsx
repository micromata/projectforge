"use client";

import { useState } from "react";
import { useMutation } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import {
  DialogContent,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { GuardedDialog } from "@/components/shared/guarded-dialog";
import { DateInput } from "@/components/shared/date-input";
import { FormAlert } from "@/components/shared/form-alert";
import { Spinner } from "@/components/shared/spinner";
import { useFormatContext } from "@/hooks/use-format";
import { plusDays } from "@/lib/date-period-math";
import {
  createMyApiKey,
  type ApiKeyFieldError,
  type MyApiKeys,
} from "@/lib/rs/api-keys";
import { todayOf } from "@/lib/user-zone";
import { ApiKeyDialogField as DialogField } from "./api-key-dialog-field";
import { ApiKeyScopeCheckboxes } from "./api-key-scope-checkboxes";

/** Preset of a new key's validity: short-lived keys are the safer default. */
const DEFAULT_VALIDITY_DAYS = 90;

/**
 * A new api key of the logged-in user: name, last day of validity, permissions (scopes) and the optional
 * ip restriction. Validated by the backend (406 with the field errors). Creating requires a fresh second
 * factor, asked for by the client (see lib/rs/api-keys.ts). `onCreated` gets the key in clear text, which is
 * shown once.
 */
export function ApiKeyCreateDialog({
  init,
  onCreated,
  onClose,
}: {
  init: MyApiKeys;
  onCreated: (key: string, keys: MyApiKeys["keys"]) => void;
  onClose: () => void;
}) {
  const t = useTranslations();
  const today = todayOf(useFormatContext());
  const preset = plusDays(today, DEFAULT_VALIDITY_DAYS);
  const [name, setName] = useState("");
  const [validUntil, setValidUntil] = useState<string | null>(
    preset < init.maxValidUntil ? preset : init.maxValidUntil
  );
  // With a single scope there is nothing to choose: it is preselected.
  const [scopes, setScopes] = useState<string[]>(
    init.scopes.length === 1 ? [init.scopes[0].value] : []
  );
  const [allowedIps, setAllowedIps] = useState("");
  const [errors, setErrors] = useState<ApiKeyFieldError[]>([]);
  const create = useMutation({
    mutationFn: () => createMyApiKey({ name, validUntil, scopes, allowedIps }),
    onSuccess: (result) => {
      if (result.kind === "created") onCreated(result.key, result.keys);
      else setErrors(result.errors);
    },
  });
  const errorsOf = (field: string) =>
    errors.filter((e) => e.fieldId === field).map((e) => e.message ?? "");
  const general = errors.filter((e) => !e.fieldId).map((e) => e.message);

  return (
    <GuardedDialog open onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="max-h-[90vh] overflow-y-auto sm:max-w-xl">
        <DialogHeader>
          <DialogTitle>{t("user.apiKey.new")}</DialogTitle>
        </DialogHeader>
        <div className="flex flex-col gap-4">
          {create.isError && (
            <FormAlert tone="error">{t("errorpage.title")}</FormAlert>
          )}
          {general.length > 0 && (
            <FormAlert tone="error">{general.join(" ")}</FormAlert>
          )}
          <DialogField
            name="name"
            label={t("user.apiKey.name._")}
            hint={t("user.apiKey.name.tooltip")}
            errors={errorsOf("name")}
            required
          >
            {(ids) => (
              <Input
                id={ids.controlId}
                value={name}
                maxLength={255}
                autoFocus
                onChange={(event) => setName(event.target.value)}
              />
            )}
          </DialogField>
          <DialogField
            name="validUntil"
            label={t("user.apiKey.validUntil._")}
            hint={t("user.apiKey.validUntil.tooltip", {
              arg0: init.maxValidityDays,
            })}
            errors={errorsOf("validUntil")}
            required
          >
            {(ids) => (
              <DateInput
                id={ids.controlId}
                value={validUntil}
                onChange={setValidUntil}
              />
            )}
          </DialogField>
          <DialogField
            name="scopes"
            label={t("user.apiKey.scopes")}
            errors={errorsOf("scopes")}
            required
          >
            {() => (
              <ApiKeyScopeCheckboxes
                scopes={init.scopes}
                value={scopes}
                onChange={setScopes}
              />
            )}
          </DialogField>
          <DialogField
            name="allowedIps"
            label={t("user.apiKey.allowedIps._")}
            hint={t("user.apiKey.allowedIps.tooltip")}
            errors={errorsOf("allowedIps")}
          >
            {(ids) => (
              <Input
                id={ids.controlId}
                value={allowedIps}
                placeholder="192.168.1.5, 10.0.0.0/8"
                onChange={(event) => setAllowedIps(event.target.value)}
              />
            )}
          </DialogField>
        </div>
        <DialogFooter>
          <Button type="button" variant="outline" onClick={onClose}>
            {t("cancel")}
          </Button>
          <Button
            type="button"
            disabled={create.isPending}
            onClick={() => create.mutate()}
          >
            {create.isPending && <Spinner className="h-4 w-4 border-2" />}
            {t("create")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </GuardedDialog>
  );
}
