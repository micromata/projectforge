/**
 * The calls of the outgoing invoice (`OutgoingInvoiceEntityRest`) that are neither a list, a read nor a
 * write of the entity: the two exports, the live sums of an unsaved form, and the three reads the form
 * needs for its own defaults.
 *
 * The exports act on the filter the list is showing rather than on a selection, which is why they take
 * one: the backend runs the same query the list ran and exports its whole result set, not the page in
 * view. `recalculate` is here rather than behind `postEntityAction` because it answers a plain sums
 * object instead of a `ResponseAction`.
 */

import { request } from "./client";
import {
  downloadFile,
  downloadFileKeeping,
  downloadPost,
  type DownloadedFile,
} from "./download";
import {
  recalculateInvoiceSums,
  type InvoicePositionSums,
  type InvoiceSums,
} from "./invoice-sums";
import { downloadListExcel } from "./list-export";
import type { MagicFilter } from "./types";

// Re-exported so the many callers that reach for the sums shapes through this module keep working;
// the definitions themselves are shared with the incoming invoice (see ./invoice-sums).
export type { InvoicePositionSums, InvoiceSums };

/**
 * The filtered invoices as the Excel file Wicket's "Excel export" produces — one row per invoice.
 *
 * The generic list export of this category, so it goes through [downloadListExcel]: every list whose
 * `*PagesRest` implements `exportAsExcel` answers the same way, and this is the invoice's name for it.
 *
 * A 404 means the filter matched nothing; the caller says so rather than reporting an error (see
 * InvoiceListActions).
 */
export function downloadInvoiceExcel(
  filter: MagicFilter,
  signal?: AbortSignal
): Promise<void> {
  return downloadListExcel("outgoingInvoice", filter, signal);
}

/**
 * The same invoices with one row per cost assignment (`KostZuweisungExport`).
 *
 * Answers 404 where no cost ids are configured, exactly as the Wicket menu entry is absent there — so the
 * caller offers this export unconditionally and reports the empty answer, instead of asking the backend
 * beforehand whether the installation uses cost assignments at all.
 */
export function downloadInvoiceCostAssignmentsExcel(
  filter: MagicFilter,
  signal?: AbortSignal
): Promise<void> {
  return downloadPost(
    "/rs/outgoingInvoice/exportCostAssignmentsAsExcel",
    filter,
    signal
  );
}

/**
 * The invoice as a Word document, from the template variant given (an empty string for the unnamed one).
 *
 * By id and not from the form: the document is built from the **stored** invoice, whose account and
 * customer the backend can resolve for the address block and the file name — see
 * `OutgoingInvoiceEntityRest.exportInvoiceWord` for why that differs from Wicket, which exports the unsaved
 * form. So the caller offers it for a saved invoice only.
 *
 * A 404 means either no such invoice or no readable template; the caller reports both as an error, since
 * an export the user asked for produced nothing.
 */
export function downloadInvoiceWord(
  id: number,
  variant: string,
  signal?: AbortSignal
): Promise<void> {
  const query = variant ? `?variant=${encodeURIComponent(variant)}` : "";
  return downloadFile(
    `/rs/outgoingInvoice/exportInvoiceWord/${id}${query}`,
    { method: "GET" },
    signal
  );
}

/**
 * Recalculates every sum of an outgoing invoice from the **unsaved** form state — the shared call fixed
 * to this category (see recalculateInvoiceSums for the why).
 *
 * @param data The form's values, i.e. the same `Rechnung` DTO a save would send.
 */
export function recalculateInvoice(
  data: unknown,
  signal?: AbortSignal
): Promise<InvoiceSums> {
  return recalculateInvoiceSums("outgoingInvoice", data, signal);
}

/** One year of the net-sum chart — see `OutgoingInvoiceEntityRest.NetSumYearSeries`. */
export interface InvoiceNetSumYearSeries {
  /** Years back from the filtered period: 0 is that period itself, 1 the previous year, and so on. */
  offset: number;
  /** The year of this series (or "2024–2025" when the period spans a year boundary). */
  label: string;
  /** The net sum per month, aligned to `InvoiceNetSumChartData.months`. */
  monthly: number[];
}

/**
 * What `OutgoingInvoiceEntityRest.netSumChart` answers — the reference period's months and one net-sum
 * series per year. Both empty when the invoice-date filter is not a bounded range (the chart tab shows a
 * hint then).
 */
export interface InvoiceNetSumChartData {
  /** The months of the reference period as "yyyy-MM", in order — the shared x-axis of every series. */
  months: string[];
  /** One entry per year, newest (offset 0) first. */
  series: InvoiceNetSumYearSeries[];
  /** The fields of the list's filter left out of every year: criteria of an invoice's current state. */
  ignoredFilterFields?: string[];
}

/**
 * The monthly net sums of the filtered invoices, this year and the three before it — the data of the
 * "Grafiken" tab (`POST /rs/outgoingInvoice/netSumChart`).
 *
 * Takes the same `MagicFilter` the list is showing, so the chart counts the invoices the list shows. The
 * four years are that filter's invoice-date range shifted zero to three years back, every other criterion
 * kept — the same shift the previous-year comparison of the statistics line uses (see `netSumChart`).
 */
export function fetchInvoiceNetSumChart(
  filter: MagicFilter,
  signal?: AbortSignal
): Promise<InvoiceNetSumChartData> {
  return request<InvoiceNetSumChartData>(
    "/rs/outgoingInvoice/netSumChart",
    { method: "POST", body: JSON.stringify(filter) },
    signal
  );
}

/** One entry of the `sellerBankAccount` select — the value is the IBAN, which is what the column holds. */
export interface InvoiceBankAccount {
  value: string;
  label: string;
}

/** What `OutgoingInvoiceEntityRest.getFormDefaults` answers (`FormDefaults` there). */
export interface InvoiceFormDefaults {
  /** `fibu.defaultVAT` as a factor (0.19 for 19 %), null where the installation configured none. */
  defaultVat?: number | null;
  bankAccounts: InvoiceBankAccount[];
  /** Whether the seller address is complete enough for an e-invoice export. */
  eInvoiceConfigured: boolean;
  /** Variants of the Word invoice template; a single empty string means one unnamed variant. */
  templateVariants: string[];
}

/**
 * Everything the form needs before the user touches it, in one read: the default VAT rate, the seller's
 * bank accounts, whether an e-invoice can be exported at all, and the template variants.
 *
 * All four are configuration rather than properties of an invoice, which is why none of them arrives with
 * the entity. Practically immutable, so the caller caches them generously
 * (see `use-invoice-form-defaults.ts`).
 */
export function fetchInvoiceFormDefaults(
  signal?: AbortSignal
): Promise<InvoiceFormDefaults> {
  return request<InvoiceFormDefaults>(
    "/rs/outgoingInvoice/formDefaults",
    { method: "GET" },
    signal
  );
}

/**
 * The e-invoice fields of an invoice that its account can fill — the address block and the seller's bank
 * account (`OutgoingInvoiceEntityRest.fillEInvoiceFieldsFromAccount`).
 */
export const E_INVOICE_ACCOUNT_FIELDS = [
  "customerContactPerson",
  "customerContactDepartment",
  "customerCostCenter",
  "customerSupplierNumber",
  "customerAddress",
  "customerZipCode",
  "customerCity",
  "customerCountry",
  "customerVatId",
  "customerLeitwegId",
  "customerEInvoiceEmail",
  "customerContactEmail",
  "sellerBankAccount",
] as const;

export type EInvoiceAccountField = (typeof E_INVOICE_ACCOUNT_FIELDS)[number];

/**
 * The payment terms a **new** invoice takes from its account where it has none
 * (`OutgoingInvoiceEntityRest.fillPaymentTermsFromAccount`): the days, and the dates they lead to from the
 * invoice date. Apart from [E_INVOICE_ACCOUNT_FIELDS], because they are numbers and dates, and because the
 * backend needs the invoice's id and date to decide on them.
 */
export const PAYMENT_TERMS_ACCOUNT_FIELDS = [
  "zahlungsZielInTagen",
  "faelligkeit",
  "discountPercent",
  "discountZahlungsZielInTagen",
  "discountMaturity",
] as const;

export type PaymentTermsAccountField =
  (typeof PAYMENT_TERMS_ACCOUNT_FIELDS)[number];

/** The fields the fill may answer, by type. */
export type EInvoiceFromAccountValues = Partial<
  Record<EInvoiceAccountField, string | null> &
    Record<PaymentTermsAccountField, string | number | null>
>;

/**
 * What the fill is asked with: the two references naming the account, the invoice's id and date (the payment
 * terms are filled only for a new invoice, from its date), and the fields as they stand.
 */
export type EInvoiceFromAccountInput = {
  customer?: { id?: number | null } | null;
  konto?: { id?: number | null } | null;
  id?: number | null;
  datum?: string | null;
} & EInvoiceFromAccountValues;

/**
 * The given e-invoice fields with the empty ones filled from the account — the invoice's own, else its
 * customer's (`OutgoingInvoiceEntityRest.getEInvoiceFromAccount`); for a new invoice the payment terms too.
 *
 * Asked of the backend rather than read off the account here: the bank account is named by its configured
 * name on an account and by its IBAN on an invoice, and the clone fills the same fields by the same rule —
 * one rule, kept in one place.
 */
export function fetchEInvoiceFromAccount(
  input: EInvoiceFromAccountInput,
  signal?: AbortSignal
): Promise<EInvoiceFromAccountValues> {
  return request(
    "/rs/outgoingInvoice/eInvoiceFromAccount",
    { method: "POST", body: JSON.stringify(input) },
    signal
  );
}

/** What `OutgoingInvoiceEntityRest.validateEInvoice` answers (`EInvoiceValidation` there). */
export interface EInvoiceValidation {
  /**
   * Whether `projectforge.einvoice.seller.*` is configured. Nothing the user editing this invoice can fix,
   * but it needs no separate treatment either: an unconfigured seller is the first entry of `errors` below
   * (`fibu.rechnung.eInvoice.error.sellerNotConfigured`), and the checklist names it like any other problem.
   */
  configured: boolean;
  /**
   * What is missing on the invoice, empty where an e-invoice can be built.
   *
   * Sentences, not keys, and already in the user's language: `EInvoiceExportService.validate` translates them
   * because every caller — Wicket's error line as well as this endpoint — puts them in front of a user
   * unchanged.
   */
  errors: string[];
}

/**
 * Query key of the validation below — beside the fetch, like the other query keys of this app
 * (`attachmentsQueryKey`, `historyQueryKey`), so a second reader of the same answer finds it here.
 *
 * Under `["outgoingInvoice", …]` on purpose: every write of the invoice invalidates that prefix
 * (`listQueryKey`), which is what a save from anywhere else on the page has to reach.
 */
export function eInvoiceQueryKey(id: number | null) {
  return ["outgoingInvoice", "eInvoice", id] as const;
}

/**
 * What stands between this invoice and an e-invoice of it — read before the exports are offered.
 *
 * Both exports refuse an invoice that isn't ready, and a refused download says nothing about which field to
 * correct. Of the stored invoice, like the exports themselves: the ZUGFeRD path reads the PDF and the
 * attachments from the file store by id, so there is no unsaved state it could be asked about.
 */
export function fetchEInvoiceValidation(
  id: number,
  signal?: AbortSignal
): Promise<EInvoiceValidation> {
  return request<EInvoiceValidation>(
    `/rs/outgoingInvoice/eInvoice/${id}/validate`,
    { method: "GET" },
    signal
  );
}

/** The invoice as XRechnung, i.e. the XML alone. */
export function downloadXRechnung(
  id: number,
  signal?: AbortSignal
): Promise<DownloadedFile> {
  return downloadFileKeeping(
    `/rs/outgoingInvoice/eInvoice/${id}/xrechnung`,
    { method: "GET" },
    signal
  );
}

/**
 * The invoice as a ZUGFeRD PDF, i.e. a PDF carrying the same XML.
 *
 * The document it is embedded into is the uploaded invoice PDF, or the Word template converted where none
 * was uploaded (see InvoicePdfField) — of the variant given, as for downloadInvoiceWord (an empty string for
 * the unnamed one). With an uploaded PDF the variant has no effect.
 */
export function downloadZugferd(
  id: number,
  variant: string,
  signal?: AbortSignal
): Promise<DownloadedFile> {
  const query = variant ? `?variant=${encodeURIComponent(variant)}` : "";
  return downloadFileKeeping(
    `/rs/outgoingInvoice/eInvoice/${id}/zugferd${query}`,
    { method: "GET" },
    signal
  );
}

/** A cost unit as `Kost2` travels — `displayName` is what `KostFormatter` composes. */
export interface Kost2Option {
  id?: number | null;
  displayName?: string | null;
}

/**
 * The active cost units of a project, for the Kost2 preselection of a new cost assignment.
 *
 * Asked of the backend rather than derived here: which cost units belong to a project follows from its
 * number range, area and number, and the invoice carries its project without any of the three.
 */
export function fetchActiveKost2(
  projektId: number,
  signal?: AbortSignal
): Promise<Kost2Option[]> {
  return request<Kost2Option[]>(
    `/rs/outgoingInvoice/activeKost2?projektId=${projektId}`,
    { method: "GET" },
    signal
  );
}

/**
 * Whether a cost unit belongs to the project — or, for an invoice naming none, to the customer — of the
 * invoice. False is what the form warns about, as Wicket outlines the field
 * (`RechnungEditForm.onRenderCostRow`).
 */
export function fetchKost2Check(
  kost2Id: number,
  projektId: number | null | undefined,
  kundeId: number | null | undefined,
  signal?: AbortSignal
): Promise<{ matchesInvoice: boolean }> {
  const params = new URLSearchParams({ kost2Id: String(kost2Id) });
  if (projektId != null) params.set("projektId", String(projektId));
  if (kundeId != null) params.set("kundeId", String(kundeId));
  return request<{ matchesInvoice: boolean }>(
    `/rs/outgoingInvoice/kost2Check?${params.toString()}`,
    { method: "GET" },
    signal
  );
}

/**
 * Whether the invoice number `template` may serve as template of a new invoice built from order `orderId`
 * (`outgoingInvoice/templateCheck`), with the reason if not — asked before the number goes into the url,
 * where `newEntry` would refuse it with 406 instead of the form.
 */
export function fetchTemplateCheck(
  orderId: string,
  template: string
): Promise<{ valid: boolean; message?: string | null }> {
  const params = new URLSearchParams({ order: orderId, template });
  return request<{ valid: boolean; message?: string | null }>(
    `/rs/outgoingInvoice/templateCheck?${params.toString()}`,
    { method: "GET" }
  );
}
