"use client";

import { useState } from "react";
import type { Attachment } from "@/lib/rs/attachments";

const EMPTY: ReadonlySet<string> = new Set();

function time(value: string | null | undefined): number | null {
  if (!value) return null;
  const millis = new Date(value).getTime();
  return Number.isNaN(millis) ? null : millis;
}

/** The ids of the files created after `since`; none without `since`. */
export function newAttachmentIds(
  attachments: Attachment[],
  since: string | null | undefined
): ReadonlySet<string> {
  const sinceTime = time(since);
  if (sinceTime === null) return EMPTY;
  return new Set(
    attachments
      .filter((a) => (time(a.created) ?? 0) > sinceTime)
      .map((a) => a.fileId)
  );
}

/**
 * The files created after `since`, as the list of the entity first arrived once `since` is known: a snapshot, so
 * files uploaded while the page is open (the own ones above all) aren't marked, and the marks stay although the
 * visit marks the files as read. Taken anew for another entity (`key`).
 *
 * @param since `undefined`: not known yet, no snapshot; `null`: no last visit, nothing is new.
 */
export function useNewAttachmentIds(
  key: string,
  attachments: Attachment[] | undefined,
  since: string | null | undefined
): ReadonlySet<string> {
  const [snapshot, setSnapshot] = useState<{
    key: string;
    ids: ReadonlySet<string>;
  } | null>(null);
  if (snapshot?.key === key) return snapshot.ids;
  if (!attachments || since === undefined) return EMPTY;
  const ids = newAttachmentIds(attachments, since);
  // Set during render on first arrival (React's "adjusting state on a prop change" pattern).
  setSnapshot({ key, ids });
  return ids;
}
