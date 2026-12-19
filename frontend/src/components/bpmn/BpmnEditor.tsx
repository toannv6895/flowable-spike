import { useEffect, useMemo, useRef, useState } from 'react';
import {
  AlignCenterOutlined, AlignLeftOutlined, AlignRightOutlined,
  CheckCircleOutlined, CloseOutlined, ColumnWidthOutlined, DeleteOutlined,
  DownloadOutlined,
  ExpandOutlined, LayoutOutlined, PauseCircleOutlined, PlayCircleOutlined,
  EditOutlined, MinusOutlined, PlusOutlined, RedoOutlined, RocketOutlined,
  SaveOutlined, SearchOutlined, SwapOutlined,
  SelectOutlined, StepForwardOutlined, UndoOutlined, UploadOutlined,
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
  Hint, IconBtn, StatusDot, toastActionError, toastSuccess,
  toastWarning, useToastNotice,
} from '../ui';
import { usePublishEditorVersion } from '../editorVersion';
import { registerSaveHandler } from '../saveAll';
import {
  CanvasXmlToggle, ModelingEditMode, ModelingLockButton, ModelingPalette,
  XmlCodeEditor,
  describeError, downloadText, parseVariables, readFileText,
} from '../modelingShared';
import {
  BPMN_ACTIVITY_TYPES, BPMN_CHOREOGRAPHY_TYPES, BPMN_CONVERSATION_TYPES,
  BPMN_NODE_TYPES, BPMN_PALETTE_GROUPS, BpmnGraph,
  BpmnNode, BpmnNodeProps, BpmnNodeType, defaultBpmnGraph, isBoundary,
  nodeSize, normalizeBpmnGraph,
} from './model';
import {
  bpmnGraphDiff, bpmnGraphToXml, bpmnLocalProblemItems, bpmnWhereUsed,
  bpmnXmlToGraph,
} from './xml';
import { BpmnCanvasEditor, BpmnSelection, createBpmnEditor } from './diagram';
import { BpmnSimulation, SimState } from './simulation';
import {
  AssignmentTargetPicker, AuthorityFields,
} from '../assignment/AssignmentTargetPicker';
import {
  bpmnAssignmentPatch, effectiveAssignmentTarget,
} from '../assignment/assignmentTarget';
import {
  GenerateDocumentFields,
} from '../documents/GenerateDocumentFields';
import { SlaDefinitionPicker } from '../sla/SlaDefinitionPicker';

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
  adHocSubProcess: '~',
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
  signalStart: '△',
  signalCatch: '△',
  signalThrow: '▲',
  boundarySignal: '△',
  escalationStart: '⌃',
  boundaryEscalation: '⌃',
  escalationThrow: '⌃',
  conditionalStart: '≣',
  conditionalCatch: '≣',
  boundaryConditional: '≣',
  linkCatch: '⇥',
  linkThrow: '⇤',
  complexGateway: '✳',
  dataStore: '◍',
  dataInput: '⤵',
  dataOutput: '⤴',
  group: '▢',
  task: '□',
  businessRuleTask: '▤',
  boundaryCancel: '⊗',
  cancelEnd: '⊗',
  multipleStart: '⬠',
  multipleCatch: '⬠',
  parallelMultipleCatch: '⬟',
  multipleBoundary: '⬠',
  choreographyTask: '⇄',
  subChoreography: '▩',
  callChoreography: '⇆',
  conversation: '⬡',
  subConversation: '⬢',
  callConversation: '⬡',
};


/** Diff chi tiết hai graph: node/edge add-remove-change kèm field đổi. */
export interface BpmnDiffItem {
  kind: 'add' | 'remove' | 'change'; label: string; nodeId?: string;
  ghost?: { id: string; label: string; type: BpmnNodeType;
    x: number; y: number; w?: number; h?: number };
}

function detailedGraphDiff(
  before: BpmnGraph, after: BpmnGraph,
): BpmnDiffItem[] {
  const items: BpmnDiffItem[] = [];
  const beforeNodes = new Map(before.nodes.map((n) => [n.id, n]));
  const afterNodes = new Map(after.nodes.map((n) => [n.id, n]));
  const changedFields = (a: object, b: object): string[] => {
    const keys = new Set([...Object.keys(a), ...Object.keys(b)]);
    return [...keys].filter((k) => JSON.stringify(
      (a as Record<string, unknown>)[k],
    ) !== JSON.stringify((b as Record<string, unknown>)[k]));
  };
  for (const node of after.nodes) {
    const old = beforeNodes.get(node.id);
    if (!old) {
      items.push({ kind: 'add', label: `${node.label || node.id} (${node.type})`, nodeId: node.id });
    } else if (JSON.stringify(old) !== JSON.stringify(node)) {
      const fields = [
        ...changedFields(
          { label: old.label, type: old.type, x: old.x, y: old.y },
          { label: node.label, type: node.type, x: node.x, y: node.y },
        ),
        ...changedFields(old.props, node.props).map((f) => `props.${f}`),
      ];
      const friendly = fields.map((f) => f === 'x' || f === 'y' ? 'vị trí'
        : f === 'label' ? 'tên' : f.replace(/^props\./, ''));
      items.push({
        kind: 'change',
        label: `${node.label || node.id}: ${[...new Set(friendly)].join(', ') || 'thuộc tính'}`,
        nodeId: node.id,
      });
    }
  }
  for (const node of before.nodes) {
    if (!afterNodes.has(node.id)) {
      items.push({
        kind: 'remove',
        label: `${node.label || node.id} (${node.type})`,
        nodeId: node.id,
        ghost: { id: node.id, label: node.label, type: node.type,
          x: node.x, y: node.y, w: node.w, h: node.h },
      });
    }
  }
  const beforeEdges = new Map(before.edges.map((e) => [e.id, e]));
  const afterEdges = new Map(after.edges.map((e) => [e.id, e]));
  for (const edge of after.edges) {
    const old = beforeEdges.get(edge.id);
    if (!old) {
      items.push({ kind: 'add', label: `flow ${edge.source} → ${edge.target}`, nodeId: edge.id });
    } else if (JSON.stringify(old) !== JSON.stringify(edge)) {
      items.push({
        kind: 'change',
        label: `flow ${edge.source} → ${edge.target}: ${changedFields(old, edge).join(', ')}`,
        nodeId: edge.id,
      });
    }
  }
  for (const edge of before.edges) {
    if (!afterEdges.has(edge.id)) {
      items.push({ kind: 'remove', label: `flow ${edge.source} → ${edge.target}` });
    }
  }
  return items;
}

/**
 * Minimap đúng tọa độ: bounds gồm node (kích thước thật) + bendpoint +
 * viewport hiện tại, viewBox bắt đầu từ min (không ép 0,0), vẽ viewport
 * rectangle, kéo để pan, click nhảy tâm, click node chọn node.
 * Tỉ lệ giữ nguyên (meet) và mapping pointer tính cả letterbox.
 */
function BpmnMinimap({ graph, viewport, selectionId, onSelect, onPan }: {
  graph: BpmnGraph;
  viewport: { x: number; y: number; width: number; height: number } | null;
  selectionId?: string;
  onSelect: (id: string) => void;
  onPan: (centerX: number, centerY: number) => void;
}) {
  const dragRef = useRef<{ startX: number; startY: number; moved: boolean } | null>(null);
  const points: { x: number; y: number }[] = [];
  for (const node of graph.nodes) {
    const size = nodeSize(node);
    points.push({ x: node.x, y: node.y }, { x: node.x + size.w, y: node.y + size.h });
  }
  for (const edge of graph.edges) {
    for (const point of edge.waypoints || []) points.push(point);
  }
  if (viewport) {
    points.push(
      { x: viewport.x, y: viewport.y },
      { x: viewport.x + viewport.width, y: viewport.y + viewport.height },
    );
  }
  if (points.length === 0) return null;
  const pad = 40;
  const minX = Math.min(...points.map((pt) => pt.x)) - pad;
  const minY = Math.min(...points.map((pt) => pt.y)) - pad;
  const maxX = Math.max(...points.map((pt) => pt.x)) + pad;
  const maxY = Math.max(...points.map((pt) => pt.y)) + pad;
  const boundsW = Math.max(maxX - minX, 1);
  const boundsH = Math.max(maxY - minY, 1);

  const toCanvas = (event: React.PointerEvent<SVGSVGElement>) => {
    const rect = event.currentTarget.getBoundingClientRect();
    const scale = Math.min(rect.width / boundsW, rect.height / boundsH);
    const offsetX = (rect.width - boundsW * scale) / 2;
    const offsetY = (rect.height - boundsH * scale) / 2;
    return {
      x: minX + (event.clientX - rect.left - offsetX) / scale,
      y: minY + (event.clientY - rect.top - offsetY) / scale,
    };
  };
  const nodeById = new Map(graph.nodes.map((n) => [n.id, n]));
  const centerOf = (id: string) => {
    const node = nodeById.get(id);
    if (!node) return null;
    const size = nodeSize(node);
    return { x: node.x + size.w / 2, y: node.y + size.h / 2 };
  };
  const sortedNodes = [...graph.nodes].sort((a, b) => {
    const areaA = nodeSize(a).w * nodeSize(a).h;
    const areaB = nodeSize(b).w * nodeSize(b).h;
    return areaB - areaA;
  });

  return (
    <svg className="bpmn-minimap" aria-label="Minimap" role="img"
      viewBox={`${minX} ${minY} ${boundsW} ${boundsH}`}
      preserveAspectRatio="xMidYMid meet"
      onPointerDown={(event) => {
        dragRef.current = { startX: event.clientX, startY: event.clientY, moved: false };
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
            fill="none" stroke="#b7c3cc" strokeWidth={Math.max(boundsW / 160, 2)} />
        );
      })}
      {sortedNodes.map((node) => {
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
          strokeWidth={Math.max(boundsW / 120, 2.5)}
          pointerEvents="none" />
      )}
    </svg>
  );
}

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
  // Version definition hiện một lần ở shell header.
  usePublishEditorVersion(`${model.type}/${model.key}`, version);
  const versionRef = useRef<number | null>(null);
  const [deployedVersion, setDeployedVersion] = useState<number | null>(null);
  const [definitionHasXml, setDefinitionHasXml] = useState(false);
  const [loading, setLoading] = useState(true);
  const [viewport, setViewport] = useState<{
    x: number; y: number; width: number; height: number; scale: number;
  } | null>(null);
  const [lock, setLock] = useState<ModelingLock | null>(null);
  const [lockError, setLockError] = useState<string | null>(null);
  const [serverVersions, setServerVersions] = useState<number[]>([]);
  const [diffA, setDiffA] = useState<number | null>(null);
  const [diffB, setDiffB] = useState<number | null>(null);
  const [serverDiff, setServerDiff] = useState<BpmnDiffItem[] | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [warning, setWarning] = useState<string | null>(null);
  const [problems, setProblems] = useState<ModelingProblem[]>([]);
  const [selection, setSelection] = useState<BpmnSelection | null>(null);
  const [canvasEpoch, setCanvasEpoch] = useState(0);
  const [canUndoRedo, setCanUndoRedo] = useState({ undo: false, redo: false });
  const [showStart, setShowStart] = useState(false);
  const [variablesText, setVariablesText] = useState('{\n  "approved": true\n}');
  const [startResult, setStartResult] = useState<string | null>(null);
  const [showSim, setShowSim] = useState(false);
  const [editMode, setEditMode] = useState<ModelingEditMode>('canvas');
  const [xmlText, setXmlText] = useState('');
  const [xmlBaseline, setXmlBaseline] = useState('');
  const editModeRef = useRef<ModelingEditMode>('canvas');
  editModeRef.current = editMode;
  const xmlTextRef = useRef('');
  xmlTextRef.current = xmlText;
  const [showProblems, setShowProblems] = useState(false);
  const [simState, setSimState] = useState<SimState | null>(null);
  const [simPlaying, setSimPlaying] = useState(false);
  const simRef = useRef<BpmnSimulation | null>(null);

  const canvasRef = useRef<HTMLDivElement>(null);
  const editorRef = useRef<BpmnCanvasEditor | null>(null);
  const fileRef = useRef<HTMLInputElement>(null);
  const identityRef = useRef(identity);
  identityRef.current = identity;
  const graphRef = useRef(graph);
  graphRef.current = graph;
  const lockRef = useRef<ModelingLock | null>(null);
  lockRef.current = lock;
  const initialGraphRef = useRef<BpmnGraph>(graph);
  const reloadLatestRef = useRef<() => Promise<void>>(async () => undefined);

  const snapshot = useMemo(() => JSON.stringify(graph), [graph]);
  const xmlDirty = editMode === 'xml' && xmlText !== xmlBaseline;
  const dirty = savedSnapshot !== snapshot || xmlDirty;
  const localProblemItems = useMemo(() => bpmnLocalProblemItems(graph), [graph]);
  const whereUsed = useMemo(() => bpmnWhereUsed(graph), [graph]);
  const problemCount = localProblemItems.length + problems.length;
  // Banner thường trực -> toast; lock/conflict có nút hành động trong toast.
  useToastNotice(notice, error, 'success', warning);
  const lockToastShown = useRef<string | null>(null);
  useEffect(() => {
    if (lockError && lockToastShown.current !== lockError) {
      lockToastShown.current = lockError;
      toastActionError(lockError, 'Tải bản mới nhất', () => {
        void reloadLatestRef.current();
      });
    }
    if (!lockError) lockToastShown.current = null;
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [lockError]);
  const [search, setSearch] = useState('');
  const [showMinimap, setShowMinimap] = useState(true);
  const [showDiff, setShowDiff] = useState(false);
  const [choreoOnly, setChoreoOnly] = useState(false);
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

  useEffect(() => { versionRef.current = version; }, [version]);

  const missingDefinitionWarning = `Chưa có definition BPMN '${key}' trên server (404)`
    + ' — đang hiển thị graph mặc định chưa lưu. Bấm Save để tạo definition mới.';

  // Load definition theo refKey; 404 -> graph mặc định chưa lưu + warning rõ
  // (không toast success/graph lặng lẽ), Save vẫn tạo mới được.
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
        setWarning(null);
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
          setWarning(missingDefinitionWarning);
          setCanvasEpoch((epoch) => epoch + 1);
        } else {
          setError(describeError(e));
        }
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    // Lock model khi mở editor + danh sách version server cho diff.
    modelingApi.acquireLock(identityRef.current, 'bpmn', key)
      .then((acquired) => { if (!cancelled) { setLock(acquired); setLockError(null); } })
      .catch((e: unknown) => {
        if (cancelled) return;
        setLock(null);
        setLockError(e instanceof FormApiError && e.status === 409
          ? `Model đang bị khóa: ${e.message} Sửa local được nhưng Save sẽ bị chặn.`
          : `Không lấy được lock: ${describeError(e)}`);
        modelingApi.getLock(identityRef.current, 'bpmn', key)
          .then((current) => { if (!cancelled) setLock(current); })
          .catch(() => undefined);
      });
    modelingApi.listVersions(identityRef.current, 'bpmn', key)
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
          : `Không tải được danh sách version BPMN '${key}': ${describeError(e)}`);
      });
    return () => {
      cancelled = true;
      // Nhả lock khi đóng tab/unmount nếu mình đang giữ.
      const held = lockRef.current;
      if (held?.locked && held.owner === (identityRef.current.user || 'anonymous')) {
        void modelingApi.releaseLock(identityRef.current, 'bpmn', key)
          .catch(() => undefined);
      }
    };
  }, [key, identity.tenant]);

  // Heartbeat gia hạn lock mỗi 60s khi mình là owner.
  useEffect(() => {
    if (!lock?.locked || lock.owner !== (identity.user || 'anonymous')) {
      return undefined;
    }
    const timer = window.setInterval(() => {
      modelingApi.acquireLock(identityRef.current, 'bpmn', key)
        .then(setLock)
        .catch((e: unknown) => setLockError(
          `Mất lock: ${describeError(e)}`));
    }, 60000);
    return () => window.clearInterval(timer);
  }, [lock?.locked, lock?.owner, identity.user, key]);

  // Canvas diagram-js: dựng lại khi graph nạp/import xong (canvasEpoch),
  // sửa trên canvas đồng bộ ngược về state qua onChange.
  useEffect(() => {
    if (!canvasRef.current || loading) return undefined;
    const editor = createBpmnEditor(canvasRef.current, initialGraphRef.current, {
      onSelect: setSelection,
      onViewport: setViewport,
      onChange: () => {
        setGraph(editor.getGraph());
        setCanUndoRedo({ undo: editor.canUndo(), redo: editor.canRedo() });
        setNotice(null);
      },
    });
    editorRef.current = editor;
    // Canvas ẩn (mode XML/tab khác): zoomFit với width 0 cho scale NaN.
    if (canvasRef.current.clientWidth > 0) editor.zoomFit();
    setViewport(editor.getViewport());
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

  const hasChoreography = graph.nodes.some(
    (n) => BPMN_CHOREOGRAPHY_TYPES.includes(n.type)
      || BPMN_CONVERSATION_TYPES.includes(n.type),
  );
  useEffect(() => {
    if (!hasChoreography && choreoOnly) setChoreoOnly(false);
    editorRef.current?.setDiagramFilter(
      choreoOnly && hasChoreography ? 'choreography' : 'all',
    );
  }, [choreoOnly, hasChoreography, canvasEpoch, loading]);

  /** Áp XML đang sửa vào graph; lỗi parse ném ra, giữ nguyên mode XML. */
  const applyXml = async (): Promise<BpmnGraph> => {
    if (editModeRef.current !== 'xml') return graphRef.current;
    const parsed = await bpmnXmlToGraph(xmlTextRef.current);
    initialGraphRef.current = parsed;
    graphRef.current = parsed;
    setGraph(parsed);
    setSelection(null);
    setXmlBaseline(xmlTextRef.current);
    setCanvasEpoch((epoch) => epoch + 1);
    return parsed;
  };

  const switchMode = (next: ModelingEditMode) => {
    if (next === editMode) return;
    if (next === 'xml') {
      void run(async () => {
        const xml = await bpmnGraphToXml(graphRef.current, key, model.name);
        setXmlText(xml);
        setXmlBaseline(xml);
        setEditMode('xml');
      });
    } else {
      void run(async () => {
        await applyXml();
        setEditMode('canvas');
        setNotice('Đã áp XML vào canvas.');
      });
    }
  };

  const save = async (): Promise<number> => {
    const current = await applyXml();
    const xml = await bpmnGraphToXml(current, key, model.name);
    try {
      const saved = await modelingApi.saveDefinition(identityRef.current, {
        type: 'bpmn', key, name: model.name, content: current, xml,
        expectedVersion: versionRef.current ?? 0,
      });
      setSavedSnapshot(JSON.stringify(current));
      setWarning(null);
      setDefinitionHasXml(true);
      setVersion(saved.version);
      setServerVersions((versions) => [...new Set([saved.version, ...versions])]
        .sort((a, b) => b - a));
      return saved.version;
    } catch (e) {
      if (e instanceof FormApiError && e.status === 409) {
        // Xung đột version/lock: làm mới trạng thái server để user quyết.
        modelingApi.listVersions(identityRef.current, 'bpmn', key)
          .then((versions) => setServerVersions(
            versions.map((v) => v.version).sort((a, b) => b - a)))
          .catch(() => undefined);
        modelingApi.getLock(identityRef.current, 'bpmn', key)
          .then(setLock).catch(() => undefined);
        throw new Error(
          `Xung đột khi lưu (${e.errorCode}): ${e.message} `
          + 'Mở Diff để so version server, hoặc tải lại bản mới nhất.');
      }
      throw e;
    }
  };

  // Save-all: đăng ký handler cho tab này trong Design shell.
  const saveRef = useRef(save);
  saveRef.current = save;
  const dirtyRef = useRef(dirty);
  dirtyRef.current = dirty;
  useEffect(() => registerSaveHandler(`${model.type}/${model.key}`, {
    label: model.name,
    isDirty: () => dirtyRef.current,
    save: async () => { await saveRef.current(); },
  }), [model.type, model.key, model.name]);

  const toggleLock = () => run(async () => {
    const me = identity.user || 'anonymous';
    if (lock?.locked && lock.owner === me) {
      setLock(await modelingApi.releaseLock(identity, 'bpmn', key));
      setNotice('Đã nhả lock.');
    } else {
      setLock(await modelingApi.acquireLock(identity, 'bpmn', key));
      setLockError(null);
      setNotice('Đã giữ lock model.');
    }
  });

  const reloadLatest = () => run(async () => {
    const definition = await modelingApi.getDefinition(identity, 'bpmn', key);
    const loaded = normalizeBpmnGraph(parseContent(definition.content))
      ?? (definition.xml ? await bpmnXmlToGraph(definition.xml) : null)
      ?? defaultBpmnGraph();
    initialGraphRef.current = loaded;
    setGraph(loaded);
    setSavedSnapshot(JSON.stringify(loaded));
    setVersion(definition.version);
    setWarning(null);
    setSelection(null);
    setCanvasEpoch((epoch) => epoch + 1);
    setNotice(`Đã tải bản mới nhất v${definition.version} (bỏ sửa local).`);
  });
  reloadLatestRef.current = reloadLatest;

  const loadServerDiff = () => run(async () => {
    if (diffA == null || diffB == null) {
      setServerDiff([]);
      return;
    }
    const [a, b] = await Promise.all([
      modelingApi.getVersion(identity, 'bpmn', key, diffA),
      modelingApi.getVersion(identity, 'bpmn', key, diffB),
    ]);
    const graphA = normalizeBpmnGraph(parseContent(a.content));
    const graphB = normalizeBpmnGraph(parseContent(b.content));
    if (!graphA || !graphB) {
      throw new Error('Version server không có graph content để diff.');
    }
    const items = detailedGraphDiff(graphA, graphB);
    setServerDiff(items);
    editorRef.current?.setDiffMarkers(
      items.filter((i) => i.kind === 'add' && i.nodeId).map((i) => i.nodeId as string),
      items.filter((i) => i.kind === 'change' && i.nodeId).map((i) => i.nodeId as string),
      items.flatMap((i) => i.ghost ? [i.ghost] : []),
    );
  });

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
    const current = await applyXml();
    const xml = await bpmnGraphToXml(current, key, model.name);
    const result = await modelingApi.validate(identity, 'bpmn', key, {
      content: current, xml,
    });
    setProblems(result.problems ?? []);
    setShowProblems(true);
    if (result.valid) toastSuccess('Validate OK.');
    else toastWarning(`Validate có ${result.problems?.length ?? 0} problem.`);
  });

  const onStart = () => run(async () => {
    const variables = parseVariables(variablesText);
    if (dirty || deployedVersion == null) await deploy();
    const result = await modelingApi.startBpmn(identity, key, variables);
    setStartResult(JSON.stringify(result, null, 2));
    setNotice(`Đã start ${result.processDefinitionKey}: ${result.processInstanceId}`);
  });

  const onExport = () => run(async () => {
    if (editModeRef.current === 'xml') {
      downloadText(`${key}.bpmn20.xml`, xmlTextRef.current);
      return;
    }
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
      const before = sim.state.stepCount;
      const state = sim.step();
      applySim(state);
      if (state.done || state.awaitingChoice
        || state.stepCount === before) setSimPlaying(false);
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
        <CanvasXmlToggle mode={editMode} onMode={switchMode} />
        <IconBtn label="Undo" disabled={!canUndoRedo.undo || editMode === 'xml'}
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
        {hasChoreography && (
          <IconBtn label="Diagram choreography riêng (lọc choreography/conversation)"
            active={choreoOnly}
            onClick={() => setChoreoOnly((v) => !v)}><SwapOutlined /></IconBtn>
        )}
        <IconBtn label={`Diff bản đã lưu (${diff.length})`} active={showDiff}
          onClick={() => setShowDiff((v) => !v)}><ColumnWidthOutlined /></IconBtn>
        <span className="modeling-toolbar-spacer" />
        <StatusDot dirty={dirty} deployedVersion={deployedVersion} />
        <ModelingLockButton lock={lock} me={identity.user || 'anonymous'}
          disabled={busy || loading} onToggle={() => void toggleLock()} />
        <IconBtn label="Lưu definition" disabled={busy || loading}
          onClick={() => void run(async () => {
            setNotice(`Đã lưu ${key} v${await save()}.`);
          })}><SaveOutlined /></IconBtn>
        <button type="button" className="btn secondary builder-mini"
          disabled={busy || loading} aria-label="Validate"
          onClick={() => void onValidate()}>
          <CheckCircleOutlined aria-hidden /> Validate
          {problemCount > 0 && (
            <span className="problem-badge" aria-label={`${problemCount} problem`}>
              {problemCount}
            </span>
          )}</button>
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

      {showProblems && (localProblemItems.length > 0 || problems.length > 0) && (
        <ul className="modeling-problems" aria-label="Problems">
          <li className="modeling-problems-head">
            <span>Problems ({problemCount})</span>
            <IconBtn label="Đóng problems" onClick={() => setShowProblems(false)}>
              <CloseOutlined /></IconBtn>
          </li>
          {localProblemItems.map((item, index) => (
            <li key={`${item.message}-${index}`} className="warning">
              <button type="button" className="bpmn-problem-link"
                disabled={!item.nodeId}
                onClick={() => item.nodeId
                  && editorRef.current?.focusDiffElement(item.nodeId)}>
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
      {editMode === 'xml' && (
        <XmlCodeEditor value={xmlText} onChange={setXmlText}
          ariaLabel="BPMN XML" />
      )}
      <div className="bpmn-layout"
        style={editMode === 'xml' ? { display: 'none' } : undefined}>
        <ModelingPalette ariaLabel="Palette BPMN"
          dragMime="application/x-bpmn-node"
          hint="Nối flow: chọn node rồi kéo icon nối trên context pad. Boundary kéo thả lên task để gắn."
          groups={BPMN_PALETTE_GROUPS.map((group) => ({
            name: group,
            items: (Object.keys(BPMN_NODE_TYPES) as BpmnNodeType[])
              .filter((type) => BPMN_NODE_TYPES[type].group === group)
              .map((type) => ({
                type, label: BPMN_NODE_TYPES[type].label,
                glyph: PALETTE_GLYPH[type],
              })),
          }))}
          onAdd={(type) => editorRef.current?.addShape(type as BpmnNodeType)} />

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
              {diff.length > 0 && (
                <details className="bpmn-diff-local">
                  <summary>Local ({diff.length})</summary>
                  <div className="bpmn-diff-list" aria-label="Diff bản đã lưu">
                    {diff.map((item, index) => (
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
                </details>
              )}
            </div>
          )}
          {showMinimap && graph.nodes.length > 0 && (
            <BpmnMinimap graph={graph} viewport={viewport}
              selectionId={selection?.id}
              onSelect={(id) => editorRef.current?.selectElement(id)}
              onPan={(x, y) => editorRef.current?.setViewportCenter(x, y)} />
          )}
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
                  <div className="field">
                    <label>Assignee <Hint text="AssignmentTarget: user/group/role/org unit/position/manager/authority/case role/expression. Compile xuống flowable:assignee/candidateGroups." /></label>
                    <AssignmentTargetPicker
                      identity={identity}
                      value={effectiveAssignmentTarget(
                        selectedNode.props.assignmentTarget, selectedNode.props)}
                      onChange={(target) =>
                        patchNode(bpmnAssignmentPatch(target))}
                    />
                    <AuthorityFields
                      value={selectedNode.props}
                      onChange={(patch) => patchNode(patch)}
                    />
                  </div>
                  {propField('Form key', 'Form mở khi làm task (sr:reference formKey).',
                    selectedNode.props.formKey,
                    (formKey) => patchNode({ formKey }), 'vd: loanApplication')}
                  <div className="field">
                    <label>SLA <Hint text="SLA áp cho task (sla:reference)." /></label>
                    <SlaDefinitionPicker identity={identity}
                      value={selectedNode.props.slaKey}
                      onChange={(slaKey) => patchNode({ slaKey })} />
                  </div>
                  {!selectedNode.props.assignmentTarget
                    && !effectiveAssignmentTarget(undefined, selectedNode.props)
                    && (selectedNode.props.candidateUsers
                      || selectedNode.props.candidateGroups) && (<>
                    {propField('Candidate users', 'Legacy: nhiều candidate, cách nhau dấu phẩy.',
                      selectedNode.props.candidateUsers,
                      (candidateUsers) => patchNode({ candidateUsers }))}
                    {propField('Candidate groups', 'Legacy: nhiều candidate, cách nhau dấu phẩy.',
                      selectedNode.props.candidateGroups,
                      (candidateGroups) => patchNode({ candidateGroups }))}
                  </>)}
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
                  {propField('Notification', 'Notification model key.',
                    selectedNode.props.notificationKey,
                    (notificationKey) => patchNode({ notificationKey }),
                    'loanTaskNotification')}
                  {propField('Custom event', 'Entry custom cần raise.',
                    selectedNode.props.customEventKey,
                    (customEventKey) => patchNode({ customEventKey }),
                    'loanReminder')}
                  <GenerateDocumentFields identity={identity}
                    value={selectedNode.props}
                    onChange={(patch) => patchNode({
                      ...patch,
                      automationKind: ('documentTemplateKey' in patch
                        ? patch.documentTemplateKey
                        : selectedNode.props.documentTemplateKey)
                        ? 'generateDocument' : undefined,
                    })} />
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
              {['signalStart', 'signalCatch', 'signalThrow', 'boundarySignal']
                .includes(selectedNode.type) && propField(
                'Signal', 'Tên signal (bpmn:Signal) để broadcast/catch.',
                selectedNode.props.signalName,
                (signalName) => patchNode({ signalName }), 'vd: loanApproved',
              )}
              {['escalationStart', 'boundaryEscalation', 'escalationThrow']
                .includes(selectedNode.type) && propField(
                'Escalation code', 'Mã escalation (bpmn:Escalation).',
                selectedNode.props.escalationCode,
                (escalationCode) => patchNode({ escalationCode }), 'vd: SLA_RISK',
              )}
              {['conditionalStart', 'conditionalCatch', 'boundaryConditional']
                .includes(selectedNode.type) && propField(
                'Condition', 'Điều kiện kích hoạt, vd ${amount > 1000}.',
                selectedNode.props.conditionExpression,
                (conditionExpression) => patchNode({ conditionExpression }),
                '${amount > 1000}',
              )}
              {['linkCatch', 'linkThrow'].includes(selectedNode.type) && propField(
                'Link name', 'Tên link ghép cặp catch/throw trong cùng process.',
                selectedNode.props.linkName,
                (linkName) => patchNode({ linkName }), 'vd: toReview',
              )}
              {isBoundary(selectedNode.type)
                && selectedNode.type !== 'boundaryCancel' && (
                <div className="field">
                  <label>Cancel host <Hint text="Bỏ chọn = non-interrupting boundary (cancelActivity=false)." /></label>
                  <input type="checkbox" aria-label="Cancel host"
                    checked={selectedNode.props.cancelActivity !== false}
                    onChange={(e) => patchNode({ cancelActivity: e.target.checked })} />
                </div>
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
                    'Decision table key, vd loanDecision.',
                    selectedNode.props.decisionKey,
                    (decisionKey) => patchNode({
                      decisionKey,
                      decisionServiceKey: decisionKey
                        ? undefined
                        : selectedNode.props.decisionServiceKey,
                    }), 'loanDecision')}
                  {propField('Decision service', 'Thay decision table.',
                    selectedNode.props.decisionServiceKey,
                    (decisionServiceKey) => patchNode({
                      decisionServiceKey,
                      decisionKey: decisionServiceKey
                        ? undefined : selectedNode.props.decisionKey,
                    }), 'loanDecisionService')}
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
              {selectedNode.type === 'complexGateway' && propField(
                'Activation',
                'Điều kiện kích hoạt join (activationCondition). Engine không execute complex gateway — deploy bị chặn.',
                selectedNode.props.activationCondition,
                (activationCondition) => patchNode({ activationCondition }),
                '${nrOfCompletedInstances >= 2}',
              )}
              {selectedNode.type === 'businessRuleTask' && (
                <>
                  {propField('Rule key',
                    'Cần Drools/KIE, deploy bị chặn nếu không có decision service.',
                    selectedNode.props.decisionKey,
                    (decisionKey) => patchNode({
                      decisionKey,
                      decisionServiceKey: decisionKey
                        ? undefined
                        : selectedNode.props.decisionServiceKey,
                    }), 'vd: loanRules')}
                  {propField('Decision service', 'Thay rule key.',
                    selectedNode.props.decisionServiceKey,
                    (decisionServiceKey) => patchNode({
                      decisionServiceKey,
                      decisionKey: decisionServiceKey
                        ? undefined : selectedNode.props.decisionKey,
                    }), 'loanDecisionService')}
                  {propField('Result var', 'Biến chứa kết quả rule.',
                    selectedNode.props.resultVariable,
                    (resultVariable) => patchNode({ resultVariable }))}
                </>
              )}
              {['dataStore', 'dataInput', 'dataOutput'].includes(selectedNode.type) && (
                <>
                  {propField('Data name', 'Tên biến/kho dữ liệu.',
                    selectedNode.props.dataName,
                    (dataName) => patchNode({ dataName }), 'vd: loanRecord')}
                  {propField('State', 'Trạng thái dữ liệu, vd approved.',
                    selectedNode.props.dataState,
                    (dataState) => patchNode({ dataState }))}
                  {selectedNode.type === 'dataStore' && propField(
                    'Capacity', 'Sức chứa kho (số); rỗng = không giới hạn.',
                    selectedNode.props.capacity,
                    (capacity) => patchNode({ capacity }))}
                  {selectedNode.type === 'dataStore' && propField(
                    'Reference',
                    'DataStore được tham chiếu (dataStoreRef); nhiều reference dùng chung một store. Rỗng = tự sinh.',
                    selectedNode.props.dataReference,
                    (dataReference) => patchNode({ dataReference }),
                    'vd: loanStore')}
                  {propField('Item type',
                    'structureRef của bpmn:ItemDefinition (itemSubjectRef), vd xsd:string, com.acme.Loan.',
                    selectedNode.props.itemSubjectRef,
                    (itemSubjectRef) => patchNode({ itemSubjectRef }),
                    'vd: com.acme.Loan')}
                  <div className="field">
                    <label>Collection <Hint text="isCollection — marker ba vạch ở đáy element." /></label>
                    <input type="checkbox" aria-label="Collection"
                      checked={!!selectedNode.props.isCollection}
                      onChange={(e) => patchNode({ isCollection: e.target.checked })} />
                  </div>
                </>
              )}
              {selectedNode.type === 'group' && propField(
                'Category', 'Tên category của group (bpmn:CategoryValue).',
                selectedNode.props.groupCategory,
                (groupCategory) => patchNode({ groupCategory }), 'vd: Review',
              )}
              {['multipleStart', 'multipleCatch', 'parallelMultipleCatch',
                'multipleBoundary'].includes(selectedNode.type) && (
                <div className="field">
                  <label>Event definitions <Hint text="Mỗi mục kind:value cách nhau ';' — message/timer/signal/error/escalation/conditional. Modeling-only: deploy bị chặn." /></label>
                  <textarea rows={2} aria-label="Event definitions"
                    placeholder="message:loanApproved; timer:PT4H"
                    value={selectedNode.props.eventDefinitions ?? ''}
                    onChange={(e) => patchNode({ eventDefinitions: e.target.value })} />
                </div>
              )}
              {['choreographyTask', 'subChoreography', 'callChoreography']
                .includes(selectedNode.type) && (
                <>
                  {propField('Initiating',
                    'Participant band trên (initiatingParticipantRef). Modeling-only: deploy bị chặn.',
                    selectedNode.props.initiatingParticipantName
                      ?? selectedNode.props.participantName,
                    (initiatingParticipantName) => patchNode({
                      initiatingParticipantName,
                      participantName: initiatingParticipantName,
                    }), 'vd: Customer')}
                  {propField('Non-initiating',
                    'Participant band dưới (participantRef thứ hai).',
                    selectedNode.props.nonInitiatingParticipantName,
                    (nonInitiatingParticipantName) => patchNode({
                      nonInitiatingParticipantName,
                    }), 'vd: Bank')}
                  {selectedNode.type === 'choreographyTask' && propField(
                    'Message',
                    'Tên message trao đổi (messageFlowRef initiating → non-initiating).',
                    selectedNode.props.messageName,
                    (messageName) => patchNode({ messageName }))}
                  {selectedNode.type === 'callChoreography' && propField(
                    'Called', 'Choreography đích được gọi (calledChoreographyRef).',
                    selectedNode.props.calledElement,
                    (calledElement) => patchNode({ calledElement }))}
                  {selectedNode.type === 'subChoreography' && (
                    <div className="field">
                      <label>Expanded</label>
                      <input type="checkbox" aria-label="Expanded"
                        checked={selectedNode.props.expanded !== false}
                        onChange={(e) => patchNode({ expanded: e.target.checked })} />
                    </div>
                  )}
                </>
              )}
              {['conversation', 'subConversation', 'callConversation']
                .includes(selectedNode.type) && (
                <>
                  {propField('Participants',
                    'Participant (tên pool) cách nhau dấu phẩy; nối conversationLink tới pool. Conversation nhóm message exchange trên process executable, deploy compile thành metadata nhóm.',
                    selectedNode.props.participantName,
                    (participantName) => patchNode({ participantName }),
                    'vd: Bank, Customer')}
                  <div className="field">
                    <label>Global conversation <Hint text="bpmn:GlobalConversation thay vì collaboration thường." /></label>
                    <input type="checkbox" aria-label="Global conversation"
                      checked={!!selectedNode.props.globalConversation}
                      onChange={(e) => patchNode({
                        globalConversation: e.target.checked,
                      })} />
                  </div>
                  {selectedNode.type !== 'callConversation' && propField(
                    'Message flows',
                    'Id message flow được nhóm (messageFlowRef), cách nhau dấu phẩy; exchange đã vẽ chạy thật trong process.',
                    selectedNode.props.messageFlowRefs,
                    (messageFlowRefs) => patchNode({ messageFlowRefs }),
                    'vd: mf1, mf2')}
                  {selectedNode.type === 'callConversation' && propField(
                    'Called', 'Collaboration/global conversation đích (calledCollaborationRef).',
                    selectedNode.props.calledElement,
                    (calledElement) => patchNode({ calledElement }))}
                  {selectedNode.type === 'subConversation' && (
                    <div className="field">
                      <label>Expanded</label>
                      <input type="checkbox" aria-label="Expanded"
                        checked={selectedNode.props.expanded !== false}
                        onChange={(e) => patchNode({ expanded: e.target.checked })} />
                    </div>
                  )}
                </>
              )}
              {(selectedNode.type === 'subProcess'
                || selectedNode.type === 'adHocSubProcess') && (
                <div className="field">
                  <label>Expanded <Hint text="Collapsed ẩn node con trên canvas, XML vẫn giữ." /></label>
                  <input type="checkbox" aria-label="Expanded"
                    checked={selectedNode.props.expanded !== false}
                    onChange={(e) => patchNode({ expanded: e.target.checked })} />
                </div>
              )}
              {selectedNode.type === 'adHocSubProcess' && (
                <>
                  <div className="field">
                    <label>Ordering <Hint text="Thứ tự chạy activity ad-hoc (ordering)." /></label>
                    <select aria-label="Ad-hoc ordering"
                      value={selectedNode.props.adHocOrdering || 'parallel'}
                      onChange={(e) => patchNode({
                        adHocOrdering: e.target.value as 'parallel' | 'sequential',
                      })}>
                      <option value="parallel">Parallel</option>
                      <option value="sequential">Sequential</option>
                    </select>
                  </div>
                  {propField('Complete when',
                    'Điều kiện kết thúc ad-hoc (completionCondition), vd ${done}.',
                    selectedNode.props.adHocCompletionCondition,
                    (adHocCompletionCondition) => patchNode({
                      adHocCompletionCondition,
                    }), '${done}')}
                  <div className="field">
                    <label>Cancel remaining <Hint text="Hủy activity còn lại khi completion condition đúng (cancelRemainingInstances)." /></label>
                    <input type="checkbox" aria-label="Cancel remaining instances"
                      checked={selectedNode.props.adHocCancelRemainingInstances !== false}
                      onChange={(e) => patchNode({
                        adHocCancelRemainingInstances: e.target.checked,
                      })} />
                  </div>
                </>
              )}
              {(selectedNode.type === 'sendTask' || selectedNode.type === 'receiveTask')
                && propField('Message', 'Tên message gửi/nhận.',
                  selectedNode.props.messageName,
                  (messageName) => patchNode({ messageName }))}
              {selectedNode.type === 'sendTask' && (
                <>
                  {propField('Notification', 'Notification model key.',
                    selectedNode.props.notificationKey,
                    (notificationKey) => patchNode({ notificationKey }),
                    'loanTaskNotification')}
                  {propField('Custom event', 'Entry custom cần raise.',
                    selectedNode.props.customEventKey,
                    (customEventKey) => patchNode({ customEventKey }),
                    'loanReminder')}
                </>
              )}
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
                  {propField('Reference',
                    'DataObject được tham chiếu (dataObjectRef); nhiều reference dùng chung. Rỗng = tự sinh.',
                    selectedNode.props.dataReference,
                    (dataReference) => patchNode({ dataReference }),
                    'vd: loanData')}
                  {propField('Item type',
                    'structureRef của bpmn:ItemDefinition (itemSubjectRef).',
                    selectedNode.props.itemSubjectRef,
                    (itemSubjectRef) => patchNode({ itemSubjectRef }),
                    'vd: com.acme.Loan')}
                  <div className="field">
                    <label>Collection <Hint text="isCollection — marker ba vạch ở đáy element." /></label>
                    <input type="checkbox" aria-label="Collection"
                      checked={!!selectedNode.props.isCollection}
                      onChange={(e) => patchNode({ isCollection: e.target.checked })} />
                  </div>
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
              {!['pool', 'lane', 'dataObject', 'textAnnotation', 'dataStore',
                'dataInput', 'dataOutput', 'group', 'conversation',
                'subConversation', 'callConversation'].includes(selectedNode.type) && (
                <>
                  <div className="field">
                    <label>Multi-instance <Hint text="Lặp task/subprocess theo collection. Loại trừ standard loop." /></label>
                    <select aria-label="Multi-instance"
                      value={selectedNode.props.multiInstance || 'none'}
                      onChange={(e) => patchNode({
                        multiInstance: e.target.value as BpmnNodeProps['multiInstance'],
                        ...(e.target.value !== 'none'
                          ? { loopType: 'none' as const } : {}),
                      })}>
                      <option value="none">—</option>
                      <option value="parallel">Parallel</option>
                      <option value="sequential">Sequential</option>
                    </select>
                  </div>
                  {BPMN_ACTIVITY_TYPES.includes(selectedNode.type) && (
                    <>
                      <div className="field">
                        <label>Loop <Hint text="Standard loop ↻: lặp activity theo điều kiện/số lần. Loại trừ multi-instance." /></label>
                        <select aria-label="Standard loop"
                          value={selectedNode.props.loopType || 'none'}
                          onChange={(e) => patchNode({
                            loopType: e.target.value as BpmnNodeProps['loopType'],
                            ...(e.target.value === 'standard'
                              ? { multiInstance: 'none' as const } : {}),
                          })}>
                          <option value="none">—</option>
                          <option value="standard">Standard ↻</option>
                        </select>
                      </div>
                      {selectedNode.props.loopType === 'standard' && (
                        <>
                          {propField('Loop condition',
                            'Điều kiện lặp tiếp (loopCondition), vd ${retry < 3}.',
                            selectedNode.props.loopCondition,
                            (loopCondition) => patchNode({ loopCondition }),
                            '${retry < 3}')}
                          {propField('Loop maximum',
                            'Số lần lặp tối đa (loopMaximum, số nguyên dương).',
                            selectedNode.props.loopMaximum,
                            (loopMaximum) => patchNode({ loopMaximum }), '3')}
                          <div className="field">
                            <label>Test before <Hint text="Kiểm tra điều kiện trước lần chạy đầu (testBefore); tắt = chạy ít nhất một lần." /></label>
                            <input type="checkbox" aria-label="Loop test before"
                              checked={!!selectedNode.props.loopTestBefore}
                              onChange={(e) => patchNode({
                                loopTestBefore: e.target.checked,
                              })} />
                          </div>
                        </>
                      )}
                    </>
                  )}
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
              {BPMN_ACTIVITY_TYPES.includes(selectedNode.type) && (
                <>
                  {propField('IO inputs',
                    'ioSpecification dataInput: mỗi mục name[:itemType][[]] cách nhau ";", vd amount:xsd:double; docs:Loan[].',
                    selectedNode.props.ioDataInputs,
                    (ioDataInputs) => patchNode({ ioDataInputs }),
                    'vd: amount:xsd:double')}
                  {propField('IO outputs',
                    'ioSpecification dataOutput: mỗi mục name[:itemType][[]] cách nhau ";".',
                    selectedNode.props.ioDataOutputs,
                    (ioDataOutputs) => patchNode({ ioDataOutputs }),
                    'vd: approved:xsd:boolean')}
                </>
              )}
              {selectedNode.type === 'pool' && (
                <>
                  {propField('Multiplicity min',
                    'participantMultiplicity minimum (số participant tối thiểu).',
                    selectedNode.props.participantMultiplicityMin,
                    (participantMultiplicityMin) => patchNode({
                      participantMultiplicityMin,
                    }), '1')}
                  {propField('Multiplicity max',
                    'participantMultiplicity maximum.',
                    selectedNode.props.participantMultiplicityMax,
                    (participantMultiplicityMax) => patchNode({
                      participantMultiplicityMax,
                    }), '5')}
                  {propField('Interface',
                    'bpmn:Interface participant implement (interfaceRef).',
                    selectedNode.props.interfaceName,
                    (interfaceName) => patchNode({ interfaceName }),
                    'vd: LoanService')}
                  {propField('Operations',
                    'Operation của interface: op(inMessage->outMessage); op2.',
                    selectedNode.props.interfaceOperations,
                    (interfaceOperations) => patchNode({ interfaceOperations }),
                    'vd: approve(loanRequested->loanApproved)')}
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
                      .filter((n) => ['userTask', 'serviceTask', 'scriptTask', 'dmnTask', 'callActivity', 'sendTask', 'receiveTask', 'manualTask', 'task', 'businessRuleTask', 'subProcess', 'adHocSubProcess'].includes(n.type))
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
                {selectedEdge.kind === 'message' ? 'Message' : selectedEdge.kind === 'association' ? 'Association' : selectedEdge.kind === 'conversationLink' ? 'Conversation link' : 'Sequence'}
                <code>{selectedEdge.id}</code>
              </div>
              <p className="muted">
                {selectedEdge.source} → {selectedEdge.target}
                {' · '}bendpoint: {selectedEdge.waypoints?.length ?? 0}
                {' '}<Hint text="Kéo handle tròn trên flow để uốn; kéo handle + giữa đoạn để thêm bendpoint; double-click bendpoint để xóa." />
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
          {simState && simState.triggers.length > 0 && (
            <div className="bpmn-sim-choices" aria-label="Trigger">
              {simState.triggers.map((trigger) => (
                <button key={trigger.nodeId} type="button"
                  className="btn secondary builder-mini"
                  title={trigger.kind === 'boundary'
                    ? 'Boundary event' : trigger.kind === 'timer'
                      ? 'Timer' : 'Catch event'}
                  onClick={() => simRef.current
                    && applySim(simRef.current.trigger(trigger.nodeId))}>
                  {trigger.kind === 'timer' ? '◷'
                    : trigger.kind === 'boundary' ? '⚡' : '◎'}{' '}
                  {trigger.label}
                </button>
              ))}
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
