"use client";

import { useCallback, useMemo, useState, type ReactNode } from "react";
import { useRouter, useSearchParams } from "next/navigation";
import { useTranslations } from "next-intl";
import { LeftToRightListBulletIcon } from "@hugeicons/core-free-icons";
import {
  DataTable,
  CopyTableProvider,
  DataTableColumnPanel,
  FilterFavoritesMenu,
  FilterPills,
  ListGearMenu,
  selectionColumn,
  SELECTION_COLUMN_ID,
  useRememberedFilter,
  useStoredColumnState,
  type ColumnState,
} from "@/components/data-table";
import { CopyOnlyExportMenu } from "@/components/shared/list/copy-only-export-menu";
import { ScriptPageButtons } from "@/components/features/script/script-page-buttons";
import { ListPageShell } from "@/components/shared/list-page-shell";
import { PageShell } from "@/components/shared/page-shell";
import { Spinner } from "@/components/shared/spinner";
import { useEditTargets } from "@/hooks/use-edit-targets";
import type { EntityWithId } from "@/hooks/use-entity-detail";
import { useEntityListPage, type ListRow } from "@/hooks/use-entity-list-page";
import { useListMeta } from "@/hooks/use-list-meta";
import {
  isAccessDenied,
  useAccessDeniedRedirect,
  useReadAccessGuard,
} from "@/hooks/use-read-access-guard";
import { useSelectAllShortcut } from "@/hooks/use-select-all-shortcut";
import { useUpdateAccess } from "@/hooks/use-update-access";
import { useUrlDialog } from "@/hooks/use-url-dialog";
import { useEntitySelection } from "@/store/selection-store";
import {
  deletedRowClass,
  INACTIVE_ROW_CLASS,
} from "@/lib/dynamic/grid/row-class";
import { leafKeyOf } from "@/lib/leaf-key";
import {
  auditColumnsFor,
  defaultVisibilityOf,
} from "@/lib/page-def/audit-columns";
import {
  activeFilterFields,
  defaultPinningOf,
  revealedColumnsOf,
  visibleColumnsOf,
} from "@/lib/page-def/define-page";
import type { EntityMetadata } from "@/lib/metadata/types";
import type { LegendEntry, PageDef } from "@/lib/page-def/types";
import type { MagicFilter, MagicFilterEntryValue } from "@/lib/rs/types";
import { useTabParam } from "@/hooks/use-tab-param";
import { TableLegend } from "@/components/data-table/table-legend";
import { ListSelectionSection } from "./list-selection-section";
import { useSelectFirst } from "./use-select-first";
import { ListToolbar } from "./list-toolbar";
import { ViewToggleButton } from "./view-toggle-button";
import { ListResultInfo } from "./list-result-info";
import { ListTruncationNotice } from "./list-truncation-notice";
import { ListNotice } from "./list-notice";
import { SelectionModeToggle } from "./selection-mode-toggle";
import { useDeclaredColumns } from "./use-declared-columns";
import { navigateInGesture } from "@/lib/navigate-in-gesture";

export interface EntityListPageProps<
  Row extends ListRow,
  Values,
  Data extends EntityWithId,
  M extends EntityMetadata,
> {
  page: PageDef<Row, Values, Data, M>;
  /**
   * A filter to seed the list with instead of the one the backend remembers for this user — the
   * "cleared" filter of a transient jump (the consumption bar opening a task's time sheets). When set,
   * pass `transient` too, so it is not stored as the user's current filter afterwards.
   */
  filterOverride?: MagicFilter;
  /**
   * The list was opened by such a jump: its filter must not be remembered (see `filterOverride` and
   * useEntityListPage.transient).
   */
  transient?: boolean;
  /**
   * Render without the page chrome ({@link PageShell}), for a host that already provides it — the
   * liquidity page shows this list in one tab and its forecast in another, under a single shell.
   */
  embedded?: boolean;
  /** With `embedded`: the host's tab bar, shown in place of the heading (see ListToolbar.lead). */
  toolbarLead?: ReactNode;
  /** The switch to a second view of the list (see ListToolbar.viewSwitch). */
  viewSwitch?: ReactNode;
  /** With `embedded`: the host shows the heading already, so the list leaves out its own. */
  compact?: boolean;
}

/**
 * The whole list page of an entity, rendered from its declaration (see lib/page-def/types.ts).
 *
 * A page that doesn't fit this shape is not made to: it composes `useEntityListPage` and
 * `ListToolbar` itself, which is what this component does too. Two levels — declarative for the
 * normal case, hooks for the exception.
 */
export function EntityListPage<
  Row extends ListRow,
  Values,
  Data extends EntityWithId,
  M extends EntityMetadata,
>({
  page,
  filterOverride,
  transient = false,
  embedded = false,
  compact = false,
  toolbarLead,
  viewSwitch,
}: EntityListPageProps<Row, Values, Data, M>) {
  // Column layout is stored server-side per entity, so it follows the user across devices (see
  // AbstractPagesRest.columnStates). The table only mounts once it has arrived: the state seeds
  // TanStack's initial state, which can't be replaced afterwards without fighting the user's own
  // edits. Same for the filter the user last used, which the backend remembers per user.
  const stored = useStoredColumnState(page.entity);
  const remembered = useRememberedFilter(page.entity);
  // A search term carried in from the global search (`?q=`), so a "more in <area>" jump from the
  // magnifier lands here pre-filtered. It only seeds the initial search box (see
  // useMagicFilterQuery.initialGlobalFilter) — clearing the box afterwards is the user's own state.
  // `useSearchParams` is covered by the authenticated layout's Suspense boundary under `output: export`.
  const seededSearch =
    useSearchParams().get(LIST_SEARCH_PARAM)?.trim() || undefined;
  // Whether this user may see this entity at all. Blocking, and before everything else: a user without
  // the right must not get the page - not even its toolbar, its columns or its exports - around an
  // empty table (see useReadAccessGuard, which redirects).
  const access = useReadAccessGuard(page.entity);

  if (access.isPending || stored.isPending || remembered.isPending) {
    const spinner = (
      <div className="flex flex-1 items-center justify-center">
        <Spinner />
      </div>
    );
    return embedded ? spinner : <PageShell>{spinner}</PageShell>;
  }
  if (access.denied) {
    return null;
  }

  // A failed read is not worth blocking the page for — start from the defaults. A transient jump seeds
  // the list from its own filter (`filterOverride`) rather than the remembered one, and marks it so the
  // filter is not stored back (see DeclaredList).
  const baseFilter = filterOverride ?? remembered.filter;
  // A `?q=` overrides only the remembered search string, keeping whatever pill filters were remembered.
  const restoredFilter: MagicFilter | undefined = seededSearch
    ? {
        entries: [],
        sortProperties: [],
        ...baseFilter,
        searchString: seededSearch,
      }
    : baseFilter;
  return (
    <DeclaredList
      page={page}
      storedState={stored.data ?? {}}
      restoredFilter={restoredFilter}
      transient={transient}
      embedded={embedded}
      compact={compact}
      toolbarLead={toolbarLead}
      viewSwitch={viewSwitch}
    />
  );
}

/** The url search param that seeds a list's search box, set by the global search's "more in …" jump. */
const LIST_SEARCH_PARAM = "q";

/** The url search param of the entry open in the page's own dialog (see PageDef.rowDialog). */
const ROW_DIALOG_PARAM = "view";
const ROW_DIALOG_KEYS = [ROW_DIALOG_PARAM];

/**
 * The checkbox column leads every row, whatever the user's stored layout says — constant, so the
 * table's memoization is not defeated by a fresh array on every render (see withLockedFirst).
 */
const LOCKED_COLUMN_IDS = [SELECTION_COLUMN_ID];

/**
 * Always includes the deleted entry first, then the inactive one if the page names it, then any
 * entity-specific entries.
 */
function legendEntries<
  Row extends ListRow,
  Values,
  Data extends EntityWithId,
  M extends EntityMetadata,
>(page: PageDef<Row, Values, Data, M>): LegendEntry[] {
  const deletedEntry: LegendEntry = {
    className: "row-deleted",
    labelKey: page.deletedLabelKey ?? "table.legend.deleted",
    strikethrough: "deleted",
  };
  const inactiveEntry: LegendEntry[] = page.inactiveLabelKey
    ? [
        {
          className: INACTIVE_ROW_CLASS,
          labelKey: page.inactiveLabelKey,
          strikethrough: "inactive",
        },
      ]
    : [];
  return [deletedEntry, ...inactiveEntry, ...(page.legend ?? [])];
}

function DeclaredList<
  Row extends ListRow,
  Values,
  Data extends EntityWithId,
  M extends EntityMetadata,
>({
  page,
  storedState,
  restoredFilter,
  transient = false,
  embedded = false,
  compact = false,
  toolbarLead,
  viewSwitch,
}: {
  page: PageDef<Row, Values, Data, M>;
  storedState: ColumnState;
  restoredFilter?: MagicFilter;
  transient?: boolean;
  embedded?: boolean;
  compact?: boolean;
  toolbarLead?: ReactNode;
  viewSwitch?: ReactNode;
}) {
  const t = useTranslations();
  // Where "add" and a row click lead: this app's form, or the legacy one for a page whose list is
  // migrated and whose form is not yet (see useEditTargets).
  // The return targets go with it: where the form has several callers, this list is one of them and has
  // to name itself in the url it opens (see returnToQuery).
  const targets = useEditTargets(
    page.entity,
    page.route,
    !!page.edit || !!page.foreignEdit,
    page.edit?.returnTargets
  );
  const router = useRouter();
  // Which of the declared columns this installation and this user have at all — the backend's answer,
  // as `ListMetaData.variables` (see ColumnBase.visible). Already in the cache: the page loads the
  // list's meta data for its filter fields and its edit targets anyway.
  const variables = useListMeta(page.entity).data?.variables;
  // Whether this user may change entries at all. A write-only affordance — the mass-update toggle —
  // has no place for a read-only viewer, e.g. an order-book user on the outgoing invoice list, whose
  // rest class reports `update: false` (see useUpdateAccess). Only entities overriding
  // `listUpdateAccess()` answer anything but `true`, so this changes nothing elsewhere.
  const updateAccess = useUpdateAccess(page.entity);
  // The filter fields the user currently has a value set on, as a stable key — so a column that only
  // belongs to one of them (ColumnBase.revealedByFilter) appears with it and is gone once it is
  // cleared. Read from the remembered filter, which the list keeps live in the meta cache as the
  // toolbar changes it (see useRememberFilter), so the columns track the filter without waiting on the
  // very query they help build.
  const activeFilterKey = useMemo(
    () => [...activeFilterFields(restoredFilter)].sort().join(" "),
    [restoredFilter]
  );
  // Every list offers `created` and `lastUpdate`, hidden until the user asks for them — appended here
  // rather than declared per page (see auditColumnsFor).
  const declarations = useMemo(() => {
    // Dropped before the audit pair is appended and before the pinning is derived, so both see the
    // set the table actually gets: what this installation and user have (visibleColumnsOf), narrowed
    // to what the current filter reveals (revealedColumnsOf).
    const activeFields = new Set(
      activeFilterKey ? activeFilterKey.split(" ") : []
    );
    const kept = revealedColumnsOf(
      visibleColumnsOf(page.columns, variables),
      activeFields
    );
    // Against every declaration, not the kept ones: a page declaring an audit column hides it with its own
    // `visible` (the user list's for administrators), and a dropped one must not come back as an option.
    const appended = auditColumnsFor(page.columns, page.metadata);
    const columns = appended.length ? [...kept, ...appended] : kept;
    // Over all of them, appended and declared alike: a page may hide a column of its own at first too
    // (see ColumnBase.hiddenByDefault).
    return { columns, defaultVisibility: defaultVisibilityOf(columns) };
  }, [page.columns, page.metadata, variables, activeFilterKey]);
  const declared = useDeclaredColumns<Row, M>(
    page.metadata,
    declarations.columns
  );
  // The mode read straight from the store, because the columns depend on it and they are an argument
  // of the hook that owns the selection (see useListSelection, which reads the same entry).
  const selectionActive = useEntitySelection(page.entity).active;
  // Prepended rather than declared, and outside useDeclaredColumns: it shows no property of the
  // entity, so there is nothing for a declaration to name and no metadata to derive it from. Only
  // inside the mode — outside it, a column of unticked checkboxes is a column of nothing.
  const columns = useMemo(
    () =>
      page.massUpdate && selectionActive
        ? [selectionColumn<Row>(), ...declared]
        : declared,
    [declared, page.massUpdate, selectionActive]
  );
  // Derived from the same declarations as the columns, so the pinned edge and the order are one
  // statement and cannot drift (see defaultPinningOf). The checkbox column is not in here: it leads
  // the row as a *locked* column, which is a render-time derivation and stays out of the layout the
  // user owns and the backend stores (see withLockedFirst).
  const defaultPinning = useMemo(
    () => defaultPinningOf(declarations.columns),
    [declarations.columns]
  );

  // A view option the statistics slot may switch on (the invoice list's previous-year comparison): a
  // transient boolean that adds an `extended` flag to the list call. Owned here because the slot is
  // declarative and cannot hold state; it survives period stepping (only the filter values change) and
  // resets when the page is left, which is what "on demand" asks for.
  const [previousYearComparison, setPreviousYearComparison] = useState(false);
  // The entry a row click opened in the page's own dialog (see PageDef.rowDialog), null while none is. It is
  // the url's `view` param: a copied link or a reload shows the dialog again, Back closes it.
  const rowDialogUrl = useUrlDialog(ROW_DIALOG_KEYS);
  const rowDialogParam = rowDialogUrl.params.get(ROW_DIALOG_PARAM) ?? "";
  const dialogId = /^[1-9]\d*$/.test(rowDialogParam)
    ? Number(rowDialogParam)
    : null;
  const RowDialog = page.rowDialog;
  const buildFilter = useCallback(
    (base: MagicFilter): MagicFilter =>
      previousYearComparison
        ? {
            ...base,
            extended: { ...base.extended, previousYearComparison: true },
          }
        : base,
    [previousYearComparison]
  );

  const list = useEntityListPage<Row>({
    entity: page.entity,
    queryKey: page.queryKey,
    columns,
    storedState,
    restoredFilter,
    defaultPinning,
    defaultVisibility: declarations.defaultVisibility,
    massUpdateEndpoint: page.massUpdate?.endpoint,
    lockedColumnIds: LOCKED_COLUMN_IDS,
    buildFilter,
    serverPaging: page.serverPaging,
    defaultSort: page.defaultSort,
    transient,
  });
  // The shell's guard has already passed the meta data, so what is left for this one is a right the
  // list call is the first to see refused - withdrawn mid-session, or an entity whose rest class fills
  // no read flag (see useAccessDeniedRedirect).
  const denied = isAccessDenied(list.error);
  useAccessDeniedRedirect(denied);
  const ListActions = page.listActions;
  const GearMenuActions = page.gearMenuActions;
  const ListMenu = page.listMenu;
  const mode = list.selectionMode;
  const table = list.table;
  // Both the shortcut and the bar's button mean the whole result set, which is the set the table's own
  // header checkbox covers as well (the list holds it all on the client).
  const selectAll = useCallback(
    () => table.toggleAllRowsSelected(true),
    [table]
  );
  // The page's second view in place of the table (see PageDef.alternativeView), open while `?tab=` names it.
  // Only on a list of its own: a host with its own view switch or tab bar (`embedded`) owns `?tab=`.
  const alternative = embedded || viewSwitch ? undefined : page.alternativeView;
  const [tab, setTab] = useTabParam(
    "list",
    alternative ? [alternative.id] : []
  );
  const alternativeOpen = !!alternative && tab === alternative.id;
  // The selection acts on the table, so it is off while the second view replaces it.
  useSelectAllShortcut(mode.active && !alternativeOpen, selectAll);
  const selectFirst = useSelectFirst(page.entity, table, list.filter);
  const { values: filterValues } = list.filters;
  const { applyValues } = list;
  const applyFilter = useCallback(
    (
      field: string,
      value: MagicFilterEntryValue | undefined,
      options?: { showList?: boolean }
    ) => {
      const next = { ...filterValues };
      if (value === undefined) delete next[field];
      else next[field] = value;
      applyValues(next);
      if (options?.showList) setTab("list");
    },
    [filterValues, applyValues, setTab]
  );
  const AlternativeView = alternative?.component;

  // After every hook, so the early return doesn't change their order.
  if (denied) {
    return null;
  }

  const content = (
    <ListPageShell
      toolbar={
        <CopyTableProvider
          table={table}
          entity={page.entity}
          filter={list.filter}
        >
          <ListToolbar
            compact={embedded && compact}
            lead={toolbarLead}
            viewSwitch={
              viewSwitch ??
              (alternative && (
                <ViewToggleButton
                  icon={alternative.icon}
                  label={t(alternative.labelKey)}
                  // A call-to-action both ways: the second view is worth a look, and from there the list is
                  // named rather than "back".
                  cta
                  backLabel={t("list")}
                  backIcon={LeftToRightListBulletIcon}
                  pressed={alternativeOpen}
                  onToggle={() => {
                    if (!alternativeOpen && mode.active) mode.leave();
                    setTab(alternativeOpen ? "list" : alternative.id);
                  }}
                />
              ))
            }
            // Through leafKeyOf: a title key may be a namespace as well (`task.title.list` is both the
            // heading and the parent of `task.title.list.select`), and the bare key would throw.
            title={t(leafKeyOf(page.titleKey, t.has))}
            // Through leafKeyOf too: `menu.fibu` is a label and the parent of the finance menu entries.
            category={t(leafKeyOf(page.categoryKey, t.has))}
            searchValue={list.globalFilter}
            onSearchChange={list.setGlobalFilter}
            // Only where this user may add one: without the right the button is left out, as the
            // legacy page leaves the create entry out of its menu (see useEditTargets.canAdd).
            addHref={targets.canAdd ? targets.addHref : undefined}
            experimental={page.experimental}
            selectionActive={mode.active}
            selectionToggle={
              page.massUpdate &&
              !alternativeOpen &&
              updateAccess !== false && (
                <SelectionModeToggle
                  active={mode.active}
                  onToggle={() => (mode.active ? mode.leave() : mode.enter())}
                />
              )
            }
            actions={
              <>
                {ListActions && <ListActions filter={list.filter} />}
                {/* Not on a transient jump: the scripts get the stored filter, which isn't this one. */}
                {!transient && (
                  <ScriptPageButtons target={`list:${page.entity}`} />
                )}
                <CopyOnlyExportMenu />
              </>
            }
            menu={ListMenu && <ListMenu />}
            gearMenu={
              <ListGearMenu entity={page.entity}>
                {GearMenuActions && <GearMenuActions />}
              </ListGearMenu>
            }
            // The result hit the backend's row cap, so it is incomplete — a prominent red warning
            // above the pills, where the user narrows the filter that overflowed. `rowCount` is the cap
            // that was reached (see useMagicFilterQuery.truncated). Beside it the backend's warning about
            // the result (a time sheet filter too vague to list anything), in the same place.
            notice={
              (list.truncated || list.resultWarning) && (
                <>
                  {list.truncated && (
                    <ListTruncationNotice count={list.rowCount} />
                  )}
                  {list.resultWarning && (
                    <ListNotice tone="warning">{list.resultWarning}</ListNotice>
                  )}
                </>
              )
            }
            columnPanel={
              <DataTableColumnPanel
                table={list.table}
                onReset={list.resetColumns}
                className="h-6 rounded-full px-2.5 text-xs"
              />
            }
            filterCount={Object.keys(list.filters.values).length}
            filterPills={
              <FilterPills
                elements={list.filters.elements}
                values={list.filters.values}
                onChange={list.applyValues}
                searchString={list.filter.searchString}
                periodKinds={page.filterPeriodKinds}
                defaultPeriodKind={page.filterDefaultPeriodKind}
                trailing={
                  <FilterFavoritesMenu
                    favorites={list.favorites}
                    className="h-6 gap-1 rounded-full px-2.5 text-xs"
                  />
                }
              />
            }
          />
        </CopyTableProvider>
      }
      banner={page.statistics?.({
        statistics: list.statistics,
        isFetching: list.isFetching,
        // The filter as sent, so a slot can decide whether its view option even applies (the invoice
        // line enables its comparison only for a bounded date range).
        filter: list.filter,
        previousYearComparison,
        setPreviousYearComparison,
        clearFilterField: (field) => {
          const rest = { ...list.filters.values };
          delete rest[field];
          list.applyValues(rest);
        },
      })}
      selectionBar={
        page.massUpdate &&
        !alternativeOpen &&
        mode.active && (
          <ListSelectionSection<Row, M>
            massUpdate={page.massUpdate}
            mode={mode}
            metadata={page.metadata}
            columns={declarations.columns}
            onSelectAll={selectAll}
            onSelectFirst={selectFirst}
          />
        )
      }
    >
      {AlternativeView && alternativeOpen ? (
        <div className="min-h-0 min-w-0 flex-1 overflow-auto">
          <AlternativeView filter={list.filter} applyFilter={applyFilter} />
        </div>
      ) : (
        <DataTable<Row>
          table={list.table}
          columns={columns}
          data={list.data}
          // The list's table is the page's scroll column, so it is what makes the logo row give way.
          collapseLogoOnScroll
          isLoading={list.isLoading}
          isFetching={list.isFetching}
          rowClassName={(row) =>
            deletedRowClass(row) ?? page.rowClassName?.(row)
          }
          // Coming back from the edit page: the backend remembers which entry that was, so the list
          // marks it and brings it into view (see useHighlightedRow).
          highlightRowId={list.highlightRowId}
          highlightScope={page.entity}
          // Leaving the list to look at an entry and coming back returns to the page and the offset it
          // was left with (see useRememberScroll).
          viewScope={page.entity}
          // Only where an entry may be opened at all: without the right there is no handler and no
          // pointer cursor, the way Wicket's list shows a plain label instead of a link (see
          // useEditTargets.canOpen — it is the entity's answer, not the single entry's).
          onRowClick={
            targets.canOpen
              ? (row) => {
                  // A page may divert a row that is not an ordinary editable entry (a liquidity list's
                  // virtual series occurrence) to a route of its own; anything else opens the entry.
                  const to = page.onRowClick?.(row);
                  if (to) navigateInGesture(router, to);
                  else if (RowDialog)
                    rowDialogUrl.open({ [ROW_DIALOG_PARAM]: String(row.id) });
                  else targets.openEntry(row.id);
                }
              : undefined
          }
          // The mode decides what a click means: outside it every click opens the entry, inside it
          // every click selects (`selection` is undefined outside, so nothing of it is wired up).
          selection={mode.selection}
          // Under the table, above the pagination: the colour legend, and the backend's result note
          // where it sent one — for a hand built list that is the red truncation span (see
          // ListResultInfo), the same note the legacy React list shows beneath its table.
          footer={
            <>
              {list.resultInfo && (
                <ListResultInfo
                  info={list.resultInfo}
                  className="border-t px-4 py-2"
                />
              )}
              <TableLegend entries={legendEntries(page)} />
            </>
          }
          className="flex-1"
        />
      )}
      {RowDialog && dialogId !== null && (
        <RowDialog id={dialogId} onClose={rowDialogUrl.close} />
      )}
    </ListPageShell>
  );
  return embedded ? content : <PageShell>{content}</PageShell>;
}
