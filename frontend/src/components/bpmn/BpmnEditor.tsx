import { t as tr, useLocale } from '../../i18n';
import { DS_TOKENS } from '../../designSystem';
import { Btn, CheckboxField, SelectField, TextAreaField, TextField } from '../../ui';
import { useEffect, useMemo, useRef, useState } from 'react';
import {
  AimOutlined, AlertOutlined, ApiOutlined, ApartmentOutlined,
  AppstoreAddOutlined, ArrowUpOutlined, AuditOutlined,
  BlockOutlined, BorderHorizontalOutlined, BorderOuterOutlined,
  BranchesOutlined, CarryOutOutlined,
  ClockCircleOutlined, CloseCircleOutlined, CloseOutlined,
  ClusterOutlined, CodeOutlined, ColumnWidthOutlined, CompassOutlined,
  ContactsOutlined, ContainerOutlined, DatabaseOutlined,
  DeleteOutlined, DeploymentUnitOutlined, DiffOutlined,
  DisconnectOutlined, DownloadOutlined, ExclamationCircleOutlined,
  ExpandOutlined, ExportOutlined, FieldTimeOutlined, FileOutlined,
  FilterOutlined, ForkOutlined, FunnelPlotOutlined, GatewayOutlined,
  GroupOutlined, HighlightOutlined, HistoryOutlined, ImportOutlined,
  InboxOutlined, LayoutOutlined, LinkOutlined, LockOutlined, LoginOutlined,
  LogoutOutlined, MailOutlined, MessageOutlined, MinusCircleOutlined,
  NodeIndexOutlined, NotificationOutlined, PartitionOutlined,
  PauseCircleOutlined, PhoneOutlined, PlayCircleOutlined,
  ProfileOutlined, RadarChartOutlined, RollbackOutlined,
  SendOutlined, SlidersOutlined, SolutionOutlined, StopOutlined,
  SubnodeOutlined, SwapOutlined, SyncOutlined, TableOutlined,
  TeamOutlined, ThunderboltOutlined, UngroupOutlined, UnlockOutlined,
  WarningOutlined,
  UpCircleOutlined, UserOutlined, WifiOutlined,
  AlignCenterOutlined, AlignLeftOutlined, AlignRightOutlined,
  EditOutlined, MinusOutlined, PlusOutlined, RedoOutlined,
  SaveOutlined, SearchOutlined, SelectOutlined,
  StepForwardOutlined, UndoOutlined, UploadOutlined,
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
  ToolbarOverflowMenu, ToolbarSeparator,
  XmlCodeEditor,
  describeError, downloadText, parseVariables, readFileText,
} from '../modelingShared';
import {
  BPMN_ACTIVITY_TYPES, BPMN_CHOREOGRAPHY_TYPES, BPMN_CONVERSATION_TYPES,
  BPMN_END_TYPES, BPMN_NODE_TYPES, BPMN_START_TYPES, BpmnGraph,
  BpmnNode, BpmnNodeProps, BpmnNodeType, isBoundary, starterBpmnGraph,
  nodeSize, normalizeBpmnGraph,
} from './model';
import {
  bpmnGraphDiff, bpmnGraphToXml, bpmnLocalProblemItems, bpmnWhereUsed,
  bpmnXmlToGraph,
} from './xml';
import { BpmnCanvasEditor, BpmnSelection, createBpmnEditor } from './diagram';
import { BpmnSimulation, SimState } from './simulation';
import { bpmnValidateUsesStored } from './validateTarget';
import {
  bpmnProblemElementId, bpmnProblemText, bpmnServerProblemsNotInLocal,
} from './problemText';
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
import { api as serviceApi, slaApi } from '../../api/client';
import { workApi } from '../../formspike/api';

/** Icon palette mot nghia (UI-army round3): antd SVG, moi loai mot
 * icon rieng, khong glyph Unicode/emoji trung. */
const PALETTE_GLYPH: Record<BpmnNodeType, React.ReactNode> = {
  startEvent: <PlayCircleOutlined aria-hidden />,
  messageStart: <MailOutlined aria-hidden />,
  intermediateMessage: <MessageOutlined aria-hidden />,
  boundaryTimer: <ClockCircleOutlined aria-hidden />,
  boundaryError: <ThunderboltOutlined aria-hidden />,
  boundaryMessage: <NotificationOutlined aria-hidden />,
  endEvent: <StopOutlined aria-hidden />,
  userTask: <UserOutlined aria-hidden />,
  serviceTask: <ApiOutlined aria-hidden />,
  scriptTask: <CodeOutlined aria-hidden />,
  dmnTask: <TableOutlined aria-hidden />,
  auditTask: <AuditOutlined aria-hidden />,
  callActivity: <DeploymentUnitOutlined aria-hidden />,
  exclusiveGateway: <GatewayOutlined aria-hidden />,
  parallelGateway: <BranchesOutlined aria-hidden />,
  subProcess: <BlockOutlined aria-hidden />,
  adHocSubProcess: <UngroupOutlined aria-hidden />,
  pool: <BorderOuterOutlined aria-hidden />,
  lane: <BorderHorizontalOutlined aria-hidden />,
  timerStart: <HistoryOutlined aria-hidden />,
  intermediateTimer: <FieldTimeOutlined aria-hidden />,
  boundaryCompensation: <RollbackOutlined aria-hidden />,
  errorEnd: <CloseCircleOutlined aria-hidden />,
  terminateEnd: <MinusCircleOutlined aria-hidden />,
  compensateEnd: <SyncOutlined aria-hidden />,
  sendTask: <SendOutlined aria-hidden />,
  receiveTask: <InboxOutlined aria-hidden />,
  manualTask: <CarryOutOutlined aria-hidden />,
  inclusiveGateway: <NodeIndexOutlined aria-hidden />,
  eventGateway: <AimOutlined aria-hidden />,
  dataObject: <FileOutlined aria-hidden />,
  textAnnotation: <HighlightOutlined aria-hidden />,
  signalStart: <WifiOutlined aria-hidden />,
  signalCatch: <RadarChartOutlined aria-hidden />,
  signalThrow: <AlertOutlined aria-hidden />,
  boundarySignal: <ExclamationCircleOutlined aria-hidden />,
  escalationStart: <UpCircleOutlined aria-hidden />,
  boundaryEscalation: <ArrowUpOutlined aria-hidden />,
  escalationThrow: <ForkOutlined aria-hidden />,
  conditionalStart: <FilterOutlined aria-hidden />,
  conditionalCatch: <FunnelPlotOutlined aria-hidden />,
  boundaryConditional: <SlidersOutlined aria-hidden />,
  linkCatch: <LoginOutlined aria-hidden />,
  linkThrow: <LogoutOutlined aria-hidden />,
  complexGateway: <PartitionOutlined aria-hidden />,
  dataStore: <DatabaseOutlined aria-hidden />,
  dataInput: <ImportOutlined aria-hidden />,
  dataOutput: <ExportOutlined aria-hidden />,
  group: <GroupOutlined aria-hidden />,
  task: <ProfileOutlined aria-hidden />,
  businessRuleTask: <SolutionOutlined aria-hidden />,
  boundaryCancel: <DisconnectOutlined aria-hidden />,
  cancelEnd: <CloseOutlined aria-hidden />,
  multipleStart: <AppstoreAddOutlined aria-hidden />,
  multipleCatch: <ClusterOutlined aria-hidden />,
  parallelMultipleCatch: <ApartmentOutlined aria-hidden />,
  multipleBoundary: <SubnodeOutlined aria-hidden />,
  choreographyTask: <SwapOutlined aria-hidden />,
  subChoreography: <ContainerOutlined aria-hidden />,
  callChoreography: <LinkOutlined aria-hidden />,
  conversation: <TeamOutlined aria-hidden />,
  subConversation: <ContactsOutlined aria-hidden />,
  callConversation: <PhoneOutlined aria-hidden />,
};



/**
 * CSS cục bộ BPMN editor (không chạm styles.css dùng chung):
 * context pad nằm trên node thay vì đè node; mobile ẩn minimap
 * (canvas hẹp, fit-to-view đã trọn sơ đồ — minimap chỉ che nội
 * dung) + panel cấu hình thành bottom sheet trong viewport
 * khi có node/flow được chọn (trước đây cả hai dưới fold).
 */
const BPMN_LOCAL_CSS = `
.bpmn-editor .bpmn-canvas .djs-context-pad.open{
  transform:translate(calc(-100% - 4px),calc(-100% - 8px));
  max-width:min(92vw,440px);z-index:7}
.bpmn-editor .bpmn-properties-close{display:none}
@media (max-width:640px){
  .bpmn-editor .bpmn-canvas-wrap .bpmn-minimap{display:none}
  .bpmn-editor .bpmn-diff-panel{width:min(300px,calc(100% - 16px));
    right:8px;top:8px}
  .bpmn-editor .bpmn-canvas-wrap-diff .bpmn-minimap{display:none}
  .bpmn-editor .bpmn-layout-selected{padding-bottom:44dvh}
  .bpmn-editor .bpmn-properties-selected{position:fixed;left:8px;
    right:8px;bottom:max(8px,env(safe-area-inset-bottom));z-index:60;
    height:auto;max-height:42dvh;overflow-y:auto;border-radius:12px;
    box-shadow:0 12px 32px rgba(15,40,50,.28)}
  .bpmn-editor .bpmn-properties-selected .bpmn-properties-close{
    display:inline-flex;position:sticky;top:0;float:right;z-index:2;
    background:var(--surface,#fff)}
}
`;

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
      const friendly = fields.map((f) => f === 'x' || f === 'y' ? tr('common.position')
        : f === 'label' ? tr('common.name') : f.replace(/^props\./, ''));
      items.push({
        kind: 'change',
        label: `${node.label || node.id}: ${[...new Set(friendly)].join(', ') || tr('common.properties')}`,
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
    <svg className="bpmn-minimap" data-region="bpmn.minimap" aria-label={tr('common.minimap')} role="img"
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
            fill="none" stroke={DS_TOKENS.color.diagramEdge} strokeWidth={Math.max(boundsW / 160, 2)} />
        );
      })}
      {sortedNodes.map((node) => {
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
 * Chưa có definition (model mới) thì bắt đầu từ graph khởi đầu
 * Bắt đầu → Kết thúc, không graph mẫu, không banner/popup lỗi.
 */
/**
 * Tổng quan quy trình khi chưa chọn phần tử (UI9C): số bước/luồng,
 * đếm theo loại (bấm để chọn phần tử đầu tiên của loại), trạng thái
 * kiểm tra thật (local + server problems). Trước đây panel phải
 * trống nửa màn hình dưới ô dữ liệu đầu vào.
 */
function BpmnOverview({ graph, problemCount, onSelect }: {
  graph: BpmnGraph;
  problemCount: number;
  onSelect: (id: string) => void;
}) {
  const byType = new Map<string, { count: number; firstId: string }>();
  for (const node of graph.nodes) {
    const entry = byType.get(node.type);
    if (entry) entry.count += 1;
    else byType.set(node.type, { count: 1, firstId: node.id });
  }
  return (
    <div className="bpmn-overview">
      <p className="muted bpmn-overview-hint">{tr('bpmn.overviewHint')}</p>
      <dl className="builder-overview-stats">
        <div>
          <dt>{tr('bpmn.overviewSteps')}</dt>
          <dd>{graph.nodes.length}</dd>
        </div>
        <div>
          <dt>{tr('bpmn.overviewFlows')}</dt>
          <dd>{graph.edges.length}</dd>
        </div>
        <div>
          <dt>{tr('bpmn.overviewValidate')}</dt>
          <dd>
            <span aria-hidden
              className={`status-dot ${problemCount ? 'dirty' : 'clean'}`} />
            {' '}{problemCount
              ? tr('bpmn.overviewProblems', [problemCount])
              : tr('bpmn.overviewValid')}
          </dd>
        </div>
      </dl>
      <div className="bpmn-properties-title">{tr('bpmn.overviewByType')}</div>
      <div className="bpmn-overview-types">
        {[...byType.entries()].map(([type, entry]) => (
          <Btn variant="ghost" size="sm" key={type}
            className="bpmn-overview-type"
            onClick={() => onSelect(entry.firstId)}>
            <span>{BPMN_NODE_TYPES[type as BpmnNodeType]?.label ?? type}</span>
            <span className="badge">{entry.count}</span>
          </Btn>
        ))}
      </div>
    </div>
  );
}

export function BpmnEditor({ identity, model, onDirtyChange, active = true }: {
  identity: Identity;
  model: DesignModel;
  onDirtyChange?: (dirty: boolean) => void;
  /**
   * Tab đang hiển thị. Editor của tab ẩn vẫn mounted (giữ bản sửa dở)
   * nhưng không được save/validate/deploy/start: hành động phải thuộc
   * model đang thấy, không phải model cũ trong tab ẩn (ui-1).
   */
  active?: boolean;
}) {
  const key = model.refKey;
  const [graph, setGraph] = useState<BpmnGraph>(() => starterBpmnGraph());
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
  const [refNames, setRefNames] = useState<Record<string, string>>({});
  const [formOptions, setFormOptions] = useState<
    { key: string; name: string }[]>([]);
  useEffect(() => {
    let cancelled = false;
    const collect = (kind: string, rows: {
      key: string;
      name?: string | { vi?: string; en?: string } | null;
    }[]) => {
      if (cancelled) return;
      setRefNames((prev) => {
        const next = { ...prev };
        for (const row of rows) {
          const name = typeof row.name === 'string'
            ? row.name : row.name?.vi || row.name?.en;
          if (name) next[`${kind}:${row.key}`] = name;
        }
        return next;
      });
    };
    // Each source is optional (permission/availability): a missing
    // source falls back to a humanized label, never the raw key.
    workApi.listFormDefinitions(identity)
      .then((rows) => {
        collect('form', rows);
        if (!cancelled) {
          setFormOptions(rows.map((row) => ({
            key: row.key,
            name: (typeof row.name === 'string'
              ? row.name : row.name?.vi || row.name?.en) || row.key,
          })));
        }
      }).catch(() => undefined);
    serviceApi.listDefinitions(identity)
      .then((rows) => collect('service', rows)).catch(() => undefined);
    slaApi.listDefinitions(identity)
      .then((rows) => collect('sla', rows)).catch(() => undefined);
    modelingApi.listDefinitions(identity, 'dmn')
      .then((rows) => collect('decision', rows)).catch(() => undefined);
    modelingApi.listDefinitions(identity, 'bpmn')
      .then((rows) => collect('process', rows)).catch(() => undefined);
    return () => { cancelled = true; };
  }, [identity]);
  const refDisplayName = (kind: string, refKey: string): string =>
    refNames[`${kind}:${refKey}`]
    ?? refKey.replace(/([a-z0-9])([A-Z])/g, '$1 $2')
      .replace(/[-_]+/g, ' ')
      .replace(/^./, (c) => c.toUpperCase());
  const serverProblems = bpmnServerProblemsNotInLocal(
    localProblemItems.map((item) => item.message), problems, graph);
  const problemCount = localProblemItems.length + serverProblems.length;
  // Banner thường trực -> toast; lock/conflict có nút hành động trong toast.
  useToastNotice(notice, error, 'success', warning);
  const lockToastShown = useRef<string | null>(null);
  useEffect(() => {
    if (lockError && lockToastShown.current !== lockError) {
      lockToastShown.current = lockError;
      toastActionError(lockError, tr('bpmn.loadLatestVersion'), () => {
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

  // Element search feedback is immediate: matches highlight on the
  // canvas while typing, not only after picking a result
  // (ui-fresh-5, NN/g #1).
  useEffect(() => {
    editorRef.current?.setSearchMarkers(
      searchResults.map((node) => node.id));
  }, [searchResults, canvasEpoch]);

  // Simulation log lines are baked in the locale they were created
  // in; switching language restarts the simulation so the log never
  // mixes locales (ui-fresh-2).
  const locale = useLocale();
  const simLocaleRef = useRef(locale);
  useEffect(() => {
    if (simLocaleRef.current === locale) return;
    simLocaleRef.current = locale;
    if (simRef.current) resetSim();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [locale]);

  // Test-run / simulation panels open below the canvas; bring the
  // panel into the viewport instead of leaving it under the fold
  // with no sign anything opened (ui-fresh-5).
  const runPanelRef = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (showStart || showSim) {
      runPanelRef.current?.scrollIntoView({
        behavior: 'smooth', block: 'nearest',
      });
    }
  }, [showStart, showSim]);

  useEffect(() => { versionRef.current = version; }, [version]);

  // Load definition theo refKey; chưa có definition = model mới:
  // graph khởi đầu, không banner cảnh báo (trạng thái bình thường,
  // ui-4), Save tạo definition mới.
  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    modelingApi.getDefinition(identityRef.current, 'bpmn', key)
      .then(async (definition) => {
        const loaded = normalizeBpmnGraph(parseContent(definition.content))
          ?? (definition.xml ? await bpmnXmlToGraph(definition.xml) : null)
          ?? starterBpmnGraph();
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
          const fallback = starterBpmnGraph();
          initialGraphRef.current = fallback;
          setGraph(fallback);
          setSavedSnapshot(null);
          setVersion(null);
          setWarning(null);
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
        // Model mới chưa lưu: chưa có definition để khóa, không popup
        // lỗi lock che toolbar (ui-4).
        if (isNotFound(e)) { setLockError(null); return; }
        setLockError(e instanceof FormApiError && e.status === 409
          ? tr('bpmn.modelIsLockedLocalEditingIsAllowed', [e.message])
          : tr('common.couldNotAcquireLock', [describeError(e)]));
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
        // Chưa có version = model mới, không cảnh báo; lỗi khác mới báo.
        if (!isNotFound(e)) {
          setWarning(tr('bpmn.couldNotLoadBPMNVersionList',
            [key, describeError(e)]));
        }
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
          tr('common.lockLost', [describeError(e)])));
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
    // UI9C: fit ban đầu trọn sơ đồ, không sàn scale cắt phải graph
    // rộng (finding UI9B: node cuối ngoài khung). Graph rất rộng
    // nhãn nhỏ là chế độ tổng quan; nút phóng to/minimap để đọc.
    const initialFit = () => editor.zoomFit();
    // Canvas ẩn (mode XML/tab khác): zoomFit với width 0 cho scale NaN.
    if (canvasRef.current.clientWidth > 0) initialFit();
    // Refit once layout settles: on narrow screens the palette strip
    // and wrapped toolbar resize the canvas after first paint, which
    // otherwise leaves the diagram clipped at the right edge.
    const refit = window.requestAnimationFrame(() => {
      if (canvasRef.current && canvasRef.current.clientWidth > 0) {
        initialFit();
        setViewport(editor.getViewport());
      }
    });
    setViewport(editor.getViewport());
    let wasHidden = canvasRef.current.clientWidth === 0;
    let lastWidth = canvasRef.current.clientWidth;
    const observer = new ResizeObserver(() => {
      const width = canvasRef.current?.clientWidth ?? 0;
      const hidden = width === 0;
      if ((wasHidden && !hidden) || Math.abs(width - lastWidth) > 48) {
        initialFit();
        setViewport(editor.getViewport());
      }
      wasHidden = hidden;
      lastWidth = width;
    });
    observer.observe(canvasRef.current);
    return () => {
      window.cancelAnimationFrame(refit);
      observer.disconnect();
      editor.destroy();
      editorRef.current = null;
    };
  }, [canvasEpoch, loading]);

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
        setNotice(tr('bpmn.xMLAppliedToTheCanvas'));
      });
    }
  };

  const save = async (): Promise<number> => {
    if (!active) throw new Error(tr('bpmn.problemGeneric'));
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
          tr('bpmn.saveConflict', [e.errorCode, e.message])
          + tr('bpmn.openDiffToCompareServerVersionsOr'));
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
      setNotice(tr('common.lockReleased'));
    } else {
      setLock(await modelingApi.acquireLock(identity, 'bpmn', key));
      setLockError(null);
      setNotice(tr('bpmn.modelLockHeld'));
    }
  });

  const reloadLatest = () => run(async () => {
    const definition = await modelingApi.getDefinition(identity, 'bpmn', key);
    const loaded = normalizeBpmnGraph(parseContent(definition.content))
      ?? (definition.xml ? await bpmnXmlToGraph(definition.xml) : null)
      ?? starterBpmnGraph();
    initialGraphRef.current = loaded;
    setGraph(loaded);
    setSavedSnapshot(JSON.stringify(loaded));
    setVersion(definition.version);
    setWarning(null);
    setSelection(null);
    setCanvasEpoch((epoch) => epoch + 1);
    setNotice(tr('bpmn.loadedTheLatestVLocalEditsDiscarded', [definition.version]));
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
      throw new Error(tr('common.theServerVersionHasNoGraphContent'));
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
    if (!active) return;
    if (dirty || version == null || !definitionHasXml) await save();
    const result = await modelingApi.deployBpmn(identity, key);
    setDeployedVersion(result.version);
    setNotice(tr('bpmn.deployedV', [model.name, result.version]));
  };

  const onValidate = () => { if (active) void run(async () => {
    // Verdict must match Deploy (§7.1): clean saved model validates
    // the stored content/XML pair Deploy will use, not XML freshly
    // regenerated from the graph (which hides stored divergence).
    let result;
    if (bpmnValidateUsesStored({ dirty, version, definitionHasXml })) {
      result = await modelingApi.validate(identity, 'bpmn', key, {});
    } else {
      const current = await applyXml();
      const xml = await bpmnGraphToXml(current, key, model.name);
      result = await modelingApi.validate(identity, 'bpmn', key, {
        content: current, xml,
      });
    }
    setProblems(result.problems ?? []);
    setShowProblems(true);
    if (result.valid) toastSuccess(tr('common.validateOK'));
    else toastWarning(tr('common.validateFoundProblems', [result.problems?.length ?? 0]));
  }); };

  const onStart = () => { if (active) void run(async () => {
    const variables = parseVariables(variablesText);
    if (dirty || deployedVersion == null) await deploy();
    const result = await modelingApi.startBpmn(identity, key, variables);
    setStartResult(JSON.stringify(result, null, 2));
    setNotice(tr('common.startedfa5d', [model.name]));
  }); };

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
      setNotice(tr('common.importedSaveDeploy', [file.name]));
    } catch (e) {
      setError(tr('bpmn.importError', [describeError(e)]));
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
      <TextField size="sm" value={value ?? ''} placeholder={placeholder}
        aria-label={label}
        onChange={(e) => onChange(e.target.value)}  />
    </div>
  );

  return (
    <section className="card modeling-editor bpmn-editor">
      <style>{BPMN_LOCAL_CSS}</style>
      {/* UI-army round3: toolbar 14 cum thay duoc (toggle, undo, redo,
          zoom-fit/in/out, can-chinh, tim, xoa, lock, luu, kiem tra,
          trien khai, tran) + StatusDot chi bao; hanh dong phu vao menu
          tran co nhan chu, separator tach cum. */}
      <div className="modeling-toolbar" data-region="bpmn.toolbar" data-row>
        <CanvasXmlToggle mode={editMode} onMode={switchMode} />
        <ToolbarSeparator />
        <IconBtn label={tr('common.undo')} disabled={!canUndoRedo.undo || editMode === 'xml'}
          onClick={() => editorRef.current?.undo()}><UndoOutlined /></IconBtn>
        <IconBtn label={tr('common.redo')} disabled={!canUndoRedo.redo}
          onClick={() => editorRef.current?.redo()}><RedoOutlined /></IconBtn>
        <ToolbarSeparator />
        <IconBtn label={tr('common.zoomFit')}
          onClick={() => editorRef.current?.zoomFit()}><ExpandOutlined /></IconBtn>
        <IconBtn label={tr('common.zoomIn')}
          onClick={() => editorRef.current?.zoomBy(1.2)}><ZoomInOutlined /></IconBtn>
        <IconBtn label={tr('common.zoomOut')}
          onClick={() => editorRef.current?.zoomBy(1 / 1.2)}><ZoomOutOutlined /></IconBtn>
        <ToolbarSeparator />
        <ToolbarOverflowMenu label={tr('bpmn.alignMenu')} align="left"
          className="toolbar-mobile-overflow"
          trigger={<><AlignLeftOutlined aria-hidden /> {tr('bpmn.alignMenu')}</>}
          items={[
            { key: 'lasso', label: tr('bpmn.lassoMultiSelect'),
              icon: <SelectOutlined aria-hidden />,
              onClick: () => editorRef.current?.startLasso() },
            { key: 'left', label: tr('bpmn.alignLeftSelect2'),
              icon: <AlignLeftOutlined aria-hidden />,
              onClick: () => editorRef.current?.alignSelected('left') },
            { key: 'center', label: tr('bpmn.alignMiddleVertically'),
              icon: <AlignCenterOutlined aria-hidden />,
              onClick: () => editorRef.current?.alignSelected('center') },
            { key: 'right', label: tr('common.alignRight'),
              icon: <AlignRightOutlined aria-hidden />,
              onClick: () => editorRef.current?.alignSelected('right') },
            { key: 'middle', label: tr('common.alignCenterHorizontally'),
              icon: <VerticalAlignMiddleOutlined aria-hidden />,
              onClick: () => editorRef.current?.alignSelected('middle') },
            { key: 'distribute',
              label: tr('bpmn.distributeEvenlyHorizontallySelect3'),
              icon: <ColumnWidthOutlined aria-hidden />,
              onClick: () => editorRef.current?.distributeSelected('x') },
            { key: 'autoLayout', label: tr('common.autoLayout'),
              icon: <LayoutOutlined aria-hidden />,
              onClick: () => editorRef.current?.autoLayout() },
          ]} />
        <span className="bpmn-search">
          <SearchOutlined aria-hidden />
          <TextField size="sm" value={search} aria-label={tr('common.searchElements')} placeholder={tr('bpmn.searchInDiagram')}
            onChange={(e) => setSearch(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'Enter' && searchResults[0]) {
                editorRef.current?.selectElement(searchResults[0].id);
                setSearch('');
              }
              if (e.key === 'Escape') setSearch('');
            }}  />
          {search.trim() && (
            <span className="bpmn-search-results" role="listbox"
              aria-label={tr('common.searchElements')}>
              {searchResults.length === 0 && (
                <span className="bpmn-search-empty">
                  {tr('bpmn.searchNoResults')}
                </span>
              )}
              {searchResults.map((node) => (
                <Btn variant="ghost" size="sm" key={node.id} role="option"
                  aria-selected="false" title={node.label}
                  onClick={() => {
                    editorRef.current?.selectElement(node.id);
                    setSearch('');
                  }}>
                  {PALETTE_GLYPH[node.type]} {node.label}
                </Btn>
              ))}
            </span>
          )}
        </span>
        <ToolbarSeparator />
        <IconBtn label={tr('bpmn.deleteSelectedElement')} danger
          className="toolbar-mobile-overflow" disabled={!selection}
          onClick={() => editorRef.current?.removeSelected()}><DeleteOutlined /></IconBtn>
        <span className="modeling-toolbar-spacer" />
        <StatusDot dirty={dirty} deployedVersion={deployedVersion} />
        <ModelingLockButton lock={lock} me={identity.user || 'anonymous'}
          className="toolbar-mobile-overflow"
          disabled={busy || loading} onToggle={() => void toggleLock()} />
        <Btn variant="primary" size="sm" className="builder-mini editor-save-btn"
          icon={<SaveOutlined aria-hidden />} dataIcon="save"
          aria-label={tr('common.saveDefinition')}
          disabled={busy || loading || !active}
          onClick={() => void run(async () => {
            setNotice(tr('common.savedV', [model.name, await save()]));
          })}>{tr('common.save')}</Btn>
        <Btn variant="secondary" size="sm"
          className="builder-mini toolbar-mobile-overflow"
          disabled={busy || loading || !active} aria-label={tr('common.validate')}
          onClick={() => void onValidate()}>
          {tr('common.validate')}
          {problemCount > 0 && (
            <span className="problem-badge" aria-label={`${problemCount} problem`}>
              {problemCount}
            </span>
          )}</Btn>
        <Btn variant="secondary" size="sm"
          className="builder-mini toolbar-mobile-overflow"
          disabled={busy || loading || !active} aria-label={tr('common.deploy')}
          onClick={() => void run(deploy)}>
          {tr('common.deploy')}</Btn>
        {/* Round4 discoverability: Mo phong/Chay thu co nhan chu
            ngoai menu tran (carry-over round3 #5), aria-pressed khi
            panel dang mo; handler giu nguyen. */}
        <Btn variant="secondary" size="sm"
          className={`builder-mini toolbar-run-btn toolbar-mobile-overflow${showSim ? ' active' : ''}`}
          aria-label={tr('bpmn.simulate')} aria-pressed={showSim}
          onClick={() => {
            setShowSim((v) => !v);
            if (!showSim && !simRef.current) resetSim();
          }}>
          {tr('bpmn.simulate')}</Btn>
        <Btn variant="secondary" size="sm"
          className={`builder-mini toolbar-run-btn toolbar-mobile-overflow${showStart ? ' active' : ''}`}
          aria-label={tr('bpmn.startTest')} aria-pressed={showStart}
          onClick={() => setShowStart((v) => !v)}>
          {tr('bpmn.startTest')}</Btn>
        <ToolbarOverflowMenu label={tr('work.moreActions')} items={[
          // UI Gate mobile 2026-12-24: hành động phụ ẩn khỏi
          // toolbar <=640px hiện lại ở đây (class mobile-only,
          // desktop không thấy trùng). Handler dùng chung nút gốc.
          { key: 'validate', label: tr('common.validate'),
            className: 'toolbar-mobile-only-item',
            disabled: busy || loading || !active,
            icon: <CarryOutOutlined aria-hidden />,
            onClick: () => void onValidate() },
          { key: 'deploy', label: tr('common.deploy'),
            className: 'toolbar-mobile-only-item',
            disabled: busy || loading || !active,
            icon: <DeploymentUnitOutlined aria-hidden />,
            onClick: () => void run(deploy) },
          { key: 'simulate', label: tr('bpmn.simulate'), active: showSim,
            className: 'toolbar-mobile-only-item',
            icon: <PlayCircleOutlined aria-hidden />,
            onClick: () => {
              setShowSim((v) => !v);
              if (!showSim && !simRef.current) resetSim();
            } },
          { key: 'startTest', label: tr('bpmn.startTest'), active: showStart,
            className: 'toolbar-mobile-only-item',
            icon: <StepForwardOutlined aria-hidden />,
            onClick: () => setShowStart((v) => !v) },
          { key: 'lock',
            label: lock?.locked
              ? (lock.owner === (identity.user || 'anonymous')
                ? tr('modeling.lockedByMe')
                : tr('modeling.lockedBy', [lock.owner ?? '—']))
              : tr('modeling.holdLock'),
            className: 'toolbar-mobile-only-item',
            active: Boolean(lock?.locked
              && lock.owner === (identity.user || 'anonymous')),
            disabled: busy || loading,
            icon: lock?.locked
              ? <LockOutlined aria-hidden />
              : <UnlockOutlined aria-hidden />,
            onClick: () => void toggleLock() },
          { key: 'delete', label: tr('bpmn.deleteSelectedElement'),
            className: 'toolbar-mobile-only-item', danger: true,
            disabled: !selection,
            icon: <DeleteOutlined aria-hidden />,
            onClick: () => editorRef.current?.removeSelected() },
          { key: 'lasso', label: tr('bpmn.lassoMultiSelect'),
            className: 'toolbar-mobile-only-item',
            icon: <SelectOutlined aria-hidden />,
            onClick: () => editorRef.current?.startLasso() },
          { key: 'alignLeft', label: tr('bpmn.alignLeftSelect2'),
            className: 'toolbar-mobile-only-item',
            icon: <AlignLeftOutlined aria-hidden />,
            onClick: () => editorRef.current?.alignSelected('left') },
          { key: 'alignCenter', label: tr('bpmn.alignMiddleVertically'),
            className: 'toolbar-mobile-only-item',
            icon: <AlignCenterOutlined aria-hidden />,
            onClick: () => editorRef.current?.alignSelected('center') },
          { key: 'alignRight', label: tr('common.alignRight'),
            className: 'toolbar-mobile-only-item',
            icon: <AlignRightOutlined aria-hidden />,
            onClick: () => editorRef.current?.alignSelected('right') },
          { key: 'autoLayout', label: tr('common.autoLayout'),
            className: 'toolbar-mobile-only-item',
            icon: <LayoutOutlined aria-hidden />,
            onClick: () => editorRef.current?.autoLayout() },
          { key: 'minimap', label: tr('common.minimap'), active: showMinimap,
            icon: <CompassOutlined aria-hidden />,
            onClick: () => setShowMinimap((v) => !v) },
          ...(hasChoreography ? [{
            key: 'choreo',
            label: tr('bpmn.separateChoreographyDiagramFiltersChoreographyConver'),
            active: choreoOnly, icon: <SwapOutlined aria-hidden />,
            onClick: () => setChoreoOnly((v) => !v),
          }] : []),
          { key: 'diff', label: tr('bpmn.diffSavedVersion', [diff.length]),
            active: showDiff, icon: <DiffOutlined aria-hidden />,
            onClick: () => setShowDiff((v) => !v) },
          { key: 'export', label: tr('bpmn.exportBPMNXML'), disabled: busy,
            icon: <DownloadOutlined aria-hidden />,
            onClick: () => void onExport() },
          { key: 'import', label: tr('bpmn.importBPMNXML'),
            icon: <UploadOutlined aria-hidden />,
            onClick: () => fileRef.current?.click() },
        ]} />
        <input ref={fileRef} type="file" accept=".bpmn,.xml" hidden
          aria-label={tr('bpmn.importBPMNXML')}
          onChange={(e) => {
            const file = e.target.files?.[0];
            if (file) void onImport(file);
            e.target.value = '';
          }} />
      </div>

      {showProblems && (localProblemItems.length > 0 || serverProblems.length > 0) && (
        <ul className="modeling-problems" aria-label={tr('common.problems')}>
          <li className="modeling-problems-head">
            <span>{tr('common.problems7f58')}{problemCount})</span>
            <IconBtn label={tr('common.closeProblems')} onClick={() => setShowProblems(false)}>
              <CloseOutlined /></IconBtn>
          </li>
          {localProblemItems.map((item, index) => (
            <li key={`${item.message}-${index}`} className="warning">
              <Btn variant="ghost" size="sm" className="bpmn-problem-link"
                disabled={!item.nodeId}
                onClick={() => item.nodeId
                  && editorRef.current?.focusDiffElement(item.nodeId)}>
                <WarningOutlined aria-hidden /> {item.message}
              </Btn>
            </li>
          ))}
          {serverProblems.map((problem, index) => {
            const elementId = bpmnProblemElementId(problem, graph);
            const isError = problem.severity?.toLowerCase() === 'error';
            return (
              <li key={`${problem.id}-${index}`}
                className={isError ? 'error' : 'warning'}>
                <Btn variant="ghost" size="sm" className="bpmn-problem-link"
                  disabled={!elementId}
                  onClick={() => elementId
                    && editorRef.current?.focusDiffElement(elementId)}>
                  {isError ? <CloseCircleOutlined aria-hidden /> : <WarningOutlined aria-hidden />}{' '}
                  <span className="badge">
                    {isError ? tr('common.error') : tr('common.warning')}
                  </span>{' '}
                  {bpmnProblemText(problem, graph)}
                </Btn>
              </li>
            );
          })}
        </ul>
      )}
      {editMode === 'xml' && (
        <XmlCodeEditor value={xmlText} onChange={setXmlText}
          ariaLabel="BPMN XML" />
      )}
      <div className={`bpmn-layout${active && selection
        ? ' bpmn-layout-selected' : ''}`}
        style={editMode === 'xml' ? { display: 'none' } : undefined}>
        <ModelingPalette ariaLabel={tr('bpmn.paletteTasks')}
          region="bpmn.palette"
          dragMime="application/x-bpmn-node"
          hint={tr('bpmn.connectFlowSelectANodeThenDrag')}
          defaultOpen={[0]}
          groups={(() => {
            // UI9B: tách 31 sự kiện thành Bắt đầu / Kết thúc /
            // Chờ-biên thu gọn; Công việc mở sẵn, mọi tiêu đề nhóm
            // vừa palette desktop, tìm kiếm mở nhóm có kết quả.
            const item = (type: BpmnNodeType) => ({
              type, label: BPMN_NODE_TYPES[type].label,
              glyph: PALETTE_GLYPH[type],
            });
            const byGroup = (group: string) => (Object.keys(BPMN_NODE_TYPES) as BpmnNodeType[])
              .filter((type) => BPMN_NODE_TYPES[type].group === group)
              .map(item);
            const events = (Object.keys(BPMN_NODE_TYPES) as BpmnNodeType[])
              .filter((type) => BPMN_NODE_TYPES[type].group === 'Events');
            return [
              { name: tr('bpmn.paletteTasks'), items: byGroup('Tasks') },
              { name: tr('bpmn.paletteStartEvents'),
                items: events.filter((t) => BPMN_START_TYPES.includes(t)).map(item) },
              { name: tr('bpmn.paletteEndEvents'),
                items: events.filter((t) => BPMN_END_TYPES.includes(t)).map(item) },
              { name: tr('bpmn.paletteWaitEvents'),
                items: events.filter((t) => !BPMN_START_TYPES.includes(t)
                  && !BPMN_END_TYPES.includes(t)).map(item) },
              { name: tr('bpmn.paletteGateways'), items: byGroup('Gateways') },
              { name: tr('bpmn.paletteContainers'), items: byGroup('Containers') },
              { name: tr('bpmn.paletteArtifacts'), items: byGroup('Artifacts') },
              { name: tr('bpmn.paletteChoreography'), items: byGroup('Choreography') },
            ];
          })()}
          onAdd={(type) => editorRef.current?.addShape(type as BpmnNodeType)} />

        <div className={`bpmn-canvas-wrap${showDiff
          ? ' bpmn-canvas-wrap-diff' : ''}`}
          data-region="bpmn.canvas" data-scene="bpmn"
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
            ? <p className="muted">{tr('common.loading01fc')}</p>
            : <div ref={canvasRef} className="bpmn-canvas" tabIndex={0}
              aria-label={tr('bpmn.canvasBPMN')} />}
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
              {diff.length > 0 && (
                <details className="bpmn-diff-local">
                  <summary>{tr('common.local')}{diff.length})</summary>
                  <div className="bpmn-diff-list" aria-label={tr('common.diffSavedVersion')}>
                    {diff.map((item, index) => (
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

        <aside className={`bpmn-properties${active && selection
          ? ' bpmn-properties-selected' : ''}`}
          data-region="bpmn.props" aria-label={tr('bpmn.properties')}>
          {selection && (
            <IconBtn label={tr('common.close')}
              className="bpmn-properties-close"
              onClick={() => editorRef.current?.deselect()}>
              <CloseOutlined />
            </IconBtn>
          )}
          {!selectedNode && !selectedEdge && (
            <>
              <div className="bpmn-properties-title">{tr('common.process')}</div>
              <div className="field">
                <label>{tr('common.dataContract')} <Hint text={tr('bpmn.oneNameTypePerLineTrailingRequired')} /></label>
                <TextAreaField mono rows={4} aria-label={tr('common.dataContract')}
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
                  }}  />
              </div>
              {whereUsed.length > 0 && (
              <div className="bpmn-properties-title">{tr('common.whereUsed')}</div>)}
              <div className="bpmn-where-used">
                {whereUsed.map((entry) => (
                  <Btn variant="ghost" size="sm" key={`${entry.kind}:${entry.key}`}
                    title={`${tr(`bpmn.ref${entry.kind[0].toUpperCase()}${entry.kind.slice(1)}` as never)}: ${refDisplayName(entry.kind, entry.key)} (${entry.nodeIds.length})`}
                    onClick={() => editorRef.current?.selectElement(entry.nodeIds[0])}>
                    {tr(`bpmn.ref${entry.kind[0].toUpperCase()}${entry.kind.slice(1)}` as never)}
                    {': '}{refDisplayName(entry.kind, entry.key)} · {entry.nodeIds.length}
                  </Btn>
                ))}
              </div>
              <BpmnOverview graph={graph}
                problemCount={problemCount}
                onSelect={(id) => editorRef.current?.selectElement(id)} />
            </>
          )}
          {selectedNode && (
            <>
              <div className="bpmn-properties-title">
                <span>{selectedNode.label
                  || BPMN_NODE_TYPES[selectedNode.type].label}</span>
                <span className="muted">
                  {BPMN_NODE_TYPES[selectedNode.type].label}</span>
              </div>
              {propField(tr('bpmn.propLabel'), tr('bpmn.displayNameOnTheCanvasAndIn'),
                selectedNode.label,
                (label) => patchNode({}, label))}
              {(selectedNode.type === 'userTask') && (
                <>
                  <div className="field">
                    <label>{tr('common.assignee')} <Hint text={tr('bpmn.assignmentTargetUserGroupRoleOrgUnitPosition')} /></label>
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
                  <div className="field">
                    <label>{tr('bpmn.propForm')} <Hint text={tr('bpmn.formOpenedWhenWorkingTheTaskSr')} /></label>
                    <SelectField size="sm" value={selectedNode.props.formKey ?? ''}
                      aria-label={tr('bpmn.propForm')}
                      onChange={(e) => patchNode({
                        formKey: e.target.value || undefined,
                      })}>
                      <option value="">{tr('bpmn.noForm')}</option>
                      {selectedNode.props.formKey
                        && !formOptions.some(
                          (option) => option.key === selectedNode.props.formKey) && (
                        <option value={selectedNode.props.formKey}>
                          {refDisplayName('form', selectedNode.props.formKey)}
                        </option>
                      )}
                      {formOptions.map((option) => (
                        <option key={option.key} value={option.key}>
                          {option.name}
                        </option>
                      ))}
                    </SelectField>
                  </div>
                  <div className="field">
                    <label>SLA <Hint text={tr('bpmn.sLAAppliedToTheTaskSlaReference')} /></label>
                    <SlaDefinitionPicker identity={identity}
                      value={selectedNode.props.slaKey}
                      onChange={(slaKey) => patchNode({ slaKey })} />
                  </div>
                  {!selectedNode.props.assignmentTarget
                    && !effectiveAssignmentTarget(undefined, selectedNode.props)
                    && (selectedNode.props.candidateUsers
                      || selectedNode.props.candidateGroups) && (<>
                    {propField(tr('bpmn.propCandidateUsers'), tr('bpmn.legacyMultipleCandidatesCommaSeparated'),
                      selectedNode.props.candidateUsers,
                      (candidateUsers) => patchNode({ candidateUsers }))}
                    {propField(tr('bpmn.propCandidateGroups'), tr('bpmn.legacyMultipleCandidatesCommaSeparated'),
                      selectedNode.props.candidateGroups,
                      (candidateGroups) => patchNode({ candidateGroups }))}
                  </>)}
                  {propField(tr('bpmn.propDueDate'), tr('bpmn.iSODateOrExpressionEGDueDate'),
                    selectedNode.props.dueDate,
                    (dueDate) => patchNode({ dueDate }))}
                  {propField(tr('bpmn.propPriority'), tr('bpmn.taskPriorityNumber'),
                    selectedNode.props.priority,
                    (priority) => patchNode({ priority }), '50')}
                  {propField(tr('bpmn.propCategory'), tr('bpmn.taskGroup'),
                    selectedNode.props.category,
                    (category) => patchNode({ category }))}
                </>
              )}
              {selectedNode.type === 'serviceTask' && (
                <>
                  {propField(tr('bpmn.propService'),
                    tr('bpmn.serviceRegistryKeyDelegateServiceRegistryTaskCallsBy'),
                    selectedNode.props.serviceKey,
                    (serviceKey) => patchNode({ serviceKey }),
                    'vd: customerService')}
                  {propField(tr('bpmn.propOperation'), tr('bpmn.propOperation'),
                    selectedNode.props.operationKey,
                    (operationKey) => patchNode({ operationKey }))}
                  {propField(tr('bpmn.propNotification'), tr('bpmn.propNotification'),
                    selectedNode.props.notificationKey,
                    (notificationKey) => patchNode({ notificationKey }),
                    'loanTaskNotification')}
                  {propField(tr('bpmn.propCustomEvent'), tr('common.customEntryNeedsRaise'),
                    selectedNode.props.customEventKey,
                    (customEventKey) => patchNode({ customEventKey }),
                    'loanReminder')}
                  {propField(tr('bpmn.propRecordAction'),
                    tr('bpmn.recordActionHint'),
                    selectedNode.props.recordActionKey,
                    (recordActionKey) => patchNode({
                      recordActionKey: recordActionKey || undefined,
                    }), 'vd: stock.issue')}
                  {selectedNode.props.recordActionKey && (<>
                    {propField(tr('bpmn.propRecordTargetVariable'),
                      tr('bpmn.recordTargetVariableHint'),
                      selectedNode.props.recordTargetVariable,
                      (recordTargetVariable) => patchNode({
                        recordTargetVariable:
                          recordTargetVariable || undefined,
                      }), 'orderId')}
                    {propField(tr('bpmn.propRecordInputVariables'),
                      tr('bpmn.recordInputVariablesHint'),
                      selectedNode.props.recordInputVariables,
                      (recordInputVariables) => patchNode({
                        recordInputVariables:
                          recordInputVariables || undefined,
                      }), 'quantity, reason')}
                    {propField(tr('bpmn.propRecordResultVariable'),
                      tr('bpmn.recordResultVariableHint'),
                      selectedNode.props.recordResultVariable,
                      (recordResultVariable) => patchNode({
                        recordResultVariable:
                          recordResultVariable || undefined,
                      }), 'actionResult')}
                    {propField(tr('bpmn.propRecordIdempotency'),
                      tr('bpmn.recordIdempotencyHint'),
                      selectedNode.props.recordIdempotency,
                      (recordIdempotency) => patchNode({
                        recordIdempotency:
                          recordIdempotency || undefined,
                      }), '{processInstanceId}:{activityId}')}
                  </>)}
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
                  {propField(tr('bpmn.propEvent'), tr('bpmn.relatedEventRegistryKeySrReferenceEventKey'),
                    selectedNode.props.eventKey,
                    (eventKey) => patchNode({ eventKey }))}
                  {propField(tr('bpmn.propData'), tr('bpmn.relatedDataObjectKeySrReferenceDataObjectKey'),
                    selectedNode.props.dataObjectKey,
                    (dataObjectKey) => patchNode({ dataObjectKey }))}
                </>
              )}
              {['signalStart', 'signalCatch', 'signalThrow', 'boundarySignal']
                .includes(selectedNode.type) && propField(
                'Signal', tr('bpmn.signalNameBpmnSignalToBroadcastCatch'),
                selectedNode.props.signalName,
                (signalName) => patchNode({ signalName }), 'vd: loanApproved',
              )}
              {['escalationStart', 'boundaryEscalation', 'escalationThrow']
                .includes(selectedNode.type) && propField(
                'Escalation code', tr('bpmn.escalationCodeBpmnEscalation'),
                selectedNode.props.escalationCode,
                (escalationCode) => patchNode({ escalationCode }), 'vd: SLA_RISK',
              )}
              {['conditionalStart', 'conditionalCatch', 'boundaryConditional']
                .includes(selectedNode.type) && propField(
                'Condition', tr('bpmn.activationConditionEGAmount1000'),
                selectedNode.props.conditionExpression,
                (conditionExpression) => patchNode({ conditionExpression }),
                '${amount > 1000}',
              )}
              {['linkCatch', 'linkThrow'].includes(selectedNode.type) && propField(
                'Link name', tr('bpmn.linkNamePairingCatchThrowInThe'),
                selectedNode.props.linkName,
                (linkName) => patchNode({ linkName }), 'vd: toReview',
              )}
              {isBoundary(selectedNode.type)
                && selectedNode.type !== 'boundaryCancel' && (
                <div className="field">
                  <label>{tr('bpmn.cancelHost')} <Hint text={tr('bpmn.uncheckedNonInterruptingBoundaryCancelActivityFalse')} /></label>
                  <CheckboxField label="" aria-label={tr('bpmn.cancelHost')}
                    checked={selectedNode.props.cancelActivity !== false}
                    onChange={(e) => patchNode({ cancelActivity: e.target.checked })}  />
                </div>
              )}
              {(selectedNode.type === 'messageStart'
                || selectedNode.type === 'intermediateMessage'
                || selectedNode.type === 'boundaryMessage') && propField(
                'Message', tr('bpmn.messageNameBpmnMessageToCorrelate'),
                selectedNode.props.messageName,
                (messageName) => patchNode({ messageName }), 'vd: loanApproved',
              )}
              {selectedNode.type === 'scriptTask' && (
                <>
                  {propField(tr('bpmn.propFormat'), tr('bpmn.scriptLanguageEGGroovyJavascript'),
                    selectedNode.props.scriptFormat,
                    (scriptFormat) => patchNode({ scriptFormat }), 'groovy')}
                  <div className="field">
                    <label>{tr('common.script')} <Hint text={tr('bpmn.codeRunAtTheScriptTask')} /></label>
                    <TextAreaField mono rows={4} aria-label={tr('common.script')}
                      value={selectedNode.props.script ?? ''}
                      onChange={(e) => patchNode({ script: e.target.value })}  />
                  </div>
                </>
              )}
              {selectedNode.type === 'dmnTask' && (
                <>
                  {propField(tr('bpmn.propDecision'),
                    tr('bpmn.propDecision'),
                    selectedNode.props.decisionKey,
                    (decisionKey) => patchNode({
                      decisionKey,
                      decisionServiceKey: decisionKey
                        ? undefined
                        : selectedNode.props.decisionServiceKey,
                    }), 'loanDecision')}
                  {propField(tr('bpmn.propDecisionService'), tr('bpmn.propDecisionService'),
                    selectedNode.props.decisionServiceKey,
                    (decisionServiceKey) => patchNode({
                      decisionServiceKey,
                      decisionKey: decisionServiceKey
                        ? undefined : selectedNode.props.decisionKey,
                    }), 'loanDecisionService')}
                  {propField(tr('bpmn.propMapping'),
                    tr('bpmn.inOutVariableMappingLikeSalarySalary'),
                    selectedNode.props.decisionMapping,
                    (decisionMapping) => patchNode({ decisionMapping }))}
                  {propField(tr('bpmn.propResultVariable'), tr('bpmn.variableHoldingTheDMNResult'),
                    selectedNode.props.resultVariable,
                    (resultVariable) => patchNode({ resultVariable }))}
                </>
              )}
              {selectedNode.type === 'auditTask' && (
                <>
                  {propField(tr('bpmn.propType'), 'approval, case, content…',
                    selectedNode.props.auditType,
                    (auditType) => patchNode({ auditType }), 'approval')}
                  {propField(tr('bpmn.propSubType'), 'approved, finalized…',
                    selectedNode.props.auditSubType,
                    (auditSubType) => patchNode({ auditSubType }),
                    'approved')}
                  {propField(tr('bpmn.propContent'), '${variable}',
                    selectedNode.props.auditContent,
                    (auditContent) => patchNode({ auditContent }),
                    'Approved ${customerName}')}
                  {propField(tr('bpmn.propCategory'), 'loan, claim…',
                    selectedNode.props.auditCategory,
                    (auditCategory) => patchNode({ auditCategory }))}
                  {propField(tr('bpmn.propPayload'), 'amount=${amount}; status',
                    selectedNode.props.auditPayload,
                    (auditPayload) => patchNode({ auditPayload }),
                    'amount=${amount}')}
                  {propField(tr('bpmn.propCreatorVariable'), 'initiator',
                    selectedNode.props.auditCreator,
                    (auditCreator) => patchNode({ auditCreator }))}
                </>
              )}
              {selectedNode.type === 'callActivity' && propField(
                'Called process', tr('bpmn.calledProcessDefinitionKeyCalledElement'),
                selectedNode.props.calledElement,
                (calledElement) => patchNode({ calledElement }), 'vd: loanApproval',
              )}
              {selectedNode.type === 'complexGateway' && propField(
                'Activation',
                tr('bpmn.joinActivationConditionActivationConditionTheEngineD'),
                selectedNode.props.activationCondition,
                (activationCondition) => patchNode({ activationCondition }),
                '${nrOfCompletedInstances >= 2}',
              )}
              {selectedNode.type === 'businessRuleTask' && (
                <>
                  {propField(tr('bpmn.propRule'),
                    tr('bpmn.needsDroolsKIEDeployIsBlockedWithout'),
                    selectedNode.props.decisionKey,
                    (decisionKey) => patchNode({
                      decisionKey,
                      decisionServiceKey: decisionKey
                        ? undefined
                        : selectedNode.props.decisionServiceKey,
                    }), 'vd: loanRules')}
                  {propField(tr('bpmn.propDecisionService'), tr('bpmn.propDecisionService'),
                    selectedNode.props.decisionServiceKey,
                    (decisionServiceKey) => patchNode({
                      decisionServiceKey,
                      decisionKey: decisionServiceKey
                        ? undefined : selectedNode.props.decisionKey,
                    }), 'loanDecisionService')}
                  {propField(tr('bpmn.propResultVariable'), tr('bpmn.variableHoldingTheRuleResult'),
                    selectedNode.props.resultVariable,
                    (resultVariable) => patchNode({ resultVariable }))}
                </>
              )}
              {['dataStore', 'dataInput', 'dataOutput'].includes(selectedNode.type) && (
                <>
                  {propField(tr('bpmn.propDataName'), tr('bpmn.dataVariableStoreName'),
                    selectedNode.props.dataName,
                    (dataName) => patchNode({ dataName }), 'vd: loanRecord')}
                  {propField(tr('bpmn.propState'), tr('bpmn.dataStateEGApproved'),
                    selectedNode.props.dataState,
                    (dataState) => patchNode({ dataState }))}
                  {selectedNode.type === 'dataStore' && propField(
                    'Capacity', tr('bpmn.storeCapacityNumberBlankUnlimited'),
                    selectedNode.props.capacity,
                    (capacity) => patchNode({ capacity }))}
                  {selectedNode.type === 'dataStore' && propField(
                    'Reference',
                    tr('bpmn.referencedDataStoreDataStoreRefMultipleReferencesSha'),
                    selectedNode.props.dataReference,
                    (dataReference) => patchNode({ dataReference }),
                    'vd: loanStore')}
                  {propField(tr('bpmn.propItemType'),
                    tr('bpmn.structureRefOfBpmnItemDefinitionItemSubjectRefEG'),
                    selectedNode.props.itemSubjectRef,
                    (itemSubjectRef) => patchNode({ itemSubjectRef }),
                    'vd: com.acme.Loan')}
                  <div className="field">
                    <label>{tr('common.collection')} <Hint text={tr('bpmn.isCollectionThreeLineMarkerAtTheElement')} /></label>
                    <CheckboxField label="" aria-label={tr('common.collection')}
                      checked={!!selectedNode.props.isCollection}
                      onChange={(e) => patchNode({ isCollection: e.target.checked })}  />
                  </div>
                </>
              )}
              {selectedNode.type === 'group' && propField(
                'Category', tr('bpmn.groupCategoryNameBpmnCategoryValue'),
                selectedNode.props.groupCategory,
                (groupCategory) => patchNode({ groupCategory }), 'vd: Review',
              )}
              {['multipleStart', 'multipleCatch', 'parallelMultipleCatch',
                'multipleBoundary'].includes(selectedNode.type) && (
                <div className="field">
                  <label>{tr('bpmn.eventDefinitions')} <Hint text={tr('bpmn.eachKindValueItemSeparatedByMessage')} /></label>
                  <TextAreaField mono rows={2} aria-label={tr('bpmn.eventDefinitions')}
                    placeholder={tr('bpmn.messageLoanApprovedTimerPT4H')}
                    value={selectedNode.props.eventDefinitions ?? ''}
                    onChange={(e) => patchNode({ eventDefinitions: e.target.value })}  />
                </div>
              )}
              {['choreographyTask', 'subChoreography', 'callChoreography']
                .includes(selectedNode.type) && (
                <>
                  {propField(tr('bpmn.propInitiating'),
                    tr('bpmn.upperParticipantBandInitiatingParticipantRefModeling'),
                    selectedNode.props.initiatingParticipantName
                      ?? selectedNode.props.participantName,
                    (initiatingParticipantName) => patchNode({
                      initiatingParticipantName,
                      participantName: initiatingParticipantName,
                    }), 'vd: Customer')}
                  {propField(tr('bpmn.propNonInitiating'),
                    tr('bpmn.lowerParticipantBandSecondParticipantRef'),
                    selectedNode.props.nonInitiatingParticipantName,
                    (nonInitiatingParticipantName) => patchNode({
                      nonInitiatingParticipantName,
                    }), 'vd: Bank')}
                  {selectedNode.type === 'choreographyTask' && propField(
                    'Message',
                    tr('bpmn.exchangedMessageNameMessageFlowRefInitiatingNonIniti'),
                    selectedNode.props.messageName,
                    (messageName) => patchNode({ messageName }))}
                  {selectedNode.type === 'callChoreography' && propField(
                    'Called', tr('bpmn.targetChoreographyCalledCalledChoreographyRef'),
                    selectedNode.props.calledElement,
                    (calledElement) => patchNode({ calledElement }))}
                  {selectedNode.type === 'subChoreography' && (
                    <div className="field">
                      <label>{tr('bpmn.expanded')}</label>
                      <CheckboxField label="" aria-label={tr('bpmn.expanded')}
                        checked={selectedNode.props.expanded !== false}
                        onChange={(e) => patchNode({ expanded: e.target.checked })}  />
                    </div>
                  )}
                </>
              )}
              {['conversation', 'subConversation', 'callConversation']
                .includes(selectedNode.type) && (
                <>
                  {propField(tr('bpmn.propParticipants'),
                    tr('bpmn.participantsPoolNamesCommaSeparatedConnectConversati'),
                    selectedNode.props.participantName,
                    (participantName) => patchNode({ participantName }),
                    'vd: Bank, Customer')}
                  <div className="field">
                    <label>{tr('bpmn.globalConversation')} <Hint text={tr('bpmn.bpmnGlobalConversationInsteadOfANormalCollaboration')} /></label>
                    <CheckboxField label="" aria-label={tr('bpmn.globalConversation')}
                      checked={!!selectedNode.props.globalConversation}
                      onChange={(e) => patchNode({
                        globalConversation: e.target.checked,
                      })}  />
                  </div>
                  {selectedNode.type !== 'callConversation' && propField(
                    'Message flows',
                    tr('bpmn.groupedMessageFlowIdsMessageFlowRefCommaSeparated'),
                    selectedNode.props.messageFlowRefs,
                    (messageFlowRefs) => patchNode({ messageFlowRefs }),
                    'vd: mf1, mf2')}
                  {selectedNode.type === 'callConversation' && propField(
                    'Called', tr('bpmn.targetCollaborationGlobalConversationCalledCollabora'),
                    selectedNode.props.calledElement,
                    (calledElement) => patchNode({ calledElement }))}
                  {selectedNode.type === 'subConversation' && (
                    <div className="field">
                      <label>{tr('bpmn.expanded')}</label>
                      <CheckboxField label="" aria-label={tr('bpmn.expanded')}
                        checked={selectedNode.props.expanded !== false}
                        onChange={(e) => patchNode({ expanded: e.target.checked })}  />
                    </div>
                  )}
                </>
              )}
              {(selectedNode.type === 'subProcess'
                || selectedNode.type === 'adHocSubProcess') && (
                <div className="field">
                  <label>{tr('bpmn.expanded')} <Hint text={tr('bpmn.collapsedHidesChildNodesOnTheCanvas')} /></label>
                  <CheckboxField label="" aria-label={tr('bpmn.expanded')}
                    checked={selectedNode.props.expanded !== false}
                    onChange={(e) => patchNode({ expanded: e.target.checked })}  />
                </div>
              )}
              {selectedNode.type === 'adHocSubProcess' && (
                <>
                  <div className="field">
                    <label>{tr('bpmn.ordering')} <Hint text={tr('bpmn.adHocActivityRunOrderOrdering')} /></label>
                    <SelectField size="sm" aria-label={tr('bpmn.adHocOrdering')}
                      value={selectedNode.props.adHocOrdering || 'parallel'}
                      onChange={(e) => patchNode({
                        adHocOrdering: e.target.value as 'parallel' | 'sequential',
                      })}>
                      <option value="parallel">{tr('bpmn.parallel')}</option>
                      <option value="sequential">{tr('bpmn.sequential')}</option>
                    </SelectField>
                  </div>
                  {propField(tr('bpmn.propCompleteWhen'),
                    tr('bpmn.adHocCompletionConditionCompletionConditionEG'),
                    selectedNode.props.adHocCompletionCondition,
                    (adHocCompletionCondition) => patchNode({
                      adHocCompletionCondition,
                    }), '${done}')}
                  <div className="field">
                    <label>{tr('bpmn.cancelRemaining')} <Hint text={tr('bpmn.cancelRemainingActivitiesWhenTheCompletionCondition')} /></label>
                    <CheckboxField label="" aria-label={tr('bpmn.cancelRemainingInstances')}
                      checked={selectedNode.props.adHocCancelRemainingInstances !== false}
                      onChange={(e) => patchNode({
                        adHocCancelRemainingInstances: e.target.checked,
                      })}  />
                  </div>
                </>
              )}
              {(selectedNode.type === 'sendTask' || selectedNode.type === 'receiveTask')
                && propField(tr('bpmn.propMessage'), tr('bpmn.sentReceivedMessageName'),
                  selectedNode.props.messageName,
                  (messageName) => patchNode({ messageName }))}
              {selectedNode.type === 'sendTask' && (
                <>
                  {propField(tr('bpmn.propNotification'), tr('bpmn.propNotification'),
                    selectedNode.props.notificationKey,
                    (notificationKey) => patchNode({ notificationKey }),
                    'loanTaskNotification')}
                  {propField(tr('bpmn.propCustomEvent'), tr('common.customEntryNeedsRaise'),
                    selectedNode.props.customEventKey,
                    (customEventKey) => patchNode({ customEventKey }),
                    'loanReminder')}
                </>
              )}
              {(selectedNode.type === 'timerStart'
                || selectedNode.type === 'intermediateTimer')
                && propField(tr('bpmn.propTimer'), tr('bpmn.iSO8601DurationEGPT4H4'),
                  selectedNode.props.timerDuration,
                  (timerDuration) => patchNode({ timerDuration }), 'PT4H')}
              {selectedNode.type === 'errorEnd' && propField(
                'Error code', tr('bpmn.endErrorCode'),
                selectedNode.props.errorCode,
                (errorCode) => patchNode({ errorCode }))}
              {selectedNode.type === 'dataObject' && (
                <>
                  {propField(tr('bpmn.propVariable'), tr('bpmn.dataVariableName'),
                    selectedNode.props.dataObjectName,
                    (dataObjectName) => patchNode({ dataObjectName }))}
                  {propField(tr('bpmn.propState'), tr('bpmn.dataStateEGApproved'),
                    selectedNode.props.dataState,
                    (dataState) => patchNode({ dataState }))}
                  {propField(tr('bpmn.propData'), tr('bpmn.relatedDataObjectDefinitionKey'),
                    selectedNode.props.dataObjectKey,
                    (dataObjectKey) => patchNode({ dataObjectKey }))}
                  {propField(tr('bpmn.propReference'),
                    tr('bpmn.referencedDataObjectDataObjectRefMultipleReferencesS'),
                    selectedNode.props.dataReference,
                    (dataReference) => patchNode({ dataReference }),
                    'vd: loanData')}
                  {propField(tr('bpmn.propItemType'),
                    tr('bpmn.structureRefOfBpmnItemDefinitionItemSubjectRef'),
                    selectedNode.props.itemSubjectRef,
                    (itemSubjectRef) => patchNode({ itemSubjectRef }),
                    'vd: com.acme.Loan')}
                  <div className="field">
                    <label>{tr('common.collection')} <Hint text={tr('bpmn.isCollectionThreeLineMarkerAtTheElement')} /></label>
                    <CheckboxField label="" aria-label={tr('common.collection')}
                      checked={!!selectedNode.props.isCollection}
                      onChange={(e) => patchNode({ isCollection: e.target.checked })}  />
                  </div>
                </>
              )}
              {selectedNode.type === 'textAnnotation' && (
                <div className="field">
                  <label>{tr('formBuilder.text')} <Hint text={tr('bpmn.annotationContentConnectAnAssociationToA')} /></label>
                  <TextAreaField rows={3} aria-label={tr('bpmn.annotationText')}
                    value={selectedNode.props.annotationText ?? selectedNode.label}
                    onChange={(e) => patchNode(
                      { annotationText: e.target.value }, e.target.value.split('\n')[0],
                    )}  />
                </div>
              )}
              {selectedNode.type === 'subProcess' && (
                <>
                  <div className="field"><label>{tr('bpmn.eventSubprocess')}</label>
                    <CheckboxField label="" aria-label={tr('bpmn.eventSubprocess')}
                      checked={!!selectedNode.props.eventSubProcess}
                      onChange={(e) => patchNode({ eventSubProcess: e.target.checked })}  /></div>
                  <div className="field"><label>{tr('bpmn.transaction')}</label>
                    <CheckboxField label="" aria-label={tr('bpmn.transaction')}
                      checked={!!selectedNode.props.transaction}
                      onChange={(e) => patchNode({ transaction: e.target.checked })}  /></div>
                  <div className="field"><label>{tr('bpmn.compensation')}</label>
                    <CheckboxField label="" aria-label={tr('bpmn.compensation')}
                      checked={!!selectedNode.props.compensation}
                      onChange={(e) => patchNode({ compensation: e.target.checked })}  /></div>
                </>
              )}
              {!['pool', 'lane', 'dataObject', 'textAnnotation', 'dataStore',
                'dataInput', 'dataOutput', 'group', 'conversation',
                'subConversation', 'callConversation'].includes(selectedNode.type) && (
                <>
                  <div className="field">
                    <label>{tr('bpmn.multiInstance')} <Hint text={tr('bpmn.repeatTheTaskSubprocessOverACollection')} /></label>
                    <SelectField size="sm" aria-label={tr('bpmn.multiInstance')}
                      value={selectedNode.props.multiInstance || 'none'}
                      onChange={(e) => patchNode({
                        multiInstance: e.target.value as BpmnNodeProps['multiInstance'],
                        ...(e.target.value !== 'none'
                          ? { loopType: 'none' as const } : {}),
                      })}>
                      <option value="none">—</option>
                      <option value="parallel">{tr('bpmn.parallel')}</option>
                      <option value="sequential">{tr('bpmn.sequential')}</option>
                    </SelectField>
                  </div>
                  {BPMN_ACTIVITY_TYPES.includes(selectedNode.type) && (
                    <>
                      <div className="field">
                        <label>{tr('bpmn.loop')} <Hint text={tr('bpmn.standardLoopRepeatTheActivityByCondition')} /></label>
                        <SelectField size="sm" aria-label={tr('bpmn.standardLoop')}
                          value={selectedNode.props.loopType || 'none'}
                          onChange={(e) => patchNode({
                            loopType: e.target.value as BpmnNodeProps['loopType'],
                            ...(e.target.value === 'standard'
                              ? { multiInstance: 'none' as const } : {}),
                          })}>
                          <option value="none">—</option>
                          <option value="standard">{tr('bpmn.standard')}</option>
                        </SelectField>
                      </div>
                      {selectedNode.props.loopType === 'standard' && (
                        <>
                          {propField(tr('bpmn.propLoopCondition'),
                            tr('bpmn.loopContinuationConditionLoopConditionEGRetry'),
                            selectedNode.props.loopCondition,
                            (loopCondition) => patchNode({ loopCondition }),
                            '${retry < 3}')}
                          {propField(tr('bpmn.propLoopMaximum'),
                            tr('bpmn.maximumLoopCountLoopMaximumPositiveInteger'),
                            selectedNode.props.loopMaximum,
                            (loopMaximum) => patchNode({ loopMaximum }), '3')}
                          <div className="field">
                            <label>{tr('bpmn.testBefore')} <Hint text={tr('bpmn.checkTheConditionBeforeTheFirstRun')} /></label>
                            <CheckboxField label="" aria-label={tr('bpmn.loopTestBefore')}
                              checked={!!selectedNode.props.loopTestBefore}
                              onChange={(e) => patchNode({
                                loopTestBefore: e.target.checked,
                              })}  />
                          </div>
                        </>
                      )}
                    </>
                  )}
                  {selectedNode.props.multiInstance
                    && selectedNode.props.multiInstance !== 'none' && (
                    <>
                      {propField(tr('bpmn.propCollection'), tr('bpmn.collectionVariableEGApprovers'),
                        selectedNode.props.miCollection,
                        (miCollection) => patchNode({ miCollection }))}
                      {propField(tr('bpmn.propElementVariable'), tr('bpmn.perElementVariable'),
                        selectedNode.props.miElementVariable,
                        (miElementVariable) => patchNode({ miElementVariable }))}
                      {propField(tr('bpmn.propCompleteWhen'), tr('bpmn.earlyCompletionCondition'),
                        selectedNode.props.miCompletionCondition,
                        (miCompletionCondition) => patchNode({ miCompletionCondition }))}
                    </>
                  )}
                  <details className="bpmn-advanced">
                    <summary>{tr('bpmn.advancedProps')}</summary>
                  <div className="field">
                    <label>{tr('bpmn.listeners')} <Hint text={tr('bpmn.oneEventClassOrEventExpressionPer')} /></label>
                    <TextAreaField mono rows={2} aria-label={tr('bpmn.listeners')}
                      placeholder={tr('bpmn.createComAcmeListener')}
                      value={selectedNode.props.listeners ?? ''}
                      onChange={(e) => patchNode({ listeners: e.target.value })}  />
                  </div>
                  <div className="field">
                    <label>{tr('bpmn.documentation')} <Hint text={tr('bpmn.elementDescriptionInXML')} /></label>
                    <TextAreaField rows={2} aria-label={tr('bpmn.documentation')}
                      value={selectedNode.props.documentation ?? ''}
                      onChange={(e) => patchNode({ documentation: e.target.value })}  />
                  </div>
                  </details>
                </>
              )}
              {BPMN_ACTIVITY_TYPES.includes(selectedNode.type) && (
                <>
                  {propField(tr('bpmn.propIoInputs'),
                    tr('bpmn.ioSpecificationDataInputEachItemNameItemTypeSeparate'),
                    selectedNode.props.ioDataInputs,
                    (ioDataInputs) => patchNode({ ioDataInputs }),
                    'vd: amount:xsd:double')}
                  {propField(tr('bpmn.propIoOutputs'),
                    tr('bpmn.ioSpecificationDataOutputEachItemNameItemTypeSeparat'),
                    selectedNode.props.ioDataOutputs,
                    (ioDataOutputs) => patchNode({ ioDataOutputs }),
                    'vd: approved:xsd:boolean')}
                </>
              )}
              {selectedNode.type === 'pool' && (
                <>
                  {propField(tr('bpmn.propMultiplicityMin'),
                    tr('bpmn.participantMultiplicityMinimumMinimumParticipantCoun'),
                    selectedNode.props.participantMultiplicityMin,
                    (participantMultiplicityMin) => patchNode({
                      participantMultiplicityMin,
                    }), '1')}
                  {propField(tr('bpmn.propMultiplicityMax'),
                    tr('bpmn.propMultiplicityMax'),
                    selectedNode.props.participantMultiplicityMax,
                    (participantMultiplicityMax) => patchNode({
                      participantMultiplicityMax,
                    }), '5')}
                  {propField(tr('bpmn.propInterface'),
                    tr('bpmn.propInterface'),
                    selectedNode.props.interfaceName,
                    (interfaceName) => patchNode({ interfaceName }),
                    'vd: LoanService')}
                  {propField(tr('bpmn.propOperations'),
                    tr('bpmn.interfaceOperationsOpInMessageOutMessageOp2'),
                    selectedNode.props.interfaceOperations,
                    (interfaceOperations) => patchNode({ interfaceOperations }),
                    'vd: approve(loanRequested->loanApproved)')}
                </>
              )}
              {(selectedNode.type === 'pool' || selectedNode.type === 'lane'
                || selectedNode.props.parentId) && (
                <p className="muted">
                  {selectedNode.props.parentId
                    ? graph.nodes.find(
                        (n) => n.id === selectedNode.props.parentId)?.label
                      || tr('bpmn.externalLevel')
                    : tr('bpmn.externalLevel')}
                </p>
              )}
              {selectedNode.type === 'boundaryTimer' && propField(
                'Timer', tr('bpmn.iSO8601DurationEGPT4H4'),
                selectedNode.props.timerDuration,
                (timerDuration) => patchNode({ timerDuration }), 'PT4H',
              )}
              {selectedNode.type === 'boundaryError' && propField(
                'Error code', tr('bpmn.errorCodeCaughtFromTheHostTask'),
                selectedNode.props.errorCode,
                (errorCode) => patchNode({ errorCode }), 'vd: LOAN_REJECTED',
              )}
              {isBoundary(selectedNode.type) && (
                <div className="field">
                  <label>{tr('bpmn.hostTask')} <Hint text={tr('bpmn.taskTheBoundaryEventAttachesTo')} /></label>
                  <SelectField size="sm" value={selectedNode.props.hostId ?? ''}
                    aria-label={tr('bpmn.hostTask')}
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
                        <option key={n.id} value={n.id}>{n.label}</option>
                      ))}
                  </SelectField>
                </div>
              )}
            </>
          )}
          {selectedEdge && (
            <>
              <div className="bpmn-properties-title">
                <span>{selectedEdge.label
                  || tr(selectedEdge.kind === 'message'
                    ? 'bpmn.edgeMessage'
                    : selectedEdge.kind === 'association'
                      ? 'bpmn.edgeAssociation'
                      : selectedEdge.kind === 'conversationLink'
                        ? 'bpmn.edgeConversationLink'
                        : 'bpmn.edgeSequence')}</span>
              </div>
              <p className="muted">
                {graph.nodes.find((n) => n.id === selectedEdge.source)?.label
                  || selectedEdge.source}
                {' → '}
                {graph.nodes.find((n) => n.id === selectedEdge.target)?.label
                  || selectedEdge.target}
                {' · '}{tr('bpmn.bendpoint')} {selectedEdge.waypoints?.length ?? 0}
                {' '}<Hint text={tr('bpmn.dragTheRoundHandleOnAFlow')} />
              </p>
              {propField(tr('bpmn.propLabel'), tr('bpmn.flowNameEGYesNo'),
                selectedEdge.label,
                (label) => editorRef.current?.updateEdge(
                  selectedEdge.id, label, selectedEdge.condition ?? '',
                ))}
              {propField(tr('bpmn.propCondition'),
                tr('bpmn.jUELConditionForTheGatewayEG'),
                selectedEdge.condition,
                (condition) => editorRef.current?.updateEdge(
                  selectedEdge.id, selectedEdge.label ?? '', condition,
                ), '${approved}')}
            </>
          )}
        </aside>
      </div>

      {showSim && (
        <div className="modeling-run-panel bpmn-simulation" ref={runPanelRef}>
          <div className="bpmn-sim-controls">
            <IconBtn label={tr('common.resetSimulation')} onClick={resetSim}>
              <UndoOutlined /></IconBtn>
            <IconBtn label={tr('common.stepSimulation')}
              disabled={!simState || simState.done || !!simState.awaitingChoice}
              onClick={() => simRef.current && applySim(simRef.current.step())}>
              <StepForwardOutlined /></IconBtn>
            <IconBtn label={simPlaying ? tr('bpmn.pauseSimulation') : tr('bpmn.playSimulation')}
              active={simPlaying}
              disabled={!simState || simState.done}
              onClick={() => setSimPlaying((v) => !v)}>
              {simPlaying ? <PauseCircleOutlined /> : <PlayCircleOutlined />}
            </IconBtn>
            <span className="muted">
              {simState
                ? tr('bpmn.simStepStatus', [
                  simState.stepCount,
                  simState.tokens.map((tokenId) =>
                    graph.nodes.find((n) => n.id === tokenId)?.label
                    || tokenId).join(', ') || '—',
                ]) + (simState.done ? ` · ${tr('bpmn.simDone')}` : '')
                : tr('bpmn.notRunYet')}
            </span>
          </div>
          {simState?.awaitingChoice && (
            <div className="bpmn-sim-choices">
              <span>{tr('common.path')}</span>
              {simState.awaitingChoice.edgeIds.map((edgeId) => {
                const edge = graph.edges.find((e) => e.id === edgeId);
                return (
                  <Btn variant="primary" size="sm" key={edgeId}
                    onClick={() => simRef.current
                      && applySim(simRef.current.choose(edgeId))}>
                    {edge?.label || edge?.condition || edgeId}
                    {edge ? ` → ${graph.nodes.find(
                      (n) => n.id === edge.target)?.label || edge.target}` : ''}
                  </Btn>
                );
              })}
            </div>
          )}
          {simState && simState.triggers.length > 0 && (
            <div className="bpmn-sim-choices" aria-label={tr('bpmn.trigger')}>
              {simState.triggers.map((trigger) => (
                <Btn variant="secondary" size="sm" key={trigger.nodeId}
                  className="builder-mini"
                  title={trigger.kind === 'boundary'
                    ? 'Boundary event' : trigger.kind === 'timer'
                      ? 'Timer' : 'Catch event'}
                  onClick={() => simRef.current
                    && applySim(simRef.current.trigger(trigger.nodeId))}>
                  {trigger.kind === 'timer'
                    ? <ClockCircleOutlined aria-hidden />
                    : trigger.kind === 'boundary'
                      ? <ThunderboltOutlined aria-hidden />
                      : <AimOutlined aria-hidden />}{' '}
                  {trigger.label}
                </Btn>
              ))}
            </div>
          )}
          {simState && simState.warnings.length > 0 && (
            <ul className="bpmn-sim-warnings" role="alert">
              {simState.warnings.map((warning) => (
                <li key={warning}><WarningOutlined aria-hidden /> {warning}</li>
              ))}
            </ul>
          )}
          <ol className="bpmn-sim-log" aria-label={tr('common.simulationLog')}>
            {(simState?.log || []).map((entry, index) => (
              <li key={`${entry.nodeId}-${index}`}>
                <strong>{entry.label}</strong> — {entry.note}
              </li>
            ))}
          </ol>
        </div>
      )}

      {showStart && (
        <div className="modeling-run-panel" ref={runPanelRef}>
          <div className="field">
            <label htmlFor="bpmn-variables">
              {tr('common.variables')} <Hint text={tr('bpmn.startAutoSaveDeploysFirstIfThe')} />
            </label>
            <TextAreaField mono id="bpmn-variables" rows={4} value={variablesText}
              onChange={(e) => setVariablesText(e.target.value)}  />
          </div>
          <Btn variant="primary" size="sm" disabled={busy}
            onClick={() => void onStart()}>
            <PlayCircleOutlined aria-hidden /> {tr('common.start')}
          </Btn>
          {startResult && <pre>{startResult}</pre>}
        </div>
      )}
    </section>
  );
}
