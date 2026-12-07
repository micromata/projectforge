import { test, expect, goto } from "./fixtures/auth";
import { userFormat } from "./fixtures/format";
import {
  createOrderWithPositions,
  createTask,
  markAsDeleted,
  type SeededOrder,
  type SeededTask,
} from "./fixtures/seed";
import { seedSheets } from "./fixtures/timesheet";
import { ORDER_ENTITY } from "../components/features/order/order.page";
import { TIMESHEET_ENTITY } from "../components/features/timesheet/timesheet.page";
import { formatHours } from "../components/shared/hours-dashboard/hours-format";

/**
 * The statistics tab of an order (`?tab=statistics`): the hours booked on its positions' structure elements against
 * the ordered person days, each sheet counted once (by the position of the nearest structure element), and the
 * positions table.
 *
 * Own order, task and sheets, dated in 2099 and deleted afterwards; no list state touched, hence `@parallel`.
 */
test.describe.configure({ timeout: 120_000 });

test.describe("order statistics tab", { tag: "@parallel" }, () => {
  let task: SeededTask;
  let order: SeededOrder;
  const sheetIds: number[] = [];

  test.beforeEach(async ({ loggedInPage: page }) => {
    task = await createTask(page.request);
    // 1 h + 2 h on the sub-element, 1 h on the structure element itself.
    sheetIds.push(...(await seedSheets(page.request, task, "2099-08")));
    order = await createOrderWithPositions(page.request, [
      { taskId: task.id, personDays: 1, netSum: 800 },
      { taskId: task.child.id, personDays: 1, netSum: 800 },
    ]);
  });

  test.afterEach(async ({ loggedInPage: page }) => {
    for (const id of sheetIds.splice(0)) {
      await markAsDeleted(page.request, TIMESHEET_ENTITY, id);
    }
    await markAsDeleted(page.request, ORDER_ENTITY, order.id);
  });

  test("shows the positions' hours against the ordered person days", async ({
    loggedInPage: page,
  }) => {
    const { t, context } = await userFormat(page);
    await goto(page, `/order/${order.id}?tab=statistics`);
    const booked = page
      .locator("[data-slot=card][data-size=sm]")
      .filter({ hasText: t("hoursDashboard.booked") });
    await expect(booked).toContainText(formatHours(4 * 3_600_000, context, 1), {
      timeout: 30_000,
    });
    await expect(
      page.getByText(t("hoursDashboard.burnUp"), { exact: true })
    ).toBeVisible();
    // Position 1 gets the hour on the structure element itself, position 2 the 3 h of its sub-element.
    const positions = page.getByRole("row");
    await expect(
      positions.filter({ hasText: `${order.title} #1` })
    ).toContainText(formatHours(3_600_000, context));
    await expect(
      positions.filter({ hasText: `${order.title} #2` })
    ).toContainText(formatHours(3 * 3_600_000, context));
  });
});
