import { useEffect, useMemo, useRef, useState } from 'react';
import {
  AlignCenterOutlined, AlignLeftOutlined, AlignRightOutlined,
  CheckCircleOutlined, CloseOutlined, ColumnWidthOutlined, DeleteOutlined,
  DownloadOutlined, EditOutlined, ExpandOutlined, LayoutOutlined,
  MinusOutlined, PauseCircleOutlined, PlayCircleOutlined,
  PlusOutlined, RedoOutlined, ReloadOutlined, RocketOutlined, SaveOutlined,
  SearchOutlined, SelectOutlined, StepForwardOutlined, SwapOutlined,
  UndoOutlined, UploadOutlined,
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
import { usePublishEditorVersion } from '../editorVersion';
import { registerSaveHandler } from '../saveAll';
import {
  ModelingEditMode, ModelingLockButton, ModelingPalette,
  XmlCodeEditor,
  describeError, downloadText, parseVariables, readFileText,
} from '../modelingShared';
import {
  CMMN_NODE_TYPES, CMMN_PALETTE_GROUPS, CMMN_STANDARD_EVENTS, CmmnCaseProps,
  CmmnGraph, CmmnNode, CmmnNodeProps, CmmnNodeType, defaultCmmnGraph,
  formatDataContract, nodeSize, normalizeCmmnGraph, parseCaseRoles,
  parseDataContract,
} from './model';
import {
  AssignmentTargetPicker, AuthorityFields,
} from '../assignment/AssignmentTargetPicker';
import { SecurityPolicyEditor } from '../assignment/SecurityPolicyEditor';
import { SlaDefinitionPicker } from '../sla/SlaDefinitionPicker';
import { syncSecurityPolicy } from '../assignment/api';
import {
  cmmnAssignmentPatch, deriveCmmnAssignmentTarget,
  parseAssignmentTarget,
} from '../assignment/assignmentTarget';
import {
  CmmnDiffItem, cmmnDetailedDiff, cmmnGraphToXml, cmmnLocalProblemItems,
  cmmnWhereUsed, cmmnXmlToGraph,
} from './xml';
import {
  CmmnCanvasEditor, CmmnSelection, CmmnViewport, createCmmnEditor,
} from './diagram';
import { CmmnSimState, CmmnSimulation } from './simulation';
import { LifecycleView } from './LifecycleView';
import {
  GenerateDocumentFields,
} from '../documents/GenerateDocumentFields';
import {
  LIFECYCLE_AUTOMATION_DELEGATE, patchLifecycleNode,
} from './lifecycle';

const GLYPH: Record<CmmnNodeType, string> = {
  stage: '⬠', planFragment: '▱', humanTask: '▭', processTask: '⧉',
  caseTask: '▣', decisionTask: '▦', userEventListener: '◎',
  timerEvent: '◷', milestone: '⚑', task: '▢', serviceTask: '⚙',
  scriptTask: '≡', httpTask: '⇄', signalEventListener: '≋',
  variableEventListener: '𝑥', genericEventListener: '⚡',
  caseFileItem: '▤',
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
    caseProps: graph.caseProps, variables: graph.variables,
  }));
}

/** Minimap đúng viewport: bounds node thật + waypoint + viewport, kéo pan. */
function CmmnMinimap({ graph, viewport, selectionId, onSelect, onPan }: {
  graph: CmmnGraph;
  viewport: CmmnViewport | null;
  selectionId?: string;
  onSelect: (id: string) => void;
  onPan: (centerX: number, centerY: number) => void;
}) {
  const dragRef = useRef<{ startX: number; startY: number; moved: boolean } | null>(null);
  const points: { x: number; y: number }[] = [];
  for (const node of graph.nodes) {
    const size = nodeSize(node);
    points.push({ x: node.x, y: node.y },
      { x: node.x + size.w, y: node.y + size.h });
  }
  for (const edge of graph.edges) {
    for (const point of edge.waypoints || []) points.push(point);
  }
  if (viewport) {
    points.push({ x: viewport.x, y: viewport.y },
      { x: viewport.x + viewport.width, y: viewport.y + viewport.height });
  }
  if (points.length === 0) return null;
  const pad = 40;
  const minX = Math.min(...points.map((pt) => pt.x)) - pad;
  const minY = Math.min(...points.map((pt) => pt.y)) - pad;
  const boundsW = Math.max(Math.max(...points.map((pt) => pt.x)) + pad - minX, 1);
  const boundsH = Math.max(Math.max(...points.map((pt) => pt.y)) + pad - minY, 1);
  const toCanvas = (event: React.PointerEvent<SVGSVGElement>) => {
    const rect = event.currentTarget.getBoundingClientRect();
    const scale = Math.min(rect.width / boundsW, rect.height / boundsH);
    return {
      x: minX + (event.clientX - rect.left
        - (rect.width - boundsW * scale) / 2) / scale,
      y: minY + (event.clientY - rect.top
        - (rect.height - boundsH * scale) / 2) / scale,
    };
  };
  const nodeById = new Map(graph.nodes.map((n) => [n.id, n]));
  const centerOf = (id: string) => {
    const node = nodeById.get(id);
    if (!node) return null;
    const size = nodeSize(node);
    return { x: node.x + size.w / 2, y: node.y + size.h / 2 };
  };
  const sorted = [...graph.nodes].sort((a, b) => (
    nodeSize(b).w * nodeSize(b).h - nodeSize(a).w * nodeSize(a).h));
  return (
    <svg className="bpmn-minimap" aria-label="Minimap" role="img"
      viewBox={`${minX} ${minY} ${boundsW} ${boundsH}`}
      preserveAspectRatio="xMidYMid meet"
      onPointerDown={(event) => {
        dragRef.current = {
          startX: event.clientX, startY: event.clientY, moved: false,
        };
        event.currentTarget.setPointerCapture(event.pointerId);
      }}
      onPointerMove={(event) => {
        const drag = dragRef.current;
        if (!drag) return;
        if (Math.abs(event.clientX - drag.startX)
          + Math.abs(event.clientY - drag.startY) > 3) drag.moved = true;
        if (drag.moved) {
          const point = toCanvas(event);
          onPan(point.x, point.y);
        }
      }}
      onPointerUp={(event) => {
        const drag = dragRef.current;
        dragRef.current = null;
        if (drag && !drag.moved
          && !(event.target instanceof SVGRectElement
            && event.target.dataset.nodeId)) {
          const point = toCanvas(event);
          onPan(point.x, point.y);
        }
      }}>
      {graph.edges.map((edge) => {
        const a = centerOf(edge.source);
        const b = centerOf(edge.target);
        if (!a || !b) return null;
        const pts = [a, ...(edge.waypoints || []), b];
        return (
          <polyline key={edge.id}
            points={pts.map((pt) => `${pt.x},${pt.y}`).join(' ')}
            fill="none" stroke="#b7c3cc"
            strokeWidth={Math.max(boundsW / 160, 2)} />
        );
      })}
      {sorted.map((node) => {
        const size = nodeSize(node);
        return (
          <rect key={node.id} data-node-id={node.id}
            x={node.x} y={node.y} width={size.w} height={size.h}
            rx={Math.min(8, size.h / 4)}
            fill={selectionId === node.id ? '#0e7490' : '#dbe7ec'}
            stroke="#7a8791" strokeWidth={Math.max(boundsW / 220, 1.5)}
            onClick={() => onSelect(node.id)}>
            <title>{node.label}</title>
          </rect>
        );
      })}
      {viewport && (
        <rect className="bpmn-minimap-viewport" aria-label="Viewport"
          x={viewport.x} y={viewport.y}
          width={viewport.width} height={viewport.height}
          fill="rgba(14,116,144,0.08)" stroke="#0e7490"
          strokeWidth={Math.max(boundsW / 120, 2.5)} pointerEvents="none" />
      )}
    </svg>
  );
}

/** CMMN editor diagram-js: palette/stage/sentry/properties/XML/deploy/start. */
export function CmmnEditor({ identity, model, onDirtyChange, onOpenForm }: {
  identity: Identity; model: DesignModel;
  onDirtyChange?: (dirty: boolean) => void;
  onOpenForm?: (formKey: string) => void;
}) {
  const key = model.refKey;
  const [graph, setGraph] = useState<CmmnGraph>(() => defaultCmmnGraph());
  const [savedSnapshot, setSavedSnapshot] = useState<string | null>(null);
  const [version, setVersion] = useState<number | null>(null);
  // Version definition hiện một lần ở shell header.
  usePublishEditorVersion(`${model.type}/${model.key}`, version);
  const [deployedVersion, setDeployedVersion] = useState<number | null>(null);
  const [hasXml, setHasXml] = useState(false);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [warning, setWarning] = useState<string | null>(null);
  const [problems, setProblems] = useState<ModelingProblem[]>([]);
  const [showProblems, setShowProblems] = useState(false);
  const [selection, setSelection] = useState<CmmnSelection | null>(null);
  const [epoch, setEpoch] = useState(0);
  const [undoRedo, setUndoRedo] = useState({ undo: false, redo: false });
  const [mode, setMode] = useState<'lifecycle' | ModelingEditMode>('lifecycle');
  const [xmlText, setXmlText] = useState('');
  const [xmlBaseline, setXmlBaseline] = useState('');
  const [lock, setLock] = useState<ModelingLock | null>(null);
  const [showStart, setShowStart] = useState(false);
  const [variablesText, setVariablesText] = useState('{\n  "approved": true\n}');
  const [startResult, setStartResult] = useState<string | null>(null);
  const [search, setSearch] = useState('');
  const [viewport, setViewport] = useState<CmmnViewport | null>(null);
  const [showMinimap, setShowMinimap] = useState(true);
  const [showDiff, setShowDiff] = useState(false);
  const [serverVersions, setServerVersions] = useState<number[]>([]);
  const [diffA, setDiffA] = useState<number | null>(null);
  const [diffB, setDiffB] = useState<number | null>(null);
  const [serverDiff, setServerDiff] = useState<CmmnDiffItem[] | null>(null);
  const [showSim, setShowSim] = useState(false);
  const [simState, setSimState] = useState<CmmnSimState | null>(null);
  const [simPlaying, setSimPlaying] = useState(false);
  const simRef = useRef<CmmnSimulation | null>(null);
  const showSimRef = useRef(false); showSimRef.current = showSim;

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
  const savedGraph = useMemo<CmmnGraph | null>(() => {
    try {
      return savedSnapshot ? JSON.parse(savedSnapshot) as CmmnGraph : null;
    } catch { return null; }
  }, [savedSnapshot]);
  const localDiff = useMemo(
    () => (savedGraph ? cmmnDetailedDiff(savedGraph, graph) : []),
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
  useToastNotice(notice, error, 'success', warning);
  useEffect(() => { onDirtyChange?.(dirty); }, [dirty, onDirtyChange]);

  const missingDefinitionWarning = `Chưa có definition CMMN '${key}' trên server (404)`
    + ' — đang hiển thị graph mặc định chưa lưu. Bấm Save để tạo definition mới.';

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
        setWarning(null);
        setEpoch((v) => v + 1);
      })
      .catch((e: unknown) => {
        if (cancelled) return;
        if (isNotFound(e)) {
          const fallback = defaultCmmnGraph();
          initialRef.current = fallback; setGraph(fallback);
          setSavedSnapshot(null); setVersion(null);
          setWarning(missingDefinitionWarning);
          setEpoch((v) => v + 1);
        } else setError(describeError(e));
      })
      .finally(() => { if (!cancelled) setLoading(false); });
    modelingApi.listVersions(identityRef.current, 'cmmn', key)
      .then((versions) => {
        if (cancelled) return;
        const numbers = versions.map((v) => v.version).sort((a, b) => b - a);
        setServerVersions(numbers);
        setDiffB(numbers[0] ?? null);
        setDiffA(numbers[1] ?? numbers[0] ?? null);
      })
      .catch((e: unknown) => {
        if (cancelled) return;
        setServerVersions([]);
        // 404 ở versions cùng nghĩa chưa có definition: báo warning thay vì
        // nuốt im lặng (cùng text với getDefinition nên toast không trùng).
        setWarning(isNotFound(e)
          ? missingDefinitionWarning
          : `Không tải được danh sách version CMMN '${key}': ${describeError(e)}`);
      });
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
      onViewport: setViewport,
      onNodeClick: (id) => {
        if (showSimRef.current && simRef.current) {
          applySim(simRef.current.trigger(id));
        }
      },
      onChange: () => {
        // Case props/data contract sửa ở panel Case, canvas không giữ:
        // merge từ graph state hiện tại để không bị ghi đè.
        setGraph({
          ...editor.getGraph(),
          caseProps: graphRef.current.caseProps,
          variables: graphRef.current.variables,
        });
        setUndoRedo({ undo: editor.canUndo(), redo: editor.canRedo() });
      },
    });
    editorRef.current = editor;
    if (canvasRef.current.clientWidth > 0) editor.zoomFit();
    setViewport(editor.getViewport());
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
  const switchMode = (next: 'lifecycle' | ModelingEditMode) => {
    if (next === mode) return;
    if (next === 'xml') void run(async () => {
      const xml = await cmmnGraphToXml(graphRef.current, key, model.name);
      setXmlText(xml); setXmlBaseline(xml); setMode('xml');
    });
    else if (mode === 'xml') void run(async () => {
      const parsed = await applyXml();
      initialRef.current = parsed; setEpoch((v) => v + 1);
      setMode(next); setNotice('Đã áp XML.');
    });
    else {
      // Lifecycle sửa graph state; Diagram cần dựng lại từ graph mới nhất.
      if (next === 'canvas') {
        initialRef.current = graphRef.current;
        setEpoch((v) => v + 1);
      }
      setMode(next);
    }
  };
  const save = async (): Promise<number> => {
    const current = await applyXml();
    const xml = await cmmnGraphToXml(current, key, model.name);
    const saved = await modelingApi.saveDefinition(identityRef.current, {
      type: 'cmmn', key, name: model.name, content: current, xml,
      expectedVersion: versionRef.current ?? 0,
    });
    setSavedSnapshot(canonical(current)); setVersion(saved.version);
    setWarning(null);
    setHasXml(true);
    setServerVersions((versions) => [...new Set([saved.version, ...versions])]
      .sort((a, b) => b - a));
    return saved.version;
  };
  const saveRef = useRef(save); saveRef.current = save;
  const dirtyRef = useRef(dirty); dirtyRef.current = dirty;
  useEffect(() => registerSaveHandler(`${model.type}/${model.key}`, {
    label: model.name, isDirty: () => dirtyRef.current,
    save: async () => { await saveRef.current(); },
  }), [model.type, model.key, model.name]);

  const deploy = async () => {
    // Case file item: engine OSS không chạy — chặn deploy rõ ràng thay vì
    // để engine bỏ qua/im lặng (vẫn Save/modeling/XML round-trip được).
    const caseFile = graphRef.current.nodes
      .filter((n) => n.type === 'caseFileItem');
    if (caseFile.length > 0) {
      throw new Error(
        `Không deploy được: case file item (${caseFile.map((n) => n.label).join(', ')}) `
        + 'không được engine OSS hỗ trợ. Xóa case file item hoặc chỉ Save.');
    }
    if (dirty || version == null || !hasXml) await save();
    const result = await modelingApi.deployCmmn(identity, key);
    setDeployedVersion(result.version);
    setNotice(`Đã deploy ${result.key} v${result.version}.`);
  };
  const applyDiffMarkers = (items: CmmnDiffItem[]) => {
    editorRef.current?.setDiffMarkers(
      items.filter((i) => i.kind === 'add' && i.nodeId)
        .map((i) => i.nodeId as string),
      items.filter((i) => i.kind === 'change' && i.nodeId)
        .map((i) => i.nodeId as string),
      items.flatMap((i) => (i.ghost ? [i.ghost] : [])),
    );
  };
  const loadServerDiff = () => run(async () => {
    if (diffA == null || diffB == null) { setServerDiff([]); return; }
    const [a, b] = await Promise.all([
      modelingApi.getVersion(identity, 'cmmn', key, diffA),
      modelingApi.getVersion(identity, 'cmmn', key, diffB),
    ]);
    const graphA = normalizeCmmnGraph(parseContent(a.content))
      ?? (a.xml ? await cmmnXmlToGraph(a.xml) : null);
    const graphB = normalizeCmmnGraph(parseContent(b.content))
      ?? (b.xml ? await cmmnXmlToGraph(b.xml) : null);
    if (!graphA || !graphB) {
      throw new Error('Version server không có graph content để diff.');
    }
    const items = cmmnDetailedDiff(graphA, graphB);
    setServerDiff(items);
    applyDiffMarkers(items);
    setNotice(`Diff v${diffA} → v${diffB}: ${items.length} thay đổi.`);
  });
  const applySim = (state: CmmnSimState) => {
    setSimState({ ...state, log: [...state.log], status: { ...state.status } });
    editorRef.current?.setSimulationMarkers(state.status, state.firedEdges);
  };
  const simVariables = (): Record<string, unknown> => {
    try { return parseVariables(variablesText); } catch { return {}; }
  };
  const resetSim = () => {
    simRef.current = new CmmnSimulation(graphRef.current, simVariables());
    setSimPlaying(false);
    applySim(simRef.current.reset(simVariables()));
  };
  useEffect(() => {
    if (!simPlaying || !simRef.current) return undefined;
    const timer = window.setInterval(() => {
      const sim = simRef.current;
      if (!sim) return;
      const before = sim.state.stepCount;
      const state = sim.step();
      applySim(state);
      if (state.done || state.stepCount === before) setSimPlaying(false);
    }, 900);
    return () => window.clearInterval(timer);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [simPlaying]);

  const selectedNode: CmmnNode | null = selection?.kind === 'node'
    ? graph.nodes.find((n) => n.id === selection.id) ?? null : null;
  const selectedEdge = selection?.kind === 'edge'
    ? graph.edges.find((e) => e.id === selection.id) ?? null : null;
  const patchNode = (patch: Partial<CmmnNodeProps>, label?: string) => {
    if (selectedNode) editorRef.current?.updateNode(
      selectedNode.id, label ?? selectedNode.label,
      { ...selectedNode.props, ...patch });
  };
  const patchLifecycle = (patch: Partial<CmmnNodeProps>) => {
    if (!selectedNode) return;
    const next = patchLifecycleNode(graphRef.current, selectedNode.id, patch);
    const node = next.nodes.find((n) => n.id === selectedNode.id);
    if (node) editorRef.current?.updateNode(node.id, node.label, node.props);
    graphRef.current = next; initialRef.current = next; setGraph(next);
    // Điều kiện/alternate đổi sentry generated: dựng lại canvas từ graph.
    if (['lifecycleCondition', 'lifecycleKind', 'lifecycleEntryCondition',
      'lifecycleReturnStageId', 'approvalApproveStageId',
      'approvalRejectStageId', 'lifecycleTransition'].some((k) => k in patch)) {
      setEpoch((v) => v + 1);
    }
  };
  const patchCase = (patch: Partial<CmmnCaseProps>) => {
    const caseProps = { ...(graphRef.current.caseProps || {}), ...patch };
    for (const k of Object.keys(caseProps) as (keyof CmmnCaseProps)[]) {
      if (!caseProps[k]) delete caseProps[k];
    }
    setGraph({
      ...graphRef.current,
      caseProps: Object.keys(caseProps).length ? caseProps : undefined,
    });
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
        <span className="builder-mode-toggle" role="group" aria-label="Chế độ sửa CMMN">
          {([['lifecycle', 'Lifecycle'], ['canvas', 'Diagram'], ['xml', 'XML']] as const)
            .map(([value, label]) => (
              <button key={value} type="button" aria-label={label}
                aria-pressed={mode === value}
                className={mode === value ? 'active' : ''}
                onClick={() => switchMode(value)}>{label}</button>
            ))}
        </span>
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
        <IconBtn label="Auto-layout" onClick={() => {
          editorRef.current?.autoLayout();
          setNotice('Đã auto-layout stage/container/sentry.');
        }}><LayoutOutlined /></IconBtn>
        <span className="bpmn-search">
          <SearchOutlined aria-hidden />
          <input value={search} aria-label="Tìm element" placeholder="Tìm…"
            onChange={(e) => setSearch(e.target.value)} />
          {searchResults.length > 0 && (
            <span className="bpmn-search-results">
              {searchResults.map((node) => (
                <button key={node.id} type="button"
                  onClick={() => {
                    editorRef.current?.focusDiffElement(node.id);
                    setSearch('');
                  }}>
                  {GLYPH[node.type]} {node.label} <code>{node.id}</code>
                </button>
              ))}
            </span>
          )}
        </span>
        <IconBtn label="Minimap" active={showMinimap}
          onClick={() => setShowMinimap((v) => !v)}><ExpandOutlined /></IconBtn>
        <IconBtn label={`Diff (${localDiff.length} local)`} active={showDiff}
          onClick={() => {
            setShowDiff((v) => !v);
            if (showDiff) editorRef.current?.setDiffMarkers([], []);
          }}><SwapOutlined /></IconBtn>
        <IconBtn label="Case simulation" active={showSim}
          onClick={() => {
            setShowSim((v) => !v);
            if (!showSim) resetSim();
            else {
              setSimPlaying(false);
              editorRef.current?.setSimulationMarkers({}, []);
            }
          }}><StepForwardOutlined /></IconBtn>
        <span className="modeling-toolbar-spacer" />
        <StatusDot dirty={dirty} deployedVersion={deployedVersion} />
        <ModelingLockButton lock={lock} me={identity.user || 'anonymous'}
          disabled={busy || loading}
          onToggle={() => void run(async () => {
            const me = identity.user || 'anonymous';
            setLock(lock?.locked && lock.owner === me
              ? await modelingApi.releaseLock(identity, 'cmmn', key)
              : await modelingApi.acquireLock(identity, 'cmmn', key));
          })} />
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
            const localCount = cmmnLocalProblemItems(current).length;
            if (result.valid && localCount === 0) toastSuccess('Validate OK.');
            else toastWarning(
              `Validate: ${localCount} client + ${result.problems?.length ?? 0} server problem.`);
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
      {mode === 'xml' && (
        <XmlCodeEditor value={xmlText} onChange={setXmlText} ariaLabel="CMMN XML" />
      )}
      {mode === 'lifecycle' && !loading && (
        <LifecycleView graph={graph} stageStatus={simState?.status} identity={identity} onOpenForm={onOpenForm}
          onChange={(next) => { graphRef.current = next; setGraph(next); }}
          onOpenDiagram={(nodeId) => {
            switchMode('canvas');
            if (nodeId) setSelection({ kind: 'node', id: nodeId });
          }} />
      )}
      <div className="bpmn-layout" style={mode !== 'canvas' ? { display: 'none' } : undefined}>
        <ModelingPalette ariaLabel="Palette CMMN"
          dragMime="application/x-cmmn-node"
          hint="Nối sentry: chọn node, kéo icon nối. Kéo node vào stage để đổi cha."
          groups={CMMN_PALETTE_GROUPS.map((group) => ({
            name: group,
            items: (Object.keys(CMMN_NODE_TYPES) as CmmnNodeType[])
              .filter((type) => CMMN_NODE_TYPES[type].group === group)
              .map((type) => ({
                type, label: CMMN_NODE_TYPES[type].label, glyph: GLYPH[type],
              })),
          }))}
          onAdd={(type) => editorRef.current?.addShape(type as CmmnNodeType)} />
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
          {showDiff && (
            <div className="bpmn-diff-panel" aria-label="Revision diff">
              <div className="bpmn-diff-controls">
                <SwapOutlined aria-hidden />
                <select aria-label="Diff từ version" value={diffA ?? ''}
                  onChange={(e) => setDiffA(Number(e.target.value))}>
                  {serverVersions.map((v) => (
                    <option key={v} value={v}>v{v}</option>
                  ))}
                </select>
                <span aria-hidden>→</span>
                <select aria-label="Diff tới version" value={diffB ?? ''}
                  onChange={(e) => setDiffB(Number(e.target.value))}>
                  {serverVersions.map((v) => (
                    <option key={v} value={v}>v{v}</option>
                  ))}
                </select>
                <IconBtn label="So sánh hai version"
                  disabled={busy || serverVersions.length === 0}
                  onClick={() => void loadServerDiff()}>
                  <PlayCircleOutlined /></IconBtn>
                <span className="bpmn-diff-counts" aria-label="Tóm tắt diff">
                  <span className="add">+{serverDiff?.filter((i) => i.kind === 'add').length ?? 0}</span>
                  <span className="change">~{serverDiff?.filter((i) => i.kind === 'change').length ?? 0}</span>
                  <span className="remove">−{serverDiff?.filter((i) => i.kind === 'remove').length ?? 0}</span>
                </span>
                <IconBtn label="Đóng diff" onClick={() => {
                  setShowDiff(false);
                  editorRef.current?.setDiffMarkers([], []);
                }}><CloseOutlined /></IconBtn>
              </div>
              <div className="bpmn-diff-legend" aria-label="Chú thích diff">
                <span><i className="bpmn-diff-badge add">+</i> thêm</span>
                <span><i className="bpmn-diff-badge change">~</i> đổi</span>
                <span><i className="bpmn-diff-badge remove">−</i> xóa</span>
              </div>
              <div className="bpmn-diff-list" aria-label="Diff hai version server">
                {serverVersions.length === 0
                  ? <span className="muted">Chưa có version</span>
                  : serverDiff === null
                    ? <span className="muted">Chọn version → ▶</span>
                    : serverDiff.length === 0
                      ? <span className="muted">Giống nhau</span>
                      : serverDiff.map((item, index) => (
                        <button key={`${item.label}-${index}`} type="button"
                          title={item.label}
                          className={`bpmn-diff-item ${item.kind}`}
                          disabled={!item.nodeId}
                          onClick={() => item.nodeId
                            && editorRef.current?.focusDiffElement(item.nodeId)}>
                          <span aria-hidden className="bpmn-diff-icon">
                            {item.kind === 'add' ? <PlusOutlined />
                              : item.kind === 'remove' ? <MinusOutlined />
                                : <EditOutlined />}
                          </span>
                          <span className="bpmn-diff-label">{item.label}</span>
                        </button>
                      ))}
              </div>
              {localDiff.length > 0 && (
                <details className="bpmn-diff-local" open>
                  <summary>Local ({localDiff.length})</summary>
                  <div className="bpmn-diff-list" aria-label="Diff bản đã lưu">
                    {localDiff.map((item, index) => (
                      <button key={`${item.label}-${index}`} type="button"
                        title={item.label}
                        className={`bpmn-diff-item ${item.kind}`}
                        disabled={!item.nodeId}
                        onClick={() => {
                          applyDiffMarkers(localDiff);
                          if (item.nodeId) {
                            editorRef.current?.focusDiffElement(item.nodeId);
                          }
                        }}>
                        <span aria-hidden className="bpmn-diff-icon">
                          {item.kind === 'add' ? <PlusOutlined />
                            : item.kind === 'remove' ? <MinusOutlined />
                              : <EditOutlined />}
                        </span>
                        <span className="bpmn-diff-label">{item.label}</span>
                      </button>
                    ))}
                  </div>
                </details>
              )}
            </div>
          )}
          {showMinimap && graph.nodes.length > 0 && (
            <CmmnMinimap graph={graph} viewport={viewport}
              selectionId={selection?.id}
              onSelect={(id) => editorRef.current?.selectElement(id)}
              onPan={(x, y) => editorRef.current?.setViewportCenter(x, y)} />
          )}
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
              {selectedNode.type === 'stage' && <>
                {flag('Alternate stage', 'Stage + entry criterion (sentry) rẽ nhánh.', selectedNode.props.lifecycleKind === 'alternate',
                  (v) => patchLifecycle({ lifecycleKind: v ? 'alternate' : 'primary' }))}
                {selectedNode.props.lifecycleKind === 'alternate' && <>
                  {field('Entry criterion (sentry)', 'Entry criterion rẽ vào alternate stage.',
                    selectedNode.props.lifecycleEntryCondition,
                    (v) => patchLifecycle({ lifecycleEntryCondition: v || undefined }), '${missingDocuments}')}
                  <div className="field">
                    <label>Return stage <Hint text="Primary stage quay lại sau alternate." /></label>
                    <select aria-label="Return stage" value={selectedNode.props.lifecycleReturnStageId ?? ''}
                      onChange={(e) => patchLifecycle({ lifecycleReturnStageId: e.target.value || undefined })}>
                      <option value="">—</option>
                      {graph.nodes.filter((n) => n.type === 'stage' && n.props.lifecycleKind !== 'alternate' && n.id !== selectedNode.id)
                        .map((n) => <option key={n.id} value={n.id}>{n.label}</option>)}
                    </select>
                  </div>
                  {field('Return condition', 'Điều kiện kết thúc alternate để quay lại.',
                    selectedNode.props.lifecycleReturnCondition,
                    (v) => patchLifecycle({ lifecycleReturnCondition: v || undefined }), '${documentsComplete}')}
                </>}
              </>}
              {selectedNode.type === 'stage' && (
                <div className="field">
                  <label>Stage transition <Hint text="Auto/User event/Resolve case." /></label>
                  <select aria-label="Stage transition"
                    value={selectedNode.props.lifecycleTransition ?? 'auto'}
                    onChange={(e) => patchLifecycle({
                      lifecycleTransition: e.target.value as 'auto' | 'user' | 'resolve',
                    })}>
                    <option value="auto">Auto</option>
                    <option value="user">User event</option>
                    <option value="resolve">Resolve case</option>
                  </select>
                </div>
              )}
              {selectedNode.props.lifecyclePreset === 'approval' && <>
                <div className="field">
                  <label>On approve <Hint text="Entry criterion outcome=approve." /></label>
                  <select aria-label="On approve" value={selectedNode.props.approvalApproveStageId ?? ''}
                    onChange={(e) => patchLifecycle({ approvalApproveStageId: e.target.value || undefined })}>
                    <option value="">—</option>
                    {graph.nodes.filter((n) => n.type === 'stage').map((n) => <option key={n.id} value={n.id}>{n.label}</option>)}
                  </select>
                </div>
                <div className="field">
                  <label>On reject <Hint text="Entry criterion outcome=reject." /></label>
                  <select aria-label="On reject" value={selectedNode.props.approvalRejectStageId ?? ''}
                    onChange={(e) => patchLifecycle({ approvalRejectStageId: e.target.value || undefined })}>
                    <option value="">—</option>
                    {graph.nodes.filter((n) => n.type === 'stage').map((n) => <option key={n.id} value={n.id}>{n.label}</option>)}
                  </select>
                </div>
                {flag('Approval link', 'Duyệt qua link email/mobile.',
                  selectedNode.props.approvalLinkEnabled,
                  (v) => patchLifecycle({ approvalLinkEnabled: v }))}
              </>}
              {(selectedNode.props.automationKind === 'email'
                || selectedNode.props.lifecyclePreset === 'email') && <>
                {field('To', 'Người nhận email.', selectedNode.props.emailTo,
                  (v) => patchLifecycle({ emailTo: v || undefined }))}
                {field('Subject', 'Tiêu đề email.', selectedNode.props.emailSubject,
                  (v) => patchLifecycle({ emailSubject: v || undefined }))}
                {field('Body', 'Nội dung email, dùng ${biến}.', selectedNode.props.emailBody,
                  (v) => patchLifecycle({ emailBody: v || undefined }))}
              </>}
              {selectedNode.type === 'serviceTask'
                && selectedNode.props.automationKind && <>
                <div className="field">
                  <label>Automation <Hint text="Delegate lifecycleAutomationTask." /></label>
                  <select aria-label="Automation kind"
                    value={selectedNode.props.automationKind}
                    onChange={(e) => patchLifecycle({
                      automationKind: e.target.value as
                        NonNullable<CmmnNodeProps['automationKind']>,
                      delegateExpression: LIFECYCLE_AUTOMATION_DELEGATE,
                    })}>
                    <option value="email">Send email</option>
                    <option value="generateDocument">Generate document</option>
                    <option value="searchDuplicate">Search duplicate</option>
                    <option value="updateVariables">Update variables</option>
                  </select>
                </div>
                {selectedNode.props.automationKind === 'generateDocument' && (
                  <GenerateDocumentFields identity={identity}
                    value={{
                      documentTemplateKey:
                        selectedNode.props.documentTemplateKey
                        ?? selectedNode.props.documentTemplate,
                      documentOutputFormat:
                        selectedNode.props.documentOutputFormat,
                      documentOutputVariable:
                        selectedNode.props.documentOutputVariable,
                      documentName: selectedNode.props.documentName,
                    }}
                    onChange={(patch) => patchLifecycle({
                      ...patch, documentTemplate: undefined,
                    })} />
                )}
                {selectedNode.props.automationKind === 'searchDuplicate'
                  && field('Duplicate key fields',
                    'Field khóa tìm trùng, cách nhau dấu phẩy.',
                    selectedNode.props.duplicateKeyFields,
                    (v) => patchLifecycle({ duplicateKeyFields: v || undefined }),
                    'customerId, loanId')}
                {selectedNode.props.automationKind === 'updateVariables'
                  && field('Update variables',
                    'name=value; a=b — value có thể là ${biến}.',
                    selectedNode.props.updateVariables,
                    (v) => patchLifecycle({ updateVariables: v || undefined }),
                    'status=updated')}
              </>}
              {selectedNode.type !== 'stage' && <>
                {selectedNode.type !== 'humanTask' && field('Assignee', 'Người xử lý plan item.',
                  selectedNode.props.assignee, (v) => patchLifecycle({ assignee: v || undefined }))}
                {field('Entry criterion (sentry)', 'Sentry ifPart ${...} để plan item bắt đầu.',
                  selectedNode.props.lifecycleCondition,
                  (v) => patchLifecycle({ lifecycleCondition: v || undefined }), '${approved}')}
                {field('Plan fragment', 'CMMN planFragment/stage grouping.',
                  selectedNode.props.lifecycleProcess,
                  (v) => patchLifecycle({ lifecycleProcess: v || undefined }), 'Steps')}
              </>}
              {selectedNode.type === 'humanTask' && <>
                <div className="field">
                  <label>Assignee <Hint text="AssignmentTarget: user/group/role/org unit/position/manager/authority/case role/expression. Diagram/Lifecycle/XML cùng data." /></label>
                  <AssignmentTargetPicker
                    identity={identity}
                    caseRoles={parseCaseRoles(graph.caseProps?.caseRoles)
                      .map((role) => role.name)}
                    value={parseAssignmentTarget(
                      selectedNode.props.assignmentTarget)
                      ?? deriveCmmnAssignmentTarget(selectedNode.props)}
                    onChange={(target) =>
                      patchNode(cmmnAssignmentPatch(target))}
                  />
                  <AuthorityFields
                    value={selectedNode.props}
                    onChange={(patch) => patchNode(patch)}
                  />
                </div>
                {(selectedNode.props.assigneeType === 'decision'
                  || selectedNode.props.routingDecisionKey) && (
                  field('Routing decision',
                    'DMN decision key; assignee = ${routingAssignee}.',
                    selectedNode.props.routingDecisionKey,
                    (v) => patchLifecycle({
                      routingDecisionKey: v || undefined,
                    }), 'routingDecision'))}
                {selectedNode.props.lifecyclePreset !== 'approval'
                  && flag('Approval link', 'Duyệt qua link email/mobile.',
                    selectedNode.props.approvalLinkEnabled,
                    (v) => patchLifecycle({ approvalLinkEnabled: v }))}
                {field('Form', 'Form key gắn task.', selectedNode.props.formKey,
                  (v) => patchNode({ formKey: v }), 'loanApplication')}
                <div className="field">
                  <label>SLA <Hint text="SLA gắn task (sla:reference)." /></label>
                  <SlaDefinitionPicker identity={identity}
                    value={selectedNode.props.slaKey}
                    onChange={(slaKey) => patchNode({ slaKey })} />
                </div>
              </>}
              {selectedNode.type === 'processTask' && field('Process',
                'BPMN process key.', selectedNode.props.processKey,
                (v) => patchNode({ processKey: v }), 'loanApproval')}
              {selectedNode.type === 'caseTask' && <>
                {field('Case key', 'CMMN case key của case con.',
                  selectedNode.props.caseKey,
                  (v) => patchNode({ caseKey: v }))}
                {flag('Wait for child case',
                  'Blocking: chờ case con hoàn thành.',
                  selectedNode.props.waitForChild
                    ?? selectedNode.props.blocking !== false,
                  (v) => patchLifecycle({ waitForChild: v }))}
              </>}
              {selectedNode.type === 'decisionTask' && <>
                {field('Decision', 'DMN decision key.',
                  selectedNode.props.decisionKey,
                  (v) => patchNode({
                    decisionKey: v,
                    decisionServiceKey: v ? undefined
                      : selectedNode.props.decisionServiceKey,
                  }), 'loanDecision')}
                {field('Decision service', 'Thay decision table.',
                  selectedNode.props.decisionServiceKey,
                  (v) => patchNode({
                    decisionServiceKey: v,
                    decisionKey: v ? undefined
                      : selectedNode.props.decisionKey,
                  }), 'loanDecisionService')}
              </>}
              {selectedNode.type === 'serviceTask' && <>
                {field('Notification', 'Notification model key.',
                  selectedNode.props.notificationKey,
                  (v) => patchNode({ notificationKey: v }),
                  'loanTaskNotification')}
                {field('Custom event', 'Entry custom cần raise.',
                  selectedNode.props.customEventKey,
                  (v) => patchNode({ customEventKey: v }), 'loanReminder')}
                {field('Delegate', 'flowable:delegateExpression, vd ${myDelegate}. Trống + có Service thì dùng serviceRegistryTask.',
                  selectedNode.props.delegateExpression,
                  (v) => patchNode({ delegateExpression: v }), '${myDelegate}')}
                {field('Class', 'flowable:class — FQCN PlanItemJavaDelegate.',
                  selectedNode.props.className,
                  (v) => patchNode({ className: v }))}
                {field('Expression', 'flowable:expression.',
                  selectedNode.props.expression,
                  (v) => patchNode({ expression: v }))}
              </>}
              {selectedNode.type === 'scriptTask' && <>
                {field('Script format', 'groovy/javascript/...',
                  selectedNode.props.scriptFormat,
                  (v) => patchNode({ scriptFormat: v }), 'groovy')}
                <div className="field">
                  <label>Script <Hint text="Nội dung script chạy khi task active." /></label>
                  <textarea rows={4} aria-label="Script"
                    value={selectedNode.props.script ?? ''}
                    onChange={(e) => patchNode({ script: e.target.value })} />
                </div>
              </>}
              {selectedNode.type === 'httpTask' && <>
                <div className="field">
                  <label>Method <Hint text="HTTP method của request." /></label>
                  <select value={selectedNode.props.httpMethod ?? 'GET'}
                    aria-label="HTTP method"
                    onChange={(e) => patchNode({ httpMethod: e.target.value })}>
                    {['GET', 'POST', 'PUT', 'DELETE', 'PATCH'].map((m) => (
                      <option key={m} value={m}>{m}</option>
                    ))}
                  </select>
                </div>
                {field('URL', 'URL request, có thể chứa ${biến}.',
                  selectedNode.props.httpUrl,
                  (v) => patchNode({ httpUrl: v }), 'https://…')}
                {field('Headers', 'Mỗi dòng "Name: value".',
                  selectedNode.props.httpHeaders,
                  (v) => patchNode({ httpHeaders: v }))}
                {field('Body', 'Request body, có thể chứa ${biến}.',
                  selectedNode.props.httpBody,
                  (v) => patchNode({ httpBody: v }))}
              </>}
              {selectedNode.type === 'signalEventListener'
                && field('Signal', 'Tên signal chờ (flowable:signalRef).',
                  selectedNode.props.signalRef,
                  (v) => patchNode({ signalRef: v }))}
              {selectedNode.type === 'variableEventListener' && <>
                {field('Variable', 'Tên biến theo dõi thay đổi.',
                  selectedNode.props.variableName,
                  (v) => patchNode({ variableName: v }))}
                <div className="field">
                  <label>Change type <Hint text="Loại thay đổi kích hoạt listener." /></label>
                  <select value={selectedNode.props.variableChangeType ?? ''}
                    aria-label="Variable change type"
                    onChange={(e) => patchNode({
                      variableChangeType: e.target.value || undefined,
                    })}>
                    <option value="">Mọi thay đổi</option>
                    <option value="create">Create only</option>
                    <option value="update">Update only</option>
                    <option value="createAndUpdate">Create and update</option>
                  </select>
                </div>
              </>}
              {selectedNode.type === 'genericEventListener' && <>
                {field('Channel', 'Inbound channel key (Event Registry).',
                  selectedNode.props.channelKey,
                  (v) => patchNode({ channelKey: v }))}
                {field('Correlation', 'name=${expr}; a=${b} — khớp payload event với biến case.',
                  selectedNode.props.correlation,
                  (v) => patchNode({ correlation: v }), 'loanId=${loanId}')}
                {field('Mapping out', 'source=target; a=b — payload event vào biến case.',
                  selectedNode.props.mappingOut,
                  (v) => patchNode({ mappingOut: v }))}
              </>}
              {selectedNode.type === 'caseFileItem' && <>
                {field('Definition type', 'definitionType của case file item definition.',
                  selectedNode.props.definitionType,
                  (v) => patchNode({ definitionType: v }))}
                <div className="field">
                  <label>Multiplicity <Hint text="Số lượng item (OMG). Engine OSS không chạy case file — deploy bị chặn." /></label>
                  <select value={selectedNode.props.multiplicity ?? 'ExactlyOne'}
                    aria-label="Multiplicity"
                    onChange={(e) => patchNode({ multiplicity: e.target.value })}>
                    {['ExactlyOne', 'ZeroOrOne', 'ZeroOrMore', 'OneOrMore',
                      'Unspecified'].map((m) => (
                      <option key={m} value={m}>{m}</option>
                    ))}
                  </select>
                </div>
              </>}
              {['processTask', 'caseTask', 'decisionTask'].includes(selectedNode.type) && <>
                {field(selectedNode.type === 'caseTask' ? 'Data in' : 'Mapping in',
                  'source=target; a=b.',
                  selectedNode.props.mappingIn, (v) => patchNode({ mappingIn: v }))}
                {field(selectedNode.type === 'caseTask' ? 'Data out' : 'Mapping out',
                  'source=target; a=b.',
                  selectedNode.props.mappingOut, (v) => patchNode({ mappingOut: v }))}
              </>}
              {field('Service', 'Service Registry key.', selectedNode.props.serviceKey,
                (v) => patchNode({ serviceKey: v }))}
              {field('Event', 'Event Registry key.', selectedNode.props.eventKey,
                (v) => patchNode({ eventKey: v }))}
              {field('Data', 'Data Object key.', selectedNode.props.dataObjectKey,
                (v) => patchNode({ dataObjectKey: v }))}
              {selectedNode.type === 'timerEvent' && <>
                {field('Timer', 'ISO-8601 duration, vd PT4H.',
                  selectedNode.props.timerDuration,
                  (v) => patchNode({ timerDuration: v }), 'PT4H')}
                {field('Timer cycle', 'Chu kỳ lặp ISO-8601, vd R3/PT1H (lưu sr:reference).',
                  selectedNode.props.timerCycle,
                  (v) => patchNode({ timerCycle: v }), 'R3/PT1H')}
              </>}
              {(selectedNode.type === 'stage' || selectedNode.type === 'planFragment') && <>
                {field('Completion', 'Điều kiện hoàn thành, vd ${approved}.',
                  selectedNode.props.completionCondition,
                  (v) => patchNode({ completionCondition: v }))}
                {flag('Auto complete', 'Stage tự hoàn thành khi hết item bắt buộc.',
                  selectedNode.props.autoComplete, (v) => patchNode({ autoComplete: v }))}
              </>}
              {['humanTask', 'task', 'serviceTask', 'scriptTask', 'httpTask',
                'processTask', 'caseTask', 'decisionTask']
                .includes(selectedNode.type)
                && flag('Blocking', 'Blocking: stage chờ task xong. Bỏ chọn = non-blocking (∥).',
                  selectedNode.props.blocking ?? true,
                  (v) => patchNode({ blocking: v }))}
              {flag('Repeatable', 'Lặp lại được.', selectedNode.props.repeatable,
                (v) => patchNode({ repeatable: v }))}
              {flag('Required', 'Bắt buộc hoàn thành.', selectedNode.props.required,
                (v) => patchNode({ required: v }))}
              {flag('Manual activation', 'Kích hoạt thủ công.',
                selectedNode.props.manualActivation,
                (v) => patchNode({ manualActivation: v }))}
              {field('Completion-neutral',
                'Điều kiện ${...}: đúng thì item không chặn stage/case hoàn thành (completionNeutralRule).',
                selectedNode.props.completionNeutralRule,
                (v) => patchNode({ completionNeutralRule: v }), '${optional}')}
              {flag('Discretionary', 'Item tùy chọn trong planning table.',
                selectedNode.props.discretionary,
                (v) => patchNode({ discretionary: v }))}
              {field('Security policy', 'Security policy key áp cho item.',
                selectedNode.props.securityPolicyKey,
                (v) => patchNode({ securityPolicyKey: v }))}
              {field('Sequence', 'Sequence key đánh số.',
                selectedNode.props.sequenceKey,
                (v) => patchNode({ sequenceKey: v }))}
              {field('Business status', 'Trạng thái nghiệp vụ khi item chạy/xong.',
                selectedNode.props.businessStatus,
                (v) => patchNode({ businessStatus: v }))}
              {field('Case view page', 'Page key hiển thị case view.',
                selectedNode.props.caseViewPageKey,
                (v) => patchNode({ caseViewPageKey: v }))}
              {field('Category', 'Phân loại item.', selectedNode.props.category,
                (v) => patchNode({ category: v }))}
              {selectedNode.props.discretionary && (<>
                {field('Applicability',
                  'Điều kiện ${...} để item hiện/áp dụng được trong planning table (applicabilityRule).',
                  selectedNode.props.applicabilityRule,
                  (v) => patchNode({ applicabilityRule: v }), '${amount > 1000}')}
                <div className="field">
                  <label>Planning table <Hint text="Stage hoặc human task chứa discretionary item này." /></label>
                  <select value={selectedNode.props.discretionaryParentId ?? ''}
                    aria-label="Planning table owner"
                    onChange={(e) => patchNode({
                      discretionaryParentId: e.target.value || undefined,
                    })}>
                    <option value="">Stage bao gần nhất</option>
                    {graph.nodes
                      .filter((n) => (n.type === 'stage' || n.type === 'humanTask')
                        && n.id !== selectedNode.id)
                      .map((n) => (
                        <option key={n.id} value={n.id}>
                          {n.label} ({n.type})
                        </option>
                      ))}
                  </select>
                </div>
                {field('Planning group',
                  'Nhóm planning table lồng (planningTableId); trống = nằm trực tiếp trong table của owner.',
                  selectedNode.props.planningTableId,
                  (v) => patchNode({ planningTableId: v || undefined }),
                  'vd: docsGroup')}
                {field('Group parent',
                  'Parent của nhóm: planning group cha hoặc id stage/human task owner; trống = cấp đầu.',
                  selectedNode.props.planningTableParentId,
                  (v) => patchNode({ planningTableParentId: v || undefined }),
                  'vd: reviewStage')}
              </>)}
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
            <>
              <div className="bpmn-properties-title">
                <span>Case</span><code>{key}</code>
              </div>
              {field('Security policy', 'Security policy key của case.',
                graph.caseProps?.securityPolicyKey,
                (v) => patchCase({ securityPolicyKey: v }))}
              <div className="field">
                <SecurityPolicyEditor
                  identity={identity}
                  value={graph.caseProps?.securityPolicyRules}
                  caseRoles={parseCaseRoles(graph.caseProps?.caseRoles)
                    .map((role) => role.name)}
                  onChange={(securityPolicyRules) => {
                    patchCase({ securityPolicyRules });
                    void syncSecurityPolicy(identity,
                      graph.caseProps?.securityPolicyKey,
                      securityPolicyRules);
                  }}
                />
              </div>
              {field('Sequence', 'Sequence key đánh số case.',
                graph.caseProps?.sequenceKey,
                (v) => patchCase({ sequenceKey: v }))}
              {field('Sequence variable', 'Biến nhận số đã format.',
                graph.caseProps?.sequenceVariable,
                (v) => patchCase({ sequenceVariable: v }))}
              {field('Business status', 'Trạng thái nghiệp vụ mặc định.',
                graph.caseProps?.businessStatus,
                (v) => patchCase({ businessStatus: v }))}
              {field('Case view page', 'Page key hiển thị case view.',
                graph.caseProps?.caseViewPageKey,
                (v) => patchCase({ caseViewPageKey: v }))}
              {field('Initiator', 'Biến lưu người khởi tạo, vd initiator.',
                graph.caseProps?.initiator,
                (v) => patchCase({ initiator: v }), 'initiator')}
              {field('Candidate starters', 'Group được start case, cách nhau dấu phẩy.',
                graph.caseProps?.candidateStarterGroups,
                (v) => patchCase({ candidateStarterGroups: v }))}
              {field('Case roles',
                'role:group1,group2; role2 — XML cmmn:caseRoles/role, group giữ ở sr:reference.',
                graph.caseProps?.caseRoles,
                (v) => patchCase({ caseRoles: v }),
                'reviewer:loan-reviewers; approver')}
              {field('Category', 'Phân loại case.', graph.caseProps?.category,
                (v) => patchCase({ category: v }))}
              {flag('Documents on root only',
                'Tài liệu của case con/task gắn vào root case; root hiện ở con.',
                graph.caseProps?.documentsOnlyOnRootInstance === true
                  || String(graph.caseProps?.documentsOnlyOnRootInstance) === 'true',
                (v) => patchCase({ documentsOnlyOnRootInstance: v || undefined }))}
              {field('Document folder path',
                'Thư mục con cho file upload, vd Hồ sơ/Gốc.',
                graph.caseProps?.documentFolderPath,
                (v) => patchCase({ documentFolderPath: v }), 'Hồ sơ/Gốc')}
              {field('Documentation', 'Mô tả case.',
                graph.caseProps?.documentation,
                (v) => patchCase({ documentation: v }))}
              <div className="field">
                <label>Data contract <Hint text="Mỗi dòng name:type, * cuối = bắt buộc. Vd approved:boolean*" /></label>
                <textarea rows={4} aria-label="Data contract"
                  value={formatDataContract(graph.variables)}
                  onChange={(e) => {
                    const variables = parseDataContract(e.target.value);
                    setGraph({
                      ...graphRef.current,
                      variables: variables.length ? variables : undefined,
                    });
                  }} />
              </div>
              <div className="bpmn-properties-title">Where-used</div>
              {whereUsed.length === 0 && <p className="muted">—</p>}
              <div className="bpmn-where-used" aria-label="Where used">
                {whereUsed.map((item) => (
                  <button key={`${item.kind}-${item.key}`} type="button"
                    title={item.nodeIds.length
                      ? `${item.kind}: ${item.key} (${item.nodeIds.length})`
                      : `${item.kind}: ${item.key} (case)`}
                    disabled={item.nodeIds.length === 0}
                    onClick={() => item.nodeIds[0]
                      && editorRef.current?.focusDiffElement(item.nodeIds[0])}>
                    {item.kind}:{item.key}
                    {item.nodeIds.length ? ` ·${item.nodeIds.length}` : ''}
                  </button>
                ))}
              </div>
              <p className="muted">
                <LayoutOutlined aria-hidden /> Chọn element/sentry
              </p>
            </>
          )}
        </aside>
      </div>
      {showSim && (
        <div className="modeling-run-panel" aria-label="Case simulation">
          <div className="bpmn-sim-controls">
            <IconBtn label="Step simulation"
              onClick={() => simRef.current && applySim(simRef.current.step())}>
              <StepForwardOutlined /></IconBtn>
            <IconBtn label={simPlaying ? 'Pause simulation' : 'Play simulation'}
              active={simPlaying}
              onClick={() => setSimPlaying((v) => !v)}>
              {simPlaying ? <PauseCircleOutlined /> : <PlayCircleOutlined />}
            </IconBtn>
            <IconBtn label="Reset simulation" onClick={resetSim}>
              <ReloadOutlined /></IconBtn>
            <span className="badge">
              step {simState?.stepCount ?? 0}
              {simState?.done ? ' · done' : ''}
            </span>
            {(['available', 'active', 'completed', 'terminated'] as const)
              .map((status) => (
                <span key={status} className="badge">
                  {status} {Object.values(simState?.status || {})
                    .filter((v) => v === status).length}
                </span>
              ))}
            <Hint text="Click user/timer event trên canvas để trigger; item available click để plan/start; sentry condition xét biến dưới." />
          </div>
          <div className="field">
            <label>Variables <Hint text="JSON biến case cho sentry condition/completion." /></label>
            <textarea value={variablesText} aria-label="Simulation variables JSON"
              rows={3}
              onChange={(e) => {
                setVariablesText(e.target.value);
                try {
                  const variables = parseVariables(e.target.value);
                  if (simRef.current) {
                    applySim(simRef.current.setVariables(variables));
                  }
                } catch { /* JSON chưa hợp lệ: giữ biến cũ */ }
              }} />
          </div>
          {simState && graph.nodes.some(
            (n) => simState.status[n.id] === 'available') && (
            <div className="bpmn-sim-choices" aria-label="Trigger available">
              {graph.nodes
                .filter((n) => simState.status[n.id] === 'available')
                .map((node) => (
                  <button key={node.id} type="button"
                    className="btn secondary builder-mini"
                    onClick={() => simRef.current
                      && applySim(simRef.current.trigger(node.id))}>
                    {node.type === 'timerEvent' ? '◷' : '○'} {node.label}
                  </button>
                ))}
            </div>
          )}
          {simState && simState.log.length > 0 && (
            <ol className="bpmn-sim-log" aria-label="Simulation log">
              {simState.log.map((entry, index) => (
                <li key={index}>
                  <button type="button" className="bpmn-problem-link"
                    disabled={!entry.nodeId}
                    onClick={() => entry.nodeId
                      && editorRef.current?.focusDiffElement(entry.nodeId)}>
                    {entry.label}: {entry.note}
                  </button>
                </li>
              ))}
            </ol>
          )}
        </div>
      )}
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
