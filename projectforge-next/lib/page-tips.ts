import {
  AttachmentIcon,
  Bookmark01Icon,
  Calculator01Icon,
  Calendar01Icon,
  Calendar03Icon,
  CallIcon,
  ChartLineData01Icon,
  Chatting01Icon,
  CheckListIcon,
  Clock01Icon,
  Contact01Icon,
  Copy01Icon,
  Cursor01Icon,
  FavouriteIcon,
  FilterIcon,
  FolderTreeIcon,
  IdIcon,
  Image01Icon,
  Key01Icon,
  KeyboardIcon,
  LayoutTable01Icon,
  Logout01Icon,
  Menu01Icon,
  Note01Icon,
  PlusSignIcon,
  RepeatIcon,
  Resize01Icon,
  Search01Icon,
  SmartPhone01Icon,
  SmileIcon,
  SortingAZ01Icon,
  SourceCodeIcon,
  TableIcon,
  TextIcon,
  Timer02Icon,
  UserMultipleIcon,
  UserSearch01Icon,
} from "@hugeicons/core-free-icons";

/**
 * Tips on features that can't be seen at a glance (shortcuts, input tricks, things behind an icon), shown by
 * [PageTips] beside the title of a page, one card each. The same tips, by area, are the chapter "Tips and
 * tricks" of the user guide (`[[tips]]`, its sections are the `anchor`s); `page-tips.test.ts` checks texts and
 * anchors.
 *
 * The keys are spelled out (`titleKey: "tips.…"`), so that the scan of the i18n generator finds them.
 */

/** Where the bulb sits: the title of a list, of an edit form, or of any other page. */
export type TipContext = "list" | "edit" | "page";

export interface Tip {
  titleKey: string;
  textKey: string;
  /** Shown large on the card. */
  icon: typeof KeyboardIcon;
  /** The section of the chapter "Tips and tricks" of the user guide. */
  anchor: string;
  /**
   * For a feature not everybody has: the id of its main menu entry (`MenuItemDefId`). The tip is shown only to users
   * whose menu has it, the rule the feature itself follows (rights or groups, or a feature switched off by the admin).
   */
  menuId?: string;
}

/** Every tip once, by its id (remembered as read in the browser, so stable). */
export const TIPS = {
  "global.menu": {
    titleKey: "tips.global.menu.title",
    textKey: "tips.global.menu.text",
    icon: Menu01Icon,
    anchor: "tips_everywhere",
  },
  "global.costSearch": {
    titleKey: "tips.global.costSearch.title",
    textKey: "tips.global.costSearch.text",
    icon: Search01Icon,
    anchor: "tips_everywhere",
    menuId: "COST_SEARCH",
  },
  "timesheet.timer": {
    titleKey: "tips.timesheet.timer.title",
    textKey: "tips.timesheet.timer.text",
    icon: Timer02Icon,
    anchor: "tips_everywhere",
    // No rights rule: gone only when the time sheets are switched off (TimesheetTimerButton, useFeatureEnabled).
    menuId: "TIMESHEET_LIST",
  },
  "list.newEntry": {
    titleKey: "tips.list.newEntry.title",
    textKey: "tips.list.newEntry.text",
    icon: PlusSignIcon,
    anchor: "tips_lists",
  },
  "list.sort": {
    titleKey: "tips.list.sort.title",
    textKey: "tips.list.sort.text",
    icon: SortingAZ01Icon,
    anchor: "tips_lists",
  },
  "list.columns": {
    titleKey: "tips.list.columns.title",
    textKey: "tips.list.columns.text",
    icon: LayoutTable01Icon,
    anchor: "tips_lists",
  },
  "list.copyTable": {
    titleKey: "tips.list.copyTable.title",
    textKey: "tips.list.copyTable.text",
    icon: TableIcon,
    anchor: "tips_lists",
  },
  "list.selectAll": {
    titleKey: "tips.list.selectAll.title",
    textKey: "tips.list.selectAll.text",
    icon: CheckListIcon,
    anchor: "tips_lists",
  },
  "list.filterApply": {
    titleKey: "tips.list.filterApply.title",
    textKey: "tips.list.filterApply.text",
    icon: FilterIcon,
    anchor: "tips_lists",
  },
  "list.memory": {
    titleKey: "tips.list.memory.title",
    textKey: "tips.list.memory.text",
    icon: Bookmark01Icon,
    anchor: "tips_lists",
  },
  "edit.submit": {
    titleKey: "tips.edit.submit.title",
    textKey: "tips.edit.submit.text",
    icon: KeyboardIcon,
    anchor: "tips_forms",
  },
  "edit.date": {
    titleKey: "tips.edit.date.title",
    textKey: "tips.edit.date.text",
    icon: Calendar01Icon,
    anchor: "tips_forms",
  },
  "edit.time": {
    titleKey: "tips.edit.time.title",
    textKey: "tips.edit.time.text",
    icon: Clock01Icon,
    anchor: "tips_forms",
  },
  "edit.typeToOpen": {
    titleKey: "tips.edit.typeToOpen.title",
    textKey: "tips.edit.typeToOpen.text",
    icon: TextIcon,
    anchor: "tips_forms",
  },
  "edit.chips": {
    titleKey: "tips.edit.chips.title",
    textKey: "tips.edit.chips.text",
    icon: Copy01Icon,
    anchor: "tips_forms",
  },
  "edit.selectMe": {
    titleKey: "tips.edit.selectMe.title",
    textKey: "tips.edit.selectMe.text",
    icon: SmileIcon,
    anchor: "tips_forms",
  },
  "attachments.drop": {
    titleKey: "tips.attachments.drop.title",
    textKey: "tips.attachments.drop.text",
    icon: AttachmentIcon,
    anchor: "tips_forms",
  },
  "calendar.allDay": {
    titleKey: "tips.calendar.allDay.title",
    textKey: "tips.calendar.allDay.text",
    icon: Resize01Icon,
    anchor: "tips_calendar_and_time_sheets",
  },
  "calendar.availability": {
    titleKey: "tips.calendar.availability.title",
    textKey: "tips.calendar.availability.text",
    icon: UserSearch01Icon,
    anchor: "tips_calendar_and_time_sheets",
  },
  "calendar.touch": {
    titleKey: "tips.calendar.touch.title",
    textKey: "tips.calendar.touch.text",
    icon: SmartPhone01Icon,
    anchor: "tips_calendar_and_time_sheets",
  },
  "calendar.favorite": {
    titleKey: "tips.calendar.favorite.title",
    textKey: "tips.calendar.favorite.text",
    icon: FavouriteIcon,
    anchor: "tips_calendar_and_time_sheets",
  },
  "timesheet.duration": {
    titleKey: "tips.timesheet.duration.title",
    textKey: "tips.timesheet.duration.text",
    icon: Clock01Icon,
    anchor: "tips_calendar_and_time_sheets",
  },
  "timesheet.recent": {
    titleKey: "tips.timesheet.recent.title",
    textKey: "tips.timesheet.recent.text",
    icon: RepeatIcon,
    anchor: "tips_calendar_and_time_sheets",
  },
  "timesheet.taskPath": {
    titleKey: "tips.timesheet.taskPath.title",
    textKey: "tips.timesheet.taskPath.text",
    icon: FolderTreeIcon,
    anchor: "tips_calendar_and_time_sheets",
  },
  "taskTree.keyboard": {
    titleKey: "tips.taskTree.keyboard.title",
    textKey: "tips.taskTree.keyboard.text",
    icon: KeyboardIcon,
    anchor: "tips_calendar_and_time_sheets",
  },
  "taskTree.click": {
    titleKey: "tips.taskTree.click.title",
    textKey: "tips.taskTree.click.text",
    icon: Cursor01Icon,
    anchor: "tips_calendar_and_time_sheets",
  },
  "vacation.overlap": {
    titleKey: "tips.vacation.overlap.title",
    textKey: "tips.vacation.overlap.text",
    icon: UserMultipleIcon,
    anchor: "tips_leave",
  },
  "vacation.teamCalendar": {
    titleKey: "tips.vacation.teamCalendar.title",
    textKey: "tips.vacation.teamCalendar.text",
    icon: Calendar03Icon,
    anchor: "tips_leave",
  },
  "vacationExport.period": {
    titleKey: "tips.vacationExport.period.title",
    textKey: "tips.vacationExport.period.text",
    icon: Bookmark01Icon,
    anchor: "tips_leave",
  },
  "address.parser": {
    titleKey: "tips.address.parser.title",
    textKey: "tips.address.parser.text",
    icon: Note01Icon,
    anchor: "tips_address_book_and_chat",
  },
  "address.duplicates": {
    titleKey: "tips.address.duplicates.title",
    textKey: "tips.address.duplicates.text",
    icon: Contact01Icon,
    anchor: "tips_address_book_and_chat",
  },
  "address.phone": {
    titleKey: "tips.address.phone.title",
    textKey: "tips.address.phone.text",
    icon: CallIcon,
    anchor: "tips_address_book_and_chat",
  },
  "address.vcf": {
    titleKey: "tips.address.vcf.title",
    textKey: "tips.address.vcf.text",
    icon: Contact01Icon,
    anchor: "tips_address_book_and_chat",
  },
  "address.businessCards": {
    titleKey: "tips.address.businessCards.title",
    textKey: "tips.address.businessCards.text",
    icon: IdIcon,
    anchor: "tips_address_book_and_chat",
  },
  "chat.newLine": {
    titleKey: "tips.chat.newLine.title",
    textKey: "tips.chat.newLine.text",
    icon: KeyboardIcon,
    anchor: "tips_address_book_and_chat",
  },
  "chat.markdown": {
    titleKey: "tips.chat.markdown.title",
    textKey: "tips.chat.markdown.text",
    icon: SourceCodeIcon,
    anchor: "tips_address_book_and_chat",
  },
  "chat.drafts": {
    titleKey: "tips.chat.drafts.title",
    textKey: "tips.chat.drafts.text",
    icon: Note01Icon,
    anchor: "tips_address_book_and_chat",
  },
  "chat.lightbox": {
    titleKey: "tips.chat.lightbox.title",
    textKey: "tips.chat.lightbox.text",
    icon: Image01Icon,
    anchor: "tips_address_book_and_chat",
  },
  "datatransfer.chat": {
    titleKey: "tips.datatransfer.chat.title",
    textKey: "tips.datatransfer.chat.text",
    icon: Chatting01Icon,
    anchor: "tips_address_book_and_chat",
  },
  "order.calculator": {
    titleKey: "tips.order.calculator.title",
    textKey: "tips.order.calculator.text",
    icon: Calculator01Icon,
    anchor: "tips_finance",
  },
  "invoice.kostCopy": {
    titleKey: "tips.invoice.kostCopy.title",
    textKey: "tips.invoice.kostCopy.text",
    icon: Copy01Icon,
    anchor: "tips_finance",
  },
  "invoice.comparison": {
    titleKey: "tips.invoice.comparison.title",
    textKey: "tips.invoice.comparison.text",
    icon: ChartLineData01Icon,
    anchor: "tips_finance",
  },
  "myAccount.tokens": {
    titleKey: "tips.myAccount.tokens.title",
    textKey: "tips.myAccount.tokens.text",
    icon: Key01Icon,
    anchor: "tips_my_account",
  },
  "myAccount.apps": {
    titleKey: "tips.myAccount.apps.title",
    textKey: "tips.myAccount.apps.text",
    icon: Logout01Icon,
    anchor: "tips_my_account",
  },
} satisfies Record<string, Tip>;

export type TipId = keyof typeof TIPS;

/** A tip on a page, optionally only in one context (a tip of the form not on the list of the same page). */
export type TipPlacement = TipId | { id: TipId; context: TipContext };

/** The tips of a page, by the first segment of its path. */
export const PAGE_TIPS: Readonly<Record<string, readonly TipPlacement[]>> = {
  calendar: [
    "calendar.allDay",
    "calendar.availability",
    "timesheet.timer",
    "calendar.touch",
    "calendar.favorite",
  ],
  timesheet: [
    { id: "timesheet.duration", context: "edit" },
    { id: "timesheet.recent", context: "edit" },
    { id: "timesheet.taskPath", context: "edit" },
    { id: "timesheet.timer", context: "list" },
  ],
  taskTree: ["taskTree.keyboard", "taskTree.click"],
  vacation: [
    { id: "vacation.overlap", context: "edit" },
    { id: "calendar.availability", context: "list" },
    { id: "vacation.teamCalendar", context: "list" },
  ],
  vacationExport: ["vacationExport.period"],
  address: [
    { id: "address.parser", context: "edit" },
    { id: "address.duplicates", context: "edit" },
    { id: "address.phone", context: "list" },
    { id: "address.vcf", context: "list" },
    { id: "address.businessCards", context: "list" },
  ],
  chat: ["chat.newLine", "chat.markdown", "chat.drafts", "chat.lightbox"],
  datatransfer: ["datatransfer.chat", "attachments.drop"],
  order: [
    { id: "order.calculator", context: "edit" },
    { id: "attachments.drop", context: "edit" },
  ],
  invoice: [
    { id: "invoice.comparison", context: "list" },
    { id: "invoice.kostCopy", context: "edit" },
    { id: "attachments.drop", context: "edit" },
  ],
  "creditor-invoice": [
    { id: "invoice.comparison", context: "list" },
    { id: "invoice.kostCopy", context: "edit" },
    { id: "attachments.drop", context: "edit" },
  ],
  myAccount: ["myAccount.tokens", "myAccount.apps"],
};

/** The general tips of every list, or every edit form (behind the link below the page's own tips). */
export const CONTEXT_TIPS: Readonly<Record<TipContext, readonly TipId[]>> = {
  list: [
    "list.newEntry",
    "list.sort",
    "list.columns",
    "list.copyTable",
    "list.selectAll",
    "list.filterApply",
    "list.memory",
  ],
  edit: [
    "edit.submit",
    "edit.date",
    "edit.time",
    "edit.typeToOpen",
    "edit.chips",
    "edit.selectMe",
  ],
  page: [],
};

/** The tips of every page, a set of their own: the menu and the cost search work everywhere. */
export const GLOBAL_TIPS: readonly TipId[] = [
  "global.menu",
  "global.costSearch",
];

export type PageTip = Tip & { id: TipId };

/**
 * The tips at a path, in three sets, each of its own cards: the page's own, those of every list or every edit form
 * (`general`), and the global ones (menu, cost search).
 */
export interface PageTipSets {
  own: PageTip[];
  general: PageTip[];
  global: PageTip[];
}

const toTips = (
  ids: Iterable<TipId>,
  menuIds: ReadonlySet<string> | null
): PageTip[] =>
  [...ids]
    .map((id): PageTip => ({ id, ...TIPS[id] }))
    .filter((tip) => !tip.menuId || menuIds?.has(tip.menuId) === true);

/**
 * The tips at this path (without the base path) in this context: the page's own (shown first), those of every list
 * or edit form, and the global ones (both behind a link, the same on every page). Each tip once, in the first set
 * that has it. A tip of a feature (`menuId`) only if `menuIds`, the ids of
 * the user's main menu, have it (none while it loads).
 */
export function pageTips(
  pathname: string | null | undefined,
  context: TipContext,
  menuIds: ReadonlySet<string> | null
): PageTipSets {
  const segment = pathname?.split("/").find((part) => part.length > 0);
  const placements = (segment ? PAGE_TIPS[segment] : undefined) ?? [];
  const own = new Set(
    placements.flatMap((placement) =>
      typeof placement === "string"
        ? [placement]
        : placement.context === context
          ? [placement.id]
          : []
    )
  );
  const general = new Set(CONTEXT_TIPS[context].filter((id) => !own.has(id)));
  const global = GLOBAL_TIPS.filter((id) => !own.has(id) && !general.has(id));
  return {
    own: toTips(own, menuIds),
    general: toTips(general, menuIds),
    global: toTips(global, menuIds),
  };
}
