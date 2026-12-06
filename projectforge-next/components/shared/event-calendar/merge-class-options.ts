import type { ClassNameInput } from "@fullcalendar/react";
import { cn } from "@/lib/utils";

type ClassOption = ClassNameInput | ((info: never) => ClassNameInput);

function resolve(option: ClassOption, info: unknown): ClassNameInput {
  return typeof option === "function"
    ? (option as (info: unknown) => ClassNameInput)(info)
    : option;
}

/**
 * The options of [base] with those of [extra] laid over: a `*Class` option present in both yields the classes of
 * both (each a string or a function of the part's render info), any other option of [extra] wins.
 */
export function mergeClassOptions<T extends object>(
  base: T,
  extra: object | undefined
): T {
  if (!extra) return base;
  const merged = { ...base } as Record<string, unknown>;
  for (const [key, value] of Object.entries(extra)) {
    const own = merged[key];
    if (key.endsWith("Class") && own != null && value != null) {
      merged[key] = (info: unknown) =>
        cn(resolve(own as ClassOption, info), resolve(value, info)) || null;
    } else {
      merged[key] = value;
    }
  }
  return merged as T;
}
