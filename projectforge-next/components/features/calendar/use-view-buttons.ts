"use client";

import { useMemo } from "react";
import { useTranslations } from "next-intl";
import { useFormatContext } from "@/hooks/use-format";
import { buildViews, viewButtonLabels } from "./view-config";

/**
 * The `views` map with the slot size / scroll position from the filter, and the localised labels of the view switch
 * (CalendarNavToolbar). The groups of the view switch stay in `view-config.ts` (`TOOLBAR_VIEW_GROUPS`).
 */
export function useViewButtons({
  gridSize,
  firstHour,
}: {
  gridSize: number;
  firstHour: number;
}) {
  const t = useTranslations("calendar");
  const { hour12 } = useFormatContext();

  const views = useMemo(
    () => buildViews({ gridSize, firstHour, hour12 }),
    [gridSize, firstHour, hour12]
  );
  const labels = useMemo(
    () =>
      viewButtonLabels({
        // `calendar.month` is also a namespace (the recurrence editor's month names), so its own
        // value lives under `_` (see i18n/config.ts).
        month: t("month._"),
        week: t("week"),
        // Not `calendar.day`: that is also a namespace (the weekday names) and, lower-case, the
        // unit of an event's duration ("1 day").
        day: t("view.day"),
        workDays: t("view.workDays"),
        overview: t("view.overview"),
        agenda: t("view.agenda"),
      }),
    [t]
  );

  return { views, labels };
}
