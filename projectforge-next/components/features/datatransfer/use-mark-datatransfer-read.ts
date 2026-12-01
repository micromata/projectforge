"use client";

import { useEffect, useRef, useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import {
  dataTransferViewQueryKey,
  markDataTransferRead,
} from "@/lib/rs/datatransfer";
import { DATA_TRANSFER_LIST_QUERY_KEY } from "./datatransfer.page";

/**
 * The read state of the area for an observer, when its files are shown:
 *
 * 1. the view (its `lastSeen`) and the files are loaded anew first, the cached ones may be older than the last
 *    visit (a return within the stale time) and would mark the wrong files as new;
 * 2. then the files new since the last visit are known (`newSince`, see useNewAttachmentIds);
 * 3. and the area is marked as read: the uploads of others count no more in the menu badge.
 *
 * Not for anybody else (the backend ignores it): `newSince` is null at once, nothing is new.
 *
 * @return The last visit for AttachmentList's `newSince`: `undefined` while loading anew.
 */
export function useMarkDataTransferRead(
  areaId: number,
  observer: boolean,
  lastSeen: string | null | undefined
): string | null | undefined {
  const queryClient = useQueryClient();
  const [freshFor, setFreshFor] = useState<number | null>(null);
  const markedFor = useRef<number | null>(null);
  const { mutate } = useMutation({
    mutationFn: markDataTransferRead,
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ["menu"] });
      // The list marks the unread areas. Its queries only (entity key plus the filter, see useMagicFilterQuery),
      // not the view of this area (its `lastSeen` marks the new files) or the other data transfer queries.
      void queryClient.invalidateQueries({
        queryKey: DATA_TRANSFER_LIST_QUERY_KEY,
        predicate: (query) =>
          typeof query.queryKey[1] === "object" && query.queryKey[1] !== null,
      });
    },
  });

  useEffect(() => {
    if (!observer) return;
    let cancelled = false;
    void Promise.all([
      queryClient.refetchQueries({
        queryKey: dataTransferViewQueryKey(areaId),
        exact: true,
      }),
      queryClient.refetchQueries({
        queryKey: ["attachments", "datatransfer", areaId],
      }),
    ]).then(() => {
      if (!cancelled) setFreshFor(areaId);
    });
    return () => {
      cancelled = true;
    };
  }, [areaId, observer, queryClient]);

  const fresh = freshFor === areaId;
  useEffect(() => {
    // After the render that took the snapshot of the new files (AttachmentList), once per area.
    if (!observer || !fresh || markedFor.current === areaId) return;
    markedFor.current = areaId;
    mutate(areaId);
  }, [areaId, observer, fresh, mutate]);

  if (!observer) return null;
  return fresh ? (lastSeen ?? null) : undefined;
}
