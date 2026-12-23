// Icon SVG cho canvas BPMN/CMMN (UI-army round4): thay glyph Unicode
// (≡ ☰ ▦ ✉ ⚙ ↻ ‖ ⚑ ≋ ⚡...) vốn lệch baseline/cỡ theo font hệ điều
// hành và trùng nghĩa giữa các loại node. Một bộ path 24x24 nét
// stroke 1.6, cùng tâm quang học, dùng chung hai editor; palette
// React dùng antd icon tương ứng nghĩa (round3).
import {
  append as svgAppend, attr as svgAttr, create as svgCreate,
} from 'tiny-svg';

export type CanvasIconKind =
  | 'code' | 'audit' | 'table' | 'businessRule' | 'task'
  | 'callActivity' | 'caseTask' | 'send' | 'receive' | 'manual'
  | 'service' | 'http' | 'signal' | 'variable' | 'bolt'
  | 'userEvent' | 'flag' | 'document' | 'planning' | 'loop'
  | 'multiSequential' | 'multiParallel' | 'compensation'
  | 'adhoc' | 'envelope' | 'manualActivation' | 'discretionary'
  | 'nonBlocking' | 'plus';

/** Path data thuần (test được không cần DOM), khung 24x24. */
export const CANVAS_ICON_PATHS: Record<CanvasIconKind, string[]> = {
  code: ['M8 6 L3 12 L8 18', 'M16 6 L21 12 L16 18', 'M13.5 4 L10.5 20'],
  audit: [
    'M5 4 H19 V20 H5 Z', 'M8 9.5 L10 11.5 L14 7.5', 'M8 16 H16',
  ],
  table: [
    'M4 5 H20 V19 H4 Z', 'M4 10 H20', 'M9.5 10 V19', 'M15 10 V19',
  ],
  businessRule: [
    'M4 5 H20 V19 H4 Z', 'M4 10 H20', 'M12 10 V19', 'M7 15 H9',
  ],
  task: ['M5 6 H19 V18 H5 Z', 'M8 10 H16', 'M8 14 H13'],
  callActivity: ['M8 8 H20 V20 H8 Z', 'M4 4 H16 V16'],
  caseTask: ['M4 7 H10 L12 10 H20 V19 H4 Z', 'M4 10 H20'],
  send: ['M3 12 L21 4 L14 20 L11 14 Z', 'M11 14 L21 4'],
  receive: [
    'M3 14 H8 L10 17 H14 L16 14 H21 V20 H3 Z',
    'M12 3 V11', 'M8.5 7.5 L12 11 L15.5 7.5',
  ],
  manual: [
    'M7 11 V6', 'M10.5 11 V4.5', 'M14 11 V5', 'M17.5 12 V7',
    'M7 11 C7 17 9 20.5 12.5 20.5 C16 20.5 18 17.5 18 12',
    'M7 14 L4.5 11.5',
  ],
  service: [
    'M8 12 A4 4 0 1 0 16 12 A4 4 0 1 0 8 12',
    'M12 2.5 V5.5', 'M12 18.5 V21.5', 'M2.5 12 H5.5',
    'M18.5 12 H21.5', 'M5.3 5.3 L7.4 7.4', 'M16.6 16.6 L18.7 18.7',
    'M18.7 5.3 L16.6 7.4', 'M7.4 16.6 L5.3 18.7',
  ],
  http: [
    'M4 8 H17', 'M13.5 4.5 L17 8 L13.5 11.5',
    'M20 16 H7', 'M10.5 12.5 L7 16 L10.5 19.5',
  ],
  signal: [
    'M5 10 A10 10 0 0 1 19 10', 'M8 14 A6 6 0 0 1 16 14',
    'M11 18.2 A1.2 1.2 0 1 0 13.4 18.2 A1.2 1.2 0 1 0 11 18.2',
  ],
  variable: ['M6 5 L18 19', 'M18 5 L6 19'],
  bolt: ['M13 2 L5 13.5 H10.5 L9.5 22 L19 10 H13.5 Z'],
  userEvent: [
    'M8.5 8 A3.5 3.5 0 1 0 15.5 8 A3.5 3.5 0 1 0 8.5 8',
    'M5 20 C6 15.5 18 15.5 19 20',
  ],
  flag: ['M6 21 V4', 'M6 5 H17 L14 9 L17 13 H6'],
  document: [
    'M7 3 H14 L18 7 V21 H7 Z', 'M14 3 V7 H18',
    'M10 12 H15', 'M10 16 H15',
  ],
  planning: [
    'M4 4 H11 V11 H4 Z', 'M13 4 H20 V11 H13 Z',
    'M4 13 H11 V20 H4 Z', 'M13 13 H20 V20 H13 Z',
  ],
  loop: ['M20 12 A8 8 0 1 1 17.7 6.4', 'M20 3 V7 H16'],
  multiSequential: ['M5 7 H19', 'M5 12 H19', 'M5 17 H19'],
  multiParallel: ['M7 5 V19', 'M12 5 V19', 'M17 5 V19'],
  compensation: ['M9 5 L4 10 L9 15', 'M4 10 H14 A6 6 0 0 1 14 22 H11'],
  adhoc: ['M3 12 C6 7 9 7 12 12 C15 17 18 17 21 12'],
  envelope: ['M3 6 H21 V18 H3 Z', 'M3 7 L12 13 L21 7'],
  manualActivation: ['M8 5 L19 12 L8 19 Z'],
  discretionary: ['M12 4 L20 12 L12 20 L4 12 Z'],
  nonBlocking: ['M8 5 V19', 'M16 5 V19'],
  plus: ['M12 5 V19', 'M5 12 H19'],
};

/** Icon tô đặc thay vì nét (bolt đọc rõ ở cỡ nhỏ). */
const FILLED: ReadonlySet<CanvasIconKind> = new Set(['bolt']);

/**
 * Vẽ icon tâm (cx, cy), cạnh `size` px. Nét #333 như shape canvas,
 * không phụ thuộc font; `className` để test/QA nhận diện.
 */
export function drawCanvasIcon(
  parent: SVGElement, kind: CanvasIconKind,
  cx: number, cy: number, size = 18,
): SVGElement {
  const g = svgCreate('g');
  svgAttr(g, {
    class: `canvas-icon canvas-icon-${kind}`,
    transform: `translate(${cx - size / 2} ${cy - size / 2})`
      + ` scale(${size / 24})`,
    fill: 'none', stroke: '#333', 'stroke-width': 1.6,
    'stroke-linecap': 'round', 'stroke-linejoin': 'round',
    'pointer-events': 'none',
  });
  for (const d of CANVAS_ICON_PATHS[kind]) {
    const path = svgCreate('path');
    svgAttr(path, FILLED.has(kind)
      ? { d, fill: '#333' }
      : { d });
    svgAppend(g, path);
  }
  svgAppend(parent, g);
  return g;
}

/** Hành động context pad diagram-js (ngoài React, html entry). */
export type ContextPadIconKind =
  | 'connect' | 'delete' | 'appendTask' | 'appendGateway'
  | 'appendMilestone' | 'appendEnd' | 'duplicate';

/**
 * Path 24x24 cho context pad, dùng lại path canvas khi nghĩa trùng
 * (task/gateway thoi/milestone cờ/duplicate hai khung/xoá dấu x);
 * connect là mũi tên phải, appendEnd là vòng tròn tâm đặc — đúng
 * hình node kết thúc. Không glyph text ::before (F3 BLOCKED hunk).
 */
export const CONTEXT_PAD_ICON_PATHS: Record<ContextPadIconKind, string[]> = {
  connect: ['M4 12 H18', 'M13 6 L19 12 L13 18'],
  delete: CANVAS_ICON_PATHS.variable,
  appendTask: CANVAS_ICON_PATHS.task,
  appendGateway: CANVAS_ICON_PATHS.discretionary,
  appendMilestone: CANVAS_ICON_PATHS.flag,
  appendEnd: [
    'M5 12 A7 7 0 1 0 19 12 A7 7 0 1 0 5 12',
    'M9.5 12 A2.5 2.5 0 1 0 14.5 12 A2.5 2.5 0 1 0 9.5 12',
  ],
  duplicate: CANVAS_ICON_PATHS.callActivity,
};

/** SVG inline 14px cho html entry context pad; nhãn chữ vẫn ở span. */
export function contextPadIconSvg(kind: ContextPadIconKind): string {
  const paths = CONTEXT_PAD_ICON_PATHS[kind]
    .map((d) => `<path d="${d}"/>`).join('');
  const filled = kind === 'appendEnd'
    ? '<circle cx="12" cy="12" r="2.6" fill="currentColor" stroke="none"/>'
    : '';
  return `<svg class="bpmn-pad-icon" data-icon="context-pad:${kind}"`
    + ' width="14" height="14" viewBox="0 0 24 24" fill="none"'
    + ' stroke="currentColor" stroke-width="1.8" stroke-linecap="round"'
    + ` stroke-linejoin="round" aria-hidden="true">${paths}${filled}</svg>`;
}

/** Snapshot scene tối thiểu cho linter (LINTER-DOM-TRANSFER mục 5). */
export interface SceneSnapshot {
  nodes: {
    id: string; type: string; label: string;
    x: number; y: number; w: number; h: number;
    parentId: string | null; hidden: boolean;
    boundaryHostId: string | null;
    labelScrollW: number; labelClientW: number;
  }[];
  edges: {
    id: string; type: string; sourceId: string; targetId: string;
    waypoints: { x: number; y: number }[]; label: string;
  }[];
  viewport: { x: number; y: number; w: number; h: number; scale: number };
  bounds: { x: number; y: number; w: number; h: number };
  container: { w: number; h: number };
}

interface SceneElementLike {
  id: string; type?: string; name?: string;
  x?: number; y?: number; width?: number; height?: number;
  waypoints?: { x: number; y: number }[];
  source?: { id: string }; target?: { id: string };
  parent?: { id: string } | null; host?: { id: string } | null;
  hidden?: boolean; diffGhost?: boolean;
}

/**
 * Dựng snapshot thuần từ elementRegistry + viewbox; chỉ đọc, không
 * sửa graph/XML. `labelWidth` đo SVG text thật ở nơi gọi (diagram.ts)
 * để labelScrollW không phải ước lượng ký tự.
 */
export function buildSceneSnapshot(
  elements: SceneElementLike[],
  viewbox: { x: number; y: number; width: number; height: number;
    scale?: number; outer?: { width: number; height: number } },
  container: { w: number; h: number },
  labelWidth?: (el: SceneElementLike) => number,
): SceneSnapshot {
  const nodes: SceneSnapshot['nodes'] = [];
  const edges: SceneSnapshot['edges'] = [];
  for (const el of elements) {
    if (!el.type || el.diffGhost) continue;
    if (el.waypoints) {
      edges.push({
        id: el.id, type: el.type,
        sourceId: el.source?.id ?? '', targetId: el.target?.id ?? '',
        waypoints: el.waypoints.map((p) => ({ x: p.x, y: p.y })),
        label: el.name || '',
      });
    } else if (typeof el.x === 'number' && typeof el.y === 'number') {
      const w = el.width || 0;
      nodes.push({
        id: el.id, type: el.type, label: el.name || '',
        x: el.x, y: el.y, w, h: el.height || 0,
        parentId: el.parent?.id ?? null,
        hidden: Boolean(el.hidden),
        boundaryHostId: el.host?.id ?? null,
        labelScrollW: labelWidth ? labelWidth(el) : 0,
        labelClientW: Math.max(0, w - 16),
      });
    }
  }
  const visible = nodes.filter((n) => !n.hidden);
  const bounds = visible.length ? {
    x: Math.min(...visible.map((n) => n.x)),
    y: Math.min(...visible.map((n) => n.y)),
    w: Math.max(...visible.map((n) => n.x + n.w))
      - Math.min(...visible.map((n) => n.x)),
    h: Math.max(...visible.map((n) => n.y + n.h))
      - Math.min(...visible.map((n) => n.y)),
  } : { x: 0, y: 0, w: 0, h: 0 };
  return {
    nodes, edges, bounds, container,
    viewport: {
      x: viewbox.x, y: viewbox.y, w: viewbox.width, h: viewbox.height,
      scale: viewbox.scale
        ?? (viewbox.outer && viewbox.width
          ? viewbox.outer.width / viewbox.width : 1),
    },
  };
}
