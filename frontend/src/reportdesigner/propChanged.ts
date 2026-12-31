import type {
  ChartProps, GroupPageBreakPolicy, ReportElement, ReportGroup,
} from "./reportTypes";

/**
 * S6 changed predicates for rows that used to render without a
 * gate (chrome residual R1-R3): chart legend/axis/labels,
 * group-sort display rows, style-library styleKey, switchRow.
 * One rule everywhere: a value counts as changed only when it
 * differs from its default/inherited value, so seeded defaults
 * (chart seed showDataLabels/palette, auto el_ style, blank
 * table switches) never drag an advanced section into Basic,
 * and explicitly re-picking the default is not changed either.
 * propRow/switchRow turn `changed` into the Basic surface +
 * marker; these helpers only decide the boolean.
 */

/** Absent = inherited/default (not changed); present and
 *  different from the default = changed. */
export function changedFromDefault<T>(
  value: T | undefined, defaultValue: T,
): boolean {
  return value !== undefined && value !== defaultValue;
}

/** Legacy legend rule: pie/doughnut/series charts show the
 *  legend unless explicitly turned off. */
export function chartShowLegendDefault(
  chart: ChartProps | undefined,
): boolean {
  return chart?.chartType === "PIE"
    || chart?.chartType === "DOUGHNUT"
    || !!chart?.seriesExpression;
}

export function chartLegendShowChanged(
  chart: ChartProps | undefined,
): boolean {
  return changedFromDefault(
    chart?.showLegend, chartShowLegendDefault(chart));
}

export function chartLegendPositionChanged(
  chart: ChartProps | undefined,
): boolean {
  return changedFromDefault(chart?.legendPosition, "BOTTOM");
}

export function chartGridlinesChanged(
  chart: ChartProps | undefined,
): boolean {
  return changedFromDefault(chart?.showGridlines, false);
}

export function chartAxisTitleChanged(
  title: string | undefined,
): boolean {
  return !!title;
}

/** Step/min/max: absent = auto scale; any authored number
 *  (including 0) is a change. */
export function chartAxisScaleChanged(
  value: number | undefined,
): boolean {
  return value != null;
}

export function chartDataLabelsChanged(
  chart: ChartProps | undefined,
): boolean {
  return changedFromDefault(chart?.showDataLabels, true);
}

/** Group display sub-rows (display mode / merge columns /
 *  repeat header / page-break policy). The group row itself
 *  already surfaces when a group exists; this decides whether
 *  the display block under it is non-default too.
 *  `defaultPolicy` is the policy a group gets without an
 *  explicit pick (master-detail NEW_PAGE_PER_GROUP, else
 *  CONTINUOUS), so an explicit CONTINUOUS under master-detail
 *  still counts as changed. */
export function groupDisplayChanged(
  group: ReportGroup,
  defaultPolicy: GroupPageBreakPolicy,
): boolean {
  return group.displayMode === "MERGE_ROWS"
    || group.displayMode === "NESTED_SUMMARY"
    || (group.mergeColumnKeys ?? []).length > 0
    || group.repeatHeader === false
    || (group.pageBreakPolicy !== undefined
      && group.pageBreakPolicy !== defaultPolicy)
    || (group.startNewPage === true
      && defaultPolicy !== "NEW_PAGE_PER_GROUP");
}

/** Per-element auto style key seeded by patchElementStyle on
 *  first formatting; single source so the seed name and the
 *  changed check cannot drift. */
export function autoElementStyleKey(elementKey: string): string {
  return `el_${elementKey.replace(/[^A-Za-z0-9_]/g, "_")}`;
}

/** Style-library row: a named/shared style pick is changed;
 *  no styleKey, or the element's own auto el_ style seeded by
 *  ordinary formatting, is the default and must not surface. */
export function styleKeyChanged(
  element: Pick<ReportElement, "key" | "styleKey">,
): boolean {
  return !!element.styleKey
    && element.styleKey !== autoElementStyleKey(element.key);
}

/** switchRow: checked state against the switch's seeded
 *  default (zebra/rowNumber/visible/dynamic default off or on
 *  per row; interactive/headerBold/footerBold default on). */
export function switchChanged(
  checked: boolean, defaultChecked: boolean,
): boolean {
  return checked !== defaultChecked;
}
