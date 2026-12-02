/////////////////////////////////////////////////////////////////////////////
//
// Project ProjectForge Community Edition
//         www.projectforge.org
//
// Copyright (C) 2001-2026 Micromata GmbH, Germany (www.micromata.com)
//
// ProjectForge is dual-licensed.
//
// This community edition is free software; you can redistribute it and/or
// modify it under the terms of the GNU General Public License as published
// by the Free Software Foundation; version 3 of the License.
//
// This community edition is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General
// Public License for more details.
//
// You should have received a copy of the GNU General Public License along
// with this program; if not, see http://www.gnu.org/licenses/.
//
/////////////////////////////////////////////////////////////////////////////

import type {
  VacationChartDay,
  VacationExportRow,
} from "@projectforge/shared/rs/availability";
import { useEffect, useState } from "react";
import { Animated, StyleSheet, Text, View } from "react-native";

import { Colors, useColors } from "../../core/ui/colors";
import {
  ChartBar,
  chartBars,
  dayLabels,
  monthSpans,
  today,
} from "./availability";

/** The colours of the chart of next (absence-chart-grid.ts): vacations brand yellow, availability entries brand teal. */
const VACATION = "#ffcb00";
const AVAILABILITY = "#009ba3";

const DAY_WIDTH = 20;
const NAME_WIDTH = 104;
const ROW_HEIGHT = 30;
const MONTH_HEIGHT = 22;
const DAY_HEIGHT = 30;
const BAR_HEIGHT = 10;
const TODAY_WIDTH = 2;
/** A bar keeps clear of the next day's (a vacation ending the day before another starts). */
const BAR_INSET = 1.5;

/** The sideways scroll of the days: the body's, the header follows it (on the UI thread, no lag). */
export function useChartScroll(): Animated.Value {
  const [scrollX] = useState(() => new Animated.Value(0));
  return scrollX;
}

/**
 * The header of next's team chart, staying at the top while scrolling down (a sticky header of the screen's scroll
 * view): months, day and weekday above the days of [AvailabilityChartBody], moved sideways with it by [scrollX];
 * weekends and holidays shaded, today red and its line at its left edge (as in next's AbsenceChartFrame).
 */
export function AvailabilityChartHeader({
  days,
  scrollX,
}: {
  days: VacationChartDay[];
  scrollX: Animated.Value;
}) {
  const colors = useColors();
  const now = today();
  return (
    <View
      style={[
        styles.header,
        { backgroundColor: colors.background, borderColor: colors.border },
      ]}
    >
      <View style={[styles.names, { borderColor: colors.border }]} />
      <View style={styles.clip}>
        <Animated.View
          style={{
            width: days.length * DAY_WIDTH,
            height: MONTH_HEIGHT + DAY_HEIGHT,
            transform: [{ translateX: Animated.multiply(scrollX, -1) }],
          }}
        >
          <Shading days={days} colors={colors} top={MONTH_HEIGHT} />
          <View style={{ height: MONTH_HEIGHT }}>
            {monthSpans(days).map((month) => (
              <Text
                key={month.key}
                numberOfLines={1}
                style={[
                  styles.month,
                  {
                    color: colors.text,
                    borderColor: colors.border,
                    left: month.first * DAY_WIDTH,
                    width: month.count * DAY_WIDTH,
                  },
                ]}
              >
                {month.label}
              </Text>
            ))}
          </View>
          <View style={styles.days}>
            {days.map((day) => {
              const [number, weekday] = dayLabels(day.date);
              const current = day.date === now;
              return (
                <View key={day.date} style={styles.day}>
                  <Text
                    style={[
                      styles.dayNumber,
                      current && styles.current,
                      { color: current ? colors.danger : colors.text },
                    ]}
                  >
                    {number}
                  </Text>
                  <Text
                    style={[
                      styles.weekday,
                      { color: current ? colors.danger : colors.textMuted },
                    ]}
                  >
                    {weekday}
                  </Text>
                </View>
              );
            })}
          </View>
          <TodayLine days={days} colors={colors} top={MONTH_HEIGHT} />
        </Animated.View>
      </View>
    </View>
  );
}

/**
 * The persons' absences as next's team chart, below [AvailabilityChartHeader]: the names on the left (staying put),
 * the days scrolled sideways ([scrollX], followed by the header); weekends and holidays shaded, today a red line through
 * all rows at its left edge, above the bars. A vacation is a yellow bar (in progress lighter with a dashed border, a
 * half day half as long), not being available a teal one, being reachable a thin teal line.
 */
export function AvailabilityChartBody({
  rows,
  days,
  scrollX,
}: {
  rows: VacationExportRow[];
  days: VacationChartDay[];
  scrollX: Animated.Value;
}) {
  const colors = useColors();
  // Mounted anew (after the hint or the spinner), the days start at the left: the header with them.
  useEffect(() => scrollX.setValue(0), [scrollX]);
  return (
    <View style={[styles.chart, { borderColor: colors.border }]}>
      <View style={[styles.names, { borderColor: colors.border }]}>
        {rows.map((row, index) => (
          <View
            key={row.user.id}
            style={[
              styles.nameRow,
              index > 0 && styles.rowBorder,
              { borderColor: colors.border },
            ]}
          >
            <Text
              style={[styles.name, { color: colors.text }]}
              numberOfLines={1}
            >
              {row.user.displayName ?? ""}
            </Text>
          </View>
        ))}
      </View>
      <Animated.ScrollView
        horizontal
        showsHorizontalScrollIndicator={false}
        scrollEventThrottle={16}
        onScroll={Animated.event(
          [{ nativeEvent: { contentOffset: { x: scrollX } } }],
          { useNativeDriver: true },
        )}
      >
        <View
          style={{
            width: days.length * DAY_WIDTH,
            height: rows.length * ROW_HEIGHT,
          }}
        >
          <Shading days={days} colors={colors} top={0} />
          {rows.map((row, index) => (
            <View
              key={row.user.id}
              style={[
                styles.row,
                index > 0 && styles.rowBorder,
                { borderColor: colors.border },
              ]}
            >
              {chartBars(row, days).map((bar) => (
                <Bar key={bar.key} bar={bar} colors={colors} />
              ))}
            </View>
          ))}
          <TodayLine days={days} colors={colors} top={0} />
        </View>
      </Animated.ScrollView>
    </View>
  );
}

/** Weekends and holidays, shaded from [top] down (in the header below the months). */
function Shading({
  days,
  colors,
  top,
}: {
  days: VacationChartDay[];
  colors: Colors;
  top: number;
}) {
  return days.map((day, index) =>
    !day.workingDay || day.holiday != null ? (
      <View
        key={day.date}
        style={[
          styles.column,
          { top, left: index * DAY_WIDTH, backgroundColor: colors.border },
        ]}
      />
    ) : null,
  );
}

/** Today: a red line at its left edge, from [top] down, above the bars (none if today isn't shown). */
function TodayLine({
  days,
  colors,
  top,
}: {
  days: VacationChartDay[];
  colors: Colors;
  top: number;
}) {
  const now = today();
  const index = days.findIndex((day) => day.date === now);
  if (index < 0) return null;
  return (
    <View
      pointerEvents="none"
      style={[
        styles.today,
        {
          top,
          left: index * DAY_WIDTH - TODAY_WIDTH / 2,
          backgroundColor: colors.danger,
        },
      ]}
    />
  );
}

function Bar({ bar, colors }: { bar: ChartBar; colors: Colors }) {
  const left =
    bar.first * DAY_WIDTH + (bar.halfStart ? DAY_WIDTH / 2 : BAR_INSET);
  const right =
    (bar.last + 1) * DAY_WIDTH - (bar.halfEnd ? DAY_WIDTH / 2 : BAR_INSET);
  const width = Math.max(BAR_HEIGHT, right - left);
  switch (bar.kind) {
    case "vacation":
      return (
        <View
          style={[styles.bar, { left, width, backgroundColor: VACATION }]}
        />
      );
    case "vacationPending":
      return (
        <View
          style={[
            styles.bar,
            styles.pending,
            {
              left,
              width,
              backgroundColor: `${VACATION}66`,
              borderColor: colors.textMuted,
            },
          ]}
        />
      );
    case "absent":
      return (
        <View
          style={[
            styles.bar,
            styles.absent,
            { left, width, backgroundColor: `${AVAILABILITY}55` },
          ]}
        />
      );
    case "reachable":
      return (
        <View
          style={[
            styles.reachable,
            { left, width, backgroundColor: AVAILABILITY },
          ]}
        />
      );
  }
}

const styles = StyleSheet.create({
  header: {
    flexDirection: "row",
    borderTopWidth: StyleSheet.hairlineWidth,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  clip: { flex: 1, overflow: "hidden" },
  chart: {
    flexDirection: "row",
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  names: { width: NAME_WIDTH, borderRightWidth: StyleSheet.hairlineWidth },
  nameRow: {
    height: ROW_HEIGHT,
    justifyContent: "center",
    paddingHorizontal: 8,
  },
  rowBorder: { borderTopWidth: StyleSheet.hairlineWidth },
  name: { fontSize: 13 },
  column: {
    position: "absolute",
    bottom: 0,
    width: DAY_WIDTH,
    opacity: 0.45,
  },
  today: {
    position: "absolute",
    bottom: 0,
    width: TODAY_WIDTH,
    borderRadius: 1,
  },
  current: { fontWeight: "700" },
  month: {
    position: "absolute",
    top: 0,
    height: MONTH_HEIGHT,
    paddingHorizontal: 4,
    fontSize: 13,
    fontWeight: "600",
    lineHeight: MONTH_HEIGHT,
    borderLeftWidth: StyleSheet.hairlineWidth,
  },
  days: { flexDirection: "row", height: DAY_HEIGHT },
  day: { width: DAY_WIDTH, alignItems: "center", justifyContent: "center" },
  dayNumber: { fontSize: 12, fontWeight: "500", fontVariant: ["tabular-nums"] },
  weekday: { fontSize: 9 },
  row: { height: ROW_HEIGHT },
  bar: {
    position: "absolute",
    top: (ROW_HEIGHT - BAR_HEIGHT) / 2,
    height: BAR_HEIGHT,
    borderRadius: BAR_HEIGHT / 2,
  },
  pending: { borderWidth: 1, borderStyle: "dashed" },
  absent: { borderWidth: 1.5, borderColor: AVAILABILITY },
  reachable: { position: "absolute", bottom: 6, height: 3, borderRadius: 1.5 },
});
