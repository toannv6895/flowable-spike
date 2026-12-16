import React, { useCallback, useMemo, useRef, useState } from 'react';
import { ReactFlow, ReactFlowProvider, Background, Controls, MiniMap, Handle, Position,
  addEdge, applyNodeChanges, applyEdgeChanges, useReactFlow } from '@xyflow/react';
import { Button, Input, Modal, Segmented, Select, message } from 'antd';
import { exportBpmn, importBpmn, BPMN_KINDS } from './bpmnXml.js';
import { exportCmmn, importCmmn, CMMN_KINDS } from './cmmnXml.js';
import { sampleBpmn, sampleCmmn } from './sample.js';

const PALETTE = {
  bpmn: [['start', '○ Start'], ['userTask', '▭ User task'], ['serviceTask', '▭ Service task'],
         ['gateway', '◇ Gateway'], ['boundary', '◷ Boundary timer'], ['end', '◎ End']],
  cmmn: [['stage', '▢ Stage'], ['humanTask', '▭ Human task'], ['userEvent', '⬡ User event']]
};
let seq = 100;

function ShapeNode({ data }) {
  const k = data.kind;
  return (
    <div className={`shape ${k}`} data-kind={k}>
      <Handle type="target" position={Position.Left} />
      {['userTask', 'serviceTask', 'humanTask'].includes(k) && <span className="tag">{k}</span>}
      {k === 'gateway' && <><span className="diamond" /><span className="x">×</span>
        <span className="ev-label">{data.label}</span></>}
      {k === 'boundary' && <><span>◷</span><span className="ev-label">{data.label} · {data.timer}</span></>}
      {['start', 'end'].includes(k) && <span className="ev-label">{data.label}</span>}
      {k === 'stage' && <span className="stage-label">▢ {data.label}</span>}
      {['userTask', 'serviceTask', 'humanTask', 'userEvent'].includes(k) && (
        <span>{data.label}
          {(data.formKey || data.serviceKey || data.assignee) &&
            <span className="meta">{[data.assignee && `@${data.assignee}`,
              data.formKey && `form:${data.formKey}`, data.slaKey && `sla:${data.slaKey}`,
              data.serviceKey && `sr:${data.serviceKey}`].filter(Boolean).join(' · ')}</span>}
        </span>)}
      <Handle type="source" position={k === 'boundary' ? Position.Bottom : Position.Right} />
    </div>
  );
}
const nodeTypes = { bpmn: ShapeNode, cmmn: ShapeNode };

function Editor({ mode }) {
  const init = useMemo(() => (mode === 'bpmn' ? sampleBpmn() : sampleCmmn()), [mode]);
  const [nodes, setNodes] = useState(init.nodes);
  const [edges, setEdges] = useState(init.edges);
  const [selNode, setSelNode] = useState(null);
  const [selEdge, setSelEdge] = useState(null);
  const [xml, setXml] = useState('');
  const [xmlOpen, setXmlOpen] = useState(false);
  const history = useRef([]);
  const { screenToFlowPosition } = useReactFlow();
  const kinds = mode === 'bpmn' ? BPMN_KINDS : CMMN_KINDS;

  const snapshot = useCallback(() => {
    history.current.push(JSON.stringify({ nodes, edges }));
    if (history.current.length > 50) history.current.shift();
  }, [nodes, edges]);

  const undo = () => {
    const prev = history.current.pop();
    if (!prev) return message.info('Không còn gì để undo');
    const { nodes: n, edges: e } = JSON.parse(prev);
    setNodes(n); setEdges(e); setSelNode(null); setSelEdge(null);
  };

  const addNode = (kind, position) => {
    snapshot();
    const id = `${kind}_${seq++}`;
    const node = { id, type: mode, position: position || { x: 120 + (seq % 5) * 40, y: 90 + (seq % 4) * 50 },
      style: { width: kinds[kind].w, height: kinds[kind].h },
      data: { kind, label: kinds[kind].label, assignee: '', formKey: '', slaKey: '', serviceKey: '', timer: 'PT4H' } };
    if (kind === 'boundary') {
      const host = nodes.find(n => n.id === selNode && n.data.kind === 'userTask')
        || nodes.find(n => n.data.kind === 'userTask');
      if (!host) return message.warning('Boundary cần một user task để gắn');
      node.parentId = host.id; node.position = { x: 57, y: 52 };
      node.data.attachedTo = host.id; node.data.label = 'SLA timer';
    }
    if (mode === 'cmmn' && kind !== 'stage') {
      const stage = nodes.find(n => n.data.kind === 'stage');
      if (stage) { node.parentId = stage.id; node.position = { x: 60 + (seq % 3) * 60, y: 220 }; }
    }
    setNodes(ns => [...ns, node]);
    setSelNode(id);
  };

  const isValidConnection = useCallback(c => {
    if (c.source === c.target) return false;
    const s = nodes.find(n => n.id === c.source), t = nodes.find(n => n.id === c.target);
    if (!s || !t) return false;
    if (t.data.kind === 'start' || s.data.kind === 'end') return false;      // BPMN rule tự viết
    if (t.data.kind === 'stage' || s.data.kind === 'stage') return false;    // CMMN: sentry giữa plan item
    return !edges.some(e => e.source === c.source && e.target === c.target);
  }, [nodes, edges]);

  const onConnect = useCallback(c => {
    snapshot();
    setEdges(es => addEdge({ ...c, id: `flow_${seq++}`, data: mode === 'cmmn' ? { standardEvent: 'occur' } : {} }, es));
  }, [snapshot, mode]);

  const patchNode = (id, patch) => setNodes(ns => ns.map(n =>
    n.id === id ? { ...n, data: { ...n.data, ...patch } } : n));
  const patchEdge = (id, patch) => setEdges(es => es.map(e =>
    e.id === id ? { ...e, ...patch, data: { ...e.data, ...(patch.data || {}) } } : e));

  const doExport = async () => mode === 'bpmn' ? exportBpmn(nodes, edges) : exportCmmn(nodes, edges);
  const showXml = async () => {
    try { const x = await doExport(); setXml(x); setXmlOpen(true); window.__xml = x; }
    catch (e) { message.error(String(e.message || e)); }
  };
  const doImport = async () => {
    try {
      const r = mode === 'bpmn' ? await importBpmn(xml) : await importCmmn(xml);
      snapshot(); setNodes(r.nodes); setEdges(r.edges); setXmlOpen(false);
      message.success(`Import ${r.nodes.length} node, ${r.edges.length} edge, ${r.warnings.length} warning`);
    } catch (e) { message.error('Import lỗi: ' + (e.message || e)); }
  };
  const roundTrip = async () => {
    try {
      const x1 = await doExport();
      const r = mode === 'bpmn' ? await importBpmn(x1) : await importCmmn(x1);
      const x2 = mode === 'bpmn' ? await exportBpmn(r.nodes, r.edges) : await exportCmmn(r.nodes, r.edges);
      const ok = x1 === x2;
      window.__roundTrip = { mode, ok, warnings: r.warnings.length };
      message[ok ? 'success' : 'warning'](
        `Round-trip ${mode.toUpperCase()}: XML ${ok ? 'ổn định, không mất extension/DI' : 'khác sau import'}, ${r.warnings.length} warning`);
    } catch (e) { message.error(String(e.message || e)); }
  };

  const node = nodes.find(n => n.id === selNode);
  const edge = edges.find(e => e.id === selEdge);
  const F = ({ label, children }) => <div className="field"><label>{label}</label>{children}</div>;

  return (
    <div className="main">
      <div className="palette">
        {PALETTE[mode].map(([kind, label]) => (
          <Button key={kind} block draggable data-palette={kind}
            onDragStart={e => e.dataTransfer.setData('application/kind', kind)}
            onClick={() => addNode(kind)}>{label}</Button>))}
        <div className="hint">Bấm hoặc kéo vào canvas. Kéo từ handle phải sang handle trái để nối.
          Chọn node/edge để sửa properties. Delete để xoá.</div>
        <Button block onClick={undo} data-testid="undo">↩ Undo</Button>
      </div>

      <div className="canvas"
        onDragOver={e => e.preventDefault()}
        onDrop={e => { const kind = e.dataTransfer.getData('application/kind');
          if (kind) addNode(kind, screenToFlowPosition({ x: e.clientX, y: e.clientY })); }}>
        <ReactFlow nodes={nodes} edges={edges} nodeTypes={nodeTypes} fitView
          defaultEdgeOptions={{ type: 'smoothstep' }}
          proOptions={{ hideAttribution: true }}
          onNodesChange={c => setNodes(ns => applyNodeChanges(c, ns))}
          onEdgesChange={c => setEdges(es => applyEdgeChanges(c, es))}
          onConnect={onConnect} isValidConnection={isValidConnection}
          onNodeClick={(_, n) => { setSelNode(n.id); setSelEdge(null); }}
          onEdgeClick={(_, e) => { setSelEdge(e.id); setSelNode(null); }}
          onPaneClick={() => { setSelNode(null); setSelEdge(null); }}>
          <Background /><Controls /><MiniMap />
        </ReactFlow>
      </div>

      <div className="props">
        <h4>Properties</h4>
        {node && <>
          <F label="Id / loại"><Input value={`${node.id} · ${node.data.kind}`} disabled /></F>
          <F label="Tên"><Input value={node.data.label} data-testid="prop-label"
            onChange={e => patchNode(node.id, { label: e.target.value })} /></F>
          {node.data.kind === 'userTask' && <>
            <F label="Assignee (flowable:assignee)"><Input value={node.data.assignee || ''}
              onChange={e => patchNode(node.id, { assignee: e.target.value })} /></F>
            <F label="formKey (sr:reference)"><Input value={node.data.formKey || ''}
              onChange={e => patchNode(node.id, { formKey: e.target.value })} /></F>
            <F label="slaKey (sr:reference)"><Input value={node.data.slaKey || ''}
              onChange={e => patchNode(node.id, { slaKey: e.target.value })} /></F></>}
          {node.data.kind === 'humanTask' && <>
            <F label="formKey (sr:reference)"><Input value={node.data.formKey || ''}
              onChange={e => patchNode(node.id, { formKey: e.target.value })} /></F>
            <F label="slaKey (sr:reference)"><Input value={node.data.slaKey || ''}
              onChange={e => patchNode(node.id, { slaKey: e.target.value })} /></F></>}
          {node.data.kind === 'serviceTask' &&
            <F label="serviceKey (sr:reference)"><Input value={node.data.serviceKey || ''}
              onChange={e => patchNode(node.id, { serviceKey: e.target.value })} /></F>}
          {node.data.kind === 'boundary' && <>
            <F label="Gắn trên task"><Input value={node.data.attachedTo || node.parentId || ''} disabled /></F>
            <F label="Timer duration (ISO-8601)"><Input value={node.data.timer || 'PT4H'}
              onChange={e => patchNode(node.id, { timer: e.target.value })} /></F></>}
        </>}
        {edge && <>
          <F label="Edge"><Input value={`${edge.source} → ${edge.target}`} disabled /></F>
          <F label="Nhãn"><Input value={edge.label || ''}
            onChange={e => patchEdge(edge.id, { label: e.target.value })} /></F>
          {mode === 'bpmn'
            ? <F label="Condition (trống = default flow)"><Input value={edge.data?.condition || ''}
                placeholder="${approved == true}"
                onChange={e => patchEdge(edge.id, { data: { condition: e.target.value } })} /></F>
            : <F label="Sentry standardEvent"><Select style={{ width: '100%' }}
                value={edge.data?.standardEvent || 'occur'}
                onChange={v => patchEdge(edge.id, { data: { standardEvent: v } })}
                options={['occur', 'complete', 'terminate', 'create', 'enable'].map(v => ({ value: v, label: v }))} /></F>}
        </>}
        {!node && !edge && <div style={{ color: '#6b7280', fontSize: 12 }}>
          Chưa chọn node/edge. Thử: bấm user task, gateway, boundary timer.</div>}
        <div style={{ marginTop: 16, display: 'flex', flexDirection: 'column', gap: 6 }}>
          <Button type="primary" block onClick={showXml} data-testid="export">Xuất XML</Button>
          <Button block onClick={roundTrip} data-testid="roundtrip">Round-trip check</Button>
        </div>
      </div>

      <Modal title={`${mode.toUpperCase()} XML`} open={xmlOpen} width={860}
        onCancel={() => setXmlOpen(false)}
        footer={[<Button key="i" onClick={doImport}>Import lại XML này</Button>,
                 <Button key="c" type="primary" onClick={() => setXmlOpen(false)}>Đóng</Button>]}>
        <Input.TextArea value={xml} rows={24} data-testid="xml"
          onChange={e => setXml(e.target.value)} style={{ fontFamily: 'monospace', fontSize: 11 }} />
      </Modal>
    </div>
  );
}

export default function App() {
  const [mode, setMode] = useState(
    new URLSearchParams(location.search).get('kind') === 'cmmn' ? 'cmmn' : 'bpmn');
  return (
    <div className="layout">
      <div className="topbar">
        <span className="title">Orchestrate Studio — xyflow canvas spike</span>
        <Segmented value={mode} onChange={setMode} data-testid="mode"
          options={[{ label: 'BPMN', value: 'bpmn' }, { label: 'CMMN', value: 'cmmn' }]} />
        <span className="spacer" />
        <span style={{ fontSize: 12, color: '#6b7280' }}>@xyflow/react 12 · MIT · attribution ẩn (proOptions)</span>
      </div>
      <ReactFlowProvider key={mode}><Editor mode={mode} /></ReactFlowProvider>
    </div>
  );
}
