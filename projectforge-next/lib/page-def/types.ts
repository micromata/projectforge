import type { RowData } from "@tanstack/react-table";
/**
 * One entry in the colour legend below a list table.
 *
 * The `className` is one of the `row-*` tokens defined in `globals.css`; `labelKey` is a full
 * i18n key. Set `strikethrough` for entries whose rows are also struck through, to the way they are:
 * `"deleted"` (row-deleted, red) or `"inactive"` (row-inactive, thin grey).
 */
export interface LegendEntry {
  className: string;
  labelKey: string;
  strikethrough?: "deleted" | "inactive";
}

/**
 * What a list and an edit page of one entity are made of, as data.
 *
 * A declaration says **what is shown, in which order, how wide and under which label**. It never
 * says whether a field is mandatory, how long its value may be or which values an enum has — those
 * are the backend's rules and come from the generated metadata (`lib/metadata/*.generated.ts`), the
 * same source the Zod schema reads. That is why there is no `required` here, and there must not be:
 * a second place to declare it is how the form and the entity drifted apart before.
 *
 * Everything genuinely specific keeps full JSX freedom: a column may bring its own `cell`, a field
 * its own component, a section its own body. The escape hatch is first class, not a last resort.
 */

import type { ComponentType, ReactNode } from "react";
import type { CellContext } from "@/components/data-table/table-types";
import type { ZodType } from "zod";
import type { FilterKind } from "@/components/data-table";
import type { PeriodKindId } from "@/lib/date-period";
import type { EntityMetadata, UIDataTypeName } from "@/lib/metadata/types";
import type { EntityWithId } from "@/hooks/use-entity-detail";
import type { ReturnTarget } from "@/hooks/use-edit-return";
import type { ListRow } from "@/hooks/use-entity-list-page";
import type { IconSvgElement } from "@hugeicons/react";
import type { MagicFilter, MagicFilterEntryValue } from "@/lib/rs/types";

/** The field names of an entity, so a typo in a declaration fails the typecheck. */
export type FieldNameOf<M extends EntityMetadata> = keyof M["fields"] & string;

interface ColumnBase<Row extends RowData> {
  /** Width in pixels. The fixed table layout ignores `minSize`, so this is what counts. */
  size?: number;
  minSize?: number;
  /** Extra classes of the default cell; ignored when `cell` is given. */
  className?: string;
  /**
   * `"cost"` marks a column of cost unit numbers (`5.100.01.02`): they read monospaced like every other
   * cost number (see `COST_CELL_CLASS`). Numbers (amounts, decimals, ints) need no mark, their data type
   * says so. Ignored when `cell` is given.
   */
  kind?: "cost";
  /**
   * Extra classes of the table cell itself (`<td>`), for every renderer: a tinted background that sets a
   * column apart from the others — the comparison campaign's values beside the campaign's own (see
   * ADDRESS_CAMPAIGN_VALUE_PAGE). A background colour given here replaces the cell's opaque default, so it has
   * to be opaque itself (mixed with the background, not translucent), or a pinned column lets the scrolling
   * ones show through.
   */
  cellClassName?: string;
  /** Overrides the alignment derived from the data type (numbers right, everything else left). */
  align?: "left" | "right";
  /**
   * Shows the whole value over several lines instead of clipping it to one, letting the row grow —
   * the `wrapText` (and with it `autoHeight`) of the legacy grid's column.
   *
   * For a value that is a sentence or a list and not a name: a group's description and its members are
   * the two the legacy list wraps. Costly for the reader elsewhere, since one wrapped column makes
   * every row as tall as its longest cell, so the default stays "one line plus a tooltip on hover"
   * (see useOverflowTooltip).
   */
  wrap?: boolean;
  /** Overrides the filter kind derived from the data type; `null` offers no filter at all. */
  filterKind?: FilterKind | null;
  /** Renders the cell itself, instead of the default for the field's data type. */
  cell?: (ctx: CellContext<Row, unknown>) => ReactNode;
  /**
   * A column showing a **referenced** object (the group of an access entry, the user of a time sheet, a
   * cost unit, ...) is struck through when that reference is deleted or otherwise inactive — the row
   * stays untouched, only this cell reads as stale. This happens **automatically**, in every list, with
   * no per-column wiring: the reference is found on the row under the column's own key (its field name,
   * or a computed column's `id`) and checked with `isInactiveRef`. It works with the default cell and a
   * custom `cell` alike, and needs only that the referenced DTO carries the flags — every DTO does via
   * `BaseDTO.copyFromMinimal`/`copyFrom` (`deleted`, and the uniform `deactivated`).
   *
   * `referenceKey` is the sole escape hatch, for the column whose key is not the row property: a computed
   * column sorted by a backend path (`id: "kunde.displayName"`) points at the actual row field with
   * `referenceKey: "customer"`.
   */
  referenceKey?: string;
  /**
   * Frozen to that edge of the table until the user unpins it — for the columns that identify the row
   * and have to stay readable while the rest is scrolled sideways (an order's number, customer,
   * project and title).
   *
   * The starting point only: pinning is state the user owns, stored per user and entity, and this is
   * what a reset returns to (see `defaultPinningOf`).
   */
  pinned?: "left" | "right";
  /**
   * What the cell explains on hover, where its own text is not the whole story — an invoice's cost
   * units show their numbers ("5.100.01, 5.100.02") and name the units and amounts behind them in the
   * tooltip (`kost1Info`, the `tooltipField` of the legacy grid).
   *
   * Read from the row rather than named as a field, since the explaining value is usually one the list
   * has no column for. Returning nothing means no tooltip, and the cell keeps the one the table shows
   * for text it clips (see useOverflowTooltip).
   */
  tooltip?: (row: Row) => string | undefined;
  /**
   * Offered but not shown until the user switches it on — for a column not every reader of the list
   * needs, and no reader should have to do without: an invoice's cost assignment difference is checked
   * by whoever books the costs and is noise to everyone else.
   *
   * The starting point only, like `pinned`: what the user chooses in the column panel is stored per
   * user and entity and wins over this (the visibility is *merged*, see useTableState), and a reset
   * returns here. The two audit columns every list appends carry it as well
   * (`auditColumnsFor`), so "hidden at first" is one rule and not two.
   */
  hiddenByDefault?: boolean;
  /**
   * Opts out of sorting, for a column no single property of the entity backs — an invoice's orders are
   * collected from its positions, a task's consumption is computed per row, and there is nothing the
   * backend could order the rows by (it sorts by entity property, see `MagicFilterProcessor`). Wicket's
   * list says the same by passing no sort property for exactly these columns.
   *
   * Only `false`: sorting is the default, and the sort property of a column is its id (see
   * [ComputedColumn.id]). A column that keeps the default but names an id the backend doesn't know
   * would fail on the first click on its header, so saying so here is the only way out.
   */
  sortable?: false;
  /** Overrides the label derived from the field's `i18nKey`. */
  labelKey?: string;
  /** Shorter label for the header, where the full one would not fit ("Anh." vs "Anhänge"). */
  headerLabelKey?: string;
  /**
   * Whether the page has this column at all — for one whose subject may not exist in this installation
   * or may not be seen by this user: the task list shows its cost units only where cost units are
   * configured, and its orders only to project staff and above.
   *
   * Not the same as a *hidden* column: that is the user's own choice, reversible in the column panel.
   * A column dropped here never reaches the table, so it is not in the panel either — the page simply
   * does not have it.
   *
   * The answer is the backend's, and it comes as it is: `variables` are `ListMetaData.variables` of
   * this entity (`AbstractEntityRest.addVariablesForListPage`). Nothing is derived in the client,
   * because group membership and the installation's configuration are not the client's to know.
   */
  visible?: (ctx: { variables?: Record<string, unknown> }) => boolean;
  /**
   * Shown only while a given pill filter is active — for a column that explains the very filter that
   * produced it and is noise the rest of the time: the access list's flag reason, revealed by its
   * "analysisCheck" analysis filter. The value is the filter's field name (the `field` of its
   * `MagicFilterEntry`).
   *
   * Reactive, unlike [visible]: it follows the *live* filter, so the column appears the moment the
   * filter is picked and is gone again when it is cleared. Like [visible] it drops the column from the
   * page entirely when off — not into the column panel — so it is the filter's to show and never the
   * user's to toggle (the remembered filter is read above the column derivation, see EntityListPage).
   */
  revealedByFilter?: string;
}

/** A column showing one property of the entity, labelled from its metadata. */
export interface FieldColumn<
  Row extends RowData,
  M extends EntityMetadata,
> extends ColumnBase<Row> {
  name: FieldNameOf<M>;
}

/** A column the entity has no field for — a value composed from the row, or a nested property. */
export interface ComputedColumn<Row extends RowData> extends ColumnBase<Row> {
  /** Must be the property the backend sorts by; there is no field to take it from. */
  id: string;
  labelKey: string;
  accessor: (row: Row) => unknown;
  /**
   * What kind of value it is, where that is not plain text: an order's net sum is money and reads as
   * money (right-aligned, in the user's currency), although no field of the entity carries it — the
   * sums are computed (`OrderInfo`) and transient.
   *
   * Only for computed columns, and only because there is no metadata to derive it from; a column of a
   * real field must never state it, or the entity and the list could say different things.
   */
  dataType?: UIDataTypeName;
}

/**
 * Two date (or timestamp) fields of the entity shown as the one value they are: a period under a
 * single label, both ends optional — the column counterpart of [DatePeriodDeclaration].
 *
 * A period is not a data type of its own and must not become one, for the same reason it isn't one in
 * a form: the entity has two properties, the metadata reports two dates, and the backend sorts by one
 * of them (`begin`, which is therefore the column's id). What is shared is only how it is *shown*.
 *
 * No column filter: the two ends are one question and the backend answers it as one — an order's
 * period of performance is a single window matched with overlap semantics
 * (`OrderEntityRest.addMagicFilterElements`), and a client-side filter over the rendered text would
 * only be a second, weaker one.
 */
export interface PeriodColumn<M extends EntityMetadata> extends Omit<
  ColumnBase<never>,
  | "cell"
  | "filterKind"
  | "align"
  | "labelKey"
  | "tooltip"
  | "sortable"
  | "referenceKey"
> {
  /** Label of the period as a whole, e.g. `fibu.periodOfPerformance`. */
  periodLabelKey: string;
  begin: FieldNameOf<M>;
  end: FieldNameOf<M>;
}

export type ColumnDeclaration<Row extends RowData, M extends EntityMetadata> =
  FieldColumn<Row, M> | ComputedColumn<Row> | PeriodColumn<M>;

interface FieldBase {
  /**
   * Columns of the section's grid this field spans. `4` only in a four-column main grid beside an aside
   * (see SectionDef.mainColumns).
   */
  span?: 1 | 2 | 3 | 4;
  /**
   * Starts a new row of the section's grid, leaving the rest of the current one empty — for a field that
   * begins a group a reader is meant to see as one line (an order's three dates around the assignment,
   * then its period, deadline and probability).
   *
   * Needed because the grid fills row by row: the field before may end anywhere, and a row of dates that
   * begins in the last column and continues on the next line is not the line it was declared as. Only on
   * the three-column layout — stacked on a phone every field is its own row anyway.
   */
  startsRow?: boolean;
}

/** A form field of the entity: which one, where, and how it is labelled. */
export interface DeclaredField<M extends EntityMetadata> extends FieldBase {
  name: FieldNameOf<M>;
  labelKey?: string;
  hintKey?: string;
  /**
   * Marks the field as one that understands JIRA issue keys, adding the "supports JIRA" ⓘ beside its
   * label — the hint Wicket's `FieldsetPanel.addJIRAField` puts on such a field, so the user knows a
   * ticket typed here becomes a link. Resolved to the generic [hint] through [useJiraFieldHint], which
   * shows it only where JIRA is configured; an explicit [hintKey] wins over it.
   */
  jiraHint?: boolean;
  /**
   * For a choice whose values don't speak for themselves (P1–P4): the key of each value's explanation is this
   * prefix plus the value (`plugins.example.priority.hint.` + `P1`), shown below the value in the open list. A
   * value without such a key has none.
   */
  optionHintKeyPrefix?: string;
  /** Renders a textarea of this many rows instead of a single-line input. */
  rows?: number;
  /**
   * Digits of the widest value a numeric field can hold, so its box is that wide and no wider — six
   * for an order's number, three for a percentage. See NumberField's `maxDigits` for why this is
   * declared rather than derived.
   */
  maxDigits?: number;
  /**
   * Right-aligns a numeric field's digits, where a form does line up numbers to be compared. The
   * default is left, like every other field of the form — unlike a *column*, which aligns on the right
   * (see `align` above and NumberField's own).
   */
  alignNumber?: "left" | "right";
  /** Larger and in the accent colour — for the one value a reader looks for first. */
  emphasized?: boolean;
  /**
   * Its text in red: a value everybody who sees the entry reads (an availability's public comment), so the
   * user minds what is entered. A textarea only (`rows`).
   */
  publicText?: boolean;
  /**
   * Shown but not editable — a value the backend assigns and the user only reads, like an order's
   * number (`AuftragDao.getNextNumber` on the first save). Hiding it would be worse: it is how an
   * order is referred to in every conversation.
   */
  readOnly?: boolean;
}

/**
 * Two date fields of the entity shown as the one value they are: a period, under a single label, both
 * ends optional (see DatePeriodField).
 *
 * A period is not a data type of its own and must not become one: the entity has two `LocalDate`
 * properties, the metadata reports two dates, and the schema validates two dates. What is shared is
 * only how they are *shown* — which is exactly what a declaration decides.
 */
export interface DatePeriodDeclaration<
  M extends EntityMetadata,
> extends FieldBase {
  /** Label of the period as a whole, e.g. `fibu.periodOfPerformance._`. */
  periodLabelKey: string;
  begin: FieldNameOf<M>;
  end: FieldNameOf<M>;
  hintKey?: string;
  /**
   * Arts offered beside the two boxes ("1 Monat"), so only the begin has to be entered — the end follows
   * it (see DatePeriodField). Opt-in: for most periods the two ends are unrelated dates.
   */
  periodKinds?: readonly PeriodKindId[];
  /**
   * Whether the paging arrows move the whole period on by its own length. Opt-in and independent of
   * [periodKinds] — only where paging a period is something a user does.
   */
  paging?: boolean;
  /**
   * Spell the art out in its trigger ("3 Monate") rather than abbreviate it ("3M"). For the roomier
   * forms whose grid cell fits the full name (see DatePeriodField / [PeriodQuickSelect]).
   */
  longLabel?: boolean;
}

/** A field the declaration cannot describe: a cost number, a keyword picker. */
export interface CustomField extends FieldBase {
  custom: ComponentType<{ className?: string }>;
}

/**
 * Two or three narrow fields sharing **one cell** of the section's grid, side by side — an order's
 * number and the date of the offer it came from.
 *
 * Not a period ([DatePeriodDeclaration]) and not one value: each member keeps its own label, its own
 * error line and its own metadata. What the grouping says is only that neither of them needs a third
 * of the page — a number bounded to six digits leaves room for a date beside it — and that putting
 * them in cells of their own would push the field after them into the next row, breaking the three
 * columns the rest of the section reads in.
 *
 * A member declaring `maxDigits` stays as wide as its box (that is what the digit count is for); the
 * others share what is left. Below the width of one grid column the members stack, for the same reason
 * the two ends of a period do: squeezed side by side they would truncate the values they show.
 */
export interface FieldGroupDeclaration<
  M extends EntityMetadata,
> extends FieldBase {
  /**
   * A member is usually a plain field, but a [CustomField] is allowed too — a control the declaration
   * cannot describe (the liquidity entry's three-state paid select) still belongs on the line with the
   * date and amount it is read beside. The row renders each member through the same DeclaredFormField.
   *
   * A member may be a group itself, one level deep: fields that must stay together when the row wraps — a
   * date and its "half day" box. In a [packed] row it is as wide as its members side by side, so the row
   * breaks between such pairs, never inside one.
   */
  group: (DeclaredField<M> | CustomField | FieldGroupDeclaration<M>)[];
  /**
   * Sizes every member to its content and packs them at the start of the row, rather than letting the
   * label-topped members grow to share the width. For a row whose fields have a natural width — a date,
   * a bounded amount, a short select — so they sit next to each other instead of drifting apart across
   * the page. Off by default: most groups fill their cell.
   */
  packed?: boolean;
}

export type FieldDeclaration<M extends EntityMetadata> =
  | DeclaredField<M>
  | DatePeriodDeclaration<M>
  | FieldGroupDeclaration<M>
  | CustomField;

/**
 * One card of the edit page, and one anchor tab above it (EditPageShell couples them positionally).
 */
export interface SectionDef<M extends EntityMetadata> {
  id: string;
  titleKey: string;
  /**
   * Shorter label for the tab above, where the card's heading would not fit ("Allgemein" vs
   * "Allgemeine Informationen"). Defaults to `titleKey`.
   */
  tabTitleKey?: string;
  /**
   * Starts folded: the card shows nothing but its heading until the user opens it or clicks its tab
   * above (see DeclaredSection).
   *
   * For the settings a form has but hardly anyone fills in — a task's Gantt fields, its cost unit
   * administration. Wicket says the same with a closed `ToggleContainerPanel`; here the tab bar makes
   * a folded card discoverable, which the legacy page's stack of panels did not.
   */
  collapsed?: boolean;
  /**
   * Tints the card in the accent colour — for the head of a form, the card holding what identifies the
   * entry (an order's or an invoice's number, status and customer), so it stands out from the details
   * below it.
   */
  highlighted?: boolean;
  /**
   * Whether the form has this section at all — for one whose subject may not exist in this
   * installation or may not be administered by this user: a group's LDAP card only where posix
   * accounts are configured (`GroupEntityRest.useLdapStuff`).
   *
   * The counterpart of [ColumnBase.visible] on the edit page, and the same rule: the answer is the
   * backend's and comes as it is — a flag on the loaded entity, which is also the preset of a new one
   * (`Group.ldapPosixConfigured`). A dropped section has no card and no tab; nothing is derived here,
   * because the installation's configuration and the user's groups are not the client's to know.
   *
   * `data` is the entity as the backend answered it, undefined while it loads. Untyped, because a
   * section knows the form it is part of but this declaration is shared by every entity — read the
   * flag and compare it, don't reach further.
   */
  visible?: (ctx: { data: Record<string, unknown> | undefined }) => boolean;
  fields?: FieldDeclaration<M>[];
  /**
   * Fields stacked as a column of their own at the right — the grid's third column — for a group a
   * reader is meant to see as one block: an order's customer, project, reference and forecast.
   *
   * With an aside the [fields] take the two columns left of it (so a span of 2 is their widest), and the
   * two parts are separate grids: narrowing the page never interleaves the aside's rows with the main
   * ones, and below `md`, where everything stacks, the aside follows the main fields as one block.
   */
  aside?: FieldDeclaration<M>[];
  /**
   * Columns of the main grid beside an [aside]: 2 by default, or 4 — each column halved, so a line of
   * three narrow fields (an order's three dates) shares its vertical lines with the two-column rows
   * above and below it instead of starting at thirds. Four columns only from `lg`; below it each would
   * be narrower than a date box, so the grid keeps two, where a span of 2 or 4 is the whole row.
   */
  mainColumns?: 2 | 4;
  /**
   * Columns of a section without an [aside]: 3 by default, or 4 for a form of many short fields (the
   * vacation's employee, days and special leave in one line). The same rule as [mainColumns]: four only
   * from `lg`, two below it, so a span of 2 is half a row there and the whole row below, a span of 4 the
   * whole row always; a span of 3 doesn't fit and isn't used.
   */
  columns?: 3 | 4;
  /** Renders the whole body itself — a book's loan block, its attachments. */
  render?: (ctx: { id: number | null }) => ReactNode;
  /**
   * Shown below the heading of a *collapsed* section, and only while it is folded — the chips that say
   * what the section holds, so a folded card is not a value nobody reads back (the same double duty the
   * order position rows do, see CollapsibleSummary / CollapsedOnly).
   *
   * Which values it shows is the summary's own decision, but the rule is "show only what deviates from
   * the default": an unchanged field stays hidden folded too, exactly as it would be read as noise open.
   * A component and not a function like [render], because it reads live form values through hooks.
   *
   * Ignored on a section that does not start folded ([collapsed]) — there is nothing to summarise when
   * the fields are always in view.
   */
  collapsedSummary?: ComponentType<{ id: number | null }>;
  /**
   * Below the declared fields, inside the same card — a section's own UI *in addition to* its fields:
   * the e-invoice checklist under the customer address the checklist is about.
   *
   * A component and not a function like [render], because such a body holds hooks of its own (a query
   * for what the backend says about the stored entry, the form store for the submit).
   */
  footer?: ComponentType<{ id: number | null }>;
  /**
   * At the right end of the card's heading — an action about the section as a whole, not about a field of
   * it: the e-invoice checker beside the e-invoice heading.
   *
   * Belongs there rather than into the [footer] because it is not a step of the form: the footer's buttons
   * act on this invoice, this one opens a tool, and a card's heading is where a tool about the card goes.
   */
  headerActions?: ComponentType<{ id: number | null }>;
}

/**
 * A tab of the entity beside the form and the history — an order's forecast analysis.
 *
 * Declared rather than built, the same way `sections` are: the tab strip and the panel both come out
 * of this, its id is what the URL carries (`?tab=forecast`), and its label is a message key like
 * every other label here, so a declaration stays a value and needs no translator (see entityTabs).
 */
export interface ExtraTabDef {
  id: string;
  labelKey: string;
  /**
   * What the tab shows. Rendered only while the tab is open (see EditPageShell), so it may fetch on
   * mount, and given the id of the stored entry — a tab beside the form only exists for one.
   */
  component: ComponentType<{ id: number }>;
}

/**
 * A cross reference beside the heading of a **stored** entry — the entries Wicket puts into the top
 * menu of a form (`TaskEditPage.addTopMenuPanel`: add a child element, book a time sheet against this
 * task, show its time sheets, its Gantt chart, its access rights).
 *
 * Declared as a value like everything else here: a url and a message key, so a page stays a
 * declaration and the renderer decides how the group looks (see EntityCrossLinks).
 */
export interface CrossLinkDef<Data> {
  labelKey: string;
  /**
   * Where it leads, given the stored entry. Either a route of this app (`/task/new?parentTaskId=42`)
   * or a url of another frontend (`wa/timesheetList?taskId=42`) — which is which is decided by
   * `resolveMenuUrl`, the same way a menu entry is. Null hides the entry for this entry.
   */
  href: (data: Data) => string | null;
  /**
   * Only offered to a member of the admin group — the structure wizard, which sets the rights of a
   * whole project.
   *
   * Hides what the endpoints behind it refuse anyway (`TaskWizardRest` checks the same thing), so this
   * is no access control but the same courtesy [TaskWizardLink] does on the two task headers.
   */
  adminOnly?: boolean;
  /**
   * Offered as a button of its own beside the heading instead of only inside the menu — the two detours
   * that are taken often enough to be worth the width (a task's "new structure element" and "show time
   * sheets"), the way the invoice's export sits there (`headerTrailing`).
   *
   * From `md` up only: below it the row has no space for a spelled-out label, so it stays a menu entry
   * like the others — nothing is reachable in one breakpoint and unreachable in another (see
   * EntityCrossLinks).
   */
  prominent?: boolean;
}

/**
 * A conversion an edit page offers — this entry turned into an entry of another entity (see
 * `EditDef.convert`). The target is named, not imported, so the two features stay decoupled.
 */
export interface EditConvert {
  /** The switch endpoint on *this* entity's REST class, e.g. `switch2CalendarEvent`. */
  action: string;
  /** REST/entity name of the target, keying its add-page handover (see setPendingClone), e.g. `teamEvent`. */
  targetEntity: string;
  /** App route of the target's edit page, e.g. `/teamEvent` — the button opens `<route>/new`. */
  targetRoute: string;
  /** i18n key of the button label, the backend's own, e.g. `plugins.teamcal.switchToTeamEventButton`. */
  labelKey: string;
  /**
   * i18n key of a hover explanation on the button — what pressing it does, where that is not obvious
   * from the label (e.g. that a prepared cancellation only takes effect once it is saved).
   */
  tooltipKey?: string;
  /**
   * Whether the conversion applies to the loaded entry — offered everywhere when absent. Given the loaded
   * row (undefined while it loads), so a conversion only some entries allow is not offered on the others,
   * e.g. the invoice's cancellation only on a stored invoice not cancelled yet (`Rechnung.cancellable`).
   * Courtesy only: the endpoint refuses what this hides anyway.
   */
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  visible?: (data: any) => boolean;
}

export interface EditDef<Values, Data, M extends EntityMetadata> {
  /** Zod schema of the form, built from the metadata (lib/validation/from-metadata.ts). */
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  schema: ZodType<any, any>;
  /** Names of the fields the form holds, so a server error naming another one becomes a toast. */
  fieldNames: readonly string[];
  /**
   * Names of the array (collection) fields. A bare server error on one of these (e.g. "order has no
   * positions") has no mounted `<form.Field>` to display it, so it surfaces as a toast instead.
   * Indexed paths (`positionen[0].titel`) still land on the row's field as normal.
   */
  arrayFieldNames?: readonly string[];
  /** Values of a new, empty entry. */
  defaultValues: () => Values;
  toFormValues: (data: Data) => Values;
  /**
   * Heading of an existing entry, e.g. the book's title. Given the live form values as well as the
   * loaded row, so a heading may follow a field the user is editing — a time sheet named after its
   * task changes its heading the moment another task is picked. Reading `values` is optional; most
   * headings are a property of the row and ignore it. The result is compared as a string, so the
   * header re-renders only when the heading itself changes, not on every keystroke (see EntityEditBody).
   */
  title: (data: Data, values: Values) => string;
  /** Heading while adding one, e.g. `books.edit.newTitle`. */
  newTitleKey: string;
  savedMessageKey: string;
  /**
   * The field a *new* entry opens in. Defaults to the first one of the form (see
   * [useFocusFirstField]).
   *
   * Named where the first field is not what the user came to type: an invoice starts in its subject,
   * because its number is assigned by the backend on the transition out of "planned" and is editable
   * only so a wrong one can be taken back — a form opening in it would invite a number nobody meant to
   * give. Wicket said the same thing on the same form (`RechnungEditForm`, `WicketUtils.setFocus`).
   */
  autoFocus?: FieldNameOf<M>;
  sections: SectionDef<M>[];
  /**
   * Names of the writes the entity offers besides save — `["lendOut", "returnBook"]` for a book.
   *
   * They run through the form's own submit, i.e. the same Zod validation, values and 406 handling
   * (see lib/rs/submit-meta.ts); declaring the names is all the renderer needs to route
   * `meta.action` to `/rs/{entity}/{action}` instead of `insert`/`update`. What *triggers* them stays
   * the entity's own business: a section's `render` puts the buttons where they belong.
   */
  actions?: readonly string[];
  /**
   * Redirects the plain Save to one of the declared {@link actions}, chosen from the form values.
   *
   * The Save button always submits `action: "save"` (SAVE_META); when this hook returns an action name
   * that {@link actions} lists, that submit posts to `/rs/{entity}/{action}` instead of `insert`/`update`,
   * while still navigating away the way a save does (the further-action branch that stays on the page is
   * only for a button carrying its own meta). Returning `undefined` — or omitting the hook — keeps the
   * ordinary save.
   *
   * The liquidity series editor is the case: a "valid from a date on" edit is a `split`, an ordinary one
   * a save, told apart by whether the form holds an effective date — one Save button, two endpoints.
   */
  submitAction?: (values: Values) => string | undefined;
  /**
   * Whether the edit page offers a clone — a new entry built from the one on screen — and how it ends.
   *
   * The counterpart of `cloneSupport` in the entity's REST class, which is where the *semantics* live
   * (`prepareClone`, e.g. an invoice's number and payment dropped). Both are needed: that one decides
   * what a clone is, this one puts the button on the page. So switching an entity on is two lines,
   * plus a `prepareClone` override if dropping the ids doesn't suffice.
   *
   * - `true` mirrors `CloneSupport.CLONE`: the clone is prepared unsaved (`/cloneData`) and opens as a
   *   new entry for the user to save (see runClone).
   * - `"autosave"` mirrors `CloneSupport.AUTOSAVE`: the clone is saved straight away (`/clone`) and,
   *   on success, the form ends the way a save does. A time sheet dragged onto another day and cloned
   *   is the case — it persists without a detour through the add form (see runClone).
   */
  clone?: boolean | "autosave";
  /**
   * Shows the form read-only where the entry may not be saved (`writeAccess` false), the way a deleted entry
   * is shown — instead of editable fields without a save button. For an entity whose entries are closed at
   * some point, a finished poll: whoever opens it reads it, nobody changes it.
   */
  readOnlyWithoutWriteAccess?: boolean;
  /**
   * Turns this entry into an entry of a *different* entity — a time sheet into a calendar event and
   * back (`plugins.teamcal.switchToTeamEventButton` / `switchToTimesheetButton`).
   *
   * The button posts the form to the switch endpoint, which prepares the target entry without saving
   * (see convertEntity), and opens the target's add page with it — the same handover a clone uses (see
   * usePendingClone). Referenced by name and route, not by importing the target's page def, so the two
   * features that convert into each other don't import in a circle.
   */
  convert?: EditConvert;
  /**
   * Whether the edit page offers an irrevocable delete beside the ordinary one — the row and its whole
   * change history destroyed, with no undo (`forceDelete`, "Unwiderruflich löschen").
   *
   * The counterpart of the DAO's `isForceDeletionSupport`, which only a team event and an address set;
   * that flag isn't serialized to the client, so the button is a per-page opt-in (default off, honouring
   * how sparingly the backend grants it). See `forceDeleteEntity` and EntityForceDeleteButton.
   */
  forceDelete?: boolean;
  /**
   * Beside the heading of the edit page — a badge saying whether the book is lent out. Rendered on
   * the form and on the pages of its own alike, hence the entity rather than the form values.
   */
  headerTrailing?: (data: Data | undefined) => ReactNode;
  /**
   * Right of the save button — an order's "send an e-mail notification?" checkbox.
   *
   * A component rather than a field declaration, because what belongs here is not a property of the
   * entity but a choice about the save itself, and it is read where the save is triggered. Rendered
   * inside the form, so it may bind to a form value like any field ([CheckboxField]).
   */
  saveOption?: ComponentType;
  /**
   * Sticky banner between the tab strip and the scrollable sections — always visible while the user
   * scrolls (e.g. an order's number, status, forecast type and running sums).
   *
   * Rendered inside the form so it can subscribe to live form values via `useEntityEditForm`.
   */
  editBanner?: ComponentType;
  /**
   * Above the first section, scrolling with the sections rather than sticky like [editBanner] — a note
   * about the whole entry that belongs before any of its fieldsets (an invoice's cancellation notice, see
   * CancellationNotice).
   *
   * Rendered inside the form like [editBanner], so it can read the loaded entry and the form's values.
   */
  editIntro?: ComponentType;
  /**
   * Below the scrolled sections, above the sticky action bar — the counterpart of the legacy UILayout's
   * `layoutBelowActions`, for a note that belongs to the whole form rather than to any one section (a
   * time sheet's configured AI-savings hint, see AiNoteFooter).
   *
   * Rendered inside the form like [editBanner], so it can read the loaded entry via `useEntityData`.
   */
  editFooter?: ComponentType;
  /** Further tabs beside the form. Appended after the history. */
  extraTabs?: ExtraTabDef[];
  /**
   * What else can be done with the entry on screen, beside the heading — see [CrossLinkDef].
   *
   * Only for a stored entry, as in Wicket: every one of them names this entry in its url, and a new one
   * has no name to give yet.
   */
  crossLinks?: readonly CrossLinkDef<Data>[];
  /**
   * Where cancel, a successful save, a delete and the breadcrumb lead — and, at the same time, the
   * whitelist of callers a `?returnTo=` may name. The first entry is the default; absent means the
   * entity's own list (`PageDef.route` under `PageDef.titleKey`), which is what every page did before.
   *
   * A task is reached from two places: the tree and, later, its own list. Neither is "the" way back —
   * the way back is where the user came from, so the caller says so in the url and this is the set of
   * answers that are allowed. A whitelist rather than a sanitizer: an unknown value is ignored, so
   * there is no redirect to reason about.
   */
  returnTargets?: ReturnTarget[];
  /**
   * Query parameters of the *add* url that are handed on to the preset (`{entity}/newEntry`).
   *
   * `newBaseDO` is given the request, so an entity may preset a field from a parameter: the tree's
   * "add subtask" opens `/task/new?parentTaskId=42`, and `TaskEntityRest` puts that task in as the
   * parent. Declared by name rather than forwarded wholesale, for the same reason [returnTargets] is a
   * whitelist — everything else in the url (`returnTo`) is the page's own business and has nothing to
   * do with the entity.
   */
  newEntryParams?: readonly string[];
}

/**
 * Where the mass update of a list lives — see [PageDef.massUpdate] for why this is all a page says.
 */
export interface MassUpdateDef {
  /**
   * REST base of the mass update page, e.g. `invoiceSelected` (`AbstractMassUpdateRest`).
   *
   * Not `${entity}Selected`: the backend mounts these pages under the *entity's* legacy name, which
   * for the outgoing invoice is `invoice` and not `outgoingInvoice`.
   */
  endpoint: string;
  /**
   * Route of the mass update page, e.g. `/invoice/mass-update`.
   *
   * Declared rather than composed from [PageDef.route], because it is a route of this app and Next
   * resolves it statically: the page has to exist as a file either way, so naming it here keeps the
   * declaration and the file in one place.
   */
  route: string;
  /**
   * How the summary of the picked entries reads — for the invoice its statistics line, the same
   * component the list shows above its table.
   *
   * A component rather than a rendering of `MultiSelectMetaData.statistics`: that markdown is the
   * `UILayout` form's, with its amounts formatted server side and its colours as raw
   * `<span style="color:blue">`. The values come from `meta.statisticsData` in the shape the entity's
   * own list already knows, so a next page formats them in the user's locale and reads in the same
   * tokens as everywhere else.
   */
  statisticsLine?: ComponentType<{ statistics: unknown }>;
}

export interface PageDef<
  Row extends ListRow,
  Values,
  Data extends EntityWithId,
  M extends EntityMetadata,
> {
  /** REST category, e.g. `cost1` — what every call and the stored column state are keyed by. */
  entity: string;
  metadata: M;
  /** Route of the list, e.g. `/cost1`; the edit page is `${route}/${id}`. */
  route: string;
  /** React Query key of the list, e.g. `["cost1"]`. */
  queryKey: readonly unknown[];
  /**
   * Further list query keys a write to this entity must refresh, beside its own [queryKey] — for a page
   * whose save changes a list keyed under a *different* root. The series editor
   * (`queryKey: ["liquiditySeries"]`) changes the projected occurrences the liquidity entry list
   * (`["liquidity"]`) shows, so it names that key here; without it the list stays stale until a manual
   * reload, because the two roots are disjoint and React Query's prefix invalidation never crosses
   * between them. Absent for every ordinary entity, whose own list is the only one a write touches.
   */
  extraInvalidateKeys?: readonly (readonly unknown[])[];
  /**
   * Fetch the list one server-side page at a time instead of shipping the whole result set and paging
   * it in the browser (the default). Off unless a page opts in — the generic paging stack is
   * unreachable without it, which keeps unmigrated and legacy list paths untouched.
   *
   * A page may only turn this on once nothing filters or aggregates *after* the query pipeline (those
   * would see one page, not the whole result). The order book is the reference: its four filters are
   * `CustomResultFilter`s and its statistics come from the aggregate hook. When a column-header funnel
   * is set the page falls back to fetching the whole result set, so that funnel keeps working.
   */
  serverPaging?: boolean;
  /**
   * The column the list sorts by until the user sorts it otherwise — its `id`, and whether descending
   * (default ascending). The access list sorts by `task` so its rows arrive in tree order and read as an
   * indented tree (see access.page.tsx). Absent means no default sort (the backend's own order).
   *
   * A starting point only, like `pinned`/`visible`: a per-user stored sort wins over it (see
   * use-entity-list-page), and a reset returns here. For a column the backend cannot ORDER BY in SQL the
   * rest class must declare a matching `computedSortProperties` entry keyed by this `id`.
   */
  defaultSort?: { id: string; desc?: boolean };
  /** The menu parent above the title, e.g. `menu.fibu`. */
  categoryKey: string;
  titleKey: string;
  columns: ColumnDeclaration<Row, M>[];
  /**
   * The arts the period filters of this list offer beside their two dates, e.g.
   * `["termMonth", "termThreeMonths", "termYear"]` for the order book.
   *
   * Absent means `Monat` and `Jahr bis heute`, which is what a list of past records is asked about. A
   * page says it because its dates decide: only the page knows whether its ranges are calendar sections
   * or terms running from a begin (see [FilterPeriodKindsProvider]).
   */
  filterPeriodKinds?: readonly PeriodKindId[];
  /**
   * The art of [filterPeriodKinds] a period filter of this list is given as unless the user picks another
   * or "Eigener Zeitraum": preselected while the filter is empty, and a begin or an end typed into it
   * snaps to that art around the date (e.g. `"year"`: any date gives its calendar year).
   */
  filterDefaultPeriodKind?: PeriodKindId;
  /**
   * Colour legend shown below the table. `row-deleted` (struck-through, deleted entries) is
   * always added as the first entry; set `legend` only for additional, entity-specific colours.
   */
  legend?: LegendEntry[];

  /**
   * Overrides the label of the always-present `row-deleted` legend entry.
   *
   * Defaults to `table.legend.deleted` ("Deleted"). Rarely needed: a state that is no longer live but
   * not deleted (ended, cancelled, rejected, inactive) takes `row-inactive` and [inactiveLabelKey]
   * instead, so it doesn't read as deleted.
   */
  deletedLabelKey?: string;

  /**
   * The label of the `row-inactive` legend entry (thin grey strike), added right after the deleted one —
   * for a page whose `rowClassName` returns `INACTIVE_ROW_CLASS` for entries no longer live but not
   * deleted, e.g. an ended project or a cancelled invoice. No entry without it.
   */
  inactiveLabelKey?: string;

  /**
   * Row highlight class, e.g. `"row-red"` — the semantic classes in `globals.css`.
   *
   * Called once per row; return `undefined` for no highlight. Mirrors the `rowClassName` prop of
   * `DataTable` and uses the same CSS tokens (`row-deleted`, `row-red`, `row-green`, `row-blue`).
   */
  rowClassName?: (row: Row) => string | undefined;
  /**
   * Diverts a row click to a route of this app instead of the entity's own edit page — for a row that
   * is not an ordinary editable entry: a liquidity list's *virtual* series occurrence (negative id) has
   * no stored row to open, so its click leads to `/liquidity/new?seriesId=…&seriesDate=…`, which
   * materializes it (see LIQUIDITY_PAGE).
   *
   * Returning `undefined` falls through to the normal `openEntry(row.id)`, so a page only names the
   * rows it wants to treat specially. A pure function of the row, keeping the declaration a value: the
   * shell owns the navigation (`router.push`), the page only says where to (see entity-list-page).
   */
  onRowClick?: (row: Row) => string | undefined;
  /**
   * Opens a row in a dialog over the list instead of navigating to its page — the address view, which the
   * legacy React list showed as a modal: a quick look (a phone number, an e-mail) that leaves the list, its
   * filter and its scroll position where they were. The page of the entry stays what direct links (a search
   * hit, a link of another page) open. [onRowClick] wins where it names a route.
   *
   * The open entry is the url's `view` param (`<route>?view=<id>`): the dialog can be shared, a reload shows it
   * again and Back closes it (see useUrlDialog).
   */
  rowDialog?: ComponentType<{ id: number; onClose: () => void }>;
  /**
   * The form of this list is another entity's, declared by a page of its own under the same [route] —
   * for a list whose rows are the *parts* of what is edited: the HR planning list shows the entries of
   * the planned weeks (`hrPlanningEntry`), and the add button and a row open the week itself
   * (`hrPlanning`, see HR_PLANNING_PAGE).
   *
   * Without [edit] a row click and the add button lead nowhere (see useEditTargets); this says the form is
   * this app's all the same. The add button opens `<route>/new`, a row [onRowClick]'s target — the id of
   * an entry is not the id of the form's entity, so such a page has to name it there.
   */
  foreignEdit?: true;
  /**
   * Renders what the backend aggregated over the whole result set, between the toolbar and the table —
   * the sums of the order book (`ResultSet.statistics`, see OrderStatisticsLine).
   *
   * The value is `unknown` because its shape belongs to the entity's rest class, and this is the one
   * place that knows which: the declaration names the component, so it narrows there and nothing
   * generic has to carry a type it cannot check.
   *
   * Beyond the aggregates it is handed the list's view state so a slot can offer an option of its own:
   * `previousYearComparison` (with its setter) toggles the invoice list's same-period-last-year figures,
   * and `filter` — the MagicFilter as sent — lets the slot decide whether that option even applies
   * (a year-earlier period is undefined without a bounded date range).
   */
  statistics?: (ctx: {
    statistics: unknown;
    isFetching: boolean;
    filter: MagicFilter;
    previousYearComparison: boolean;
    setPreviousYearComparison: (on: boolean) => void;
    /**
     * Removes one filter field's value, as clearing its pill does — for a slot that offers the way back from a
     * filter that changes what the whole list is (the order book's Stichtag: "show the current order book").
     */
    clearFilterField: (field: string) => void;
  }) => ReactNode;
  /**
   * Actions on the whole list, rendered in the toolbar left of the gear menu — the Excel and forecast
   * exports of the order book (see OrderListActions).
   *
   * It is handed the filter the list call sends, so an export acts on exactly the rows the table shows.
   * A component rather than a list of declarations: an export may need a dialog of its own, and what it
   * asks for there belongs to the entity, not to this shell.
   */
  listActions?: ComponentType<{ filter: MagicFilter }>;
  /**
   * A second view of the list's result in place of the table (see [ListAlternativeView]), with a toggle in the head.
   */
  alternativeView?: ListAlternativeView;
  /**
   * The menu of the area the list belongs to (a plugin's pages, see `SectionNav`), at the far right of the
   * toolbar — after the gear menu and "add", where the area's other pages carry it too, so it stays put when
   * one switches between them.
   */
  listMenu?: ComponentType;
  /**
   * Maintenance entries of a specific list, appended to the gear menu below the standard re-index
   * entries — the order book's cache refresh (see OrderGearMenuActions). Rendered inside the menu, so
   * the component should yield `GearMenuItem`s.
   */
  gearMenuActions?: ComponentType;
  /**
   * The list lets the user pick several rows and change them in one go.
   *
   * Which fields that offers, of which type, with which of the four actions (set, clear, replace,
   * append) is **not** declared here: the backend answers it (`{page}/meta`, see
   * `MassUpdateFieldMeta`), from the same `ElementsRegistry` the metadata comes from. What a page
   * decides is only where that page lives, which is not derivable — the mass update of
   * `outgoingInvoice` is served under `invoiceSelected`.
   */
  massUpdate?: MassUpdateDef;
  /**
   * The feature is not finished yet — its list and edit pages carry a large red "experimental" badge
   * beside their title (see ExperimentalBadge), so nobody mistakes it for a released one.
   */
  experimental?: boolean;
  /**
   * The form behind a row — absent for an entity whose list is migrated but whose form is not yet.
   *
   * A page without it is a complete list: the columns, the filters, the favorites and the column
   * state are the list's own business, and none of `EntityListPage` reads this. What changes is
   * that a row click and the add button lead nowhere (see useEditTargets). Declaring an
   * `edit` half nobody renders, just to satisfy the type, would mean inventing a schema and a
   * section that no form validates.
   *
   * [EditablePageDef] is the same declaration with the form present, which is what `EntityEditPage`
   * and `EntityHistoryPage` take — so a list-only page cannot be handed to them by accident.
   */
  edit?: EditDef<Values, Data, M>;
}

/**
 * A second view of a list's result in place of its table — the statistics of the time sheet list. The toolbar with
 * its filter pills stays, so the view follows the filter the user edits there (also a transient one, which no
 * remembered filter holds). Opened by a coloured toggle in the head, which reads "List" in the view; the open view
 * lives in the url (`?tab=<id>`).
 */
export interface ListAlternativeView {
  /** The `?tab=` value of the view, e.g. `statistics`. */
  id: string;
  /** Full i18n key of the toggle's label. */
  labelKey: string;
  icon: IconSvgElement;
  component: ComponentType<{
    /** The filter the list sends, so the view shows exactly the list's result. */
    filter: MagicFilter;
    /**
     * Sets one filter field (undefined clears it), e.g. a click on a person's bar narrowing to that person. With
     * `showList` the list is shown again.
     */
    applyFilter: (
      field: string,
      value: MagicFilterEntryValue | undefined,
      options?: { showList?: boolean }
    ) => void;
  }>;
}

/**
 * A page declaration that has a form — what the edit and the history renderer require.
 *
 * The distinction is a type, not a check: `EntityEditPage` reads `page.edit` in every branch, so a
 * declaration without one is a compile error at the route that wires them together, which is the one
 * place that knows whether the form exists.
 */
export interface EditablePageDef<
  Row extends ListRow,
  Values,
  Data extends EntityWithId,
  M extends EntityMetadata,
> extends PageDef<Row, Values, Data, M> {
  edit: EditDef<Values, Data, M>;
}
