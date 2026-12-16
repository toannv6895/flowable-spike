import { useEffect, useMemo, useRef, useState } from 'react';
import {
  AlignCenterOutlined, AlignLeftOutlined, AlignRightOutlined,
  CheckCircleOutlined, CloseOutlined, ColumnWidthOutlined, DeleteOutlined,
  DownloadOutlined, ExpandOutlined, LayoutOutlined, LockOutlined,
  PlayCircleOutlined, RedoOutlined, RocketOutlined, SaveOutlined,
  SelectOutlined, UndoOutlined, UnlockOutlined, UploadOutlined,
  VerticalAlignMiddleOutlined, ZoomInOutlined, ZoomOutOutlined,
} from '@ant-design/icons';
import 'diagram-js/assets/diagram-js.css';
import { Identity } from '../../api/types';
import { DesignModel } from '../../api/design';
import {
  isNotFound, modelingApi, ModelingLock, ModelingProblem, parseContent,
} from '../../api/modeling';
import { FormApiError } from '../../formspike/api';
import {
  Hint, IconBtn, StatusDot, toastSuccess, toastWarning, useToastNotice,
} from '../ui';
import { registerSaveHandler } from '../saveAll';
import {
  CanvasXmlToggle, ModelingEditMode, XmlCodeEditor,
  describeError, downloadText, parseVariables, readFileText,
} from '../modelingShared';
import {
  CMMN_NODE_TYPES, CMMN_PALETTE_GROUPS, CMMN_STANDARD_EVENTS, CmmnGraph,
  CmmnNode, CmmnNodeProps, CmmnNodeType, defaultCmmnGraph,
  normalizeCmmnGraph,
} from './model';
import {
  cmmnGraphToXml, cmmnLocalProblemItems, cmmnWhereUsed, cmmnXmlToGraph,
} from './xml';
import { CmmnCanvasEditor, CmmnSelection, createCmmnEditor } from './diagram';

const GLYPH: Record<CmmnNodeType, string> = {
  stage: '⬠', planFragment: '▱', humanTask: '▭', processTask: '⧉',
  caseTask: '▣', decisionTask: '▦', userEventListener: '◎',
  timerEvent: '◷', milestone: '⚑',
};

function canonical(graph: CmmnGraph): string {
  const clean = (value: unknown): unknown => Array.isArray(value)
    ? value.map(clean)
    : value && typeof value === 'object'
      ? Object.fromEntries(Object.entries(value as Record<string, unknown>)
        .filter(([, v]) => v !== undefined).sort(([a], [b]) => a.localeCompare(b))
        .map(([k, v]) => [k, clean(v)]))
      : value;
  return JSON.stringify(clean({
    nodes: [...graph.nodes].sort((a, b) => a.id.localeCompare(b.id)),
    edges: [...graph.edges].sort((a, b) => a.id.localeCompare(b.id)),
  }));
}

/** CMMN editor diagram-js: palette/stage/sentry/properties/XML/deploy/start. */
export function CmmnEditor({ identity, model, onDirtyChange }: {
  identity: Identity; model: DesignModel;
  onDirtyChange?: (dirty: boolean) => void;
}) {
  const key = model.refKey;
  const [graph, setGraph] = useState<CmmnGraph>(() => defaultCmmnGraph());
  const [savedSnapshot, setSavedSnapshot] = useState<string | null>(null);
  const [version, setVersion] = useState<number | null>(null);
  const [deployedVersion, setDeployedVersion] = useState<number | null>(null);
  const [hasXml, setHasXml] = useState(false);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [problems, setProblems] = useState<ModelingProblem[]>([]);
  const [showProblems, setShowProblems] = useState(false);
  const [selection, setSelection] = useState<CmmnSelection | null>(null);
  const [epoch, setEpoch] = useState(0);
  const [undoRedo, setUndoRedo] = useState({ undo: false, redo: false });
  const [mode, setMode] = useState<ModelingEditMode>('canvas');
  const [xmlText, setXmlText] = useState('');
  const [xmlBaseline, setXmlBaseline] = useState('');
  const [lock, setLock] = useState<ModelingLock | null>(null);
  const [showStart, setShowStart] = useState(false);
  const [variablesText, setVariablesText] = useState('{\n  "approved": true\n}');
  const [startResult, setStartResult] = useState<string | null>(null);

  const canvasRef = useRef<HTMLDivElement>(null);
  const editorRef = useRef<CmmnCanvasEditor | null>(null);
  const fileRef = useRef<HTMLInputElement>(null);
  const identityRef = useRef(identity); identityRef.current = identity;
  const graphRef = useRef(graph); graphRef.current = graph;
  const initialRef = useRef<CmmnGraph>(graph);
  const versionRef = useRef<number | null>(null); versionRef.current = version;
  const modeRef = useRef(mode); modeRef.current = mode;
  const xmlRef = useRef(xmlText); xmlRef.current = xmlText;
  const lockRef = useRef<ModelingLock | null>(null); lockRef.current = lock;

  const snapshot = useMemo(() => canonical(graph), [graph]);
  const dirty = savedSnapshot !== snapshot
    || (mode === 'xml' && xmlText !== xmlBaseline);
  const localProblems = useMemo(() => cmmnLocalProblemItems(graph), [graph]);
  const whereUsed = useMemo(() => cmmnWhereUsed(graph), [graph]);
  const problemCount = localProblems.length + problems.length;
  useToastNotice(notice, error);
  useEffect(() => { onDirtyChange?.(dirty); }, [dirty, onDirtyChange]);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    modelingApi.getDefinition(identityRef.current, 'cmmn', key)
      .then(async (definition) => {
        const loaded = normalizeCmmnGraph(parseContent(definition.content))
          ?? (definition.xml ? await cmmnXmlToGraph(definition.xml) : null)
          ?? defaultCmmnGraph();
        if (cancelled) return;
        initialRef.current = loaded; setGraph(loaded);
        setSavedSnapshot(canonical(loaded));
        setVersion(definition.version); setHasXml(Boolean(definition.xml));
        setEpoch((v) => v + 1);
      })
      .catch((e: unknown) => {
        if (cancelled) return;
        if (isNotFound(e)) {
          const fallback = defaultCmmnGraph();
          initialRef.current = fallback; setGraph(fallback);
          setSavedSnapshot(null); setVersion(null);
          setNotice('Chưa có definition — Save/Deploy để tạo.');
          setEpoch((v) => v + 1);
        } else setError(describeError(e));
      })
      .finally(() => { if (!cancelled) setLoading(false); });
    modelingApi.acquireLock(identityRef.current, 'cmmn', key)
      .then((v) => { if (!cancelled) setLock(v); })
      .catch((e: unknown) => {
        if (!cancelled) setError(e instanceof FormApiError && e.status === 409
          ? `Model đang bị khóa: ${e.message}` : describeError(e));
      });
    return () => {
      cancelled = true;
      const held = lockRef.current;
      if (held?.locked && held.owner === (identityRef.current.user || 'anonymous')) {
        void modelingApi.releaseLock(identityRef.current, 'cmmn', key).catch(() => undefined);
      }
    };
  }, [key, identity.tenant]);

  useEffect(() => {
    if (!lock?.locked || lock.owner !== (identity.user || 'anonymous')) return undefined;
    const timer = window.setInterval(() => {
      modelingApi.acquireLock(identityRef.current, 'cmmn', key)
        .then(setLock).catch((e: unknown) => setError(describeError(e)));
    }, 60000);
    return () => window.clearInterval(timer);
  }, [lock?.locked, lock?.owner, identity.user, key]);

  useEffect(() => {
    if (!canvasRef.current || loading) return undefined;
    const editor = createCmmnEditor(canvasRef.current, initialRef.current, {
      onSelect: setSelection,
      onChange: () => {
        setGraph(editor.getGraph());
        setUndoRedo({ undo: editor.canUndo(), redo: editor.canRedo() });
      },
    });
    editorRef.current = editor;
    if (canvasRef.current.clientWidth > 0) editor.zoomFit();
    let hidden = canvasRef.current.clientWidth === 0;
    const observer = new ResizeObserver(() => {
      const nowHidden = !canvasRef.current || canvasRef.current.clientWidth === 0;
      if (hidden && !nowHidden) editor.zoomFit();
      hidden = nowHidden;
    });
    observer.observe(canvasRef.current);
    return () => { observer.disconnect(); editor.destroy(); editorRef.current = null; };
  }, [epoch, loading]);

  const run = async (action: () => Promise<void>) => {
    setBusy(true); setError(null);
    try { await action(); } catch (e) { setError(describeError(e)); }
    finally { setBusy(false); }
  };
  const applyXml = async (): Promise<CmmnGraph> => {
    if (modeRef.current !== 'xml') return graphRef.current;
    const parsed = await cmmnXmlToGraph(xmlRef.current);
    initialRef.current = parsed; graphRef.current = parsed;
    setGraph(parsed); setSelection(null); setXmlBaseline(xmlRef.current);
    setEpoch((v) => v + 1);
    return parsed;
  };
  const switchMode = (next: ModelingEditMode) => {
    if (next === mode) return;
    if (next === 'xml') void run(async () => {
      const xml = await cmmnGraphToXml(graphRef.current, key, model.name);
      setXmlText(xml); setXmlBaseline(xml); setMode('xml');
    });
    else void run(async () => {
      await applyXml(); setMode('canvas'); setNotice('Đã áp XML vào canvas.');
    });
  };
  const save = async (): Promise<number> => {
    const current = await applyXml();
    const xml = await cmmnGraphToXml(current, key, model.name);
    const saved = await modelingApi.saveDefinition(identityRef.current, {
      type: 'cmmn', key, name: model.name, content: current, xml,
      expectedVersion: versionRef.current ?? 0,
    });
    setSavedSnapshot(canonical(current)); setVersion(saved.version);
    setHasXml(true);
    return saved.version;
  };
  const saveRef = useRef(save); saveRef.current = save;
  const dirtyRef = useRef(dirty); dirtyRef.current = dirty;
  useEffect(() => registerSaveHandler(`${model.type}/${model.key}`, {
    label: model.name, isDirty: () => dirtyRef.current,
    save: async () => { await saveRef.current(); },
  }), [model.type, model.key, model.name]);

  const deploy = async () => {
    if (dirty || version == null || !hasXml) await save();
    const result = await modelingApi.deployCmmn(identity, key);
    setDeployedVersion(result.version);
    setNotice(`Đã deploy ${result.key} v${result.version}.`);
  };
  const selectedNode: CmmnNode | null = selection?.kind === 'node'
    ? graph.nodes.find((n) => n.id === selection.id) ?? null : null;
  const selectedEdge = selection?.kind === 'edge'
    ? graph.edges.find((e) => e.id === selection.id) ?? null : null;
  const patchNode = (patch: Partial<CmmnNodeProps>, label?: string) => {
    if (selectedNode) editorRef.current?.updateNode(
      selectedNode.id, label ?? selectedNode.label,
      { ...selectedNode.props, ...patch });
  };
  const field = (label: string, hint: string, value: string | undefined,
    onChange: (v: string) => void, placeholder = '') => (
    <div className="field" key={label}>
      <label>{label} <Hint text={hint} /></label>
      <input value={value ?? ''} placeholder={placeholder} aria-label={label}
        onChange={(e) => onChange(e.target.value)} />
    </div>
  );
  const flag = (label: string, hint: string, value: boolean | undefined,
    onChange: (v: boolean) => void) => (
    <div className="field" key={label}>
      <label>
        <input type="checkbox" checked={Boolean(value)} aria-label={label}
          onChange={(e) => onChange(e.target.checked)} /> {label} <Hint text={hint} />
      </label>
    </div>
  );

  return (
    <section className="card modeling-editor">
      <div className="modeling-toolbar">
        <CanvasXmlToggle mode={mode} onMode={switchMode} />
        <IconBtn label="Undo" disabled={!undoRedo.undo || mode === 'xml'}
          onClick={() => editorRef.current?.undo()}><UndoOutlined /></IconBtn>
        <IconBtn label="Redo" disabled={!undoRedo.redo}
          onClick={() => editorRef.current?.redo()}><RedoOutlined /></IconBtn>
        <IconBtn label="Zoom fit" onClick={() => editorRef.current?.zoomFit()}>
          <ExpandOutlined /></IconBtn>
        <IconBtn label="Zoom in" onClick={() => editorRef.current?.zoomBy(1.2)}>
          <ZoomInOutlined /></IconBtn>
        <IconBtn label="Zoom out" onClick={() => editorRef.current?.zoomBy(1 / 1.2)}>
          <ZoomOutOutlined /></IconBtn>
        <IconBtn label="Xóa phần tử" danger disabled={!selection}
          onClick={() => editorRef.current?.removeSelected()}><DeleteOutlined /></IconBtn>
        <IconBtn label="Lasso" onClick={() => editorRef.current?.startLasso()}>
          <SelectOutlined /></IconBtn>
        <IconBtn label="Căn trái" onClick={() => editorRef.current?.alignSelected('left')}>
          <AlignLeftOutlined /></IconBtn>
        <IconBtn label="Căn giữa" onClick={() => editorRef.current?.alignSelected('center')}>
          <AlignCenterOutlined /></IconBtn>
        <IconBtn label="Căn phải" onClick={() => editorRef.current?.alignSelected('right')}>
          <AlignRightOutlined /></IconBtn>
        <IconBtn label="Căn giữa ngang" onClick={() => editorRef.current?.alignSelected('middle')}>
          <VerticalAlignMiddleOutlined /></IconBtn>
        <IconBtn label="Phân bố đều" onClick={() => editorRef.current?.distributeSelected('x')}>
          <ColumnWidthOutlined /></IconBtn>
        <span className="modeling-toolbar-spacer" />
        <StatusDot dirty={dirty} deployedVersion={deployedVersion} />
        {version != null && <span className="badge">v{version}</span>}
        <IconBtn label={lock?.locked ? `Lock: ${lock.owner}` : 'Giữ lock'}
          active={Boolean(lock?.locked && lock.owner === (identity.user || 'anonymous'))}
          disabled={busy || loading}
          onClick={() => void run(async () => {
            const me = identity.user || 'anonymous';
            setLock(lock?.locked && lock.owner === me
              ? await modelingApi.releaseLock(identity, 'cmmn', key)
              : await modelingApi.acquireLock(identity, 'cmmn', key));
          })}>
          {lock?.locked ? <LockOutlined /> : <UnlockOutlined />}
        </IconBtn>
        <IconBtn label="Lưu" disabled={busy || loading}
          onClick={() => void run(async () => setNotice(`Đã lưu ${key} v${await save()}.`))}>
          <SaveOutlined /></IconBtn>
        <button type="button" className="btn secondary builder-mini"
          disabled={busy || loading} aria-label="Validate"
          onClick={() => void run(async () => {
            const current = await applyXml();
            const xml = await cmmnGraphToXml(current, key, model.name);
            const result = await modelingApi.validate(identity, 'cmmn', key,
              { content: current, xml });
            setProblems(result.problems ?? []); setShowProblems(true);
            if (result.valid) toastSuccess('Validate OK.');
            else toastWarning(`Validate có ${result.problems?.length ?? 0} problem.`);
          })}>
          <CheckCircleOutlined aria-hidden /> Validate
          {problemCount > 0 && <span className="problem-badge">{problemCount}</span>}
        </button>
        <button type="button" className="btn builder-mini"
          disabled={busy || loading} aria-label="Deploy"
          onClick={() => void run(deploy)}>
          <RocketOutlined aria-hidden /> Deploy</button>
        <IconBtn label="Start case thử" active={showStart}
          onClick={() => setShowStart((v) => !v)}><PlayCircleOutlined /></IconBtn>
        <IconBtn label="Export CMMN XML" disabled={busy}
          onClick={() => void run(async () => downloadText(`${key}.cmmn`,
            modeRef.current === 'xml' ? xmlRef.current
              : await cmmnGraphToXml(graph, key, model.name)))}>
          <DownloadOutlined /></IconBtn>
        <IconBtn label="Import CMMN XML" onClick={() => fileRef.current?.click()}>
          <UploadOutlined /></IconBtn>
        <input ref={fileRef} type="file" accept=".cmmn,.xml" hidden
          aria-label="Import CMMN XML"
          onChange={(e) => {
            const file = e.target.files?.[0];
            if (file) void run(async () => {
              const imported = await cmmnXmlToGraph(await readFileText(file));
              initialRef.current = imported; setGraph(imported);
              setSelection(null); setEpoch((v) => v + 1);
              setNotice(`Đã import ${file.name} — Save/Deploy.`);
            });
            e.target.value = '';
          }} />
      </div>

      {showProblems && problemCount > 0 && (
        <ul className="modeling-problems" aria-label="Problems">
          <li className="modeling-problems-head">
            <span>Problems ({problemCount})</span>
            <IconBtn label="Đóng problems" onClick={() => setShowProblems(false)}>
              <CloseOutlined /></IconBtn>
          </li>
          {localProblems.map((item, i) => (
            <li key={i} className="warning">
              <button type="button" className="bpmn-problem-link"
                disabled={!item.nodeId}
                onClick={() => item.nodeId && editorRef.current?.selectElement(item.nodeId)}>
                ⚠ {item.message}
              </button>
            </li>
          ))}
          {problems.map((p, i) => (
            <li key={i} className={p.severity?.toLowerCase() === 'error' ? 'error' : 'warning'}>
              <span className="badge">{p.severity}</span> <code>{p.id}</code> {p.message}
            </li>
          ))}
        </ul>
      )}
      {whereUsed.length > 0 && (
        <div className="bpmn-where-used" aria-label="Where used">
          {whereUsed.map((item) => (
            <button key={`${item.kind}-${item.key}`} type="button"
              title={`${item.kind}: ${item.key}`}
              onClick={() => editorRef.current?.selectElement(item.nodeIds[0])}>
              {item.kind} · {item.key}
            </button>
          ))}
        </div>
      )}
      {mode === 'xml' && (
        <XmlCodeEditor value={xmlText} onChange={setXmlText} ariaLabel="CMMN XML" />
      )}
      <div className="bpmn-layout" style={mode === 'xml' ? { display: 'none' } : undefined}>
        <div className="bpmn-palette" aria-label="Palette CMMN">
          {CMMN_PALETTE_GROUPS.map((group) => (
            <div key={group} className="bpmn-palette-group">
              <div className="bpmn-palette-title">{group}</div>
              {(Object.keys(CMMN_NODE_TYPES) as CmmnNodeType[])
                .filter((type) => CMMN_NODE_TYPES[type].group === group)
                .map((type) => (
                  <button key={type} type="button" draggable
                    className="bpmn-palette-item"
                    title={`${CMMN_NODE_TYPES[type].label} — kéo hoặc click`}
                    aria-label={`Thêm ${CMMN_NODE_TYPES[type].label}`}
                    onDragStart={(e) => {
                      e.dataTransfer.setData('application/x-cmmn-node', type);
                      e.dataTransfer.effectAllowed = 'copy';
                    }}
                    onClick={() => editorRef.current?.addShape(type)}>
                    <span aria-hidden className="bpmn-palette-glyph">{GLYPH[type]}</span>
                    <span>{CMMN_NODE_TYPES[type].label}</span>
                  </button>
                ))}
            </div>
          ))}
          <Hint text="Nối sentry: chọn node, kéo icon nối. Kéo node vào stage để đổi cha." />
        </div>
        <div className="bpmn-canvas-wrap"
          onDragOver={(e) => e.preventDefault()}
          onDrop={(e) => {
            e.preventDefault();
            const type = e.dataTransfer.getData('application/x-cmmn-node') as CmmnNodeType;
            if (type in CMMN_NODE_TYPES && editorRef.current) {
              editorRef.current.addShape(type,
                editorRef.current.toCanvasPoint(e.clientX, e.clientY));
            }
          }}
          onKeyDown={(e) => {
            if ((e.key === 'Delete' || e.key === 'Backspace')
              && !(e.target instanceof HTMLInputElement)
              && !(e.target instanceof HTMLTextAreaElement)) {
              editorRef.current?.removeSelected();
            }
          }}>
          {loading ? <p className="muted">Đang tải…</p>
            : <div ref={canvasRef} className="bpmn-canvas" tabIndex={0}
              aria-label="Canvas CMMN" />}
        </div>
        <aside className="bpmn-properties" aria-label="Properties CMMN">
          {selectedNode ? (
            <>
              <div className="bpmn-properties-title">
                <span>{CMMN_NODE_TYPES[selectedNode.type].label}</span>
                <code>{selectedNode.id}</code>
              </div>
              {field('Label', 'Tên hiển thị.', selectedNode.label,
                (v) => patchNode({}, v))}
              {selectedNode.type === 'humanTask' && <>
                {field('Assignee', 'Người xử lý, vd olivia hoặc ${initiator}.',
                  selectedNode.props.assignee, (v) => patchNode({ assignee: v }))}
                {field('Candidates', 'User/group cách nhau dấu phẩy.',
                  selectedNode.props.candidates, (v) => patchNode({ candidates: v }))}
                {field('Form', 'Form key gắn task.', selectedNode.props.formKey,
                  (v) => patchNode({ formKey: v }), 'loanApplication')}
                {field('SLA', 'SLA key gắn task.', selectedNode.props.slaKey,
                  (v) => patchNode({ slaKey: v }), 'loanApplicationSLA')}
              </>}
              {selectedNode.type === 'processTask' && field('Process',
                'BPMN process key.', selectedNode.props.processKey,
                (v) => patchNode({ processKey: v }), 'loanApproval')}
              {selectedNode.type === 'caseTask' && field('Case',
                'CMMN case key.', selectedNode.props.caseKey,
                (v) => patchNode({ caseKey: v }))}
              {selectedNode.type === 'decisionTask' && field('Decision',
                'DMN decision key.', selectedNode.props.decisionKey,
                (v) => patchNode({ decisionKey: v }), 'loanDecision')}
              {['processTask', 'caseTask', 'decisionTask'].includes(selectedNode.type) && <>
                {field('Mapping in', 'source=target; a=b.',
                  selectedNode.props.mappingIn, (v) => patchNode({ mappingIn: v }))}
                {field('Mapping out', 'source=target; a=b.',
                  selectedNode.props.mappingOut, (v) => patchNode({ mappingOut: v }))}
              </>}
              {field('Service', 'Service Registry key.', selectedNode.props.serviceKey,
                (v) => patchNode({ serviceKey: v }))}
              {field('Event', 'Event Registry key.', selectedNode.props.eventKey,
                (v) => patchNode({ eventKey: v }))}
              {field('Data', 'Data Object key.', selectedNode.props.dataObjectKey,
                (v) => patchNode({ dataObjectKey: v }))}
              {selectedNode.type === 'timerEvent' && field('Timer',
                'ISO-8601 duration, vd PT4H.', selectedNode.props.timerDuration,
                (v) => patchNode({ timerDuration: v }), 'PT4H')}
              {(selectedNode.type === 'stage' || selectedNode.type === 'planFragment') && <>
                {field('Completion', 'Điều kiện hoàn thành, vd ${approved}.',
                  selectedNode.props.completionCondition,
                  (v) => patchNode({ completionCondition: v }))}
                {flag('Auto complete', 'Stage tự hoàn thành khi hết item bắt buộc.',
                  selectedNode.props.autoComplete, (v) => patchNode({ autoComplete: v }))}
              </>}
              {flag('Repeatable', 'Lặp lại được.', selectedNode.props.repeatable,
                (v) => patchNode({ repeatable: v }))}
              {flag('Required', 'Bắt buộc hoàn thành.', selectedNode.props.required,
                (v) => patchNode({ required: v }))}
              {flag('Manual activation', 'Kích hoạt thủ công.',
                selectedNode.props.manualActivation,
                (v) => patchNode({ manualActivation: v }))}
              {flag('Discretionary', 'Item tùy chọn trong planning table.',
                selectedNode.props.discretionary,
                (v) => patchNode({ discretionary: v }))}
              {field('Documentation', 'Mô tả element.', selectedNode.props.documentation,
                (v) => patchNode({ documentation: v }))}
            </>
          ) : selectedEdge ? (
            <>
              <div className="bpmn-properties-title">
                <span>{selectedEdge.kind === 'entry' ? 'Entry sentry' : 'Exit sentry'}</span>
                <code>{selectedEdge.id}</code>
              </div>
              <div className="field">
                <label>Kind <Hint text="Entry kích hoạt target; exit kết thúc target." /></label>
                <select value={selectedEdge.kind} aria-label="Sentry kind"
                  onChange={(e) => editorRef.current?.updateEdge(selectedEdge.id,
                    { kind: e.target.value as 'entry' | 'exit' })}>
                  <option value="entry">Entry</option>
                  <option value="exit">Exit</option>
                </select>
              </div>
              <div className="field">
                <label>On <Hint text="Sự kiện của source kích hoạt sentry." /></label>
                <select value={selectedEdge.standardEvent ?? 'complete'}
                  aria-label="Standard event"
                  onChange={(e) => editorRef.current?.updateEdge(selectedEdge.id,
                    { standardEvent: e.target.value })}>
                  {CMMN_STANDARD_EVENTS.map((event) => (
                    <option key={event} value={event}>{event}</option>
                  ))}
                </select>
              </div>
              {field('Condition', 'ifPart, vd ${approved}.', selectedEdge.condition,
                (v) => editorRef.current?.updateEdge(selectedEdge.id, { condition: v }),
                '${approved}')}
              {field('Label', 'Nhãn sentry.', selectedEdge.label,
                (v) => editorRef.current?.updateEdge(selectedEdge.id, { label: v }))}
              <p className="muted">
                {selectedEdge.source} → {selectedEdge.target}
              </p>
            </>
          ) : (
            <p className="muted">
              <LayoutOutlined aria-hidden /> Chọn element/sentry
            </p>
          )}
        </aside>
      </div>
      {showStart && (
        <div className="modeling-run-panel">
          <div className="field">
            <label>Variables <Hint text="JSON biến case khi start." /></label>
            <textarea value={variablesText} aria-label="Variables JSON" rows={4}
              onChange={(e) => setVariablesText(e.target.value)} />
          </div>
          <button type="button" className="btn" disabled={busy || loading}
            onClick={() => void run(async () => {
              const variables = parseVariables(variablesText);
              if (dirty || deployedVersion == null) await deploy();
              const result = await modelingApi.startCmmn(identity, key, variables);
              setStartResult(JSON.stringify(result, null, 2));
              setNotice(`Đã start ${result.caseDefinitionKey}: ${result.caseInstanceId}`);
            })}>
            <PlayCircleOutlined aria-hidden /> Start case
          </button>
          {startResult && <pre>{startResult}</pre>}
        </div>
      )}
    </section>
  );
}
