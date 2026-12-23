// diagram-js canvas cho CMMN editor: renderer + rules + context pad tự vẽ
// (diagram-js MIT, không watermark). Stage/planFragment là container
// (kéo node vào/ra đổi parent theo hình học), sentry là edge dashed +
// diamond nhỏ ở đầu target (entry: trắng, exit: đen) + label
// standardEvent/condition. Palette để React (nhóm icon như BPMN).
/* eslint-disable @typescript-eslint/no-explicit-any */
import { subscribeLocale, t as tr } from '../../i18n';
import Diagram from 'diagram-js';
import ModelingModule from 'diagram-js/lib/features/modeling/index.js';
import MoveModule from 'diagram-js/lib/features/move/index.js';
import ConnectModule from 'diagram-js/lib/features/connect/index.js';
import ContextPadModule from 'diagram-js/lib/features/context-pad/index.js';
import ResizeModule from 'diagram-js/lib/features/resize/index.js';
import LassoToolModule from 'diagram-js/lib/features/lasso-tool/index.js';
import BendpointsModule from 'diagram-js/lib/features/bendpoints/index.js';
import OverlaysModule from 'diagram-js/lib/features/overlays/index.js';
import SnappingModule from 'diagram-js/lib/features/snapping/index.js';
import GridSnappingModule from 'diagram-js/lib/features/grid-snapping/index.js';
import ZoomScrollModule from 'diagram-js/lib/navigation/zoomscroll/index.js';
import MoveCanvasModule from 'diagram-js/lib/navigation/movecanvas/index.js';
import BaseRenderer from 'diagram-js/lib/draw/BaseRenderer.js';
import RuleProvider from 'diagram-js/lib/features/rules/RuleProvider.js';
import {
  append as svgAppend, attr as svgAttr, create as svgCreate,
} from 'tiny-svg';
import {
  CMMN_NODE_TYPES, CmmnEdge, CmmnGraph, CmmnNode, CmmnNodeProps,
  CmmnNodeType, defaultStandardEvent, isContainer, nextCmmnId,
} from './model';
import { fitContainerBoxes, layoutCmmnGraph } from './layout';
import type { CmmnDiffItem } from './xml';
import type { CmmnSimStatus } from './simulation';
import {
  CanvasIconKind, SceneSnapshot, buildSceneSnapshot, contextPadIconSvg,
  drawCanvasIcon,
} from '../canvasIcons';

const STROKE = '#333', FILL = '#fff';

function text(
  parent: SVGElement, value: string, x: number, y: number,
  size = 12, anchor = 'middle',
): SVGElement {
  const el = svgCreate('text');
  // tiny-svg drops text-anchor (CSS-property table); set it directly
  // or labels anchor at their start edge and overflow right (score9).
  el.setAttribute('text-anchor', anchor);
  svgAttr(el, {
    x, y, 'font-size': size,
    'font-family': 'sans-serif', fill: STROKE,
  });
  el.textContent = value || '';
  svgAppend(parent, el);
  return el;
}

/** Wrap a node label into at most maxLines lines that fit maxWidth px
 * (approx. char width at 12px font); overflow ends with an ellipsis so
 * a long name never paints across neighbouring elements. */
export function wrapLabelLines(
  value: string, maxWidth: number, maxLines = 2,
): string[] {
  const textValue = (value || '').trim();
  if (!textValue) return [];
  const maxChars = Math.max(4, Math.floor(maxWidth / 6.5));
  const words = textValue.split(/\s+/);
  const lines: string[] = [];
  let line = '';
  for (const word of words) {
    const candidate = line ? `${line} ${word}` : word;
    if (candidate.length <= maxChars) {
      line = candidate;
    } else {
      if (line) lines.push(line);
      line = word.length > maxChars
        ? `${word.slice(0, maxChars - 1)}…` : word;
      if (lines.length === maxLines) break;
    }
  }
  if (lines.length < maxLines && line) lines.push(line);
  if (lines.length === maxLines) {
    const joined = lines.join(' ');
    if (joined.replace(/…$/, '').length < textValue.length
      && !lines[maxLines - 1].endsWith('…')) {
      lines[maxLines - 1] = `${lines[maxLines - 1]
        .slice(0, Math.max(1, maxChars - 1))}…`;
    }
  }
  return lines.slice(0, maxLines);
}

/** Multi-line centred/anchored label with full text as SVG title. */
function labelText(
  parent: SVGElement, value: string, x: number, y: number,
  maxWidth: number, anchor = 'middle', maxLines = 2,
): void {
  const lines = wrapLabelLines(value, maxWidth, maxLines);
  if (!lines.length) return;
  const el = svgCreate('text');
  el.setAttribute('text-anchor', anchor);
  svgAttr(el, {
    x, y: y - ((lines.length - 1) * 7),
    'font-size': 12, 'font-family': 'sans-serif', fill: STROKE,
  });
  const title = svgCreate('title');
  title.textContent = value;
  svgAppend(el, title);
  lines.forEach((line, index) => {
    const tspan = svgCreate('tspan');
    svgAttr(tspan, { x, dy: index === 0 ? 0 : 14 });
    tspan.textContent = line;
    svgAppend(el, tspan);
  });
  svgAppend(parent, el);
}

function shapeEl(
  parent: SVGElement, tag: string, attrs: Record<string, string | number>,
): SVGElement {
  const el = svgCreate(tag);
  svgAttr(el, { fill: FILL, stroke: STROKE, 'stroke-width': 1.5, ...attrs });
  svgAppend(parent, el);
  return el;
}

/** Hình stage CMMN: rect vát góc trên-trái/dưới-phải. */
function clippedRect(w: number, h: number, clip = 14): string {
  return `M ${clip} 0 L ${w} 0 L ${w} ${h - clip} L ${w - clip} ${h}`
    + ` L 0 ${h} L 0 ${clip} Z`;
}

class Renderer extends BaseRenderer {
  constructor(eventBus: any) {
    super(eventBus, 1500);
  }

  canRender(el: any): boolean {
    return !!el.type;
  }

  drawShape(parent: SVGElement, el: any): SVGElement {
    const { width: w, height: h, name: label, props = {} } = el;
    const g = svgCreate('g');
    svgAppend(parent, g);
    // Decorator plan item control dùng chung mọi type (round4 SVG):
    // # repeatable, ! required (ASCII chuẩn CMMN), manual activation/
    // discretionary/non-blocking là icon; planning badge icon + số.
    const markers: (CanvasIconKind | '#' | '!')[] = [
      ...(props.repeatable ? ['#' as const] : []),
      ...(props.required ? ['!' as const] : []),
      ...(props.manualActivation ? ['manualActivation' as const] : []),
      ...(props.discretionary ? ['discretionary' as const] : []),
      ...(props.blocking === false ? ['nonBlocking' as const] : []),
    ];
    const drawMarkers = (rightX: number, cy: number) => {
      markers.forEach((marker, i) => {
        const cx = rightX - (markers.length - 1 - i) * 15 - 6;
        if (marker === '#' || marker === '!') {
          text(g, marker, cx, cy + 4, 11);
        } else {
          drawCanvasIcon(g, marker, cx, cy, 12);
        }
      });
    };
    const planningBadge = () => {
      if (el.planningCount) {
        const digits = String(el.planningCount).length;
        drawCanvasIcon(g, 'planning', w - 16 - digits * 7, 16, 13);
        text(g, String(el.planningCount), w - 10, 20, 11, 'end');
      }
    };
    switch (el.type as CmmnNodeType) {
      case 'stage':
      case 'planFragment': {
        shapeEl(g, 'path', {
          d: clippedRect(w, h),
          fill: el.type === 'stage' ? '#fffdf5' : '#f7f9fc',
          'stroke-dasharray': el.type === 'planFragment' ? '6 4' : 'none',
          'stroke-width': el.type === 'stage' ? 2 : 1.5,
        });
        // Badge planning và nhãn Tự động cùng góc phải: tách chỗ để
        // không chồng/garbled (badge sát biên, Tự động lùi trái).
        const autoLabel = props.autoComplete ? tr('cmmn.auto') : '';
        const badgeWidth = el.planningCount ? 34 : 0;
        labelText(g, label, 16, 20,
          w - 26 - badgeWidth - (autoLabel ? 64 : 0), 'start', 1);
        if (autoLabel) {
          text(g, autoLabel, w - 10 - badgeWidth, 20, 10, 'end');
        }
        planningBadge();
        drawMarkers(w - 10, h - 13);
        break;
      }
      case 'milestone': {
        // Pentagon nhọn phải.
        shapeEl(g, 'path', {
          d: `M 0 0 L ${w - 18} 0 L ${w} ${h / 2} L ${w - 18} ${h} L 0 ${h} Z`,
          'stroke-dasharray': props.discretionary ? '5 3' : 'none',
        });
        drawCanvasIcon(g, 'flag', 16, h / 2, 18);
        labelText(g, label, w / 2 + 6, h / 2 + 4, w - 44);
        drawMarkers(w - 24, h - 11);
        break;
      }
      case 'caseFileItem': {
        // Document gập góc (case file, không chạy trên engine OSS).
        shapeEl(g, 'path', {
          d: `M 0 0 L ${w - 14} 0 L ${w} 14 L ${w} ${h} L 0 ${h} Z`,
          fill: '#f5f0ff',
          'stroke-dasharray': props.discretionary ? '5 3' : 'none',
        });
        shapeEl(g, 'path', {
          d: `M ${w - 14} 0 L ${w - 14} 14 L ${w} 14`, fill: 'none',
        });
        drawCanvasIcon(g, 'document', 16, 16, 18);
        labelText(g, label, w / 2, h / 2 + 4, w - 24);

        drawMarkers(w - 10, h - 13);
        break;
      }
      case 'userEventListener':
      case 'timerEvent':
      case 'signalEventListener':
      case 'variableEventListener':
      case 'genericEventListener': {
        shapeEl(g, 'circle', {
          cx: 26, cy: h / 2, r: 17,
          'stroke-dasharray': props.discretionary ? '5 3' : 'none',
        });
        shapeEl(g, 'circle', { cx: 26, cy: h / 2, r: 13, fill: 'none' });
        if (el.type === 'timerEvent') {
          shapeEl(g, 'path', {
            d: `M 26 ${h / 2 - 8} L 26 ${h / 2} L 32 ${h / 2 + 3}`,
            fill: 'none',
          });
        } else {
          const icon: CanvasIconKind =
            el.type === 'signalEventListener' ? 'signal'
              : el.type === 'variableEventListener' ? 'variable'
                : el.type === 'genericEventListener' ? 'bolt'
                  : 'userEvent';
          drawCanvasIcon(g, icon, 26, h / 2, 16);
        }
        labelText(g, label, 52, h / 2 + 4, w - 54, 'start',
          markers.length ? 2 : 3);

        drawMarkers(w - 8, h - 13);
        break;
      }
      default: { // tasks
        shapeEl(g, 'rect', {
          x: 0, y: 0, width: w, height: h, rx: 10,
          'stroke-dasharray': props.discretionary ? '5 3' : 'none',
          'stroke-width': el.type === 'caseTask' ? 3 : 1.5,
        });
        if (el.type === 'humanTask') {
          shapeEl(g, 'circle', { cx: 16, cy: 13, r: 5, fill: 'none' });
          shapeEl(g, 'path', { d: 'M 7 26 Q 16 18 25 26', fill: 'none' });
        } else {
          const icon: CanvasIconKind = el.type === 'auditTask' ? 'audit'
            : el.type === 'decisionTask' ? 'table'
              : el.type === 'caseTask' ? 'caseTask'
                : el.type === 'serviceTask' ? 'service'
                  : el.type === 'scriptTask' ? 'code'
                    : el.type === 'httpTask' ? 'http'
                      : el.type === 'task' ? 'task' : 'callActivity';
          drawCanvasIcon(g, icon, 16, 16, 18);
        }
        planningBadge();
        drawMarkers(w - 10, h - 13);
        // Hàng đáy dành cho marker + assignee: nhãn dịch lên khi có
        // hàng đáy, assignee cắt theo bề rộng còn lại (trừ marker).
        const sub = props.assignee;
        labelText(g, label, w / 2,
          h / 2 + (sub || markers.length ? -4 : 4), w - 16);
        if (sub) {
          labelText(g, sub, (w - markers.length * 15) / 2, h - 8,
            w - 16 - markers.length * 15, 'middle', 1);
        }
      }
    }
    return g;
  }

  drawConnection(parent: SVGElement, el: any): SVGElement {
    const pts = el.waypoints || [];
    const g = svgCreate('g');
    svgAppend(parent, g);
    const line = svgCreate('polyline');
    svgAttr(line, {
      points: pts.map((p: any) => `${p.x},${p.y}`).join(' '),
      fill: 'none', stroke: STROKE, 'stroke-width': 1.5,
      'stroke-dasharray': '5 4',
    });
    svgAppend(g, line);
    const title = svgCreate('title');
    title.textContent = `${el.source?.name || ''} \u2192 ${el.target?.name || ''}`;
    svgAppend(g, title);
    if (pts.length >= 2) {
      const a = pts[pts.length - 2];
      const b = pts[pts.length - 1];
      // Diamond sentry ở đầu target: entry trắng viền đen, exit đen.
      const size = 8;
      const diamond = svgCreate('polygon');
      svgAttr(diamond, {
        points: `${b.x},${b.y - size} ${b.x + size},${b.y}`
          + ` ${b.x},${b.y + size} ${b.x - size},${b.y}`,
        fill: el.kind === 'exit' ? STROKE : FILL,
        stroke: STROKE, 'stroke-width': 1.5,
      });
      svgAppend(g, diamond);
      // Default sentry labels (complete/occur) stay hidden: they
      // overlap the diamond and neighbours. Only a condition or an
      // explicit label is drawn.
      // Sentry generated từ Lifecycle không mang nhãn implement;
      // chỉ điều kiện hoặc nhãn người dùng đặt tay mới hiện.
      const label = el.condition || (el.generated ? '' : el.name);
      if (label) labelText(g, label, (a.x + b.x) / 2, (a.y + b.y) / 2 - 6, 140, 'middle', 1);
    }
    return g;
  }

  getShapePath(el: any): string {
    return `M ${el.x} ${el.y} h ${el.width} v ${el.height} h ${-el.width} Z`;
  }

  getConnectionPath(el: any): string {
    return `M ${(el.waypoints || []).map((p: any) => `${p.x} ${p.y}`).join(' L ')}`;
  }
}
(Renderer as any).$inject = ['eventBus'];

type Pt = { x: number; y: number };
const center = (el: any): Pt => ({ x: el.x + el.width / 2, y: el.y + el.height / 2 });

/** Routing trực giao mặc định, không đường chéo (như BPMN editor). */
export function orthogonalWaypoints(source: any, target: any): Pt[] {
  const sc = center(source);
  const tc = center(target);
  // Exit sentry: the event lives inside the stage it terminates.
  // Route to the nearest stage border (diamond sits on the border,
  // Flowable docs part 3) instead of looping under the stage.
  const inside = sc.x > target.x && sc.x < target.x + target.width
    && sc.y > target.y && sc.y < target.y + target.height
    && (target.width > source.width || target.height > source.height);
  if (inside) {
    const gaps = [
      { gap: sc.x - target.x, end: { x: target.x, y: sc.y },
        start: { x: source.x, y: sc.y } },
      { gap: target.x + target.width - sc.x,
        end: { x: target.x + target.width, y: sc.y },
        start: { x: source.x + source.width, y: sc.y } },
      { gap: sc.y - target.y, end: { x: sc.x, y: target.y },
        start: { x: sc.x, y: source.y } },
      { gap: target.y + target.height - sc.y,
        end: { x: sc.x, y: target.y + target.height },
        start: { x: sc.x, y: source.y + source.height } },
    ].sort((a, b) => a.gap - b.gap);
    return [gaps[0].start, gaps[0].end];
  }
  // Sentry into a container from outside (exit sentry on a stage):
  // end on the nearest stage border at the source's height, not a
  // loop under the stage to its bottom edge.
  const containerTarget = target.width >= 240 && target.height >= 160
    && target.width > source.width * 2;
  if (containerTarget) {
    const endY = Math.max(target.y + 24,
      Math.min(target.y + target.height - 24, sc.y));
    const endX = Math.max(target.x + 24,
      Math.min(target.x + target.width - 24, sc.x));
    if (sc.x >= target.x + target.width) {
      return [{ x: source.x, y: sc.y },
        { x: target.x + target.width, y: endY }];
    }
    if (sc.x <= target.x) {
      return [{ x: source.x + source.width, y: sc.y },
        { x: target.x, y: endY }];
    }
    if (sc.y <= target.y) {
      return [{ x: sc.x, y: source.y + source.height },
        { x: endX, y: target.y }];
    }
    return [{ x: sc.x, y: source.y },
      { x: endX, y: target.y + target.height }];
  }
  if (Math.abs(tc.x - sc.x) <= 60 && tc.y > sc.y + 40) {
    const start = { x: sc.x, y: source.y + source.height };
    if (Math.abs(tc.x - sc.x) <= 4) return [start, { x: tc.x, y: target.y }];
    const midY = Math.round(((start.y + target.y) / 2) / 10) * 10;
    return [start, { x: sc.x, y: midY }, { x: tc.x, y: midY },
      { x: tc.x, y: target.y }];
  }
  if (Math.abs(sc.y - tc.y) <= 4 && tc.x > sc.x) {
    return [{ x: source.x + source.width, y: sc.y }, { x: target.x, y: tc.y }];
  }
  if (tc.x > sc.x) {
    const start = { x: source.x + source.width, y: sc.y };
    const end = { x: target.x, y: tc.y };
    const midX = target.x > start.x
      ? Math.round(((start.x + end.x) / 2) / 10) * 10
      : start.x + 30;
    return [start, { x: midX, y: sc.y }, { x: midX, y: tc.y }, end];
  }
  const belowY = Math.max(source.y + source.height, target.y + target.height) + 40;
  const start = { x: sc.x, y: source.y + source.height };
  return [start, { x: sc.x, y: belowY }, { x: tc.x, y: belowY },
    { x: tc.x, y: target.y + target.height }];
}

/** Layouter giữ bendpoint tay; còn lại tính lại trực giao. */
class CmmnLayouter {
  layoutConnection(connection: any, hints: any = {}): Pt[] {
    const source = hints.source || connection.source;
    const target = hints.target || connection.target;
    const existing = hints.waypoints || connection.waypoints || [];
    const middle = existing.length > 2 ? existing.slice(1, -1) : [];
    const auto = orthogonalWaypoints(source, target);
    if (connection.manualWaypoints && middle.length > 0) {
      return [auto[0], ...middle, auto[auto.length - 1]];
    }
    return auto;
  }
}

class Rules extends RuleProvider {
  init(): void {
    this.addRule('connection.create', ({ source, target }: any) => {
      if (!source || !target || source === target) return false;
      // Connect tạo entry sentry mặc định; đổi exit qua context pad/panel.
      const duplicate = (source.outgoing || [])
        .some((c: any) => c.target === target && c.kind === 'entry');
      if (duplicate) return false;
      return {
        type: 'sentry', kind: 'entry',
        standardEvent: defaultStandardEvent(source.type),
      };
    });
    this.addRule('shape.create', ({ target }: any) => !!target);
    this.addRule('elements.create', () => true);
    this.addRule('elements.move', () => true);
    this.addRule('shape.resize', ({ shape }: any) => isContainer(shape.type));
    this.addRule('connection.reconnect', () => true);
    this.addRule('connection.updateWaypoints', () => true);
  }
}
(Rules as any).$inject = ['eventBus'];

export interface CmmnSelection {
  kind: 'node' | 'edge';
  id: string;
}

export interface CmmnViewport {
  x: number; y: number; width: number; height: number; scale: number;
}

export interface CmmnEdgePatch {
  kind?: 'entry' | 'exit';
  condition?: string;
  standardEvent?: string;
  label?: string;
}

export interface CmmnCanvasEditor {
  addShape: (type: CmmnNodeType, center?: Pt) => void;
  updateNode: (id: string, label: string, props: CmmnNodeProps) => void;
  updateEdge: (id: string, patch: CmmnEdgePatch) => void;
  removeSelected: () => void;
  undo: () => void;
  redo: () => void;
  canUndo: () => boolean;
  canRedo: () => boolean;
  zoomFit: () => void;
  zoomBy: (factor: number) => void;
  getGraph: () => CmmnGraph;
  selectElement: (id: string) => void;
  alignSelected: (mode: 'left' | 'center' | 'right' | 'top' | 'middle' | 'bottom') => void;
  distributeSelected: (axis: 'x' | 'y') => void;
  autoLayout: () => void;
  setDiffMarkers: (add: string[], change: string[],
    ghosts?: NonNullable<CmmnDiffItem['ghost']>[]) => void;
  focusDiffElement: (id: string) => void;
  setSimulationMarkers: (status: Record<string, CmmnSimStatus>,
    firedEdges: string[]) => void;
  startLasso: () => void;
  getViewport: () => CmmnViewport;
  /** Snapshot scene chỉ-đọc cho linter (mục 5), không sửa graph. */
  getSceneSnapshot: () => SceneSnapshot;
  setViewportCenter: (x: number, y: number) => void;
  toCanvasPoint: (clientX: number, clientY: number) => Pt;
  destroy: () => void;
}

export function createCmmnEditor(
  container: HTMLElement,
  graph: CmmnGraph,
  callbacks: {
    onSelect: (selection: CmmnSelection | null) => void;
    onChange: () => void;
    /** Click node (simulation trigger user event / plan item). */
    onNodeClick?: (id: string) => void;
    onViewport?: (viewport: CmmnViewport) => void;
  },
): CmmnCanvasEditor {
  let root: any;
  function ContextPadProvider(
    this: any, contextPad: any, connect: any, modeling: any,
    elementFactory: any, selectionSvc: any,
  ) {
    contextPad.registerProvider(this);
    const append = (element: any, type: CmmnNodeType) => {
      const def = CMMN_NODE_TYPES[type];
      const shape = elementFactory.createShape({
        id: nextCmmnId(type), type, width: def.w, height: def.h,
        name: def.label, props: {},
      });
      modeling.createShape(shape, {
        x: element.x + element.width + 90 + def.w / 2,
        y: element.y + element.height / 2,
      }, element.parent || root);
      modeling.connect(element, shape);
      selectionSvc.select(shape);
    };
    this.getContextPadEntries = (element: any) => {
      if (!element.type) return {};
      if (element.waypoints) {
        return {
          toggleKind: {
            group: 'edit', className: 'bpmn-pad bpmn-pad-connect',
            html: `<button type="button" class="entry bpmn-pad bpmn-pad-connect" draggable="true" aria-label="${element.kind === 'exit' ? tr('cmmn.convertToEntrySentry') : tr('cmmn.convertToExitSentry')}">${contextPadIconSvg('connect')}</button>`,
            title: element.kind === 'exit'
              ? tr('cmmn.convertToEntrySentry') : tr('cmmn.convertToExitSentry'),
            action: {
              click: () => modeling.updateProperties(element, {
                kind: element.kind === 'exit' ? 'entry' : 'exit',
              }),
            },
          },
          delete: {
            group: 'edit', className: 'bpmn-pad bpmn-pad-delete',
            html: `<button type="button" class="entry bpmn-pad bpmn-pad-delete" draggable="true">${contextPadIconSvg('delete')}<span>${tr('common.delete')}</span></button>`,
            title: tr('common.deletec58b'),
            action: { click: () => modeling.removeElements([element]) },
          },
        };
      }
      return {
        connect: {
          group: 'connect', className: 'bpmn-pad bpmn-pad-connect',
          html: `<button type="button" class="entry bpmn-pad bpmn-pad-connect" draggable="true">${contextPadIconSvg('connect')}<span>${tr('cmmn.contextConnect')}</span></button>`,
          title: tr('cmmn.connectSentryDrag'),
          action: {
            dragstart: (event: Event) => connect.start(event, element),
            click: (event: Event) => connect.start(event, element, null, true),
          },
        },
        appendTask: {
          group: 'append', className: 'bpmn-pad bpmn-pad-append-task',
          html: `<button type="button" class="entry bpmn-pad bpmn-pad-append-task" draggable="true">${contextPadIconSvg('appendTask')}<span>${tr('cmmn.contextAppendStep')}</span></button>`,
          title: tr('cmmn.addHumanTaskEntrySentry'),
          action: { click: () => append(element, 'humanTask') },
        },
        appendMilestone: {
          group: 'append', className: 'bpmn-pad bpmn-pad-append-gateway',
          html: `<button type="button" class="entry bpmn-pad bpmn-pad-append-gateway" draggable="true">${contextPadIconSvg('appendMilestone')}<span>${tr('cmmn.milestone')}</span></button>`,
          title: tr('cmmn.addMilestoneEntrySentry'),
          action: { click: () => append(element, 'milestone') },
        },
        duplicate: {
          group: 'edit', className: 'bpmn-pad bpmn-pad-duplicate',
          html: `<button type="button" class="entry bpmn-pad bpmn-pad-duplicate" draggable="true">${contextPadIconSvg('duplicate')}<span>${tr('common.duplicate')}</span></button>`,
          title: tr('common.duplicate'),
          action: {
            click: () => {
              const copy = elementFactory.createShape({
                id: nextCmmnId(element.type), type: element.type,
                width: element.width, height: element.height,
                name: element.name, props: { ...(element.props || {}) },
              });
              modeling.createShape(copy, {
                x: element.x + element.width / 2 + 40,
                y: element.y + element.height / 2 + 40,
              }, element.parent || root);
              selectionSvc.select(copy);
            },
          },
        },
        delete: {
          group: 'edit', className: 'bpmn-pad bpmn-pad-delete',
          html: `<button type="button" class="entry bpmn-pad bpmn-pad-delete" draggable="true">${contextPadIconSvg('delete')}<span>${tr('common.delete')}</span></button>`,
          title: tr('common.deletec58b'),
          action: { click: () => modeling.removeElements([element]) },
        },
      };
    };
  }
  (ContextPadProvider as any).$inject = [
    'contextPad', 'connect', 'modeling', 'elementFactory', 'selection',
  ];

  const diagram = new Diagram({
    canvas: { container },
    modules: [
      ModelingModule, MoveModule, ConnectModule, ContextPadModule,
      ResizeModule, LassoToolModule, BendpointsModule, OverlaysModule,
      SnappingModule,
      GridSnappingModule, ZoomScrollModule, MoveCanvasModule,
      {
        layouter: ['type', CmmnLayouter],
        renderer: ['type', Renderer],
        rulesProvider: ['type', Rules],
        contextPadProvider: ['type', ContextPadProvider],
        __init__: ['renderer', 'rulesProvider', 'contextPadProvider'],
      },
    ],
  } as any);

  const canvas = diagram.get('canvas') as any;
  const elementFactory = diagram.get('elementFactory') as any;
  const elementRegistry = diagram.get('elementRegistry') as any;
  const modeling = diagram.get('modeling') as any;
  const commandStack = diagram.get('commandStack') as any;
  const selection = diagram.get('selection') as any;
  const eventBus = diagram.get('eventBus') as any;
  const overlays = diagram.get('overlays') as any;
  const graphicsFactory = diagram.get('graphicsFactory') as any;

  root = elementFactory.createRoot({ id: '__root', type: undefined });
  canvas.setRootElement(root);

  const shapesById: Record<string, any> = {};
  // Container trước, node con sau (parent phải có trước khi addShape).
  const depth = (node: CmmnNode): number => {
    let level = 0;
    let current: CmmnNode | undefined = node;
    const seen = new Set<string>();
    while (current?.props.parentId && !seen.has(current.id)) {
      seen.add(current.id);
      level += 1;
      current = graph.nodes.find((n) => n.id === current?.props.parentId);
    }
    return level;
  };
  const sorted = [...graph.nodes].sort((a, b) => depth(a) - depth(b));
  // Container giãn ôm con (model cũ stage quá nhỏ vẫn hiện trọn node).
  const fitBoxes = fitContainerBoxes(graph);
  for (const node of sorted) {
    const def = CMMN_NODE_TYPES[node.type];
    const fit = fitBoxes[node.id];
    const shape = elementFactory.createShape({
      id: node.id, type: node.type, x: fit?.x ?? node.x, y: fit?.y ?? node.y,
      width: fit?.w ?? node.w ?? def.w, height: fit?.h ?? node.h ?? def.h,
      name: node.label, props: { ...node.props },
    });
    shapesById[node.id] = shape;
    const parent = node.props.parentId && shapesById[node.props.parentId]
      && isContainer(shapesById[node.props.parentId].type)
      ? shapesById[node.props.parentId] : root;
    canvas.addShape(shape, parent);
  }
  for (const edge of graph.edges) {
    const source = shapesById[edge.source];
    const target = shapesById[edge.target];
    if (!source || !target) continue;
    const connection = elementFactory.createConnection({
      id: edge.id, type: 'sentry', source, target,
      name: edge.label || '', kind: edge.kind, generated: Boolean(edge.generated),
      condition: edge.condition || '',
      standardEvent: edge.standardEvent || defaultStandardEvent(source.type),
      manualWaypoints: Boolean(edge.waypoints && edge.waypoints.length > 0),
      waypoints: edge.waypoints && edge.waypoints.length > 0
        ? [
          orthogonalWaypoints(source, target)[0],
          ...edge.waypoints.map((point) => ({ x: point.x, y: point.y })),
          orthogonalWaypoints(source, target).slice(-1)[0],
        ]
        : orthogonalWaypoints(source, target),
    });
    canvas.addConnection(connection, root);
  }

  eventBus.on('selection.changed', ({ newSelection }: any) => {
    const element = newSelection[0];
    callbacks.onSelect(element && !element.diffGhost
      ? { kind: element.waypoints ? 'edge' : 'node', id: element.id }
      : null);
  });
  // Context pad entries are rendered once by diagram-js: re-open on
  // locale change so labels follow VI/EN instead of staying in the
  // language they were first drawn in. Also clamp the pad inside the
  // canvas when the selected element hugs the right/bottom edge
  // (mobile 390: pad was cut off-screen).
  const contextPad = diagram.get('contextPad') as any;
  const clampContextPad = () => {
    const pad = container.querySelector<HTMLElement>(
      '.djs-context-pad.open');
    if (!pad) return;
    pad.style.transform = '';
    const padRect = pad.getBoundingClientRect();
    const box = container.getBoundingClientRect();
    // Stale position mid-resize can be far outside; only nudge a
    // pad that is mostly inside the canvas back into view.
    if (padRect.width === 0 || padRect.right < box.left
      || padRect.left > box.right) return;
    const clampDelta = (value: number) =>
      Math.max(-180, Math.min(180, value));
    const dx = clampDelta(padRect.right > box.right - 4
      ? box.right - 4 - padRect.right
      : Math.max(0, box.left + 4 - padRect.left));
    const dy = clampDelta(padRect.bottom > box.bottom - 4
      ? box.bottom - 4 - padRect.bottom
      : Math.max(0, box.top + 4 - padRect.top));
    if (dx || dy) pad.style.transform = `translate(${dx}px, ${dy}px)`;
  };
  eventBus.on('contextPad.open', () => {
    // Measure after layout settles: clamping against a mid-mount
    // canvas box pushed the pad off-screen above the canvas.
    window.requestAnimationFrame(() => {
      window.setTimeout(clampContextPad, 60);
    });
  });
  // Resizing / zooming repositions the pad without reopening it.
  eventBus.on('canvas.viewbox.changed', () => {
    window.requestAnimationFrame(clampContextPad);
  });
  const unsubscribeLocale = subscribeLocale(() => {
    elementRegistry.forEach((el: any) => {
      if (!el.type || el.waypoints) return;
      const gfx = canvas.getGraphics(el);
      if (gfx) graphicsFactory.update('shape', el, gfx);
    });
    const selected = selection.get()[0];
    if (selected && contextPad.isOpen()) {
      contextPad.open(selected, true);
    }
  });
  if (callbacks.onNodeClick) {
    eventBus.on('element.click', ({ element }: any) => {
      if (element?.type && !element.waypoints && !element.diffGhost) {
        callbacks.onNodeClick?.(element.id);
      }
    });
  }
  // Badge planning table trên owner (stage/humanTask): đếm discretionary
  // item thuộc owner (discretionaryParentId, hoặc stage chứa nó).
  const refreshPlanningBadges = () => {
    const counts = new Map<string, number>();
    elementRegistry.forEach((el: any) => {
      if (!el.type || el.waypoints || !el.props?.discretionary) return;
      const groupParent = el.props.planningTableParentId
        ? elementRegistry.get(el.props.planningTableParentId) : undefined;
      const ownerId = el.props.discretionaryParentId
        || (groupParent && (groupParent.type === 'stage'
          || groupParent.type === 'humanTask') ? groupParent.id : undefined)
        || (el.parent && el.parent.type === 'stage' ? el.parent.id : undefined);
      if (ownerId) counts.set(ownerId, (counts.get(ownerId) || 0) + 1);
    });
    elementRegistry.forEach((el: any) => {
      if (!el.type || el.waypoints) return;
      const count = counts.get(el.id) || 0;
      if ((el.planningCount || 0) !== count) {
        el.planningCount = count;
        const gfx = canvas.getGraphics(el);
        if (gfx) graphicsFactory.update('shape', el, gfx);
      }
    });
  };
  refreshPlanningBadges();
  eventBus.on('commandStack.changed', () => {
    refreshPlanningBadges();
    callbacks.onChange();
  });
  eventBus.on('commandStack.connection.updateWaypoints.executed', (event: any) => {
    if (event.context?.connection) event.context.connection.manualWaypoints = true;
  });
  if (callbacks.onViewport) {
    eventBus.on('canvas.viewbox.changed', () => {
      const viewbox = canvas.viewbox();
      callbacks.onViewport?.({
        x: viewbox.x, y: viewbox.y, width: viewbox.width,
        height: viewbox.height, scale: viewbox.scale,
      });
    });
  }

  const isDescendant = (el: any, ancestorId: string): boolean => {
    let current = el.parent;
    const seen = new Set<any>();
    while (current && !seen.has(current)) {
      if (current.id === ancestorId) return true;
      seen.add(current);
      current = current.parent;
    }
    return false;
  };
  /** Container nhỏ nhất chứa điểm; loại chính nó + con cháu của nó. */
  const containerAt = (point: Pt, excludeId?: string) => {
    let found: any = null;
    let smallest = Infinity;
    elementRegistry.forEach((el: any) => {
      if (!isContainer(el.type) || el.id === excludeId) return;
      if (excludeId && isDescendant(el, excludeId)) return;
      if (point.x >= el.x && point.x <= el.x + el.width
        && point.y >= el.y && point.y <= el.y + el.height
        && el.width * el.height < smallest) {
        found = el;
        smallest = el.width * el.height;
      }
    });
    return found;
  };

  const fitCanvas = () => {
      // Canvas vừa hiện lại sau display:none: kích thước nội bộ của
      // diagram-js còn cũ (0 hoặc của mode trước) nên fit theo nó sẽ
      // cắt đáy stage. Đo lại container trước khi tính viewbox.
      (canvas as any).resized?.();
      // Fit AND center: diagram-js fit-viewport leaves a small graph
      // hugging the left with the right half white. Compute the
      // element bbox and set a centered viewbox (scale capped so a
      // single stage does not balloon).
      const els: any[] = [];
      elementRegistry.forEach((el: any) => {
        if (el.type && !el.waypoints && !el.diffGhost) els.push(el);
      });
      const view = canvas.viewbox();
      if (!els.length || !view.outer?.width) {
        canvas.zoom('fit-viewport');
        return;
      }
      const minX = Math.min(...els.map((el) => el.x));
      const minY = Math.min(...els.map((el) => el.y));
      const maxX = Math.max(...els.map((el) => el.x + el.width));
      const maxY = Math.max(...els.map((el) => el.y + el.height));
      // Narrow canvas: less padding so labels stay readable at 390px.
      const pad = view.outer.width < 640 ? 12 : 40;
      const aspect = view.outer.width / Math.max(view.outer.height, 1);
      let width = Math.max(maxX - minX + pad * 2,
        (maxY - minY + pad * 2) * aspect);
      // Cap upscale at ~1.25x: never show less than outer/1.25.
      width = Math.max(width, view.outer.width / 1.25);
      // Narrow canvas: fit the whole stage even when labels shrink;
      // a cut-off stage hides plan items entirely, zooming in is
      // one pinch away (wave1b ui-4).
      const height = width / aspect;
      const fitScale = view.outer.width / width;
      container.dataset.fitScale = fitScale.toFixed(3);
      container.classList.toggle('scene-labels-small', fitScale < 0.55);
      canvas.viewbox({
        x: (minX + maxX) / 2 - width / 2,
        y: (minY + maxY) / 2 - height / 2,
        width, height,
      });
  };
  return {
    addShape(type, centerPoint) {
      const def = CMMN_NODE_TYPES[type];
      const selected = selection.get()[0];
      const shape = elementFactory.createShape({
        id: nextCmmnId(type), type, width: def.w, height: def.h,
        name: def.label,
        props: type === 'timerEvent' ? { timerDuration: 'PT4H' }
          : type === 'stage' ? { autoComplete: true }
            : type === 'scriptTask' ? { scriptFormat: 'groovy' }
              : type === 'httpTask' ? { httpMethod: 'GET' }
                : type === 'caseFileItem'
                  ? { multiplicity: 'ExactlyOne' } : {},
      });
      let point = centerPoint;
      if (!point && selected && isContainer(selected.type)
        && !isContainer(type)) {
        // Đang chọn stage: thêm vào trong stage, lệch dần tránh chồng.
        const siblings = (selected.children || []).length;
        point = {
          x: selected.x + 110 + (siblings % 3) * 180,
          y: selected.y + 110 + Math.floor(siblings / 3) * 120,
        };
      }
      if (!point) {
        let rightmost: any = null;
        elementRegistry.forEach((el: any) => {
          if (!el.type || el.waypoints || isContainer(el.type)) return;
          if (!rightmost || el.x + el.width > rightmost.x + rightmost.width) {
            rightmost = el;
          }
        });
        point = rightmost
          ? {
            x: Math.round((rightmost.x + rightmost.width + 90 + def.w / 2) / 10) * 10,
            y: Math.round((rightmost.y + rightmost.height / 2) / 10) * 10,
          }
          : { x: 260, y: 200 };
      }
      const parent = containerAt(point, shape.id) || root;
      modeling.createShape(shape, point, parent);
      selection.select(shape);
    },
    updateNode(id, label, props) {
      const element = elementRegistry.get(id);
      if (!element) return;
      modeling.updateProperties(element, { name: label, props: { ...props } });
    },
    updateEdge(id, patch) {
      const element = elementRegistry.get(id);
      if (!element) return;
      modeling.updateProperties(element, {
        ...(patch.kind ? { kind: patch.kind } : {}),
        ...(patch.condition !== undefined ? { condition: patch.condition } : {}),
        ...(patch.standardEvent !== undefined
          ? { standardEvent: patch.standardEvent } : {}),
        ...(patch.label !== undefined ? { name: patch.label } : {}),
      });
    },
    removeSelected() {
      const selected = selection.get();
      if (selected.length) modeling.removeElements(selected);
    },
    undo: () => commandStack.undo(),
    redo: () => commandStack.redo(),
    canUndo: () => commandStack.canUndo(),
    canRedo: () => commandStack.canRedo(),
    zoomFit: fitCanvas,
    zoomBy: (factor) => canvas.zoom(Math.min(3, Math.max(0.2, canvas.zoom() * factor))),
    getGraph() {
      const nodes: CmmnNode[] = [];
      const edges: CmmnEdge[] = [];
      elementRegistry.forEach((el: any) => {
        if (!el.type || el.diffGhost) return;
        if (el.waypoints) {
          edges.push({
            id: el.id, kind: el.kind === 'exit' ? 'exit' : 'entry',
            source: el.source.id, target: el.target.id,
            condition: el.condition || undefined,
            standardEvent: el.standardEvent || undefined,
            label: el.name || undefined,
            waypoints: el.waypoints.length > 2 && el.manualWaypoints
              ? el.waypoints.slice(1, -1).map((point: any) => ({
                x: Math.round(point.x), y: Math.round(point.y),
              }))
              : undefined,
          });
        } else {
          // Parent theo hình học: kéo node vào/ra stage là đổi parent.
          const container = containerAt(center(el), el.id);
          nodes.push({
            id: el.id, type: el.type, label: el.name || '',
            x: Math.round(el.x), y: Math.round(el.y),
            w: isContainer(el.type) ? Math.round(el.width) : undefined,
            h: isContainer(el.type) ? Math.round(el.height) : undefined,
            props: {
              ...(el.props || {}),
              parentId: container ? container.id : undefined,
            },
          });
        }
      });
      return {
        nodes, edges,
        caseProps: graph.caseProps, variables: graph.variables,
      };
    },
    selectElement(id) {
      const element = elementRegistry.get(id);
      if (!element) return;
      selection.select(element);
      if (!element.waypoints) canvas.scrollToElement(element);
    },
    alignSelected(mode) {
      const selected = selection.get().filter((el: any) => !el.waypoints && el.type);
      if (selected.length < 2) return;
      const minX = Math.min(...selected.map((el: any) => el.x));
      const maxX = Math.max(...selected.map((el: any) => el.x + el.width));
      const minY = Math.min(...selected.map((el: any) => el.y));
      const maxY = Math.max(...selected.map((el: any) => el.y + el.height));
      for (const el of selected) {
        let dx = 0; let dy = 0;
        if (mode === 'left') dx = minX - el.x;
        if (mode === 'right') dx = maxX - (el.x + el.width);
        if (mode === 'center') dx = (minX + maxX) / 2 - (el.x + el.width / 2);
        if (mode === 'top') dy = minY - el.y;
        if (mode === 'bottom') dy = maxY - (el.y + el.height);
        if (mode === 'middle') dy = (minY + maxY) / 2 - (el.y + el.height / 2);
        if (dx || dy) modeling.moveElements([el], { x: dx, y: dy });
      }
    },
    distributeSelected(axis) {
      const selected = selection.get().filter((el: any) => !el.waypoints && el.type)
        .sort((a: any, b: any) => axis === 'x' ? a.x - b.x : a.y - b.y);
      if (selected.length < 3) return;
      const first = selected[0];
      const last = selected[selected.length - 1];
      const start = axis === 'x' ? first.x + first.width / 2 : first.y + first.height / 2;
      const end = axis === 'x' ? last.x + last.width / 2 : last.y + last.height / 2;
      selected.forEach((el: any, index: number) => {
        const target = start + ((end - start) * index) / (selected.length - 1);
        const current = axis === 'x' ? el.x + el.width / 2 : el.y + el.height / 2;
        const delta = target - current;
        if (delta) modeling.moveElements([el], axis === 'x' ? { x: delta, y: 0 } : { x: 0, y: delta });
      });
    },
    autoLayout() {
      const current = this.getGraph();
      const boxes = layoutCmmnGraph(current);
      const depthOf = (node: CmmnNode): number => {
        let level = 0;
        let cursor: CmmnNode | undefined = node;
        const seen = new Set<string>();
        while (cursor?.props.parentId && !seen.has(cursor.id)) {
          seen.add(cursor.id);
          level += 1;
          cursor = current.nodes.find((n) => n.id === cursor?.props.parentId);
        }
        return level;
      };
      // Container ngoài trước (resize rồi move; con dời theo), con sau
      // chỉnh tuyệt đối về box đích.
      for (const node of [...current.nodes]
        .sort((a, b) => depthOf(a) - depthOf(b))) {
        const el = elementRegistry.get(node.id);
        const box = boxes[node.id];
        if (!el || !box) continue;
        if (isContainer(node.type)
          && (el.width !== box.w || el.height !== box.h)) {
          modeling.resizeShape(el, {
            x: el.x, y: el.y, width: box.w, height: box.h,
          });
        }
        const dx = box.x - el.x;
        const dy = box.y - el.y;
        if (dx || dy) modeling.moveElements([el], { x: dx, y: dy });
      }
      // Sentry routing lại trực giao, bỏ bendpoint cũ đã lệch vị trí.
      elementRegistry.forEach((el: any) => {
        if (!el.waypoints || el.diffGhost) return;
        el.manualWaypoints = false;
        modeling.updateWaypoints(el, orthogonalWaypoints(el.source, el.target));
      });
      fitCanvas();
    },
    setDiffMarkers(add, change, ghosts = []) {
      const stale: any[] = [];
      elementRegistry.forEach((el: any) => { if (el.diffGhost) stale.push(el); });
      stale.forEach((el) => canvas.removeShape(el));
      overlays.remove({ type: 'diff-badge' });
      const active = add.length + change.length + ghosts.length > 0;
      elementRegistry.forEach((el: any) => {
        if (!el.type || el.diffGhost) return;
        canvas.removeMarker(el, 'diff-add');
        canvas.removeMarker(el, 'diff-change');
        canvas.removeMarker(el, 'diff-dim');
        if (add.includes(el.id)) canvas.addMarker(el, 'diff-add');
        else if (change.includes(el.id)) canvas.addMarker(el, 'diff-change');
        else if (active && !isContainer(el.type)) canvas.addMarker(el, 'diff-dim');
      });
      const badge = (el: any, kind: string, symbol: string) => {
        const node = document.createElement('div');
        node.className = `bpmn-diff-badge ${kind}`;
        node.textContent = symbol;
        node.setAttribute('aria-hidden', 'true');
        overlays.add(el, 'diff-badge', {
          position: { top: -10, right: -10 }, html: node,
        });
      };
      add.forEach((id) => {
        const el = elementRegistry.get(id);
        if (el && !el.waypoints) badge(el, 'add', '+');
      });
      change.forEach((id) => {
        const el = elementRegistry.get(id);
        if (el && !el.waypoints) badge(el, 'change', '~');
      });
      ghosts.forEach((ghost) => {
        if (elementRegistry.get(ghost.id)) return;
        const def = CMMN_NODE_TYPES[ghost.type];
        const shape = elementFactory.createShape({
          id: ghost.id, type: ghost.type, x: ghost.x, y: ghost.y,
          width: ghost.w ?? def?.w ?? 140, height: ghost.h ?? def?.h ?? 80,
          name: ghost.label, props: {}, diffGhost: true,
        });
        canvas.addShape(shape, root);
        canvas.addMarker(shape, 'diff-remove');
        badge(shape, 'remove', '-');
      });
    },
    focusDiffElement(id) {
      const element = elementRegistry.get(id);
      if (!element) return;
      selection.select(element);
      if (!element.waypoints) canvas.scrollToElement(element);
      canvas.removeMarker(element, 'diff-focus');
      void container.offsetWidth;
      canvas.addMarker(element, 'diff-focus');
      window.setTimeout(() => canvas.removeMarker(element, 'diff-focus'), 1400);
    },
    setSimulationMarkers(status, firedEdges) {
      overlays.remove({ type: 'sim-badge' });
      const badge = (el: any, symbol: string, color: string, title: string) => {
        const node = document.createElement('div');
        // Icon SVG trắng (round4), không glyph Unicode lệch font.
        const paths: Record<string, string> = {
          active: 'M8 5 L19 12 L8 19 Z',
          available: 'M5 12 A7 7 0 1 0 19 12 A7 7 0 1 0 5 12',
          completed: 'M5 13 L10 18 L19 6',
          terminated: 'M6 6 L18 18 M18 6 L6 18',
        };
        node.innerHTML = '<svg width="12" height="12" viewBox="0 0 24 24"'
          + ' fill="none" stroke="#fff" stroke-width="2.6"'
          + ' stroke-linecap="round" stroke-linejoin="round"'
          + ` aria-hidden="true"><path d="${paths[symbol] ?? ''}"/></svg>`;
        node.title = title;
        node.setAttribute('aria-hidden', 'true');
        node.style.cssText = 'width:20px;height:20px;border-radius:999px;'
          + `background:${color};color:#fff;font-size:12px;font-weight:800;`
          + 'display:flex;align-items:center;justify-content:center;'
          + 'border:2px solid #fff;box-shadow:0 1px 4px rgba(0,0,0,.3)';
        overlays.add(el, 'sim-badge', {
          position: { top: -10, left: -10 }, html: node,
        });
      };
      elementRegistry.forEach((el: any) => {
        if (!el.type || el.diffGhost) return;
        canvas.removeMarker(el, 'sim-active');
        canvas.removeMarker(el, 'sim-visited');
        canvas.removeMarker(el, 'diff-dim');
        if (el.waypoints) {
          if (firedEdges.includes(el.id)) canvas.addMarker(el, 'sim-visited');
          return;
        }
        const value = status[el.id];
        if (value === 'active') {
          canvas.addMarker(el, 'sim-active');
          badge(el, 'active', '#1677ff', 'active');
        } else if (value === 'available') {
          badge(el, 'available', '#d48806', 'available - click trigger/plan');
        } else if (value === 'completed') {
          canvas.addMarker(el, 'sim-visited');
          badge(el, 'completed', '#389e0d', 'completed');
        } else if (value === 'terminated') {
          canvas.addMarker(el, 'diff-dim');
          badge(el, 'terminated', '#cf1322', 'terminated');
        }
      });
    },
    startLasso: () => (diagram.get('lassoTool') as any).activateSelection(),
    getViewport() {
      const viewbox = canvas.viewbox();
      return {
        x: viewbox.x, y: viewbox.y, width: viewbox.width,
        height: viewbox.height, scale: viewbox.scale,
      };
    },
    setViewportCenter(x, y) {
      const viewbox = canvas.viewbox();
      canvas.viewbox({
        x: x - viewbox.width / 2,
        y: y - viewbox.height / 2,
        width: viewbox.width,
        height: viewbox.height,
      });
    },
    getSceneSnapshot() {
      const elements: any[] = [];
      elementRegistry.forEach((el: any) => elements.push(el));
      return buildSceneSnapshot(elements, canvas.viewbox(),
        { w: container.clientWidth, h: container.clientHeight },
        (el) => {
          try {
            const gfx = canvas.getGraphics(el);
            let max = 0;
            gfx?.querySelectorAll('text').forEach((t: SVGTextElement) => {
              max = Math.max(max, t.getComputedTextLength());
            });
            return max;
          } catch { return 0; }
        });
    },
    toCanvasPoint(clientX, clientY) {
      const rect = container.getBoundingClientRect();
      const viewbox = canvas.viewbox();
      return {
        x: viewbox.x + (clientX - rect.left) / viewbox.scale,
        y: viewbox.y + (clientY - rect.top) / viewbox.scale,
      };
    },
    destroy: () => { unsubscribeLocale(); diagram.destroy(); },
  };
}
