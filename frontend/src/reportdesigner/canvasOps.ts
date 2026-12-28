import {
  round1, type ElementRef, type Guide, type LocalIssue,
} from "./designerModel";
import {
  mm, type ReportDefinition, type ReportElement,
} from "./reportTypes";

/** Free-form canvas operations (parity A1-A5): pure definition
 * transforms so the shell stays a thin view and every operation
 * rides the same undo history. Geometry stays canonical mm in
 * the IR; pt is an authoring unit converted at the edge
 * (1pt = 25.4/72 mm), so old definitions open unchanged. */

export const MM_PER_PT = 25.4 / 72;
export const mmToPt = (valueMm: number): number =>
  Math.round((valueMm / MM_PER_PT) * 10) / 10;
export const ptToMm = (valuePt: number): number =>
  round1(valuePt * MM_PER_PT);

export { hyperlinkUrlIssue, type HyperlinkIssue }
  from "./reportTypes";

/* ------------------------------------------------------------------ */
/* Element grouping: wrap the selection of one band into a           */
/* CONTAINER (existing IR + compiler frame, children carry           */
/* container-relative coordinates); ungroup unwraps with the         */
/* offset restored. Types the container contract bans (table,        */
/* chart, nested container, ...) refuse the whole operation          */
/* instead of producing an invalid definition.                       */
/* ------------------------------------------------------------------ */

export const GROUP_BANNED_TYPES = [
  "CONTAINER", "SUBREPORT", "PAGE_BREAK", "TABLE", "CHART",
  "MATRIX", "CROSSTAB", "SPARKLINE", "MAP", "TOC", "PAGE_NUMBER",
] as const;

export type GroupResult =
  | { ok: true; def: ReportDefinition; refs: ElementRef[] }
  | { ok: false; reason: "selection" | "band" | "type" | "limit" };

let groupSequence = 0;

export function groupElements(
  def: ReportDefinition, refs: ElementRef[],
): GroupResult {
  if (refs.length < 2) return { ok: false, reason: "selection" };
  if (refs.length > 20) return { ok: false, reason: "limit" };
  const bandKey = refs[0].bandKey;
  if (refs.some((r) => r.bandKey !== bandKey)) {
    return { ok: false, reason: "band" };
  }
  const band = def.bands.find((b) => b.key === bandKey);
  if (!band) return { ok: false, reason: "band" };
  const picked = refs.flatMap((ref) => {
    const element = band.elements.find(
      (e) => e.key === ref.elementKey);
    return element ? [element] : [];
  });
  if (picked.length !== refs.length) {
    return { ok: false, reason: "selection" };
  }
  if (picked.some((e) => (GROUP_BANNED_TYPES as readonly string[])
    .includes(e.type))) {
    return { ok: false, reason: "type" };
  }
  const x = Math.min(...picked.map((e) => e.x.value));
  const y = Math.min(...picked.map((e) => e.y.value));
  const right = Math.max(
    ...picked.map((e) => e.x.value + e.width.value));
  const bottom = Math.max(
    ...picked.map((e) => e.y.value + e.height.value));
  const taken = new Set(def.bands.flatMap(
    (b) => b.elements.map((e) => e.key)));
  let key = `group${++groupSequence}`;
  while (taken.has(key)) key = `group${++groupSequence}`;
  const container: ReportElement = {
    key, type: "CONTAINER",
    x: mm(round1(x)), y: mm(round1(y)),
    width: mm(round1(right - x)), height: mm(round1(bottom - y)),
    container: {
      children: picked.map((e) => ({
        ...JSON.parse(JSON.stringify(e)) as ReportElement,
        x: mm(round1(e.x.value - x)),
        y: mm(round1(e.y.value - y)),
      })),
    },
  };
  const pickedKeys = new Set(picked.map((e) => e.key));
  const insertAt = Math.min(...picked.map(
    (e) => band.elements.findIndex((el) => el.key === e.key)));
  const rest = band.elements.filter((e) => !pickedKeys.has(e.key));
  const elements = [
    ...rest.slice(0, insertAt), container, ...rest.slice(insertAt),
  ];
  return {
    ok: true,
    def: {
      ...def,
      bands: def.bands.map((b) => (b.key === bandKey
        ? { ...b, elements } : b)),
    },
    refs: [{ bandKey, elementKey: key }],
  };
}

export function ungroupElement(
  def: ReportDefinition, ref: ElementRef,
): GroupResult {
  const band = def.bands.find((b) => b.key === ref.bandKey);
  const container = band?.elements.find(
    (e) => e.key === ref.elementKey);
  if (!band || !container || container.type !== "CONTAINER") {
    return { ok: false, reason: "selection" };
  }
  const children = container.container?.children
    ?? container.container?.elements ?? [];
  if (children.length === 0) return { ok: false, reason: "selection" };
  const taken = new Set(def.bands.flatMap(
    (b) => b.elements.map((e) => e.key)));
  taken.delete(container.key);
  const restored = children.map((child) => {
    let key = child.key;
    let suffix = 1;
    while (taken.has(key)) {
      suffix += 1;
      key = `${child.key}_${suffix}`;
    }
    taken.add(key);
    return {
      ...JSON.parse(JSON.stringify(child)) as ReportElement,
      key,
      x: mm(round1(container.x.value + child.x.value)),
      y: mm(round1(container.y.value + child.y.value)),
    };
  });
  const index = band.elements.findIndex(
    (e) => e.key === container.key);
  const elements = [
    ...band.elements.slice(0, index),
    ...restored,
    ...band.elements.slice(index + 1),
  ];
  return {
    ok: true,
    def: {
      ...def,
      bands: def.bands.map((b) => (b.key === band.key
        ? {
          ...b, elements,
          height: mm(Math.max(b.height.value,
            ...restored.map((e) => e.y.value + e.height.value))),
        } : b)),
    },
    refs: restored.map((e) => ({
      bandKey: band.key, elementKey: e.key,
    })),
  };
}

/* ------------------------------------------------------------------ */
/* Outline reorder: array order is z-order; moving a row moves the   */
/* element within its band only (band order is print semantics).     */
/* ------------------------------------------------------------------ */

export function reorderElement(
  def: ReportDefinition, bandKey: string, elementKey: string,
  toIndex: number,
): ReportDefinition {
  const band = def.bands.find((b) => b.key === bandKey);
  if (!band) return def;
  const from = band.elements.findIndex((e) => e.key === elementKey);
  if (from < 0) return def;
  const to = Math.max(0, Math.min(band.elements.length - 1, toIndex));
  if (to === from) return def;
  const elements = [...band.elements];
  const [moved] = elements.splice(from, 1);
  elements.splice(to, 0, moved);
  return {
    ...def,
    bands: def.bands.map((b) => (b.key === bandKey
      ? { ...b, elements } : b)),
  };
}

/* ------------------------------------------------------------------ */
/* Magnetic snap for resize edges and multi-element drag: the same   */
/* geometry targets as single-element move (printable edges/centre   */
/* + sibling edges/centres), applied to the moving edge/box.         */
/* ------------------------------------------------------------------ */

type Rect = { x: number; y: number; width: number; height: number };

function snapValue(
  value: number, targets: number[], thresholdMm: number,
): { value: number; guideAt: number | null } {
  let best = value;
  let bestDelta = thresholdMm;
  let guideAt: number | null = null;
  for (const target of targets) {
    const delta = Math.abs(target - value);
    if (delta < bestDelta) {
      bestDelta = delta;
      best = target;
      guideAt = target;
    }
  }
  return { value: best, guideAt };
}

/** Adjust a resize delta so the moving edge(s) snap to geometry. */
export function snapResizeDelta(
  rect: Rect, handle: string, dx: number, dy: number,
  others: Rect[], printableMm: number, bandHeightMm: number,
  thresholdMm = 1.6,
): { dx: number; dy: number; guides: Guide[] } {
  const guides: Guide[] = [];
  const xTargets = [0, printableMm / 2, printableMm,
    ...others.flatMap((o) => [o.x, o.x + o.width / 2, o.x + o.width])];
  const yTargets = [0, bandHeightMm,
    ...others.flatMap((o) => [o.y, o.y + o.height / 2, o.y + o.height])];
  let nextDx = dx;
  let nextDy = dy;
  if (handle.includes("e")) {
    const edge = rect.x + rect.width + dx;
    const snapped = snapValue(edge, xTargets, thresholdMm);
    nextDx = round1(snapped.value - rect.x - rect.width);
    if (snapped.guideAt != null) {
      guides.push({ axis: "x", at: snapped.guideAt });
    }
  }
  if (handle.includes("w")) {
    const edge = rect.x + dx;
    const snapped = snapValue(edge, xTargets, thresholdMm);
    nextDx = round1(snapped.value - rect.x);
    if (snapped.guideAt != null) {
      guides.push({ axis: "x", at: snapped.guideAt });
    }
  }
  if (handle.includes("s")) {
    const edge = rect.y + rect.height + dy;
    const snapped = snapValue(edge, yTargets, thresholdMm);
    nextDy = round1(snapped.value - rect.y - rect.height);
    if (snapped.guideAt != null) {
      guides.push({ axis: "y", at: snapped.guideAt });
    }
  }
  if (handle.includes("n")) {
    const edge = rect.y + dy;
    const snapped = snapValue(edge, yTargets, thresholdMm);
    nextDy = round1(snapped.value - rect.y);
    if (snapped.guideAt != null) {
      guides.push({ axis: "y", at: snapped.guideAt });
    }
  }
  return { dx: nextDx, dy: nextDy, guides };
}

/** Snap a multi-element drag by its bounding box. */
export function snapMoveBox(
  box: Rect, dx: number, dy: number, others: Rect[],
  printableMm: number, thresholdMm = 1.6,
): { dx: number; dy: number; guides: Guide[] } {
  const guides: Guide[] = [];
  const xTargets = [0, printableMm / 2, printableMm,
    ...others.flatMap((o) => [o.x, o.x + o.width / 2, o.x + o.width])];
  const yTargets = others.flatMap(
    (o) => [o.y, o.y + o.height / 2, o.y + o.height]);
  const snapAxis = (
    start: number, size: number, delta: number,
    targets: number[], axis: "x" | "y",
  ): number => {
    let best = delta;
    let bestDelta = thresholdMm;
    for (const target of targets) {
      for (const anchor of [0, size / 2, size]) {
        const candidate = target - anchor - start;
        const diff = Math.abs(candidate - delta);
        if (diff < bestDelta) {
          bestDelta = diff;
          best = candidate;
          guides.push({ axis, at: target });
        }
      }
    }
    return round1(best);
  };
  return {
    dx: snapAxis(box.x, box.width, dx, xTargets, "x"),
    dy: snapAxis(box.y, box.height, dy, yTargets, "y"),
    guides: guides.slice(-2),
  };
}

/** Worst realtime issue severity touching one canvas element. */
export function elementIssueSeverity(
  issues: LocalIssue[], bandKey: string, elementKey: string,
): "error" | "warning" | null {
  let found: "error" | "warning" | null = null;
  for (const issue of issues) {
    if (issue.bandKey !== bandKey
      || issue.elementKey !== elementKey) continue;
    if (issue.severity === "error") return "error";
    found = "warning";
  }
  return found;
}
