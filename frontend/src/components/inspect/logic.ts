// Logic thuần Inspect: quyền, parse giá trị biến, layout diagram
// (stage chứa step, sentry là kim cương trên connector thật).
// Test ở logic.test.ts.

import type {
  InspectConnector, InspectDiagramElement, InspectVariable,
} from './api';

export function canAccessInspect(groups: string): boolean {
  const set = new Set(groups.split(',').map((g) => g.trim()).filter(Boolean));
  return set.has('access-inspect') || set.has('access-design')
    || set.has('admin');
}

/** Parse text người dùng nhập thành JSON nếu được, không thì string. */
export function parseVariableValue(text: string): unknown {
  const trimmed = text.trim();
  if (trimmed === '') return '';
  try {
    return JSON.parse(trimmed) as unknown;
  } catch {
    return text;
  }
}

export function formatValue(value: unknown): string {
  if (value === null || value === undefined) return '—';
  if (typeof value === 'string') return value;
  return JSON.stringify(value);
}

/** Biến hệ thống (marker test run, tiền tố _) không hiện ở UI. */
export function visibleVariables(
  variables: InspectVariable[],
): InspectVariable[] {
  return variables.filter((v) => !v.name.startsWith('_'));
}

/** Tên hiển thị cho activity id; không trả raw id nếu có tên. */
export function activityNames(
  ids: string[], diagram: InspectDiagramElement[], names?: string[],
): string[] {
  if (names && names.length > 0) return names;
  const byId = new Map(diagram.map((e) => [e.id, e.name]));
  return ids.map((id) => byId.get(id) ?? id);
}

export interface PlacedElement extends InspectDiagramElement {
  px: number; py: number; pw: number; ph: number;
}

export interface PlacedConnector extends InspectConnector {
  path: string; labelX: number; labelY: number;
}

const STEP_W = 184;
const STEP_H = 48;
const SENTRY_SIZE = 26;
const STAGE_PAD = 16;
const STAGE_HEAD = 34;
const GAP = 30;
const MARGIN = 10;

export function kindOf(element: InspectDiagramElement): string {
  return element.kind
    ?? (element.elementType === 'Stage' ? 'stage' : 'step');
}

/**
 * Layout diagram thật: CMMN stage là khung chứa step/stage con,
 * sentry nằm giữa connector nguồn→đích; BPMN dùng DI nếu có,
 * không thì xếp lớp theo connector. Không còn lưới hộp rời.
 */
export function layoutDiagram(
  elements: InspectDiagramElement[],
  connectors: InspectConnector[] = [],
): {
  placed: PlacedElement[]; links: PlacedConnector[];
  width: number; height: number;
} {
  const byId = new Map(elements.map((e) => [e.id, e]));
  const validLinks = connectors.filter(
    (c) => byId.has(c.sourceId) && byId.has(c.targetId)
      && c.sourceId !== c.targetId);
  const placed = new Map<string, PlacedElement>();
  const hasStage = elements.some((e) => kindOf(e) === 'stage');
  const withDi = elements.filter((e) => e.x != null && e.y != null);

  if (hasStage) {
    layoutStages(elements, placed);
  } else if (withDi.length >= Math.max(1, elements.length / 2)) {
    const minX = Math.min(...withDi.map((e) => e.x ?? 0));
    const minY = Math.min(...withDi.map((e) => e.y ?? 0));
    elements.forEach((e, index) => {
      if (kindOf(e) === 'sentry') return;
      placed.set(e.id, {
        ...e,
        px: (e.x ?? minX + index * (STEP_W + GAP)) - minX + MARGIN,
        py: (e.y ?? minY) - minY + MARGIN,
        pw: e.width ?? STEP_W,
        ph: e.height ?? STEP_H,
      });
    });
  } else {
    layoutLayered(elements, validLinks, placed);
  }

  placeSentries(elements, validLinks, placed);
  let orphanY = Math.max(0,
    ...[...placed.values()].map((e) => e.py + e.ph)) + GAP;
  for (const e of elements) {
    if (!placed.has(e.id)) {
      placed.set(e.id, {
        ...e, px: MARGIN, py: orphanY, pw: STEP_W, ph: STEP_H,
      });
      orphanY += STEP_H + GAP;
    }
  }

  const list = elements
    .map((e) => placed.get(e.id))
    .filter((e): e is PlacedElement => Boolean(e));
  const order: Record<string, number> = { stage: 0, step: 1, sentry: 2 };
  list.sort((a, b) => (order[kindOf(a)] ?? 1) - (order[kindOf(b)] ?? 1));
  const width = Math.max(...list.map((e) => e.px + e.pw), 320) + MARGIN;
  const height = Math.max(...list.map((e) => e.py + e.ph), 120) + MARGIN;
  const links = validLinks.map((c) => ({
    ...c,
    ...connectorPath(placed.get(c.sourceId)!, placed.get(c.targetId)!),
  }));
  return { placed: list, links, width, height };
}

function layoutStages(
  elements: InspectDiagramElement[],
  placed: Map<string, PlacedElement>,
) {
  const children = new Map<string, InspectDiagramElement[]>();
  const roots: InspectDiagramElement[] = [];
  const ids = new Set(elements.map((e) => e.id));
  for (const e of elements) {
    if (kindOf(e) === 'sentry') continue;
    if (e.parentId && ids.has(e.parentId) && e.parentId !== e.id) {
      const list = children.get(e.parentId) ?? [];
      list.push(e);
      children.set(e.parentId, list);
    } else {
      roots.push(e);
    }
  }
  const measure = (e: InspectDiagramElement): { w: number; h: number } => {
    if (kindOf(e) !== 'stage') return { w: STEP_W, h: STEP_H };
    const kids = children.get(e.id) ?? [];
    if (kids.length === 0) return { w: STEP_W + STAGE_PAD * 2, h: 84 };
    const sizes = kids.map(measure);
    return {
      w: Math.max(...sizes.map((s) => s.w)) + STAGE_PAD * 2,
      h: STAGE_HEAD + sizes.reduce((sum, s) => sum + s.h, 0)
        + GAP * (kids.length - 1) + STAGE_PAD,
    };
  };
  const place = (e: InspectDiagramElement, x: number, y: number) => {
    const size = measure(e);
    placed.set(e.id, { ...e, px: x, py: y, pw: size.w, ph: size.h });
    if (kindOf(e) !== 'stage') return;
    let cy = y + STAGE_HEAD;
    for (const kid of children.get(e.id) ?? []) {
      place(kid, x + STAGE_PAD, cy);
      cy += measure(kid).h + GAP;
    }
  };
  let x = MARGIN;
  for (const root of roots) {
    place(root, x, MARGIN);
    x += measure(root).w + GAP;
  }
}

function layoutLayered(
  elements: InspectDiagramElement[],
  connectors: InspectConnector[],
  placed: Map<string, PlacedElement>,
) {
  const steps = elements.filter((e) => kindOf(e) !== 'sentry');
  const depth = new Map<string, number>(steps.map((e) => [e.id, 0]));
  for (let round = 0; round < steps.length; round += 1) {
    let changed = false;
    for (const c of connectors) {
      const next = (depth.get(c.sourceId) ?? 0) + 1;
      if (depth.has(c.targetId) && next > (depth.get(c.targetId) ?? 0)) {
        depth.set(c.targetId, next);
        changed = true;
      }
    }
    if (!changed) break;
  }
  const rows = new Map<number, number>();
  for (const e of steps) {
    const d = depth.get(e.id) ?? 0;
    const row = rows.get(d) ?? 0;
    rows.set(d, row + 1);
    placed.set(e.id, {
      ...e,
      px: MARGIN + d * (STEP_W + GAP + 24),
      py: MARGIN + row * (STEP_H + GAP),
      pw: STEP_W,
      ph: STEP_H,
    });
  }
}

function center(e: PlacedElement): { x: number; y: number } {
  return { x: e.px + e.pw / 2, y: e.py + e.ph / 2 };
}

function placeSentries(
  elements: InspectDiagramElement[],
  connectors: InspectConnector[],
  placed: Map<string, PlacedElement>,
) {
  for (const e of elements) {
    if (kindOf(e) !== 'sentry' || placed.has(e.id)) continue;
    const incoming = connectors.find((c) => c.targetId === e.id);
    const outgoing = connectors.find((c) => c.sourceId === e.id);
    const from = incoming ? placed.get(incoming.sourceId) : undefined;
    const to = outgoing ? placed.get(outgoing.targetId) : undefined;
    // Entry sentry sits just above its target step; exit sentry on
    // the target stage border — never on top of another step.
    const isExit = outgoing?.kind === 'sentry-exit';
    const cx = to
      ? isExit ? to.px : center(to).x
      : from ? center(from).x : MARGIN + SENTRY_SIZE;
    const cy = to
      ? isExit ? center(to).y : to.py - GAP / 2
      : from ? center(from).y + GAP : MARGIN + SENTRY_SIZE;
    placed.set(e.id, {
      ...e, px: cx - SENTRY_SIZE / 2, py: cy - SENTRY_SIZE / 2,
      pw: SENTRY_SIZE, ph: SENTRY_SIZE,
    });
  }
}

/** Đường gấp khúc mép nguồn → mép đích + điểm đặt nhãn. */
export function connectorPath(
  from: PlacedElement, to: PlacedElement,
): { path: string; labelX: number; labelY: number } {
  const a = center(from);
  const b = center(to);
  if (Math.abs(b.y - a.y) >= Math.abs(b.x - a.x)) {
    const y1 = b.y >= a.y ? from.py + from.ph : from.py;
    const y2 = b.y >= a.y ? to.py : to.py + to.ph;
    const midY = (y1 + y2) / 2;
    return {
      path: `M ${a.x} ${y1} L ${a.x} ${midY} L ${b.x} ${midY} L ${b.x} ${y2}`,
      labelX: (a.x + b.x) / 2 + 4,
      labelY: midY - 4,
    };
  }
  const x1 = b.x >= a.x ? from.px + from.pw : from.px;
  const x2 = b.x >= a.x ? to.px : to.px + to.pw;
  const midX = (x1 + x2) / 2;
  return {
    path: `M ${x1} ${a.y} L ${midX} ${a.y} L ${midX} ${b.y} L ${x2} ${b.y}`,
    labelX: midX + 4,
    labelY: (a.y + b.y) / 2 - 4,
  };
}

/** Zoom/pan state for the diagram viewport (fit = scale 1, centred). */
export interface DiagramView { scale: number; cx: number; cy: number }

export const FIT_VIEW: DiagramView = { scale: 1, cx: 0.5, cy: 0.5 };

export function clampZoom(scale: number): number {
  return Math.min(4, Math.max(0.4, scale));
}

/**
 * SVG viewBox for a diagram of width×height under zoom/pan. At fit
 * the whole diagram is visible and centred by preserveAspectRatio;
 * zooming shrinks the box around the pan centre (fractions of the
 * diagram size, clamped so the box stays near the diagram).
 */
export function diagramViewBox(
  width: number, height: number, view: DiagramView,
): { x: number; y: number; w: number; h: number; text: string } {
  const scale = clampZoom(view.scale);
  const w = width / scale;
  const h = height / scale;
  const cx = Math.min(1.2, Math.max(-0.2, view.cx)) * width;
  const cy = Math.min(1.2, Math.max(-0.2, view.cy)) * height;
  const x = cx - w / 2;
  const y = cy - h / 2;
  return { x, y, w, h, text: `${x} ${y} ${w} ${h}` };
}
