import type { ReactNode } from "react";
import { HugeiconsIcon } from "@hugeicons/react";
import { CheckmarkCircle02Icon } from "@hugeicons/core-free-icons";
import { cn } from "@/lib/utils";

/** One step of the first steps: its number (a check mark once done), what to do and why. */
export function GettingStartedStep({
  number,
  done,
  doneLabel,
  title,
  info,
}: {
  number: number;
  done?: boolean;
  /** Read out instead of the number once the step is done. */
  doneLabel: string;
  /** What to do, usually a link. */
  title: ReactNode;
  info: string;
}) {
  return (
    <li className="flex gap-3">
      <span
        className={cn(
          "flex size-6 shrink-0 items-center justify-center rounded-full text-xs font-semibold",
          done ? "text-primary" : "bg-primary text-primary-foreground"
        )}
      >
        {done ? (
          <HugeiconsIcon
            icon={CheckmarkCircle02Icon}
            size={22}
            aria-label={doneLabel}
          />
        ) : (
          number
        )}
      </span>
      <div className="min-w-0">
        <div
          className={cn("text-sm font-medium", done && "text-muted-foreground")}
        >
          {title}
        </div>
        <p className="text-muted-foreground">{info}</p>
      </div>
    </li>
  );
}
