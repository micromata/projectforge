/**
 * The chapter of the user guide (`site/_docs/userguide.adoc`, the anchors are the same in the German one) that
 * explains a page, by the first segment of its path. Pages not listed here open the guide at its start.
 * `user-guide-anchors.test.ts` checks that every anchor exists in both guides.
 */
export const USER_GUIDE_ANCHORS: Readonly<Record<string, string>> = {
  "2FASetup": "two_factor_authentication",
  access: "structure_element_access",
  address: "address_book",
  addressBook: "address_books",
  apiKeys: "api_keys",
  calendar: "calendar",
  chat: "chat",
  "creditor-invoice": "incoming_invoices",
  datatransfer: "data_transfer",
  "datev-import": "datev_import",
  employee: "hr",
  group: "system_groups",
  invoice: "invoices",
  liquidity: "liquidity_planning_forecast",
  myAccount: "my_account",
  order: "order_book",
  projectWizard: "customer_wizard",
  script: "scripting_in_projectforge",
  task: "structure_elements_in_projectforge_former_tasks",
  taskTree: "structure_elements_in_projectforge_former_tasks",
  taskWizard: "access_wizard",
  teamCal: "team_calendars",
  timesheet: "time_sheets",
  user: "user_rights",
  vacation: "leave",
  vacationAccount: "leave_account",
};

/** The anchor of the chapter explaining the page at this path (without the base path), if there is one. */
export function userGuideAnchor(
  pathname: string | null | undefined
): string | undefined {
  const segment = pathname?.split("/").find((part) => part.length > 0);
  return segment ? USER_GUIDE_ANCHORS[segment] : undefined;
}
