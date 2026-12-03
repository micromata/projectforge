import type { APIRequestContext } from "@playwright/test";
import { expect } from "./auth";
import { MARKER, writeHeaders, type SeededTask } from "./seed";
import { TIMESHEET_ENTITY } from "../../components/features/timesheet/timesheet.page";

/**
 * 1 h + 2 h on the sub-element, 1 h directly on the structure element itself; the ids of the three sheets. Each
 * describe books in a month of its own (`yyyy-MM`): both run beside each other for the same user, and sheets of a user
 * must not overlap.
 */
export async function seedSheets(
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

export function escapeRegExp(text: string): string {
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
