import { formatDateTime, t as tr } from '../i18n';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  ApartmentOutlined, AppstoreOutlined, BarChartOutlined,
  CalendarOutlined, CheckSquareOutlined, CloseOutlined,
  DashboardOutlined, DownOutlined, FolderOutlined, HomeOutlined,
  InboxOutlined, PlusOutlined, ReloadOutlined, RocketOutlined,
  SearchOutlined, UserOutlined,
} from '@ant-design/icons';
import { Dropdown, Input, Tabs } from 'antd';
import { Identity } from '../api/types';
import {
  readLatestStartedCase, rememberLatestStartedCase,
  type LatestStartedCase,
} from '../api/modeling';
import { describeError, workApi } from '../formspike/api';
import type { DocumentItem } from '../formspike/api';
import { FormHandlers, SubmitResult } from '../formspike/env';
import {
  FileRef, isRecord, normalizeWorkSla, WorkInstance, WorkTask,
} from '../formspike/normalize';
import { Locale } from '../formspike/schema';
import { CaseViewPanel } from './CaseViewPanel';
import { CreateNewModal } from './CreateNewModal';
import { DashboardsPanel } from './DashboardsPanel';
import { DocumentsPanel } from './documents/DocumentsPanel';
import { FileDownloadLinks } from './FileDownloadLinks';
import { WorkActions } from './modeltypes/WorkActions';
import { GlobalSearch } from './reports/GlobalSearch';
import { ReportsPanel } from './reports/ReportsPanel';
import type { SearchItem } from './reports/api';
import { SlaChip, SlaDetail } from './sla/SlaIndicator';
import {
  SLA_FILTER_OPTIONS, SlaStatusFilter, compareSlaDue, matchesSlaFilter,
} from './sla/slaIndicator';
import { TaskDetailPanel } from './TaskDetailPanel';
import { EditorLoading, IconBtn, InlineError, Pager, ScrollCue, toastError, toastSuccess } from './ui';
import { AuditTrailPanel } from './audittrail/AuditTrailPanel';
import { HistoryPanel } from './audittrail/HistoryPanel';
import type { AuditTarget } from './audittrail/logic';
import { clampPage, pageSlice } from './pagination';
import { WorkFormPane } from './WorkFormPane';
import { WorkspaceAppWork } from './workspaceapp/WorkspaceAppWork';
import {
  WorkspaceAppRef, WorkspaceAppSummary, workspaceAppApi,
} from './workspaceapp/api';
import { pageHash, parsePageHash } from './workspaceapp/logic';
import { mergeLatestCase } from './caseViewLogic';
import { nextAutoSelection } from './workSelectionLogic';
import {
  TASK_FILTER_CHIPS, TASK_FILTER_MORE, TaskFilter, isCompletedTask,
  isUnassignedTask, nextInvolvedTask, parseTaskHash, taskBadge, taskHash,
} from './taskLogic';

// Work shell: sidebar (Create New theo definition thật + app + section),
// list case/process/task với filter/search/sort/SLA + auto-select mục
// đầu (đóng detail thì không tự mở lại), detail chứa form thật trong
// tab Form (task/case) hoặc ngay trong card (process). Lỗi tải list là
// InlineError + retry, kết quả thao tác là toast — không banner/alert.

type Section = 'home' | 'work' | 'tasks' | 'reports' | 'dashboards' | 'documents';
type WorkItem = WorkInstance & { kind: 'Case' | 'Process' };

function formatDate(value?: string | null): string {
  if (!value) return '—';
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value : formatDateTime(date);
}

export function WorkPanel({ identity, locale, pendingDocument = null,
  onPendingDocumentConsumed }: {
  identity: Identity; locale: Locale;
  /** Ctrl+K document hit from Design: jump to Documents + drawer. */
  pendingDocument?: DocumentItem | null;
  onPendingDocumentConsumed?: () => void;
}) {
  // Workspace App hash route #/<appUrl>/<pageUrl>; null = inbox.
  const [pageRoute, setPageRoute] = useState<WorkspaceAppRef | null>(
    () => parsePageHash(window.location.hash));
  useEffect(() => {
    const onHashChange = () => setPageRoute(parsePageHash(window.location.hash));
    window.addEventListener('hashchange', onHashChange);
    return () => window.removeEventListener('hashchange', onHashChange);
  }, []);
  const navigateHash = useCallback((hash: string) => {
    if (window.location.hash === hash) {
      setPageRoute(parsePageHash(hash));
    } else {
      window.location.hash = hash;
    }
  }, []);

  const [initialTaskLink] = useState(() => parseTaskHash(window.location.hash));
  const [section, setSection] = useState<Section>(
    initialTaskLink ? 'tasks' : 'work');
  useEffect(() => {
    if (pendingDocument) setSection('documents');
  }, [pendingDocument]);
  const [createOpen, setCreateOpen] = useState(false);
  const [searchOpen, setSearchOpen] = useState(false);
  const [apps, setApps] = useState<WorkspaceAppSummary[]>([]);
  const [appSearch, setAppSearch] = useState('');
  const [processAuditForbidden, setProcessAuditForbidden] = useState(false);
  const [pendingAuditDocument, setPendingAuditDocument] =
    useState<DocumentItem | null>(null);
  useEffect(() => {
    workspaceAppApi.list(identity)
      .then((l) => setApps(l.apps))
      .catch(() => setApps([]));
  }, [identity]);

  const [tasks, setTasks] = useState<WorkTask[]>([]);
  const [loadingTasks, setLoadingTasks] = useState(false);
  const [taskError, setTaskError] = useState<string | null>(null);
  const [taskFilter, setTaskFilter] = useState<TaskFilter>(
    initialTaskLink?.filter ?? 'open');
  const [taskCounts, setTaskCounts] = useState<Record<string, number>>({});
  const [taskTotal, setTaskTotal] = useState(0);
  const formValuesRef = useRef<Record<string, unknown>>({});
  const [detailTask, setDetailTask] = useState<WorkTask | null>(null);
  const [extraTask, setExtraTask] = useState<WorkTask | null>(null);

  const [processInstances, setProcessInstances] = useState<WorkInstance[]>([]);
  const [caseInstances, setCaseInstances] = useState<WorkInstance[]>([]);
  const [loadingInstances, setLoadingInstances] = useState(false);
  const [instanceError, setInstanceError] = useState<string | null>(null);
  const [latestCase, setLatestCase] = useState<LatestStartedCase | null>(null);
  const [selectedCaseView, setSelectedCaseView] = useState<WorkInstance | null>(null);
  const [selectedProcess, setSelectedProcess] = useState<WorkInstance | null>(null);
  const [extraWorkItem, setExtraWorkItem] = useState<WorkItem | null>(null);
  useEffect(() => { setProcessAuditForbidden(false); },
    [selectedProcess?.id]);

  useEffect(() => {
    setLatestCase(readLatestStartedCase(identity));
  }, [identity]);
  const displayedCaseInstances = mergeLatestCase(caseInstances, latestCase);

  const [uploadedFiles, setUploadedFiles] = useState<FileRef[]>([]);
  const [filesNonce, setFilesNonce] = useState(0);
  const [listSearch, setListSearch] = useState('');
  const [workPage, setWorkPage] = useState(0);
  const [listSort, setListSort] = useState('default');
  const [slaFilter, setSlaFilter] = useState<SlaStatusFilter>('all');

  // Tự chọn mục đầu tiên để cột phải không trống khi vào Work/Tasks.
  // User chủ động đóng detail thì suppressed cho tới khi đổi
  // filter/search/sort hoặc vào lại section.
  const [selectedWorkKey, setSelectedWorkKey] = useState<string | null>(null);
  const [workAutoSuppressed, setWorkAutoSuppressed] = useState(false);
  const [taskAutoSuppressed, setTaskAutoSuppressed] = useState(false);
  const [forceWorkSelection, setForceWorkSelection] = useState(true);
  const [forceTaskSelection, setForceTaskSelection] = useState(false);
  // Mở detail từ global search / reports / Create New: ghim lựa chọn
  // (kể cả item ngoài danh sách hiện tại) để auto-select không nhảy.
  const [pinnedKey, setPinnedKey] = useState<string | null>(null);

  // Ctrl+K trong Work: global search (Design giữ Ctrl+K riêng của nó).
  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
        event.preventDefault();
        setSearchOpen(true);
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, []);

  const visibleTasks = useMemo(() => (extraTask
      && !tasks.some((t) => t.taskId === extraTask.taskId)
      ? [extraTask, ...tasks] : tasks)
    .filter((t) => t.name.toLowerCase().includes(listSearch.toLowerCase()))
    .filter((t) => matchesSlaFilter(t.sla, slaFilter))
    .sort((a, b) => listSort === 'name' ? a.name.localeCompare(b.name)
      : listSort === 'slaDue' ? compareSlaDue(a.sla, b.sla)
        || String(b.createTime).localeCompare(String(a.createTime))
      : listSort === 'oldest' ? String(a.createTime).localeCompare(String(b.createTime))
      : listSort === 'newest'
        ? String(b.createTime).localeCompare(String(a.createTime))
        : 0),
  [tasks, extraTask, listSearch, listSort, slaFilter]);

  const visibleWorkItems = useMemo(() => [
    ...(extraWorkItem ? [extraWorkItem] : []),
    ...displayedCaseInstances.map((i) => ({ ...i, kind: 'Case' as const })),
    ...processInstances.map((i) => ({ ...i, kind: 'Process' as const })),
  ].filter((item, index, all) =>
      all.findIndex((o) => `${o.kind}-${o.id}` === `${item.kind}-${item.id}`) === index)
    .filter((i) => `${i.name} ${i.definitionKey}`.toLowerCase()
      .includes(listSearch.toLowerCase()))
    .filter((i) => matchesSlaFilter(i.sla, slaFilter))
    .sort((a, b) => listSort === 'name' ? a.name.localeCompare(b.name)
      : listSort === 'slaDue' ? compareSlaDue(a.sla, b.sla)
        || String(b.startTime).localeCompare(String(a.startTime))
      : listSort === 'oldest' ? String(a.startTime).localeCompare(String(b.startTime))
      : String(b.startTime).localeCompare(String(a.startTime))),
  [displayedCaseInstances, processInstances, extraWorkItem,
    listSearch, listSort, slaFilter]);

  const WORK_PAGE_SIZE = 20;
  const safeWorkPage = clampPage(workPage, visibleWorkItems.length, WORK_PAGE_SIZE);
  const pagedWorkItems = pageSlice(visibleWorkItems, safeWorkPage, WORK_PAGE_SIZE);

  // Vào lại Work/Tasks: chọn ngay mục đầu tiên.
  useEffect(() => {
    if (pinnedKey) return;
    if (section === 'work') { setForceWorkSelection(true); setWorkAutoSuppressed(false); }
    if (section === 'tasks') { setForceTaskSelection(true); setTaskAutoSuppressed(false); }
  }, [section, pinnedKey]);
  // Đổi filter/search/sort là ngữ cảnh danh sách mới: hết suppressed,
  // nhưng giữ lựa chọn nếu vẫn còn trong danh sách.
  const listContextRef = useRef(`${taskFilter}|${listSearch}|${listSort}|${slaFilter}`);
  useEffect(() => {
    const context = `${taskFilter}|${listSearch}|${listSort}|${slaFilter}`;
    if (listContextRef.current !== context) {
      listContextRef.current = context;
      setWorkAutoSuppressed(false);
      setTaskAutoSuppressed(false);
    }
  }, [taskFilter, listSearch, listSort, slaFilter]);

  const refreshTasks = useCallback(async (
    start = 0, append = false,
  ): Promise<WorkTask[]> => {
    setLoadingTasks(true);
    try {
      const body = await workApi.listTasksFiltered(
        identity, taskFilter, start, 20);
      const items = Array.isArray(body.items)
        ? (body.items as WorkTask[]).map((t) => ({
          ...t, sla: normalizeWorkSla(t.sla),
        })) : [];
      setTasks((current) => append
        ? [...current, ...items.filter(
            (item) => !current.some((t) => t.taskId === item.taskId))]
        : items);
      setTaskTotal(typeof body.total === 'number' ? body.total : items.length);
      setTaskCounts(isRecord(body.counts)
        ? body.counts as Record<string, number> : {});
      setTaskError(null);
      return items;
    } catch (loadError) {
      setTaskError(describeError(loadError));
      return [];
    } finally {
      setLoadingTasks(false);
    }
  }, [identity, taskFilter]);

  useEffect(() => {
    void refreshTasks();
  }, [refreshTasks]);

  const refreshInstances = useCallback(async () => {
    setLoadingInstances(true);
    const errors: string[] = [];
    try {
      setProcessInstances(await workApi.listProcessInstances(identity));
    } catch (loadError) {
      errors.push(describeError(loadError));
    }
    try {
      setCaseInstances(await workApi.listCaseInstances(identity));
    } catch (loadError) {
      errors.push(describeError(loadError));
    }
    setInstanceError(errors.length > 0 ? errors.join('; ') : null);
    setLoadingInstances(false);
  }, [identity]);

  useEffect(() => {
    void refreshInstances();
  }, [refreshInstances]);

  const selectWorkItem = useCallback((item: WorkItem) => {
    setPinnedKey(null);
    setSelectedWorkKey(`${item.kind}-${item.id}`);
    setForceWorkSelection(false);
    setWorkAutoSuppressed(false);
    if (item.kind === 'Case') {
      setSelectedProcess(null);
      setSelectedCaseView(item);
    } else {
      setSelectedCaseView(null);
      setSelectedProcess(item);
    }
  }, []);

  const selectTask = useCallback((task: WorkTask) => {
    setPinnedKey(null);
    setDetailTask(task);
    setForceTaskSelection(false);
    setTaskAutoSuppressed(false);
  }, []);

  useEffect(() => {
    if (section !== 'work') return;
    if (pinnedKey && pinnedKey === selectedWorkKey) return;
    const next = nextAutoSelection(visibleWorkItems, selectedWorkKey,
      (item) => `${item.kind}-${item.id}`,
      { forceFirst: forceWorkSelection, suppressed: workAutoSuppressed });
    if (next === undefined) return;
    if (next === null) {
      if (!loadingInstances) {
        setSelectedWorkKey(null);
        setSelectedCaseView(null);
        setSelectedProcess(null);
      }
      return;
    }
    selectWorkItem(next);
  }, [section, visibleWorkItems, selectedWorkKey, forceWorkSelection,
    workAutoSuppressed, loadingInstances, selectWorkItem, pinnedKey]);

  useEffect(() => {
    if (section !== 'tasks') return;
    if (pinnedKey && detailTask && pinnedKey === `Task-${detailTask.taskId}`) return;
    const next = nextAutoSelection(visibleTasks, detailTask?.taskId ?? null,
      (task) => task.taskId,
      { forceFirst: forceTaskSelection, suppressed: taskAutoSuppressed });
    if (next === undefined) {
      // Đồng bộ object task mới nhất sau refresh mà không đổi lựa chọn.
      const fresh = visibleTasks.find((t) => t.taskId === detailTask?.taskId);
      if (fresh && fresh !== detailTask) setDetailTask(fresh);
      return;
    }
    if (next === null) {
      if (!loadingTasks) setDetailTask(null);
      return;
    }
    selectTask(next);
  }, [section, visibleTasks, detailTask, forceTaskSelection,
    taskAutoSuppressed, loadingTasks, selectTask, pinnedKey]);

  // Deep-link #/tasks/<filter>/<taskId>: mở đúng task khi vào trang,
  // đồng bộ hash khi đổi filter/lựa chọn trong Tasks.
  const initialTaskAppliedRef = useRef(false);
  useEffect(() => {
    if (initialTaskAppliedRef.current || !initialTaskLink?.taskId) return;
    initialTaskAppliedRef.current = true;
    const task: WorkTask = {
      taskId: initialTaskLink.taskId, name: tr('common.task'),
      candidateUsers: [], candidateGroups: [],
    };
    setExtraTask(task);
    setDetailTask(task);
    setPinnedKey(`Task-${task.taskId}`);
    setTaskAutoSuppressed(false);
  }, [initialTaskLink]);
  useEffect(() => {
    if (section !== 'tasks') return;
    const hash = taskHash(taskFilter, detailTask?.taskId);
    if (window.location.hash !== hash) {
      window.history.replaceState(null, '', hash);
    }
  }, [section, taskFilter, detailTask?.taskId]);

  const closeWorkDetail = useCallback(() => {
    setSelectedCaseView(null);
    setSelectedProcess(null);
    setSelectedWorkKey(null);
    setPinnedKey(null);
    setWorkAutoSuppressed(true);
  }, []);

  const handleSubmit = useCallback((result: SubmitResult) => {
    if (!result.ok) return;
    if (result.kind === 'task') {
      const body = isRecord(result.body) ? result.body : {};
      toastSuccess(`✓${detailTask ? ` ${detailTask.name}` : ''}`
        + `${body.outcome ? ` · ${String(body.outcome)}` : ''}`);
      // Loại task vừa complete khỏi list ngay: refresh chưa về mà
      // auto-select chạy trên list cũ sẽ chọn lại task đã xong và
      // detail/form load 404 thành toast lỗi (evidence UI P0).
      const completedTask = detailTask;
      const completedId = completedTask?.taskId;
      if (completedId) {
        setTasks((list) => list.filter((t) => t.taskId !== completedId));
        setExtraTask((extra) => (extra?.taskId === completedId ? null : extra));
      }
      setDetailTask(null);
      setPinnedKey(null);
      setTaskAutoSuppressed(false);
      // Nhảy tới next involved task cùng scope nếu có [observed-bundle].
      void refreshTasks().then((items) => {
        if (!completedTask) return;
        const next = nextInvolvedTask(items, completedTask);
        if (next) {
          setDetailTask(next);
          setPinnedKey(`Task-${next.taskId}`);
          setForceTaskSelection(false);
          setTaskAutoSuppressed(false);
        }
      });
      void refreshInstances();
    }
    if (result.kind === 'processScope' || result.kind === 'caseScope') {
      toastSuccess('✓');
      void refreshInstances();
      void refreshTasks();
    }
  }, [detailTask, refreshInstances, refreshTasks]);

  // Instance vừa tạo từ Create New: ghim + mở detail ngay, refresh list.
  const handleStarted = useCallback((kind: 'case' | 'process',
    instanceId: string, definitionKey: string, name: string) => {
    const item: WorkItem = {
      id: instanceId,
      kind: kind === 'case' ? 'Case' : 'Process',
      scopeType: kind,
      definitionKey,
      name,
      startTime: new Date().toISOString(),
      startedBy: identity.user,
    };
    if (kind === 'case') {
      setLatestCase(rememberLatestStartedCase(identity, {
        caseInstanceId: instanceId, caseDefinitionKey: definitionKey,
      }));
    }
    setExtraWorkItem(item);
    setSelectedWorkKey(`${item.kind}-${instanceId}`);
    setPinnedKey(`${item.kind}-${instanceId}`);
    setForceWorkSelection(false);
    setWorkAutoSuppressed(false);
    setSection('work');
    if (item.kind === 'Case') {
      setSelectedProcess(null);
      setSelectedCaseView(item);
    } else {
      setSelectedCaseView(null);
      setSelectedProcess(item);
    }
    void refreshInstances();
    void refreshTasks();
  }, [identity, refreshInstances, refreshTasks]);

  // Mở detail hiện có từ global search / reports instances.
  const openSearchItem = useCallback((item: SearchItem) => {
    setListSearch('');
    if (item.type === 'task') {
      const task: WorkTask = {
        taskId: item.id,
        name: item.name || item.definitionName || item.definitionKey || 'Task',
        assignee: item.assignee ?? null,
        owner: item.owner ?? null,
        createTime: item.startTime ?? null,
        dueDate: item.dueDate ?? null,
        caseInstanceId: item.scopeType === 'cmmn' ? item.parentId ?? null : null,
        processInstanceId: item.scopeType === 'bpmn' ? item.parentId ?? null : null,
        candidateUsers: item.candidateUsers ?? [],
        candidateGroups: item.candidateGroups ?? [],
      };
      setExtraTask(task);
      setDetailTask(task);
      setPinnedKey(`Task-${item.id}`);
      setForceTaskSelection(false);
      setTaskAutoSuppressed(false);
      setSection('tasks');
      return;
    }
    const kind = item.type === 'case' ? 'Case' as const : 'Process' as const;
    const instance: WorkItem = {
      id: item.id,
      kind,
      scopeType: item.type,
      definitionKey: item.definitionKey ?? '',
      name: item.name || item.definitionName || item.definitionKey || kind,
      startTime: item.startTime ?? null,
      startedBy: item.startedBy ?? null,
      businessKey: item.businessKey ?? null,
      status: item.status ?? null,
    };
    setExtraWorkItem(instance);
    setSelectedWorkKey(`${kind}-${item.id}`);
    setPinnedKey(`${kind}-${item.id}`);
    setForceWorkSelection(false);
    setWorkAutoSuppressed(false);
    setSection('work');
    if (kind === 'Case') {
      setSelectedProcess(null);
      setSelectedCaseView(instance);
    } else {
      setSelectedCaseView(null);
      setSelectedProcess(instance);
    }
  }, []);

  // Click entry audit trail → surface local thật (task/document).
  const openAuditTarget = useCallback((target: AuditTarget) => {
    if (target.kind === 'task') {
      const task = tasks.find((t) => t.taskId === target.id) ?? {
        taskId: target.id, name: tr('common.task'),
        candidateUsers: [], candidateGroups: [],
      };
      setExtraTask(task);
      setDetailTask(task);
      setPinnedKey(`Task-${target.id}`);
      setTaskAutoSuppressed(false);
      setSection('tasks');
    } else if (target.kind === 'document') {
      setPendingAuditDocument({
        id: target.id, name: target.name ?? tr('common.documents'),
      });
      setSection('documents');
    }
  }, [tasks]);
  const handlers: FormHandlers = {
    onSubmit: handleSubmit,
    onUpload: (file) => {
      setUploadedFiles((current) => mergeFiles(current, [file]));
      setFilesNonce((nonce) => nonce + 1);
    },
    onApiError: (message) => toastError(message),
    // taskList/processList/caseList trong form bấm Mở -> mở detail thật
    // tại đây (tab Form của task/case, card form của process).
    onOpenWorkItem: (item) => {
      if (item.kind === 'task') {
        const task = tasks.find((t) => t.taskId === item.id) ?? {
          taskId: item.id,
          name: typeof item.row?.name === 'string' ? item.row.name : 'Task',
          candidateUsers: [],
          candidateGroups: [],
        };
        setExtraTask(task);
        setDetailTask(task);
        setPinnedKey(`Task-${item.id}`);
        setTaskAutoSuppressed(false);
        setSection('tasks');
      } else {
        const kind = item.kind === 'case' ? 'Case' as const : 'Process' as const;
        const instance: WorkItem = {
          id: item.id,
          kind,
          scopeType: item.kind,
          definitionKey: '',
          name: typeof item.row?.name === 'string' ? item.row.name : kind,
        };
        setExtraWorkItem(instance);
        setSelectedWorkKey(`${kind}-${item.id}`);
        setPinnedKey(`${kind}-${item.id}`);
        setWorkAutoSuppressed(false);
        setSection('work');
        if (kind === 'Case') {
          setSelectedProcess(null);
          setSelectedCaseView(instance);
        } else {
          setSelectedCaseView(null);
          setSelectedProcess(instance);
        }
      }
    },
  };

  const listLoading = section === 'tasks' ? loadingTasks : loadingInstances;
  const listEmpty = section === 'tasks'
    ? visibleTasks.length === 0 : visibleWorkItems.length === 0;

  return (
    <WorkspaceAppWork
      identity={identity}
      locale={locale}
      route={pageRoute}
      onNavigate={navigateHash}
    >
    <div className="work-shell">
      <aside className="work-sidebar" aria-label={tr('common.work')}>
        <button type="button" className="btn work-create"
          onClick={() => setCreateOpen(true)}>
          <PlusOutlined aria-hidden /> {tr('work.createNew')}
        </button>
        <button type="button" className="work-nav"
          onClick={() => setSearchOpen(true)}>
          <SearchOutlined aria-hidden /> {tr('form.search')}
          <kbd className="work-nav-kbd">{tr('common.ctrlK')}</kbd>
        </button>
        <div className="work-sidebar-actions">
          <WorkActions identity={identity} locale={locale}
            onExecuted={() => { void refreshInstances(); void refreshTasks(); }} />
        </div>
        <button type="button"
          className={`work-nav${section === 'home' ? ' active' : ''}`}
          onClick={() => { setPinnedKey(null); setSection('home'); }}>
          <HomeOutlined aria-hidden /> {tr('common.home')}
        </button>
        {apps.length > 0 && (
          <>
            <div className="work-nav-group">
              {tr('work.apps')} · {apps.length}
            </div>
            <div className="work-app-search">
              <Input allowClear size="small"
                prefix={<SearchOutlined aria-hidden />}
                placeholder={tr('work.appsSearch')}
                aria-label={tr('work.appsSearch')} value={appSearch}
                onChange={(e) => setAppSearch(e.target.value)} />
            </div>
            <ScrollCue className="work-app-list"
              total={apps.filter((a) => a.appName.toLowerCase()
                .includes(appSearch.toLowerCase())).length}
              label={tr('work.apps')}>
              <div>
                {apps
                  .filter((a) => a.appName.toLowerCase()
                    .includes(appSearch.toLowerCase()))
                  .map((app) => (
                    <button key={app.appKey} type="button"
                      className="work-nav" title={app.appName}
                      onClick={() => {
                        const pg = app.pages[0];
                        if (pg) navigateHash(
                          pageHash(app.urlSegment, pg.urlSegment));
                      }}>
                      <AppstoreOutlined aria-hidden />
                      <span>{app.appName}</span>
                    </button>
                  ))}
                {apps.every((a) => !a.appName.toLowerCase()
                  .includes(appSearch.toLowerCase())) && (
                  <p className="muted work-empty">
                    {tr('work.noAppsMatch')}
                  </p>
                )}
              </div>
            </ScrollCue>
          </>
        )}
        <div className="work-nav-group">{tr('work.general')}</div>
        {([['work', <InboxOutlined aria-hidden />, 'Work'],
           ['tasks', <CheckSquareOutlined aria-hidden />, tr('common.tasks')],
           ['reports', <BarChartOutlined aria-hidden />, tr('reports.reports')],
           ['dashboards', <DashboardOutlined aria-hidden />, tr('dashboards.dashboards')],
           ['documents', <FolderOutlined aria-hidden />, tr('common.documents')]] as const)
          .map(([key, icon, label]) => (
            <button key={key} type="button"
              className={`work-nav${section === key ? ' active' : ''}`}
              onClick={() => { setPinnedKey(null); setSection(key); }}>
              {icon} {label}
            </button>
          ))}
      </aside>
      <div className="work-main">
        <CreateNewModal identity={identity} locale={locale} open={createOpen}
          apps={apps} handlers={handlers}
          onClose={() => setCreateOpen(false)}
          onOpenApp={(appUrl, pageUrl) => navigateHash(pageHash(appUrl, pageUrl))}
          onStarted={handleStarted}
          onCreatedTask={(task) => {
            setTaskFilter('open');
            setExtraTask(task);
            setDetailTask(task);
            setPinnedKey(`Task-${task.taskId}`);
            setForceTaskSelection(false);
            setTaskAutoSuppressed(false);
            setSection('tasks');
            void refreshTasks();
          }} />
        {section === 'dashboards' && <DashboardsPanel identity={identity} />}
        {section === 'documents' && (
          <DocumentsPanel identity={identity} refreshNonce={filesNonce}
            openItem={pendingDocument ?? pendingAuditDocument}
            onOpenItemConsumed={() => {
              onPendingDocumentConsumed?.();
              setPendingAuditDocument(null);
            }} />
        )}
        {section === 'reports' && (
          <ReportsPanel identity={identity} onOpenItem={openSearchItem} />
        )}
        <GlobalSearch identity={identity} open={searchOpen}
          onClose={() => setSearchOpen(false)} onOpenItem={openSearchItem} />
        {section === 'home' && (
          <section className="card" style={{ marginBottom: 16 }}>
            <h2>{tr('common.home')}</h2>
            <div className="work-report-grid">
              <button type="button" className="work-report-card"
                onClick={() => setSection('tasks')}>
                <CheckSquareOutlined aria-hidden /><span>{tr('common.tasks')}</span>
                <strong>{taskCounts.open ?? tasks.length}</strong>
              </button>
              <button type="button" className="work-report-card"
                onClick={() => {
                  setTaskFilter('mine');
                  setSection('tasks');
                }}>
                <UserOutlined aria-hidden /><span>{tr('common.forMe')}</span>
                <strong>{taskCounts.mine ?? 0}</strong>
              </button>
              <button type="button" className="work-report-card"
                onClick={() => setSection('work')}>
                <ApartmentOutlined aria-hidden /><span>{tr('common.case')}</span>
                <strong>{displayedCaseInstances.length}</strong>
              </button>
              <button type="button" className="work-report-card"
                onClick={() => setSection('work')}>
                <RocketOutlined aria-hidden /><span>{tr('common.process')}</span>
                <strong>{processInstances.length}</strong>
              </button>
            </div>
          </section>
        )}
        {(section === 'work' || section === 'tasks') && (
        <div className="work-columns">
          <div className="work-listcol">
            <div className="work-list-search">
              <Input allowClear prefix={<SearchOutlined aria-hidden />}
                placeholder={tr('form.search')} value={listSearch}
                onChange={(e) => setListSearch(e.target.value)} />
              <IconBtn label={tr('common.refresh')}
                onClick={() => { void refreshTasks(); void refreshInstances(); }}>
                <ReloadOutlined spin={loadingTasks || loadingInstances} />
              </IconBtn>
            </div>
            <div className="work-list-filters">
              {TASK_FILTER_CHIPS.map((filter) => (
                <button key={filter.value} type="button"
                  className={`work-chip${taskFilter === filter.value ? ' active' : ''}`}
                  onClick={() => setTaskFilter(filter.value)}>
                  {filter.label} ({taskCounts[filter.value] ?? 0})
                </button>
              ))}
              <Dropdown trigger={['click']} placement="bottomRight" menu={{
                items: TASK_FILTER_MORE.map((filter) => ({
                  key: filter.value,
                  label: `${filter.label} (${taskCounts[filter.value] ?? 0})`,
                })),
                onClick: ({ key }) => setTaskFilter(key as TaskFilter),
              }}>
                <button type="button" aria-label={tr('work.addFilterSet')}
                  className={`work-chip work-chip-more${TASK_FILTER_MORE.some((f) => f.value === taskFilter) ? ' active' : ''}`}>
                  {TASK_FILTER_MORE.find((f) => f.value === taskFilter)
                    ? `${TASK_FILTER_MORE.find((f) => f.value === taskFilter)?.label} (${taskCounts[taskFilter] ?? 0})`
                    : null}
                  <DownOutlined />
                </button>
              </Dropdown>
            </div>
            <div className="work-list-sortrow">
              <select value={listSort}
                onChange={(e) => setListSort(e.target.value)}
                className="work-list-sort" aria-label={tr('common.sort')}>
                <option value="default">{tr('work.sortByDefault')}</option>
                <option value="newest">{tr('work.sortByNewest')}</option>
                <option value="oldest">{tr('work.sortByOldest')}</option>
                <option value="name">{tr('work.sortByName')}</option>
                <option value="slaDue">{tr('work.sortBySLADue')}</option>
              </select>
              <select value={slaFilter}
                onChange={(e) => setSlaFilter(e.target.value as SlaStatusFilter)}
                className="work-list-sort work-sla-filter" aria-label={tr('work.filterSLA')}>
                {SLA_FILTER_OPTIONS.map((o) => (
                  <option key={o.value} value={o.value}>{o.label}</option>
                ))}
              </select>
            </div>
            {taskError && (
              <InlineError error={taskError}
                onRetry={() => void refreshTasks()}
                onDismiss={() => setTaskError(null)} />
            )}
            {instanceError && (
              <InlineError error={instanceError}
                onRetry={() => void refreshInstances()}
                onDismiss={() => setInstanceError(null)} />
            )}
            <ScrollCue className="work-listcards"
              total={section === 'tasks' ? taskTotal : visibleWorkItems.length}>
            <div className="work-listcards-inner">
              {listLoading && listEmpty && <EditorLoading />}
              {section === 'tasks'
                ? visibleTasks.map((t) => (
                    <button key={t.taskId} type="button"
                      className={`work-listcard${detailTask?.taskId === t.taskId ? ' active' : ''}`}
                      onClick={() => selectTask(t)}>
                      <strong>{t.name}</strong>
                      {t.rootName && <span>{t.rootName}</span>}
                      <span>
                        <CalendarOutlined aria-hidden /> {formatDate(t.createTime)}
                        {isCompletedTask(t)
                          ? ` · Completed ${formatDate(t.endTime)}`
                          : t.dueDate
                            ? ` · Due ${formatDate(t.dueDate)}`
                            : ' · No due date'}
                      </span>
                      <span>
                        <span className={`task-badge task-badge-${taskBadge(t).toLowerCase()}`}>
                          {taskBadge(t)}
                        </span>
                        {t.assignee
                          ? <> <UserOutlined aria-hidden /> {t.assignee}</>
                          : !isCompletedTask(t) ? ' · nobody' : null}
                      </span>
                      {t.sla && <span><SlaChip sla={t.sla} /></span>}
                    </button>))
                : pagedWorkItems.map((i) => (
                    <button key={`${i.kind}-${i.id}`} type="button"
                      className={`work-listcard${selectedWorkKey === `${i.kind}-${i.id}` ? ' active' : ''}`}
                      onClick={() => selectWorkItem(i)}>
                      <strong>{i.name}</strong>
                      <span>
                        <span className="badge">
                          {i.kind === 'Case'
                            ? <ApartmentOutlined aria-hidden />
                            : <RocketOutlined aria-hidden />} {i.kind}
                        </span>
                        {' '}<CalendarOutlined aria-hidden /> {formatDate(i.startTime)}
                        {i.businessKey ? ` · ${i.businessKey}` : ''}
                      </span>
                      {i.sla && <span><SlaChip sla={i.sla} /></span>}
                    </button>))}
              {listEmpty && !listLoading && (
                <p className="muted work-empty">{tr('common.noItemsYet')}</p>
              )}
            </div>
            </ScrollCue>
            <div className="work-list-footer">
              {section !== 'tasks' ? (
                <>
                  <span className="muted">
                    {tr('common.total')}: {visibleWorkItems.length}
                  </span>
                  <Pager page={safeWorkPage} perPage={WORK_PAGE_SIZE}
                    total={visibleWorkItems.length} onPage={setWorkPage} />
                </>
              ) : (
                <>
                  <span className="muted">
                    {visibleTasks.length}/{taskTotal}
                  </span>
                  {tasks.length < taskTotal && (
                    <button type="button" className="btn"
                      disabled={loadingTasks}
                      onClick={() => void refreshTasks(tasks.length, true)}>
                      {tr('work.loadMore')}{tasks.length}/{taskTotal})
                    </button>
                  )}
                </>
              )}
            </div>
          </div>
          <div className="work-detailcol">
            <FileDownloadLinks identity={identity} files={uploadedFiles} />
            {section === 'work' && !selectedCaseView && !selectedProcess && (
              <section className="card work-empty-detail">
                {loadingInstances
                  ? <EditorLoading />
                  : (
                    <div>
                      <p className="muted">{tr('common.noItemsYet')}</p>
                      <button type="button" className="btn"
                        onClick={() => setCreateOpen(true)}>
                        <PlusOutlined aria-hidden /> {tr('work.createNew')}
                      </button>
                    </div>
                  )}
              </section>
            )}
            {section === 'tasks' && !detailTask && (
              <section className="card work-empty-detail">
                {loadingTasks
                  ? <EditorLoading />
                  : <p className="muted">{tr('work.noTasksYet')}</p>}
              </section>
            )}
            {section === 'tasks' && detailTask && (
              <>
                <div className="row" style={{ marginBottom: 8 }}>
                  <WorkActions identity={identity} locale={locale}
                    scopeType="task" scopeId={detailTask.taskId}
                    onExecuted={() => {
                      void refreshTasks();
                      void refreshInstances();
                    }} />
                </div>
                <TaskDetailPanel identity={identity} task={detailTask}
                  getFormValues={() => formValuesRef.current}
                  onCompleted={(nextTaskId) => {
                    const completedTask = detailTask;
                    setTasks((list) => list.filter(
                      (t) => t.taskId !== completedTask.taskId));
                    setExtraTask((extra) => (
                      extra?.taskId === completedTask.taskId ? null : extra));
                    setDetailTask(null);
                    setPinnedKey(null);
                    setTaskAutoSuppressed(false);
                    void refreshTasks().then((items) => {
                      const next = items.find(
                        (t) => t.taskId === nextTaskId)
                        ?? nextInvolvedTask(items, completedTask);
                      if (next) {
                        setDetailTask(next);
                        setPinnedKey(`Task-${next.taskId}`);
                        setForceTaskSelection(false);
                        setTaskAutoSuppressed(false);
                      }
                    });
                    void refreshInstances();
                  }}
                  formContent={(
                    <WorkFormPane identity={identity} locale={locale}
                      target={{
                        kind: 'task', taskId: detailTask.taskId,
                        formKey: detailTask.formKey,
                      }}
                      readOnly={isCompletedTask(detailTask)
                        || isUnassignedTask(detailTask)}
                      onValuesChange={(values) => {
                        formValuesRef.current = values;
                      }}
                      handlers={handlers} />
                  )}
                  onClose={() => {
                    setDetailTask(null);
                    setPinnedKey(null);
                    setTaskAutoSuppressed(true);
                  }}
                  onChanged={() => void refreshTasks()} />
              </>
            )}
            {section === 'work' && selectedCaseView && (
              <>
                <SlaDetail sla={selectedCaseView.sla} />
                <CaseViewPanel
                  key={`${identity.tenant}-${selectedCaseView.id}`}
                  identity={identity}
                  instance={selectedCaseView}
                  tasks={tasks.filter(
                    (t) => t.caseInstanceId === selectedCaseView.id)}
                  formContent={(
                    <WorkFormPane identity={identity} locale={locale}
                      target={{ kind: 'case', instanceId: selectedCaseView.id }}
                      handlers={handlers} />
                  )}
                  onOpenTask={(task) => {
                    setDetailTask(task);
                    setPinnedKey(`Task-${task.taskId}`);
                    setTaskAutoSuppressed(false);
                    setSection('tasks');
                  }}
                  onClose={closeWorkDetail}
                  onOpenAuditTarget={openAuditTarget}
                  onChanged={() => {
                    void refreshInstances();
                    void refreshTasks();
                  }}
                />
              </>
            )}
            {section === 'work' && selectedProcess && (
              <section className="card work-detail-card"
                style={{ marginBottom: 16 }} aria-label={tr('work.processDetail')}>
                <div className="row"
                  style={{ justifyContent: 'space-between', flexWrap: 'wrap' }}>
                  <h2 style={{ margin: 0 }}>{selectedProcess.name}</h2>
                  <IconBtn label={tr('common.close')} onClick={closeWorkDetail}>
                    <CloseOutlined />
                  </IconBtn>
                </div>
                <div className="work-detail-meta">
                  <span className="badge">
                    <RocketOutlined aria-hidden /> {tr('common.process')}
                  </span>
                  {selectedProcess.startedBy && (
                    <span title={tr('work.startedBy')}>
                      <UserOutlined aria-hidden /> {selectedProcess.startedBy}
                    </span>
                  )}
                  <span title={tr('common.started')}>
                    <CalendarOutlined aria-hidden />
                    {' '}{formatDate(selectedProcess.startTime)}
                  </span>
                  {selectedProcess.businessKey && (
                    <span>{selectedProcess.businessKey}</span>
                  )}
                </div>
                <div className="row" style={{ marginBottom: 8 }}>
                  <WorkActions identity={identity} locale={locale}
                    scopeType="bpmn" scopeId={selectedProcess.id}
                    definitionKey={selectedProcess.definitionKey}
                    state={selectedProcess.status ?? undefined}
                    onExecuted={() => {
                      void refreshInstances();
                      void refreshTasks();
                    }} />
                </div>
                <div className="work-detail-grid">
                  <span><b>{tr('work.status')}</b>{selectedProcess.status ?? '—'}</span>
                  <span><b>{tr('work.ownerLabel')}</b>{selectedProcess.startedBy ?? '—'}</span>
                  <span><b>{tr('work.createdAt')}</b>{formatDate(selectedProcess.startTime)}</span>
                  <span><b>{tr('work.businessKey')}</b>{selectedProcess.businessKey ?? '—'}</span>
                </div>
                <SlaDetail sla={selectedProcess.sla} />
                <Tabs className="work-detail-tabs" items={[
                  { key: 'form', label: tr('common.form'), children: (
                    <WorkFormPane identity={identity} locale={locale}
                      target={{ kind: 'process', instanceId: selectedProcess.id }}
                      handlers={handlers} />
                  ) },
                  ...(!processAuditForbidden ? [{
                    key: 'audit', label: tr('work.auditTrail'),
                    children: (
                      <AuditTrailPanel identity={identity} scopeType="bpmn"
                        scopeId={selectedProcess.id}
                        onForbidden={() => setProcessAuditForbidden(true)}
                        onOpenTarget={openAuditTarget} />
                    ),
                  }] : []),
                  { key: 'history', label: tr('common.history'), children: (
                    <HistoryPanel identity={identity} scope="process"
                      scopeId={selectedProcess.id} />
                  ) },
                ]} />
              </section>
            )}
          </div>
        </div>
        )}
      </div>
    </div>
    </WorkspaceAppWork>
  );
}

function mergeFiles(current: FileRef[], incoming: FileRef[]): FileRef[] {
  const byId = new Map(current.map((file) => [file.fileId, file]));
  for (const file of incoming) {
    byId.set(file.fileId, { ...byId.get(file.fileId), ...file });
  }
  return [...byId.values()];
}
