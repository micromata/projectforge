"use client";

import { useCallback } from "react";
import { useEntityEditForm } from "@/components/shared/form/form-context";
import {
  E_INVOICE_ACCOUNT_FIELDS,
  fetchEInvoiceFromAccount,
  PAYMENT_TERMS_ACCOUNT_FIELDS,
} from "@/lib/rs/invoice";

/** Every field the fill may set: the address block, and the payment terms of a new invoice. */
const FILLED_FIELDS = [
  ...E_INVOICE_ACCOUNT_FIELDS,
  ...PAYMENT_TERMS_ACCOUNT_FIELDS,
] as const;

const isEmpty = (value: unknown) => value == null || value === "";

/**
 * Fills the e-invoice fields the form leaves empty from the invoice's account (else its customer's), and the
 * payment terms of a new invoice that has none (`PAYMENT_TERMS_ACCOUNT_FIELDS`) — what
 * picking a customer or an account does, and what the "fill from account" button of the e-invoice section
 * does for an invoice that already names them.
 *
 * Only ever the **empty** fields, and checked twice: the backend fills nothing that was posted, and a field
 * the user typed into while the request was out is left alone as well — overwriting it would quietly undo
 * the entry.
 *
 * @returns How many fields were filled, for the button to say so; 0 where the form names no account.
 */
export function useFillEInvoiceFromAccount(): () => Promise<number> {
  const form = useEntityEditForm();
  return useCallback(async () => {
    const customer = form.getFieldValue("customer") as { id?: number } | null;
    const konto = form.getFieldValue("konto") as { id?: number } | null;
    if (customer?.id == null && konto?.id == null) return 0;
    const input = Object.fromEntries(
      // An emptied box posts null: "" is no date (or number) the backend could read.
      FILLED_FIELDS.map((name) => {
        const value = form.getFieldValue(name);
        return [name, isEmpty(value) ? null : value];
      })
    );
    const filled = await fetchEInvoiceFromAccount({
      ...input,
      // The payment terms are filled only for a new invoice, and from its date.
      id: form.getFieldValue("id") as number | null,
      datum: form.getFieldValue("datum") as string | null,
      customer: customer?.id != null ? { id: customer.id } : null,
      konto: konto?.id != null ? { id: konto.id } : null,
    });
    let count = 0;
    for (const name of FILLED_FIELDS) {
      const value = filled[name];
      if (!isEmpty(value) && isEmpty(form.getFieldValue(name))) {
        form.setFieldValue(name, value);
        count++;
      }
    }
    return count;
  }, [form]);
}
