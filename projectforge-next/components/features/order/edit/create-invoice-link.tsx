"use client";

import { useTranslations } from "next-intl";
import { HugeiconsIcon } from "@hugeicons/react";
import { Invoice01Icon } from "@hugeicons/core-free-icons";
import { GuardedLink } from "@/components/shared/guarded-link";
import { HintTooltip } from "@/components/shared/hint-tooltip";
import { cn } from "@/lib/utils";
import { createInvoiceHref } from "../create-invoice-href";

/**
 * "Create invoice": a new, unsaved invoice of one order position (`/invoice/new?order=…&orderPosition=…`), or of all
 * open positions of the order without [positionId] (the header of the order, see order.page.tsx). Built by the
 * backend, see OutgoingInvoiceEntityRest.newBaseDTO. The caller decides whether it is offered at all (a stored, open
 * position and the invoice insert access, see PositionsSection).
 */
export function CreateInvoiceLink({
  orderId,
  positionId,
  className,
}: {
  orderId: number;
  positionId?: number;
  className?: string;
}) {
  const t = useTranslations();
  return (
    <HintTooltip
      text={
        positionId != null
          ? t("fibu.auftrag.createInvoice.tooltip")
          : t("fibu.auftrag.createInvoice.orderTooltip")
      }
    >
      <GuardedLink
        href={createInvoiceHref(orderId, positionId)}
        className={cn(
          "inline-flex w-fit items-center gap-1 text-sm text-primary underline-offset-2 hover:underline",
          className
        )}
      >
        <HugeiconsIcon icon={Invoice01Icon} size={14} aria-hidden />
        {t("fibu.auftrag.createInvoice._")}
      </GuardedLink>
    </HintTooltip>
  );
}
