import { describe, expect, it } from "vitest";
import type { Attachment } from "@/lib/rs/attachments";
import { newAttachmentIds } from "./use-new-attachment-ids";

const file = (fileId: string, created?: string): Attachment => ({
  fileId,
  name: `${fileId}.txt`,
  created,
});

describe("newAttachmentIds", () => {
  const files = [
    file("old", "2026-11-20 10:00:00"),
    file("new", "2026-11-26 09:30:00"),
    file("unknown"),
  ];

  it("marks the files created after the last visit", () => {
    expect([...newAttachmentIds(files, "2026-11-25 08:00:00")]).toEqual([
      "new",
    ]);
  });

  it("marks nothing without a last visit", () => {
    expect(newAttachmentIds(files, null).size).toBe(0);
    expect(newAttachmentIds(files, "no date").size).toBe(0);
  });
});
