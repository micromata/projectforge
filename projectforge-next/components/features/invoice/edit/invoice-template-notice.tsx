"use client";

import { useState } from "react";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useTranslations } from "next-intl";
import { HugeiconsIcon } from "@hugeicons/react";
import { InformationCircleIcon } from "@hugeicons/core-free-icons";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { MessageDialog } from "@/components/shared/message-dialog";
import { useEntityData } from "@/components/shared/form/form-context";
import { useFormatContext } from "@/hooks/use-format";
import {
  confirmLeaveUnsavedChanges,
  hasUnsavedChanges,
} from "@/hooks/use-unsaved-changes-warning";
import { formatDate } from "@/lib/format";
import { fetchTemplateCheck } from "@/lib/rs/invoice";
import { cn } from "@/lib/utils";
import type { InvoiceDetail } from "../types";

/** The parameters of an invoice built from an order, see OutgoingInvoiceEntityRest.newBaseDTO. */
const ORDER_PARAM = "order";
const TEMPLATE_PARAM = "template";
const TEMPLATE_NONE = "none";

/**
 * On a new invoice built from an order (`/invoice/new?order=…`): which invoice the payment terms, the account and
 * the cost assignments were taken from (the newest one of the project the backend proposes, or the one named by
 * `?template=<number>`), with a box for the number of another one and a way to do without.
 *
 * Choosing one replaces the parameter in the url, so the backend builds the preset anew (and a reload keeps
 * the choice); what was typed in the form so far is replaced by the new preset, after asking. A number is
 * checked first (`outgoingInvoice/templateCheck`): an unusable one is told in a dialog and the form stays, where
 * the url would get the 406 of `newEntry` and the message instead of the form.
 */
export function InvoiceTemplateNotice({ className }: { className?: string }) {
  const t = useTranslations();
  const format = useFormatContext();
  const data = useEntityData<InvoiceDetail>();
  const search = useSearchParams();
  const pathname = usePathname();
  const router = useRouter();
  const [number, setNumber] = useState("");
  const [checking, setChecking] = useState(false);
  const [refusal, setRefusal] = useState<string | null>(null);

  if (data?.id != null || !search.has(ORDER_PARAM)) return null;
  const template = data?.presetTemplate;
  const without = search.get(TEMPLATE_PARAM) === TEMPLATE_NONE;

  const choose = async (value: string) => {
    if (value !== TEMPLATE_NONE) {
      setChecking(true);
      try {
        const check = await fetchTemplateCheck(
          search.get(ORDER_PARAM) ?? "",
          value
        );
        if (!check.valid) {
          setRefusal(check.message ?? t("fibu.rechnung.template.invalid"));
          return;
        }
      } finally {
        setChecking(false);
      }
    }
    // The new preset replaces the form: ask first if something was typed, as every way out of the form does.
    if (hasUnsavedChanges() && !(await confirmLeaveUnsavedChanges())) return;
    const params = new URLSearchParams(search);
    params.set(TEMPLATE_PARAM, value);
    router.replace(`${pathname}?${params}`, { scroll: false });
  };
  const trimmed = number.trim();
  const valid = /^\d+$/.test(trimmed) && !checking;

  return (
    <Alert
      className={cn(
        "border-status-info-border bg-status-info-bg px-3 py-2 text-status-info",
        className
      )}
    >
      <HugeiconsIcon icon={InformationCircleIcon} size={16} aria-hidden />
      <AlertDescription className="grid gap-2 text-sm text-foreground">
        <span>
          {template
            ? t("fibu.rechnung.template.info", {
                arg0: template.belegNummer ?? String(template.nummer ?? ""),
                arg1: template.datum ? formatDate(template.datum, format) : "",
              })
            : without
              ? t("fibu.rechnung.template.none")
              : t("fibu.rechnung.template.noneFound")}
        </span>
        {/* No <form>: this is rendered inside the invoice's form, whose submit Return would trigger. */}
        <div className="flex flex-wrap items-center gap-2">
          <Input
            value={number}
            onChange={(event) => setNumber(event.target.value)}
            onKeyDown={(event) => {
              if (event.key !== "Enter") return;
              event.preventDefault();
              event.stopPropagation();
              if (valid) void choose(trimmed);
            }}
            inputMode="numeric"
            aria-label={t("fibu.rechnung.template.number")}
            placeholder={t("fibu.rechnung.template.number")}
            className="h-8 w-full bg-background sm:w-72"
          />
          <Button
            type="button"
            size="sm"
            variant="outline"
            disabled={!valid}
            onClick={() => void choose(trimmed)}
          >
            {t("fibu.rechnung.template.apply")}
          </Button>
          {template && (
            <Button
              type="button"
              size="sm"
              variant="outline"
              onClick={() => void choose(TEMPLATE_NONE)}
            >
              {t("fibu.rechnung.template.none")}
            </Button>
          )}
        </div>
      </AlertDescription>
      <MessageDialog
        message={refusal}
        title={t("fibu.rechnung.template.invalid")}
        onClose={() => setRefusal(null)}
      />
    </Alert>
  );
}
