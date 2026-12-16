import React, { useEffect, useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { Graph, Selection, History, Snapline, Keyboard, Clipboard, Dnd } from '@antv/x6';
import { Button, Form, Input, Select, Switch, Tabs, Tag, message } from 'antd';
import { KINDS, PALETTE, seedBpmn, seedCmmn, exportBpmn, importBpmn, exportCmmn, importCmmn } from './model.js';

let seq = 100;
const ports = {
  groups: {
    in: { position: 'left', attrs: { circle: { r: 5, magnet: true, stroke: '#1677ff', fill: '#fff' } } },
    out: { position: 'right', attrs: { circle: { r: 5, magnet: true, stroke: '#52c41a', fill: '#fff' } } },
  },
  items: [{ group: 'in', id: 'in' }, { group: 'out', id: 'out' }],
};
const POLY = { gateway: '0.5,0 1,0.5 0.5,1 0,0.5', sentry: '0.5,0 1,0.5 0.5,1 0,0.5',
  userEventListener: '0,0 0.8,0 1,0.5 0.8,1 0,1' };

function nodeConfig(n) {
  const k = KINDS[n.kind];
  const body = { fill: k.fill, stroke: k.stroke, strokeWidth: k.strokeWidth || 1.5,
    strokeDasharray: k.dash || undefined, rx: 8, ry: 8 };
  if (k.shape === 'polygon') body.refPoints = POLY[n.kind];
  const below = ['start', 'end', 'gateway', 'boundary'].includes(n.kind);
  const text = n.kind === 'stage'
    ? { text: n.label, refX: 10, refY: 16, textAnchor: 'start', fontSize: 13, fontWeight: 600, fill: '#262626' }
    : below
      ? { text: n.label, refY: '118%', fontSize: 12, fill: '#262626' }
      : { text: n.label, fontSize: 12, fill: '#262626',
          textWrap: { width: -8, height: -8, ellipsis: true } };
  return { id: n.id, shape: k.shape, x: n.x, y: n.y, width: n.w || k.w, height: n.h || k.h,
    zIndex: k.container ? 0 : 2, data: { kind: n.kind, props: { ...n.props } },
    ports: k.container ? undefined : ports, attrs: { body, text } };
}
function edgeConfig(e) {
  return { id: e.id, shape: 'edge', source: { cell: e.source, port: 'out' },
    target: { cell: e.target, port: 'in' }, zIndex: 1, data: { props: { ...e.props } },
    router: { name: 'orth' }, connector: { name: 'rounded' },
    attrs: { line: { stroke: '#595959', strokeWidth: 1.5, targetMarker: { name: 'block', size: 8 } } },
    labels: e.label ? [{ attrs: { label: { text: e.label, fontSize: 11 } },
      position: { distance: 0.5, offset: { x: 0, y: -10 } } }] : [] };
}
function graphToModel(graph) {
  return {
    nodes: graph.getNodes().map((c) => { const p = c.getPosition(), s = c.getSize();
      return { id: c.id, kind: c.getData().kind, x: Math.round(p.x), y: Math.round(p.y),
        w: s.width, h: s.height, label: c.attr('text/text') || '',
        parent: c.getParent()?.id, props: c.getData().props || {} }; }),
    edges: graph.getEdges().map((c) => ({ id: c.id, source: c.getSourceCellId(), target: c.getTargetCellId(),
      label: c.getLabels()[0]?.attrs?.label?.text || '', props: c.getData()?.props || {} })),
  };
}
function loadModel(graph, model) {
  graph.clearCells();
  const cells = model.nodes.map((n) => graph.createNode(nodeConfig(n)));
  graph.addCell(cells);
  for (const n of model.nodes) if (n.parent) graph.getCellById(n.parent)?.addChild(graph.getCellById(n.id));
  graph.addCell(model.edges.map((e) => graph.createEdge(edgeConfig(e))));
}

const FIELDS = {
  userTask: [['assignee', 'Assignee'], ['formKey', 'formKey'], ['slaKey', 'slaKey']],
  serviceTask: [['serviceKey', 'sr:reference serviceKey'], ['delegateExpression', 'delegateExpression']],
  boundary: [['timer', 'Timer (ISO8601)']],
  humanTask: [['assignee', 'Assignee'], ['formKey', 'formKey']],
  sentry: [['standardEvent', 'Standard event']],
};

function Editor({ kind }) {
  const ref = useRef(null), graphRef = useRef(null), dndRef = useRef(null), droppedRef = useRef(0);
  const [sel, setSel] = useState(null); // {cellId, isEdge, kind}
  const [xml, setXml] = useState('');
  const [status, setStatus] = useState('');
  const [form] = Form.useForm();

  useEffect(() => {
    const graph = new Graph({
      container: ref.current, autoResize: true, background: { color: '#fff' },
      grid: { visible: true, type: 'dot', args: { color: '#e8e8e8' } },
      panning: { enabled: true, modifiers: 'alt' },
      mousewheel: { enabled: true, modifiers: ['ctrl', 'meta'], minScale: 0.3, maxScale: 2.5 },
      connecting: {
        router: { name: 'orth' }, connector: { name: 'rounded' },
        allowBlank: false, allowLoop: false, allowEdge: false, snap: { radius: 24 },
        createEdge: () => graph.createEdge(edgeConfig({ id: `flow_${++seq}`, source: '', target: '', label: '', props: {} })),
        validateConnection: ({ sourceCell, targetCell, targetMagnet }) =>
          !!targetMagnet && sourceCell.id !== targetCell.id &&
          targetCell.getData()?.kind !== 'start' && sourceCell.getData()?.kind !== 'end',
      },
      embedding: { enabled: true, findParent: ({ node }) => {
        const c = node.getBBox().center;
        return graph.getNodes().filter((p) => p.id !== node.id && p.getBBox().containsPoint(c) &&
          ((node.getData().kind === 'boundary' && p.getData().kind === 'userTask') ||
           (kind === 'cmmn' && p.getData().kind === 'stage' && node.getData().kind !== 'stage')));
      } },
      highlighting: { embedding: { name: 'stroke', args: { attrs: { stroke: '#722ed1', strokeWidth: 2 } } } },
    });
    graph.use(new Selection({ enabled: true, rubberband: true, showNodeSelectionBox: true }));
    graph.use(new History({ enabled: true }));
    graph.use(new Snapline({ enabled: true }));
    graph.use(new Keyboard({ enabled: true }));
    graph.use(new Clipboard({ enabled: true }));
    dndRef.current = new Dnd({ target: graph, scaled: false,
      validateNode: () => { droppedRef.current = Date.now(); return true; } });
    graph.bindKey(['ctrl+z', 'meta+z'], () => graph.undo());
    graph.bindKey(['ctrl+shift+z', 'ctrl+y'], () => graph.redo());
    graph.bindKey(['ctrl+c'], () => graph.copy(graph.getSelectedCells()));
    graph.bindKey(['ctrl+v'], () => graph.paste({ offset: 24 }));
    graph.bindKey(['delete', 'backspace'], () => graph.removeCells(graph.getSelectedCells()));
    const onSel = () => {
      const cells = graph.getSelectedCells();
      const c = cells[0];
      if (!c) { setSel(null); return; }
      const isEdge = c.isEdge();
      const k = isEdge ? 'edge' : c.getData().kind;
      setSel({ cellId: c.id, isEdge, kind: k });
      form.setFieldsValue({ label: isEdge ? (c.getLabels()[0]?.attrs?.label?.text || '') : (c.attr('text/text') || ''),
        ...(isEdge ? c.getData()?.props : c.getData().props) });
    };
    graph.on('selection:changed', onSel);
    graphRef.current = graph;
    loadModel(graph, kind === 'bpmn' ? seedBpmn() : seedCmmn()); graph.cleanHistory();
    graph.zoomToFit({ padding: 24, maxScale: 1 });
    window.__spike = { graph, kind, graphToModel: () => graphToModel(graph),
      exportXml: () => (kind === 'bpmn' ? exportBpmn(graphToModel(graph)) : exportCmmn(graphToModel(graph))) };
    return () => graph.dispose();
  }, [kind]);

  const addNode = (k, evt) => {
    const graph = graphRef.current;
    const n = { id: `${k}_${++seq}`, kind: k, x: 120 + (seq % 5) * 36, y: 120 + (seq % 4) * 30,
      label: KINDS[k].label, props: k === 'boundary' ? { timer: 'PT1H', cancelActivity: true } : {} };
    const node = graph.createNode(nodeConfig(n));
    if (evt) dndRef.current.start(node, evt.nativeEvent); else graph.addCell(node);
  };
  const applyProps = (_, all) => {
    const graph = graphRef.current; if (!sel) return;
    const c = graph.getCellById(sel.cellId); if (!c) return;
    const { label, ...props } = all;
    if (sel.isEdge) {
      c.setData({ props });
      c.setLabels(label ? [{ attrs: { label: { text: label, fontSize: 11 } },
        position: { distance: 0.5, offset: { x: 0, y: -10 } } }] : []);
    } else {
      c.setData({ kind: sel.kind, props: { ...c.getData().props, ...props } });
      c.attr('text/text', label || '');
    }
  };
  const doExport = async () => {
    const out = await window.__spike.exportXml();
    setXml(out); window.__xml = out; setStatus(`exported ${out.length} bytes`);
    return out;
  };
  const doRoundTrip = async () => {
    const out = await doExport();
    const imp = kind === 'bpmn' ? await importBpmn(out) : await importCmmn(out);
    loadModel(graphRef.current, imp.model); graphRef.current.cleanHistory();
    const out2 = await window.__spike.exportXml();
    const keep = kind === 'bpmn'
      ? out2.includes('slaKey=') && out2.includes('serviceKey=') && out2.includes('attachedToRef=')
      : out2.includes('sentryRef=') && out2.includes('entryCriterion');
    setXml(out2); window.__xml = out2;
    setStatus(`round-trip warnings=${imp.warnings.length} extension-kept=${keep}`);
    message[keep ? 'success' : 'error'](`Round-trip ${keep ? 'OK' : 'LOST extension'}`);
  };

  return (
    <div style={{ display: 'flex', gap: 8, padding: 8, fontFamily: 'sans-serif' }}>
      <div style={{ width: 130, display: 'flex', flexDirection: 'column', gap: 6 }}>
        <Tag color="blue">Palette (click / drag)</Tag>
        {PALETTE[kind].map((k) => (
          <Button key={k} data-testid={`palette-${k}`} style={{ textAlign: 'left' }}
            onClick={() => { if (Date.now() - droppedRef.current > 400) addNode(k); }}
            onMouseDown={(e) => { const x0 = e.clientX, y0 = e.clientY;
              const move = (ev) => { if (Math.hypot(ev.clientX - x0, ev.clientY - y0) > 6) {
                cleanup(); addNode(k, { nativeEvent: ev }); } };
              const cleanup = () => { window.removeEventListener('mousemove', move);
                window.removeEventListener('mouseup', cleanup); };
              window.addEventListener('mousemove', move);
              window.addEventListener('mouseup', cleanup); }}>
            {KINDS[k].label}
          </Button>
        ))}
        <div style={{ fontSize: 11, color: '#888' }}>Drag from palette = Dnd drop, click = add. Drag green port → connect. Alt+drag canvas = pan, Ctrl+wheel = zoom, Ctrl+Z/Y, Ctrl+C/V, Del.</div>
      </div>
      <div style={{ flex: 1, minWidth: 0 }}>
        <div style={{ display: 'flex', gap: 6, marginBottom: 6, alignItems: 'center' }}>
          <Button data-testid="export" type="primary" onClick={doExport}>Export XML</Button>
          <Button data-testid="roundtrip" onClick={doRoundTrip}>Export → Import → Export</Button>
          <Button data-testid="undo" onClick={() => graphRef.current.undo()}>Undo</Button>
          <Button onClick={() => graphRef.current.redo()}>Redo</Button>
          <Button onClick={() => graphRef.current.zoomToFit({ padding: 24 })}>Fit</Button>
          <span data-testid="status" style={{ fontSize: 12 }}>{status}</span>
        </div>
        <div ref={ref} data-testid="canvas" style={{ height: 520, border: '1px solid #d9d9d9', position: 'relative' }} />
        <pre data-testid="xml" style={{ maxHeight: 170, overflow: 'auto', fontSize: 11, background: '#fafafa', padding: 8 }}>{xml}</pre>
      </div>
      <div style={{ width: 240 }}>
        <Tag color="purple">Properties {sel ? `— ${sel.kind} ${sel.cellId}` : '(select node/edge)'}</Tag>
        <Form form={form} layout="vertical" size="small" style={{ marginTop: 8 }}
          onValuesChange={applyProps} disabled={!sel}>
          <Form.Item name="label" label="Label / name"><Input data-testid="prop-label" /></Form.Item>
          {(FIELDS[sel?.kind] || []).map(([name, label]) => (
            <Form.Item key={name} name={name} label={label}><Input data-testid={`prop-${name}`} /></Form.Item>
          ))}
          {sel?.kind === 'boundary' && (
            <Form.Item name="cancelActivity" label="Cancel activity" valuePropName="checked"><Switch /></Form.Item>)}
          {sel?.isEdge && kind === 'bpmn' && (
            <Form.Item name="condition" label="Condition"><Input data-testid="prop-condition" /></Form.Item>)}
          {sel?.kind === 'sentry' && (
            <Form.Item name="standardEvent" label="Standard event (select)">
              <Select options={['occur', 'complete', 'create'].map((v) => ({ value: v }))} /></Form.Item>)}
        </Form>
      </div>
    </div>
  );
}

function App() {
  const init = new URLSearchParams(location.search).get('kind') || 'bpmn';
  const [kind, setKind] = useState(init);
  return (
    <div>
      <Tabs activeKey={kind} onChange={setKind} style={{ padding: '0 12px' }}
        items={[{ key: 'bpmn', label: 'BPMN — AntV X6 spike' }, { key: 'cmmn', label: 'CMMN — AntV X6 spike' }]} />
      <Editor key={kind} kind={kind} />
    </div>
  );
}
createRoot(document.getElementById('root')).render(<App />);
