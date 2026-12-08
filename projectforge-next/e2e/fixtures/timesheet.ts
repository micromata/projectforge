import type { APIRequestContext, APIResponse } from "@playwright/test";
import { expect } from "./auth";
import {
  fetchEntity,
  markAsDeleted,
  MARKER,
  writeHeaders,
  type SeededTask,
} from "./seed";
import { TIMESHEET_ENTITY } from "../../components/features/timesheet/timesheet.page";

/**
 * 1 h + 2 h on the sub-element, 1 h directly on the structure element itself; the ids of the three sheets. Each
 * describe books in a month of its own (`yyyy-MM`): both run beside each other for the same user, and sheets of a user
 * must not overlap.
 *
 * The months of 2099 taken by the @parallel specs booking sheets of the default user (one month each, so they never
 * collide however they are scheduled): 06 and 07 timesheet-statistics, 08 order-statistics-tab, 09 timesheet-list-edit,
 * 10 timesheet-recent-grid, 11 xss-regression. A new spec takes a month of its own.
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

const OVERLAP = "timesheet.error.timeperiodOverlapDetection";

/**
 * Saves a sheet (`saveorupdate`). The specs book fixed times far in the future: a run that was aborted before its
 * clean-up left its sheet there, and every later run would collide with it. A colliding sheet of the e2e tests (its
 * description starts with [MARKER], or [isLeftover] says so) is therefore removed and the save repeated; any other
 * collision is answered.
 */
export async function saveSheet(
  request: APIRequestContext,
  data: Record<string, unknown>,
  isLeftover: (description: string) => boolean = (description) =>
    description.startsWith(MARKER)
): Promise<APIResponse> {
  const save = async () =>
    request.put(`/rs/${TIMESHEET_ENTITY}/saveorupdate`, {
      headers: await writeHeaders(request),
      data: { data },
    });
  let res = await save();
  for (let attempt = 0; attempt < 5 && !res.ok(); attempt++) {
    const error = await res.text();
    if (!error.includes(OVERLAP)) break;
    const id = Number(error.match(/#(\d+)/)?.[1]);
    if (!id || !(await removeLeftover(request, id, isLeftover))) break;
    res = await save();
  }
  return res;
}

/**
 * Deletes the e2e sheet [id]. Deleting validates the sheet like saving: one overlapping another leftover (two runs at
 * once) can't be deleted where it is, so it is moved to five free minutes of 2098 first.
 */
async function removeLeftover(
  request: APIRequestContext,
  id: number,
  isLeftover: (description: string) => boolean
): Promise<boolean> {
  const sheet = await fetchEntity<Record<string, unknown>>(
    request,
    TIMESHEET_ENTITY,
    id
  );
  if (!isLeftover(String(sheet.description ?? ""))) return false;
  // Sheets start and stop at multiples of five minutes.
  const start =
    Date.UTC(2098, 0, 1) + Math.floor(Math.random() * 100_000) * 5 * 60_000;
  const moved = await request.put(`/rs/${TIMESHEET_ENTITY}/saveorupdate`, {
    headers: await writeHeaders(request),
    data: {
      data: {
        ...sheet,
        startTime: new Date(start).toISOString(),
        stopTime: new Date(start + 5 * 60_000).toISOString(),
      },
    },
  });
  if (!moved.ok()) return false;
  await markAsDeleted(request, TIMESHEET_ENTITY, id);
  return true;
}

async function book(
  request: APIRequestContext,
  taskId: number,
  user: { id: number },
  start: string,
  stop: string
) {
  const res = await saveSheet(request, {
    task: { id: taskId },
    user,
    startTime: `${start}:00.000Z`,
    stopTime: `${stop}:00.000Z`,
    description: `${MARKER} statistics`,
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
