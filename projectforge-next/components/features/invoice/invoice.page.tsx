import { editorsColumn } from "@/components/shared/editors/editors-column";
import { attachmentsColumn } from "@/components/shared/attachments/attachments-column";
import { TERM_KIND_IDS } from "@/lib/date-period";
import { INACTIVE_ROW_CLASS } from "@/lib/dynamic/grid/row-class";
import { RECHNUNG_METADATA } from "@/lib/metadata/rechnung.generated";
import { definePage } from "@/lib/page-def/define-page";
import { FreeTextNameCell } from "@/components/shared/free-text-name-cell";
import { CostAssignmentCell } from "@/components/shared/invoice/cost-assignment-cell";
import { EInvoiceSectionHeaderActions } from "./edit/e-invoice-fill-from-account-button";
import { AccountField } from "./edit/account-field";
import { AttachmentSection } from "./edit/attachment-section";
import { CustomerProjectFields } from "./edit/customer-project-fields";
import { EInvoiceSection } from "./edit/e-invoice-section";
import { InvoiceEditBanner } from "./edit/invoice-edit-banner";
import { InvoiceExportMenu } from "./edit/invoice-export-menu";
import { InvoiceNumberField } from "./edit/invoice-number-field";
import { OriginalInvoiceField } from "./edit/original-invoice-field";
import { eInvoiceAddressFields } from "@/components/shared/invoice/e-invoice-address-fields";
import { InvoiceIntro } from "./edit/invoice-intro";
import { PaymentTermsFields } from "@/components/shared/invoice/payment-terms-fields";
import { PositionsSection } from "./edit/positions-section";
import { SellerBankAccountField } from "./edit/seller-bank-account-field";
import { InvoiceListActions } from "./invoice-list-actions";
import {
  invoiceSchema,
  INVOICE_ARRAY_FIELDS,
  INVOICE_FIELDS,
  type InvoiceValues,
} from "./invoice-schema";
import { OrdersCell, orderNumbers } from "./orders-cell";
import { InvoiceStatisticsLine } from "@/components/shared/invoice/invoice-statistics-line";
import type { InvoiceStatistics } from "@/components/shared/invoice/invoice-statistics";
import { emptyInvoiceValues, toFormValues } from "./invoice-values";
import type { InvoiceDetail, InvoiceListRow } from "./types";

/** REST category of an outgoing invoice — `OutgoingInvoiceEntityRest` is mapped to "outgoingInvoice". */
export const INVOICE_ENTITY = "outgoingInvoice";
/** React Query key of the list, so the mass update refreshes it. */
export const INVOICE_LIST_QUERY_KEY = ["outgoingInvoice"] as const;
/** Route of the list; the mass update hangs below it. */
export const INVOICE_ROUTE = "/invoice";

/**
 * The invoice, list and form (see lib/page-def/types.ts).
 *
 * `PageRoutes.PAGES["outgoingInvoice"]` names `invoice/:id` and `invoice/new`, so a row click, the add
 * button and every server side redirect after a save stay in this app.
 *
 * Every document function Wicket has is here as well: the Word export beside the heading (InvoiceExportMenu
 * on `headerTrailing`), and the whole e-invoice as a part of the form rather than a dialog — what Wicket
 * collects in its `EInvoiceModalDialog` (the address block, the bank account, the invoice PDF, the checklist
 * and the two exports) is the `customer` section here, fields plus footer (see EInvoiceSection). It sits at
 * the end of the form, right above the attachments its ZUGFeRD export embeds.
 *
 * The columns are the 18 of the deleted `RechnungPagesRest.createListLayout`, with the two ends of the
 * period of performance as the one column they read as (`created` and `lastUpdate` come on top of them
 * hidden, as they do for every list; see lib/page-def/audit-columns.ts). Six are computed: the
 * customer, the project and the account are entities of their own and have no `UIDataType`, while the
 * two sums and the cost unit lists are transient — computed by `RechnungInfo` and filled by
 * `Rechnung.copyFrom4ListRow`.
 *
 * Two columns are not among them. The cost assignment difference replaces Wicket's
 * `showKostZuweisungStatus` checkbox: that switch appended the amount to the first cell of every row it
 * didn't add up for; here it is a column that can be sorted and switched off, and the question itself
 * ("show only those") is a filter of the backend (`OutgoingInvoiceEntityRest.COST_ASSIGNMENT_FILTER`).
 * The orders the invoice bills are Wicket's own column (`fibu.auftrag.auftraege`) which the React list
 * never had — links into the order, one tab per order (see OrdersCell).
 */
export const INVOICE_PAGE = definePage<
  InvoiceListRow,
  InvoiceValues,
  InvoiceDetail,
  typeof RECHNUNG_METADATA
>({
  entity: INVOICE_ENTITY,
  metadata: RECHNUNG_METADATA,
  route: INVOICE_ROUTE,
  queryKey: INVOICE_LIST_QUERY_KEY,
  // Served one page at a time: its CustomResultFilters run inside the query and its statistics come from the
  // aggregate hook, so nothing narrows after the pipeline (see OutgoingInvoiceEntityRest, PageDef.serverPaging).
  serverPaging: true,
  // Finance > Invoices (MenuItemDefId.OUTGOING_INVOICE_LIST). `._` is the bare key of a namespace that
  // also has children (`menu.fibu.kost`) — see labelKeyFor.
  categoryKey: "menu.fibu._",
  titleKey: "fibu.rechnung.title.list",
  columns: [
    // The four columns that say which invoice this is stay in view while the sums, the dates and the
    // cost units are scrolled sideways.
    {
      name: "nummer",
      size: 120,
      pinned: "left",
      // Shown as the document is known: a cancellation has none of its own and reads as the cancelled
      // invoice's plus "-S" (`RechnungDO.belegNummer`). Sorted the same way, right behind its original
      // (`OutgoingInvoiceEntityRest.numberSortKey`).
      cell: ({ row }) => (
        <span className="font-semibold">
          {row.original.belegNummer ?? row.original.nummer}
        </span>
      ),
    },
    {
      // The sort id is the entity's property path (`kunde`), while the row carries the DTO's name — the
      // two differ here (see Rechnung.copyFrom4ListRow). The cell falls back to `kundeText`, the free
      // text of an invoice naming no customer of the list, which the backend already resolved into this
      // one string (`KundeFormatter`).
      id: "kunde.displayName",
      labelKey: "fibu.kunde._",
      accessor: (row) => row.customer?.displayName ?? "",
      // A free text customer is marked as such, the way the edit form marks it (EntityOrTextField).
      cell: (ctx) => (
        <FreeTextNameCell
          name={ctx.row.original.customer?.displayName}
          freeText={!!ctx.row.original.kundeText}
          highlight={ctx.table.options.meta?.highlight}
        />
      ),
      referenceKey: "customer",
      size: 200,
      pinned: "left",
    },
    {
      id: "projekt.displayName",
      labelKey: "fibu.projekt._",
      accessor: (row) => row.project?.displayName ?? "",
      referenceKey: "project",
      size: 180,
      pinned: "left",
    },
    // What the invoice is about — the one column a reader searches by when the number is unknown.
    {
      name: "betreff",
      size: 260,
      minSize: 180,
      className: "font-semibold text-primary",
      pinned: "left",
    },
    { name: "datum", size: 110 },
    { name: "faelligkeit", size: 110 },
    { name: "bezahlDatum", size: 110 },
    {
      // The status the backend translated, which is what the legacy list shows and sorts by — a column
      // over the constant would sort by "GEPLANT" and "GESTELLT" rather than by their words. Labelled
      // as the status, because that is what it shows — "as string" is the property's business.
      id: "statusAsString",
      labelKey: "fibu.rechnung.status",
      accessor: (row) => row.statusAsString ?? "",
      size: 100,
    },
    { name: "typ", size: 130 },
    {
      id: "netSum",
      labelKey: "fibu.common.netto",
      accessor: (row) => row.netSum ?? null,
      dataType: "AMOUNT",
      size: 120,
    },
    {
      // The gross sum minus a discount that was taken — what the invoice actually came to.
      id: "grossSumWithDiscount",
      labelKey: "fibu.rechnung.bruttoBetrag",
      accessor: (row) => row.grossSumWithDiscount ?? null,
      dataType: "AMOUNT",
      size: 120,
    },
    // What Wicket's "Kostzuweisungsstatus" switch marked the rows with, as a column: the part of the net
    // sum no cost unit was assigned to yet. Off at first — it is read by whoever books the costs and is
    // noise to everyone else — and empty for an installation without cost accounting, which sends none
    // (see `Rechnung.copyFrom4ListRow`).
    {
      id: "kostZuweisungenFehlbetrag",
      labelKey: "fibu.rechnung.kostZuweisungFehlbetrag",
      accessor: (row) => row.kostZuweisungenFehlbetrag ?? null,
      dataType: "AMOUNT",
      size: 150,
      hiddenByDefault: true,
      // Its own cell, because the default amount renderer paints every sum alike and this one has to say
      // that it isn't zero — the red the form's line and the position rows use for the same number.
      cell: ({ getValue }) => (
        <CostAssignmentCell value={getValue() as number | null} />
      ),
    },
    // The orders the invoice bills, each a link into that order's own tab — where Wicket's list has them
    // too, right behind the sums. Neither sortable nor filterable: the value is collected from the
    // positions of the invoice and no property of the entity backs it (see OrdersCell).
    {
      id: "orders",
      labelKey: "fibu.auftrag.auftraege",
      accessor: (row) => orderNumbers(row.orders),
      size: 110,
      sortable: false,
      filterKind: null,
      cell: ({ row }) => <OrdersCell orders={row.original.orders} />,
      tooltip: (row) => orderNumbers(row.orders) || undefined,
    },
    attachmentsColumn<InvoiceListRow>(),
    {
      // The account of the invoice itself ("11400 - Debitoren"), not the one inherited from the project.
      id: "konto",
      labelKey: "fibu.konto",
      accessor: (row) => row.konto?.displayName ?? "",
      size: 160,
    },
    // Both ends in one column, as the invoice states them and the filter matches them (see PeriodColumn).
    {
      periodLabelKey: "fibu.periodOfPerformance._",
      begin: "periodOfPerformanceBegin",
      end: "periodOfPerformanceEnd",
      size: 190,
    },
    { name: "bemerkung", size: 200 },
    // The cost units the invoice is assigned to, as their numbers; the tooltip names them and says how
    // much went to each (`RechnungInfo.detailsAsString`, the `tooltipField` of the legacy grid).
    {
      id: "kost1List",
      labelKey: "fibu.kost1",
      accessor: (row) => row.kost1List ?? "",
      size: 150,
      kind: "cost",
      tooltip: (row) => row.kost1Info,
    },
    {
      id: "kost2List",
      labelKey: "fibu.kost2",
      accessor: (row) => row.kost2List ?? "",
      size: 150,
      kind: "cost",
      tooltip: (row) => row.kost2Info,
    },
    editorsColumn<InvoiceListRow>(),
  ],
  // Mirrors the legacy grid's `withGetRowClass` (first match wins): a cancelled invoice reads greyed and
  // struck through — done and off the books, never overdue or open — overdue and unpaid reads red, anything
  // else not yet paid blue.
  // Cancelled takes the inactive strike (thin, grey) with its own legend entry, so it isn't taken for a
  // deleted invoice.
  inactiveLabelKey: "fibu.rechnung.status.storniert",
  legend: [
    { className: "row-red", labelKey: "fibu.rechnung.filter.ueberfaellig" },
    { className: "row-blue", labelKey: "fibu.rechnung.offen" },
  ],
  rowClassName: (row) => {
    if (row.status === "STORNIERT") return INACTIVE_ROW_CLASS;
    if (row.ueberfaellig) return "row-red";
    if (row.status !== "BEZAHLT") return "row-blue";
    return undefined;
  },
  // The sums over the whole result set, above the table as the legacy list shows them, with the
  // "Vorjahresvergleich" toggle over them. The cast is where the untyped `ResultSet.statistics` becomes
  // what `OutgoingInvoiceEntityRest` sends — see PageDef.statistics for why this is the place for it.
  statistics: ({
    statistics,
    isFetching,
    filter,
    previousYearComparison,
    setPreviousYearComparison,
  }) => (
    <InvoiceStatisticsLine
      statistics={statistics as InvoiceStatistics | undefined}
      isFetching={isFetching}
      filter={filter}
      entity={INVOICE_ENTITY}
      previousYearComparison={previousYearComparison}
      setPreviousYearComparison={setPreviousYearComparison}
    />
  ),
  listActions: InvoiceListActions,
  // Served under `invoiceSelected`, not `outgoingInvoiceSelected` — see MassUpdateDef.endpoint.
  massUpdate: {
    endpoint: "invoiceSelected",
    route: `${INVOICE_ROUTE}/mass-update`,
    // The picked invoices summed up, by the same line the list shows above its table — the backend
    // answers `meta.statisticsData` in the shape this component takes. Cast here as for `statistics`
    // above: which shape it is, is this page's knowledge and no shell's.
    statisticsLine: ({ statistics }) => (
      <InvoiceStatisticsLine
        statistics={statistics as InvoiceStatistics | undefined}
      />
    ),
  },
  edit: {
    schema: invoiceSchema,
    fieldNames: INVOICE_FIELDS,
    arrayFieldNames: INVOICE_ARRAY_FIELDS,
    defaultValues: emptyInvoiceValues,
    toFormValues,
    // What the invoice is about, which is how it is referred to in a conversation; the number is in the
    // banner, where it stays in view.
    title: (invoice) => invoice.betreff ?? "",
    newTitleKey: "fibu.rechnung.title.add",
    savedMessageKey: "message.successfullChanged",
    // What a new invoice is written by saying — and never the number, which is the first field of the
    // form but is the backend's to assign (see the `nummer` declaration below).
    autoFocus: "betreff",
    // The recurring monthly invoice: the next one is the last one with a new date, so it is written by
    // cloning it (see OutgoingInvoiceEntityRest.prepareClone for what a clone keeps and what it drops).
    clone: true,
    // "Create invoice" of an order (whole order or one position, see order.page.tsx): the backend builds the
    // invoice from it (`OutgoingInvoiceEntityRest.newBaseDTO`), `template` names the invoice its payment terms,
    // account and cost assignments come from (or `none`), see InvoiceTemplateNotice.
    newEntryParams: ["order", "orderPosition", "template"],
    // The one write the invoice offers besides the save: the first half of the e-invoice section's two
    // buttons, which saves and then *stays* on the page, unlike the save — the export that follows it is
    // built from what it wrote (see lib/rs/submit-meta.ts, EInvoiceActions).
    actions: ["saveAndCheckEInvoice"],
    // "Create cancellation": a new invoice of type CANCELLATION, prefilled from this one with its amounts
    // negated and a reference to it (`OutgoingInvoiceEntityRest.createCancellation`), opened as a new
    // entry like a clone. Only for an invoice that may still be cancelled — `cancellable` is the backend's
    // (a stored, numbered invoice without a cancellation yet).
    convert: {
      action: "createCancellation",
      targetEntity: "outgoingInvoice",
      targetRoute: "/invoice",
      labelKey: "fibu.rechnung.cancellation.create",
      // Pressing it only prepares the cancellation; the invoice is cancelled when that is saved.
      tooltipKey: "fibu.rechnung.cancellation.hint.create",
      visible: (invoice?: InvoiceDetail) => invoice?.cancellable === true,
    },
    // The Word export, beside the heading: it acts on the stored invoice, and `headerTrailing` is the one
    // slot of an edit page that is handed exactly that (see InvoiceExportMenu).
    headerTrailing: (invoice) => <InvoiceExportMenu invoiceId={invoice?.id} />,
    sections: [
      {
        id: "head",
        titleKey: "fibu.rechnung",
        highlighted: true,
        // The invoice itself in the two columns on the left: number, status, type, period, subject and
        // attachment.
        fields: [
          // Number and date in one cell: neither needs a column of its own, and the two together are
          // what identifies the invoice on paper. Packed, so the date sits right beside the number
          // instead of at the far end of the cell the number field would otherwise stretch across.
          {
            packed: true,
            group: [
              // Editable except on a cancellation, whose number is the synthetic "<original>-S"
              // (see InvoiceNumberField).
              { custom: InvoiceNumberField },
              { name: "datum" },
            ],
          },
          { name: "status", emphasized: true },
          { name: "typ" },
          {
            // Beside the type. One label, two dates — the way the invoice states it. The positions may
            // each have one of their own; this is the default they inherit
            // (`PeriodOfPerformanceType.SEEABOVE`). As on the order, a term picks the end off the begin
            // and pages the whole period on.
            periodLabelKey: "fibu.periodOfPerformance._",
            begin: "periodOfPerformanceBegin",
            end: "periodOfPerformanceEnd",
            periodKinds: TERM_KIND_IDS,
            paging: true,
            longLabel: true,
          },
          // Only on a cancellation: the invoice it cancels (see OriginalInvoiceField).
          { custom: OriginalInvoiceField },
          // Highlighted like the list's subject column, so both set the same focus.
          { name: "betreff", span: 2, emphasized: true },
          // A free text of the invoice head, `TextArea` in Wicket, about what the customer needs to see.
          { name: "attachment", rows: 2, span: 2 },
        ],
        // Who the invoice is for as one block on the right, which stays together however narrow the
        // page gets (see SectionDef.aside): project, customer, the customer's account and reference.
        aside: [
          { custom: CustomerProjectFields },
          { custom: AccountField },
          // The hint says it is sent as BT-10 where there is no Leitweg-ID.
          {
            name: "customerref1",
            rows: 2,
            hintKey: "fibu.customerref1.tooltip",
          },
          // The order number the customer wants on the invoice (BT-13), apart from the reference above.
          { name: "customerOrderNumber" },
        ],
      },
      {
        // Second, right below the head: what is worth knowing about the invoice is read before its
        // terms and positions. The two texts side by side, as one group across the grid — two equal
        // halves, which the three columns cannot give.
        id: "notes",
        titleKey: "comment",
        fields: [
          {
            group: [
              { name: "bemerkung", rows: 3 },
              { name: "besonderheiten", rows: 3 },
            ],
            span: 3,
          },
        ],
      },
      {
        id: "payment",
        titleKey: "fibu.rechnung.paymentTerms",
        render: ({ id }) => (
          <PaymentTermsFields
            id={id}
            metadata={RECHNUNG_METADATA}
            sumsEntity="outgoingInvoice"
          />
        ),
      },
      {
        id: "positions",
        titleKey: "fibu.rechnung.positions",
        render: ({ id }) => <PositionsSection id={id} />,
      },
      {
        // Last but one, directly above the attachments: it is the end of the invoice, and its ZUGFeRD
        // export is what embeds them — so the two sections read in the order they depend on each other.
        id: "customer",
        // The address of the recipient as the e-invoice needs it — Wicket's `fibu.konto.eInvoice`
        // fieldset, whose fields are named after the account's they are prefilled from.
        titleKey: "fibu.konto.eInvoice",
        // The layout an account's address block has as well (see eInvoiceAddressFields): the postal
        // address on the left, what routes the e-invoice on the right. The bank account is the select
        // over the configured accounts, as Wicket has it — custom because the options are application
        // configuration, which no field metadata can carry.
        ...eInvoiceAddressFields<typeof RECHNUNG_METADATA>({
          names: {
            contactPerson: "customerContactPerson",
            contactDepartment: "customerContactDepartment",
            costCenter: "customerCostCenter",
            supplierNumber: "customerSupplierNumber",
            street: "customerAddress",
            zipCode: "customerZipCode",
            city: "customerCity",
            country: "customerCountry",
            vatId: "customerVatId",
            leitwegId: "customerLeitwegId",
            eInvoiceEmail: "customerEInvoiceEmail",
            contactEmail: "customerContactEmail",
          },
          sellerBankAccount: SellerBankAccountField,
          sellerContactEmail: "sellerContactEmail",
          streetRows: 3,
        }),
        // Below those very fields: the invoice PDF, what is still missing for an e-invoice, and the three
        // buttons — the fields above are what the checklist is about (see EInvoiceSection).
        footer: EInvoiceSection,
        // Beside the heading, at the right end: the counterpart of the exports below — an exported file is
        // read back here to see what arrived (see EInvoiceCheckerButton) — and before it the fill of the
        // empty fields from the account, for an invoice that names its customer already.
        headerActions: EInvoiceSectionHeaderActions,
      },
      {
        id: "attachments",
        // The title OutgoingInvoiceEntityRest gives the attachment fieldset, reused rather than written
        // again.
        titleKey: "attachment.list",
        render: ({ id }) => <AttachmentSection invoiceId={id} />,
      },
    ],
    editBanner: InvoiceEditBanner,
    // Only on either end of a cancellation, above the head rather than one of its fields: how it works,
    // while it is new that it is not in effect until saved, and on the cancelled invoice where its status
    // comes from (see CancellationNotice). On a new invoice built from an order, the template it took its
    // payment terms, account and cost assignments from (see InvoiceTemplateNotice).
    editIntro: InvoiceIntro,
  },
});
