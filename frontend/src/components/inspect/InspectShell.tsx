import { t as tr } from '../../i18n';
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
  activityNames, canAccessInspect, clampZoom, diagramViewBox,
  DiagramView, FIT_VIEW, formatValue, kindOf, layoutDiagram,
  parseVariableValue, PlacedElement, visibleVariables,
} from './logic';
import { friendlyError } from '../errorText';

// Inspect: list + chạy thử/bộ kiểm thử bên trái; chi tiết phiên là
// lưới diagram (căn giữa, fit-to-view, zoom/pan/fullscreen/minimap)
// + panel ngữ cảnh phải dùng hết không gian (tab Biến / Cây thực
// thi / Việc & sự kiện / Dòng thời gian / Chi tiết) — sửa nhận xét
// diagram lệch trái, phải trống. Mobile xếp dọc. Ít chữ, nhãn qua
// i18n, không raw id/UUID/biến hệ thống ở bề mặt chính.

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
  const allowed = canAccessInspect(identity.groups);
  const [instances, setInstances] = useState<InspectInstance[]>([]);
  const [definitions, setDefinitions] = useState<InspectDefinition[]>([]);
  const [testModels, setTestModels] = useState<InspectTestModel[]>([]);
  const [detail, setDetail] = useState<InspectDetail | null>(null);
  const [result, setResult] = useState<InspectTestResult | null>(null);
  const [view, setView] = useState<MainView>('detail');
  const [contextTab, setContextTab] = useState<ContextTab>('variables');
  const [query, setQuery] = useState('');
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
  const detailRef = useRef<InspectDetail | null>(null);
  detailRef.current = detail;
  const diagramCardRef = useRef<HTMLElement | null>(null);
  const panRef = useRef<{ x: number; y: number; view: DiagramView;
    moved: boolean } | null>(null);

  const openDetail = useCallback(async (instance: InspectInstance) => {
    const loaded = await inspectApi.detail(
      identity, instance.type, instance.id);
    setDetail(loaded);
    setView('detail');
    return loaded;
  }, [identity]);

  const reload = useCallback(async () => {
    if (!allowed) return;
    try {
      const [list, defs, models] = await Promise.all([
        inspectApi.instances(identity, '', query),
        inspectApi.definitions(identity),
        inspectApi.testModels(identity),
      ]);
      setInstances(list.items);
      setDefinitions(defs.items);
      setTestModels(models.items);
      setError(null);
      // Auto-select mục đầu khi vào / sau khi xoá phiên đang xem.
      if (!detailRef.current && list.items[0]) {
        await openDetail(list.items[0]);
      }
    } catch (e) {
      setError(friendlyError(e));
    }
  }, [identity, allowed, query, openDetail]);

  useEffect(() => { void reload(); }, [reload]);

  // Phiên mới: diagram về fit căn giữa, đóng menu/evaluate cũ.
  const detailId = detail?.id;
  useEffect(() => {
    setDiagramView(FIT_VIEW);
    setNodeMenu(null);
    setEvalResult(null);
  }, [detailId]);

  useEffect(() => {
    const onChange = () => setFullscreen(Boolean(
      document.fullscreenElement));
    document.addEventListener('fullscreenchange', onChange);
    return () => document.removeEventListener(
      'fullscreenchange', onChange);
  }, []);

  const act = async (work: () => Promise<InspectDetail>) => {
    try {
      setDetail(await work());
      setView('detail');
      setNodeMenu(null);
      setError(null);
      void reload();
    } catch (e) {
      setError(friendlyError(e));
    }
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
  const variables = detail ? visibleVariables(detail.variables) : [];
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

  const triggerWaiting = (event: InspectWaitingEvent) => {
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

  const renderNode = (element: PlacedElement) => {
    const kind = kindOf(element);
    const label = kind === 'sentry'
      ? tr('inspect.sentry') : element.name;
    return (
      <g key={element.id}
        className={`inspect-node kind-${kind} ${element.state}`
          + (nodeMenu?.element.id === element.id ? ' selected' : '')}
        onClick={kind === 'sentry' ? undefined : (event) => {
          event.stopPropagation();
          const wrap = (event.currentTarget as SVGGElement)
            .closest('.inspect-diagram-viewport')
            ?.getBoundingClientRect();
          setNodeMenu({
            element,
            x: wrap ? Math.max(4, Math.min(event.clientX - wrap.left,
              wrap.width - 190)) : 8,
            y: wrap ? Math.max(4, Math.min(event.clientY - wrap.top,
              wrap.height - 120)) : 8,
          });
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
        {kind !== 'sentry' && (
          <text
            x={kind === 'stage'
              ? element.px + 12
              : element.px + element.pw / 2}
            y={kind === 'stage'
              ? element.py + 20
              : element.py + element.ph / 2}
            textAnchor={kind === 'stage' ? 'start' : 'middle'}
            dominantBaseline="middle">
            {element.name.length > 26
              ? `${element.name.slice(0, 25)}…`
              : element.name}
          </text>
        )}
      </g>
    );
  };

  return (
    <div className="inspect-shell">
      <aside className="inspect-side">
        <div className="inspect-side-head">
          <strong>{tr('inspect.instances')}</strong>
          <button type="button" className="icon-btn" title={tr('common.retry')}
            aria-label={tr('common.retry')}
            onClick={() => void reload()}>
            <ReloadOutlined aria-hidden />
          </button>
        </div>
        <input className="inspect-search" value={query}
          placeholder={tr('inspect.search')} aria-label={tr('inspect.search')}
          onChange={(e) => setQuery(e.target.value)} />
        <div className="inspect-list">
          {instances.map((instance) => (
            <button key={`${instance.type}-${instance.id}`} type="button"
              className={`inspect-row${detail?.id === instance.id ? ' active' : ''}`}
              onClick={() => void act(() => openDetail(instance))}>
              <span className="inspect-row-name">
                {instance.name ?? instance.definitionKey}
              </span>
              <span className={`inspect-chip ${instance.status ?? ''}`}>
                {statusLabel(instance.status)}
              </span>
              <span className="muted inspect-row-sub">
                {typeLabel(instance.type)}
                {instance.businessKey ? ` · ${instance.businessKey}` : ''}
              </span>
            </button>
          ))}
        </div>

        <div className="inspect-side-head">
          <strong>{tr('inspect.testRun')}</strong>
        </div>
        <div className="inspect-list">
          {definitions.map((definition) => (
            <div key={`${definition.type}-${definition.key}`}
              className="inspect-row static">
              <span className="inspect-row-name">{definition.name}</span>
              <button type="button" className="icon-btn"
                title={tr('inspect.run')} aria-label={tr('inspect.run')}
                onClick={() => void act(() => inspectApi.startTestRun(
                  identity, definition.type, definition.key))}>
                <PlayCircleOutlined aria-hidden />
              </button>
              <span className="muted inspect-row-sub">
                {typeLabel(definition.type)} · v{definition.version}
              </span>
            </div>
          ))}
        </div>

        <div className="inspect-side-head">
          <strong>{tr('inspect.testSets')}</strong>
        </div>
        <div className="inspect-list">
          {testModels.map((model) => (
            <div key={model.key} className="inspect-row static">
              <span className="inspect-row-name">{model.name}</span>
              <button type="button" className="icon-btn"
                title={tr('inspect.runTest')}
                aria-label={tr('inspect.runTest')}
                onClick={async () => {
                  try {
                    setResult(await inspectApi.runTestModel(
                      identity, model.key));
                    setView('result');
                    setError(null);
                  } catch (e) {
                    setError(friendlyError(e));
                  }
                }}>
                <PlayCircleOutlined aria-hidden />
              </button>
              <span className="muted inspect-row-sub">
                {tr('inspect.testsCount', [model.tests])}
              </span>
            </div>
          ))}
        </div>
      </aside>

      <main className="inspect-main">
        {error && <div className="inspect-error" role="alert">{error}</div>}

        {(detail || result) && (
          <div className="inspect-view-tabs" role="tablist"
            aria-label={tr('inspect.detailTab')}>
            <button type="button" role="tab"
              aria-selected={view === 'detail'} disabled={!detail}
              className={view === 'detail' ? 'active' : ''}
              onClick={() => setView('detail')}>
              {tr('inspect.detailTab')}
            </button>
            <button type="button" role="tab"
              aria-selected={view === 'result'} disabled={!result}
              className={view === 'result' ? 'active' : ''}
              onClick={() => setView('result')}>
              {tr('inspect.resultTab')}
            </button>
          </div>
        )}

        {view === 'result' && result && (
          <section className="inspect-card" aria-label={tr('inspect.resultTab')}>
            <h3>
              <BugOutlined aria-hidden /> {result.name}
              <span className={`inspect-chip ${result.status}`}>
                {statusLabel(result.status)} · {result.passed}✓ {result.failed}✗
                {result.skipped ? ` ${result.skipped}–` : ''}
              </span>
              <button type="button" className="icon-btn inspect-close"
                title={tr('inspect.closeResult')}
                aria-label={tr('inspect.closeResult')}
                onClick={() => { setResult(null); setView('detail'); }}>
                <CloseOutlined aria-hidden />
              </button>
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
                        <td>{assertion.passed ? '✓' : '✗'}</td>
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
            <section className="inspect-card">
              <h3>
                {detail.name ?? detail.definitionKey}
                <span className={`inspect-chip ${detail.status ?? ''}`}>
                  {statusLabel(detail.status)}
                </span>
                {currentNames.length > 0 && (
                  <span className="muted">
                    {tr('inspect.current')}: {currentNames.join(', ')}
                  </span>
                )}
              </h3>
              <div className="inspect-actions">
                <button type="button" disabled={!detail.canPause}
                  onClick={() => void act(() => inspectApi.step(
                    identity, detail.type, detail.id, 'pause'))}>
                  <PauseCircleOutlined aria-hidden /> {tr('inspect.pause')}
                </button>
                <button type="button" disabled={!detail.canResume}
                  onClick={() => void act(() => inspectApi.step(
                    identity, detail.type, detail.id, 'resume'))}>
                  <PlayCircleOutlined aria-hidden /> {tr('inspect.resume')}
                </button>
                <button type="button"
                  onClick={() => void act(() => inspectApi.step(
                    identity, detail.type, detail.id, 'step-job'))}>
                  <StepForwardOutlined aria-hidden /> {tr('inspect.stepJob')}
                </button>
                <button type="button" title={tr('inspect.deleteTest')}
                  onClick={async () => {
                    try {
                      await inspectApi.deleteTestInstance(
                        identity, detail.type, detail.id);
                      setDetail(null);
                      detailRef.current = null;
                      void reload();
                    } catch (e) {
                      setError(friendlyError(e));
                    }
                  }}>
                  <DeleteOutlined aria-hidden /> {tr('inspect.deleteTest')}
                </button>
              </div>
            </section>

            <div className="inspect-detail-grid">
              <section className="inspect-card inspect-diagram-card"
                ref={diagramCardRef}
                aria-label={tr('inspect.diagram')}>
                <h3>{tr('inspect.diagram')}
                  <span className="inspect-legend">
                    <span className="inspect-legend-stage" />
                    {tr('inspect.stage')}
                    <span className="inspect-legend-step" />
                    {tr('inspect.step')}
                    <span className="inspect-legend-sentry" />
                    {tr('inspect.sentry')}
                    <span className="inspect-legend-current" />
                    {tr('inspect.stateCurrent')}
                  </span>
                  <span className="inspect-diagram-tools">
                    <button type="button" className="icon-btn"
                      title={tr('inspect.zoomOut')}
                      aria-label={tr('inspect.zoomOut')}
                      onClick={() => zoomBy(1 / 1.3)}>
                      <ZoomOutOutlined aria-hidden />
                    </button>
                    <span className="muted inspect-zoom-level">
                      {Math.round(diagramView.scale * 100)}%
                    </span>
                    <button type="button" className="icon-btn"
                      title={tr('inspect.zoomIn')}
                      aria-label={tr('inspect.zoomIn')}
                      onClick={() => zoomBy(1.3)}>
                      <ZoomInOutlined aria-hidden />
                    </button>
                    <button type="button"
                      title={tr('inspect.zoomFit')}
                      aria-label={tr('inspect.zoomFit')}
                      onClick={() => setDiagramView(FIT_VIEW)}>
                      {tr('inspect.zoomFit')}
                    </button>
                    <button type="button" className="icon-btn"
                      title={fullscreen
                        ? tr('inspect.exitFullscreen')
                        : tr('inspect.fullscreen')}
                      aria-label={fullscreen
                        ? tr('inspect.exitFullscreen')
                        : tr('inspect.fullscreen')}
                      onClick={() => void toggleFullscreen()}>
                      {fullscreen
                        ? <CompressOutlined aria-hidden />
                        : <ExpandOutlined aria-hidden />}
                    </button>
                  </span>
                </h3>
                <div className="inspect-diagram-viewport">
                  <svg className="inspect-diagram"
                    viewBox={viewBox.text}
                    preserveAspectRatio="xMidYMid meet"
                    role="img" aria-label={tr('inspect.diagram')}
                    onPointerDown={(event) => {
                      panRef.current = { x: event.clientX,
                        y: event.clientY, view: diagramView,
                        moved: false };
                      (event.currentTarget as SVGSVGElement)
                        .setPointerCapture(event.pointerId);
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
                    onPointerUp={() => {
                      if (!panRef.current?.moved) setNodeMenu(null);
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
                          : nodeMenu.element.state === 'completed'
                            ? tr('inspect.stateCompleted')
                            : tr('inspect.statePending')}
                      </span>
                      <button type="button" role="menuitem"
                        onClick={() => void act(() => (
                          breakpointIds.has(nodeMenu.element.id)
                            ? inspectApi.removeBreakpoint(identity,
                              detail.type, detail.id,
                              nodeMenu.element.id)
                            : inspectApi.addBreakpoint(identity,
                              detail.type, detail.id,
                              nodeMenu.element.id)))}>
                        {breakpointIds.has(nodeMenu.element.id)
                          ? tr('inspect.removeBreakpoint')
                          : tr('inspect.addBreakpoint')}
                      </button>
                      {nodeMenu.element.state === 'current' && (
                        <button type="button" role="menuitem"
                          onClick={() => void act(() => inspectApi
                            .trigger(identity, detail.type, detail.id,
                              'trigger', undefined, {
                                executionId: detail.type === 'case'
                                  ? nodeMenu.element.id : undefined,
                              }))}>
                          <PlayCircleOutlined aria-hidden />{' '}
                          {tr('inspect.trigger')}
                        </button>
                      )}
                      <button type="button" className="icon-btn"
                        title={tr('inspect.closeResult')}
                        aria-label={tr('inspect.closeResult')}
                        onClick={() => setNodeMenu(null)}>
                        <CloseOutlined aria-hidden />
                      </button>
                    </div>
                  )}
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
                </div>
              </section>

              <section className="inspect-card inspect-context"
                aria-label={tr('inspect.context')}>
                <div className="inspect-view-tabs" role="tablist"
                  aria-label={tr('inspect.context')}>
                  {([
                    ['variables', tr('inspect.variables')],
                    ['tree', tr('inspect.tree')],
                    ['waiting', tr('inspect.waiting')],
                    ['timeline', tr('inspect.timeline')],
                    ['details', tr('inspect.details')],
                  ] as [ContextTab, string][]).map(([key, label]) => (
                    <button key={key} type="button" role="tab"
                      aria-selected={contextTab === key}
                      className={contextTab === key ? 'active' : ''}
                      onClick={() => setContextTab(key)}>
                      {label}
                      {key === 'waiting' && waiting.length > 0
                        ? ` (${waiting.length})` : ''}
                    </button>
                  ))}
                </div>

                {contextTab === 'variables' && (
                  <div className="inspect-context-body">
                    {variables.length === 0
                      ? <p className="muted">{tr('inspect.noVariables')}</p>
                      : (
                        <table className="inspect-table">
                          <tbody>
                            {variables.map((variable) => (
                              <tr key={variable.name}>
                                <td>
                                  <code>{variable.name}</code>{' '}
                                  <span className="inspect-chip">
                                    {variable.type}
                                  </span>{' '}
                                  <span className="muted">
                                    {tr('inspect.scopeInstance')}
                                  </span>
                                </td>
                                <td>
                                  {editing === variable.name ? (
                                    <input autoFocus value={editText}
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
                                  ) : formatValue(variable.value)}
                                </td>
                                <td className="inspect-var-actions">
                                  <button type="button" className="icon-btn"
                                    title={tr('inspect.editVariable')}
                                    aria-label={tr('inspect.editVariable')}
                                    onClick={() => {
                                      setEditing(variable.name);
                                      setEditText(
                                        typeof variable.value === 'string'
                                          ? variable.value
                                          : JSON.stringify(variable.value));
                                    }}>
                                    <EditOutlined aria-hidden />
                                  </button>
                                  <button type="button" className="icon-btn"
                                    title={tr('inspect.deleteVariable')}
                                    aria-label={tr('inspect.deleteVariable')}
                                    onClick={() => void act(() => inspectApi
                                      .deleteVariable(identity, detail.type,
                                        detail.id, variable.name))}>
                                    <DeleteOutlined aria-hidden />
                                  </button>
                                </td>
                              </tr>
                            ))}
                          </tbody>
                        </table>
                      )}
                    <div className="inspect-evaluate">
                      <input value={expression}
                        placeholder={tr('inspect.expression')}
                        aria-label={tr('inspect.evaluate')}
                        onChange={(e) => setExpression(e.target.value)}
                        onKeyDown={(e) => {
                          if (e.key === 'Enter') {
                            (e.currentTarget.nextElementSibling as
                              HTMLButtonElement | null)?.click();
                          }
                        }} />
                      <button type="button" disabled={!expression.trim()}
                        onClick={async () => {
                          try {
                            setEvalResult(await inspectApi.evaluate(
                              identity, detail.type, detail.id,
                              expression.trim()));
                            setError(null);
                          } catch (e) {
                            setEvalResult(null);
                            setError(friendlyError(e));
                          }
                        }}>
                        <FunctionOutlined aria-hidden />{' '}
                        {tr('inspect.evaluate')}
                      </button>
                    </div>
                    {evalResult && (
                      <p className="inspect-eval-result" role="status">
                        <code>{evalResult.expression}</code>
                        {' = '}
                        <strong>{formatValue(evalResult.value)}</strong>{' '}
                        <span className="inspect-chip">
                          {evalResult.type}
                        </span>
                      </p>
                    )}
                  </div>
                )}

                {contextTab === 'tree' && (
                  <div className="inspect-context-body">
                    <ul className="inspect-tree">
                      {detail.executionTree.map((node, index) => {
                        const ids = (node.activityIds as string[] | undefined)
                          ?? [];
                        const name = typeof node.name === 'string'
                          && node.name !== ids[0]
                          ? node.name
                          : activityNames(ids, detail.diagram).join(', ');
                        const stateKey = PLAN_STATE_KEYS[
                          String(node.state ?? '').toLowerCase()];
                        return (
                          <li key={index}>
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
                          <strong>
                            {event.name
                              ?? (event.elementId
                                ? activityNames([event.elementId],
                                  detail.diagram)[0]
                                : '—')}
                          </strong>
                          {event.elementId && event.name && (
                            <span className="muted">
                              {activityNames([event.elementId],
                                detail.diagram)[0]}
                            </span>
                          )}
                          {event.dueDate && (
                            <span className="muted">{event.dueDate}</span>
                          )}
                          <button type="button"
                            aria-label={`${tr('inspect.trigger')} ${event.name ?? ''}`}
                            onClick={() => triggerWaiting(event)}>
                            <PlayCircleOutlined aria-hidden />{' '}
                            {tr('inspect.trigger')}
                          </button>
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
                              {formatValue(job.dueDate)}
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
                              {row.exception}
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
                          </div>
                        ))}
                      </>
                    )}
                    <div className="inspect-evaluate">
                      <input value={triggerName}
                        placeholder={tr('inspect.name')}
                        aria-label={tr('inspect.name')}
                        onChange={(e) => setTriggerName(e.target.value)} />
                      <button type="button"
                        disabled={!triggerName.trim()}
                        onClick={() => void act(() => inspectApi.trigger(
                          identity, detail.type, detail.id, 'signal',
                          triggerName.trim()))}>
                        {tr('inspect.signal')}
                      </button>
                      <button type="button"
                        disabled={!triggerName.trim()}
                        onClick={() => void act(() => inspectApi.trigger(
                          identity, detail.type, detail.id, 'message',
                          triggerName.trim()))}>
                        {tr('inspect.message')}
                      </button>
                    </div>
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
                        return (
                          <li key={index}>
                            <span className="muted">
                              {formatValue(event.time ?? '')}
                            </span>
                            <strong>{label}</strong>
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
                        <dd>{detail.details.startTime ?? '—'}</dd>
                      </div>
                      {detail.details.endTime && (
                        <div>
                          <dt>{tr('inspect.endTime')}</dt>
                          <dd>{detail.details.endTime}</dd>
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
                                  {link.type}:{' '}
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
          </>
        )}
      </main>
    </div>
  );
}
