import { ChartBarLineIcon } from "@hugeicons/core-free-icons";
import { TIMESHEET_METADATA } from "@/lib/metadata/timesheet.generated";
import { TIMESHEET_STATISTICS_TAB } from "@/lib/timesheet-links";
import { definePage } from "@/lib/page-def/define-page";
import { JiraLinkedText } from "@/components/shared/jira/jira-linked-text";
import { makeJiraFieldLinks } from "@/components/shared/jira/jira-field-links";
import { TimesheetListActions } from "./timesheet-list-actions";
import { TimesheetStatisticsLine } from "./timesheet-statistics-line";
import { TimesheetDashboard } from "./dashboard/timesheet-dashboard";
import { TimesheetAcceptancePill } from "./timesheet-acceptance-pill";
import type { TimesheetStatistics } from "./timesheet-statistics";
import { AiNoteFooter } from "./edit/sections/ai-note-footer";
import { TaskKost2Section } from "./edit/sections/task-kost2-section";
import { DayRangeSection } from "./edit/sections/day-range-section";
import { LocationField } from "./edit/sections/location-field";
import { ReferenceField } from "./edit/sections/reference-field";
import { TagField } from "./edit/sections/tag-field";
import { AcceptanceField } from "./edit/sections/acceptance-field";
import { TemplatesRecentBar } from "./edit/sections/templates-recent-bar";
import {
  timesheetEditSchema,
  TIMESHEET_EDIT_FIELDS,
  type TimesheetEditValues,
} from "./edit/timesheet-edit-schema";
import {
  emptyTimesheetValues,
  toFormValues,
} from "./edit/timesheet-edit-values";
import type { EntityRefDto, TimesheetDetail, TimesheetListRow } from "./types";

/** REST category of a time sheet — the entity name every shared hook is parameterised with. */
export const TIMESHEET_ENTITY = "timesheet";
/** React Query key of the list, so a write from the edit page refreshes it once the list is built. */
export const TIMESHEET_LIST_QUERY_KEY = ["timesheet"] as const;
/**
 * Where the preset reads from (see TimesheetEntityRest.newBaseDTO): the calendar's slot select passes the
 * period, user and first hour; the task form's "add a time sheet" cross-link passes `taskId` to preset the
 * task (see timesheetAddHref).
 */
const NEW_ENTRY_PARAMS = [
  "startDate",
  "endDate",
  "userId",
  "firstHour",
  "taskId",
  // What a stopped timer fills in besides the period (TimesheetEntityRest.newBaseDTO).
  "kost2Id",
  "description",
  "location",
  "reference",
  "tag",
] as const;

/** JIRA issue links below the two free-text fields, as Wicket's `addJIRAField` shows them. */
const DescriptionJiraLinks = makeJiraFieldLinks("description");
const ReferenceJiraLinks = makeJiraFieldLinks("reference");

/**
 * The whole time sheet page as data (see lib/page-def/types.ts).
 *
 * The list is live and routed at `next/timesheet` (`MenuItemDefId.TIMESHEET_LIST` resolves there via
 * `listUrl`): the filter toggles withoutSubTasks/onlyBillable, the summed-duration + AI-share footer
 * (`statistics`), the Excel/PDF/ics exports (`listActions`) and the mass update (`massUpdate`) match the
 * legacy list. Its Vorlagen (templates) live on the edit page, not the list — the templates/recent bar
 * the calendar's edit form carries (see `editBanner` below), so nothing of the legacy list is left behind.
 *
 * The edit page the calendar opens (see toTimesheetRoute). Its fields follow
 * the legacy form — the task and its cost unit, the period, the
 * texts — with the templates/recent bar above them and the AI-time-savings block only where the
 * installation tracks it (`timeSavingsByAIEnabled`).
 */
export const TIMESHEET_PAGE = definePage<
  TimesheetListRow,
  TimesheetEditValues,
  TimesheetDetail,
  typeof TIMESHEET_METADATA
>({
  entity: TIMESHEET_ENTITY,
  metadata: TIMESHEET_METADATA,
  route: "/timesheet",
  queryKey: TIMESHEET_LIST_QUERY_KEY,
  // Served one page at a time (POST listPage): the list sorts on DB columns (the duration on the cached id
  // list, see computedSortProperties) and its onlyBillable option is a CustomResultFilter that runs inside the
  // query pipeline, so the page slice is a faithful window on the whole result. The summed-duration + AI-share footer comes from the
  // aggregate hook over the full id list (see TimesheetEntityRest.aggregate, PageDef.serverPaging).
  serverPaging: true,
  // The period filter pages a week at a time as well — a sheet is read by its week (the list's KW
  // column), so "Woche" leads the arts before the calendar month, the terms and "Jahr bis heute"
  // (see FilterPeriodKindsProvider; the default omits the week).
  filterPeriodKinds: [
    "week",
    "month",
    "termThreeMonths",
    "termYear",
    "yearToDate",
  ],
  // Project management > Time sheets (MenuItemDefId.TIMESHEET_LIST under projectManagementMenu).
  categoryKey: "menu.projectmanagement",
  titleKey: "menu.timesheetList",
  // Newest first, as the Wicket list opens (`createDataTable(..., "startTime", DESCENDING)`).
  defaultSort: { id: "startTime", desc: true },
  // The fields that identify a sheet, in the order the legacy list showed them.
  columns: [
    // Both are entity references the row carries as `{ id, displayName }`, not a plain value, so each
    // names the string it shows rather than letting the default cell stringify the object. The sort id
    // stays the field name, which is what the backend orders the server-side pages by. No database column
    // holds the user's full name, so ordering by the `user` association directly would sort by its foreign
    // key; the backend expands a `user` sort into the name columns (firstname, lastname, username) for any
    // entity with a user column (MagicFilterProcessor.expandSortProperty), matching the displayed name.
    {
      name: "user",
      size: 140,
      cell: ({ row }) => row.original.user?.displayName ?? null,
    },
    // The customer and project of the sheet's cost unit, as the Wicket list shows them beside the user —
    // only where cost accounting is configured, like the cost unit column below. The plain names
    // (Timesheet.copyFrom4ListRow), sorted server-side by the same paths the Wicket columns sort by.
    {
      id: "kost2.projekt.kunde.name",
      labelKey: "fibu.kunde._",
      accessor: (row) => row.kost2?.project?.customer?.name ?? "",
      size: 160,
      filterKind: null,
      visible: ({ variables }) => variables?.kost2Configured === true,
    },
    {
      id: "kost2.projekt.name",
      labelKey: "fibu.projekt._",
      accessor: (row) => row.kost2?.project?.name ?? "",
      size: 160,
      filterKind: null,
      visible: ({ variables }) => variables?.kost2Configured === true,
    },
    // The cost unit, shown only where cost accounting is configured — the Wicket column the list gates on
    // `Configuration.isCostConfigured` (the `kost2Configured` list variable, see
    // TimesheetEntityRest.addVariablesForListPage). Its formatted number is the label ("5.100.01.02"), the
    // description the tooltip. No database column holds the formatted number, so ordering by the `kost2`
    // association directly would sort by its foreign key; the backend expands a `kost2` sort into the
    // number's real parts for any entity with a cost-unit column (MagicFilterProcessor.expandSortProperty),
    // which sorts the same way the number reads.
    {
      name: "kost2",
      size: 110,
      filterKind: null,
      visible: ({ variables }) => variables?.kost2Configured === true,
      cell: ({ row }) =>
        row.original.kost2?.formattedNumber ??
        row.original.kost2?.displayName ??
        null,
      tooltip: (row) => row.kost2?.description ?? undefined,
    },
    {
      name: "task",
      size: 240,
      // The plain task title (the backend drops the "(#id)" of its display name), with the path to the
      // root as the tooltip — the Wicket column shows exactly this (`TaskPropertyColumn`). A sheet booked by
      // a grant proposed without the right to grant is marked as to be accepted (see TimesheetAcceptancePill).
      cell: ({ row }) => (
        <span className="inline-flex flex-wrap items-center gap-1.5">
          <span className="font-medium">
            {row.original.task?.title ?? row.original.task?.displayName ?? null}
          </span>
          {row.original.acceptance && <TimesheetAcceptancePill />}
        </span>
      ),
      tooltip: (row) => row.task?.path ?? undefined,
    },
    // The week of the year and the day-of-week name of the sheet's start, both pre-formatted by the
    // backend (see TimesheetListRow) — the two narrow Wicket columns. Both sort by the start (the backend
    // maps their ids onto `startTime`, TimesheetEntityRest.postProcessMagicFilter) and offer no filter.
    {
      id: "weekOfYear",
      labelKey: "calendar.weekOfYearShortLabel",
      accessor: (row) => row.weekOfYear ?? "",
      size: 50,
      filterKind: null,
    },
    {
      id: "dayName",
      labelKey: "calendar.dayOfWeekShortLabel",
      accessor: (row) => row.dayName ?? "",
      size: 50,
      filterKind: null,
    },
    // The whole booked span as one "date fromTime-toTime" column, as the Wicket list shows it instead of
    // separate start/stop columns — pre-formatted by the backend. Its id is `startTime` so the header
    // sorts the server-side pages by the start (the legacy column's `sortField`); the period filter is a
    // filter of its own (see TimesheetEntityRest), so this column offers none.
    {
      id: "startTime",
      labelKey: "timePeriod",
      accessor: (row) => row.formattedTimePeriod ?? "",
      size: 170,
      filterKind: null,
      // Tabular figures so every digit has the same width: the fixed-format date then lines up column for
      // column down the list and the start/end times sit flush under each other, which a proportional font
      // (narrow "1", wide "0") would jitter row to row.
      className: "tabular-nums",
    },
    // The duration, pre-formatted as "h:mm" (with days where the working-day config splits them). The DO
    // computes it, so the backend sorts it after loading (TimesheetEntityRest.computedSortProperties); no
    // filter.
    {
      id: "duration",
      labelKey: "timesheet.duration",
      accessor: (row) => row.formattedDuration ?? "",
      size: 70,
      align: "right",
      filterKind: null,
      // Same tabular figures as the period, so the "h:mm" values align on the colon down the column.
      className: "tabular-nums",
    },
    // The share of time saved by AI, only where the installation tracks it (the `timeSavingsByAIEnabled`
    // list variable) — the Wicket column gated on `baseDao.timeSavingsByAIEnabled`. Pre-formatted
    // ("1:30h, 25%"); nothing single-property backs it, so it neither sorts nor filters.
    {
      id: "aiTimeSavings",
      labelKey: "timesheet.ai.timeSavedByAI",
      accessor: (row) => row.aiTimeSavings ?? "",
      size: 90,
      sortable: false,
      filterKind: null,
      visible: ({ variables }) => variables?.timeSavingsByAIEnabled === true,
    },
    { name: "location", size: 140 },
    // Both free-text fields can carry JIRA issue keys; linked as in the Wicket list, which links the
    // description column (`JiraUtils.linkJiraIssues`) — here the reference too, since it commonly holds
    // ticket numbers (see JiraLinkedText).
    // Offered but off until switched on in the column panel — the reference is a niche column most readers
    // do not need on screen.
    {
      name: "reference",
      size: 140,
      hiddenByDefault: true,
      cell: ({ row, table }) => (
        <JiraLinkedText
          text={row.original.reference}
          highlight={table.options.meta?.highlight}
        />
      ),
    },
    // The tag, shown only where any tag is configured — the Wicket column gated on a non-empty tag list
    // (the `tagsConfigured` list variable, see TimesheetEntityRest.addVariablesForListPage). Off by default
    // like the reference; the two gates compose — the column exists only where tags are configured, and
    // even then starts hidden until the user switches it on.
    {
      name: "tag",
      size: 100,
      hiddenByDefault: true,
      visible: ({ variables }) => variables?.tagsConfigured === true,
    },
    {
      name: "description",
      size: 320,
      wrap: true,
      cell: ({ row, table }) => (
        <JiraLinkedText
          text={row.original.description}
          highlight={table.options.meta?.highlight}
        />
      ),
    },
  ],
  // The list's footer between the toolbar and the table: the summed duration and, where the installation
  // tracks it, the AI share — the two numbers the legacy list shows (TimesheetEntityRest.postProcessResultSet).
  // The cast is where the untyped `ResultSet.statistics` becomes what the rest class sends (see
  // PageDef.statistics for why this is the place for it).
  statistics: ({ statistics, isFetching }) => (
    <TimesheetStatisticsLine
      statistics={statistics as TimesheetStatistics | undefined}
      isFetching={isFetching}
    />
  ),
  // The list's exports, in the toolbar: the filtered sheets as Excel or PDF, and the ics subscription url
  // (see TimesheetListActions). The PDF is built with OpenPDF in the backend now, no longer the wicket FOP.
  listActions: TimesheetListActions,
  // The statistics of the filtered sheets in place of the table: hours per person, over time, per sub task, the
  // budget of a filtered task (see TimesheetDashboard, TimesheetEntityRest.dashboard).
  alternativeView: {
    id: TIMESHEET_STATISTICS_TAB,
    labelKey: "timesheet.dashboard.title",
    icon: ChartBarLineIcon,
    component: TimesheetDashboard,
  },
  // "Mehrfachauswahl" — the legacy list's mass select and update, backed by TimesheetMassUpdateRest
  // (mounted under `timesheetSelected`, the entity's own name + URL_SUFFIX_SELECTED, not `${entity}Selected`).
  // The selection column and mode toggle appear only for a user with update access; the mass-update form
  // itself is the backend's UILayout, rendered by the generic MassUpdatePage under the route below.
  massUpdate: {
    endpoint: "timesheetSelected",
    route: "/timesheet/mass-update",
    // The same summed-duration / AI-savings line the list footer shows, over the selected sheets — fed by
    // the typed statistics the backend attaches to the mass-update meta (TimesheetMassUpdateRest
    // .getStatisticsData). Reuses the list's statistics-line component so both read identically.
    statisticsLine: ({ statistics }) => (
      <TimesheetStatisticsLine
        statistics={statistics as TimesheetStatistics | undefined}
      />
    ),
  },
  edit: {
    schema: timesheetEditSchema,
    fieldNames: TIMESHEET_EDIT_FIELDS,
    defaultValues: emptyTimesheetValues,
    toFormValues,
    // The task the sheet is booked on, and the live one once another is picked — so the heading follows
    // the select. Its `title` is the task's plain name, without the "(#id)" the backend appends to
    // `displayName` to keep it unique in a flat list; the picker already stores that plain name (see
    // TaskSelectField), so the fallback covers a freshly picked task too.
    title: (timesheet, values) => {
      const task = (values.task ?? timesheet.task) as EntityRefDto | null;
      return task?.title ?? task?.displayName ?? "";
    },
    newTitleKey: "timesheet.title.add",
    savedMessageKey: "message.successfullChanged",
    // A new sheet opens in its description (the "Tätigkeitsbericht"), not in the first text control the
    // form happens to have (the location) — that report is what the user came to write, and the task and
    // period are usually preset from the calendar slot or a template (see useFocusFirstField).
    autoFocus: "description",
    newEntryParams: NEW_ENTRY_PARAMS,
    // Offer the clone, as Wicket does (TimesheetEntityRest.cloneSupport = AUTOSAVE). The button saves a
    // copy of the sheet on screen straight away (`/clone`, honouring AUTOSAVE) rather than opening it
    // as a new entry: a sheet dragged onto another day and cloned persists there in one step, and the
    // dialog closes back onto the calendar. Where the copy overlaps another sheet the backend can't
    // save it and the form is simply left standing to adjust (see runClone / cloneAndSaveEntity).
    clone: "autosave",
    // A sheet booked by a grant proposed without the right to grant is accepted by its save, if the project
    // management ticks it (see AcceptanceField): routed to `TimesheetEntityRest.accept` then.
    actions: ["accept"],
    submitAction: (values) => (values.acceptOnSave ? "accept" : undefined),
    // "Als Termin bearbeiten" — build a calendar event from this sheet's span and texts and open it as a
    // new event (TimesheetEntityRest.switch2CalendarEvent → TeamEventEntityRest.cloneFromTimesheet). The
    // team event is named, not imported, so the two features don't depend on each other in a circle.
    convert: {
      action: "switch2CalendarEvent",
      targetEntity: "teamEvent",
      targetRoute: "/teamEvent",
      labelKey: "plugins.teamcal.switchToTeamEventButton",
      // Nothing is converted: a new event is opened, and a stored sheet stays as it is.
      tooltipKey: "plugins.teamcal.switchToTeamEventButton.tooltip",
    },
    // Save and cancel come back to the calendar by default: the calendar opens the form without a
    // `?returnTo=` (see toTimesheetRoute), and so do the task's "add time sheet" links. The list names
    // itself (useEditTargets), as Wicket's TimesheetEditPage returned to TimesheetListPage. The IHK report
    // opens a time sheet lacking its description and wants it back.
    returnTargets: [
      { route: "/calendar", labelKey: "menu.calendar" },
      { route: "/timesheet", labelKey: "menu.timesheetList" },
      { route: "/ihk", labelKey: "plugins.ihk.title" },
    ],
    // The templates/recent bar sits above the sections and stays visible while the user scrolls — the
    // legacy form's `timesheet.edit.templatesAndRecent` widget, which is not a field of any section.
    editBanner: TemplatesRecentBar,
    // Below the form: the configured AI-time-savings note the legacy UILayout put in
    // `layoutBelowActions`, shown only where the installation tracks AI savings and a text is
    // configured (see AiNoteFooter, TimesheetEntityRest.timeSavingsByAINote).
    editFooter: AiNoteFooter,
    sections: [
      {
        id: "general",
        titleKey: "timesheet",
        fields: [
          // Shown only for a sheet to be accepted (see AcceptanceField).
          { custom: AcceptanceField, span: 3 },
          // Task, its cost unit and the task's consumption in one block — the task decides the other two
          // (see TaskKost2Section). A full row, so its own three columns line up with the grid's.
          { custom: TaskKost2Section, span: 3 },
          // User, start, stop and the duration between them — who and when on one line (see
          // DayRangeSection, which declares the user field for that reason).
          { custom: DayRangeSection, span: 3 },
          { custom: LocationField },
          // A select of the configured tags, rendered only where any are configured (see TagField).
          { custom: TagField },
          { custom: ReferenceField },
          { custom: ReferenceJiraLinks },
          { name: "description", rows: 5, span: 3, jiraHint: true },
          { custom: DescriptionJiraLinks, span: 3 },
        ],
      },
      {
        id: "ai",
        // "Time savings AI" — the heading the legacy form gave the block (`timesheet.ai.timeSavedByAI`).
        titleKey: "timesheet.ai.timeSavedByAI",
        // Only where the installation tracks AI time savings, the backend's answer on the loaded (and on
        // a new) entry — the form has no UILayout to leave the fields out of (see TimesheetDetail).
        visible: ({ data }) => data?.timeSavingsByAIEnabled === true,
        fields: [
          { name: "timeSavedByAI" },
          { name: "timeSavedByAIUnit" },
          { name: "timeSavedByAIDescription" },
        ],
      },
    ],
  },
});
