import { editorsColumn } from "@/components/shared/editors/editors-column";
import { attachmentsColumn } from "@/components/shared/attachments/attachments-column";
import { TERM_KIND_IDS } from "@/lib/date-period";
import { INACTIVE_ROW_CLASS } from "@/lib/dynamic/grid/row-class";
import { AUFTRAG_METADATA } from "@/lib/metadata/auftrag.generated";
import { definePage } from "@/lib/page-def/define-page";
import { FreeTextNameCell } from "@/components/shared/free-text-name-cell";
import { JiraLinkedText } from "@/components/shared/jira/jira-linked-text";
import { makeJiraFieldLinks } from "@/components/shared/jira/jira-field-links";
import { makeAdditionalContactsField } from "@/components/shared/form/additional-contacts-field";
import { AttachmentSection } from "./edit/attachment-section";
import { OrderDashboardPanel } from "./dashboard/order-dashboard-panel";
import { OrderForecastPanel } from "./forecast/order-forecast-panel";
import { CustomerContactFromAccountButton } from "./edit/customer-contact-from-account-button";
import { CustomerProjectFields } from "./edit/customer-project-fields";
import { OrderEditBanner } from "./edit/order-edit-banner";
import { PaymentScheduleSection } from "./edit/payment-schedule-section";
import { PositionsSection } from "./edit/positions-section";
import { SendNotificationOption } from "./edit/send-notification-option";
import {
  orderSchema,
  ORDER_FIELDS,
  ORDER_ARRAY_FIELDS,
  type OrderValues,
} from "./order-schema";
import { NextInvoiceCell } from "./next-invoice-cell";
import { OrderGearMenuActions } from "./order-gear-menu-actions";
import { OrderListActions } from "./order-list-actions";
import { OrderStatisticsLine } from "./order-statistics-line";
import { OrderListSnapshotBanner } from "./snapshot/order-snapshot-banner";
import { orderSnapshotUrl } from "@/lib/rs/order";
import type { OrderStatistics } from "./order-statistics";
import { emptyOrderValues, toFormValues } from "./order-values";
import type { OrderDetail, OrderListRow } from "./types";
import { createInvoiceHref } from "./create-invoice-href";

/** REST category of an order — `OrderEntityRest` is mapped to "order", not to "auftrag". */

export const ORDER_ENTITY = "order";
/** React Query key of the list, so a write from the edit page refreshes it. */
export const ORDER_LIST_QUERY_KEY = ["order"] as const;

/** The order's further contacts, said what being one means: access to the order and its change mail. */
const OrderAdditionalContactsField = makeAdditionalContactsField(
  "fibu.auftrag.contacts.info"
);

/** Id of the Stichtag filter, `OrderEntityRest.SNAPSHOT_DATE_FILTER`. */
const SNAPSHOT_DATE_FILTER = "snapshotDate";

/** Id of the forecast tab — what the URL carries as `?tab=forecast`. */
export const FORECAST_TAB_ID = "forecast";

/** Id of the statistics tab — what the URL carries as `?tab=statistics`. */
export const STATISTICS_TAB_ID = "statistics";

// JIRA issue links below the free-text fields. The reference and the two note fields are the ones that
// carry issue keys; the title stays plain, a two-column field at the top of the head grid whose links
// row would shift the fields beside it (see makeJiraFieldLinks).
const ReferenzJiraLinks = makeJiraFieldLinks("referenz");
const StatusBeschreibungJiraLinks = makeJiraFieldLinks("statusBeschreibung");
const BemerkungJiraLinks = makeJiraFieldLinks("bemerkung");

/**
 * The whole order page — list and edit — as data (see lib/page-def/types.ts).
 *
 * This is the page the backend-driven UILayout renderer cannot express, and the reason the declaration
 * has an escape hatch at every level: two nested collections of unbounded length ([PositionsSection],
 * [PaymentScheduleSection]), sums the server computes from what is currently in the form
 * ([OrderSumsLine]), and a pair of fields that fill each other in ([CustomerProjectFields]). Everything
 * around them is ordinary — the fields, their labels, their rules and the history tab come from
 * `AuftragDO` through the generated metadata, exactly as for a book or a cost unit.
 *
 * The columns are the 19 of `OrderEntityRest.createListLayout` plus `lastUpdate` — in an order of their
 * own, and with the two ends of the period of performance as the one column they read as (`created`
 * comes on top of them, as it does for every list; see lib/page-def/audit-columns.ts). Six are computed:
 * the customer and the project are `KundeDO`/`ProjektDO` and have no `UIDataType`, so the metadata
 * cannot carry them, while the position count, the assigned persons, the person days and the four sums
 * are transient properties of `AuftragDO` (`@get:Transient`, computed by `OrderInfo`). The amounts render
 * the numeric fields rather than the `formatted*` strings the legacy list uses: a string column sorts
 * "900,00" after "1.100,00".
 */
export const ORDER_PAGE = definePage<
  OrderListRow,
  OrderValues,
  OrderDetail,
  typeof AUFTRAG_METADATA
>({
  entity: ORDER_ENTITY,
  metadata: AUFTRAG_METADATA,
  route: "/order",
  queryKey: ORDER_LIST_QUERY_KEY,
  // The order book is the reference for server-side paging: thousands of rows, four CustomResultFilters (so
  // nothing narrows after the query) and statistics from the aggregate hook. See PageDef.serverPaging.
  serverPaging: true,
  // Where the entry sits in the main menu: Finance > Order book (MenuItemDefId.ORDER_LIST). It hangs
  // under Project management as well, for users outside the finance groups (MenuCreator).
  // `._` is the bare key of a namespace that also has children (`menu.fibu.kost`) — a title is
  // translated as it is written, unlike a column label, which falls back to it (see labelKeyFor).
  categoryKey: "menu.fibu._",
  titleKey: "fibu.auftrag.title.list",
  columns: [
    // The five columns that identify the order stay in view while the sums, the period and the rest
    // are scrolled sideways — the number is what it is referred to, the title what it is.
    { name: "nummer", size: 80, className: "font-semibold", pinned: "left" },
    { name: "erfassungsDatum", size: 110, pinned: "left" },
    {
      // The sort id is the entity's property path (`kunde`), while the row carries the DTO's name — the
      // two differ here (see Auftrag.copyTo). Sorted in memory by this very string, since it is composed
      // of number and name and no column holds it (see OrderEntityRest.filterList).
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
      size: 160,
      pinned: "left",
    },
    {
      id: "projekt.displayName",
      labelKey: "fibu.projekt._",
      accessor: (row) => row.project?.displayName ?? "",
      referenceKey: "project",
      size: 160,
      pinned: "left",
    },
    // The row navigates to the edit page; a JIRA issue key in the title, though, links to JIRA (the
    // anchor stops the row click, see JiraLinkedText). The cell keeps the title's own emphasis, since a
    // custom cell drops the column's `className`.
    {
      name: "titel",
      size: 260,
      minSize: 180,
      className: "font-semibold text-primary",
      pinned: "left",
      cell: ({ row, table }) => (
        <JiraLinkedText
          text={row.original.titel}
          highlight={table.options.meta?.highlight}
          className="font-semibold text-primary"
        />
      ),
    },
    {
      id: "nettoSumme",
      labelKey: "fibu.auftrag.nettoSumme",
      accessor: (row) => row.nettoSumme ?? null,
      dataType: "AMOUNT",
      size: 120,
    },
    {
      id: "beauftragtNettoSumme",
      labelKey: "fibu.auftrag.commissioned",
      accessor: (row) => row.beauftragtNettoSumme ?? null,
      dataType: "AMOUNT",
      size: 120,
    },
    {
      id: "fakturiertSum",
      labelKey: "fibu.fakturiert",
      accessor: (row) => row.fakturiertSum ?? null,
      dataType: "AMOUNT",
      size: 120,
    },
    {
      id: "zuFakturierenSum",
      labelKey: "fibu.toBeInvoiced",
      accessor: (row) => row.zuFakturierenSum ?? null,
      dataType: "AMOUNT",
      size: 120,
    },
    // What the forecast expects to be invoiced in the period of the "forecast invoicing" filter: the column
    // is there only while that filter is set, as nothing is calculated without it.
    {
      id: "forecastSumInPeriod",
      labelKey: "fibu.auftrag.forecastInPeriod",
      accessor: (row) => row.forecastSumInPeriod ?? null,
      dataType: "AMOUNT",
      size: 130,
      // Depends on the period of the filter, which the backend's sort by an order's cached values doesn't know.
      sortable: false,
      revealedByFilter: "forecastPeriod",
    },
    // Not invoiced, although marked as fully invoiced — e.g. an invoice was cancelled afterwards. Nothing else
    // shows this amount as to be invoiced, so it is shown by default (with the matching "fakturiert" filter it is
    // the list to work through). Sorted by the backend (OrderEntityRest.COMPUTED_SORT_PROPERTIES).
    {
      id: "fehlbetrag",
      labelKey: "fibu.auftrag.position.fehlbetrag._",
      accessor: (row) => row.fehlbetrag ?? null,
      dataType: "AMOUNT",
      size: 120,
      className: "font-bold text-destructive",
    },
    // When the next invoice is to be written: right now for a finished position, otherwise the date of the
    // earliest reached payment schedule. Sorted by the backend (immediately due first, see
    // OrderEntityRest.COMPUTED_SORT_PROPERTIES) and filtered by its own date pill (AuftragNextInvoiceDateFilter),
    // so no header filter over the rendered text.
    {
      id: "nextInvoiceDate",
      labelKey: "fibu.auftrag.nextInvoice._",
      accessor: (row) => row.nextInvoiceDate ?? null,
      size: 120,
      filterKind: null,
      cell: ({ row }) => <NextInvoiceCell row={row.original} />,
    },
    { name: "probabilityOfOccurrence", size: 80 },
    // The one value a reader looks for first — where the order stands.
    { name: "status", size: 130 },
    // Both ends in one column, as the edit form asks for them and the filter matches them (see
    // PeriodColumn).
    {
      periodLabelKey: "fibu.periodOfPerformance._",
      begin: "periodOfPerformanceBegin",
      end: "periodOfPerformanceEnd",
      size: 190,
    },
    // "#3" — how many positions the order has. No database column, so the backend sorts it in memory,
    // by the count rather than by this string (see OrderEntityRest.filterList).
    {
      id: "pos",
      labelKey: "label.position.short",
      accessor: (row) => row.pos ?? "",
      size: 60,
      // A count, although the accessor yields a string ("#3") and no data type derives it.
      align: "right",
      className: "text-muted-foreground",
    },
    {
      id: "personDays",
      labelKey: "projectmanagement.personDays._",
      accessor: (row) => row.personDays ?? null,
      dataType: "DECIMAL",
      size: 90,
      headerLabelKey: "projectmanagement.personDays.short",
    },
    {
      name: "referenz",
      size: 120,
      cell: ({ row, table }) => (
        <JiraLinkedText
          text={row.original.referenz}
          highlight={table.options.meta?.highlight}
        />
      ),
    },
    // The customer's order and contract number (BT-13, BT-12): what finance looks an order up by, offered
    // but not shown at first — most readers of the order book never ask for them.
    { name: "customerOrderNumber", size: 140, hiddenByDefault: true },
    { name: "contractNumber", size: 140, hiddenByDefault: true },
    attachmentsColumn<OrderListRow>(),
    // The four managers in one column, as the legacy list shows them ("PM/HOB/KAM/CP").
    {
      id: "assignedPersons",
      labelKey: "fibu.common.assignedPersons",
      accessor: (row) => row.assignedPersonList,
      size: 180,
      className: "text-muted-foreground",
    },
    { name: "entscheidungsDatum", size: 110 },
    // When the order was last touched — which of two orders of the same status is the one being worked
    // on. Declared, unlike `created`, which every list offers hidden (see lib/page-def/audit-columns.ts):
    // the order book is the list where this is read, not an option of it.
    { name: "lastUpdate", size: 130 },
    editorsColumn<OrderListRow>(),
  ],
  // The sums over the whole result set, above the table as the legacy list shows them. The cast is where
  // the untyped `ResultSet.statistics` becomes what `OrderEntityRest.OrderStatistics` sends — see
  // PageDef.statistics for why this is the place for it.
  // Mirrors AuftragListPage's CellItemListener (first match wins):
  // 1. ABGELEHNT / ERSETZT → row-inactive (struck through thin and grey; a deleted order stays row-deleted)
  // 2. toBeInvoiced → row-red  (highest business priority: something must be invoiced)
  // 3. BEAUFTRAGT or LOI → row-green  (active order)
  // 4. ESKALATION → row-red
  // The dates of an order are agreed terms, not calendar sections: a period of performance is asked
  // about as "the month/quarter/year from here", and "Jahr bis heute" only confuses in a book of
  // commitments that run into the future.
  filterPeriodKinds: ["termMonth", "termThreeMonths", "termYear"],
  inactiveLabelKey: "order.legend.rejected",
  legend: [
    { className: "row-red", labelKey: "order.legend.toBeInvoiced" },
    { className: "row-green", labelKey: "order.legend.commissioned" },
  ],
  rowClassName: (row) => {
    if (row.status === "ABGELEHNT" || row.status === "ERSETZT")
      return INACTIVE_ROW_CLASS;
    if (row.toBeInvoiced) return "row-red";
    if (row.status === "BEAUFTRAGT" || row.status === "LOI") return "row-green";
    if (row.status === "ESKALATION") return "row-red";
    return undefined;
  },
  // While the Stichtag filter is set, the list is a historical state of the order book: a band above the sums says
  // so (with the day of the snapshot the backend chose) and offers the way back to the current one.
  statistics: ({ statistics, isFetching, clearFilterField }) => {
    const stats = statistics as OrderStatistics | undefined;
    return (
      <>
        {stats?.snapshotDate && (
          <OrderListSnapshotBanner
            snapshotDate={stats.snapshotDate}
            requestedDate={stats.requestedSnapshotDate}
            onBackToCurrent={() => clearFilterField(SNAPSHOT_DATE_FILTER)}
          />
        )}
        <OrderStatisticsLine statistics={stats} isFetching={isFetching} />
      </>
    );
  },
  // A row of a historical state is no order to edit: it opens the read-only view of that day.
  onRowClick: (row) =>
    row.snapshotDate ? orderSnapshotUrl(row.snapshotDate, row.id) : undefined,
  listActions: OrderListActions,
  gearMenuActions: OrderGearMenuActions,
  edit: {
    schema: orderSchema,
    fieldNames: ORDER_FIELDS,
    arrayFieldNames: ORDER_ARRAY_FIELDS,
    defaultValues: emptyOrderValues,
    toFormValues,
    title: (order) => order.titel ?? "",
    newTitleKey: "fibu.auftrag.title.add",
    savedMessageKey: "message.successfullChanged",
    // A recurring or a nearly identical follow-up order is written by cloning an existing one; the copy is
    // a fresh draft the user edits and saves (see OrderEntityRest.prepareOrderClone for what it keeps and
    // what it drops).
    clone: true,
    // "Create invoice" of the whole order: a new, unsaved invoice of all its open positions, built by the
    // backend (`OutgoingInvoiceEntityRest.newBaseDTO`). Each position has its own link (CreateInvoiceLink).
    // Only for the user who may write invoices (`Auftrag.invoiceInsertAccess`); the backend checks it again.
    crossLinks: [
      {
        labelKey: "fibu.auftrag.createInvoice._",
        prominent: true,
        href: (order) =>
          order?.id != null && order.invoiceInsertAccess === true
            ? createInvoiceHref(order.id)
            : null,
      },
    ],
    sections: [
      {
        id: "head",
        // The bare key of a namespace with children, hence `._` — see categoryKey above.
        titleKey: "fibu.auftrag._",
        highlighted: true,
        // The order itself on the left: number, status, title and the dates of its progress. Four
        // columns rather than two, so the line of three dates shares its vertical lines with the rows
        // above and below it — number, entry date and period flush on the first, offer date and
        // decision on the second, status, deadline and forecast type on the third (see mainColumns).
        mainColumns: 4,
        fields: [
          // Assigned by the backend on the first save (`AuftragDao.getNextNumber`), and never changed
          // afterwards — but shown, because it is how an order is referred to in every conversation.
          { name: "nummer", readOnly: true, maxDigits: 6 },
          { name: "angebotsDatum" },
          { name: "status", span: 2, emphasized: true },
          // Highlighted like the list's title column, so both set the same focus.
          { name: "titel", span: 4, emphasized: true },
          // When the order was entered, when it was decided and how long the offer binds, as one line.
          // The date it was assigned is read with the customer's side of it, in the column on the right.
          { name: "erfassungsDatum" },
          { name: "entscheidungsDatum" },
          { name: "bindungsFrist" },
          {
            // One label, two dates — the way it reads on the paper the order came from. And the way it
            // is usually agreed on: a term from a start date, so the end can be picked instead of
            // counted out, and moved on as a whole when the order is renewed.
            periodLabelKey: "fibu.periodOfPerformance._",
            begin: "periodOfPerformanceBegin",
            end: "periodOfPerformanceEnd",
            periodKinds: TERM_KIND_IDS,
            paging: true,
            span: 2,
            startsRow: true,
          },
          // Beside the period: how the order enters the forecast and how likely it is.
          { name: "forecastType", hintKey: "fibu.auftrag.forecastType.info" },
          // 0 to 100, so three digits are the most it ever shows.
          { name: "probabilityOfOccurrence", maxDigits: 3 },
        ],
        // The customer's side of the order as one block on the right, which stays together however
        // narrow the page gets (see SectionDef.aside): who it is for, their reference and when they
        // assigned it.
        aside: [
          { custom: CustomerProjectFields },
          // Highlighted like the title: it is what the customer calls the order.
          { name: "referenz", jiraHint: true, emphasized: true },
          { custom: ReferenzJiraLinks },
          { name: "beauftragungsDatum" },
        ],
      },
      {
        // The people an order is assigned to (the "contact persons" of the list column): the main contact
        // and any number of further ones, gathered into one card of their own rather than trailing the head
        // grid. A generic key, so any other form that groups the same fields can reuse it.
        id: "contactPersons",
        titleKey: "contactPersons",
        fields: [
          // Both say what being a contact means: access to the order and its change mail.
          { name: "contactPerson", hintKey: "fibu.auftrag.contacts.info" },
          { custom: OrderAdditionalContactsField, span: 2 },
        ],
      },
      {
        // What the invoices of the order are prefilled with (e-invoice: BT-12, BT-13, BT-19, BT-56, BT-58). The
        // contact here takes precedence over the account's, which finance keeps and others cannot read.
        id: "invoiceData",
        titleKey: "fibu.auftrag.invoiceData",
        headerActions: CustomerContactFromAccountButton,
        fields: [
          { name: "customerOrderNumber" },
          { name: "contractNumber" },
          { name: "customerCostCenter" },
          {
            name: "customerContactPerson",
            hintKey: "fibu.konto.contactPerson.tooltip",
          },
          {
            name: "customerContactDepartment",
            hintKey: "fibu.konto.contactPerson.tooltip",
          },
          { name: "customerContactEmail" },
        ],
      },
      {
        id: "positions",
        titleKey: "fibu.auftrag.positions",
        render: ({ id }) => <PositionsSection id={id} />,
      },
      {
        id: "paymentSchedule",
        titleKey: "fibu.auftrag.paymentschedule._",
        render: ({ id }) => <PaymentScheduleSection id={id} />,
      },
      {
        id: "notes",
        titleKey: "comment",
        fields: [
          { name: "statusBeschreibung", rows: 3, span: 3, jiraHint: true },
          { custom: StatusBeschreibungJiraLinks, span: 3 },
          { name: "bemerkung", rows: 3, span: 3, jiraHint: true },
          { custom: BemerkungJiraLinks, span: 3 },
        ],
      },
      {
        id: "attachments",
        // The title OrderEntityRest gives the attachment fieldset, reused rather than written again.
        titleKey: "attachment.list",
        render: ({ id }) => <AttachmentSection orderId={id} />,
      },
    ],
    editBanner: OrderEditBanner,
    // Not a field of a section: it says what the save does, so it belongs where the save is pressed.
    saveOption: SendNotificationOption,
    // The analysis is computed over the *saved* order, so it is a tab of its own rather than a section
    // of a form that may hold unsaved changes — see OrderForecastPanel.
    // `._`: the key is a text of its own *and* the parent of `fibu.auftrag.forecast.analysis.*`, which
    // the generator can only export as a nested object plus a `_` leaf.
    extraTabs: [
      {
        id: FORECAST_TAB_ID,
        labelKey: "fibu.auftrag.forecast._",
        component: OrderForecastPanel,
      },
      // Over the saved order too (and the time sheets the user may see), see OrderDashboardPanel.
      {
        id: STATISTICS_TAB_ID,
        labelKey: "statistics",
        component: OrderDashboardPanel,
      },
    ],
  },
});
