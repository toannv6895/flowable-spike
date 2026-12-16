// diagram-js canvas cho BPMN editor: renderer + rules + context pad tự vẽ
// (diagram-js MIT, không watermark; không dùng bpmn-js). Adapt từ spike
// canvas-spike/diagram-js/src/diagram.js, palette chuyển sang React để
// nhóm icon Events/Tasks/Gateways theo ui-ux-notes.
/* eslint-disable @typescript-eslint/no-explicit-any */
import Diagram from 'diagram-js';
import ModelingModule from 'diagram-js/lib/features/modeling/index.js';
import MoveModule from 'diagram-js/lib/features/move/index.js';
import ConnectModule from 'diagram-js/lib/features/connect/index.js';
import ContextPadModule from 'diagram-js/lib/features/context-pad/index.js';
import AttachSupportModule from 'diagram-js/lib/features/attach-support/index.js';
import ResizeModule from 'diagram-js/lib/features/resize/index.js';
import ZoomScrollModule from 'diagram-js/lib/navigation/zoomscroll/index.js';
import MoveCanvasModule from 'diagram-js/lib/navigation/movecanvas/index.js';
import BaseRenderer from 'diagram-js/lib/draw/BaseRenderer.js';
import RuleProvider from 'diagram-js/lib/features/rules/RuleProvider.js';
import {
  append as svgAppend, attr as svgAttr, create as svgCreate,
} from 'tiny-svg';
import {
  BPMN_NODE_TYPES, BpmnEdge, BpmnGraph, BpmnNode, BpmnNodeProps,
  BpmnNodeType, isBoundary, isContainer, nextBpmnId,
} from './model';

const STROKE = '#333', FILL = '#fff';

function text(
  parent: SVGElement, value: string, x: number, y: number,
  size = 12, anchor = 'middle',
): SVGElement {
  const el = svgCreate('text');
  svgAttr(el, {
    x, y, 'text-anchor': anchor, 'font-size': size,
    'font-family': 'sans-serif', fill: STROKE,
  });
  el.textContent = value || '';
  svgAppend(parent, el);
  return el;
}

function shapeEl(
  parent: SVGElement, tag: string, attrs: Record<string, string | number>,
): SVGElement {
  const el = svgCreate(tag);
  svgAttr(el, { fill: FILL, stroke: STROKE, 'stroke-width': 1.5, ...attrs });
  svgAppend(parent, el);
  return el;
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
    switch (el.type as BpmnNodeType) {
      case 'startEvent':
      case 'messageStart':
      case 'intermediateMessage':
      case 'endEvent':
      case 'boundaryTimer':
      case 'boundaryError':
      case 'boundaryMessage': {
        shapeEl(g, 'circle', {
          cx: w / 2, cy: h / 2, r: w / 2 - 1,
          'stroke-width': el.type === 'endEvent' ? 4 : 1.5,
          'stroke-dasharray': isBoundary(el.type) ? '4 2' : 'none',
        });
        if (el.type === 'boundaryTimer') {
          shapeEl(g, 'circle', { cx: w / 2, cy: h / 2, r: w / 2 - 7, fill: 'none' });
          shapeEl(g, 'path', {
            d: `M ${w / 2} ${h / 2 - 8} L ${w / 2} ${h / 2} L ${w / 2 + 6} ${h / 2 + 3}`,
            fill: 'none',
          });
        }
        if (el.type === 'messageStart' || el.type === 'intermediateMessage'
          || el.type === 'boundaryMessage') {
          shapeEl(g, 'rect', {
            x: w / 2 - 9, y: h / 2 - 6, width: 18, height: 12, fill: 'none',
          });
          shapeEl(g, 'path', {
            d: `M ${w / 2 - 9} ${h / 2 - 6} L ${w / 2} ${h / 2 + 2} L ${w / 2 + 9} ${h / 2 - 6}`,
            fill: 'none',
          });
        }
        if (el.type === 'boundaryError') {
          shapeEl(g, 'path', {
            d: `M ${w / 2 + 3} ${h / 2 - 9} L ${w / 2 - 5} ${h / 2 + 1}`
              + ` L ${w / 2 + 1} ${h / 2 + 1} L ${w / 2 - 3} ${h / 2 + 9}`
              + ` L ${w / 2 + 6} ${h / 2 - 2} L ${w / 2} ${h / 2 - 2} Z`,
            fill: STROKE,
          });
        }
        text(g, label, w / 2, h + 14, 11);
        break;
      }
      case 'exclusiveGateway':
      case 'parallelGateway': {
        shapeEl(g, 'path', {
          d: `M ${w / 2} 1 L ${w - 1} ${h / 2} L ${w / 2} ${h - 1} L 1 ${h / 2} Z`,
        });
        const marker = el.type === 'exclusiveGateway'
          ? `M ${w / 2 - 8} ${h / 2 - 8} L ${w / 2 + 8} ${h / 2 + 8}`
            + ` M ${w / 2 + 8} ${h / 2 - 8} L ${w / 2 - 8} ${h / 2 + 8}`
          : `M ${w / 2} ${h / 2 - 10} L ${w / 2} ${h / 2 + 10}`
            + ` M ${w / 2 - 10} ${h / 2} L ${w / 2 + 10} ${h / 2}`;
        shapeEl(g, 'path', { d: marker, fill: 'none', 'stroke-width': 2.5 });
        text(g, label, w / 2, h + 14, 11);
        break;
      }
      case 'subProcess':
      case 'pool':
      case 'lane': {
        shapeEl(g, 'rect', {
          x: 0, y: 0, width: w, height: h, rx: el.type === 'subProcess' ? 12 : 2,
          fill: el.type === 'pool' ? '#f7f9fc' : el.type === 'lane' ? '#eef3fa' : '#fffdf5',
          'stroke-dasharray': el.type === 'subProcess' ? 'none' : 'none',
          'stroke-width': el.type === 'pool' ? 2 : 1.5,
        });
        if (el.type === 'pool') {
          shapeEl(g, 'rect', { x: 0, y: 0, width: 28, height: h, fill: '#dbe7f5' });
          const poolLabel = text(g, label, 14, h / 2, 12);
          svgAttr(poolLabel, {
            transform: `rotate(-90 14 ${h / 2})`,
          });
        } else {
          text(g, label, 10, 18, 12, 'start');
        }
        if (el.type === 'subProcess' && props.expanded === false) {
          shapeEl(g, 'rect', {
            x: w / 2 - 9, y: h - 24, width: 18, height: 18, fill: '#fff',
          });
          text(g, '+', w / 2, h - 10, 14);
        }
        break;
      }
      default: { // tasks
        shapeEl(g, 'rect', {
          x: 0, y: 0, width: w, height: h, rx: 10,
          'stroke-width': el.type === 'callActivity' ? 3.5 : 1.5,
        });
        if (el.type === 'userTask') {
          shapeEl(g, 'circle', { cx: 16, cy: 13, r: 5, fill: 'none' });
          shapeEl(g, 'path', { d: 'M 7 26 Q 16 18 25 26', fill: 'none' });
        } else {
          const glyph = el.type === 'scriptTask' ? '≡'
            : el.type === 'dmnTask' ? '▦'
              : el.type === 'callActivity' ? '⧉' : '⚙';
          text(g, glyph, 16, 22, 15);
        }
        text(g, label, w / 2, h / 2 + 4, 12);
        const sub = props.formKey || props.serviceKey || props.decisionKey
          || props.calledElement || props.assignee;
        if (sub) text(g, sub, w / 2, h - 8, 10);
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
      'stroke-dasharray': el.kind === 'message' ? '6 4' : 'none',
    });
    svgAppend(g, line);
    if (pts.length >= 2) {
      const a = pts[pts.length - 2];
      const b = pts[pts.length - 1];
      const ang = Math.atan2(b.y - a.y, b.x - a.x);
      const point = (d: number, s: number) =>
        `${b.x - d * Math.cos(ang + s * 0.42)},${b.y - d * Math.sin(ang + s * 0.42)}`;
      const head = svgCreate('polygon');
      svgAttr(head, {
        points: `${b.x},${b.y} ${point(10, 1)} ${point(10, -1)}`, fill: STROKE,
      });
      svgAppend(g, head);
      const label = el.condition || el.name;
      if (label) text(g, label, (a.x + b.x) / 2, (a.y + b.y) / 2 - 6, 11);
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

function poolOfElement(el: any): any {
  let current = el;
  const seen = new Set<any>();
  while (current && !seen.has(current)) {
    if (current.type === 'pool') return current;
    seen.add(current);
    current = current.parent;
  }
  return null;
}

class Rules extends RuleProvider {
  init(): void {
    this.addRule('connection.create', ({ source, target }: any) => {
      if (!source || !target || source === target) return false;
      if ((source.outgoing || []).some((c: any) => c.target === target)) return false;
      const sourcePool = poolOfElement(source);
      const targetPool = poolOfElement(target);
      const crossPool = source.type === 'pool' || target.type === 'pool'
        || (sourcePool && targetPool && sourcePool !== targetPool)
        || (!sourcePool && targetPool) || (sourcePool && !targetPool);
      if (crossPool) return { type: 'messageFlow', kind: 'message' };
      if (source.type === 'endEvent' || target.type === 'startEvent'
        || target.type === 'messageStart') return false;
      if (isBoundary(target.type)) return false;
      if (source.type === 'lane' || target.type === 'lane') return false;
      return { type: 'sequenceFlow', kind: 'sequence' };
    });
    this.addRule('shape.attach', ({ shape, target }: any) => (
      isBoundary(shape.type)
        && ['userTask', 'serviceTask', 'scriptTask', 'dmnTask', 'callActivity',
          'subProcess'].includes(target.type)
        ? 'attach' : false
    ));
    this.addRule('shape.create', ({ target }: any) => !!target);
    this.addRule('elements.create', () => true);
    this.addRule('elements.move', () => true);
    this.addRule('shape.resize', ({ shape }: any) => isContainer(shape.type));
    this.addRule('connection.reconnect', () => true);
  }
}
(Rules as any).$inject = ['eventBus'];

export interface BpmnSelection {
  kind: 'node' | 'edge';
  id: string;
}

export interface BpmnCanvasEditor {
  addShape: (type: BpmnNodeType, center?: { x: number; y: number }) => void;
  updateNode: (id: string, label: string, props: BpmnNodeProps) => void;
  updateEdge: (id: string, label: string, condition: string) => void;
  setBoundaryHost: (id: string, hostId: string) => void;
  removeSelected: () => void;
  undo: () => void;
  redo: () => void;
  canUndo: () => boolean;
  canRedo: () => boolean;
  zoomFit: () => void;
  zoomBy: (factor: number) => void;
  getGraph: () => BpmnGraph;
  setSimulationMarkers: (active: string[], visited: string[], edges: string[]) => void;
  refreshVisibility: () => void;
  toCanvasPoint: (clientX: number, clientY: number) => { x: number; y: number };
  destroy: () => void;
}

export function createBpmnEditor(
  container: HTMLElement,
  graph: BpmnGraph,
  callbacks: {
    onSelect: (selection: BpmnSelection | null) => void;
    onChange: () => void;
  },
): BpmnCanvasEditor {
  function ContextPadProvider(this: any, contextPad: any, connect: any, modeling: any) {
    contextPad.registerProvider(this);
    this.getContextPadEntries = (element: any) => {
      if (!element.type || element.waypoints) return {};
      return {
        connect: {
          group: 'connect', className: 'bpmn-pad bpmn-pad-connect',
          title: 'Nối sequence flow (kéo)',
          action: {
            dragstart: (event: Event) => connect.start(event, element),
            click: (event: Event) => connect.start(event, element, null, true),
          },
        },
        delete: {
          group: 'edit', className: 'bpmn-pad bpmn-pad-delete', title: 'Xóa',
          action: { click: () => modeling.removeElements([element]) },
        },
      };
    };
  }
  (ContextPadProvider as any).$inject = ['contextPad', 'connect', 'modeling'];

  const diagram = new Diagram({
    canvas: { container },
    modules: [
      ModelingModule, MoveModule, ConnectModule, ContextPadModule,
      AttachSupportModule, ResizeModule, ZoomScrollModule, MoveCanvasModule,
      {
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

  const root = elementFactory.createRoot({ id: '__root', type: undefined });
  canvas.setRootElement(root);

  const shapesById: Record<string, any> = {};
  const order = { pool: 0, lane: 1, subProcess: 2 } as Record<string, number>;
  const sorted = [...graph.nodes].sort(
    (a, b) => (order[a.type] ?? 3) - (order[b.type] ?? 3),
  );
  for (const node of sorted) {
    const def = BPMN_NODE_TYPES[node.type];
    const shape = elementFactory.createShape({
      id: node.id, type: node.type, x: node.x, y: node.y,
      width: node.w ?? def.w, height: node.h ?? def.h,
      name: node.label, props: { ...node.props },
    });
    shapesById[node.id] = shape;
    const parent = node.props.parentId && shapesById[node.props.parentId]
      && isContainer(shapesById[node.props.parentId].type)
      ? shapesById[node.props.parentId] : root;
    canvas.addShape(shape, parent);
  }
  for (const node of graph.nodes) {
    if (isBoundary(node.type) && node.props.hostId && shapesById[node.props.hostId]) {
      shapesById[node.id].host = shapesById[node.props.hostId];
    }
  }
  for (const edge of graph.edges) {
    const source = shapesById[edge.source];
    const target = shapesById[edge.target];
    if (!source || !target) continue;
    const connection = elementFactory.createConnection({
      id: edge.id, type: 'sequenceFlow', source, target,
      name: edge.label || '', condition: edge.condition || '',
      kind: edge.kind || 'sequence', messageName: edge.messageName || '',
      waypoints: [
        { x: source.x + source.width, y: source.y + source.height / 2 },
        { x: target.x, y: target.y + target.height / 2 },
      ],
    });
    canvas.addConnection(connection, root);
  }

  eventBus.on('selection.changed', ({ newSelection }: any) => {
    const element = newSelection[0];
    callbacks.onSelect(element
      ? { kind: element.waypoints ? 'edge' : 'node', id: element.id }
      : null);
  });
  eventBus.on('commandStack.changed', () => callbacks.onChange());

  const taskAt = (point: { x: number; y: number }) => {
    let found: any = null;
    elementRegistry.forEach((el: any) => {
      if (['userTask', 'serviceTask', 'scriptTask', 'dmnTask', 'callActivity',
        'subProcess'].includes(el.type)
        && point.x >= el.x && point.x <= el.x + el.width
        && point.y >= el.y && point.y <= el.y + el.height) {
        found = el;
      }
    });
    return found;
  };

  const containerAt = (point: { x: number; y: number }, excludeId?: string) => {
    let found: any = null;
    let smallest = Infinity;
    elementRegistry.forEach((el: any) => {
      if (!isContainer(el.type) || el.id === excludeId) return;
      if (point.x >= el.x && point.x <= el.x + el.width
        && point.y >= el.y && point.y <= el.y + el.height
        && el.width * el.height < smallest) {
        found = el;
        smallest = el.width * el.height;
      }
    });
    return found;
  };

  const refreshVisibility = () => {
    elementRegistry.forEach((el: any) => {
      if (!el.type || el.waypoints) return;
      const parent = el.parent;
      const hidden = parent?.type === 'subProcess'
        && parent.props?.expanded === false;
      const gfx = canvas.getGraphics(el);
      if (gfx) gfx.style.display = hidden ? 'none' : '';
    });
  };
  refreshVisibility();

  return {
    addShape(type, center) {
      const def = BPMN_NODE_TYPES[type];
      const selected = selection.get()[0];
      const shape = elementFactory.createShape({
        id: nextBpmnId(type), type, width: def.w, height: def.h,
        name: def.label,
        props: type === 'boundaryTimer' ? { timerDuration: 'PT4H' }
          : type === 'subProcess' ? { expanded: true }
            : type === 'scriptTask' ? { scriptFormat: 'groovy', script: '' }
              : {},
      });
      const host = isBoundary(type)
        ? (center ? taskAt(center) : null)
          || (selected && ['userTask', 'serviceTask', 'scriptTask', 'dmnTask',
            'callActivity', 'subProcess'].includes(selected.type)
            ? selected : null)
        : null;
      if (host && !center) {
        modeling.createShape(shape, {
          x: host.x + host.width / 2, y: host.y + host.height,
        }, host.parent || root);
        modeling.updateAttachment(shape, host);
      } else {
        const point = center || { x: 320, y: 300 };
        const parent = containerAt(point, shape.id) || root;
        modeling.createShape(shape, point, parent);
        if (host) modeling.updateAttachment(shape, host);
      }
      selection.select(shape);
    },
    updateNode(id, label, props) {
      const element = elementRegistry.get(id);
      if (!element) return;
      modeling.updateProperties(element, { name: label, props: { ...props } });
      refreshVisibility();
    },
    updateEdge(id, label, condition) {
      const element = elementRegistry.get(id);
      if (!element) return;
      modeling.updateProperties(element, { name: label, condition });
    },
    setBoundaryHost(id, hostId) {
      const element = elementRegistry.get(id);
      const host = elementRegistry.get(hostId);
      if (!element || !host) return;
      modeling.updateAttachment(element, host);
      modeling.moveElements([element], {
        x: host.x + host.width / 2 - (element.x + element.width / 2),
        y: host.y + host.height - (element.y + element.height / 2),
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
    zoomFit: () => canvas.zoom('fit-viewport'),
    zoomBy: (factor) => canvas.zoom(Math.min(3, Math.max(0.2, canvas.zoom() * factor))),
    getGraph() {
      const nodes: BpmnNode[] = [];
      const edges: BpmnEdge[] = [];
      elementRegistry.forEach((el: any) => {
        if (!el.type) return;
        if (el.waypoints) {
          edges.push({
            id: el.id, source: el.source.id, target: el.target.id,
            label: el.name || undefined,
            condition: el.condition || undefined,
            kind: el.kind === 'message' ? 'message' : undefined,
            messageName: el.messageName || undefined,
          });
        } else {
          // Parent theo hình học: kéo node vào/ra container là đổi parent.
          const center = { x: el.x + el.width / 2, y: el.y + el.height / 2 };
          let parentId: string | undefined;
          if (el.type === 'lane') {
            parentId = containerAt(center, el.id)?.type === 'pool'
              ? containerAt(center, el.id).id : (el.props || {}).parentId;
          } else if (el.type !== 'pool') {
            const container = containerAt(center, el.id);
            parentId = container ? container.id : undefined;
            if (isBoundary(el.type) && el.host?.parent?.type === 'subProcess') {
              parentId = el.host.parent.id;
            }
          }
          nodes.push({
            id: el.id, type: el.type, label: el.name || '',
            x: Math.round(el.x), y: Math.round(el.y),
            w: isContainer(el.type) ? Math.round(el.width) : undefined,
            h: isContainer(el.type) ? Math.round(el.height) : undefined,
            props: {
              ...(el.props || {}),
              parentId,
              hostId: el.host ? el.host.id : (el.props || {}).hostId,
            },
          });
        }
      });
      return { nodes, edges };
    },
    toCanvasPoint(clientX, clientY) {
      const rect = container.getBoundingClientRect();
      const viewbox = canvas.viewbox();
      return {
        x: viewbox.x + (clientX - rect.left) / viewbox.scale,
        y: viewbox.y + (clientY - rect.top) / viewbox.scale,
      };
    },
    refreshVisibility,
    setSimulationMarkers(active, visited, edgeIds) {
      elementRegistry.forEach((el: any) => {
        if (!el.type) return;
        canvas.removeMarker(el, 'sim-active');
        canvas.removeMarker(el, 'sim-visited');
        if (el.waypoints) {
          if (edgeIds.includes(el.id)) canvas.addMarker(el, 'sim-visited');
        } else if (active.includes(el.id)) {
          canvas.addMarker(el, 'sim-active');
        } else if (visited.includes(el.id)) {
          canvas.addMarker(el, 'sim-visited');
        }
      });
    },
    destroy: () => diagram.destroy(),
  };
}
