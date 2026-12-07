import { CHART_ROLE } from "@/lib/charts/roles";

/**
 * The stroke of the burn-up line: red above the budget, the curve's colour below — a vertical gradient with a hard
 * stop at [stop] (see overBudgetStop). Called as a function, not rendered as a component, so recharts sees a plain
 * `<defs>` child.
 */
export function overBudgetGradient(id: string, stop: number) {
  return (
    <defs>
      <linearGradient id={id} x1="0" y1="0" x2="0" y2="1">
        <stop offset={0} style={{ stopColor: CHART_ROLE.deficit }} />
        <stop offset={stop} style={{ stopColor: CHART_ROLE.deficit }} />
        <stop offset={stop} style={{ stopColor: "var(--color-cumulative)" }} />
        <stop offset={1} style={{ stopColor: "var(--color-cumulative)" }} />
      </linearGradient>
    </defs>
  );
}
