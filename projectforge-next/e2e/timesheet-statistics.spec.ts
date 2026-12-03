import type { APIRequestContext } from "@playwright/test";
import { test, expect, goto } from "./fixtures/auth";
import { userFormat } from "./fixtures/format";
import { narrowToSeeded, resetTreeState } from "./fixtures/task-tree";
import {
  createTask,
  markAsDeleted,
  MARKER,
  writeHeaders,
  type SeededTask,
} from "./fixtures/seed";
import { TIMESHEET_ENTITY } from "../components/features/timesheet/timesheet.page";
import { formatHours } from "../components/features/timesheet/dashboard/dashboard-format";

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
      .filter({ hasText: t("timesheet.dashboard.booked") });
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
      const statistics = t("timesheet.dashboard.title");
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
        .filter({ hasText: t("timesheet.dashboard.booked") });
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

/**
 * 1 h + 2 h on the sub-element, 1 h directly on the structure element itself; the ids of the three sheets. Each
 * describe books in a month of its own (`yyyy-MM`): both run beside each other for the same user, and sheets of a user
 * must not overlap.
 */
async function seedSheets(
  request: APIRequestContext,
  task: SeededTask,
  month: string
) {
  const status = await request.get("/rs/userStatus", {
    headers: { "X-PF-Frontend": "next" },
  });
  const { userData } = (await status.json()) as {
    userData: { userId: number };
  };
  const user = { id: userData.userId };
  await book(
    request,
    task.child.id,
    user,
    `${month}-01T08:00`,
    `${month}-01T09:00`
  );
  await book(
    request,
    task.child.id,
    user,
    `${month}-02T08:00`,
    `${month}-02T10:00`
  );
  await book(request, task.id, user, `${month}-03T08:00`, `${month}-03T09:00`);
  const ids = await sheetsOf(request, task.id);
  expect(ids).toHaveLength(3);
  return ids;
}

function escapeRegExp(text: string): string {
  return text.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

async function book(
  request: APIRequestContext,
  taskId: number,
  user: { id: number },
  start: string,
  stop: string
) {
  const res = await request.put(`/rs/${TIMESHEET_ENTITY}/saveorupdate`, {
    headers: await writeHeaders(request),
    data: {
      data: {
        task: { id: taskId },
        user,
        startTime: `${start}:00.000Z`,
        stopTime: `${stop}:00.000Z`,
        description: `${MARKER} statistics`,
      },
    },
  });
  expect(res.ok(), await res.text()).toBe(true);
}

/** The ids of the sheets of the task and its sub-elements (the save answers no id, see TimesheetEntityRest.onAfterEdit). */
async function sheetsOf(request: APIRequestContext, taskId: number) {
  const list = await request.post(`/rs/${TIMESHEET_ENTITY}/listPage`, {
    headers: await writeHeaders(request),
    data: {
      filter: { entries: [{ field: "task", value: { id: taskId } }] },
      offset: 0,
      limit: 10,
      doNotStore: true,
    },
  });
  const { resultSet } = (await list.json()) as {
    resultSet: { id: number }[];
  };
  return resultSet.map((row) => row.id);
}
