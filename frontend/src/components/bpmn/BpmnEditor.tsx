import { useEffect, useMemo, useRef, useState } from 'react';
import {
  AlignCenterOutlined, AlignLeftOutlined, AlignRightOutlined,
  CheckCircleOutlined, ColumnWidthOutlined, DeleteOutlined, DownloadOutlined,
  ExpandOutlined, LayoutOutlined, PauseCircleOutlined, PlayCircleOutlined,
  RedoOutlined, RocketOutlined, SaveOutlined, SearchOutlined,
  SelectOutlined, StepForwardOutlined, UndoOutlined, UploadOutlined,
  VerticalAlignMiddleOutlined, ZoomInOutlined, ZoomOutOutlined,
} from '@ant-design/icons';
import 'diagram-js/assets/diagram-js.css';
import { Identity } from '../../api/types';
import { DesignModel } from '../../api/design';
import {
  isNotFound, modelingApi, ModelingProblem, parseContent,
} from '../../api/modeling';
import { Hint, IconBtn, StatusDot } from '../ui';
import {
  describeError, downloadText, parseVariables, readFileText,
} from '../modelingShared';
import {
  BPMN_NODE_TYPES, BPMN_PALETTE_GROUPS, BpmnGraph, BpmnNode, BpmnNodeProps,
  BpmnNodeType, defaultBpmnGraph, isBoundary, normalizeBpmnGraph,
} from './model';
import {
  bpmnGraphDiff, bpmnGraphToXml, bpmnLocalProblemItems, bpmnWhereUsed,
  bpmnXmlToGraph,
} from './xml';
import { BpmnCanvasEditor, BpmnSelection, createBpmnEditor } from './diagram';
import { BpmnSimulation, SimState } from './simulation';

const PALETTE_GLYPH: Record<BpmnNodeType, string> = {
  startEvent: '○',
  messageStart: '✉',
  intermediateMessage: '✉',
  boundaryTimer: '◷',
  boundaryError: '⚡',
  boundaryMessage: '✉',
  endEvent: '◉',
  userTask: '▭',
  serviceTask: '⚙',
  scriptTask: '≡',
  dmnTask: '▦',
  callActivity: '⧉',
  exclusiveGateway: '◇',
  parallelGateway: '✚',
  subProcess: '▣',
  pool: '▤',
  lane: '☰',
  timerStart: '◷',
  intermediateTimer: '◷',
  boundaryCompensation: '↩',
  errorEnd: '⚡',
  terminateEnd: '●',
  compensateEnd: '↩',
  sendTask: '✉',
  receiveTask: '✉',
  manualTask: '✋',
  inclusiveGateway: '◎',
  eventGateway: '⊕',
  dataObject: '▱',
  textAnnotation: '❝',
};

/**
 * BPMN editor (model type bpmn) trên diagram-js (MIT, không watermark):
 * palette nhóm Events/Tasks/Gateways (kéo-thả hoặc click), nối sequence
 * flow bằng context pad, properties panel phải, undo/redo, zoom fit,
 * validate/deploy/start qua /api/modeling, export/import BPMN XML.
 * Chưa có definition (404) thì bắt đầu từ quy trình vay mặc định.
 */
export function BpmnEditor({ identity, model, onDirtyChange }: {
  identity: Identity;
  model: DesignModel;
  onDirtyChange?: (dirty: boolean) => void;
}) {
  const key = model.refKey;
  const [graph, setGraph] = useState<BpmnGraph>(() => defaultBpmnGraph());
  const [savedSnapshot, setSavedSnapshot] = useState<string | null>(null);
  const [version, setVersion] = useState<number | null>(null);
  const [deployedVersion, setDeployedVersion] = useState<number | null>(null);
  const [definitionHasXml, setDefinitionHasXml] = useState(false);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [problems, setProblems] = useState<ModelingProblem[]>([]);
  const [selection, setSelection] = useState<BpmnSelection | null>(null);
  const [canvasEpoch, setCanvasEpoch] = useState(0);
  const [canUndoRedo, setCanUndoRedo] = useState({ undo: false, redo: false });
  const [showStart, setShowStart] = useState(false);
  const [variablesText, setVariablesText] = useState('{\n  "approved": true\n}');
  const [startResult, setStartResult] = useState<string | null>(null);
  const [showSim, setShowSim] = useState(false);
  const [simState, setSimState] = useState<SimState | null>(null);
  const [simPlaying, setSimPlaying] = useState(false);
  const simRef = useRef<BpmnSimulation | null>(null);

  const canvasRef = useRef<HTMLDivElement>(null);
  const editorRef = useRef<BpmnCanvasEditor | null>(null);
  const fileRef = useRef<HTMLInputElement>(null);
  const identityRef = useRef(identity);
  identityRef.current = identity;
  const initialGraphRef = useRef<BpmnGraph>(graph);

  const snapshot = useMemo(() => JSON.stringify(graph), [graph]);
  const dirty = savedSnapshot !== snapshot;
  const localProblemItems = useMemo(() => bpmnLocalProblemItems(graph), [graph]);
  const whereUsed = useMemo(() => bpmnWhereUsed(graph), [graph]);
  const [search, setSearch] = useState('');
  const [showMinimap, setShowMinimap] = useState(true);
  const [showDiff, setShowDiff] = useState(false);
  const savedGraph = useMemo<BpmnGraph | null>(() => {
    try { return savedSnapshot ? JSON.parse(savedSnapshot) as BpmnGraph : null; }
    catch { return null; }
  }, [savedSnapshot]);
  const diff = useMemo(
    () => (savedGraph ? bpmnGraphDiff(savedGraph, graph) : []),
    [savedGraph, graph],
  );
  const searchResults = useMemo(() => {
    const query = search.trim().toLowerCase();
    if (!query) return [];
    return graph.nodes.filter((n) => n.label.toLowerCase().includes(query)
      || n.id.toLowerCase().includes(query) || n.type.includes(query)
      || Object.values(n.props).some((v) => typeof v === 'string'
        && v.toLowerCase().includes(query))).slice(0, 8);
  }, [graph, search]);

  useEffect(() => {
    onDirtyChange?.(dirty);
  }, [dirty, onDirtyChange]);

  // Load definition theo refKey; 404 -> graph mặc định chưa lưu.
  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    modelingApi.getDefinition(identityRef.current, 'bpmn', key)
      .then(async (definition) => {
        const loaded = normalizeBpmnGraph(parseContent(definition.content))
          ?? (definition.xml ? await bpmnXmlToGraph(definition.xml) : null)
          ?? defaultBpmnGraph();
        if (cancelled) return;
        initialGraphRef.current = loaded;
        setGraph(loaded);
        setSavedSnapshot(JSON.stringify(loaded));
        setVersion(definition.version);
        setDeployedVersion(null);
        setDefinitionHasXml(Boolean(definition.xml));
        setCanvasEpoch((epoch) => epoch + 1);
      })
      .catch((e: unknown) => {
        if (cancelled) return;
        if (isNotFound(e)) {
          const fallback = defaultBpmnGraph();
          initialGraphRef.current = fallback;
          setGraph(fallback);
          setSavedSnapshot(null);
          setVersion(null);
          setNotice('Chưa có definition — Save/Deploy để tạo.');
          setCanvasEpoch((epoch) => epoch + 1);
        } else {
          setError(describeError(e));
        }
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => { cancelled = true; };
  }, [key, identity.tenant]);

  // Canvas diagram-js: dựng lại khi graph nạp/import xong (canvasEpoch),
  // sửa trên canvas đồng bộ ngược về state qua onChange.
  useEffect(() => {
    if (!canvasRef.current || loading) return undefined;
    const editor = createBpmnEditor(canvasRef.current, initialGraphRef.current, {
      onSelect: setSelection,
      onChange: () => {
        setGraph(editor.getGraph());
        setCanUndoRedo({ undo: editor.canUndo(), redo: editor.canRedo() });
        setNotice(null);
      },
    });
    editorRef.current = editor;
    editor.zoomFit();
    let wasHidden = canvasRef.current.clientWidth === 0;
    const observer = new ResizeObserver(() => {
      const hidden = !canvasRef.current || canvasRef.current.clientWidth === 0;
      if (wasHidden && !hidden) editor.zoomFit();
      wasHidden = hidden;
    });
    observer.observe(canvasRef.current);
    return () => {
      observer.disconnect();
      editor.destroy();
      editorRef.current = null;
    };
  }, [canvasEpoch, loading]);

  const save = async (): Promise<number> => {
    const xml = await bpmnGraphToXml(graph, key, model.name);
    const saved = await modelingApi.saveDefinition(identity, {
      type: 'bpmn', key, name: model.name, content: graph, xml,
    });
    setSavedSnapshot(snapshot);
    setDefinitionHasXml(true);
    setVersion(saved.version);
    return saved.version;
  };

  const run = async (action: () => Promise<void>) => {
    setBusy(true);
    setError(null);
    try {
      await action();
    } catch (e) {
      setError(describeError(e));
    } finally {
      setBusy(false);
    }
  };

  const deploy = async (): Promise<void> => {
    if (dirty || version == null || !definitionHasXml) await save();
    const result = await modelingApi.deployBpmn(identity, key);
    setDeployedVersion(result.version);
    setNotice(`Đã deploy ${result.key} v${result.version} (${result.deploymentId}).`);
  };

  const onValidate = () => run(async () => {
    const xml = await bpmnGraphToXml(graph, key, model.name);
    const result = await modelingApi.validate(identity, 'bpmn', key, {
      content: graph, xml,
    });
    setProblems(result.problems ?? []);
    setNotice(result.valid
      ? 'Validate OK.'
      : `Validate có ${result.problems?.length ?? 0} problem.`);
  });

  const onStart = () => run(async () => {
    const variables = parseVariables(variablesText);
    if (dirty || deployedVersion == null) await deploy();
    const result = await modelingApi.startBpmn(identity, key, variables);
    setStartResult(JSON.stringify(result, null, 2));
    setNotice(`Đã start ${result.processDefinitionKey}: ${result.processInstanceId}`);
  });

  const onExport = () => run(async () => {
    downloadText(`${key}.bpmn20.xml`, await bpmnGraphToXml(graph, key, model.name));
  });

  const onImport = async (file: File) => {
    try {
      const imported = await bpmnXmlToGraph(await readFileText(file));
      initialGraphRef.current = imported;
      setGraph(imported);
      setSelection(null);
      setCanvasEpoch((epoch) => epoch + 1);
      setNotice(`Đã import ${file.name} — Save/Deploy.`);
    } catch (e) {
      setError(`Import lỗi: ${describeError(e)}`);
    }
  };

  const applySim = (state: SimState) => {
    setSimState({ ...state, log: [...state.log] });
    editorRef.current?.setSimulationMarkers(
      state.tokens, state.visitedNodes, state.visitedEdges,
    );
  };
  const resetSim = () => {
    let variables: Record<string, unknown> = {};
    try { variables = parseVariables(variablesText); } catch { variables = {}; }
    simRef.current = new BpmnSimulation(graph, variables);
    setSimPlaying(false);
    applySim(simRef.current.state);
  };
  useEffect(() => {
    if (!simPlaying || !simRef.current) return undefined;
    const timer = window.setInterval(() => {
      const sim = simRef.current;
      if (!sim) return;
      const state = sim.step();
      applySim(state);
      if (state.done || state.awaitingChoice) setSimPlaying(false);
    }, 900);
    return () => window.clearInterval(timer);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [simPlaying]);

  const selectedNode: BpmnNode | null = selection?.kind === 'node'
    ? graph.nodes.find((n) => n.id === selection.id) ?? null : null;
  const selectedEdge = selection?.kind === 'edge'
    ? graph.edges.find((e) => e.id === selection.id) ?? null : null;

  const patchNode = (patch: Partial<BpmnNodeProps>, label?: string) => {
    if (!selectedNode || !editorRef.current) return;
    editorRef.current.updateNode(
      selectedNode.id,
      label ?? selectedNode.label,
      { ...selectedNode.props, ...patch },
    );
  };

  const propField = (
    label: string, hint: string, value: string | undefined,
    onChange: (value: string) => void, placeholder = '',
  ) => (
    <div className="field" key={label}>
      <label>{label} <Hint text={hint} /></label>
      <input value={value ?? ''} placeholder={placeholder}
        aria-label={label}
        onChange={(e) => onChange(e.target.value)} />
    </div>
  );

  return (
    <section className="card modeling-editor">
      <div className="modeling-toolbar">
        <IconBtn label="Undo" disabled={!canUndoRedo.undo}
          onClick={() => editorRef.current?.undo()}><UndoOutlined /></IconBtn>
        <IconBtn label="Redo" disabled={!canUndoRedo.redo}
          onClick={() => editorRef.current?.redo()}><RedoOutlined /></IconBtn>
        <IconBtn label="Zoom fit"
          onClick={() => editorRef.current?.zoomFit()}><ExpandOutlined /></IconBtn>
        <IconBtn label="Zoom in"
          onClick={() => editorRef.current?.zoomBy(1.2)}><ZoomInOutlined /></IconBtn>
        <IconBtn label="Zoom out"
          onClick={() => editorRef.current?.zoomBy(1 / 1.2)}><ZoomOutOutlined /></IconBtn>
        <IconBtn label="Xóa phần tử đang chọn" danger disabled={!selection}
          onClick={() => editorRef.current?.removeSelected()}><DeleteOutlined /></IconBtn>
        <IconBtn label="Lasso chọn nhiều" onClick={() => editorRef.current?.startLasso()}>
          <SelectOutlined /></IconBtn>
        <IconBtn label="Căn trái (chọn ≥2)" onClick={() => editorRef.current?.alignSelected('left')}>
          <AlignLeftOutlined /></IconBtn>
        <IconBtn label="Căn giữa dọc" onClick={() => editorRef.current?.alignSelected('center')}>
          <AlignCenterOutlined /></IconBtn>
        <IconBtn label="Căn phải" onClick={() => editorRef.current?.alignSelected('right')}>
          <AlignRightOutlined /></IconBtn>
        <IconBtn label="Căn giữa ngang" onClick={() => editorRef.current?.alignSelected('middle')}>
          <VerticalAlignMiddleOutlined /></IconBtn>
        <IconBtn label="Phân bố đều ngang (chọn ≥3)" onClick={() => editorRef.current?.distributeSelected('x')}>
          <ColumnWidthOutlined /></IconBtn>
        <IconBtn label="Auto-layout" onClick={() => editorRef.current?.autoLayout()}>
          <LayoutOutlined /></IconBtn>
        <span className="bpmn-search">
          <SearchOutlined aria-hidden />
          <input value={search} aria-label="Tìm element" placeholder="Tìm…"
            onChange={(e) => setSearch(e.target.value)} />
          {searchResults.length > 0 && (
            <span className="bpmn-search-results">
              {searchResults.map((node) => (
                <button key={node.id} type="button"
                  onClick={() => {
                    editorRef.current?.selectElement(node.id);
                    setSearch('');
                  }}>
                  {PALETTE_GLYPH[node.type]} {node.label} <code>{node.id}</code>
                </button>
              ))}
            </span>
          )}
        </span>
        <IconBtn label="Minimap" active={showMinimap}
          onClick={() => setShowMinimap((v) => !v)}><ExpandOutlined /></IconBtn>
        <IconBtn label={`Diff bản đã lưu (${diff.length})`} active={showDiff}
          onClick={() => setShowDiff((v) => !v)}><ColumnWidthOutlined /></IconBtn>
        <span className="modeling-toolbar-spacer" />
        <StatusDot dirty={dirty} deployedVersion={deployedVersion} />
        {version != null && <span className="badge">v{version}</span>}
        <IconBtn label="Lưu definition" disabled={busy || loading}
          onClick={() => void run(async () => {
            setNotice(`Đã lưu ${key} v${await save()}.`);
          })}><SaveOutlined /></IconBtn>
        <button type="button" className="btn secondary builder-mini"
          disabled={busy || loading} aria-label="Validate"
          onClick={() => void onValidate()}>
          <CheckCircleOutlined aria-hidden /> Validate</button>
        <button type="button" className="btn builder-mini"
          disabled={busy || loading} aria-label="Deploy"
          onClick={() => void run(deploy)}>
          <RocketOutlined aria-hidden /> Deploy</button>
        <IconBtn label="Start process thử" active={showStart}
          onClick={() => setShowStart((v) => !v)}><PlayCircleOutlined /></IconBtn>
        <IconBtn label="Token simulation" active={showSim}
          onClick={() => {
            setShowSim((v) => !v);
            if (!showSim && !simRef.current) resetSim();
          }}><StepForwardOutlined /></IconBtn>
        <IconBtn label="Export BPMN XML" disabled={busy}
          onClick={() => void onExport()}><DownloadOutlined /></IconBtn>
        <IconBtn label="Import BPMN XML"
          onClick={() => fileRef.current?.click()}><UploadOutlined /></IconBtn>
        <input ref={fileRef} type="file" accept=".bpmn,.xml" hidden
          aria-label="Import BPMN XML"
          onChange={(e) => {
            const file = e.target.files?.[0];
            if (file) void onImport(file);
            e.target.value = '';
          }} />
      </div>

      {error && <div className="alert error">{error}</div>}
      {notice && <div className="alert success">{notice}</div>}
      {(localProblemItems.length > 0 || problems.length > 0) && (
        <ul className="modeling-problems" aria-label="Problems">
          {localProblemItems.map((item, index) => (
            <li key={`${item.message}-${index}`} className="warning">
              <button type="button" className="bpmn-problem-link"
                disabled={!item.nodeId}
                onClick={() => item.nodeId
                  && editorRef.current?.selectElement(item.nodeId)}>
                ⚠ {item.message}
              </button>
            </li>
          ))}
          {problems.map((problem, index) => (
            <li key={`${problem.id}-${index}`}
              className={problem.severity?.toLowerCase() === 'error' ? 'error' : 'warning'}>
              <span className="badge">{problem.severity || 'problem'}</span>{' '}
              {problem.id && <code>{problem.id}</code>} {problem.message}
            </li>
          ))}
        </ul>
      )}
      {showDiff && (
        <div className="bpmn-diff" aria-label="Revision diff">
          {diff.length === 0
            ? <span className="muted">Không khác bản đã lưu</span>
            : diff.map((item, index) => (
              <button key={`${item.label}-${index}`} type="button"
                className={`bpmn-diff-item ${item.kind}`}
                disabled={!item.nodeId}
                onClick={() => item.nodeId
                  && editorRef.current?.selectElement(item.nodeId)}>
                {item.label}
              </button>
            ))}
        </div>
      )}

      <div className="bpmn-layout">
        <div className="bpmn-palette" aria-label="Palette BPMN">
          {BPMN_PALETTE_GROUPS.map((group) => (
            <div key={group} className="bpmn-palette-group">
              <div className="bpmn-palette-title">{group}</div>
              {(Object.keys(BPMN_NODE_TYPES) as BpmnNodeType[])
                .filter((type) => BPMN_NODE_TYPES[type].group === group)
                .map((type) => (
                  <button key={type} type="button" draggable
                    className="bpmn-palette-item"
                    title={`${BPMN_NODE_TYPES[type].label} — kéo vào canvas hoặc click`}
                    aria-label={`Thêm ${BPMN_NODE_TYPES[type].label}`}
                    onDragStart={(e) => {
                      e.dataTransfer.setData('application/x-bpmn-node', type);
                      e.dataTransfer.effectAllowed = 'copy';
                    }}
                    onClick={() => editorRef.current?.addShape(type)}>
                    <span aria-hidden className="bpmn-palette-glyph">
                      {PALETTE_GLYPH[type]}
                    </span>
                    <span>{BPMN_NODE_TYPES[type].label}</span>
                  </button>
                ))}
            </div>
          ))}
          <Hint text="Nối flow: chọn node rồi kéo icon nối trên context pad. Boundary kéo thả lên task để gắn." />
        </div>

        <div className="bpmn-canvas-wrap"
          onDragOver={(e) => e.preventDefault()}
          onDrop={(e) => {
            e.preventDefault();
            const type = e.dataTransfer.getData(
              'application/x-bpmn-node',
            ) as BpmnNodeType;
            if (type in BPMN_NODE_TYPES && editorRef.current) {
              editorRef.current.addShape(
                type, editorRef.current.toCanvasPoint(e.clientX, e.clientY),
              );
            }
          }}
          onKeyDown={(e) => {
            if ((e.key === 'Delete' || e.key === 'Backspace')
              && !(e.target instanceof HTMLInputElement)
              && !(e.target instanceof HTMLTextAreaElement)) {
              editorRef.current?.removeSelected();
            }
          }}>
          {loading
            ? <p className="muted">Đang tải…</p>
            : <div ref={canvasRef} className="bpmn-canvas" tabIndex={0}
              aria-label="Canvas BPMN" />}
          {showMinimap && graph.nodes.length > 0 && (() => {
            const maxX = Math.max(...graph.nodes.map((n) => n.x + (n.w || 140)), 800);
            const maxY = Math.max(...graph.nodes.map((n) => n.y + (n.h || 90)), 500);
            return (
              <svg className="bpmn-minimap" aria-label="Minimap"
                viewBox={`0 0 ${maxX} ${maxY}`}>
                {graph.edges.map((edge) => {
                  const a = graph.nodes.find((n) => n.id === edge.source);
                  const b = graph.nodes.find((n) => n.id === edge.target);
                  if (!a || !b) return null;
                  return <line key={edge.id} x1={a.x + 40} y1={a.y + 30}
                    x2={b.x + 40} y2={b.y + 30} stroke="#b7c3cc" strokeWidth="4" />;
                })}
                {graph.nodes.map((node) => (
                  <rect key={node.id} x={node.x} y={node.y}
                    width={node.w || 90} height={node.h || 54} rx="8"
                    fill={selection?.id === node.id ? '#0e7490' : '#dbe7ec'}
                    stroke="#7a8791" strokeWidth="3"
                    onClick={() => editorRef.current?.selectElement(node.id)}>
                    <title>{node.label}</title>
                  </rect>
                ))}
              </svg>
            );
          })()}
        </div>

        <aside className="bpmn-properties" aria-label="Properties">
          {!selectedNode && !selectedEdge && (
            <>
              <div className="bpmn-properties-title">Process</div>
              <div className="field">
                <label>Data contract <Hint text="Mỗi dòng name:type, dấu * cuối = bắt buộc. Vd salary:number*" /></label>
                <textarea rows={4} aria-label="Data contract"
                  value={(graph.variables || []).map((v) =>
                    `${v.name}${v.type ? `:${v.type}` : ''}${v.required ? '*' : ''}`).join('\n')}
                  onChange={(e) => {
                    const variables = e.target.value.split('\n')
                      .map((line) => line.trim()).filter(Boolean).map((line) => {
                        const required = line.endsWith('*');
                        const [name, type] = line.replace(/\*$/, '').split(':');
                        return { name: name.trim(), type: type?.trim() || undefined, required: required || undefined };
                      }).filter((v) => v.name);
                    setGraph({ ...graph, variables: variables.length ? variables : undefined });
                  }} />
              </div>
              <div className="bpmn-properties-title">Where-used</div>
              {whereUsed.length === 0 && <p className="muted">—</p>}
              <div className="bpmn-where-used">
                {whereUsed.map((entry) => (
                  <button key={`${entry.kind}:${entry.key}`} type="button"
                    title={`${entry.kind}: ${entry.key} (${entry.nodeIds.length})`}
                    onClick={() => editorRef.current?.selectElement(entry.nodeIds[0])}>
                    {entry.kind}:{entry.key} ·{entry.nodeIds.length}
                  </button>
                ))}
              </div>
              <p className="muted">Chọn node/flow</p>
            </>
          )}
          {selectedNode && (
            <>
              <div className="bpmn-properties-title">
                {BPMN_NODE_TYPES[selectedNode.type].label}
                <code>{selectedNode.id}</code>
              </div>
              {propField('Label', 'Tên hiển thị trên canvas và trong XML.',
                selectedNode.label,
                (label) => patchNode({}, label))}
              {(selectedNode.type === 'userTask') && (
                <>
                  {propField('Assignee', 'Người được giao task (flowable:assignee).',
                    selectedNode.props.assignee,
                    (assignee) => patchNode({ assignee }), 'vd: olivia')}
                  {propField('Form key', 'Form mở khi làm task (sr:reference formKey).',
                    selectedNode.props.formKey,
                    (formKey) => patchNode({ formKey }), 'vd: loanApplication')}
                  {propField('SLA key', 'SLA áp cho task (sr:reference slaKey).',
                    selectedNode.props.slaKey,
                    (slaKey) => patchNode({ slaKey }), 'vd: loanApplicationSLA')}
                  {propField('Candidate users', 'Danh sách user cách nhau dấu phẩy (flowable:candidateUsers).',
                    selectedNode.props.candidateUsers,
                    (candidateUsers) => patchNode({ candidateUsers }))}
                  {propField('Candidate groups', 'Danh sách group cách nhau dấu phẩy.',
                    selectedNode.props.candidateGroups,
                    (candidateGroups) => patchNode({ candidateGroups }))}
                  {propField('Due date', 'ISO date hoặc biểu thức, vd ${dueDate}.',
                    selectedNode.props.dueDate,
                    (dueDate) => patchNode({ dueDate }))}
                  {propField('Priority', 'Số ưu tiên task.',
                    selectedNode.props.priority,
                    (priority) => patchNode({ priority }), '50')}
                  {propField('Category', 'Nhóm task.',
                    selectedNode.props.category,
                    (category) => patchNode({ category }))}
                </>
              )}
              {selectedNode.type === 'serviceTask' && (
                <>
                  {propField('Service key',
                    'Service Registry key; delegate ${serviceRegistryTask} gọi theo key này.',
                    selectedNode.props.serviceKey,
                    (serviceKey) => patchNode({ serviceKey }),
                    'vd: customerService')}
                  {propField('Operation', 'Operation key trong service (sr:reference operationKey).',
                    selectedNode.props.operationKey,
                    (operationKey) => patchNode({ operationKey }))}
                </>
              )}
              {(selectedNode.type === 'userTask'
                || selectedNode.type === 'serviceTask') && (
                <>
                  {propField('Event key', 'Event Registry key liên quan (sr:reference eventKey).',
                    selectedNode.props.eventKey,
                    (eventKey) => patchNode({ eventKey }))}
                  {propField('Data key', 'Data Object key liên quan (sr:reference dataObjectKey).',
                    selectedNode.props.dataObjectKey,
                    (dataObjectKey) => patchNode({ dataObjectKey }))}
                </>
              )}
              {(selectedNode.type === 'messageStart'
                || selectedNode.type === 'intermediateMessage'
                || selectedNode.type === 'boundaryMessage') && propField(
                'Message', 'Tên message (bpmn:Message) để correlate.',
                selectedNode.props.messageName,
                (messageName) => patchNode({ messageName }), 'vd: loanApproved',
              )}
              {selectedNode.type === 'scriptTask' && (
                <>
                  {propField('Format', 'Ngôn ngữ script, vd groovy/javascript.',
                    selectedNode.props.scriptFormat,
                    (scriptFormat) => patchNode({ scriptFormat }), 'groovy')}
                  <div className="field">
                    <label>Script <Hint text="Mã chạy tại script task." /></label>
                    <textarea rows={4} aria-label="Script"
                      value={selectedNode.props.script ?? ''}
                      onChange={(e) => patchNode({ script: e.target.value })} />
                  </div>
                </>
              )}
              {selectedNode.type === 'dmnTask' && (
                <>
                  {propField('Decision key',
                    'Decision table key (flowable:decisionTableReferenceKey), vd loanDecision.',
                    selectedNode.props.decisionKey,
                    (decisionKey) => patchNode({ decisionKey }), 'loanDecision')}
                  {propField('Mapping',
                    'Mapping biến vào/ra dạng salary=salary; approved=approved (sr:reference).',
                    selectedNode.props.decisionMapping,
                    (decisionMapping) => patchNode({ decisionMapping }))}
                  {propField('Result var', 'Biến chứa kết quả DMN.',
                    selectedNode.props.resultVariable,
                    (resultVariable) => patchNode({ resultVariable }))}
                </>
              )}
              {selectedNode.type === 'callActivity' && propField(
                'Called process', 'Process definition key được gọi (calledElement).',
                selectedNode.props.calledElement,
                (calledElement) => patchNode({ calledElement }), 'vd: loanApproval',
              )}
              {selectedNode.type === 'subProcess' && (
                <div className="field">
                  <label>Expanded <Hint text="Collapsed ẩn node con trên canvas, XML vẫn giữ." /></label>
                  <input type="checkbox" aria-label="Expanded"
                    checked={selectedNode.props.expanded !== false}
                    onChange={(e) => patchNode({ expanded: e.target.checked })} />
                </div>
              )}
              {(selectedNode.type === 'sendTask' || selectedNode.type === 'receiveTask')
                && propField('Message', 'Tên message gửi/nhận.',
                  selectedNode.props.messageName,
                  (messageName) => patchNode({ messageName }))}
              {(selectedNode.type === 'timerStart'
                || selectedNode.type === 'intermediateTimer')
                && propField('Timer', 'ISO-8601 duration, vd PT4H.',
                  selectedNode.props.timerDuration,
                  (timerDuration) => patchNode({ timerDuration }), 'PT4H')}
              {selectedNode.type === 'errorEnd' && propField(
                'Error code', 'Mã lỗi kết thúc.',
                selectedNode.props.errorCode,
                (errorCode) => patchNode({ errorCode }))}
              {selectedNode.type === 'dataObject' && (
                <>
                  {propField('Variable', 'Tên biến dữ liệu.',
                    selectedNode.props.dataObjectName,
                    (dataObjectName) => patchNode({ dataObjectName }))}
                  {propField('State', 'Trạng thái dữ liệu, vd approved.',
                    selectedNode.props.dataState,
                    (dataState) => patchNode({ dataState }))}
                  {propField('Data key', 'Data Object definition key liên quan.',
                    selectedNode.props.dataObjectKey,
                    (dataObjectKey) => patchNode({ dataObjectKey }))}
                </>
              )}
              {selectedNode.type === 'textAnnotation' && (
                <div className="field">
                  <label>Text <Hint text="Nội dung ghi chú; nối association tới node." /></label>
                  <textarea rows={3} aria-label="Annotation text"
                    value={selectedNode.props.annotationText ?? selectedNode.label}
                    onChange={(e) => patchNode(
                      { annotationText: e.target.value }, e.target.value.split('\n')[0],
                    )} />
                </div>
              )}
              {selectedNode.type === 'subProcess' && (
                <>
                  <div className="field"><label>Event subprocess</label>
                    <input type="checkbox" aria-label="Event subprocess"
                      checked={!!selectedNode.props.eventSubProcess}
                      onChange={(e) => patchNode({ eventSubProcess: e.target.checked })} /></div>
                  <div className="field"><label>Transaction</label>
                    <input type="checkbox" aria-label="Transaction"
                      checked={!!selectedNode.props.transaction}
                      onChange={(e) => patchNode({ transaction: e.target.checked })} /></div>
                  <div className="field"><label>Compensation</label>
                    <input type="checkbox" aria-label="Compensation"
                      checked={!!selectedNode.props.compensation}
                      onChange={(e) => patchNode({ compensation: e.target.checked })} /></div>
                </>
              )}
              {!['pool', 'lane', 'dataObject', 'textAnnotation'].includes(selectedNode.type) && (
                <>
                  <div className="field">
                    <label>Multi-instance <Hint text="Lặp task/subprocess theo collection." /></label>
                    <select aria-label="Multi-instance"
                      value={selectedNode.props.multiInstance || 'none'}
                      onChange={(e) => patchNode({
                        multiInstance: e.target.value as BpmnNodeProps['multiInstance'],
                      })}>
                      <option value="none">—</option>
                      <option value="parallel">Parallel</option>
                      <option value="sequential">Sequential</option>
                    </select>
                  </div>
                  {selectedNode.props.multiInstance
                    && selectedNode.props.multiInstance !== 'none' && (
                    <>
                      {propField('Collection', 'Biến collection, vd ${approvers}.',
                        selectedNode.props.miCollection,
                        (miCollection) => patchNode({ miCollection }))}
                      {propField('Element var', 'Biến từng phần tử.',
                        selectedNode.props.miElementVariable,
                        (miElementVariable) => patchNode({ miElementVariable }))}
                      {propField('Complete when', 'Điều kiện hoàn thành sớm.',
                        selectedNode.props.miCompletionCondition,
                        (miCompletionCondition) => patchNode({ miCompletionCondition }))}
                    </>
                  )}
                  <div className="field">
                    <label>Listeners <Hint text="Mỗi dòng event:class hoặc event:${expression}. User task = task listener, còn lại execution listener." /></label>
                    <textarea rows={2} aria-label="Listeners"
                      placeholder="create:com.acme.Listener"
                      value={selectedNode.props.listeners ?? ''}
                      onChange={(e) => patchNode({ listeners: e.target.value })} />
                  </div>
                  <div className="field">
                    <label>Documentation <Hint text="Mô tả element trong XML." /></label>
                    <textarea rows={2} aria-label="Documentation"
                      value={selectedNode.props.documentation ?? ''}
                      onChange={(e) => patchNode({ documentation: e.target.value })} />
                  </div>
                </>
              )}
              {(selectedNode.type === 'pool' || selectedNode.type === 'lane'
                || selectedNode.props.parentId) && (
                <p className="muted">
                  {selectedNode.props.parentId
                    ? `Trong: ${selectedNode.props.parentId}` : 'Cấp ngoài'}
                </p>
              )}
              {selectedNode.type === 'boundaryTimer' && propField(
                'Timer', 'ISO-8601 duration, vd PT4H = 4 giờ, P1D = 1 ngày.',
                selectedNode.props.timerDuration,
                (timerDuration) => patchNode({ timerDuration }), 'PT4H',
              )}
              {selectedNode.type === 'boundaryError' && propField(
                'Error code', 'Mã lỗi bắt từ task chủ (bpmn:Error errorCode).',
                selectedNode.props.errorCode,
                (errorCode) => patchNode({ errorCode }), 'vd: LOAN_REJECTED',
              )}
              {isBoundary(selectedNode.type) && (
                <div className="field">
                  <label>Task chủ <Hint text="Task mà boundary event gắn vào." /></label>
                  <select value={selectedNode.props.hostId ?? ''}
                    aria-label="Task chủ"
                    onChange={(e) => {
                      if (e.target.value) {
                        editorRef.current?.setBoundaryHost(
                          selectedNode.id, e.target.value,
                        );
                      }
                    }}>
                    <option value="">—</option>
                    {graph.nodes
                      .filter((n) => ['userTask', 'serviceTask', 'scriptTask', 'dmnTask', 'callActivity', 'subProcess'].includes(n.type))
                      .map((n) => (
                        <option key={n.id} value={n.id}>{n.label} ({n.id})</option>
                      ))}
                  </select>
                </div>
              )}
            </>
          )}
          {selectedEdge && (
            <>
              <div className="bpmn-properties-title">
                {selectedEdge.kind === 'message' ? 'Message' : selectedEdge.kind === 'association' ? 'Association' : 'Sequence'}
                <code>{selectedEdge.id}</code>
              </div>
              <p className="muted">
                {selectedEdge.source} → {selectedEdge.target}
              </p>
              {propField('Label', 'Tên flow, vd yes/no.',
                selectedEdge.label,
                (label) => editorRef.current?.updateEdge(
                  selectedEdge.id, label, selectedEdge.condition ?? '',
                ))}
              {propField('Condition',
                'Điều kiện JUEL cho gateway, vd ${approved}. Rỗng = flow mặc định.',
                selectedEdge.condition,
                (condition) => editorRef.current?.updateEdge(
                  selectedEdge.id, selectedEdge.label ?? '', condition,
                ), '${approved}')}
            </>
          )}
        </aside>
      </div>

      {showSim && (
        <div className="modeling-run-panel bpmn-simulation">
          <div className="bpmn-sim-controls">
            <IconBtn label="Reset simulation" onClick={resetSim}>
              <UndoOutlined /></IconBtn>
            <IconBtn label="Step simulation"
              disabled={!simState || simState.done || !!simState.awaitingChoice}
              onClick={() => simRef.current && applySim(simRef.current.step())}>
              <StepForwardOutlined /></IconBtn>
            <IconBtn label={simPlaying ? 'Pause simulation' : 'Play simulation'}
              active={simPlaying}
              disabled={!simState || simState.done}
              onClick={() => setSimPlaying((v) => !v)}>
              {simPlaying ? <PauseCircleOutlined /> : <PlayCircleOutlined />}
            </IconBtn>
            <span className="muted">
              {simState
                ? `Step ${simState.stepCount} · token: ${simState.tokens.join(', ') || '—'}${simState.done ? ' · xong' : ''}`
                : 'Chưa chạy'}
            </span>
          </div>
          {simState?.awaitingChoice && (
            <div className="bpmn-sim-choices">
              <span>Path:</span>
              {simState.awaitingChoice.edgeIds.map((edgeId) => {
                const edge = graph.edges.find((e) => e.id === edgeId);
                return (
                  <button key={edgeId} type="button" className="btn"
                    onClick={() => simRef.current
                      && applySim(simRef.current.choose(edgeId))}>
                    {edge?.label || edge?.condition || edgeId}
                    {edge ? ` → ${edge.target}` : ''}
                  </button>
                );
              })}
            </div>
          )}
          <ol className="bpmn-sim-log" aria-label="Simulation log">
            {(simState?.log || []).map((entry, index) => (
              <li key={`${entry.nodeId}-${index}`}>
                <strong>{entry.label}</strong> — {entry.note}
              </li>
            ))}
          </ol>
        </div>
      )}

      {showStart && (
        <div className="modeling-run-panel">
          <div className="field">
            <label htmlFor="bpmn-variables">
              Variables <Hint text="Start tự Save+Deploy trước nếu graph đang sửa dở." />
            </label>
            <textarea id="bpmn-variables" rows={4} value={variablesText}
              onChange={(e) => setVariablesText(e.target.value)} />
          </div>
          <button type="button" className="btn" disabled={busy}
            onClick={() => void onStart()}>
            <PlayCircleOutlined aria-hidden /> Start
          </button>
          {startResult && <pre>{startResult}</pre>}
        </div>
      )}
    </section>
  );
}
