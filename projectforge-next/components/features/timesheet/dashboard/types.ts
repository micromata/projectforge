import type { ComponentProps } from "react";
import type { ListAlternativeView } from "@/lib/page-def/types";

/** The props the list hands its statistics view (see PageDef.alternativeView). */
export type DashboardViewProps = ComponentProps<
  ListAlternativeView["component"]
>;

/** Sets one field of the list's filter, e.g. a click on a person narrowing to them. */
export type ApplyFilter = DashboardViewProps["applyFilter"];
