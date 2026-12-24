import { getLocale, t as tr } from '../../i18n';
import { useCallback, useEffect, useRef, useState } from 'react';
import {
  BugOutlined, CloseOutlined, CompressOutlined, DeleteOutlined,
  EditOutlined, ExpandOutlined, FunctionOutlined,
  PauseCircleOutlined, PlayCircleOutlined, ReloadOutlined,
  SafetyCertificateOutlined, StepForwardOutlined, ZoomInOutlined,
  ZoomOutOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import {
  InspectDefinition, InspectDetail, InspectEvaluateResult,
  InspectInstance, InspectTestModel, InspectTestResult,
  InspectWaitingEvent, inspectApi,
} from './api';
import {
  activityNames, clampZoom, diagramViewBox,
  DiagramView, FIT_VIEW, formatLocalTime,
  formatLocalTimeWithSeconds, formatValue, identityLinkLabel,
  inspectHash, inspectRouteFromHash, InspectRoute,
  isFinishedStatus, kindOf, LatestOnly, layoutDiagram,
  parseVariableValue, PlacedElement, resolveInspectSelection,
  sameInspectRoute, variablePreview, variableTypeLabel,
  visibleVariables, wrapNodeLabel,
} from './logic';
import { friendlyError } from '../errorText';
import { TabScrollCue } from '../ui';
import { CanonicalIcon } from '../../icons';
import { Btn, IconBtn as DsIconBtn, TextField } from '../../ui';
import {
  InstanceToolsPanel, RecordingPanel, TestModelTools,
} from './ParityPanels';
import { GlobalCommandSearch } from '../hub/ParityPanels';
import {
  can, hasPermission, usePermissions,
} from '../../api/rbacPermissions';
// Inspect: list + chạy thử/bộ kiểm thử bên trái; chi tiết phiên là
// lưới diagram (căn giữa, fit-to-view, zoom/pan/fullscreen/minimap)
// + panel ngữ cảnh phải dùng hết không gian (tab Biến / Cây thực
// thi / Việc & sự kiện / Dòng thời gian / Chi tiết) — sửa nhận xét
// diagram lệch trái, phải trống. Mobile xếp dọc. Ít chữ, nhãn qua
// i18n, không raw id/UUID/biến hệ thống ở bề mặt chính.

// Tab một hàng cuộn ngang: cue CÓ ĐIỀU KIỆN qua TabScrollCue chung
// (UI-INSPECT-03) — bóng chỉ phía còn tab ẩn, active ẩn thì tự cuộn
// vào; bỏ bóng inset mép phải vô điều kiện của vòng trước.

const STATUS_KEYS: Record<string, string> = {
  running: 'inspect.statusRunning',
  suspended: 'inspect.statusSuspended',
  completed: 'inspect.statusCompleted',
  terminated: 'inspect.statusTerminated',
  passed: 'inspect.statusPassed',
  failed: 'inspect.statusFailed',
  skipped: 'inspect.statusSkipped',
};

const PLAN_STATE_KEYS: Record<string, string> = {
  active: 'inspect.planActive',
  enabled: 'inspect.planEnabled',
  available: 'inspect.planAvailable',
  completed: 'inspect.planCompleted',
  terminated: 'inspect.planTerminated',
  failed: 'inspect.planFailed',
};

const EVENT_LABEL_KEYS: Record<string, string> = {
  occur: 'inspect.eventOccur',
  complete: 'inspect.eventComplete',
  exit: 'inspect.eventExit',
};

const AUDIT_LABEL_KEYS: Record<string, string> = {
  'variable.set': 'inspect.auditVariableSet',
  'variable.delete': 'inspect.auditVariableDelete',
  'expression.evaluate': 'inspect.auditEvaluate',
  'breakpoint.add': 'inspect.auditBreakpointAdd',
  'breakpoint.remove': 'inspect.auditBreakpointRemove',
  'test.delete': 'inspect.auditTestDelete',
  'test.start': 'inspect.auditTestStart',
  'test.run': 'inspect.auditTestRun',
  'breakpoint.hit': 'inspect.auditBreakpointHit',
};

const TIMELINE_KIND_KEYS: Record<string, string> = {
  activity: 'inspect.kindActivity',
  planItem: 'inspect.kindPlanItem',
  inspect: 'inspect.kindInspect',
};

const WAITING_KIND_KEYS: Record<string, string> = {
  timer: 'inspect.timer',
  signal: 'inspect.signal',
  message: 'inspect.message',
  'user-event': 'inspect.userEvent',
  'generic-event': 'inspect.genericEvent',
  executable: 'inspect.jobExecutable',
  suspended: 'inspect.jobSuspended',
  deadletter: 'inspect.jobDeadletter',
};

function statusLabel(status?: string | null): string {
  if (!status) return '';
  const key = STATUS_KEYS[status.toLowerCase()];
  return key ? tr(key as never) : status;
}

/** Backend messages are English; map known ones to locale text. */
function inspectError(e: unknown): string {
  const text = friendlyError(e);
  const lower = text.toLowerCase();
  if (lower.includes('nothing is waiting')
    || lower.includes('no signal listener')
    || lower.includes('no timer')
    || lower.includes('no enabled')
    || lower.includes('no waiting')) {
    return tr('inspect.errNothingWaiting');
  }
  if (lower.includes('paused') || lower.includes('suspended')) {
    return tr('inspect.errPaused');
  }
  if (lower.includes('several')) return tr('inspect.errSeveralWaiting');
  if (lower.includes('already finished')) {
    return tr('inspect.errFinished');
  }
  if (lower.includes('breakpoint')) {
    return tr('inspect.errBreakpointFinished');
  }
  if (lower.includes('variable name')) {
    return tr('inspect.errVariableName');
  }
  if (lower.includes('only inspect test-run')) {
    return tr('inspect.errOnlyTestRun');
  }
  // Phiên bị xoá ở nơi khác: backend trả "… instance not found"
  // tiếng Anh — không bao giờ hiện nguyên văn khi locale VI.
  if (lower.includes('instance not found')
    || lower.includes('not found')) {
    return tr('inspect.errInstanceGone');
  }
  if (lower.includes('has not been deployed')) {
    return tr('inspect.errNotDeployed');
  }
  if (lower.includes('needs variable')
    || lower.includes('needs start variable')) {
    const names = text.match(/variable\(s\)\s+([A-Za-z0-9_, ]+?)\s+(?:to start|;)/)?.[1]
      ?? text.match(/variable\(s\)\s+([A-Za-z0-9_, ]+?)\s*;/)?.[1]
      ?? '';
    return tr('inspect.errNeedsVariables', [names.trim()]);
  }
  if (lower.includes('service call')) {
    return tr('inspect.errServiceCall');
  }
  if (lower.includes('could not be deployed')) {
    return tr('inspect.errDeployFailed');
  }
  if (lower.includes('only a timer')) {
    return tr('inspect.errOnlyTimer');
  }
  if (lower.includes('failed permanently')) {
    return tr('inspect.errDeadletter');
  }
  if (lower.includes('no executable job')) {
    return tr('inspect.errNoExecutableJob');
  }
  if (lower.includes('no failed job')) {
    return tr('inspect.errNoFailedJob');
  }
  if (lower.includes('already paused')) {
    return tr('inspect.errAlreadyPaused');
  }
  if (lower.includes('not paused')) {
    return tr('inspect.errNotPaused');
  }
  if (lower.includes('already in that state')) {
    return tr('inspect.errAlreadyState');
  }
  if (lower.includes('cannot be paused')) {
    return tr('inspect.errCasePause');
  }
  if (lower.includes('message events can only')) {
    return tr('inspect.errMessageCase');
  }
  if (lower.includes('variable name must')) {
    return tr('inspect.errVariableName');
  }
  if (lower.includes('could not be')) {
    return tr('inspect.errGenericAction');
  }
  // Không bao giờ hiện nguyên văn tiếng Anh/thuật ngữ hệ thống
  // khi locale VI: thông điệp chưa map -> câu chung tiếng người.
  return getLocale() === 'vi' ? tr('inspect.errGenericAction') : text;
}

/** Dead-letter exception line: backend plain language -> locale. */
function exceptionText(text?: string | null): string {
  if (!text) return tr('inspect.errJobFailed');
  const lower = text.toLowerCase();
  if (lower.includes('paused')) return tr('inspect.errPaused');
  if (lower.includes('changed at the same time')) {
    return tr('inspect.errGenericAction');
  }
  if (lower.includes('nothing is waiting')) {
    return tr('inspect.errNothingWaiting');
  }
  return getLocale() === 'vi' ? tr('inspect.errJobFailed') : text;
}

function typeLabel(type?: string | null): string {
  if (type === 'case') return tr('inspect.typeCase');
  if (type === 'process') return tr('inspect.typeProcess');
  return type ?? '';
}

type MainView = 'detail' | 'result';
type ContextTab = 'variables' | 'tree' | 'waiting' | 'timeline'
  | 'details';

interface NodeMenu {
  element: PlacedElement;
  x: number;
  y: number;
}

export function InspectShell({ identity }: { identity: Identity }) {
  const { permissions } = usePermissions(identity);
  const allowed = hasPermission(
    permissions, 'inspect:instance:view');
  const canWrite = can(permissions, 'inspectWrite');
  const canDelete = can(permissions, 'inspectDelete');
  const [instances, setInstances] = useState<InspectInstance[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(0);
  const [expandedVars, setExpandedVars] = useState<Set<string>>(
    new Set());
  const [definitions, setDefinitions] = useState<InspectDefinition[]>([]);
  const [testModels, setTestModels] = useState<InspectTestModel[]>([]);
  const [detail, setDetail] = useState<InspectDetail | null>(null);
  const [result, setResult] = useState<InspectTestResult | null>(null);
  const [view, setView] = useState<MainView>('detail');
  const [contextTab, setContextTab] = useState<ContextTab>('variables');
  const [query, setQuery] = useState('');
  const PAGE_SIZE = 20;
  const [error, setError] = useState<string | null>(null);
  const [editing, setEditing] = useState<string | null>(null);
  const [editText, setEditText] = useState('');
  const [triggerName, setTriggerName] = useState('');
  const [diagramView, setDiagramView] = useState<DiagramView>(FIT_VIEW);
  const [nodeMenu, setNodeMenu] = useState<NodeMenu | null>(null);
  const [expression, setExpression] = useState('');
  const [evalResult, setEvalResult] =
    useState<InspectEvaluateResult | null>(null);
  const [fullscreen, setFullscreen] = useState(false);
  const [confirmAction, setConfirmAction] = useState<{
    text: string; run: () => void; danger?: boolean;
  } | null>(null);
  const [newVarName, setNewVarName] = useState('');
  const [newVarValue, setNewVarValue] = useState('');
  const [varFilter, setVarFilter] = useState('');
  const [listTruncated, setListTruncated] = useState(false);
  const [narrow, setNarrow] = useState(
    () => window.matchMedia('(max-width: 640px)').matches);
  useEffect(() => {
    const mq = window.matchMedia('(max-width: 640px)');
    const onChange = () => setNarrow(mq.matches);
    mq.addEventListener('change', onChange);
    return () => mq.removeEventListener('change', onChange);
  }, []);
  // Mô hình cần biến bắt buộc: hỏi ngay tại hàng trước khi chạy,
  // thay vì bấm Chạy rồi nhận lỗi generic (NN/g #5).
  const [runPrompt, setRunPrompt] = useState<{
    key: string; values: Record<string, string>;
  } | null>(null);
  const detailRef = useRef<InspectDetail | null>(null);
  detailRef.current = detail;
  const diagramCardRef = useRef<HTMLElement | null>(null);
  const panRef = useRef<{ x: number; y: number; view: DiagramView;
    moved: boolean } | null>(null);
  // Deep-link là nguồn sự thật của selection (adv-7 vòng 3): route
  // đọc từ hash lúc mount và mỗi hashchange (back/forward/dán link);
  // list reload không bao giờ tự thay phiên trong hash bằng phiên
  // đầu. LatestOnly chặn completion cũ (reload chồng nhau do
  // StrictMode/identity/query/page) ghi đè ý định mới hơn — gốc của
  // lỗi nhảy phiên lặng lẽ.
  const [linkError, setLinkError] = useState<string | null>(null);
  const routeRef = useRef<InspectRoute | null>(
    inspectRouteFromHash(window.location.hash) ?? null);
  const autoSelectRef = useRef(true);
  const reloadGuardRef = useRef(new LatestOnly());
  const selectionGuardRef = useRef(new LatestOnly());
  const openingRef = useRef<InspectRoute | null>(null);
  const identityKey = `${identity.tenant}|${identity.user}`
    + `|${identity.groups}`;
  const identityKeyRef = useRef(identityKey);

  const writeHash = useCallback((
    target: InspectRoute | null, mode: 'push' | 'replace',
  ) => {
    routeRef.current = target;
    const hash = target
      ? inspectHash(target.type, target.id) : inspectHash();
    if (window.location.hash === hash) return;
    if (mode === 'push') {
      window.history.pushState(null, '', hash);
    } else {
      window.history.replaceState(null, '', hash);
    }
  }, []);

  const clearSelection = useCallback((suppressAutoSelect: boolean) => {
    selectionGuardRef.current.invalidate();
    openingRef.current = null;
    setDetail(null);
    detailRef.current = null;
    setResult(null);
    setView('detail');
    autoSelectRef.current = !suppressAutoSelect;
    writeHash(null, 'replace');
  }, [writeHash]);

  const openDetail = useCallback(async (
    target: InspectRoute,
    historyMode: 'push' | 'replace' | 'none',
  ): Promise<InspectDetail | null> => {
    const token = selectionGuardRef.current.next();
    openingRef.current = target;
    if (historyMode !== 'none') writeHash(target, historyMode);
    else routeRef.current = target;
    try {
      const loaded = await inspectApi.detail(
        identity, target.type, target.id);
      if (!selectionGuardRef.current.isLatest(token)) return null;
      openingRef.current = null;
      setDetail(loaded);
      detailRef.current = loaded;
      setView('detail');
      setLinkError(null);
      setError(null);
      autoSelectRef.current = true;
      // Hash đã đúng target từ lúc ghi ý định; chỉ đồng bộ lại nếu
      // backend trả type/id khác (không viết lại sang phiên khác).
      if (!sameInspectRoute(routeRef.current,
        { type: loaded.type, id: loaded.id })) {
        writeHash({ type: loaded.type, id: loaded.id }, 'replace');
      }
      return loaded;
    } catch (e) {
      if (!selectionGuardRef.current.isLatest(token)) return null;
      openingRef.current = null;
      // Phiên không tồn tại/không quyền: toast sạch + trạng thái
      // trống rõ, KHÔNG tự mở phiên khác thay thế (adv-7).
      const message = inspectError(e);
      setError(message);
      setLinkError(message);
      clearSelection(true);
      return null;
    }
  }, [identity, writeHash, clearSelection]);

  const reload = useCallback(async (
    opts?: { searchSelection?: boolean },
  ) => {
    if (!allowed) return;
    const token = reloadGuardRef.current.next();
    if (identityKeyRef.current !== identityKey) {
      // Identity đổi: chi tiết của tenant/user cũ không được ở lại;
      // route trong hash được kiểm chứng lại dưới identity mới
      // (không quyền/không tồn tại -> toast + trống, adv-7).
      identityKeyRef.current = identityKey;
      selectionGuardRef.current.invalidate();
      openingRef.current = null;
      setDetail(null);
      detailRef.current = null;
      setLinkError(null);
      autoSelectRef.current = true;
    }
    try {
      const [list, defs, models] = await Promise.all([
        inspectApi.instances(identity, '', query, page, PAGE_SIZE),
        inspectApi.definitions(identity),
        inspectApi.testModels(identity),
      ]);
      if (!reloadGuardRef.current.isLatest(token)) return;
      setInstances(list.items);
      setTotal(list.total);
      setListTruncated(Boolean(list.truncated));
      setDefinitions(defs.items);
      setTestModels(models.items);
      const current = detailRef.current
        ? { type: detailRef.current.type, id: detailRef.current.id }
        : null;
      const decision = resolveInspectSelection({
        route: inspectRouteFromHash(window.location.hash),
        current,
        items: list.items,
        query,
        searchSelection: Boolean(opts?.searchSelection),
        autoSelect: autoSelectRef.current,
      });
      if (decision.kind === 'open-route') {
        // Đang mở đúng target này rồi thì không khởi động lại:
        // reload chồng nhau không được nhân đôi/đè selection.
        if (!sameInspectRoute(openingRef.current, decision.target)) {
          await openDetail(decision.target, 'none');
        }
      } else if (decision.kind === 'open-first') {
        await openDetail(decision.target, 'replace');
      } else if (decision.kind === 'clear') {
        // Search không kết quả / chưa có phiên: không giữ chi tiết
        // hay kết quả kiểm thử cũ (trạng thái trống nhất quán).
        setLinkError(null);
        clearSelection(false);
      }
    } catch (e) {
      if (reloadGuardRef.current.isLatest(token)) {
        setError(inspectError(e));
      }
    }
  }, [identity, identityKey, allowed, query, page, openDetail,
    clearSelection]);

  const prevQueryRef = useRef(query);
  useEffect(() => {
    const searchSelection = prevQueryRef.current !== query;
    prevQueryRef.current = query;
    void reload({ searchSelection });
  }, [reload, query]);

  // Back/forward + dán deep-link khi shell đang mở: hash quyết định
  // phiên, kể cả khi phiên đó không nằm trong trang/search hiện tại.
  useEffect(() => {
    const onHashChange = () => {
      const route = inspectRouteFromHash(window.location.hash);
      if (route === undefined) return;
      routeRef.current = route;
      if (!route) {
        // Về `#/inspect`: như vào khu vực, auto-select phiên đầu.
        autoSelectRef.current = true;
        setLinkError(null);
        void reload();
        return;
      }
      const current = detailRef.current
        ? { type: detailRef.current.type, id: detailRef.current.id }
        : null;
      if (sameInspectRoute(route, current)
        || sameInspectRoute(route, openingRef.current)) return;
      void openDetail(route, 'none');
    };
    window.addEventListener('hashchange', onHashChange);
    return () => window.removeEventListener('hashchange', onHashChange);
  }, [openDetail, reload]);

  // Lỗi là toast tự tắt, không banner thường trực.
  useEffect(() => {
    if (!error) return undefined;
    const timer = window.setTimeout(() => setError(null), 6000);
    return () => window.clearTimeout(timer);
  }, [error]);

  // Phiên mới: diagram về fit căn giữa, đóng menu/evaluate cũ.
  const detailId = detail?.id;
  useEffect(() => {
    setDiagramView(FIT_VIEW);
    setNodeMenu(null);
    setEvalResult(null);
  }, [detailId]);

  useEffect(() => { setNodeMenu(null); }, [contextTab, view]);

  useEffect(() => {
    if (!nodeMenu) return undefined;
    const onPointer = (event: PointerEvent) => {
      const target = event.target as HTMLElement;
      if (!target.closest('.inspect-node-menu')
        && !target.closest('.inspect-node')) {
        setNodeMenu(null);
      }
    };
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') setNodeMenu(null);
    };
    document.addEventListener('pointerdown', onPointer);
    document.addEventListener('keydown', onKey);
    return () => {
      document.removeEventListener('pointerdown', onPointer);
      document.removeEventListener('keydown', onKey);
    };
  }, [nodeMenu]);

  useEffect(() => {
    const onChange = () => setFullscreen(Boolean(
      document.fullscreenElement));
    document.addEventListener('fullscreenchange', onChange);
    return () => document.removeEventListener(
      'fullscreenchange', onChange);
  }, []);

  const act = async (work: () => Promise<InspectDetail>) => {
    // Mutation/chạy thử không được đè selection mới hơn (back/click
    // trong lúc chờ): kết quả cũ chỉ làm mới list, không đổi phiên
    // đang xem hay hash (adv-7).
    const token = selectionGuardRef.current.current();
    try {
      const loaded = await work();
      if (selectionGuardRef.current.isLatest(token)) {
        setDetail(loaded);
        detailRef.current = loaded;
        setView('detail');
        setNodeMenu(null);
        setError(null);
        setLinkError(null);
        autoSelectRef.current = true;
        const target = { type: loaded.type, id: loaded.id };
        writeHash(target, sameInspectRoute(routeRef.current, target)
          ? 'replace' : 'push');
      }
      void reload();
    } catch (e) {
      if (selectionGuardRef.current.isLatest(token)) {
        setError(inspectError(e));
      }
    }
  };

  /** Chạy thử: mô hình cần biến bắt buộc thì hỏi tại hàng trước. */
  const startDefinition = (definition: InspectDefinition) => {
    const required = definition.requiredVariables ?? [];
    if (required.length > 0 && runPrompt?.key !== definition.key) {
      setRunPrompt({ key: definition.key, values: {} });
      return;
    }
    const variables = Object.fromEntries(required.map(
      (name) => [name, runPrompt?.values[name] ?? '']));
    setRunPrompt(null);
    void act(() => inspectApi.startTestRun(
      identity, definition.type, definition.key, variables));
  };

  if (!allowed) {
    return (
      <div className="hub-forbidden" role="alert">
        <SafetyCertificateOutlined aria-hidden />
        <span className="muted">{tr('inspect.access')}</span>
      </div>
    );
  }

  const diagram = detail
    ? layoutDiagram(detail.diagram, detail.connectors ?? []) : null;
  const viewBox = diagram
    ? diagramViewBox(diagram.width, diagram.height, diagramView)
    : null;
  const breakpointIds = new Set(
    detail?.breakpoints.map((b) => b.activityId) ?? []);
  const currentNames = detail
    ? activityNames(detail.currentActivities, detail.diagram,
      detail.currentActivityNames)
    : [];
  const allVariables = detail ? visibleVariables(detail.variables) : [];
  const variables = varFilter.trim()
    ? allVariables.filter((v) => v.name.toLowerCase()
      .includes(varFilter.trim().toLowerCase()))
    : allVariables;
  const finished = isFinishedStatus(detail?.status);
  const suspended = detail?.status === 'suspended';
  const waiting = detail?.waitingEvents ?? [];
  const exceptions = detail?.exceptions ?? [];
  const otherJobs = (detail?.jobs ?? []).filter(
    (job) => job.kind !== 'timer');

  const zoomBy = (factor: number) => setDiagramView((current) => ({
    ...current, scale: clampZoom(current.scale * factor),
  }));

  const toggleFullscreen = async () => {
    try {
      if (document.fullscreenElement) {
        await document.exitFullscreen();
      } else {
        await diagramCardRef.current?.requestFullscreen();
      }
    } catch {
      // Fullscreen bị chặn: giữ nguyên layout thường.
    }
  };

  const waitingDisplayName = (event: InspectWaitingEvent): string => (
    event.name
    ?? (event.elementId && detail
      ? activityNames([event.elementId], detail.diagram)[0]
      : undefined)
    ?? tr(WAITING_KIND_KEYS[event.kind] as never)
    ?? event.kind);

  const triggerWaiting = (event: InspectWaitingEvent) => {
    if (!detail) return;
    const name = waitingDisplayName(event);
    setConfirmAction({
      text: event.kind === 'timer' && event.dueDate
        ? tr('inspect.confirmTriggerTimer',
          [name, formatLocalTime(event.dueDate)])
        : tr('inspect.confirmTrigger', [name]),
      run: () => doTriggerWaiting(event),
    });
  };

  const doTriggerWaiting = (event: InspectWaitingEvent) => {
    if (!detail) return;
    if (event.kind === 'timer') {
      void act(() => inspectApi.trigger(identity, detail.type,
        detail.id, 'timer', undefined,
        { jobId: event.jobId ?? undefined }));
    } else if (event.kind === 'signal' || event.kind === 'message') {
      void act(() => inspectApi.trigger(identity, detail.type,
        detail.id, event.kind, event.name ?? undefined,
        { executionId: event.executionId ?? undefined }));
    } else {
      void act(() => inspectApi.trigger(identity, detail.type,
        detail.id, 'trigger', undefined,
        { executionId: event.executionId ?? undefined }));
    }
  };

  const openNodeMenu = (element: PlacedElement,
    clientX?: number, clientY?: number,
    target?: SVGGElement | null) => {
    const wrap = target?.closest('.inspect-diagram-viewport')
      ?.getBoundingClientRect();
    const rect = target?.getBoundingClientRect();
    const x = clientX ?? (rect ? rect.left + rect.width / 2 : 8);
    const y = clientY ?? (rect ? rect.bottom : 8);
    setNodeMenu({
      element,
      x: wrap ? Math.max(4, Math.min(x - wrap.left,
        Math.max(4, wrap.width - 190))) : 8,
      y: wrap ? Math.max(4, Math.min(y - wrap.top,
        Math.max(4, wrap.height - 120))) : 8,
    });
  };

  const renderNode = (element: PlacedElement) => {
    const kind = kindOf(element);
    const label = kind === 'sentry'
      ? tr('inspect.sentry') : element.name;
    const stateText = element.state === 'current'
      ? tr('inspect.stateCurrent')
      : element.state === 'completed'
        ? tr('inspect.stateCompleted')
        : element.state === 'incident'
          ? tr('inspect.stateIncident') : tr('inspect.statePending');
    return (
      <g key={element.id}
        className={`inspect-node kind-${kind} ${element.state}`
          + (nodeMenu?.element.id === element.id ? ' selected' : '')}
        tabIndex={kind === 'sentry' ? -1 : 0}
        role={kind === 'sentry' ? undefined : 'button'}
        aria-label={kind === 'sentry' ? undefined
          : `${label} · ${stateText}`}
        onKeyDown={kind === 'sentry' ? undefined : (event) => {
          if (event.key === 'Enter' || event.key === ' ') {
            event.preventDefault();
            event.stopPropagation();
            openNodeMenu(element, undefined, undefined,
              event.currentTarget as SVGGElement);
          }
        }}
        onClick={kind === 'sentry' ? undefined : (event) => {
          event.stopPropagation();
          openNodeMenu(element, event.clientX, event.clientY,
            event.currentTarget as SVGGElement);
        }}>
        <title>{label}</title>
        {kind === 'sentry' ? (
          <polygon points={[
            `${element.px + element.pw / 2},${element.py}`,
            `${element.px + element.pw},${element.py + element.ph / 2}`,
            `${element.px + element.pw / 2},${element.py + element.ph}`,
            `${element.px},${element.py + element.ph / 2}`,
          ].join(' ')} />
        ) : (
          <rect x={element.px} y={element.py}
            width={element.pw} height={element.ph}
            rx={kind === 'stage' ? 10 : 6} />
        )}
        {breakpointIds.has(element.id) && (
          <circle className="inspect-bp"
            cx={element.px + 8} cy={element.py + 8} r={5} />
        )}
        {kind === 'step' && element.state === 'current' && (
          <g className="inspect-current-badge" aria-hidden>
            <circle cx={element.px + element.pw - 2} cy={element.py + 2}
              r={10} />
            <path d={`M ${element.px + element.pw - 5} ${element.py - 3}`
              + ` L ${element.px + element.pw + 3} ${element.py + 2}`
              + ` L ${element.px + element.pw - 5} ${element.py + 7} Z`} />
          </g>
        )}
        {kind === 'step' && element.state === 'incident' && (
          <g className="inspect-incident-badge" aria-hidden>
            <circle cx={element.px + element.pw - 2} cy={element.py + 2}
              r={10} />
            <text x={element.px + element.pw - 2} y={element.py + 2}
              textAnchor="middle" dominantBaseline="middle">!</text>
          </g>
        )}
        {kind !== 'sentry' && (() => {
          // Nhãn bước tối đa 2 dòng (wrapNodeLabel) thay vì cắt
          // một dòng; stage giữ một dòng ở đầu khung.
          const lines = kind === 'stage'
            ? [element.name.length > 34
              ? `${element.name.slice(0, 33)}…` : element.name]
            : wrapNodeLabel(element.name);
          const cx = kind === 'stage'
            ? element.px + 12 : element.px + element.pw / 2;
          const cy = kind === 'stage'
            ? element.py + 20 : element.py + element.ph / 2;
          return (
            <text x={cx} y={cy}
              textAnchor={kind === 'stage' ? 'start' : 'middle'}
              dominantBaseline="middle">
              {lines.map((line, index) => (
                <tspan key={index} x={cx}
                  dy={index === 0
                    ? (lines.length > 1 ? '-0.55em' : '0')
                    : '1.15em'}>
                  {line}
                </tspan>
              ))}
            </text>
          );
        })()}
      </g>
    );
  };

  return (
    <div data-region="inspect.shell" className="inspect-shell">
      <aside className="inspect-side">
        <div className="inspect-side-head">
          <strong>{tr('inspect.instances')}</strong>
          <span className="inspect-side-head-actions">
            <GlobalCommandSearch identity={identity} />
            <DsIconBtn label={tr('common.refresh')} dataIcon="refresh"
              icon={<ReloadOutlined aria-hidden />}
              onClick={() => void reload()} />
          </span>
        </div>
        {(total > 8 || query) && (
        <TextField controlClassName="inspect-search" value={query}
          placeholder={tr('inspect.searchScope')}
          aria-label={tr('inspect.searchScope')}
          onChange={(e) => { setQuery(e.target.value); setPage(0); }} />
        )}
        <div className="inspect-list inspect-list-main">
          {instances.length === 0 && (
            <div className="empty-state" role="status"
              style={{ padding: '20px 12px' }}>
              <BugOutlined aria-hidden />
              <span className="muted">
                {query ? tr('inspect.noResults')
                  : tr('inspect.emptyTitle')}
              </span>
            </div>
          )}
          {instances.map((instance) => (
            <Btn variant="ghost" key={`${instance.type}-${instance.id}`} type="button"
              data-row="true" title={instance.name ?? instance.definitionKey ?? undefined}
              className={`inspect-row${detail?.id === instance.id ? ' active' : ''}`}
              onClick={() => void openDetail(
                { type: instance.type, id: instance.id }, 'push')}>
              <span className="inspect-row-name"
                title={instance.name ?? instance.definitionKey ?? undefined}>
                {instance.name ?? instance.definitionKey}
              </span>
              {instance.status === 'running'
                ? <span className="inspect-status-dot"
                    role="img" aria-label={statusLabel(instance.status)}
                    title={statusLabel(instance.status)} />
                : <span className={`inspect-chip ${instance.status ?? ''}`}>
                    {statusLabel(instance.status)}
                  </span>}
              <span className="muted inspect-row-sub">
                {typeLabel(instance.type)}
                {instance.startTime
                  ? ` · ${formatLocalTimeWithSeconds(instance.startTime)}` : ''}
                {instance.businessKey ? ` · ${instance.businessKey}` : ''}
              </span>
            </Btn>
          ))}
        </div>

        {total > PAGE_SIZE && (
          <div className="inspect-pager">
            <DsIconBtn label={tr('inspect.prevPage')} dataIcon="chevronLeft"
              icon={<CanonicalIcon action="chevronLeft" context="navigation" />}
              disabled={page === 0}
              onClick={() => setPage(page - 1)} />
            <span className="muted">
              {tr('inspect.rangeOf', [
                page * PAGE_SIZE + 1,
                Math.min(total, (page + 1) * PAGE_SIZE), total])}
            </span>
            <DsIconBtn label={tr('inspect.nextPage')} dataIcon="chevronRight"
              icon={<CanonicalIcon action="chevronRight" context="navigation" />}
              disabled={(page + 1) * PAGE_SIZE >= total}
              onClick={() => setPage(page + 1)} />
          </div>
        )}
        {listTruncated && (
          <span className="muted">{tr('inspect.listTruncated')}</span>
        )}

        {canWrite && (
        <details className="inspect-side-tools">
          <summary>{tr('inspect.testing')}</summary>
          <div className="inspect-side-tools-body">
        {definitions.length > 0 && (
        <>
        <div className="inspect-side-head">
          <strong>{tr('inspect.testRun')}</strong>
        </div>
        <div className="inspect-list inspect-list-sub">
          {definitions.map((definition) => (
            <div key={`${definition.type}-${definition.key}`}
              className="inspect-row static">
              <span className="inspect-row-name">{definition.name}</span>
              <DsIconBtn dataIcon="play"
                label={`${tr('inspect.run')}: ${definition.name}`}
                icon={<PlayCircleOutlined aria-hidden />}
                onClick={() => startDefinition(definition)} />
              <span className="muted inspect-row-sub">
                {typeLabel(definition.type)} · v{definition.version}
                {(definition.requiredVariables?.length ?? 0) > 0
                  && ` · ${tr('inspect.needsVariables', [
                    definition.requiredVariables!.join(', ')])}`}
              </span>
              {runPrompt?.key === definition.key
                && (definition.requiredVariables ?? []).map((name) => (
                  <TextField key={name} controlClassName="inspect-search"
                    value={runPrompt.values[name] ?? ''}
                    placeholder={name} aria-label={name}
                    onChange={(e) => setRunPrompt({
                      key: definition.key,
                      values: { ...runPrompt.values,
                        [name]: e.target.value },
                    })}
                    onKeyDown={(e) => {
                      if (e.key === 'Enter') {
                        startDefinition(definition);
                      }
                    }} />
                ))}
            </div>
          ))}
        </div>
        </>
        )}

        {testModels.length > 0 && (
        <>
        <div className="inspect-side-head">
          <strong>{tr('inspect.testSets')}</strong>
        </div>
        <div className="inspect-list inspect-list-sub">
          {testModels.map((model) => (
            <div key={model.key} className="inspect-row static">
              <span className="inspect-row-name">{model.name}</span>
              <DsIconBtn dataIcon="play"
                label={`${tr('inspect.runTest')}: ${model.name}`}
                icon={<PlayCircleOutlined aria-hidden />}
                onClick={async () => {
                  try {
                    setResult(await inspectApi.runTestModel(
                      identity, model.key));
                    setView('result');
                    setError(null);
                  } catch (e) {
                    setError(inspectError(e));
                  }
                }} />
              <span className="muted inspect-row-sub">
                {tr('inspect.testsCount', [model.tests])}
              </span>
            </div>
          ))}
        </div>
        </>
        )}
        <TestModelTools identity={identity} testModels={testModels} />
        <RecordingPanel identity={identity} definitions={definitions}
          onOpen={(type, id) => void openDetail(
            { type, id }, 'push')} />
          </div>
        </details>
        )}
      </aside>

      <main className="inspect-main">
        {error && (
          <div className="inspect-error inspect-toast" role="alert">
            <span>{error}</span>
            <DsIconBtn label={tr('common.close')} dataIcon="close"
              icon={<CloseOutlined aria-hidden />}
              onClick={() => setError(null)} />
          </div>
        )}

        {!detail && !result && (
          <section className="inspect-card inspect-empty-main empty-state"
            style={{ alignItems: 'center', textAlign: 'center' }}>
            <BugOutlined aria-hidden />
            <strong>
              {query ? tr('inspect.noResults')
                : linkError ?? tr('inspect.emptyTitle')}
            </strong>
            {!query && linkError && instances.length > 0 && (
              <span className="muted">{tr('inspect.linkGoneHint')}</span>
            )}
            {!query && !linkError && (
              <span className="muted">{tr('inspect.emptyHint')}</span>
            )}
            {query ? (
              <Btn variant="secondary" type="button"
                onClick={() => { setQuery(''); setPage(0); }}>
                {tr('inspect.clearSearch')}
              </Btn>
            ) : !linkError && canWrite && definitions[0] && (() => {
              const first = definitions.find(
                (d) => (d.requiredVariables?.length ?? 0) === 0)
                ?? definitions[0];
              return (
                <Btn variant="primary" type="button"
                  onClick={() => startDefinition(first)}>
                  <PlayCircleOutlined aria-hidden />{' '}
                  {tr('inspect.testRun')}: {first.name}
                </Btn>
              );
            })()}
          </section>
        )}

        {result && (
          <TabScrollCue className="inspect-view-tabs" role="tablist"
            label={tr('inspect.detailTab')}>
            {detail && (
            <Btn variant="ghost" type="button" role="tab"
              aria-selected={view === 'detail'}
              className={view === 'detail' ? 'active' : ''}
              onClick={() => setView('detail')}>
              {tr('inspect.detailTab')}
            </Btn>
            )}
            <Btn variant="ghost" type="button" role="tab"
              aria-selected={view === 'result'}
              className={view === 'result' ? 'active' : ''}
              onClick={() => setView('result')}>
              {tr('inspect.resultTab')}
            </Btn>
          </TabScrollCue>
        )}

        {view === 'result' && result && (
          <section className="inspect-card" aria-label={tr('inspect.resultTab')}>
            <h3>
              <BugOutlined aria-hidden /> {result.name}
              <span className={`inspect-chip ${result.status}`}>
                {statusLabel(result.status)} · {result.passed}
                <CanonicalIcon action="check" context="inline" />
                {' '}{result.failed}
                <CanonicalIcon action="x" context="inline" />
                {result.skipped ? ` ${result.skipped}–` : ''}
              </span>
              <DsIconBtn className="inspect-close" dataIcon="close"
                label={tr('inspect.closeResult')}
                icon={<CloseOutlined aria-hidden />}
                onClick={() => { setResult(null); setView('detail'); }} />
            </h3>
            {result.tests.map((test) => (
              <div key={test.key} className="inspect-test">
                <strong>{test.name}</strong>
                <span className={`inspect-chip ${test.status}`}>
                  {statusLabel(test.status)}
                </span>
                <table className="inspect-table">
                  <thead>
                    <tr>
                      <th>{tr('inspect.name')}</th>
                      <th>{tr('inspect.expected')}</th>
                      <th>{tr('inspect.actual')}</th>
                      <th aria-label="ok" />
                    </tr>
                  </thead>
                  <tbody>
                    {test.assertions.map((assertion, index) => (
                      <tr key={index}>
                        <td>{assertion.name}</td>
                        <td>{formatValue(assertion.expected)}</td>
                        <td>{formatValue(assertion.actual)}</td>
                        <td title={assertion.passed
                          ? tr('inspect.statusPassed')
                          : tr('inspect.statusFailed')}>
                          <CanonicalIcon
                            action={assertion.passed ? 'check' : 'x'}
                            context="status" />
                          <span className="sr-only">{assertion.passed
                            ? tr('inspect.statusPassed')
                            : tr('inspect.statusFailed')}</span>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            ))}
          </section>
        )}

        {view === 'detail' && detail && diagram && viewBox && (
          <>
            <section className="inspect-card" style={{
              display: 'flex', alignItems: 'flex-start', gap: 12,
              flexWrap: 'wrap', padding: '10px 12px',
            }}>
              <h3 style={{
                margin: 0, flex: '1 1 180px', minWidth: 0,
                ...(narrow ? { columnGap: 6, rowGap: 2 } : {}),
              }}>
                {detail.name ?? detail.definitionKey}
                <span className={`inspect-chip ${detail.status ?? ''}`}
                  style={{ flex: '0 0 auto' }}>
                  {statusLabel(detail.status)}
                </span>
                {currentNames.length > 0 && (
                  <span className="muted" style={{
                    display: 'block', marginTop: 2,
                    flex: narrow ? '1 1 100%' : undefined,
                    fontSize: 12, fontWeight: 400,
                  }}>
                    {tr('inspect.current')}: {currentNames.join(', ')}
                  </span>
                )}
              </h3>
              <div className="inspect-actions" style={{
                marginLeft: 'auto', flex: '0 0 auto',
              }}>
                {(finished || !canWrite) && (
                  <span className="inspect-chip">
                    {tr('inspect.readOnly')}
                  </span>
                )}
                {canWrite && detail.canPause && (
                  <Btn variant="primary" type="button"
                    onClick={() => void act(() => inspectApi.step(
                      identity, detail.type, detail.id, 'pause'))}>
                    <PauseCircleOutlined aria-hidden />{' '}
                    {tr('inspect.pause')}
                  </Btn>
                )}
                {canWrite && detail.canResume && (
                  <Btn variant="primary" type="button"
                    onClick={() => void act(() => inspectApi.step(
                      identity, detail.type, detail.id, 'resume'))}>
                    <PlayCircleOutlined aria-hidden />{' '}
                    {tr('inspect.resume')}
                  </Btn>
                )}
                {canWrite && !finished && (detail.jobs ?? []).some(
                  (job) => job.kind === 'executable') && (
                  <Btn variant="secondary" type="button"
                    onClick={() => void act(() => inspectApi.step(
                      identity, detail.type, detail.id, 'step-job'))}>
                    <StepForwardOutlined aria-hidden />{' '}
                    {tr('inspect.stepJob')}
                  </Btn>
                )}
                {canWrite && !finished && waiting.some(
                  (event) => event.kind === 'timer') && (() => {
                  const timer = waiting.find(
                    (event) => event.kind === 'timer')!;
                  return (
                    <Btn variant="secondary" type="button"
                      onClick={() => triggerWaiting(timer)}>
                      <StepForwardOutlined aria-hidden />{' '}
                      {tr('inspect.triggerTimer')}
                    </Btn>
                  );
                })()}
                {canDelete && detail.isTestRun && (
                  <Btn variant="danger" type="button" className="inspect-danger-btn"
                    title={tr('inspect.deleteTest')}
                    onClick={() => setConfirmAction({
                      danger: true,
                      text: tr('inspect.confirmDeleteTest'),
                      run: async () => {
                      try {
                        await inspectApi.deleteTestInstance(
                          identity, detail.type, detail.id);
                        // Entry history của phiên đã xoá bị replace:
                        // back không quay lại phiên không còn tồn tại,
                        // reload auto-select phiên còn lại như cũ.
                        setLinkError(null);
                        clearSelection(false);
                        void reload();
                      } catch (e) {
                        setError(inspectError(e));
                      }
                      },
                    })}>
                    <DeleteOutlined aria-hidden />{' '}
                    {tr('inspect.deleteTest')}
                  </Btn>
                )}
              </div>
            </section>

            <div className="inspect-detail-grid">
              <section className="inspect-card inspect-diagram-card"
                ref={diagramCardRef}
                aria-label={tr('inspect.diagram')}>
                <h3>{tr('inspect.diagram')}
                  <span className="inspect-legend">
                    {detail.diagram.some((e) => kindOf(e) === 'stage') && (
                      <>
                        <span className="inspect-legend-stage" />
                        {tr('inspect.stage')}
                      </>
                    )}
                    {detail.diagram.some((e) => kindOf(e) === 'step') && (
                      <>
                        <span className="inspect-legend-step" />
                        {tr('inspect.step')}
                      </>
                    )}
                    {detail.diagram.some((e) => kindOf(e) === 'sentry') && (
                      <>
                        <span className="inspect-legend-sentry" />
                        {tr('inspect.sentry')}
                      </>
                    )}
                    {detail.currentActivities.length > 0 && (
                      <>
                        <span className="inspect-legend-current" />
                        {tr('inspect.stateCurrent')}
                      </>
                    )}
                    {(detail.incidentActivities?.length ?? 0) > 0 && (
                      <>
                        <span className="inspect-legend-incident" />
                        {tr('inspect.stateIncident')}
                      </>
                    )}
                  </span>
                  <span className="inspect-diagram-tools">
                    <DsIconBtn label={tr('inspect.zoomOut')}
                      dataIcon="domain:zoom-out"
                      icon={<ZoomOutOutlined aria-hidden />}
                      onClick={() => zoomBy(1 / 1.3)} />
                    <span className="muted inspect-zoom-level">
                      {Math.round(diagramView.scale * 100)}%
                    </span>
                    <DsIconBtn label={tr('inspect.zoomIn')}
                      dataIcon="domain:zoom-in"
                      icon={<ZoomInOutlined aria-hidden />}
                      onClick={() => zoomBy(1.3)} />
                    <Btn variant="secondary" type="button"
                      title={tr('inspect.zoomFit')}
                      aria-label={tr('inspect.zoomFit')}
                      onClick={() => setDiagramView(FIT_VIEW)}>
                      {tr('inspect.zoomFit')}
                    </Btn>
                    <DsIconBtn
                      label={fullscreen
                        ? tr('inspect.exitFullscreen')
                        : tr('inspect.fullscreen')}
                      dataIcon={fullscreen ? 'compress' : 'expand'}
                      icon={fullscreen
                        ? <CompressOutlined aria-hidden />
                        : <ExpandOutlined aria-hidden />}
                      onClick={() => void toggleFullscreen()} />
                  </span>
                </h3>
                <div className="inspect-diagram-viewport">
                  <svg className="inspect-diagram"
                    style={{
                      display: 'block', margin: '0 auto',
                      // Sơ đồ ít node: không phóng khổng lồ theo khung,
                      // căn giữa ở bề rộng đọc được (S9-I1).
                      maxWidth: '100%',
                    }}
                    viewBox={viewBox.text}
                    preserveAspectRatio="xMidYMid meet"
                    role="img" aria-label={tr('inspect.diagram')}
                    onPointerDown={(event) => {
                      // No setPointerCapture: it retargets the click
                      // to the svg and node clicks never open the menu.
                      panRef.current = { x: event.clientX,
                        y: event.clientY, view: diagramView,
                        moved: false };
                    }}
                    onPointerMove={(event) => {
                      const pan = panRef.current;
                      if (!pan) return;
                      const rect = (event.currentTarget as SVGSVGElement)
                        .getBoundingClientRect();
                      const dx = event.clientX - pan.x;
                      const dy = event.clientY - pan.y;
                      if (Math.abs(dx) + Math.abs(dy) > 3) {
                        pan.moved = true;
                      }
                      // Kéo nền = pan: tâm viewBox dịch ngược chiều kéo.
                      const unitX = viewBox.w / Math.max(1, rect.width);
                      const unitY = viewBox.h / Math.max(1, rect.height);
                      setDiagramView({
                        scale: pan.view.scale,
                        cx: pan.view.cx
                          - dx * unitX / diagram.width,
                        cy: pan.view.cy
                          - dy * unitY / diagram.height,
                      });
                    }}
                    onPointerUp={(event) => {
                      const onNode = (event.target as Element)
                        .closest?.('.inspect-node');
                      if (!panRef.current?.moved && !onNode) {
                        setNodeMenu(null);
                      }
                      panRef.current = null;
                    }}>
                    <defs>
                      <marker id="inspect-arrow" viewBox="0 0 10 10"
                        refX="9" refY="5" markerWidth="7" markerHeight="7"
                        orient="auto-start-reverse">
                        <path d="M 0 0 L 10 5 L 0 10 z"
                          className="inspect-arrow-head" />
                      </marker>
                    </defs>
                    {diagram.placed
                      .filter((e) => kindOf(e) === 'stage')
                      .map(renderNode)}
                    {diagram.links.map((link) => (
                      <g key={link.id}
                        className={`inspect-link ${link.kind}`}>
                        <path d={link.path} fill="none"
                          markerEnd="url(#inspect-arrow)" />
                        {link.label && (
                          <text x={link.labelX} y={link.labelY}
                            className="inspect-link-label">
                            {EVENT_LABEL_KEYS[link.label]
                              ? tr(EVENT_LABEL_KEYS[link.label] as never)
                              : link.label}
                          </text>
                        )}
                      </g>
                    ))}
                    {diagram.placed
                      .filter((e) => kindOf(e) !== 'stage')
                      .map(renderNode)}
                  </svg>
                  {nodeMenu && (
                    <div className="inspect-node-menu" role="menu"
                      aria-label={tr('inspect.nodeMenu')}
                      style={{ left: nodeMenu.x, top: nodeMenu.y }}>
                      <strong>{nodeMenu.element.name}</strong>
                      <span className={`inspect-chip ${nodeMenu.element.state === 'current' ? 'running' : nodeMenu.element.state}`}>
                        {nodeMenu.element.state === 'current'
                          ? tr('inspect.stateCurrent')
                          : nodeMenu.element.state === 'incident'
                            ? tr('inspect.stateIncident')
                            : nodeMenu.element.state === 'completed'
                              ? tr('inspect.stateCompleted')
                              : tr('inspect.statePending')}
                      </span>
                      {canWrite && !finished
                        && (breakpointIds.has(nodeMenu.element.id)
                          || nodeMenu.element.state !== 'completed') && (
                        breakpointIds.has(nodeMenu.element.id) ? (
                          <Btn variant="secondary" type="button"
                            role="menuitem"
                            onClick={() => void act(() =>
                              inspectApi.removeBreakpoint(identity,
                                detail.type, detail.id,
                                nodeMenu.element.id))}>
                            {tr('inspect.removeBreakpoint')}
                            {' · '}
                            {detail.breakpoints.find(
                              (b) => b.activityId
                                === nodeMenu.element.id)?.position
                              === 'after'
                              ? tr('inspect.breakpointAfter')
                              : tr('inspect.breakpointBefore')}
                          </Btn>
                        ) : (
                          <>
                            <Btn variant="secondary" type="button"
                              role="menuitem"
                              onClick={() => void act(() =>
                                inspectApi.addBreakpoint(identity,
                                  detail.type, detail.id,
                                  nodeMenu.element.id, 'before'))}>
                              {tr('inspect.breakpointBefore')}
                            </Btn>
                            <Btn variant="secondary" type="button"
                              role="menuitem"
                              onClick={() => void act(() =>
                                inspectApi.addBreakpoint(identity,
                                  detail.type, detail.id,
                                  nodeMenu.element.id, 'after'))}>
                              {tr('inspect.breakpointAfter')}
                            </Btn>
                          </>
                        )
                      )}
                      {canWrite && !finished
                        && nodeMenu.element.state === 'current' && (() => {
                          // Exact waiting execution/listener for this
                          // node; never a definition id or a guess.
                          const waitingRow = waiting.find(
                            (w) => w.elementId === nodeMenu.element.id
                              && w.executionId);
                          const treeRow = detail.executionTree.find(
                            (n) => Array.isArray(n.activityIds)
                              && (n.activityIds as string[]).includes(
                                nodeMenu.element.id));
                          const executionId = waitingRow?.executionId
                            ?? (typeof treeRow?.id === 'string'
                              ? treeRow.id : undefined);
                          if (detail.type === 'case' && !waitingRow) {
                            return null;
                          }
                          return (
                            <Btn variant="primary" type="button" role="menuitem"
                             
                              onClick={() => setConfirmAction({
                                text: tr('inspect.confirmTrigger', [
                                  nodeMenu.element.name]),
                                run: () => void act(() => inspectApi
                                  .trigger(identity, detail.type,
                                    detail.id, 'trigger', undefined,
                                    { executionId })),
                              })}>
                              <PlayCircleOutlined aria-hidden />{' '}
                              {tr('inspect.trigger')}
                            </Btn>
                          );
                        })()}
                      <DsIconBtn label={tr('inspect.closeResult')}
                        dataIcon="close"
                        icon={<CloseOutlined aria-hidden />}
                        onClick={() => setNodeMenu(null)} />
                    </div>
                  )}
                  {diagramView.scale !== 1 && (
                  <svg className="inspect-minimap"
                    viewBox={`0 0 ${diagram.width} ${diagram.height}`}
                    preserveAspectRatio="xMidYMid meet" role="img"
                    aria-label={tr('inspect.minimap')}
                    onClick={(event) => {
                      const rect = (event.currentTarget as SVGSVGElement)
                        .getBoundingClientRect();
                      setDiagramView((current) => ({
                        ...current,
                        cx: (event.clientX - rect.left) / rect.width,
                        cy: (event.clientY - rect.top) / rect.height,
                      }));
                    }}>
                    {diagram.placed.map((element) => (
                      <rect key={element.id} x={element.px}
                        y={element.py} width={element.pw}
                        height={element.ph}
                        className={`inspect-minimap-node ${element.state}`} />
                    ))}
                    <rect x={viewBox.x} y={viewBox.y}
                      width={viewBox.w} height={viewBox.h}
                      className="inspect-minimap-view" />
                  </svg>
                  )}
                </div>
              </section>

              <section className="inspect-card inspect-context"
                aria-label={tr('inspect.context')}>
                <TabScrollCue className="inspect-view-tabs" role="tablist"
                  label={tr('inspect.context')}>
                  {([
                    ['variables', tr('inspect.variables')],
                    ['tree', tr('inspect.tree')],
                    ['waiting', tr('inspect.waiting')],
                    ['timeline', tr('inspect.timeline')],
                    ['details', tr('inspect.details')],
                  ] as [ContextTab, string][]).map(([key, label]) => (
                    <Btn variant="ghost" key={key} type="button" role="tab"
                      aria-selected={contextTab === key}
                      className={contextTab === key ? 'active' : ''}
                      onClick={() => setContextTab(key)}>
                      {label}
                      {key === 'waiting' && waiting.length > 0
                        ? ` (${waiting.length})` : ''}
                    </Btn>
                  ))}
                </TabScrollCue>

                {contextTab === 'variables' && (
                  <div className="inspect-context-body">
                    {suspended && !finished && (
                      <p className="muted">{tr('inspect.pausedHint')}</p>
                    )}
                    {detail.variablesTruncated && (
                      <p className="muted">
                        {tr('inspect.variablesShown', [
                          allVariables.length,
                          detail.variablesTotal ?? allVariables.length])}
                      </p>
                    )}
                    {allVariables.length > 5 && (
                      <TextField controlClassName="inspect-search" value={varFilter}
                        placeholder={tr('inspect.varFilter')}
                        aria-label={tr('inspect.varFilter')}
                        onChange={(e) => setVarFilter(e.target.value)} />
                    )}
                    {variables.length === 0
                      ? (
                        <table className="inspect-table inspect-var-grid">
                          <thead>
                            <tr>
                              <th>{tr('inspect.name')}</th>
                              <th>{tr('inspect.value')}</th>
                              <th aria-label={tr('inspect.actions')} />
                            </tr>
                          </thead>
                          <tbody>
                            <tr>
                              <td className="inspect-var-empty"
                                colSpan={3} role="status">
                                {tr('inspect.noVariables')}
                              </td>
                            </tr>
                          </tbody>
                        </table>
                      )
                      : (
                        <table className="inspect-table" style={{
                          width: '100%', tableLayout: 'fixed',
                        }}>
                          <thead>
                            <tr>
                              <th style={{ width: narrow ? '34%' : undefined }}>
                                {tr('inspect.name')}</th>
                              <th>{tr('inspect.value')}</th>
                              <th aria-label={tr('inspect.actions')}
                                style={{ width: 84, paddingRight: 2 }} />
                            </tr>
                          </thead>
                          <tbody>
                            {variables.map((variable) => (
                              <tr key={variable.name}>
                                <td className="inspect-var-name"
                                  title={variable.name}>
                                  <code>{variable.name}</code>{' '}
                                  <span className="inspect-chip">
                                    {variableTypeLabel(variable.type)}
                                  </span>
                                </td>
                                <td className="inspect-var-value">
                                  {editing === variable.name ? (
                                    <TextField autoFocus value={editText}
                                      aria-label={variable.name}
                                      onChange={(e) => setEditText(e.target.value)}
                                      onKeyDown={(e) => {
                                        if (e.key === 'Enter') {
                                          setEditing(null);
                                          void act(() => inspectApi.setVariable(
                                            identity, detail.type, detail.id,
                                            variable.name,
                                            parseVariableValue(editText)));
                                        }
                                        if (e.key === 'Escape') setEditing(null);
                                      }} />
                                  ) : (
                                    <>
                                      <span className={
                                        expandedVars.has(variable.name)
                                          ? 'inspect-var-full'
                                          : 'inspect-var-clamp'}>
                                        {expandedVars.has(variable.name)
                                          ? formatValue(variable.value)
                                          : variablePreview(
                                              variable.value).text}
                                      </span>
                                      {variable.truncated && (
                                        <span className="inspect-chip">
                                          {tr('inspect.truncated', [
                                            variable.originalLength
                                              ?? ''])}
                                        </span>
                                      )}
                                      {variablePreview(variable.value)
                                        .isLong && (
                                        <Btn variant="ghost" type="button"
                                          className="inspect-link-btn"
                                          onClick={() => setExpandedVars(
                                            (prev) => {
                                              const next = new Set(prev);
                                              if (next.has(variable.name)) {
                                                next.delete(variable.name);
                                              } else {
                                                next.add(variable.name);
                                              }
                                              return next;
                                            })}>
                                          {expandedVars.has(variable.name)
                                            ? tr('inspect.showLess')
                                            : tr('inspect.showMore')}
                                        </Btn>
                                      )}
                                    </>
                                  )}
                                </td>
                                <td className="inspect-var-actions" style={{
                                  width: 84, paddingRight: 2,
                                  textAlign: 'right',
                                }}>
                                  {canWrite && !finished && !suspended
                                    && !variable.truncated && (
                                  <DsIconBtn dataIcon="edit"
                                    label={tr('inspect.editVariable')}
                                    icon={<EditOutlined aria-hidden />}
                                    onClick={() => {
                                      setEditing(variable.name);
                                      setEditText(
                                        typeof variable.value === 'string'
                                          ? variable.value
                                          : JSON.stringify(variable.value));
                                    }} />
                                  )}
                                  {canWrite && !finished && !suspended && (
                                  <DsIconBtn dataIcon="trash"
                                    label={`${tr('inspect.deleteVariable')}: ${variable.name}`}
                                    icon={<DeleteOutlined aria-hidden />}
                                    onClick={() => setConfirmAction({
                                      danger: true,
                                      text: tr(
                                        'inspect.confirmDeleteVariable',
                                        [variable.name]),
                                      run: () => void act(() => inspectApi
                                        .deleteVariable(identity,
                                          detail.type, detail.id,
                                          variable.name)),
                                    })} />
                                  )}
                                </td>
                              </tr>
                            ))}
                          </tbody>
                        </table>
                      )}
                    {canWrite && !finished && !suspended && (
                    <details className="inspect-var-tools">
                      <summary>{tr('inspect.addVariable')}</summary>
                    <div className="inspect-evaluate">
                      <TextField value={newVarName}
                        placeholder={tr('inspect.variableName')}
                        aria-label={tr('inspect.variableName')}
                        onChange={(e) => setNewVarName(e.target.value)} />
                      <TextField value={newVarValue}
                        placeholder={tr('inspect.variableValue')}
                        aria-label={tr('inspect.variableValue')}
                        onChange={(e) => setNewVarValue(e.target.value)} />
                      <Btn variant="secondary" type="button"
                        disabled={!/^[\p{L}][\p{L}\p{N}_$]{0,99}$/u
                          .test(newVarName.trim())}
                        onClick={() => {
                          const name = newVarName.trim();
                          void act(() => inspectApi.setVariable(
                            identity, detail.type, detail.id, name,
                            parseVariableValue(newVarValue)));
                          setNewVarName('');
                          setNewVarValue('');
                        }}>
                        {tr('inspect.addVariable')}
                      </Btn>
                    </div>
                    </details>
                    )}
                    {/* Evaluate là POST bị RBAC chặn với persona chỉ
                        xem (403 thật) — ẩn theo canWrite như nút ghi
                        khác, không để nút bấm rồi lỗi (UI9C readonly). */}
                    {!finished && canWrite && (
                    <details className="inspect-var-tools">
                      <summary>{tr('inspect.evaluate')}</summary>
                    <div className="inspect-evaluate">
                      <TextField value={expression}
                        placeholder={tr('inspect.expression')}
                        aria-label={tr('inspect.evaluate')}
                        onChange={(e) => setExpression(e.target.value)}
                        onKeyDown={(e) => {
                          if (e.key === 'Enter') {
                            (e.currentTarget.nextElementSibling as
                              HTMLButtonElement | null)?.click();
                          }
                        }} />
                      <Btn variant="secondary" type="button"
                        disabled={!expression.trim()}
                        onClick={async () => {
                          try {
                            setEvalResult(await inspectApi.evaluate(
                              identity, detail.type, detail.id,
                              expression.trim()));
                            setError(null);
                          } catch {
                            setEvalResult(null);
                            setError(tr('inspect.evaluateError'));
                          }
                        }}>
                        <FunctionOutlined aria-hidden />{' '}
                        {tr('inspect.evaluate')}
                      </Btn>
                    </div>
                    </details>
                    )}
                    {evalResult && (
                      <p className="inspect-eval-result" role="status">
                        <code>{evalResult.expression}</code>
                        {' = '}
                        <strong>{formatValue(evalResult.value)}</strong>{' '}
                        <span className="inspect-chip">
                          {variableTypeLabel(evalResult.type)}
                        </span>
                        {evalResult.truncated && (
                          <span className="inspect-chip">
                            {tr('inspect.truncated', [
                              evalResult.originalLength ?? ''])}
                          </span>
                        )}
                      </p>
                    )}
                  </div>
                )}

                {contextTab === 'tree' && (
                  <div className="inspect-context-body">
                    <ul className="inspect-tree">
                      {(() => {
                        const nodes = detail.executionTree;
                        const byId = new Map(nodes.map(
                          (n) => [String(n.id), n]));
                        const depthOf = (
                          n: Record<string, unknown>): number => {
                          let depth = 0;
                          let cur = n;
                          const seen = new Set<string>();
                          while (cur.parentId
                            && byId.has(String(cur.parentId))
                            && !seen.has(String(cur.parentId))) {
                            seen.add(String(cur.parentId));
                            depth += 1;
                            cur = byId.get(String(cur.parentId))!;
                          }
                          return depth;
                        };
                        const children = new Map<string,
                          Record<string, unknown>[]>();
                        const roots: Record<string, unknown>[] = [];
                        nodes.forEach((n) => {
                          if (n.parentId
                            && byId.has(String(n.parentId))) {
                            const list = children.get(
                              String(n.parentId)) ?? [];
                            list.push(n);
                            children.set(String(n.parentId), list);
                          } else {
                            roots.push(n);
                          }
                        });
                        const ordered: Record<string, unknown>[] = [];
                        const visit = (n: Record<string, unknown>) => {
                          ordered.push(n);
                          (children.get(String(n.id)) ?? [])
                            .forEach(visit);
                        };
                        roots.forEach(visit);
                        return ordered.map((node) => ({
                          node, depth: depthOf(node),
                        }));
                      })().map(({ node, depth }, index) => {
                        const ids = (node.activityIds as string[] | undefined)
                          ?? [];
                        const name = typeof node.name === 'string'
                          && node.name !== ids[0]
                          ? node.name
                          : activityNames(ids, detail.diagram).join(', ');
                        const stateKey = PLAN_STATE_KEYS[
                          String(node.state ?? '').toLowerCase()];
                        return (
                          <li key={index}
                            style={{ paddingLeft: depth * 18 }}>
                            {depth > 0 && (
                              <CanonicalIcon action="chevronRight" context="navigation" />
                            )}
                            <strong>{name}</strong>
                            <span className="muted">
                              {stateKey ? tr(stateKey as never) : ''}
                              {node.assignee
                                ? ` · ${formatValue(node.assignee)}` : ''}
                            </span>
                          </li>
                        );
                      })}
                    </ul>
                  </div>
                )}

                {contextTab === 'waiting' && (
                  <div className="inspect-context-body">
                    {waiting.length === 0 && otherJobs.length === 0
                      && exceptions.length === 0 && (
                      <p className="muted">{tr('inspect.noWaiting')}</p>
                    )}
                    <ul className="inspect-waiting">
                      {waiting.map((event, index) => (
                        <li key={`${event.kind}-${index}`}>
                          <span className="inspect-chip">
                            {WAITING_KIND_KEYS[event.kind]
                              ? tr(WAITING_KIND_KEYS[event.kind] as never)
                              : event.kind}
                          </span>
                          {event.name ? (
                            <Btn variant="ghost" type="button"
                              className="inspect-link-btn"
                              title={tr('inspect.triggerName')}
                              onClick={() => setTriggerName(
                                event.name ?? '')}>
                              <strong>{event.name}</strong>
                            </Btn>
                          ) : (
                            <strong>
                              {event.elementId
                                ? activityNames([event.elementId],
                                  detail.diagram)[0]
                                : '—'}
                            </strong>
                          )}
                          {event.elementId && event.name
                            && activityNames([event.elementId],
                              detail.diagram)[0] !== event.name && (
                            <span className="muted">
                              {activityNames([event.elementId],
                                detail.diagram)[0]}
                            </span>
                          )}
                          {event.dueDate && (
                            <span className="muted">
                              {formatLocalTime(event.dueDate)}
                            </span>
                          )}
                          {canWrite && !finished && (
                          <Btn variant="primary" type="button"
                            aria-label={`${tr('inspect.trigger')} ${event.name ?? ''}`}
                            onClick={() => triggerWaiting(event)}>
                            <PlayCircleOutlined aria-hidden />{' '}
                            {tr('inspect.trigger')}
                          </Btn>
                          )}
                        </li>
                      ))}
                      {otherJobs.map((job, index) => (
                        <li key={`job-${index}`}>
                          <span className="inspect-chip">
                            {WAITING_KIND_KEYS[String(job.kind ?? '')]
                              ? tr(WAITING_KIND_KEYS[
                                String(job.kind)] as never)
                              : tr('inspect.jobs')}
                          </span>
                          <strong>
                            {formatValue(job.elementName
                              ?? activityNames(
                                [String(job.elementId ?? '')],
                                detail.diagram)[0])}
                          </strong>
                          {job.dueDate ? (
                            <span className="muted">
                              {formatLocalTime(String(job.dueDate))}
                            </span>
                          ) : null}
                        </li>
                      ))}
                    </ul>
                    {exceptions.length > 0 && (
                      <>
                        <h4>{tr('inspect.exceptions')}</h4>
                        {exceptions.map((row) => (
                          <div key={row.jobId}
                            className="inspect-exception">
                            <strong>
                              {row.elementName
                                ?? (row.elementId
                                  ? activityNames([row.elementId],
                                    detail.diagram)[0]
                                  : '—')}
                            </strong>
                            <span className="inspect-error-text">
                              {exceptionText(row.exception)}
                            </span>
                            {row.stacktrace && (
                              <details>
                                <summary>
                                  {tr('inspect.stacktrace')}
                                </summary>
                                <pre className="inspect-stacktrace">
                                  {row.stacktrace}
                                </pre>
                              </details>
                            )}
                            {canWrite && !finished && (
                              <Btn variant="primary" type="button"
                               
                                onClick={() => setConfirmAction({
                                  text: tr('inspect.confirmRetryJob', [
                                    row.elementName
                                    ?? (row.elementId
                                      ? activityNames([row.elementId],
                                        detail.diagram)[0]
                                      : tr('inspect.jobDeadletter'))]),
                                  run: () => void act(() => inspectApi
                                    .step(identity, detail.type,
                                      detail.id, 'retry-deadletter',
                                      row.jobId)),
                                })}>
                                <ReloadOutlined aria-hidden />{' '}
                                {tr('inspect.retryJob')}
                              </Btn>
                            )}
                          </div>
                        ))}
                      </>
                    )}
                    {canWrite && !finished && (
                    <div className="inspect-evaluate">
                      <TextField value={triggerName}
                        placeholder={tr('inspect.triggerName')}
                        aria-label={tr('inspect.triggerName')}
                        onChange={(e) => setTriggerName(e.target.value)} />
                      <Btn variant="primary" type="button"
                        disabled={!triggerName.trim()}
                        onClick={() => setConfirmAction({
                          text: tr('inspect.confirmTrigger',
                            [triggerName.trim()]),
                          run: () => void act(() => inspectApi.trigger(
                            identity, detail.type, detail.id, 'signal',
                            triggerName.trim())),
                        })}>
                        {tr('inspect.signal')}
                      </Btn>
                      {detail.type === 'process' && (
                      <Btn variant="primary" type="button"
                        disabled={!triggerName.trim()}
                        onClick={() => setConfirmAction({
                          text: tr('inspect.confirmTrigger',
                            [triggerName.trim()]),
                          run: () => void act(() => inspectApi.trigger(
                            identity, detail.type, detail.id, 'message',
                            triggerName.trim())),
                        })}>
                        {tr('inspect.message')}
                      </Btn>
                      )}
                    </div>
                    )}
                  </div>
                )}

                {contextTab === 'timeline' && (
                  <div className="inspect-context-body">
                    <ol className="inspect-timeline">
                      {detail.timeline.map((event, index) => {
                        const stateKey = PLAN_STATE_KEYS[
                          String(event.state ?? '').toLowerCase()];
                        const kindKey = TIMELINE_KIND_KEYS[
                          String(event.kind ?? '')];
                        const rawLabel = String(event.label ?? '');
                        const auditKey = AUDIT_LABEL_KEYS[rawLabel]
                          ?? (rawLabel.startsWith('trigger.')
                            ? 'inspect.auditTrigger'
                            : rawLabel.startsWith('step.')
                              ? 'inspect.auditStep' : undefined);
                        const label = auditKey
                          ? tr(auditKey as never)
                          : event.elementId
                            ? activityNames([String(event.elementId)],
                              detail.diagram)[0]
                            : rawLabel;
                        const outcome = String(
                          event.outcome ?? '').toUpperCase();
                        return (
                          <li key={index}>
                            <span className="muted">
                              {formatLocalTime(
                                String(event.time ?? ''))}
                            </span>
                            <strong>{label}</strong>
                            {(outcome === 'FAILURE'
                              || outcome === 'SUCCESS') && (
                              <span className={`inspect-chip ${
                                outcome === 'FAILURE'
                                  ? 'failed' : 'passed'}`}>
                                {tr(outcome === 'FAILURE'
                                  ? 'inspect.outcomeFailure'
                                  : 'inspect.outcomeSuccess')}
                              </span>
                            )}
                            <span className="muted">
                              {stateKey ? tr(stateKey as never)
                                : kindKey ? tr(kindKey as never) : ''}
                              {event.actor
                                ? ` · ${formatValue(event.actor)}` : ''}
                            </span>
                          </li>
                        );
                      })}
                    </ol>
                  </div>
                )}

                {contextTab === 'details' && detail.details && (
                  <div className="inspect-context-body">
                    <dl className="inspect-details">
                      <div>
                        <dt>{tr('inspect.definition')}</dt>
                        <dd>
                          {detail.details.definitionName ?? '—'}
                          {detail.details.definitionVersion != null
                            ? ` · ${tr('inspect.version')} ${detail.details.definitionVersion}`
                            : ''}
                        </dd>
                      </div>
                      <div>
                        <dt>{tr('inspect.status')}</dt>
                        <dd>{statusLabel(detail.details.status)}</dd>
                      </div>
                      <div>
                        <dt>{tr('inspect.startUser')}</dt>
                        <dd>{detail.details.startUserId ?? '—'}</dd>
                      </div>
                      {detail.details.businessKey && (
                        <div>
                          <dt>{tr('inspect.businessKey')}</dt>
                          <dd>{detail.details.businessKey}</dd>
                        </div>
                      )}
                      <div>
                        <dt>{tr('inspect.startTime')}</dt>
                        <dd>{formatLocalTime(
                          detail.details.startTime)}</dd>
                      </div>
                      {detail.details.endTime && (
                        <div>
                          <dt>{tr('inspect.endTime')}</dt>
                          <dd>{formatLocalTime(
                            detail.details.endTime)}</dd>
                        </div>
                      )}
                      <div>
                        <dt>{tr('inspect.identityLinks')}</dt>
                        <dd>
                          {detail.details.identityLinks.length === 0
                            ? '—'
                            : detail.details.identityLinks.map(
                              (link, index) => (
                                <span key={index}
                                  className="inspect-chip">
                                  {identityLinkLabel(link.type)
                                    ? `${identityLinkLabel(link.type)}: `
                                    : ''}
                                  {link.userId ?? link.groupId ?? ''}
                                </span>
                              ))}
                        </dd>
                      </div>
                    </dl>
                    <details className="inspect-technical">
                      <summary>{tr('inspect.technicalId')}</summary>
                      <code>{detail.details.instanceId}</code>
                    </details>
                  </div>
                )}
              </section>
            </div>
            {canWrite && (
              <InstanceToolsPanel identity={identity} detail={detail}
                onRefresh={() => void openDetail(
                  { type: detail.type, id: detail.id }, 'none')} />)}
          </>
        )}
      </main>
      {confirmAction && (
        <div className="inspect-confirm-backdrop">
          <div className="inspect-confirm" role="alertdialog"
            aria-modal="true" aria-label={confirmAction.text}>
            <p>{confirmAction.text}</p>
            <div className="inspect-confirm-actions">
              <Btn variant="secondary" type="button" autoFocus
                onClick={() => setConfirmAction(null)}>
                {tr('common.cancel')}
              </Btn>
              <Btn variant="ghost" type="button"
                className={confirmAction.danger
                  ? 'ui-btn danger inspect-confirm-danger'
                  : 'ui-btn primary inspect-confirm-primary'}
                onClick={() => {
                  const { run } = confirmAction;
                  setConfirmAction(null);
                  run();
                }}>
                {tr('common.confirm')}
              </Btn>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
