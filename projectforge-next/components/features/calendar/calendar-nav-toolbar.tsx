"use client";

import { useRef, useState } from "react";
import { useTranslations } from "next-intl";
import { HugeiconsIcon } from "@hugeicons/react";
import {
  ArrowLeft01Icon,
  ArrowRight01Icon,
  Calendar01Icon,
} from "@hugeicons/core-free-icons";
import type { CalendarController } from "@fullcalendar/react";
import { Button } from "@/components/ui/button";
import { ToggleGroup, ToggleGroupItem } from "@/components/ui/toggle-group";
import { CalendarDateJump } from "./calendar-date-jump";
import type { CalendarViewKey } from "@/lib/rs/calendar-types";
import { TOOLBAR_VIEW_GROUPS } from "./view-config";

/**
 * The calendar's header: the title, the view switch (one toggle group per span — month, week, day) and the
 * navigation (jump to a date, today, previous/next). Rendered by the app rather than by FullCalendar (v7 leaves the
 * toolbar to the caller): it reads the state from the [controller] and drives it.
 */
export function CalendarNavToolbar({
  controller,
  labels,
}: {
  controller: CalendarController;
  /** The label of each view's button (see viewButtonLabels). */
  labels: Record<CalendarViewKey, string>;
}) {
  const t = useTranslations("calendar");
  const buttons = controller.getButtonState();
  const view = controller.view;
  const [jumpOpen, setJumpOpen] = useState(false);
  const jumpAnchor = useRef<HTMLButtonElement | null>(null);

  return (
    <div className="flex flex-wrap items-center justify-between gap-2 pb-2">
      <h2 className="text-[0.9375rem] font-semibold" data-calendar-title="">
        {view?.title}
      </h2>
      <div className="flex flex-wrap items-center gap-2">
        {TOOLBAR_VIEW_GROUPS.map((group) => (
          <ToggleGroup
            key={group.join()}
            type="single"
            variant="outline"
            size="sm"
            spacing={0}
            value={group.some((key) => key === view?.type) ? view?.type : ""}
            // Radix reports "" when the active view is clicked again: stay on it then.
            onValueChange={(next) => next && controller.changeView(next)}
          >
            {group.map((key) => (
              <ToggleGroupItem
                key={key}
                value={key}
                data-calendar-view={key}
                className="h-6 px-2 text-xs data-[state=on]:bg-primary data-[state=on]:text-primary-foreground"
              >
                {labels[key]}
              </ToggleGroupItem>
            ))}
          </ToggleGroup>
        ))}
      </div>
      <div className="flex items-center gap-1">
        <Button
          ref={jumpAnchor}
          variant="outline"
          size="icon-sm"
          aria-label={t("chooseDate")}
          aria-expanded={jumpOpen}
          onClick={() => setJumpOpen((open) => !open)}
        >
          <HugeiconsIcon icon={Calendar01Icon} />
        </Button>
        <Button
          variant="outline"
          size="sm"
          data-calendar-today=""
          disabled={buttons.today.isDisabled}
          aria-label={buttons.today.hint}
          onClick={() => controller.today()}
        >
          {t("today")}
        </Button>
        <Button
          variant="ghost"
          size="icon-sm"
          disabled={buttons.prev.isDisabled}
          aria-label={buttons.prev.hint}
          onClick={() => controller.prev()}
        >
          <HugeiconsIcon icon={ArrowLeft01Icon} />
        </Button>
        <Button
          variant="ghost"
          size="icon-sm"
          disabled={buttons.next.isDisabled}
          aria-label={buttons.next.hint}
          onClick={() => controller.next()}
        >
          <HugeiconsIcon icon={ArrowRight01Icon} />
        </Button>
      </div>
      <CalendarDateJump
        open={jumpOpen}
        onOpenChange={setJumpOpen}
        anchorRef={jumpAnchor}
        onGoto={(date) => controller.gotoDate(date)}
        getCurrentDate={() => controller.getDate() ?? null}
      />
    </div>
  );
}
