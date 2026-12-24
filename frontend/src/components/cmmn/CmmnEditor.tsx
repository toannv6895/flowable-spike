import { t as tr } from '../../i18n';
import { DS_TOKENS } from '../../designSystem';
import { Btn, CheckboxField, SelectField, TextAreaField, TextField } from '../../ui';
import { useEffect, useMemo, useRef, useState } from 'react';
import {
  AimOutlined, AlignCenterOutlined, AlignLeftOutlined,
  AlignRightOutlined, ApiOutlined, AuditOutlined, BlockOutlined,
  ClockCircleOutlined,
  CloseOutlined, CodeOutlined, ColumnWidthOutlined, CompassOutlined,
  ContainerOutlined, DatabaseOutlined, DeleteOutlined,
  DeploymentUnitOutlined, DiffOutlined, DownloadOutlined,
  EditOutlined, ExpandOutlined, FlagOutlined, FolderOutlined,
  FormOutlined, LayoutOutlined, MinusOutlined,
  PartitionOutlined, PauseCircleOutlined, PlayCircleOutlined,
  PlusOutlined, ProfileOutlined, RadarChartOutlined, RedoOutlined,
  ReloadOutlined, SaveOutlined, SearchOutlined,
  SelectOutlined, StepForwardOutlined, SwapOutlined, WarningOutlined,
  ThunderboltOutlined, UndoOutlined, UploadOutlined, UserOutlined,
  VerticalAlignMiddleOutlined, ZoomInOutlined, ZoomOutOutlined,
} from '@ant-design/icons';
import { Modal } from 'antd';
import 'diagram-js/assets/diagram-js.css';
import { Identity } from '../../api/types';
import { DesignModel } from '../../api/design';
import {
  isNotFound, modelingApi, ModelingLock, ModelingProblem, parseContent,
} from '../../api/modeling';
import { FormApiError } from '../../formspike/api';
import {
  EditorLoading, Hint, IconBtn, StatusDot, toastSuccess,
  toastSuccessAction, toastWarning, useToastNotice,
} from '../ui';
import { usePublishEditorVersion } from '../editorVersion';
import { registerSaveHandler } from '../saveAll';
import {
  ModelingEditMode, ModelingLockButton, ModelingPalette,
  ToolbarOverflowMenu, ToolbarSeparator, XmlCodeEditor,
  describeError, downloadText, parseVariables, readFileText,
} from '../modelingShared';
import {
  CMMN_NODE_TYPES, CMMN_PALETTE_GROUPS, CmmnCaseProps,
  CmmnGraph, CmmnNode, CmmnNodeProps, CmmnNodeType,
  defaultStandardEvent, formatDataContract, nodeSize, normalizeCmmnGraph,
  parseCaseRoles, parseDataContract, standardEventsFor,
} from './model';
import {
  AssignmentTargetPicker, AuthorityFields,
} from '../assignment/AssignmentTargetPicker';
import { SecurityPolicyEditor } from '../assignment/SecurityPolicyEditor';
import { SlaDefinitionPicker } from '../sla/SlaDefinitionPicker';
import { FormDefinitionPicker } from '../FormDefinitionPicker';
import { Drawer } from 'antd';
import { moveLifecycleStep, moveLifecycleStepToProcess,
  projectLifecycle } from './lifecycle';
import { syncSecurityPolicy } from '../assignment/api';
import {
  cmmnAssignmentPatch, deriveCmmnAssignmentTarget,
  parseAssignmentTarget,
} from '../assignment/assignmentTarget';
import {
  CmmnDiffItem, cmmnDetailedDiff, cmmnGraphForCompare, cmmnGraphToXml,
  cmmnLocalProblemItems, cmmnWhereUsed, cmmnXmlToGraph,
} from './xml';
import {
  CmmnCanvasEditor, CmmnSelection, CmmnViewport, createCmmnEditor,
} from './diagram';
import {
  CmmnSimState, CmmnSimulation, renderSimLogNote,
} from './simulation';
import { LifecycleView } from './LifecycleView';
import { CaseRolesEditor } from './CaseRolesEditor';
import {
  problemNodeId, problemText, serverProblemsNotInLocal,
} from './problemText';
import {
  GenerateDocumentFields,
} from '../documents/GenerateDocumentFields';
import {
  LIFECYCLE_AUTOMATION_DELEGATE, patchLifecycleNode,
} from './lifecycle';

/** Icon palette mot nghia (UI-army round3): antd SVG rieng tung loai. */
const GLYPH: Record<CmmnNodeType, React.ReactNode> = {
  stage: <ContainerOutlined aria-hidden />,
  planFragment: <PartitionOutlined aria-hidden />,
  humanTask: <UserOutlined aria-hidden />,
  processTask: <DeploymentUnitOutlined aria-hidden />,
  caseTask: <BlockOutlined aria-hidden />,
  decisionTask: <FormOutlined aria-hidden />,
  auditTask: <AuditOutlined aria-hidden />,
  userEventListener: <AimOutlined aria-hidden />,
  timerEvent: <ClockCircleOutlined aria-hidden />,
  milestone: <FlagOutlined aria-hidden />,
  task: <ProfileOutlined aria-hidden />,
  serviceTask: <ApiOutlined aria-hidden />,
  scriptTask: <CodeOutlined aria-hidden />,
  httpTask: <SwapOutlined aria-hidden />,
  signalEventListener: <RadarChartOutlined aria-hidden />,
  variableEventListener: <DatabaseOutlined aria-hidden />,
  genericEventListener: <ThunderboltOutlined aria-hidden />,
  caseFileItem: <FolderOutlined aria-hidden />,
};

/** Event listeners wait for a trigger; they never "will run" on start. */
const WAITING_EVENT_TYPES = new Set([
  'userEventListener', 'timerEvent', 'signalEventListener',
  'variableEventListener', 'genericEventListener',
]);

/** Palette search aliases (VI/EN + CMMN synonyms), never displayed. */
const CMMN_PALETTE_ALIASES: Partial<Record<CmmnNodeType, string[]>> = {
  stage: ['giai đoạn', 'stage'],
  planFragment: ['mảnh kế hoạch', 'plan fragment', 'fragment'],
  humanTask: ['việc của người', 'human task', 'user task'],
  milestone: ['mốc', 'milestone'],
  userEventListener: ['sự kiện người dùng', 'user event'],
  timerEvent: ['hẹn giờ', 'timer', 'chờ'],
  caseFileItem: ['mục hồ sơ', 'case file'],
};

function canonical(rawGraph: CmmnGraph): string {
  // Compare-normalized: canvas round-trip defaults must not read as
  // unsaved changes when merely switching Lifecycle -> Diagram.
  const graph = cmmnGraphForCompare(rawGraph);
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
    <svg className="bpmn-minimap" data-region="cmmn.minimap" aria-label={tr('common.minimap')} role="img"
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
            fill="none" stroke={DS_TOKENS.color.diagramEdge}
            strokeWidth={Math.max(boundsW / 160, 2)} />
        );
      })}
      {sorted.map((node) => {
        const size = nodeSize(node);
        return (
          <rect key={node.id} data-node-id={node.id}
            x={node.x} y={node.y} width={size.w} height={size.h}
            rx={Math.min(8, size.h / 4)}
            fill={selectionId === node.id
              ? DS_TOKENS.color.primary : DS_TOKENS.color.diagramNode}
            stroke={DS_TOKENS.color.diagramNodeStroke} strokeWidth={Math.max(boundsW / 220, 1.5)}
            onClick={() => onSelect(node.id)}>
            <title>{node.label}</title>
          </rect>
        );
      })}
      {viewport && (
        <rect className="bpmn-minimap-viewport" aria-label={tr('common.viewport')}
          x={viewport.x} y={viewport.y}
          width={viewport.width} height={viewport.height}
          fill={DS_TOKENS.color.primaryTint08} stroke={DS_TOKENS.color.primary}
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
  const [graph, setGraph] = useState<CmmnGraph>({ nodes: [], edges: [] });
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
  // Selection shared across Lifecycle/Diagram: switching mode keeps
  // the element the modeller was looking at (panel never resets to
  // an empty Case panel).
  const [lifecycleSelectedId, setLifecycleSelectedId] =
    useState<string | null>(null);
  const pendingCanvasSelect = useRef<string | null>(null);
  const [epoch, setEpoch] = useState(0);
  const [undoRedo, setUndoRedo] = useState({ undo: false, redo: false });
  const lifecycleHistory = useRef<{ past: CmmnGraph[]; future: CmmnGraph[] }>(
    { past: [], future: [] });
  const [lifecycleUndo, setLifecycleUndo] = useState({ undo: false, redo: false });
  const applyLifecycleGraph = (next: CmmnGraph) => {
    lifecycleHistory.current.past.push(graphRef.current);
    if (lifecycleHistory.current.past.length > 50) {
      lifecycleHistory.current.past.shift();
    }
    lifecycleHistory.current.future = [];
    graphRef.current = next; setGraph(next);
    setLifecycleUndo({ undo: true, redo: false });
  };
  const lifecycleUndoRedo = (direction: 'undo' | 'redo') => {
    const history = lifecycleHistory.current;
    const target = direction === 'undo' ? history.past.pop() : history.future.pop();
    if (!target) return;
    if (direction === 'undo') history.future.push(graphRef.current);
    else history.past.push(graphRef.current);
    graphRef.current = target; initialRef.current = target; setGraph(target);
    setLifecycleUndo({
      undo: history.past.length > 0, redo: history.future.length > 0,
    });
  };
  const [mode, setMode] = useState<'lifecycle' | ModelingEditMode>('lifecycle');
  const [xmlText, setXmlText] = useState('');
  const [xmlBaseline, setXmlBaseline] = useState('');
  const [lock, setLock] = useState<ModelingLock | null>(null);
  const [showStart, setShowStart] = useState(false);
  const [variablesError, setVariablesError] = useState<string | null>(null);
  const [variablesText, setVariablesText] = useState('{}');
  const [startResult, setStartResult] = useState<string | null>(null);
  const [search, setSearch] = useState('');
  const [viewport, setViewport] = useState<CmmnViewport | null>(null);
  const [showMinimap, setShowMinimap] = useState(false);
  const minimapDecided = useRef(false);
  useEffect(() => {
    if (minimapDecided.current || graph.nodes.length === 0) return;
    minimapDecided.current = true;
    if (graph.nodes.length > 12) setShowMinimap(true);
  }, [graph.nodes.length]);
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
  // Local + server can report the same issue twice (empty stage,
  // applicability…): one line per distinct message.
  const dedupedProblems = useMemo(
    () => serverProblemsNotInLocal(
      localProblems.map((item) => item.message), problems, graph),
    [localProblems, problems, graph]);
  const problemCount = localProblems.length + dedupedProblems.length;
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
    const plain = (value: string) => value.toLowerCase()
      .normalize('NFD').replace(/[\u0300-\u036f]/g, '');
    const needle = plain(query);
    return graph.nodes.filter((n) => plain(n.label).includes(needle)
      || plain(n.id).includes(needle)
      || plain(n.type.replace(/([a-z])([A-Z])/g, '$1 $2')).includes(needle)
      || plain(CMMN_NODE_TYPES[n.type].label).includes(needle)
      || Object.values(n.props).some((v) => typeof v === 'string'
        && plain(v).includes(needle))).slice(0, 8);
  }, [graph, search]);
  useToastNotice(notice, error, 'success', warning);
  useEffect(() => { onDirtyChange?.(dirty); }, [dirty, onDirtyChange]);
  // Unsaved changes must not vanish silently on reload/tab close:
  // warn only while dirty (removed as soon as saved).
  useEffect(() => {
    if (!dirty || loading) return undefined;
    const onBeforeUnload = (event: BeforeUnloadEvent) => {
      event.preventDefault();
      event.returnValue = '';
    };
    window.addEventListener('beforeunload', onBeforeUnload);
    return () => window.removeEventListener('beforeunload', onBeforeUnload);
  }, [dirty, loading]);
  // Server problems describe the graph at validate time; editing the
  // graph makes them stale (badge/toast would disagree with the
  // panel), so drop them and let local problems speak until the
  // next validate.
  const validatedSnapshot = useRef<string | null>(null);
  useEffect(() => {
    if (validatedSnapshot.current !== null
      && validatedSnapshot.current !== snapshot) {
      validatedSnapshot.current = null;
      setProblems([]);
    }
  }, [snapshot]);
  // Esc closes the problems panel like every other popup.
  useEffect(() => {
    if (!showProblems) return undefined;
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') setShowProblems(false);
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [showProblems]);


  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    modelingApi.getDefinition(identityRef.current, 'cmmn', key)
      .then(async (definition) => {
        const loaded = normalizeCmmnGraph(parseContent(definition.content))
          ?? (definition.xml ? await cmmnXmlToGraph(definition.xml) : null)
          ?? { nodes: [], edges: [] };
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
          const fallback: CmmnGraph = { nodes: [], edges: [] };
          initialRef.current = fallback; setGraph(fallback);
          // A brand-new model has no definition yet: open quietly
          // on the empty state, no error/warning toast stack.
          setSavedSnapshot(null); setVersion(null);
          setWarning(null);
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
        // 404 versions = brand-new model, same quiet empty state;
        // other failures still surface once, in plain language.
        if (!isNotFound(e)) {
          setWarning(tr('cmmn.couldNotLoadCMMNVersionList',
            [key, describeError(e)]));
        }
      });
    modelingApi.acquireLock(identityRef.current, 'cmmn', key)
      .then((v) => { if (!cancelled) setLock(v); })
      .catch((e: unknown) => {
        // Lock on a not-yet-saved model 404s: that is the new-model
        // path, not an error to toast over the empty state.
        if (cancelled || isNotFound(e)) return;
        setError(e instanceof FormApiError && e.status === 409
          ? tr('cmmn.modelIsLocked', [e.message]) : describeError(e));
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
      onSelect: (next) => {
        setSelection(next);
        if (next?.kind === 'node') setLifecycleSelectedId(next.id);
      },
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
    if (pendingCanvasSelect.current) {
      editor.selectElement(pendingCanvasSelect.current);
      pendingCanvasSelect.current = null;
    }
    if (canvasRef.current.clientWidth > 0) editor.zoomFit();
    setViewport(editor.getViewport());
    let hidden = canvasRef.current.clientWidth === 0;
    let lastWidth = canvasRef.current.clientWidth;
    let lastHeight = canvasRef.current.clientHeight;
    let fitTimer = 0;
    const scheduleFit = () => {
      window.clearTimeout(fitTimer);
      fitTimer = window.setTimeout(() => editor.zoomFit(), 120);
    };
    // Layout (palette strip/toolbar/panel) can settle after the first
    // frame, especially on mobile: fit once more against the final
    // canvas box so the diagram is centred, not stranded at the bottom
    // under a band of empty dotted canvas (wave1b ui-1).
    if (!hidden) scheduleFit();
    const observer = new ResizeObserver(() => {
      const width = canvasRef.current?.clientWidth ?? 0;
      const height = canvasRef.current?.clientHeight ?? 0;
      const nowHidden = width === 0;
      if (hidden && !nowHidden) {
        editor.zoomFit();
        scheduleFit();
      }
      // Crossing the mobile breakpoint, or a large size change while
      // narrow: refit so the whole diagram is visible and centred
      // instead of a cropped corner of the desktop zoom.
      const crossedBreakpoint = (lastWidth < 640) !== (width < 640);
      if (!nowHidden && lastWidth > 0 && (crossedBreakpoint
        || (width < 640 && (Math.abs(width - lastWidth) > 40
          || Math.abs(height - lastHeight) > 80)))) {
        scheduleFit();
      }
      // Entering a narrow (mobile) canvas: refit so the whole diagram
      // is visible instead of a cropped corner of the desktop zoom.
      if (!nowHidden && width < 640 && Math.abs(width - lastWidth) > 40) {
        window.clearTimeout(fitTimer);
        fitTimer = window.setTimeout(() => editor.zoomFit(), 120);
      }
      hidden = nowHidden;
      if (width > 0) { lastWidth = width; lastHeight = height; }
    });
    observer.observe(canvasRef.current);
    return () => { observer.disconnect(); window.clearTimeout(fitTimer); editor.destroy(); editorRef.current = null; };
  }, [epoch, loading]);

  // Scene snapshot cho linter: chỉ DEV hoặc ?uigate=1, production
  // không lộ window.__UIGATE_SCENE__ (LINTER-DOM-TRANSFER mục 5).
  useEffect(() => {
    const enabled = import.meta.env.DEV
      || new URLSearchParams(window.location.search).has('uigate');
    if (!enabled) return undefined;
    const w = window as unknown as Record<string, unknown>;
    w.__UIGATE_SCENE__ = () => editorRef.current?.getSceneSnapshot();
    return () => { delete w.__UIGATE_SCENE__; };
  }, []);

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
      const xml = await cmmnGraphToXml(graphRef.current, key, model.name, identityRef.current.tenant);
      setXmlText(xml); setXmlBaseline(xml); setMode('xml');
    });
    else if (mode === 'xml') void run(async () => {
      const edited = xmlRef.current !== xmlBaseline;
      const parsed = await applyXml();
      initialRef.current = parsed; setEpoch((v) => v + 1);
      setMode(next);
      // No edit, no "XML applied" claim: reported state = real state.
      if (edited) setNotice(tr('cmmn.xMLApplied'));
    });
    else {
      // Lifecycle sửa graph state; Diagram cần dựng lại từ graph mới nhất.
      if (next === 'canvas') {
        initialRef.current = graphRef.current;
        if (lifecycleSelectedId) {
          pendingCanvasSelect.current = lifecycleSelectedId;
          setSelection({ kind: 'node', id: lifecycleSelectedId });
        }
        setEpoch((v) => v + 1);
      }
      setMode(next);
    }
  };
  const save = async (): Promise<number> => {
    const current = await applyXml();
    const xml = await cmmnGraphToXml(current, key, model.name, identityRef.current.tenant);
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

  const deploy = async (silent = false) => {
    // Case file item: engine OSS không chạy — chặn deploy rõ ràng thay vì
    // để engine bỏ qua/im lặng (vẫn Save/modeling/XML round-trip được).
    const caseFile = graphRef.current.nodes
      .filter((n) => n.type === 'caseFileItem');
    if (caseFile.length > 0) {
      throw new Error(
        tr('cmmn.cannotDeployCaseFileItem', [caseFile.map((n) => n.label).join(', ')])
        + tr('cmmn.isNotSupportedByTheOSSEngine'));
    }
    // Validate before deploy, always (not only after the modeller
    // pressed Validate): errors block deploy, warnings need an
    // explicit confirm naming the count — never a silent deploy
    // over a model the checker just flagged.
    const current = await applyXml();
    const xml = await cmmnGraphToXml(current, key, model.name, identityRef.current.tenant);
    const validation = await modelingApi.validate(
      identity, 'cmmn', key, { content: current, xml });
    validatedSnapshot.current = canonical(current);
    setProblems(validation.problems ?? []);
    const localItems = cmmnLocalProblemItems(current);
    const serverCount = serverProblemsNotInLocal(
      localItems.map((item) => item.message),
      validation.problems ?? [], current).length;
    const problemTotal = localItems.length + serverCount;
    const hasError = !validation.valid
      || (validation.problems ?? []).some(
        (problem) => problem.severity?.toLowerCase() === 'error');
    if (hasError) {
      setShowProblems(true);
      throw new Error(tr('cmmn.validateErrors', [problemTotal]));
    }
    if (problemTotal > 0) {
      const confirmed = await new Promise<boolean>((resolve) => {
        Modal.confirm({
          title: tr('cmmn.deployWithProblemsConfirm', [problemTotal]),
          okText: tr('common.deploy'),
          cancelText: tr('common.cancel'),
          onOk: () => resolve(true),
          onCancel: () => resolve(false),
        });
      });
      if (!confirmed) {
        setShowProblems(true);
        return;
      }
    }
    if (dirty || version == null || !hasXml) await save();
    const result = await modelingApi.deployCmmn(identity, key);
    setDeployedVersion(result.version);
    // Keep the validate badge/panel until the modeller fixes the
    // warning or re-validates: deploy succeeding does not make a
    // still-present warning disappear (reported = real state).
    // Imperative toast: a repeated setNotice(same string) is a no-op
    // state update and the second deploy looked silent.
    if (!silent) toastSuccess(tr('cmmn.deployedOk'));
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
      throw new Error(tr('common.theServerVersionHasNoGraphContent'));
    }
    const items = cmmnDetailedDiff(graphA, graphB);
    setServerDiff(items);
    applyDiffMarkers(items);
    setNotice(tr('cmmn.diffVVChanges', [diffA, diffB, items.length]));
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
    onChange: (v: string) => void, placeholder = '', withHint = false) => (
    <div className="field" key={label}>
      <label>{label}{withHint ? <> <Hint text={hint} /></> : null}</label>
      <TextField size="sm" value={value ?? ''} placeholder={placeholder} aria-label={label}
        onChange={(e) => onChange(e.target.value)}  />
    </div>
  );
  const flag = (label: string, hint: string, value: boolean | undefined,
    onChange: (v: boolean) => void) => (
    <div className="field" key={label}>
      <label>
        <CheckboxField label="" checked={Boolean(value)} aria-label={label}
          onChange={(e) => onChange(e.target.checked)}  /> {label} <Hint text={hint} />
      </label>
    </div>
  );

  return (
    <section className="card modeling-editor cmmn-editor">
      {/* UI-army round3: toolbar <=14 cum thay duoc o Diagram (toggle,
          undo, redo, zoom-fit/in/out, can-chinh, tim, xoa, lock, luu,
          kiem tra, trien khai, tran) + StatusDot; phu vao menu tran. */}
      <div className="modeling-toolbar" data-region="cmmn.toolbar" data-row>
        <span className="builder-mode-toggle" role="group" aria-label={tr('cmmn.cMMNEditMode')}>
          {([['lifecycle', tr('cmmn.lifecycle')], ['canvas', tr('cmmn.diagram')], ['xml', 'XML']] as const)
            .map(([value, label]) => (
              <Btn variant="ghost" size="sm" key={value} aria-label={label}
                aria-pressed={mode === value}
                className={mode === value ? 'active' : ''}
                onClick={() => switchMode(value)}>{label}</Btn>
            ))}
        </span>
        <ToolbarSeparator />
        <IconBtn label={tr('common.undo')}
          disabled={mode === 'xml'
            || (mode === 'lifecycle' ? !lifecycleUndo.undo : !undoRedo.undo)}
          onClick={() => (mode === 'lifecycle'
            ? lifecycleUndoRedo('undo') : editorRef.current?.undo())}>
          <UndoOutlined /></IconBtn>
        <IconBtn label={tr('common.redo')}
          disabled={mode === 'xml'
            || (mode === 'lifecycle' ? !lifecycleUndo.redo : !undoRedo.redo)}
          onClick={() => (mode === 'lifecycle'
            ? lifecycleUndoRedo('redo') : editorRef.current?.redo())}>
          <RedoOutlined /></IconBtn>
        {mode === 'canvas' && (<>
        <ToolbarSeparator />
        <IconBtn label={tr('common.zoomFit')} onClick={() => editorRef.current?.zoomFit()}>
          <ExpandOutlined /></IconBtn>
        <IconBtn label={tr('common.zoomIn')} onClick={() => editorRef.current?.zoomBy(1.2)}>
          <ZoomInOutlined /></IconBtn>
        <IconBtn label={tr('common.zoomOut')} onClick={() => editorRef.current?.zoomBy(1 / 1.2)}>
          <ZoomOutOutlined /></IconBtn>
        <ToolbarSeparator />
        <ToolbarOverflowMenu label={tr('bpmn.alignMenu')} align="left"
          trigger={<><AlignLeftOutlined aria-hidden /> {tr('bpmn.alignMenu')}</>}
          items={[
            { key: 'lasso', label: tr('cmmn.lasso'),
              icon: <SelectOutlined aria-hidden />,
              onClick: () => editorRef.current?.startLasso() },
            { key: 'left', label: tr('cmmn.alignLeft'),
              icon: <AlignLeftOutlined aria-hidden />,
              onClick: () => editorRef.current?.alignSelected('left') },
            { key: 'center', label: tr('cmmn.center'),
              icon: <AlignCenterOutlined aria-hidden />,
              onClick: () => editorRef.current?.alignSelected('center') },
            { key: 'right', label: tr('common.alignRight'),
              icon: <AlignRightOutlined aria-hidden />,
              onClick: () => editorRef.current?.alignSelected('right') },
            { key: 'middle', label: tr('common.alignCenterHorizontally'),
              icon: <VerticalAlignMiddleOutlined aria-hidden />,
              onClick: () => editorRef.current?.alignSelected('middle') },
            { key: 'distribute', label: tr('cmmn.distributeEvenly'),
              icon: <ColumnWidthOutlined aria-hidden />,
              onClick: () => editorRef.current?.distributeSelected('x') },
            { key: 'autoLayout', label: tr('common.autoLayout'),
              icon: <LayoutOutlined aria-hidden />,
              onClick: () => {
                editorRef.current?.autoLayout();
                setNotice(tr('cmmn.autoLayoutDoneForStageContainerSentry'));
              } },
          ]} />
        <span className="bpmn-search">
          <SearchOutlined aria-hidden />
          <TextField size="sm" value={search} aria-label={tr('common.searchElements')} placeholder={tr('cmmn.searchElementPlaceholder')}
            onChange={(e) => setSearch(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'Enter' && searchResults[0]) {
                editorRef.current?.focusDiffElement(searchResults[0].id);
                setSearch('');
              }
              if (e.key === 'Escape') setSearch('');
            }}  />
          {search.trim() && searchResults.length === 0 && (
            <span className="bpmn-search-results bpmn-search-empty"
              role="status">
              {tr('work.noResultsFor', [search.trim()])}
            </span>
          )}
          {searchResults.length > 0 && (
            <span className="bpmn-search-results">
              {searchResults.map((node) => (
                <Btn variant="ghost" size="sm" key={node.id}
                  onClick={() => {
                    editorRef.current?.focusDiffElement(node.id);
                    setSearch('');
                  }}>
                  {GLYPH[node.type]} {node.label}
                </Btn>
              ))}
            </span>
          )}
        </span>
        <ToolbarSeparator />
        <IconBtn label={tr('cmmn.deleteElement')} danger disabled={!selection}
          onClick={() => editorRef.current?.removeSelected()}><DeleteOutlined /></IconBtn>
        </>)}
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
        <Btn variant="primary" size="sm" className="builder-mini editor-save-btn"
          icon={<SaveOutlined aria-hidden />} dataIcon="save"
          aria-label={tr('common.save')} disabled={busy || loading}
          onClick={() => void run(async () => { await save(); setNotice(tr('cmmn.savedOk')); })}>
          {tr('common.save')}</Btn>
        <Btn variant="secondary" size="sm" className="builder-mini cmmn-primary-action"
          disabled={busy || loading} aria-label={tr('common.validate')}
          onClick={() => void run(async () => {
            const current = await applyXml();
            const xml = await cmmnGraphToXml(current, key, model.name, identityRef.current.tenant);
            const result = await modelingApi.validate(identity, 'cmmn', key,
              { content: current, xml });
            validatedSnapshot.current = canonical(current);
            setProblems(result.problems ?? []); setShowProblems(true);
            // Toast count must equal the deduped panel count: local and
            // server can report the same issue twice.
            const localItems = cmmnLocalProblemItems(current);
            const serverCount = serverProblemsNotInLocal(
              localItems.map((item) => item.message),
              result.problems ?? [], current).length;
            const total = localItems.length + serverCount;
            const hasError = !result.valid
              || (result.problems ?? []).some(
                (problem) => problem.severity?.toLowerCase() === 'error');
            if (total === 0) toastSuccess(tr('common.validateOK'));
            else if (hasError) toastWarning(tr('cmmn.validateErrors', [total]));
            else toastWarning(tr('cmmn.validateWarnings', [total]));
          })}>
          {tr('common.validate')}
          {problemCount > 0 && <span className="problem-badge">{problemCount}</span>}
        </Btn>
        <Btn variant="secondary" size="sm" className="builder-mini cmmn-primary-action"
          disabled={busy || loading || graph.nodes.length === 0}
          title={graph.nodes.length === 0 ? tr('cmmn.noStageYet') : undefined}
          aria-label={tr('common.deploy')}
          onClick={() => void run(deploy)}>
          {tr('common.deploy')}</Btn>
        {/* Round4: Mo phong/Chay thu co nhan ngoai menu tran;
            aria-label day du, nhan ngan de toolbar mot hang. */}
        {mode === 'canvas' && (
          <Btn variant="secondary" size="sm"
            className={`builder-mini toolbar-run-btn${showSim ? ' active' : ''}`}
            aria-label={tr('cmmn.caseSimulation')} aria-pressed={showSim}
            onClick={() => {
              setShowSim((v) => !v);
              if (!showSim) resetSim();
              else {
                setSimPlaying(false);
                editorRef.current?.setSimulationMarkers({}, []);
              }
            }}>
            {tr('cmmn.simulateShort')}
          </Btn>
        )}
        <Btn variant="secondary" size="sm"
          className={`builder-mini toolbar-run-btn${showStart ? ' active' : ''}`}
          aria-label={tr('cmmn.testStartCase')} aria-pressed={showStart}
          onClick={() => setShowStart((v) => !v)}>
          {tr('cmmn.startShort')}
        </Btn>
        <ToolbarOverflowMenu label={tr('work.moreActions')} items={[
          ...(mode === 'canvas' ? [
            { key: 'minimap', label: tr('common.minimap'),
              active: showMinimap, icon: <CompassOutlined aria-hidden />,
              onClick: () => setShowMinimap((v) => !v) },
            { key: 'diff', label: tr('cmmn.diffChanges', [localDiff.length]),
              active: showDiff, icon: <DiffOutlined aria-hidden />,
              onClick: () => {
                setShowDiff((v) => !v);
                if (showDiff) editorRef.current?.setDiffMarkers([], []);
              } },
          ] : []),
          { key: 'export', label: tr('cmmn.exportCMMNXML'), disabled: busy,
            icon: <DownloadOutlined aria-hidden />,
            onClick: () => void run(async () => downloadText(`${key}.cmmn`,
              modeRef.current === 'xml' ? xmlRef.current
                : await cmmnGraphToXml(graph, key, model.name, identity.tenant))) },
          { key: 'import', label: tr('cmmn.importCMMNXML'),
            icon: <UploadOutlined aria-hidden />,
            onClick: () => fileRef.current?.click() },
        ]} />
        <input ref={fileRef} type="file" accept=".cmmn,.xml" hidden
          aria-label={tr('cmmn.importCMMNXML')}
          onChange={(e) => {
            const file = e.target.files?.[0];
            if (file) void run(async () => {
              const imported = await cmmnXmlToGraph(await readFileText(file));
              initialRef.current = imported; setGraph(imported);
              setSelection(null); setEpoch((v) => v + 1);
              setNotice(tr('common.importedSaveDeploy', [file.name]));
            });
            e.target.value = '';
          }} />
      </div>

      {showProblems && problemCount > 0 && (
        <ul className="modeling-problems" aria-label={tr('common.problems')}>
          <li className="modeling-problems-head">
            <span>{tr('common.problems7f58')}{problemCount})</span>
            <IconBtn label={tr('common.closeProblems')} onClick={() => setShowProblems(false)}>
              <CloseOutlined /></IconBtn>
          </li>
          {localProblems.map((item, i) => (
            <li key={i} className="warning">
              <Btn variant="ghost" size="sm" className="bpmn-problem-link"
                disabled={!item.nodeId}
                onClick={() => item.nodeId && editorRef.current?.selectElement(item.nodeId)}>
                <WarningOutlined aria-hidden /> {item.message}
              </Btn>
            </li>
          ))}
          {dedupedProblems.map((p, i) => {
            const nodeId = problemNodeId(p, graph);
            return (
              <li key={i} className={p.severity?.toLowerCase() === 'error' ? 'error' : 'warning'}>
                <Btn variant="ghost" size="sm" className="bpmn-problem-link"
                  disabled={!nodeId}
                  onClick={() => nodeId
                    && editorRef.current?.selectElement(nodeId)}>
                  <WarningOutlined aria-hidden /> {problemText(p, graph)}
                </Btn>
              </li>
            );
          })}
        </ul>
      )}
      {mode === 'xml' && (
        <XmlCodeEditor value={xmlText} onChange={setXmlText} ariaLabel="CMMN XML" />
      )}
      {mode === 'lifecycle' && loading && <EditorLoading centered />}
      {mode === 'lifecycle' && !loading && (
        <LifecycleView graph={graph} stageStatus={simState?.status} identity={identity} onOpenForm={onOpenForm}
          selectedId={lifecycleSelectedId}
          onSelect={setLifecycleSelectedId}
          onChange={applyLifecycleGraph}
          onOpenDiagram={(nodeId) => {
            switchMode('canvas');
            if (nodeId) setSelection({ kind: 'node', id: nodeId });
          }} />
      )}
      <div className="bpmn-layout" style={mode !== 'canvas' ? { display: 'none' } : undefined}>
        <ModelingPalette ariaLabel={tr('cmmn.palette')}
          region="cmmn.palette"
          dragMime="application/x-cmmn-node"
          hint={tr('cmmn.connectSentrySelectANodeDragThe')}
          searchHints={[
            { terms: ['sentry', 'entry criterion', 'exit criterion',
              'điều kiện vào', 'điều kiện ra'],
              text: tr('cmmn.paletteSentryHint') },
            { terms: ['discretionary', 'tùy chọn', 'planning table'],
              text: tr('cmmn.paletteDiscretionaryHint') },
          ]}
          groups={CMMN_PALETTE_GROUPS.map((group) => ({
            name: tr(`cmmn.palette${group}` as never),
            items: (Object.keys(CMMN_NODE_TYPES) as CmmnNodeType[])
              .filter((type) => CMMN_NODE_TYPES[type].group === group)
              .map((type) => ({
                type, label: CMMN_NODE_TYPES[type].label, glyph: GLYPH[type],
                // Search in either locale + standard synonyms: the VI
                // label "Milestone" must answer to "Mốc" and vice versa.
                aliases: CMMN_PALETTE_ALIASES[type] ?? [],
              })),
          }))}
          onAdd={(type) => editorRef.current?.addShape(type as CmmnNodeType)} />
        <div className="bpmn-canvas-wrap" data-region="cmmn.canvas" data-scene="cmmn"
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
          {loading ? <EditorLoading centered />
            : <div ref={canvasRef} className="bpmn-canvas" tabIndex={0}
              aria-label={tr('cmmn.canvasCMMN')} />}
          {!loading && graph.nodes.length === 0 && (
            <div className="cmmn-diagram-empty" role="status">
              <p className="muted">{tr('cmmn.noStageYet')}</p>
              <Btn variant="primary" size="sm" className="builder-mini"
                onClick={() => editorRef.current?.addShape('stage')}>
                {tr('cmmn.addFirstStage')}
              </Btn>
            </div>
          )}
          {showDiff && (
            <div className="bpmn-diff-panel" aria-label={tr('common.revisionDiff')}>
              <div className="bpmn-diff-controls">
                <SwapOutlined aria-hidden />
                <SelectField size="sm" aria-label={tr('common.diffFromVersion')} value={diffA ?? ''}
                  onChange={(e) => setDiffA(Number(e.target.value))}>
                  {serverVersions.map((v) => (
                    <option key={v} value={v}>v{v}</option>
                  ))}
                </SelectField>
                <span aria-hidden>→</span>
                <SelectField size="sm" aria-label={tr('common.diffToVersion')} value={diffB ?? ''}
                  onChange={(e) => setDiffB(Number(e.target.value))}>
                  {serverVersions.map((v) => (
                    <option key={v} value={v}>v{v}</option>
                  ))}
                </SelectField>
                <IconBtn label={tr('common.compareTwoVersions')}
                  disabled={busy || serverVersions.length === 0}
                  onClick={() => void loadServerDiff()}>
                  <PlayCircleOutlined /></IconBtn>
                <span className="bpmn-diff-counts" aria-label={tr('common.diffSummary')}>
                  <span className="add">+{serverDiff?.filter((i) => i.kind === 'add').length ?? 0}</span>
                  <span className="change">~{serverDiff?.filter((i) => i.kind === 'change').length ?? 0}</span>
                  <span className="remove">−{serverDiff?.filter((i) => i.kind === 'remove').length ?? 0}</span>
                </span>
                <IconBtn label={tr('common.closeDiff')} onClick={() => {
                  setShowDiff(false);
                  editorRef.current?.setDiffMarkers([], []);
                }}><CloseOutlined /></IconBtn>
              </div>
              <div className="bpmn-diff-legend" aria-label={tr('common.diffLegend')}>
                <span><i className="bpmn-diff-badge add">+</i> {tr('common.add')}</span>
                <span><i className="bpmn-diff-badge change">~</i> {tr('common.change')}</span>
                <span><i className="bpmn-diff-badge remove">−</i> {tr('common.delete')}</span>
              </div>
              <div className="bpmn-diff-list" aria-label={tr('common.diffHaiVersionServer')}>
                {serverVersions.length === 0
                  ? <span className="muted">{tr('common.noVersionsYet')}</span>
                  : serverDiff === null
                    ? <span className="muted">{tr('common.selectVersion')}</span>
                    : serverDiff.length === 0
                      ? <span className="muted">{tr('common.same')}</span>
                      : serverDiff.map((item, index) => (
                        <Btn variant="ghost" size="sm" key={`${item.label}-${index}`}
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
                        </Btn>
                      ))}
              </div>
              {localDiff.length > 0 && (
                <details className="bpmn-diff-local" open>
                  <summary>{tr('common.local')}{localDiff.length})</summary>
                  <div className="bpmn-diff-list" aria-label={tr('common.diffSavedVersion')}>
                    {localDiff.map((item, index) => (
                      <Btn variant="ghost" size="sm" key={`${item.label}-${index}`}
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
                      </Btn>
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
        <aside className="bpmn-properties" data-region="cmmn.props" aria-label={tr('cmmn.propertiesCMMN')}>
          {selectedNode ? (
            <>
              <div className="bpmn-properties-title">
                <span>{CMMN_NODE_TYPES[selectedNode.type].label}</span>
              </div>
              {field(tr('cmmn.fieldLabelName'), tr('cmmn.displayName'), selectedNode.label,
                (v) => patchNode({}, v))}
              {selectedNode.type === 'stage' && <>
                {flag(tr('cmmn.fieldAlternateStage'), tr('cmmn.stageEntryCriterionSentryBranching'), selectedNode.props.lifecycleKind === 'alternate',
                  (v) => patchLifecycle({ lifecycleKind: v ? 'alternate' : 'primary' }))}
                {selectedNode.props.lifecycleKind === 'alternate' && <>
                  {field(tr('cmmn.fieldEntryCriterion'), tr('cmmn.entryCriterionBranchingIntoTheAlternateStage'),
                    selectedNode.props.lifecycleEntryCondition,
                    (v) => patchLifecycle({ lifecycleEntryCondition: v || undefined }), '${missingDocuments}')}
                  <div className="field">
                    <label>{tr('cmmn.returnStage')} <Hint text={tr('cmmn.primaryStageToReturnToAfterThe')} /></label>
                    <SelectField size="sm" aria-label={tr('cmmn.returnStage')} value={selectedNode.props.lifecycleReturnStageId ?? ''}
                      onChange={(e) => patchLifecycle({ lifecycleReturnStageId: e.target.value || undefined })}>
                      <option value="">—</option>
                      {graph.nodes.filter((n) => n.type === 'stage' && n.props.lifecycleKind !== 'alternate' && n.id !== selectedNode.id)
                        .map((n) => <option key={n.id} value={n.id}>{n.label}</option>)}
                    </SelectField>
                  </div>
                  {field(tr('cmmn.fieldReturnCondition'), tr('cmmn.alternateExitConditionToReturn'),
                    selectedNode.props.lifecycleReturnCondition,
                    (v) => patchLifecycle({ lifecycleReturnCondition: v || undefined }), '${documentsComplete}')}
                </>}
              </>}
              {selectedNode.type === 'stage' && (
                <div className="field">
                  <label>{tr('cmmn.stageTransition')} <Hint text={tr('cmmn.hintAutoUserEvent')} /></label>
                  <SelectField size="sm" aria-label={tr('cmmn.stageTransition')}
                    value={selectedNode.props.lifecycleTransition ?? 'auto'}
                    onChange={(e) => patchLifecycle({
                      lifecycleTransition: e.target.value as 'auto' | 'user' | 'resolve',
                    })}>
                    <option value="auto">{tr('cmmn.auto')}</option>
                    <option value="user">{tr('cmmn.userEvent')}</option>
                    <option value="resolve">{tr('cmmn.resolveCase')}</option>
                  </SelectField>
                </div>
              )}
              {selectedNode.props.lifecyclePreset === 'approval' && <>
                <div className="field">
                  <label>{tr('cmmn.onApprove')} <Hint text={tr('cmmn.hintEntryApprove')} /></label>
                  <SelectField size="sm" aria-label={tr('cmmn.onApprove')} value={selectedNode.props.approvalApproveStageId ?? ''}
                    onChange={(e) => patchLifecycle({ approvalApproveStageId: e.target.value || undefined })}>
                    <option value="">—</option>
                    {graph.nodes.filter((n) => n.type === 'stage').map((n) => <option key={n.id} value={n.id}>{n.label}</option>)}
                  </SelectField>
                </div>
                <div className="field">
                  <label>{tr('cmmn.onReject')} <Hint text={tr('cmmn.hintEntryReject')} /></label>
                  <SelectField size="sm" aria-label={tr('cmmn.onReject')} value={selectedNode.props.approvalRejectStageId ?? ''}
                    onChange={(e) => patchLifecycle({ approvalRejectStageId: e.target.value || undefined })}>
                    <option value="">—</option>
                    {graph.nodes.filter((n) => n.type === 'stage').map((n) => <option key={n.id} value={n.id}>{n.label}</option>)}
                  </SelectField>
                </div>
                {flag(tr('cmmn.approvalLink'), tr('cmmn.approveViaEmailMobileLink'),
                  selectedNode.props.approvalLinkEnabled,
                  (v) => patchLifecycle({ approvalLinkEnabled: v }))}
              </>}
              {(selectedNode.props.automationKind === 'email'
                || selectedNode.props.lifecyclePreset === 'email') && <>
                {field(tr('cmmn.fieldTo'), tr('cmmn.emailRecipient'), selectedNode.props.emailTo,
                  (v) => patchLifecycle({ emailTo: v || undefined }))}
                {field(tr('cmmn.fieldSubject'), tr('cmmn.emailSubject'), selectedNode.props.emailSubject,
                  (v) => patchLifecycle({ emailSubject: v || undefined }))}
                {field(tr('cmmn.fieldBody'), tr('cmmn.emailContentUseVariable'), selectedNode.props.emailBody,
                  (v) => patchLifecycle({ emailBody: v || undefined }))}
              </>}
              {selectedNode.type === 'serviceTask'
                && selectedNode.props.automationKind && <>
                <div className="field">
                  <label>{tr('cmmn.automation')} <Hint text={tr('cmmn.hintDelegateLifecycle')} /></label>
                  <SelectField size="sm" aria-label={tr('cmmn.automationKind')}
                    value={selectedNode.props.automationKind}
                    onChange={(e) => patchLifecycle({
                      automationKind: e.target.value as
                        NonNullable<CmmnNodeProps['automationKind']>,
                      delegateExpression: LIFECYCLE_AUTOMATION_DELEGATE,
                    })}>
                    <option value="email">{tr('cmmn.sendEmail')}</option>
                    <option value="generateDocument">{tr('cmmn.generateDocument')}</option>
                    <option value="searchDuplicate">{tr('cmmn.searchDuplicate')}</option>
                    <option value="updateVariables">{tr('cmmn.updateVariables')}</option>
                  </SelectField>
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
                  && field(tr('cmmn.fieldDuplicateKeys'),
                    tr('cmmn.duplicateCheckKeyFieldsCommaSeparated'),
                    selectedNode.props.duplicateKeyFields,
                    (v) => patchLifecycle({ duplicateKeyFields: v || undefined }),
                    'customerId, loanId')}
                {selectedNode.props.automationKind === 'updateVariables'
                  && field(tr('cmmn.fieldUpdateVariables'),
                    tr('cmmn.nameValueABValueCanBe'),
                    selectedNode.props.updateVariables,
                    (v) => patchLifecycle({ updateVariables: v || undefined }),
                    'status=updated')}
              </>}
              {selectedNode.type !== 'stage' && <>
                {['task', 'serviceTask', 'scriptTask', 'httpTask',
                  'processTask', 'caseTask', 'decisionTask', 'auditTask']
                  .includes(selectedNode.type)
                  && field(tr('cmmn.fieldAssignee'), tr('cmmn.planItemAssignee'),
                    selectedNode.props.assignee,
                    (v) => patchLifecycle({ assignee: v || undefined }))}
              </>}
              {selectedNode.type === 'humanTask' && <>
                <div className="field">
                  <label>{tr('common.assignee')} <Hint text={tr('cmmn.assignmentTargetUserGroupRoleOrgUnitPosition')} /></label>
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
                  field(tr('cmmn.fieldRoutingDecision'),
                    'DMN decision key; assignee = ${routingAssignee}.',
                    selectedNode.props.routingDecisionKey,
                    (v) => patchLifecycle({
                      routingDecisionKey: v || undefined,
                    }), 'routingDecision'))}
                {/* Same field order as the Lifecycle step panel:
                    assignee, case roles, form, SLA, approval link. */}
                <div className="field">
                  <label>{tr('cmmn.fieldCaseRoles')} <Hint text={tr('cmmn.caseRolesHint')} /></label>
                  <CaseRolesEditor value={graph.caseProps?.caseRoles}
                    onChange={(caseRoles) => patchCase({ caseRoles })} />
                </div>
                <div className="field">
                  <label>{tr('cmmn.fieldForm')} <Hint text={tr('cmmn.formKeyAttachedToTheTask')} /></label>
                  <FormDefinitionPicker identity={identity}
                    ariaLabel={tr('cmmn.fieldForm')}
                    value={selectedNode.props.formKey}
                    onChange={(formKey) => patchNode({ formKey })} />
                </div>
                <div className="field">
                  <label>SLA <Hint text={tr('cmmn.sLAAttachedToTheTaskSlaReference')} /></label>
                  <SlaDefinitionPicker identity={identity}
                    value={selectedNode.props.slaKey}
                    onChange={(slaKey) => patchNode({ slaKey })} />
                </div>
                {onOpenForm && selectedNode.props.formKey && (
                  <div className="field">
                    <Btn variant="secondary" size="sm"
                      aria-label={tr('cmmn.configureForm')}
                      onClick={() => onOpenForm(selectedNode.props.formKey!)}>
                      {tr('cmmn.configureForm')}
                    </Btn>
                  </div>
                )}
                {selectedNode.props.lifecyclePreset !== 'approval'
                  && flag(tr('cmmn.approvalLink'), tr('cmmn.approveViaEmailMobileLink'),
                    selectedNode.props.approvalLinkEnabled,
                    (v) => patchLifecycle({ approvalLinkEnabled: v }))}
              </>}
              {selectedNode.type === 'userEventListener' && (
                <div className="field">
                  <label>{tr('cmmn.startForm')} <Hint text={tr('cmmn.formKeyAttachedToTheTask')} /></label>
                  <FormDefinitionPicker identity={identity}
                    ariaLabel={tr('cmmn.startForm')}
                    value={selectedNode.props.formKey}
                    onChange={(formKey) => patchNode({ formKey })} />
                </div>
              )}
              {selectedNode.type === 'processTask' && field(tr('cmmn.fieldProcess'),
                'BPMN process key.', selectedNode.props.processKey,
                (v) => patchNode({ processKey: v }), 'loanApproval')}
              {selectedNode.type === 'caseTask' && <>
                {field(tr('cmmn.fieldCaseKey'), tr('cmmn.cMMNCaseKeyOfTheChildCase'),
                  selectedNode.props.caseKey,
                  (v) => patchNode({ caseKey: v }))}
                {flag(tr('cmmn.waitForChildCase'),
                  tr('cmmn.blockingWaitForTheChildCaseTo'),
                  selectedNode.props.waitForChild
                    ?? selectedNode.props.blocking !== false,
                  (v) => patchLifecycle({ waitForChild: v }))}
              </>}
              {selectedNode.type === 'decisionTask' && <>
                {field(tr('cmmn.fieldDecision'), 'DMN decision key.',
                  selectedNode.props.decisionKey,
                  (v) => patchNode({
                    decisionKey: v,
                    decisionServiceKey: v ? undefined
                      : selectedNode.props.decisionServiceKey,
                  }), 'loanDecision')}
                {field(tr('cmmn.fieldDecisionService'), 'Thay decision table.',
                  selectedNode.props.decisionServiceKey,
                  (v) => patchNode({
                    decisionServiceKey: v,
                    decisionKey: v ? undefined
                      : selectedNode.props.decisionKey,
                  }), 'loanDecisionService')}
              </>}
              {selectedNode.type === 'auditTask' && <>
                {field(tr('cmmn.fieldType'), 'approval, case, content…',
                  selectedNode.props.auditType,
                  (v) => patchNode({ auditType: v || undefined }),
                  'approval')}
                {field(tr('cmmn.fieldSubType'), 'approved, finalized…',
                  selectedNode.props.auditSubType,
                  (v) => patchNode({ auditSubType: v || undefined }),
                  'approved')}
                {field(tr('cmmn.fieldContent'), '${variable}',
                  selectedNode.props.auditContent,
                  (v) => patchNode({ auditContent: v || undefined }),
                  'Approved ${customerName}')}
                {field(tr('cmmn.fieldCategory'), 'loan, claim…',
                  selectedNode.props.auditCategory,
                  (v) => patchNode({ auditCategory: v || undefined }))}
                {field(tr('cmmn.fieldPayload'), 'amount=${amount}; status',
                  selectedNode.props.auditPayload,
                  (v) => patchNode({ auditPayload: v || undefined }),
                  'amount=${amount}')}
                {field(tr('cmmn.fieldCreatorVar'), 'initiator',
                  selectedNode.props.auditCreator,
                  (v) => patchNode({ auditCreator: v || undefined }))}
              </>}
              {selectedNode.type === 'serviceTask' && <>
                {field(tr('cmmn.fieldNotification'), 'Notification model key.',
                  selectedNode.props.notificationKey,
                  (v) => patchNode({ notificationKey: v }),
                  'loanTaskNotification')}
                {field(tr('cmmn.fieldCustomEvent'), tr('common.customEntryNeedsRaise'),
                  selectedNode.props.customEventKey,
                  (v) => patchNode({ customEventKey: v }), 'loanReminder')}
                {field(tr('cmmn.fieldDelegate'), tr('cmmn.flowableDelegateExpressionEGMyDelegateBlankA'),
                  selectedNode.props.delegateExpression,
                  (v) => patchNode({ delegateExpression: v }), '${myDelegate}')}
                {field(tr('cmmn.fieldClass'), 'flowable:class — FQCN PlanItemJavaDelegate.',
                  selectedNode.props.className,
                  (v) => patchNode({ className: v }))}
                {field(tr('cmmn.fieldExpression'), 'flowable:expression.',
                  selectedNode.props.expression,
                  (v) => patchNode({ expression: v }))}
                {field(tr('cmmn.fieldRecordAction'),
                  tr('cmmn.recordActionHint'),
                  selectedNode.props.recordActionKey,
                  (v) => patchNode({
                    recordActionKey: v || undefined,
                  }), 'stock.issue')}
                {selectedNode.props.recordActionKey && (<>
                  {field(tr('cmmn.fieldRecordTargetVariable'),
                    tr('cmmn.recordTargetVariableHint'),
                    selectedNode.props.recordTargetVariable,
                    (v) => patchNode({
                      recordTargetVariable: v || undefined,
                    }), 'orderId')}
                  {field(tr('cmmn.fieldRecordInputVariables'),
                    tr('cmmn.recordInputVariablesHint'),
                    selectedNode.props.recordInputVariables,
                    (v) => patchNode({
                      recordInputVariables: v || undefined,
                    }), 'quantity, reason')}
                  {field(tr('cmmn.fieldRecordResultVariable'),
                    tr('cmmn.recordResultVariableHint'),
                    selectedNode.props.recordResultVariable,
                    (v) => patchNode({
                      recordResultVariable: v || undefined,
                    }), 'actionResult')}
                  {field(tr('cmmn.fieldRecordIdempotency'),
                    tr('cmmn.recordIdempotencyHint'),
                    selectedNode.props.recordIdempotency,
                    (v) => patchNode({
                      recordIdempotency: v || undefined,
                    }), '{caseInstanceId}:{activityId}')}
                </>)}
              </>}
              {selectedNode.type === 'scriptTask' && <>
                {field(tr('cmmn.fieldScriptFormat'), 'groovy/javascript/...',
                  selectedNode.props.scriptFormat,
                  (v) => patchNode({ scriptFormat: v }), 'groovy')}
                <div className="field">
                  <label>{tr('common.script')} <Hint text={tr('cmmn.scriptContentRunWhenTheTaskIs')} /></label>
                  <TextAreaField mono rows={4} aria-label={tr('common.script')}
                    value={selectedNode.props.script ?? ''}
                    onChange={(e) => patchNode({ script: e.target.value })}  />
                </div>
              </>}
              {selectedNode.type === 'httpTask' && <>
                <div className="field">
                  <label>{tr('common.method')} <Hint text={tr('cmmn.hTTPMethodOfTheRequest')} /></label>
                  <SelectField size="sm" value={selectedNode.props.httpMethod ?? 'GET'}
                    aria-label={tr('cmmn.hTTPMethod')}
                    onChange={(e) => patchNode({ httpMethod: e.target.value })}>
                    {['GET', 'POST', 'PUT', 'DELETE', 'PATCH'].map((m) => (
                      <option key={m} value={m}>{m}</option>
                    ))}
                  </SelectField>
                </div>
                {field(tr('cmmn.fieldUrl'), tr('cmmn.requestURLMayContainVariable'),
                  selectedNode.props.httpUrl,
                  (v) => patchNode({ httpUrl: v }), 'https://…')}
                {field(tr('cmmn.fieldHeaders'), tr('cmmn.oneNameValuePerLine'),
                  selectedNode.props.httpHeaders,
                  (v) => patchNode({ httpHeaders: v }))}
                {field(tr('cmmn.fieldBody'), tr('cmmn.requestBodyMayContainVariable'),
                  selectedNode.props.httpBody,
                  (v) => patchNode({ httpBody: v }))}
              </>}
              {selectedNode.type === 'signalEventListener'
                && field(tr('cmmn.fieldSignal'), tr('cmmn.awaitedSignalNameFlowableSignalRef'),
                  selectedNode.props.signalRef,
                  (v) => patchNode({ signalRef: v }))}
              {selectedNode.type === 'variableEventListener' && <>
                {field(tr('cmmn.fieldVariable'), tr('cmmn.variableNameTrackingChanges'),
                  selectedNode.props.variableName,
                  (v) => patchNode({ variableName: v }))}
                <div className="field">
                  <label>{tr('cmmn.changeType')} <Hint text={tr('cmmn.changeTypeThatTriggersTheListener')} /></label>
                  <SelectField size="sm" value={selectedNode.props.variableChangeType ?? ''}
                    aria-label={tr('cmmn.variableChangeType')}
                    onChange={(e) => patchNode({
                      variableChangeType: e.target.value || undefined,
                    })}>
                    <option value="">{tr('cmmn.allChanges')}</option>
                    <option value="create">{tr('cmmn.createOnly')}</option>
                    <option value="update">{tr('cmmn.updateOnly')}</option>
                    <option value="createAndUpdate">{tr('cmmn.createAndUpdate')}</option>
                  </SelectField>
                </div>
              </>}
              {selectedNode.type === 'genericEventListener' && <>
                {field(tr('cmmn.fieldChannel'), 'Inbound channel key (Event Registry).',
                  selectedNode.props.channelKey,
                  (v) => patchNode({ channelKey: v }))}
                {field(tr('cmmn.fieldCorrelation'), tr('cmmn.nameExprABMatchEventPayload'),
                  selectedNode.props.correlation,
                  (v) => patchNode({ correlation: v }), 'loanId=${loanId}')}
                {field(tr('cmmn.fieldMappingOut'), tr('cmmn.sourceTargetABEventPayloadInto'),
                  selectedNode.props.mappingOut,
                  (v) => patchNode({ mappingOut: v }))}
              </>}
              {selectedNode.type === 'caseFileItem' && <>
                {field(tr('cmmn.fieldDefinitionType'), tr('cmmn.definitionTypeOfTheCaseFileItemDefinition'),
                  selectedNode.props.definitionType,
                  (v) => patchNode({ definitionType: v }))}
                <div className="field">
                  <label>{tr('cmmn.multiplicity')} <Hint text={tr('cmmn.itemQuantityOMGTheOSSEngineDoes')} /></label>
                  <SelectField size="sm" value={selectedNode.props.multiplicity ?? 'ExactlyOne'}
                    aria-label={tr('cmmn.multiplicity')}
                    onChange={(e) => patchNode({ multiplicity: e.target.value })}>
                    {['ExactlyOne', 'ZeroOrOne', 'ZeroOrMore', 'OneOrMore',
                      'Unspecified'].map((m) => (
                      <option key={m} value={m}>{m}</option>
                    ))}
                  </SelectField>
                </div>
              </>}
              {['processTask', 'caseTask', 'decisionTask'].includes(selectedNode.type) && <>
                {field(selectedNode.type === 'caseTask' ? tr('cmmn.fieldMappingIn') : tr('cmmn.fieldMappingIn'),
                  'source=target; a=b.',
                  selectedNode.props.mappingIn, (v) => patchNode({ mappingIn: v }))}
                {field(tr('cmmn.fieldMappingOut'),
                  'source=target; a=b.',
                  selectedNode.props.mappingOut, (v) => patchNode({ mappingOut: v }))}
              </>}
              {(selectedNode.type === 'serviceTask'
                || selectedNode.props.serviceKey)
                && field(tr('cmmn.fieldService'), 'Service Registry key.', selectedNode.props.serviceKey,
                  (v) => patchNode({ serviceKey: v }))}
              {(selectedNode.type === 'genericEventListener'
                || selectedNode.props.eventKey)
                && field(tr('cmmn.fieldEvent'), 'Event Registry key.', selectedNode.props.eventKey,
                  (v) => patchNode({ eventKey: v }))}
              {(selectedNode.type === 'caseFileItem'
                || selectedNode.props.dataObjectKey)
                && field(tr('cmmn.fieldData'), 'Data Object key.', selectedNode.props.dataObjectKey,
                  (v) => patchNode({ dataObjectKey: v }))}
              {selectedNode.type === 'timerEvent' && <>
                {field(tr('cmmn.fieldTimer'), 'ISO-8601 duration, vd PT4H.',
                  selectedNode.props.timerDuration,
                  (v) => patchNode({ timerDuration: v }), 'PT4H')}
                {field(tr('cmmn.fieldTimerCycle'), tr('cmmn.iSO8601RepeatCycleEGR3'),
                  selectedNode.props.timerCycle,
                  (v) => patchNode({ timerCycle: v }), 'R3/PT1H')}
              </>}
              {(selectedNode.type === 'stage' || selectedNode.type === 'planFragment') && <>
                {field(tr('cmmn.fieldCompletion'), tr('cmmn.completionConditionEGApproved'),
                  selectedNode.props.completionCondition,
                  (v) => patchNode({ completionCondition: v }), '${approved}')}
                {selectedNode.type === 'stage' && (() => {
                  const steps = graph.nodes.filter(
                    (n) => n.props.parentId === selectedNode.id);
                  if (steps.length === 0) return null;
                  return (
                    <details className="field lifecycle-panel-steps-wrap">
                      <summary>{tr('cmmn.stageSteps')}: {steps.length}</summary>
                      <div className="lifecycle-panel-steps">
                        {steps.map((step) => (
                          <Btn variant="ghost" size="sm" key={step.id}
                            className="lifecycle-panel-step"
                            onClick={() => editorRef.current
                              ?.selectElement(step.id)}>
                            <span className="lifecycle-group-name">
                              {step.label}</span>
                          </Btn>
                        ))}
                      </div>
                    </details>
                  );
                })()}
                {flag(tr('cmmn.manualCompletion'), tr('cmmn.stageAutoCompletesWhenRequiredItemsAre'),
                  selectedNode.props.autoComplete, (v) => patchNode({ autoComplete: v }))}
              </>}
              {selectedNode.type !== 'stage' && (<>
                {field(tr('cmmn.fieldEntryCriterion'), tr('cmmn.sentryIfPartForThePlanItemTo'),
                  selectedNode.props.lifecycleCondition,
                  (v) => patchLifecycle({ lifecycleCondition: v || undefined }), '${approved}')}
                {['humanTask', 'task', 'serviceTask', 'scriptTask',
                  'httpTask', 'processTask', 'caseTask', 'decisionTask']
                  .includes(selectedNode.type) && (
                  <div className="field">
                    <label>{tr('cmmn.planFragment')} <Hint text={tr('cmmn.hintPlanFragment')} /></label>
                    <SelectField size="sm" aria-label={tr('cmmn.planFragment')}
                      value={graph.nodes.find((n) => n.id
                        === selectedNode.props.parentId
                        && n.type === 'planFragment')?.id ?? ''}
                      onChange={(e) => {
                        const fragmentId = e.target.value;
                        if (fragmentId) {
                          applyLifecycleGraph(moveLifecycleStepToProcess(
                            graph, selectedNode.id, fragmentId));
                        } else {
                          const projection = projectLifecycle(graph);
                          const stage = [...projection.primary,
                            ...projection.alternate].find((item) =>
                            item.steps.some((step) =>
                              step.node.id === selectedNode.id));
                          if (stage) {
                            applyLifecycleGraph(moveLifecycleStep(
                              graph, selectedNode.id, stage.node.id));
                          }
                        }
                        setEpoch((v) => v + 1);
                      }}>
                      <option value="">{tr('cmmn.noPlanFragment')}</option>
                      {graph.nodes.filter((n) => n.type === 'planFragment')
                        .map((fragment) => (
                          <option key={fragment.id} value={fragment.id}>
                            {fragment.label}
                          </option>
                        ))}
                    </SelectField>
                  </div>
                )}
              </>)}
              {/* Tùy chọn/Lặp lại ở panel chính như Lifecycle, không
                  giấu trong Nâng cao. */}
              {selectedNode.type !== 'stage' && <>
                {flag(tr('common.discretionary'), tr('cmmn.optionalItemInThePlanningTable'),
                  selectedNode.props.discretionary,
                  (v) => patchNode({ discretionary: v }))}
                {flag(tr('cmmn.repeatable'), tr('cmmn.repeatable6f17'), selectedNode.props.repeatable,
                  (v) => patchNode({ repeatable: v }))}
              </>}
              <details className="lifecycle-full-config">
                <summary>{tr('cmmn.advancedSettings')}</summary>
              {['humanTask', 'task', 'serviceTask', 'scriptTask', 'httpTask',
                'processTask', 'caseTask', 'decisionTask']
                .includes(selectedNode.type)
                && flag(tr('cmmn.blocking'), tr('cmmn.blockingTheStageWaitsForTasksTo'),
                  selectedNode.props.blocking ?? true,
                  (v) => patchNode({ blocking: v }))}
              {flag(tr('common.required'), tr('cmmn.mustComplete'), selectedNode.props.required,
                (v) => patchNode({ required: v }))}
              {flag(tr('cmmn.manualActivation'), tr('cmmn.manualActivation'),
                selectedNode.props.manualActivation,
                (v) => patchNode({ manualActivation: v }))}
              {field(tr('cmmn.fieldCompletionNeutral'),
                tr('cmmn.conditionWhenTrueTheItemDoesNot'),
                selectedNode.props.completionNeutralRule,
                (v) => patchNode({ completionNeutralRule: v }), '${optional}')}
              {field(tr('cmmn.fieldSecurityPolicy'), tr('cmmn.securityPolicyKeyAppliedToTheItem'),
                selectedNode.props.securityPolicyKey,
                (v) => patchNode({ securityPolicyKey: v }))}
              {field(tr('cmmn.fieldSequence'), tr('cmmn.sequenceKeyForNumbering'),
                selectedNode.props.sequenceKey,
                (v) => patchNode({ sequenceKey: v }))}
              {field(tr('cmmn.fieldBusinessStatus'), tr('cmmn.businessStateWhileTheItemRunsCompletes'),
                selectedNode.props.businessStatus,
                (v) => patchNode({ businessStatus: v }))}
              {field(tr('cmmn.fieldCaseViewPage'), tr('cmmn.pageKeyShowingTheCaseView'),
                selectedNode.props.caseViewPageKey,
                (v) => patchNode({ caseViewPageKey: v }))}
              {field(tr('cmmn.fieldCategory'), tr('cmmn.itemClassification'), selectedNode.props.category,
                (v) => patchNode({ category: v }))}
              {selectedNode.props.discretionary && (<>
                {field(tr('cmmn.fieldApplicability'),
                  tr('cmmn.conditionForTheItemToShowApply'),
                  selectedNode.props.applicabilityRule,
                  (v) => patchNode({ applicabilityRule: v }), '${amount > 1000}')}
                <div className="field">
                  <label>{tr('cmmn.planningTable')} <Hint text={tr('cmmn.stageOrHumanTaskContainingThisDiscretionary')} /></label>
                  <SelectField size="sm" value={selectedNode.props.discretionaryParentId ?? ''}
                    aria-label={tr('cmmn.planningTableOwner')}
                    onChange={(e) => patchNode({
                      discretionaryParentId: e.target.value || undefined,
                    })}>
                    <option value="">{tr('cmmn.nearestEnclosingStage')}</option>
                    {graph.nodes
                      .filter((n) => (n.type === 'stage' || n.type === 'humanTask')
                        && n.id !== selectedNode.id)
                      .map((n) => (
                        <option key={n.id} value={n.id}>
                          {n.label} ({n.type})
                        </option>
                      ))}
                  </SelectField>
                </div>
                {field(tr('cmmn.fieldPlanningGroup'),
                  tr('cmmn.nestedPlanningTableGroupPlanningTableIdBlankDirectly'),
                  selectedNode.props.planningTableId,
                  (v) => patchNode({ planningTableId: v || undefined }),
                  'vd: docsGroup')}
                {field(tr('cmmn.fieldGroupParent'),
                  tr('cmmn.groupParentParentPlanningGroupOrOwner'),
                  selectedNode.props.planningTableParentId,
                  (v) => patchNode({ planningTableParentId: v || undefined }),
                  'vd: reviewStage')}
              </>)}
              {field(tr('cmmn.fieldDocumentation'), tr('cmmn.elementDescription'), selectedNode.props.documentation,
                (v) => patchNode({ documentation: v }))}
              </details>
            </>
          ) : selectedEdge ? (
            <>
              <div className="bpmn-properties-title">
                <span>{selectedEdge.kind === 'entry'
                  ? tr('cmmn.fieldEntryCriterion') : 'Exit sentry'}</span>
              </div>
              <div className="field">
                <label>{tr('common.kind')} <Hint text={tr('cmmn.entryActivatesTheTargetExitEndsThe')} /></label>
                <SelectField size="sm" value={selectedEdge.kind} aria-label={tr('cmmn.sentryKind')}
                  onChange={(e) => editorRef.current?.updateEdge(selectedEdge.id,
                    { kind: e.target.value as 'entry' | 'exit' })}>
                  <option value="entry">{tr('cmmn.entry')}</option>
                  <option value="exit">{tr('cmmn.exit')}</option>
                </SelectField>
              </div>
              <div className="field">
                <label>{tr('common.on')} <Hint text={tr('cmmn.sourceEventTriggeringTheSentry')} /></label>
                <SelectField size="sm" value={selectedEdge.standardEvent
                    ?? defaultStandardEvent(
                      graph.nodes.find((n) => n.id === selectedEdge.source)
                        ?.type ?? 'humanTask')}
                  aria-label={tr('cmmn.standardEvent')}
                  onChange={(e) => editorRef.current?.updateEdge(selectedEdge.id,
                    { standardEvent: e.target.value })}>
                  {(() => {
                    const sourceType = graph.nodes
                      .find((n) => n.id === selectedEdge.source)?.type
                      ?? 'humanTask';
                    const events = standardEventsFor(sourceType);
                    return (selectedEdge.standardEvent
                      && !events.includes(selectedEdge.standardEvent)
                      ? [selectedEdge.standardEvent, ...events] : events)
                      .map((event) => (
                        <option key={event} value={event}>{event}</option>
                      ));
                  })()}
                </SelectField>
              </div>
              {field(tr('cmmn.fieldCondition'), 'ifPart, vd ${approved}.', selectedEdge.condition,
                (v) => editorRef.current?.updateEdge(selectedEdge.id, { condition: v }),
                '${approved}')}
              {field(tr('cmmn.fieldLabelName'), tr('cmmn.sentryLabel'), selectedEdge.label,
                (v) => editorRef.current?.updateEdge(selectedEdge.id, { label: v }))}
              <p className="muted">
                {graph.nodes.find((n) => n.id === selectedEdge.source)?.label}
                {' → '}
                {graph.nodes.find((n) => n.id === selectedEdge.target)?.label}
              </p>
            </>
          ) : (
            <>
              <div className="bpmn-properties-title">
                <span>{tr('common.case')}</span>
              </div>
              {field(tr('cmmn.fieldSecurityPolicy'), tr('cmmn.caseSecurityPolicyKey'),
                graph.caseProps?.securityPolicyKey,
                (v) => patchCase({ securityPolicyKey: v }),
                tr('cmmn.securityPolicyPlaceholder'))}
              <details className="lifecycle-full-config">
                <summary>{tr('cmmn.securityRules')}</summary>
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
              </details>
              <details className="lifecycle-full-config">
                <summary>{tr('cmmn.advancedSettings')}</summary>
              {field(tr('cmmn.fieldSequence'), tr('cmmn.sequenceKeyNumberingCases'),
                graph.caseProps?.sequenceKey,
                (v) => patchCase({ sequenceKey: v }))}
              {field(tr('cmmn.fieldSequenceVariable'), tr('cmmn.variableReceivingTheFormattedNumber'),
                graph.caseProps?.sequenceVariable,
                (v) => patchCase({ sequenceVariable: v }))}
              {field(tr('cmmn.fieldBusinessStatus'), tr('cmmn.defaultBusinessState'),
                graph.caseProps?.businessStatus,
                (v) => patchCase({ businessStatus: v }))}
              {field(tr('cmmn.fieldCaseViewPage'), tr('cmmn.pageKeyShowingTheCaseView'),
                graph.caseProps?.caseViewPageKey,
                (v) => patchCase({ caseViewPageKey: v }))}
              {field(tr('cmmn.fieldInitiator'), tr('cmmn.variableStoringTheInitiatorEGInitiator'),
                graph.caseProps?.initiator,
                (v) => patchCase({ initiator: v }), 'initiator')}
              {field(tr('cmmn.fieldCandidateStarters'), tr('cmmn.groupsAllowedToStartTheCaseComma'),
                graph.caseProps?.candidateStarterGroups,
                (v) => patchCase({ candidateStarterGroups: v }))}
              <div className="field">
                <label>{tr('cmmn.fieldCaseRoles')}</label>
                <CaseRolesEditor value={graph.caseProps?.caseRoles}
                  onChange={(caseRoles) => patchCase({ caseRoles })} />
              </div>
              {field(tr('cmmn.fieldCategory'), tr('cmmn.caseClassification'), graph.caseProps?.category,
                (v) => patchCase({ category: v }))}
              {flag(tr('cmmn.documentsOnRootOnly'),
                tr('cmmn.childCaseTaskDocumentsAttachToThe'),
                graph.caseProps?.documentsOnlyOnRootInstance === true
                  || String(graph.caseProps?.documentsOnlyOnRootInstance) === 'true',
                (v) => patchCase({ documentsOnlyOnRootInstance: v || undefined }))}
              {field(tr('cmmn.fieldDocumentFolder'),
                tr('cmmn.subfolderForUploadedFilesEGRecords'),
                graph.caseProps?.documentFolderPath,
                (v) => patchCase({ documentFolderPath: v }), tr('cmmn.recordsRoot'))}
              {field(tr('cmmn.fieldDocumentation'), tr('cmmn.caseDescription'),
                graph.caseProps?.documentation,
                (v) => patchCase({ documentation: v }))}
              </details>
              <div className="field">
                <label>{tr('common.dataContract')} <Hint text={tr('cmmn.oneNameTypePerLineTrailingRequired')} /></label>
                <TextAreaField mono rows={4} aria-label={tr('common.dataContract')}
                  placeholder={tr('cmmn.dataContractPlaceholder')}
                  value={formatDataContract(graph.variables)}
                  onChange={(e) => {
                    const variables = parseDataContract(e.target.value);
                    setGraph({
                      ...graphRef.current,
                      variables: variables.length ? variables : undefined,
                    });
                  }}  />
              </div>
              {whereUsed.length > 0 && (
                <div className="bpmn-properties-title">{tr('common.whereUsed')}</div>)}
              <div className="bpmn-where-used" aria-label={tr('cmmn.whereUsed')}>
                {whereUsed.map((item) => (
                  <Btn variant="ghost" size="sm" key={`${item.kind}-${item.key}`}
                    title={item.nodeIds
                      .map((id) => graph.nodes.find((n) => n.id === id)?.label ?? '')
                      .filter(Boolean).join(', ') || tr('common.case')}
                    disabled={item.nodeIds.length === 0}
                    onClick={() => item.nodeIds[0]
                      && editorRef.current?.focusDiffElement(item.nodeIds[0])}>
                    {item.kind === 'form' ? tr('common.form')
                      : item.kind === 'sla' ? 'SLA' : item.kind}
                    {item.nodeIds.length ? ` ·${item.nodeIds.length}` : ''}
                  </Btn>
                ))}
              </div>
            </>
          )}
        </aside>
      </div>
      {showSim && (
        <div className="modeling-run-panel" aria-label={tr('cmmn.caseSimulation')}>
          <div className="bpmn-sim-controls">
            <IconBtn label={tr('common.stepSimulation')}
              onClick={() => simRef.current && applySim(simRef.current.step())}>
              <StepForwardOutlined /></IconBtn>
            <IconBtn label={simPlaying ? 'Pause simulation' : 'Play simulation'}
              active={simPlaying}
              onClick={() => setSimPlaying((v) => !v)}>
              {simPlaying ? <PauseCircleOutlined /> : <PlayCircleOutlined />}
            </IconBtn>
            <IconBtn label={tr('common.resetSimulation')} onClick={resetSim}>
              <ReloadOutlined /></IconBtn>
            <span className="badge">
              {tr('common.step')} {simState?.stepCount ?? 0}
              {simState?.done ? ` · ${tr('common.done')}` : ''}
            </span>
            {(['available', 'active', 'completed', 'terminated'] as const)
              .map((status) => (
                <span key={status} className="badge">
                  {status === 'available' ? tr('caseViewLogic.ready')
                    : status === 'active' ? tr('common.running')
                      : status === 'completed' ? tr('common.done')
                        : tr('caseViewLogic.stopped')}{' '}
                  {Object.values(simState?.status || {})
                    .filter((v) => v === status).length}
                </span>
              ))}
            <Hint text={tr('cmmn.clickAUserTimerEventOnThe')} />
          </div>
          <div className="field">
            <label>{tr('common.variables')} <Hint text={tr('cmmn.caseVariablesJSONForSentryConditionCompletion')} /></label>
            <TextAreaField mono value={variablesText} aria-label={tr('cmmn.simulationVariablesJSON')}
              rows={3}
              onChange={(e) => {
                setVariablesText(e.target.value);
                try {
                  const variables = parseVariables(e.target.value);
                  if (simRef.current) {
                    applySim(simRef.current.setVariables(variables));
                  }
                } catch { /* JSON chưa hợp lệ: giữ biến cũ */ }
              }}  />
          </div>
          {simState && graph.nodes.some(
            (n) => simState.status[n.id] === 'available') && (
            <div className="bpmn-sim-choices" aria-label={tr('cmmn.triggerAvailable')}>
              {graph.nodes
                .filter((n) => simState.status[n.id] === 'available')
                .map((node) => (
                  <Btn variant="secondary" size="sm" key={node.id}
                    className="builder-mini"
                    onClick={() => simRef.current
                      && applySim(simRef.current.trigger(node.id))}>
                    {node.type === 'timerEvent'
                      ? <ClockCircleOutlined aria-hidden />
                      : <AimOutlined aria-hidden />} {node.label}
                  </Btn>
                ))}
            </div>
          )}
          {simState && simState.log.length > 0 && (
            <ol className="bpmn-sim-log" aria-label={tr('common.simulationLog')}>
              {simState.log.map((entry, index) => (
                <li key={index}>
                  <Btn variant="ghost" size="sm" className="bpmn-problem-link"
                    disabled={!entry.nodeId}
                    onClick={() => entry.nodeId
                      && editorRef.current?.focusDiffElement(entry.nodeId)}>
                    {entry.label}: {renderSimLogNote(entry)}
                  </Btn>
                </li>
              ))}
            </ol>
          )}
        </div>
      )}
      <Drawer open={showStart} onClose={() => setShowStart(false)}
        title={tr('cmmn.testStartCase')} size={340}
        aria-label={tr('cmmn.testStartCase')}>
        <div className="start-case-summary">
          <strong>{model.name}</strong>
          <span>
            {graph.nodes.filter((n) => n.type === 'stage').length}{' '}
            {tr('cmmn.stage').toLowerCase()} ·{' '}
            {graph.nodes.filter((n) => n.type !== 'stage'
              && n.type !== 'planFragment').length}{' '}
            {tr('common.step').toLowerCase()} ·{' '}
            {(graph.variables ?? []).length}{' '}
            {tr('common.variables').toLowerCase()}
          </span>
        </div>
        <div className="start-case-steps">
          <strong>{tr('cmmn.willRun')}</strong>
          <ol>
            {graph.nodes
              .filter((n) => (n.type === 'stage' || !n.props.parentId)
                && !WAITING_EVENT_TYPES.has(n.type))
              .slice(0, 8)
              .map((n) => <li key={n.id}>{n.label}</li>)}
          </ol>
          {graph.nodes.some((n) => WAITING_EVENT_TYPES.has(n.type)
            && !n.props.parentId) && (
            <>
              <strong>{tr('cmmn.waitingEvents')}</strong>
              <ul className="start-case-waiting">
                {graph.nodes
                  .filter((n) => WAITING_EVENT_TYPES.has(n.type)
                    && !n.props.parentId)
                  .slice(0, 8)
                  .map((n) => <li key={n.id}>{n.label}</li>)}
              </ul>
            </>
          )}
        </div>
        {(graph.variables ?? []).length > 0 && (
          <div className="start-variables">
            {(graph.variables ?? []).map((variable) => {
              let current: Record<string, unknown> = {};
              try { current = parseVariables(variablesText); } catch { /* JSON lỗi: trường trống */ }
              const value = current[variable.name];
              const setValue = (next: unknown) => {
                const merged = { ...current };
                if (next === undefined || next === '') delete merged[variable.name];
                else merged[variable.name] = next;
                setVariablesText(JSON.stringify(merged, null, 2));
                setVariablesError(null);
              };
              const label = `${variable.name}${variable.required ? ' *' : ''}`;
              return (
                <div className="field" key={variable.name}>
                  <label>{label}
                    {variable.type ? <span className="muted"> · {variable.type}</span> : null}
                  </label>
                  {variable.type === 'boolean' ? (
                    <CheckboxField label="" aria-label={label}
                      checked={value === true}
                      onChange={(e) => setValue(e.target.checked)}  />
                  ) : (
                    <TextField size="sm" aria-label={label}
                      type={variable.type === 'number'
                        || variable.type === 'integer' ? 'number' : 'text'}
                      value={value == null ? '' : String(value)}
                      onChange={(e) => setValue(
                        variable.type === 'number'
                          || variable.type === 'integer'
                          ? (e.target.value === ''
                            ? undefined : Number(e.target.value))
                          : e.target.value)}  />
                  )}
                </div>
              );
            })}
          </div>
        )}
        {/* Raw JSON is advanced-only (progressive disclosure): declared
            variables get short fields above; undeclared start variables
            stay one labelled click away, never the default surface. */}
        <details className="start-variables-advanced">
          <summary>{tr('cmmn.startVariablesAdvanced')}</summary>
          <div className="field">
            <label>{tr('common.variables')} <Hint text={tr('cmmn.caseVariablesJSONAtStart')} /></label>
            <TextAreaField mono value={variablesText} aria-label={tr('cmmn.variablesJSON')} rows={5}
              aria-invalid={variablesError ? true : undefined}
              onChange={(e) => {
                setVariablesText(e.target.value);
                setVariablesError(null);
              }}  />
            {variablesError && (
              <p className="field-error" role="alert">{variablesError}</p>
            )}
          </div>
        </details>
        <Btn variant="primary" size="sm" disabled={busy || loading}
          onClick={() => {
            let variables: Record<string, unknown>;
            try {
              variables = parseVariables(variablesText);
            } catch {
              setVariablesError(tr('cmmn.variablesJsonInvalid'));
              return;
            }
            void run(async () => {
              // Deploy is a deliberate separate action: start runs the
              // latest deployed definition; the backend answers 409
              // (deploy first) when nothing is deployed yet.
              try {
                await modelingApi.startCmmn(identity, key, variables, model.name);
              } catch (e) {
                if (e instanceof Error
                    && e.message.includes('has not been deployed')) {
                  throw new Error(tr('cmmn.deployFirst'));
                }
                throw e;
              }
              setStartResult(null);
              setShowStart(false);
              toastSuccessAction(tr('cmmn.startedOk'),
                tr('cmmn.openInWork'), () => {
                  window.location.hash = '#/tasks/open';
                });
            });
          }}>
          <PlayCircleOutlined aria-hidden /> {tr('cmmn.startCase')}
        </Btn>
        {startResult && <pre>{startResult}</pre>}
      </Drawer>
    </section>
  );
}
