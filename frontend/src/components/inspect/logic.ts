// Logic thuần Inspect: quyền, parse giá trị biến, layout diagram
// (stage chứa step, sentry là kim cương trên connector thật).
// Test ở logic.test.ts.

import type {
  InspectConnector, InspectDiagramElement, InspectVariable,
} from './api';
import { formatDateTime, t as tr } from '../../i18n';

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
// Cao hơn để nhãn node xuống tối đa 2 dòng thay vì cắt một dòng
// (UI9C: node nhỏ + nhãn cắt "Phê duyệt hồ sơ đề nghị m…").
const STEP_H = 56;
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

  const diWidth = withDi.length
    ? Math.max(...withDi.map((e) => (e.x ?? 0) + (e.width ?? STEP_W)))
      - Math.min(...withDi.map((e) => e.x ?? 0)) : 0;
  const diHeight = withDi.length
    ? Math.max(...withDi.map((e) => (e.y ?? 0) + (e.height ?? STEP_H)))
      - Math.min(...withDi.map((e) => e.y ?? 0)) : 0;
  if (hasStage) {
    layoutStages(elements, placed);
  } else if (withDi.length >= Math.max(1, elements.length / 2)
      && diWidth <= Math.max(720, diHeight * 2.4)) {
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
  // Fit thật: viewBox ôm đúng nội dung + margin đều hai phía.
  // Min-width/height cũ (320/120) đệm trống một phía làm sơ đồ ít
  // node lệch trái/trên thay vì căn giữa khung (S9-I1, đo lệch tâm
  // -91px desktop / -44px mobile trước sửa).
  const width = list.length
    ? Math.max(...list.map((e) => e.px + e.pw)) + MARGIN : 320;
  const height = list.length
    ? Math.max(...list.map((e) => e.py + e.ph)) + MARGIN : 120;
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
  // Steps inside a stage flow in two columns once there are enough
  // of them, so a tall single column does not leave the diagram
  // viewport mostly empty on both sides (wave1b ui-1).
  const colsOf = (kids: InspectDiagramElement[]): number => (
    kids.length >= 4 && kids.every((k) => kindOf(k) !== 'stage')
      ? 2 : 1);
  const measure = (e: InspectDiagramElement): { w: number; h: number } => {
    if (kindOf(e) !== 'stage') return { w: STEP_W, h: STEP_H };
    const kids = children.get(e.id) ?? [];
    if (kids.length === 0) return { w: STEP_W + STAGE_PAD * 2, h: 84 };
    const sizes = kids.map(measure);
    const cols = colsOf(kids);
    const rows = Math.ceil(kids.length / cols);
    const colW = Math.max(...sizes.map((s) => s.w));
    let h = STAGE_HEAD + STAGE_PAD;
    for (let r = 0; r < rows; r += 1) {
      h += Math.max(...sizes.slice(r * cols, (r + 1) * cols)
        .map((s) => s.h)) + (r > 0 ? GAP : 0);
    }
    return { w: colW * cols + GAP * (cols - 1) + STAGE_PAD * 2, h };
  };
  const place = (e: InspectDiagramElement, x: number, y: number) => {
    const size = measure(e);
    placed.set(e.id, { ...e, px: x, py: y, pw: size.w, ph: size.h });
    if (kindOf(e) !== 'stage') return;
    const kids = children.get(e.id) ?? [];
    const cols = colsOf(kids);
    const colW = kids.length
      ? Math.max(...kids.map((k) => measure(k).w)) : STEP_W;
    let cy = y + STAGE_HEAD;
    for (let r = 0; r * cols < kids.length; r += 1) {
      const row = kids.slice(r * cols, (r + 1) * cols);
      row.forEach((kid, c) => {
        place(kid, x + STAGE_PAD + c * (colW + GAP), cy);
      });
      cy += Math.max(...row.map((k) => measure(k).h)) + GAP;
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
  // Wide flows wrap into bands of at most 3 columns so node text
  // stays readable at fit-to-view instead of a thin strip. Từ 5
  // bước đã xuống băng (UI9C: 5 node một hàng ở fit chỉ còn ~0,67x,
  // chữ node ~9px); 3 cột cho tỉ lệ ~1x trong khung desktop.
  const maxDepth = Math.max(0, ...depth.values());
  const cols = steps.length > 4 ? Math.min(3, maxDepth + 1)
    : maxDepth + 1;
  const rowsPerDepth = new Map<number, number>();
  steps.forEach((e) => {
    const d = depth.get(e.id) ?? 0;
    rowsPerDepth.set(d, (rowsPerDepth.get(d) ?? 0) + 1);
  });
  const bandRows = Math.max(1, ...rowsPerDepth.values());
  const rows = new Map<number, number>();
  for (const e of steps) {
    const d = depth.get(e.id) ?? 0;
    const row = rows.get(d) ?? 0;
    rows.set(d, row + 1);
    placed.set(e.id, {
      ...e,
      px: MARGIN + (d % cols) * (STEP_W + GAP + 24),
      py: MARGIN + (Math.floor(d / cols) * bandRows + row)
        * (STEP_H + GAP),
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

/**
 * Giờ địa phương dễ đọc thay ISO UTC thô. Delegate to the shared
 * i18n formatter (same as Work/Hub): it parses naive server
 * timestamps as UTC and renders VI in Asia/Ho_Chi_Minh regardless
 * of the browser zone — a local Intl format without timeZone
 * showed UTC on a UTC browser while Work/Hub showed VN time for
 * the same case (GF-4).
 */
export function formatLocalTime(value?: string | null): string {
  if (!value) return '—';
  return formatDateTime(value, {
    day: '2-digit', month: '2-digit', year: 'numeric',
    hour: '2-digit', minute: '2-digit',
  });
}

/** Như formatLocalTime nhưng có giây: phân biệt phiên cùng tên
 *  bắt đầu trong cùng một phút ở danh sách trái. */
export function formatLocalTimeWithSeconds(
  value?: string | null,
): string {
  if (!value) return '—';
  return formatDateTime(value, {
    day: '2-digit', month: '2-digit',
    hour: '2-digit', minute: '2-digit', second: '2-digit',
  });
}

export const VARIABLE_PREVIEW_CHARS = 160;

/** Giá trị dài: preview cắt ngắn, mở đầy đủ khi người dùng chủ động. */
export function variablePreview(value: unknown): {
  text: string; isLong: boolean;
} {
  const text = formatValue(value);
  return text.length > VARIABLE_PREVIEW_CHARS
    ? { text: `${text.slice(0, VARIABLE_PREVIEW_CHARS)}…`, isLong: true }
    : { text, isLong: false };
}

export function isFinishedStatus(status?: string | null): boolean {
  return status === 'completed' || status === 'terminated';
}

/** Nhãn loại biến theo locale, không hiện tên lớp Java (ui-4). */
export function variableTypeLabel(type?: string | null): string {
  switch ((type ?? '').toLowerCase()) {
    case 'string': return tr('inspect.varTypeString');
    case 'integer': case 'long': case 'double': case 'float':
    case 'bigdecimal': case 'short': case 'byte':
      return tr('inspect.varTypeNumber');
    case 'boolean': return tr('inspect.varTypeBoolean');
    case 'date': case 'instant': case 'localdatetime':
      return tr('inspect.varTypeDate');
    case 'arraylist': case 'list': case 'linkedlist':
      return tr('inspect.varTypeList');
    case 'hashmap': case 'map': case 'linkedhashmap':
      return tr('inspect.varTypeMap');
    case 'null': case '': return tr('inspect.varTypeNull');
    default: return tr('inspect.varTypeMap');
  }
}

/** Nhãn liên kết người/nhóm theo locale (starter: -> Người bắt đầu). */
export function identityLinkLabel(type?: string | null): string {
  switch ((type ?? '').toLowerCase()) {
    case 'starter': return tr('inspect.linkStarter');
    case 'assignee': return tr('inspect.linkAssignee');
    case 'candidate': return tr('inspect.linkCandidate');
    case 'owner': return tr('inspect.linkOwner');
    default: return '';
  }
}

/** Deep-link Inspect: #/inspect[/<type>/<id>] (adversarial-7). */
export function inspectHash(type?: string, id?: string): string {
  return type && id
    ? `#/inspect/${type}/${encodeURIComponent(id)}` : '#/inspect';
}

export function parseInspectHash(hash: string): {
  type?: 'case' | 'process'; id?: string;
} | null {
  const match = /^#\/inspect(?:\/(case|process)\/([^/]+))?\/?$/
    .exec(hash);
  if (!match) return null;
  return match[1]
    ? { type: match[1] as 'case' | 'process',
      id: decodeURIComponent(match[2]) }
    : {};
}

/** Phiên được chọn, đúng như hash chỉ định (adv-7 vòng 3). */
export interface InspectRoute {
  type: 'case' | 'process';
  id: string;
}

/**
 * Route từ hash: target khi `#/inspect/<type>/<id>`, null khi
 * `#/inspect` (chưa chọn phiên), undefined khi hash không thuộc
 * Inspect (đang rời khu vực, không đụng selection).
 */
export function inspectRouteFromHash(
  hash: string,
): InspectRoute | null | undefined {
  const parsed = parseInspectHash(hash);
  if (!parsed) return undefined;
  return parsed.type && parsed.id
    ? { type: parsed.type, id: parsed.id } : null;
}

export function sameInspectRoute(
  a: InspectRoute | null | undefined,
  b: InspectRoute | null | undefined,
): boolean {
  return Boolean(a && b && a.type === b.type && a.id === b.id);
}

/**
 * Latest-only guard: mỗi ý định mới (reload list, chọn phiên) lấy
 * một token; completion của token cũ bị bỏ, không ghi đè state/hash
 * của ý định mới hơn. Đây là gốc adv-7: hai reload chồng nhau
 * (StrictMode dev, identity/query/page đổi) từng cùng quyết định
 * selection, lượt sau auto-select phiên đầu đè deep-link.
 */
export class LatestOnly {
  private generation = 0;

  next(): number {
    this.generation += 1;
    return this.generation;
  }

  invalidate(): void {
    this.generation += 1;
  }

  current(): number {
    return this.generation;
  }

  isLatest(token: number): boolean {
    return token === this.generation;
  }
}

export type InspectSelectionDecision =
  | { kind: 'open-route'; target: InspectRoute }
  | { kind: 'open-first'; target: InspectRoute;
    reason: 'auto' | 'search' }
  | { kind: 'keep' }
  | { kind: 'clear' }
  | { kind: 'none' };

/**
 * Quyết định selection sau mỗi lần list tải xong. Hash là nguồn sự
 * thật: route có id thì mở đúng phiên đó bất kể vị trí trong list,
 * trang hiện tại hay list rỗng — không bao giờ thay bằng phiên đầu.
 * Chỉ khi hash không có id mới auto-select phiên đầu, và chỉ khi
 * autoSelect còn bật (tắt sau deep-link hỏng: không tự mở phiên
 * khác thay phiên không tồn tại/không quyền). Search đang lọc mà
 * phiên hiện tại không còn khớp thì chuyển sang kết quả đầu (hoặc
 * clear khi không kết quả) như hành vi ui-8.
 */
export function resolveInspectSelection(input: {
  route: InspectRoute | null | undefined;
  current: InspectRoute | null;
  items: readonly InspectRoute[];
  query: string;
  /** Reload này do query vừa đổi: search được phép chuyển phiên.
   *  Reload khác (refresh/back-forward/act) không được search đè
   *  phiên hash đang chỉ. */
  searchSelection: boolean;
  autoSelect: boolean;
}): InspectSelectionDecision {
  const { route, current, items, query, searchSelection, autoSelect } =
    input;
  if (route === undefined) return { kind: 'keep' };
  const inItems = (target: InspectRoute | null): boolean => Boolean(
    target && items.some((item) => sameInspectRoute(item, target)));
  if (query && searchSelection) {
    if (items.length === 0) return { kind: 'clear' };
    if (inItems(current)) return { kind: 'keep' };
    if (route && !current && inItems(route)) {
      return { kind: 'open-route', target: route };
    }
    if (current || autoSelect) {
      return { kind: 'open-first', target: items[0], reason: 'search' };
    }
    return { kind: 'none' };
  }
  if (route) {
    return sameInspectRoute(route, current)
      ? { kind: 'keep' }
      : { kind: 'open-route', target: route };
  }
  if (items.length === 0) return { kind: 'clear' };
  if (current) return { kind: 'keep' };
  return autoSelect
    ? { kind: 'open-first', target: items[0], reason: 'auto' }
    : { kind: 'none' };
}

/**
 * Nhãn node sơ đồ: tối đa 2 dòng theo từ, dòng cuối cắt ellipsis
 * khi tên quá dài. Một dòng cắt ở 26 ký tự làm tên bước dài mất
 * nghĩa (UI9C); 2 dòng giữ trọn phần lớn tên bước thật.
 */
export function wrapNodeLabel(
  name: string, maxCharsPerLine = 24,
): string[] {
  const clean = name.trim().replace(/\s+/g, ' ');
  if (clean.length <= maxCharsPerLine) return [clean];
  const words = clean.split(' ');
  const lines: string[] = [];
  let current = '';
  for (const word of words) {
    if (lines.length === 1
        && current.length + 1 + word.length > maxCharsPerLine) {
      const rest = `${current} ${word}`.trim();
      lines.push(rest.length > maxCharsPerLine
        ? `${rest.slice(0, maxCharsPerLine - 1).trimEnd()}…`
        : rest);
      return lines;
    }
    if (current && current.length + 1 + word.length
        > maxCharsPerLine) {
      lines.push(current);
      current = word;
    } else {
      current = current ? `${current} ${word}` : word;
    }
  }
  if (current) lines.push(current.length > maxCharsPerLine
    ? `${current.slice(0, maxCharsPerLine - 1).trimEnd()}…`
    : current);
  return lines.slice(0, 2);
}
