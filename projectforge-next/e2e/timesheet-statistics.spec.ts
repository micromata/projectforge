import { test, expect, goto } from "./fixtures/auth";
import { userFormat } from "./fixtures/format";
import { narrowToSeeded, resetTreeState } from "./fixtures/task-tree";
import { createTask, markAsDeleted, type SeededTask } from "./fixtures/seed";
import { escapeRegExp, seedSheets } from "./fixtures/timesheet";
import { TIMESHEET_ENTITY } from "../components/features/timesheet/timesheet.page";
import { formatHours } from "../components/shared/hours-dashboard/hours-format";

/**
 * The statistics view of the time sheet list (`?tab=statistics`): the sheets of the list's filter aggregated —
 * the booked hours, the hours per sub-element of the filtered structure element — and a click on a sub-element
 * narrowing the filter to it.
 *
 * Opened by the task jump (`?taskId=`), whose filter is transient: no stored list state is read or written, hence
 * `@parallel`. The sheets are dated far in the future on a task of the run's own and deleted afterwards.
 */
test.describe.configure({ timeout: 120_000 });

test.describe("timesheet statistics", { tag: "@parallel" }, () => {
  let task: SeededTask;
  const sheetIds: number[] = [];

  test.beforeEach(async ({ loggedInPage: page }) => {
    task = await createTask(page.request);
    sheetIds.push(...(await seedSheets(page.request, task, "2099-06")));
  });

  test.afterEach(async ({ loggedInPage: page }) => {
    for (const id of sheetIds.splice(0)) {
      await markAsDeleted(page.request, TIMESHEET_ENTITY, id);
    }
  });

  test("aggregates the filtered sheets and drills down into a sub-element", async ({
    loggedInPage: page,
  }) => {
    const { t, context } = await userFormat(page);
    await goto(page, `/timesheet?taskId=${task.id}&tab=statistics`);
    const booked = page
      .locator("[data-slot=card]")
      .filter({ hasText: t("hoursDashboard.booked") });
    await expect(booked).toContainText(formatHours(4 * 3_600_000, context, 2), {
      timeout: 30_000,
    });
    await expect(
      page.getByText(t("timesheet.dashboard.bySubTask"), { exact: true })
    ).toBeVisible();
    // The sub-element and the sheets booked on the structure element itself, marked "direct".
    await expect(
      page.getByText(`${task.title} ${t("timesheet.dashboard.direct")}`, {
        exact: true,
      })
    ).toBeVisible();
    await page
      .getByRole("button", { name: new RegExp(task.child.title) })
      .first()
      .click();

    // Narrowed to the sub-element: its 3 h, and still the statistics.
    await expect(booked).toContainText(formatHours(3 * 3_600_000, context, 2), {
      timeout: 30_000,
    });
    await expect(page).toHaveURL(/tab=statistics/);
  });
});

/**
 * The structure tree's jump into the statistics: the icon beside a consumption bar opens the statistics of that
 * structure element, and the view's "List" button leads to the list. In the task lane, as the tree's search is
 * stored per user (see e2e/fixtures/task-tree.ts).
 */
test.describe(
  "timesheet statistics from the tree",
  { tag: "@lane-task" },
  () => {
    let task: SeededTask;
    const sheetIds: number[] = [];

    test.beforeEach(async ({ loggedInPage: page }) => {
      task = await createTask(page.request);
      sheetIds.push(...(await seedSheets(page.request, task, "2099-07")));
    });

    test.afterEach(async ({ loggedInPage: page }) => {
      await resetTreeState(page);
      for (const id of sheetIds.splice(0)) {
        await markAsDeleted(page.request, TIMESHEET_ENTITY, id);
      }
    });

    test("the statistics icon of a row opens its statistics", async ({
      loggedInPage: page,
    }) => {
      const { t, context } = await userFormat(page);
      await goto(page, "/taskTree");
      const { row } = await narrowToSeeded(page, t, task.title);
      const statistics = t("statistics");
      await row
        .getByRole("link", {
          name: new RegExp(`^${escapeRegExp(statistics)}: `),
        })
        .click();

      await expect(page).toHaveURL(
        new RegExp(`/timesheet\\?taskId=${task.id}&.*tab=statistics`),
        { timeout: 20_000 }
      );
      const booked = page
        .locator("[data-slot=card]")
        .filter({ hasText: t("hoursDashboard.booked") });
      await expect(booked).toContainText(
        formatHours(4 * 3_600_000, context, 2),
        {
          timeout: 30_000,
        }
      );
      // The way back is named after the list, not "back".
      await page.getByRole("button", { name: t("list"), exact: true }).click();
      await expect(page).not.toHaveURL(/tab=statistics/);
      await expect(
        page.getByRole("button", { name: statistics, exact: true })
      ).toBeVisible();
    });
  }
);
