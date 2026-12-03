import { canonicalFormatter, type FormatterName } from "./format-names";
import type { UserData } from "./rs/types";

/**
 * Value formatting based on the user's locale, time zone and currency, which the
 * backend sends in userData.
 *
 * Uses Intl rather than the `jsDateFormat`/`jsTimestampFormat*` patterns from
 * userData: those are moment.js syntax ("DD.MM.YYYY HH:mm") and moment is not a
 * dependency here. Intl derives the same layout from the locale.
 */

export interface FormatContext {
  locale: string;
  timeZone?: string;
  currency?: string;
  /**
   * Index of the first day of the week, 0 = Sunday — the form react-day-picker takes
   * (`weekStartsOn`), which is why the backend sends it that way (userData.firstDayOfWeekSunday0).
   * It is the user's setting, not the locale's default: a German account may well start on Sunday.
   */
  weekStartsOn?: 0 | 1 | 2 | 3 | 4 | 5 | 6;
  /**
   * The date layout as a mask the user can read ("dd.MM.yyyy"), used as the placeholder of a date
   * input. Taken from userData.dateFormat, i.e. the same pattern the backend formats with; only
   * [formatDate] derives its output from Intl instead.
   */
  datePattern?: string;
  /**
   * Whether times are written with AM/PM. The user's own setting (userData.timeNotation, H12/H24),
   * not the locale's habit: an English speaking account in Germany may well have picked 24h, and
   * `Intl` would otherwise decide by locale alone.
   */
  hour12?: boolean;
  /**
   * The month (1-12) the company's fiscal year begins with (userData.fiscalYearStartMonth). Absent or 1:
   * the fiscal year is the calendar year, and no surface distinguishes the two (see
   * `fiscalYearStartMonthOf` in ./date-period-kinds.ts).
   */
  fiscalYearStartMonth?: number;
}

/** The hour options every formatter here shares, so time notation is applied in exactly one place. */
function hourOptions(ctx: FormatContext): Intl.DateTimeFormatOptions {
  if (ctx.hour12 == null) return { hour: "2-digit", minute: "2-digit" };
  return {
    hour: "2-digit",
    minute: "2-digit",
    // hourCycle, not just hour12: `hour12: false` alone yields "24:30" in some locales.
    hourCycle: ctx.hour12 ? "h12" : "h23",
  };
}

/** Maps a backend locale ("de_DE") onto a BCP-47 tag Intl understands. */
function toBcp47(locale: string | undefined): string {
  return locale ? locale.replace("_", "-") : "de-DE";
}

/**
 * Translates a Java-format date pattern into the user's language for display as a placeholder.
 *
 * The backend stores patterns in Java/ISO letter conventions ("dd.MM.yyyy"), which are English
 * abbreviations. German users should see "TT.MM.JJJJ" (Tag / Monat / Jahr).
 */
function localisePattern(pattern: string, locale: string): string {
  const lang = locale.split("-")[0].toLowerCase();
  if (lang === "de") {
    // d→T (Tag), y→J (Jahr); M stays — "Monat" also starts with M
    return pattern.replace(/d/g, "T").replace(/y/g, "J");
  }
  return pattern;
}

function toWeekStartsOn(
  value: number | undefined
): FormatContext["weekStartsOn"] {
  if (value == null || value < 0 || value > 6) return undefined;
  return value as NonNullable<FormatContext["weekStartsOn"]>;
}

export function formatContextFrom(
  user: UserData | null | undefined
): FormatContext {
  return {
    locale: toBcp47(user?.locale),
    timeZone: user?.timeZone,
    currency: user?.currency,
    weekStartsOn: toWeekStartsOn(user?.firstDayOfWeekSunday0),
    datePattern: user?.dateFormat
      ? localisePattern(user.dateFormat, toBcp47(user?.locale))
      : undefined,
    // Unset when the backend sends neither, so Intl keeps deciding by locale.
    hour12: user?.timeNotation
      ? user.timeNotation.toUpperCase() === "H12"
      : undefined,
    fiscalYearStartMonth: user?.fiscalYearStartMonth ?? undefined,
  };
}

function toDate(value: unknown): Date | null {
  if (value == null || value === "") return null;
  const date =
    typeof value === "number" ? new Date(value) : new Date(String(value));
  return Number.isNaN(date.getTime()) ? null : date;
}

/**
 * Date only, e.g. 17.06.2016. A calendar day (`2016-06-17`) has no time zone: `new Date` reads it as midnight UTC,
 * so it is formatted in UTC as well — in the user's zone west of UTC it would read a day early. A timestamp is
 * shown on the day it falls on in the user's zone.
 */
export function formatDate(value: unknown, ctx: FormatContext): string {
  const date = toDate(value);
  if (!date) return "";
  const calendarDay =
    typeof value === "string" && /^\d{4}-\d{2}-\d{2}$/.test(value);
  return new Intl.DateTimeFormat(ctx.locale, {
    day: "2-digit",
    month: "2-digit",
    year: "numeric",
    timeZone: calendarDay ? "UTC" : ctx.timeZone,
  }).format(date);
}

/**
 * Day and month of a calendar day without the year, e.g. 17.06. — for a birthday whose year is unknown (the year
 * of the value is only a placeholder). Formatted in UTC like [formatDate].
 */
export function formatDayMonth(value: unknown, ctx: FormatContext): string {
  const date = toDate(value);
  if (!date) return "";
  return new Intl.DateTimeFormat(ctx.locale, {
    day: "2-digit",
    month: "2-digit",
    timeZone: "UTC",
  }).format(date);
}

/**
 * A 1-based month as its two-digit number, e.g. 9 → "09". Locale-independent by design (a bare number,
 * not a name): the accounting month is written the way the payroll files spell it. Empty for a non-number.
 */
export function formatMonthNumber(value: unknown): string {
  if (typeof value !== "number" || Number.isNaN(value)) return "";
  return String(value).padStart(2, "0");
}

/**
 * A whole number as its bare digits, without a thousands separator — for values that are an identifier or
 * a year rather than a quantity (2026 → "2026", not the grouped "2.026"; a staff number likewise). Empty
 * for a non-number.
 */
export function formatInteger(value: unknown): string {
  if (typeof value !== "number" || Number.isNaN(value)) return "";
  return String(value);
}

/** The full month name in the user's language, e.g. 1 → "Januar". `month` is 1-based (1 = January). */
export function formatMonthName(month: number, ctx: FormatContext): string {
  // A fixed day/year: only the month part is read, and a mid-month day avoids any time-zone edge.
  return new Intl.DateTimeFormat(ctx.locale, { month: "long" }).format(
    new Date(2000, month - 1, 15)
  );
}

/** The abbreviated month name in the user's language, e.g. 1 → "Jan." — for a grid of twelve months. */
export function formatMonthShortName(
  month: number,
  ctx: FormatContext
): string {
  return new Intl.DateTimeFormat(ctx.locale, { month: "short" }).format(
    new Date(2000, month - 1, 15)
  );
}

/**
 * The abbreviated weekday of an ISO date in the user's language, e.g. `2026-10-06` → "Di." — for a list
 * of days. Only the date part is read (a calendar day has no time zone); empty for anything else.
 */
export function formatWeekdayShort(iso: unknown, ctx: FormatContext): string {
  const match = /^(\d{4})-(\d{2})-(\d{2})/.exec(String(iso ?? ""));
  if (!match) return "";
  return new Intl.DateTimeFormat(ctx.locale, { weekday: "short" }).format(
    new Date(+match[1], +match[2] - 1, +match[3])
  );
}

/**
 * The month an ISO date lies in, with its year, e.g. `2026-03-17` → "März 2026". Only the date part is
 * read (no time zone applies to a calendar month); empty for anything that is no ISO date.
 */
export function formatYearMonth(iso: unknown, ctx: FormatContext): string {
  const match = typeof iso === "string" ? /^(\d{4})-(\d{2})/.exec(iso) : null;
  if (!match) return "";
  return new Intl.DateTimeFormat(ctx.locale, {
    month: "long",
    year: "numeric",
  }).format(new Date(+match[1], +match[2] - 1, 15));
}

/**
 * The month an ISO date lies in, short, with a two-digit year, e.g. `2026-03-17` → "März 26" — for the axis or the
 * columns of a series of months. Only the date part is read; empty for anything that is no ISO date.
 */
export function formatYearMonthShort(iso: unknown, ctx: FormatContext): string {
  const match = typeof iso === "string" ? /^(\d{4})-(\d{2})/.exec(iso) : null;
  if (!match) return "";
  return new Intl.DateTimeFormat(ctx.locale, {
    month: "short",
    year: "2-digit",
  }).format(new Date(+match[1], +match[2] - 1, 15));
}

/**
 * A range of whole months, e.g. "Januar 2026 – Juli 2026"; a single month once ("März 2026"). Half-open
 * and empty as [formatDateRange].
 */
export function formatMonthRange(
  begin: unknown,
  end: unknown,
  ctx: FormatContext
): string {
  const from = formatYearMonth(begin, ctx);
  const to = formatYearMonth(end, ctx);
  return from && from === to ? from : joinRange(from, to);
}

/**
 * Both ends of a period as the one value it is, e.g. `01.01.2026 – 31.12.2026`.
 *
 * A half-open period reads with an ellipsis for its open end ("01.01.2026 – …"), so it is visibly a
 * period and not a single date; empty on both ends it is the empty string, and a caller renders
 * nothing at all rather than a dash.
 *
 * The one place a period becomes text: a filter pill, a list column and a position's header all show
 * the same window and must show it the same way.
 */
export function formatDateRange(
  begin: unknown,
  end: unknown,
  ctx: FormatContext
): string {
  return joinRange(formatDate(begin, ctx), formatDate(end, ctx));
}

/** [formatDateRange] for a period whose ends carry a time as well. */
export function formatTimestampRange(
  begin: unknown,
  end: unknown,
  ctx: FormatContext
): string {
  return joinRange(
    formatTimestampMinutes(begin, ctx),
    formatTimestampMinutes(end, ctx)
  );
}

/** Time only, to the minute, e.g. 14:33 — the day is context the caller already shows. */
export function formatTime(value: unknown, ctx: FormatContext): string {
  const date = toDate(value);
  if (!date) return "";
  return new Intl.DateTimeFormat(ctx.locale, {
    ...hourOptions(ctx),
    timeZone: ctx.timeZone,
  }).format(date);
}

/**
 * The calendar day a timestamp falls on in the user's zone as `yyyy-MM-dd`, for comparing days (e.g. where
 * a day separator goes); empty for no timestamp.
 */
export function dayKeyOf(value: unknown, ctx: FormatContext): string {
  return dayKeyFormatter(ctx)(value);
}

/** [dayKeyOf] with the formatter built once, for many timestamps. */
export function dayKeyFormatter(
  ctx: FormatContext
): (value: unknown) => string {
  // en-CA writes the ISO order; only the digits are used.
  const format = new Intl.DateTimeFormat("en-CA", {
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    timeZone: ctx.timeZone,
  });
  return (value) => {
    const date = toDate(value);
    return date ? format.format(date) : "";
  };
}

/**
 * The day of a timestamp as a heading, with the weekday, e.g. "Dienstag, 20. Okt."; with the year only if it
 * isn't the current one ("Dienstag, 20. Okt. 2025").
 */
export function formatDayHeading(value: unknown, ctx: FormatContext): string {
  const date = toDate(value);
  if (!date) return "";
  const thisYear = dayKeyOf(new Date(), ctx).slice(0, 4);
  return new Intl.DateTimeFormat(ctx.locale, {
    weekday: "long",
    day: "numeric",
    month: "short",
    year: dayKeyOf(date, ctx).startsWith(thisYear) ? undefined : "numeric",
    timeZone: ctx.timeZone,
  }).format(date);
}

/** [formatTimeRange] for a same-day period, e.g. `10:30 – 12:00`. */
export function formatTimeRange(
  begin: unknown,
  end: unknown,
  ctx: FormatContext
): string {
  return joinRange(formatTime(begin, ctx), formatTime(end, ctx));
}

function joinRange(from: string, to: string): string {
  if (!from && !to) return "";
  if (from && to) return `${from} – ${to}`;
  return from ? `${from} – …` : `… – ${to}`;
}

/** Date and time to the minute, e.g. 17.06.2016, 14:33. */
export function formatTimestampMinutes(
  value: unknown,
  ctx: FormatContext
): string {
  const date = toDate(value);
  if (!date) return "";
  return new Intl.DateTimeFormat(ctx.locale, {
    day: "2-digit",
    month: "2-digit",
    year: "numeric",
    ...hourOptions(ctx),
    timeZone: ctx.timeZone,
  }).format(date);
}

/** Date and time to the second. */
export function formatTimestampSeconds(
  value: unknown,
  ctx: FormatContext
): string {
  const date = toDate(value);
  if (!date) return "";
  return new Intl.DateTimeFormat(ctx.locale, {
    day: "2-digit",
    month: "2-digit",
    year: "numeric",
    ...hourOptions(ctx),
    second: "2-digit",
    timeZone: ctx.timeZone,
  }).format(date);
}

/** Date and time to the millisecond, for log entries: the order of those of one second matters. */
export function formatTimestampMillis(
  value: unknown,
  ctx: FormatContext
): string {
  const date = toDate(value);
  if (!date) return "";
  return new Intl.DateTimeFormat(ctx.locale, {
    day: "2-digit",
    month: "2-digit",
    year: "numeric",
    ...hourOptions(ctx),
    second: "2-digit",
    fractionalSecondDigits: 3,
    timeZone: ctx.timeZone,
  }).format(date);
}

/**
 * The time elapsed between two events, in its largest units: `4.2 s`, `3 min, 12 s`, `2 h, 5 min` (abbreviated
 * units of the locale).
 */
export function formatElapsed(millis: number, ctx: FormatContext): string {
  const unit = (value: number, name: string, digits = 0) =>
    new Intl.NumberFormat(ctx.locale, {
      style: "unit",
      unit: name,
      unitDisplay: "short",
      maximumFractionDigits: digits,
    }).format(value);
  const seconds = millis / 1000;
  if (seconds < 60) return unit(seconds, "second", 1);
  const minutes = Math.floor(seconds / 60);
  if (minutes < 60)
    return `${unit(minutes, "minute")}, ${unit(Math.floor(seconds % 60), "second")}`;
  return `${unit(Math.floor(minutes / 60), "hour")}, ${unit(minutes % 60, "minute")}`;
}

/**
 * A transfer speed in bytes per second as `850 kB/s` or `1,2 MB/s` (decimal units, the number in the user's
 * locale).
 */
export function formatTransferRate(
  bytesPerSecond: number,
  ctx: FormatContext
): string {
  const kilo = Math.round(bytesPerSecond / 1000);
  // Rounded first, so 999.6 kB/s doesn't read "1000 kB/s".
  if (kilo < 1000) return `${formatNumber(kilo, ctx, 0)} kB/s`;
  return `${formatNumber(bytesPerSecond / 1_000_000, ctx, 1)} MB/s`;
}

export function formatNumber(
  value: unknown,
  ctx: FormatContext,
  fractionDigits?: number
): string {
  if (value == null || value === "") return "";
  const numeric = typeof value === "number" ? value : Number(value);
  if (Number.isNaN(numeric)) return "";
  return new Intl.NumberFormat(ctx.locale, {
    minimumFractionDigits: fractionDigits,
    maximumFractionDigits: fractionDigits,
  }).format(numeric);
}

/**
 * A number with as many decimals as it has, up to [maxFractionDigits] — a conversion rate (`0.85`, `1.17647059`),
 * whose precision is its own, where [formatNumber] would round to three digits or pad to a fixed number.
 */
export function formatNumberUpTo(
  value: unknown,
  ctx: FormatContext,
  maxFractionDigits: number
): string {
  if (value == null || value === "") return "";
  const numeric = typeof value === "number" ? value : Number(value);
  if (Number.isNaN(numeric)) return "";
  return new Intl.NumberFormat(ctx.locale, {
    maximumFractionDigits: maxFractionDigits,
  }).format(numeric);
}

export function formatCurrency(
  value: unknown,
  ctx: FormatContext,
  /** Fixed number of decimals; the currency's own default (2 for €) when omitted. Pass 0 to drop
   *  the cents, as a chart axis does where the label would otherwise be too wide. */
  fractionDigits?: number
): string {
  if (value == null || value === "") return "";
  const numeric = typeof value === "number" ? value : Number(value);
  if (Number.isNaN(numeric)) return "";
  return new Intl.NumberFormat(ctx.locale, {
    style: "currency",
    // The backend may send a symbol ("€"); Intl needs an ISO code.
    currency:
      ctx.currency && /^[A-Z]{3}$/.test(ctx.currency) ? ctx.currency : "EUR",
    minimumFractionDigits: fractionDigits,
    maximumFractionDigits: fractionDigits,
  }).format(numeric);
}

/** Integer percentage, e.g. 19 → "19 %". */
export function formatPercentage(value: unknown, ctx: FormatContext): string {
  if (value == null || value === "") return "";
  const numeric = typeof value === "number" ? value : Number(value);
  if (Number.isNaN(numeric)) return "";
  return new Intl.NumberFormat(ctx.locale, {
    style: "percent",
    maximumFractionDigits: 1,
  }).format(numeric / 100);
}

/**
 * Decimal fraction as a percentage, e.g. 0.19 → "19 %".
 *
 * @param fractionDigits Digits behind the separator, at most; one by default. Zero where the percentage
 *   is a share read at a glance rather than a rate — the share a cost assignment carries of its
 *   position, which Wicket rounds to whole percent as well (`RechnungCostEditTablePanel`).
 */
export function formatPercentageDecimal(
  value: unknown,
  ctx: FormatContext,
  fractionDigits = 1
): string {
  if (value == null || value === "") return "";
  const numeric = typeof value === "number" ? value : Number(value);
  if (Number.isNaN(numeric)) return "";
  return new Intl.NumberFormat(ctx.locale, {
    style: "percent",
    maximumFractionDigits: fractionDigits,
  }).format(numeric);
}

/** Resolves the display text of a referenced entity, or a list of them. */
export function formatDisplayName(value: unknown): string {
  if (value == null) return "";
  if (Array.isArray(value)) return value.map(formatDisplayName).join(", ");
  if (typeof value === "object") {
    const record = value as Record<string, unknown>;
    const name =
      record.displayName ??
      record.fullname ??
      record.username ??
      record.title ??
      // Cost/account references carry their number, orders their position.
      record.formattedNumber ??
      record.number ??
      record.name;
    return name == null ? "" : String(name);
  }
  return String(value);
}

/**
 * Formats a cell value the way the backend's formatter name asks for. Unknown
 * names fall back to the plain value so a new backend formatter degrades to
 * readable text instead of an empty cell — the legacy webapp rendered a literal
 * '???' there, which leaked into the UI.
 *
 * BOOLEAN, RATING, CONSUMPTION and TREE_NAVIGATION are handled by a cell
 * component instead (see formatterToCellKind) and end up in the default branch.
 */
export function formatValue(
  value: unknown,
  formatter: FormatterName | string | undefined,
  ctx: FormatContext
): string {
  switch (canonicalFormatter(formatter)) {
    case "DATE":
      return formatDate(value, ctx);
    case "TIMESTAMP_MINUTES":
      return formatTimestampMinutes(value, ctx);
    case "TIMESTAMP_SECONDS":
      return formatTimestampSeconds(value, ctx);
    case "CURRENCY":
      return formatCurrency(value, ctx);
    case "CURRENCY_PLAIN":
      return formatNumber(value, ctx, 2);
    case "NUMBER":
      return formatNumber(value, ctx);
    case "PERCENTAGE":
      return formatPercentage(value, ctx);
    case "PERCENTAGE_DECIMAL":
      return formatPercentageDecimal(value, ctx);
    // All of these resolve a referenced entity to its display text.
    case "SHOW_DISPLAYNAME":
    case "SHOW_LIST_OF_DISPLAYNAMES":
    case "ADDRESS_BOOK":
    case "AUFTRAG_POSITION":
    case "EMPLOYEE":
    case "COST1":
    case "COST2":
    case "CUSTOMER":
    case "GROUP":
    case "KONTO":
    case "PROJECT":
    case "TASK_PATH":
    case "USER":
      return formatDisplayName(value);
    default:
      return formatDisplayName(value);
  }
}

const collators = new Map<string, Intl.Collator>();

/**
 * Orders two texts as the user's language does — case- and accent-insensitive, digits by value
 * ("Kunde 9" before "Kunde 10") — for values listed alphabetically.
 */
export function compareText(a: string, b: string, ctx: FormatContext): number {
  let collator = collators.get(ctx.locale);
  if (!collator) {
    collator = new Intl.Collator(ctx.locale, {
      sensitivity: "base",
      numeric: true,
    });
    collators.set(ctx.locale, collator);
  }
  return collator.compare(a, b);
}
