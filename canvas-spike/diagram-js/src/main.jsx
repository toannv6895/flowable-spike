import React, { useEffect, useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { Button, Input, Segmented, Space, Typography } from 'antd';
import 'diagram-js/assets/diagram-js.css';
import './styles.css';
import { createEditor } from './diagram.js';
import { initialBpmn, initialCmmn } from './model.js';
import { toBpmnXml, fromBpmnXml, toCmmnXml, fromCmmnXml } from './xml.js';

const FIELDS = {
  userTask: [['name', 'Name'], ['assignee', 'Assignee'], ['formKey', 'formKey (sr:reference)'], ['slaKey', 'slaKey (sr:reference)']],
  serviceTask: [['name', 'Name'], ['srKey', 'sr:reference key']],
  boundaryEvent: [['name', 'Name'], ['timer', 'Timer (ISO8601)']],
  humanTask: [['name', 'Name'], ['assignee', 'Assignee']],
  sentry: [['name', 'Name'], ['standardEvent', 'Standard event']],
  sequenceFlow: [['name', 'Name'], ['condition', 'Condition']],
  stage: [['name', 'Name']],
  userEventListener: [['name', 'Name']],
  startEvent: [['name', 'Name']],
  endEvent: [['name', 'Name']],
  exclusiveGateway: [['name', 'Name']]
};

function App() {
  const [kind, setKind] = useState(new URLSearchParams(location.search).get('kind') || 'bpmn');
  const [selected, setSelected] = useState(null);
  const [xml, setXml] = useState('');
  const [status, setStatus] = useState('');
  const [tick, setTick] = useState(0);
  const canvasRef = useRef(null);
  const editorRef = useRef(null);
  const graphRef = useRef({ bpmn: initialBpmn(), cmmn: initialCmmn() });

  useEffect(() => {
    const editor = createEditor(canvasRef.current, kind, graphRef.current[kind], (el) => {
      setSelected(el ? { id: el.id, type: el.type, props: { ...(el.props || {}) },
        host: el.host ? el.host.id : undefined } : null);
    });
    editorRef.current = editor;
    window.__spike = { editor, kind,
      exportXml: async () => kind === 'bpmn' ? toBpmnXml(editor.getGraph()) : toCmmnXml(editor.getGraph()),
      getGraph: () => editor.getGraph() };
    return () => { graphRef.current[kind] = editor.getGraph(); editor.destroy(); };
  }, [kind, tick]);

  const exportXml = async () => {
    const out = await window.__spike.exportXml();
    setXml(out); window.__savedXml = out;
    setStatus(`Exported ${out.length} chars`);
  };
  const importXml = async () => {
    try {
      graphRef.current[kind] = kind === 'bpmn' ? await fromBpmnXml(xml) : await fromCmmnXml(xml);
      setTick(t => t + 1); setStatus('Imported OK');
    } catch (e) { setStatus('Import error: ' + e.message); }
  };
  const setProp = (key, value) => {
    const el = editorRef.current.selectById(selected.id);
    editorRef.current.updateProps(el, { [key]: value });
  };

  return (
    <div style={{ fontFamily: 'sans-serif', padding: 12 }}>
      <Space wrap>
        <Typography.Title level={4} style={{ margin: 0 }}>diagram-js spike (no watermark)</Typography.Title>
        <Segmented value={kind} onChange={setKind}
          options={[{ label: 'BPMN', value: 'bpmn' }, { label: 'CMMN', value: 'cmmn' }]} />
        <Button data-testid="export" onClick={exportXml}>Export XML</Button>
        <Button data-testid="import" onClick={importXml}>Import XML</Button>
        <Button data-testid="undo" onClick={() => editorRef.current.undo()}>Undo</Button>
        <Button data-testid="redo" onClick={() => editorRef.current.redo()}>Redo</Button>
        <Button danger onClick={() => editorRef.current.removeSelected()}>Delete</Button>
        <span data-testid="status">{status}</span>
      </Space>
      <div style={{ display: 'flex', gap: 12, marginTop: 10 }}>
        <div ref={canvasRef} data-testid="canvas"
          style={{ flex: 1, height: 540, border: '1px solid #ccc', position: 'relative', background: '#fff' }} />
        <div style={{ width: 280 }} data-testid="properties">
          <Typography.Title level={5}>Properties</Typography.Title>
          {selected ? (
            <div>
              <div style={{ marginBottom: 8 }}><b>{selected.type}</b> <code>{selected.id}</code>
                {selected.host && <div>host: <code>{selected.host}</code></div>}</div>
              {(FIELDS[selected.type] || [['name', 'Name']]).map(([key, label]) => (
                <label key={key} style={{ display: 'block', marginBottom: 8 }}>{label}
                  <Input data-testid={'prop-' + key} value={selected.props[key] || ''}
                    onChange={e => setProp(key, e.target.value)} />
                </label>
              ))}
            </div>
          ) : <div>Select a shape or connection. Palette: click or drag. Connect: select shape, drag the → context pad.</div>}
        </div>
      </div>
      <Input.TextArea data-testid="xml" value={xml} onChange={e => setXml(e.target.value)}
        rows={10} style={{ marginTop: 10, fontFamily: 'monospace', fontSize: 11 }} />
    </div>
  );
}
createRoot(document.getElementById('root')).render(<App />);
