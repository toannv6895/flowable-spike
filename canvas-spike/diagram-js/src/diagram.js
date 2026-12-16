// diagram-js canvas: renderer + rules + palette + context pad, shared BPMN/CMMN.
// Everything notation-specific is ours; diagram-js gives canvas, selection,
// move, connect, create (palette drag), command stack (undo/redo), attach.
import Diagram from 'diagram-js';
import ModelingModule from 'diagram-js/lib/features/modeling/index.js';
import MoveModule from 'diagram-js/lib/features/move/index.js';
import ConnectModule from 'diagram-js/lib/features/connect/index.js';
import CreateModule from 'diagram-js/lib/features/create/index.js';
import PaletteModule from 'diagram-js/lib/features/palette/index.js';
import ContextPadModule from 'diagram-js/lib/features/context-pad/index.js';
import AttachSupportModule from 'diagram-js/lib/features/attach-support/index.js';
import ResizeModule from 'diagram-js/lib/features/resize/index.js';
import ZoomScrollModule from 'diagram-js/lib/navigation/zoomscroll/index.js';
import MoveCanvasModule from 'diagram-js/lib/navigation/movecanvas/index.js';
import BaseRenderer from 'diagram-js/lib/draw/BaseRenderer.js';
import RuleProvider from 'diagram-js/lib/features/rules/RuleProvider.js';
import { append as svgAppend, attr as svgAttr, create as svgCreate } from 'tiny-svg';
import { BPMN_TYPES, CMMN_TYPES } from './model.js';

const STROKE = '#333', FILL = '#fff';
let uid = 100;
const nextId = (type) => type + '_' + (++uid);

function text(parent, str, x, y, size = 12, anchor = 'middle') {
  const t = svgCreate('text');
  svgAttr(t, { x, y, 'text-anchor': anchor, 'font-size': size, 'font-family': 'sans-serif', fill: STROKE });
  t.textContent = str || '';
  svgAppend(parent, t);
  return t;
}
function shapeEl(parent, tag, attrs) {
  const el = svgCreate(tag);
  svgAttr(el, { fill: FILL, stroke: STROKE, 'stroke-width': 1.5, ...attrs });
  svgAppend(parent, el);
  return el;
}

class Renderer extends BaseRenderer {
  constructor(eventBus) { super(eventBus, 1500); }
  canRender(el) { return !!el.type; }
  drawShape(parent, el) {
    const { width: w, height: h, props = {} } = el;
    const g = svgCreate('g');
    svgAppend(parent, g);
    switch (el.type) {
      case 'startEvent': case 'endEvent': case 'boundaryEvent': {
        shapeEl(g, 'circle', { cx: w / 2, cy: h / 2, r: w / 2 - 1,
          'stroke-width': el.type === 'endEvent' ? 4 : 1.5,
          'stroke-dasharray': el.type === 'boundaryEvent' ? '4 2' : 'none' });
        if (el.type === 'boundaryEvent') { // clock
          shapeEl(g, 'circle', { cx: w / 2, cy: h / 2, r: w / 2 - 7, fill: 'none' });
          const p = svgCreate('path');
          svgAttr(p, { d: `M ${w / 2} ${h / 2 - 8} L ${w / 2} ${h / 2} L ${w / 2 + 6} ${h / 2 + 3}`,
            stroke: STROKE, fill: 'none', 'stroke-width': 1.5 });
          svgAppend(g, p);
        }
        text(g, props.name, w / 2, h + 14, 11);
        break;
      }
      case 'exclusiveGateway': case 'sentry': {
        shapeEl(g, 'path', { d: `M ${w / 2} 1 L ${w - 1} ${h / 2} L ${w / 2} ${h - 1} L 1 ${h / 2} Z` });
        if (el.type === 'exclusiveGateway') {
          const p = svgCreate('path');
          svgAttr(p, { d: `M ${w / 2 - 8} ${h / 2 - 8} L ${w / 2 + 8} ${h / 2 + 8} M ${w / 2 + 8} ${h / 2 - 8} L ${w / 2 - 8} ${h / 2 + 8}`,
            stroke: STROKE, 'stroke-width': 2.5 });
          svgAppend(g, p);
          text(g, props.name, w / 2, h + 14, 11);
        }
        break;
      }
      case 'stage': {
        shapeEl(g, 'rect', { x: 0, y: 0, width: w, height: h, rx: 14, fill: '#fafafa' });
        shapeEl(g, 'path', { d: `M 0 14 Q 0 0 14 0 L 110 0 L 96 22 L 0 22 Z`, fill: '#e6f0ff' });
        text(g, props.name || 'Stage', 48, 15, 12);
        break;
      }
      case 'userEventListener': {
        shapeEl(g, 'path', { d: `M 14 1 L ${w - 14} 1 L ${w - 1} ${h / 2} L ${w - 14} ${h - 1} L 14 ${h - 1} L 1 ${h / 2} Z` });
        text(g, '◉', w / 2, 20, 13);
        text(g, props.name, w / 2, h / 2 + 12, 12);
        break;
      }
      default: { // tasks
        shapeEl(g, 'rect', { x: 0, y: 0, width: w, height: h, rx: 10 });
        const icon = { userTask: '👤', humanTask: '👤', serviceTask: '⚙' }[el.type] || '';
        text(g, icon, 16, 20, 13);
        text(g, props.name, w / 2, h / 2 + 4, 12);
        const sub = props.formKey || props.srKey || props.assignee;
        if (sub) text(g, sub, w / 2, h - 8, 10);
      }
    }
    return g;
  }
  drawConnection(parent, el) {
    const pts = el.waypoints || [];
    const g = svgCreate('g');
    svgAppend(parent, g);
    const line = svgCreate('polyline');
    svgAttr(line, { points: pts.map(p => `${p.x},${p.y}`).join(' '),
      fill: 'none', stroke: STROKE, 'stroke-width': 1.5,
      'stroke-dasharray': el.type === 'sequenceFlow' ? 'none' : '5 3' });
    svgAppend(g, line);
    if (pts.length >= 2) { // arrowhead
      const a = pts[pts.length - 2], b = pts[pts.length - 1];
      const ang = Math.atan2(b.y - a.y, b.x - a.x);
      const p = (d, s) => `${b.x - 10 * Math.cos(ang + s * 0.42)},${b.y - 10 * Math.sin(ang + s * 0.42)}`;
      const head = svgCreate('polygon');
      svgAttr(head, { points: `${b.x},${b.y} ${p(10, 1)} ${p(10, -1)}`, fill: STROKE });
      svgAppend(g, head);
      const label = (el.props || {}).condition || (el.props || {}).name;
      if (label) text(g, label, (a.x + b.x) / 2, (a.y + b.y) / 2 - 6, 11);
    }
    return g;
  }
  getShapePath(el) {
    const { x, y, width: w, height: h } = el;
    return `M ${x} ${y} h ${w} v ${h} h ${-w} Z`;
  }
  getConnectionPath(el) {
    return 'M ' + (el.waypoints || []).map(p => `${p.x} ${p.y}`).join(' L ');
  }
}
Renderer.$inject = ['eventBus'];

function makeRules(kind) {
  class Rules extends RuleProvider {
    init() {
      this.addRule('connection.create', ({ source, target }) => {
        if (!source || !target || source === target) return false;
        if (kind === 'bpmn') {
          if (source.type === 'endEvent' || target.type === 'startEvent') return false;
          if (target.type === 'boundaryEvent') return false;
          if ((source.outgoing || []).some(c => c.target === target)) return false;
          return { type: 'sequenceFlow', props: {} };
        }
        if (source.type === 'sentry' && ['humanTask', 'stage', 'userEventListener'].includes(target.type)) {
          return { type: 'entryCriteria', props: {} };
        }
        if (target.type === 'sentry' && source.type !== 'sentry') {
          return { type: 'onPart', props: {} };
        }
        return false;
      });
      this.addRule('shape.attach', ({ shape, target }) =>
        kind === 'bpmn' && shape.type === 'boundaryEvent' &&
        ['userTask', 'serviceTask'].includes(target.type) ? 'attach' : false);
      this.addRule('shape.create', ({ shape, target }) => {
        if (!target) return false;
        if (kind === 'cmmn' && target.type === 'stage') return shape.type !== 'stage';
        return true; // root or any parent: spike-level permissive
      });
      this.addRule('elements.create', () => true);
      this.addRule('elements.move', () => true);
      this.addRule('shape.resize', ({ shape }) => shape.type === 'stage');
      this.addRule('connection.reconnect', () => true);
    }
  }
  Rules.$inject = ['eventBus'];
  return Rules;
}

export function createEditor(container, kind, graph, onSelect) {
  const TYPES = kind === 'bpmn' ? BPMN_TYPES : CMMN_TYPES;
  let editor; // filled below, providers close over it

  function PaletteProvider(palette, create, elementFactory, canvas, selection) {
    palette.registerProvider(this);
    this.getPaletteEntries = () => {
      const entries = {};
      for (const [type, def] of Object.entries(TYPES)) {
        entries['create-' + type] = {
          group: 'create', className: 'pal-icon pal-' + type, title: def.label,
          action: {
            dragstart: (event) => {
              const shape = elementFactory.createShape({
                id: nextId(type), type, width: def.w, height: def.h,
                props: { name: def.label }
              });
              create.start(event, shape);
            },
            click: () => editor.addShape(type)
          }
        };
      }
      return entries;
    };
  }
  PaletteProvider.$inject = ['palette', 'create', 'elementFactory', 'canvas', 'selection'];

  function ContextPadProvider(contextPad, connect, modeling, selection) {
    contextPad.registerProvider(this);
    this.getContextPadEntries = (element) => {
      if (!element.type || element.waypoints) return {};
      return {
        connect: {
          group: 'connect', className: 'pal-icon pal-connect', title: 'Connect (drag)',
          action: { dragstart: (event) => connect.start(event, element), click: (event) => connect.start(event, element, null, true) }
        },
        delete: {
          group: 'edit', className: 'pal-icon pal-delete', title: 'Delete',
          action: { click: () => modeling.removeElements([element]) }
        }
      };
    };
  }
  ContextPadProvider.$inject = ['contextPad', 'connect', 'modeling', 'selection'];

  const diagram = new Diagram({
    canvas: { container },
    modules: [
      ModelingModule, MoveModule, ConnectModule, CreateModule, PaletteModule,
      ContextPadModule, AttachSupportModule, ResizeModule,
      ZoomScrollModule, MoveCanvasModule,
      { renderer: ['type', Renderer], rulesProvider: ['type', makeRules(kind)],
        paletteProvider: ['type', PaletteProvider],
        contextPadProvider: ['type', ContextPadProvider],
        __init__: ['renderer', 'rulesProvider', 'paletteProvider', 'contextPadProvider'] }
    ]
  });

  const canvas = diagram.get('canvas');
  const elementFactory = diagram.get('elementFactory');
  const elementRegistry = diagram.get('elementRegistry');
  const modeling = diagram.get('modeling');
  const commandStack = diagram.get('commandStack');
  const selection = diagram.get('selection');
  const eventBus = diagram.get('eventBus');

  const root = elementFactory.createRoot({ id: '__root', type: undefined });
  canvas.setRootElement(root);

  const shapesById = {};
  const addInitial = (s) => {
    const def = TYPES[s.type];
    const shape = elementFactory.createShape({
      id: s.id, type: s.type, x: s.x, y: s.y,
      width: s.width || def.w, height: s.height || def.h,
      props: { ...(s.props || {}) }
    });
    shapesById[s.id] = shape;
    const parent = (s.parent && shapesById[s.parent]) || root;
    canvas.addShape(shape, parent);
    if (s.host && shapesById[s.host]) shape.host = shapesById[s.host];
    return shape;
  };
  // stages first so children find their parent
  [...graph.shapes].sort((a, b) => (a.type === 'stage' ? -1 : 0) - (b.type === 'stage' ? -1 : 0))
    .forEach(addInitial);
  for (const c of graph.connections) {
    const source = shapesById[c.source], target = shapesById[c.target];
    if (!source || !target) continue;
    const conn = elementFactory.createConnection({
      id: c.id, type: c.type, source, target, props: { ...(c.props || {}) },
      waypoints: [
        { x: source.x + source.width, y: source.y + source.height / 2 },
        { x: target.x, y: target.y + target.height / 2 }
      ]
    });
    canvas.addConnection(conn, root);
  }

  eventBus.on('selection.changed', ({ newSelection }) => onSelect(newSelection[0] || null));
  eventBus.on('element.changed', ({ element }) => {
    if (selection.get().includes(element)) onSelect(element);
  });

  editor = {
    diagram,
    addShape(type) {
      const def = TYPES[type];
      const selected = selection.get()[0];
      const shape = elementFactory.createShape({
        id: nextId(type), type, width: def.w, height: def.h, props: { name: def.label }
      });
      if (type === 'boundaryEvent' && selected && ['userTask', 'serviceTask'].includes(selected.type)) {
        modeling.createShape(shape,
          { x: selected.x + selected.width / 2, y: selected.y + selected.height }, root);
        modeling.updateAttachment(shape, selected);
      } else {
        const parent = (kind === 'cmmn' && selected && selected.type === 'stage') ? selected : root;
        const base = parent === root ? { x: 300, y: 300 } : { x: parent.x + 60, y: parent.y + 80 };
        modeling.createShape(shape, { x: base.x + def.w / 2, y: base.y + def.h / 2 }, parent);
      }
      selection.select(shape);
      return shape;
    },
    updateProps(element, props) {
      element.props = { ...element.props, ...props };
      eventBus.fire('element.changed', { element });
    },
    removeSelected() {
      const sel = selection.get();
      if (sel.length) modeling.removeElements(sel);
    },
    undo: () => commandStack.undo(),
    redo: () => commandStack.redo(),
    canUndo: () => commandStack.canUndo(),
    canRedo: () => commandStack.canRedo(),
    selectById(id) {
      const el = elementRegistry.get(id);
      if (el) selection.select(el);
      return el;
    },
    getGraph() {
      const shapes = [], connections = [];
      elementRegistry.forEach((el) => {
        if (!el.type) return;
        if (el.waypoints) {
          connections.push({ id: el.id, type: el.type, source: el.source.id,
            target: el.target.id, props: { ...(el.props || {}) } });
        } else {
          shapes.push({ id: el.id, type: el.type, x: Math.round(el.x), y: Math.round(el.y),
            width: Math.round(el.width), height: Math.round(el.height),
            props: { ...(el.props || {}) },
            host: el.host ? el.host.id : undefined,
            parent: el.parent && el.parent.type === 'stage' ? el.parent.id : undefined });
        }
      });
      return { shapes, connections };
    },
    destroy: () => diagram.destroy()
  };
  return editor;
}
