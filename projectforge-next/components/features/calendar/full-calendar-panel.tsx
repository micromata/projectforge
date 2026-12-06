"use client";

import { useCallback, useMemo, useRef, type RefObject } from "react";
import { HugeiconsIcon } from "@hugeicons/react";
import { Cancel01Icon } from "@hugeicons/core-free-icons";
import {
  useCalendarController,
  type CalendarApi,
  type DateSelectInfo,
  type DatesSetInfo,
  type EventDropInfo,
  type EventInput,
  type EventResizeDoneInfo,
} from "@fullcalendar/react";
import dayGridPlugin from "@fullcalendar/react/daygrid";
import interactionPlugin from "@fullcalendar/react/interaction";
import listPlugin from "@fullcalendar/react/list";
import timeGridPlugin from "@fullcalendar/react/timegrid";
import deLocale from "@fullcalendar/react/locales/de";
import { EventCalendarViews } from "@/components/shared/event-calendar/event-calendar-views";
import { useFormatContext } from "@/hooks/use-format";
import type {
  CalendarViewKey,
  FullCalendarEventDto,
} from "@/lib/rs/calendar-types";
import { CalendarEventContent } from "./calendar-event-content";
import { useCalendarAction } from "./use-calendar-action";
import { useViewButtons } from "./use-view-buttons";
import { calendarClasses } from "./calendar-classes";
import { useAllDayResizer } from "./use-allday-resizer";
import { CalendarNavToolbar } from "./calendar-nav-toolbar";
import { clampVisibleEnd, EVENT_ORDER } from "./view-config";
import type { CalendarRange } from "./types";

interface FullCalendarPanelProps {
  events: FullCalendarEventDto[];
  initialView: CalendarViewKey;
  initialDate?: Date;
  gridSize: number;
  firstHour: number;
  /** Shades alternate hours in the time-grid views (the user's `alternateHoursBackground` setting). */
  alternateHoursBackground?: boolean;
  /** Reports the visible span on every navigation; the page turns it into the events request. */
  onRangeChange: (range: CalendarRange) => void;
  /** The page sets its FullCalendar API handle here for `use-goto-date`. */
  apiRef?: RefObject<CalendarApi | null>;
}

/**
 * An event of the backend (FullCalendar 6's field names) as FullCalendar 7 takes it: `classNames` (availability,
 * holiday shading) is `className`; `color` (border and the dot of a month entry) is the solid style colour, the
 * backend's `borderColor`, and `contrastColor` the text colour. The backend's `backgroundColor` is that colour at 20 %
 * (CalendarStyle.getBackgroundColor), except for the classic colour scheme: then it is the same colour and the event
 * stays solid, otherwise the event is marked `tinted` and its block gets the tinted fill (calendarClasses), as
 * FullCalendar 6 did.
 */
function toEventInput({
  classNames,
  backgroundColor,
  textColor,
  borderColor,
  ...event
}: FullCalendarEventDto): EventInput {
  const color = borderColor ?? backgroundColor ?? undefined;
  const tinted =
    !!borderColor && !!backgroundColor && backgroundColor !== borderColor;
  return {
    ...event,
    className:
      [classNames, tinted && "pf-event-tinted"].filter(Boolean).join(" ") ||
      undefined,
    color,
    contrastColor: textColor ?? undefined,
  } as EventInput;
}

/** English is built in; German (the app's other language) has to be registered. */
const LOCALES = [deLocale];

const PLUGINS = [dayGridPlugin, timeGridPlugin, listPlugin, interactionPlugin];

const str = (value: unknown): string | undefined =>
  value == null ? undefined : String(value);

/**
 * The FullCalendar itself. Presentational: the events arrive as an array from the query cache (not the
 * `fetchEvents` callback the legacy panel used, which forced the mirror refs and manual `refetchEvents`
 * calls), the view config is memoised rather than frozen into a stale subtree, and interactions are
 * resolved by `use-calendar-action`. FullCalendar 7 leaves the header to the app (CalendarNavToolbar, driven through
 * the controller) and is themed by class options (EventCalendarViews, plus the calendar's own in calendar-classes).
 */
export function FullCalendarPanel({
  events,
  initialView,
  initialDate,
  gridSize,
  firstHour,
  alternateHoursBackground,
  onRangeChange,
  apiRef,
}: FullCalendarPanelProps) {
  const controller = useCalendarController();
  const containerRef = useRef<HTMLDivElement>(null);
  useAllDayResizer(containerRef);
  const { locale, weekStartsOn, hour12 } = useFormatContext();
  const { handleEventClick, requestAction } = useCalendarAction();
  const { views, labels } = useViewButtons({ gridSize, firstHour });
  // Memoised like every option: a new object or array per render makes FullCalendar update itself again.
  const classes = useMemo(
    () => calendarClasses({ alternateHoursBackground }),
    [alternateHoursBackground]
  );
  const eventInputs = useMemo(() => events.map(toEventInput), [events]);

  const handleDatesSet = useCallback(
    (arg: DatesSetInfo) => {
      // From the event, not `calendarRef.current?.getApi()`: FullCalendar fires the first `datesSet`
      // before React has assigned the ref, so reading the ref here yields null on the initial mount
      // and `use-goto-date` would never get an api (see its KDoc). `arg.view.calendar` is always set.
      if (apiRef) apiRef.current = arg.view.calendar;
      const clampedEnd = clampVisibleEnd(arg.start, arg.end);
      onRangeChange({
        start: arg.startStr,
        end: clampedEnd === arg.end ? arg.endStr : clampedEnd.toISOString(),
        view: arg.view.type as CalendarViewKey,
      });
    },
    [apiRef, onRangeChange]
  );

  const handleSelect = useCallback(
    (arg: DateSelectInfo) =>
      void requestAction({
        action: "slotSelected",
        startDate: arg.start.toISOString(),
        endDate: arg.end.toISOString(),
        firstHour,
      }),
    [requestAction, firstHour]
  );

  const handleEventChange = useCallback(
    (
      action: "resize" | "dragAndDrop",
      info: EventResizeDoneInfo | EventDropInfo
    ) => {
      // Always undo: the refetch after the edit is saved shows the authoritative position.
      info.revert();
      const { event, oldEvent } = info;
      const category = event.extendedProps.category as string | undefined;
      const id = event.extendedProps.uid ?? event.extendedProps.dbId;
      if (!category || id == null || event.startEditable !== true) return;
      void requestAction({
        action,
        startDate: event.start?.toISOString(),
        endDate: event.end?.toISOString(),
        category,
        dbId: str(oldEvent.extendedProps.dbId),
        uid: str(oldEvent.extendedProps.uid),
        origStartDate: oldEvent.start?.toISOString(),
        origEndDate: oldEvent.end?.toISOString(),
        firstHour,
      });
    },
    [requestAction, firstHour]
  );

  return (
    // The grid size as an attribute: what the e2e test of the setting reads.
    <div
      ref={containerRef}
      className="pf-calendar flex h-full flex-col"
      data-grid-size={gridSize}
    >
      <CalendarNavToolbar controller={controller} labels={labels} />
      <div className="min-h-0 grow">
        <EventCalendarViews
          controller={controller}
          plugins={PLUGINS}
          initialView={initialView}
          initialDate={initialDate}
          views={views}
          events={eventInputs}
          // All-day row order: calendar weeks, birthdays, holidays, vacations, then the rest (see view-config).
          eventOrder={EVENT_ORDER}
          eventContent={(arg) => <CalendarEventContent arg={arg} />}
          eventTimeFormat={{ hour: "2-digit", minute: "2-digit", hour12 }}
          locales={LOCALES}
          locale={locale}
          firstDay={weekStartsOn}
          height="100%"
          // Pin the weekday column headers and the all-day row while the hours scroll, so the column a
          // scrolled-to event belongs to stays labelled.
          tableHeaderSticky
          nowIndicator
          editable
          eventResizableFromStart
          selectable
          datesSet={handleDatesSet}
          eventClick={handleEventClick}
          select={handleSelect}
          eventResize={(info) => handleEventChange("resize", info)}
          eventDrop={(info) => handleEventChange("dragAndDrop", info)}
          popoverCloseContent={() => (
            <HugeiconsIcon icon={Cancel01Icon} size={16} />
          )}
          {...classes}
          className="h-full border bg-card"
        />
      </div>
    </div>
  );
}
