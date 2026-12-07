"use client";

import { CancellationNotice } from "./cancellation-notice";
import { InvoiceTemplateNotice } from "./invoice-template-notice";

/**
 * Above the head of the invoice form: what a cancellation means (CancellationNotice), and on a new invoice built
 * from an order the template it took its terms from (InvoiceTemplateNotice). Each renders nothing where it
 * doesn't apply.
 */
export function InvoiceIntro() {
  return (
    <>
      <CancellationNotice />
      <InvoiceTemplateNotice />
    </>
  );
}
