import { formatDateTime, t as tr } from '../i18n';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  ApartmentOutlined, AppstoreOutlined, ArrowRightOutlined, BarChartOutlined,
  CalendarOutlined, CheckSquareOutlined, CloseOutlined,
  DashboardOutlined, FolderOutlined, HomeOutlined,
  InboxOutlined, PlusOutlined, RocketOutlined,
  SearchOutlined, UserOutlined,
} from '@ant-design/icons';
import { Tabs } from 'antd';
import { Identity } from '../api/types';
import {
  modelingApi, readLatestStartedCase, rememberLatestStartedCase,
  type LatestStartedCase,
} from '../api/modeling';
import { describeError, workApi } from '../formspike/api';
import type { DocumentItem } from '../formspike/api';
import { FormHandlers, SubmitResult } from '../formspike/env';
import {
  FileRef, isRecord, normalizeTaskUrgency, normalizeWorkSla,
  WorkInstance, WorkTask,
} from '../formspike/normalize';
import { breakdownLabel } from './sla-multilevel/multilevelLogic';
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
import { slaClient } from '../api/slaClient';
import {
  can, usePermissions, useSlaAllowed, visibleWorkSearchTypes,
  visibleWorkSections,
} from '../api/rbacPermissions';
import {
  SLA_FILTER_OPTIONS, SlaStatusFilter,
} from './sla/slaLogic';
import { TaskDetailPanel } from './TaskDetailPanel';
import { NotificationInbox } from './NotificationInbox';
import { cueTabBar, EditorLoading, InlineError, Pager, ScrollCue, TabScrollCue, tabsMoreProps, toastError, toastSuccess, toastWarning } from './ui';
import {
  Btn, Chip, IconBtn as DsIconBtn, SelectField, TextField,
} from '../ui';
import { CanonicalIcon } from '../icons';
import { AuditTrailPanel } from './audittrail/AuditTrailPanel';
import { HistoryPanel } from './audittrail/HistoryPanel';
import type { AuditTarget } from './audittrail/logic';
import { WorkFormPane } from './WorkFormPane';
import { WorkspaceAppWork } from './workspaceapp/WorkspaceAppWork';
import {
  WorkspaceAppRef, WorkspaceAppSummary, workspaceAppApi,
} from './workspaceapp/api';
import { pageHash, parsePageHash } from './workspaceapp/logic';
import { displayPersonName, mergeLatestCase } from './caseViewLogic';
import {
  nextAutoSelection, workDetailEmptyVariant,
} from './workSelectionLogic';
import { assignmentApi } from './assignment/api';
import {
  TASK_FILTERS, TaskFilter, canCreateFromTaskEmpty,
  assigneeDisplayLabel, emptyTaskHint, isCompletedTask, personLabel,
  isUnassignedTask, nextInvolvedTask, parseTaskHash, taskBadge,
  taskBadgeLabel, taskHash, taskSummaryChanged,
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
  return Number.isNaN(Date.parse(value)) ? '—' : formatDateTime(value, {
    day: '2-digit', month: '2-digit', year: 'numeric',
    hour: '2-digit', minute: '2-digit',
  });
}

export function WorkPanel({ identity, locale, pendingDocument = null,
  onPendingDocumentConsumed, ordinaryUser = false }: {
  identity: Identity; locale: Locale;
  /** User thường: Application full-screen, không Work header. */
  ordinaryUser?: boolean;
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
  // Link việc hỏng: App ghi cờ trước khi Work mount (toast bắn lúc
  // màn hình chờ session sẽ hết hạn trước khi list hiện — wave1b
  // runtime-2); Work hiện toast khi đã vào được danh sách.
  useEffect(() => {
    const showNotice = () => {
      if (sessionStorage.getItem('badTaskLinkNotice')) {
        sessionStorage.removeItem('badTaskLinkNotice');
        toastWarning(tr('work.badTaskLink'), 10);
      }
    };
    showNotice();
    window.addEventListener('bad-task-link', showNotice);
    return () => window.removeEventListener('bad-task-link', showNotice);
  }, []);
  const slaAllowed = useSlaAllowed(identity);
  const { permissions } = usePermissions(identity);
  const workSections = visibleWorkSections(permissions);
  const canCreate = !ordinaryUser && can(permissions, 'workCreate');
  const canWrite = !ordinaryUser && can(permissions, 'workWrite');
  const searchTypes = ordinaryUser ? [] : visibleWorkSearchTypes(permissions);
  const [section, setSection] = useState<Section>(
    initialTaskLink ? 'tasks' : 'work');
  useEffect(() => {
    if (pendingDocument && workSections.includes('documents')) {
      setSection('documents');
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [pendingDocument]);
  // Route guard section: deep-link/trạng thái cũ trỏ section
  // không có quyền Xem thì về section được phép đầu tiên.
  useEffect(() => {
    if (workSections.length > 0
      && !workSections.includes(section)) {
      setSection(workSections.includes('work')
        ? 'work' : (workSections[1] ?? 'home'));
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [workSections.join(','), section]);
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

  const [userOptions, setUserOptions] = useState<
    { value: string; label: string }[]>([]);
  useEffect(() => {
    assignmentApi.options(identity, 'user')
      .then((options) => setUserOptions(options.map((option) => ({
        value: option.key, label: option.label,
      }))))
      .catch(() => setUserOptions([]));
  }, [identity]);
  const [tasks, setTasks] = useState<WorkTask[]>([]);
  const [loadingTasks, setLoadingTasks] = useState(false);
  const [taskError, setTaskError] = useState<string | null>(null);
  const [taskFilter, setTaskFilter] = useState<TaskFilter>(
    initialTaskLink?.filter ?? 'mine');
  const [taskCounts, setTaskCounts] = useState<Record<string, number> | null>(null);
  const [taskTotalCounts, setTaskTotalCounts] =
    useState<Record<string, number> | null>(null);
  const [taskTotal, setTaskTotal] = useState(0);
  const formValuesRef = useRef<Record<string, unknown>>({});
  const [detailTask, setDetailTask] = useState<WorkTask | null>(null);
  const [extraTask, setExtraTask] = useState<WorkTask | null>(null);

  const [workInstances, setWorkInstances] = useState<WorkInstance[]>([]);
  const [workFilter, setWorkFilter] = useState<
    'mine' | 'open' | 'completed' | 'all'>('mine');
  const [instanceTotal, setInstanceTotal] = useState(0);
  const [instanceCounts, setInstanceCounts] = useState<
    { case: number; process: number } | null>(null);
  const [instanceFilterCounts, setInstanceFilterCounts] = useState<
    Record<string, number> | null>(null);
  const [taskHasForm, setTaskHasForm] = useState(true);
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
  // Bản ghi cũ chưa có tên hiển thị: tra tên model một lần để list
  // không hiện key thô (tiêu đề list khớp detail).
  useEffect(() => {
    if (!latestCase || latestCase.name || !latestCase.caseDefinitionKey) {
      return;
    }
    let cancelled = false;
    modelingApi.getDefinition(identity, 'cmmn', latestCase.caseDefinitionKey)
      .then((definition) => {
        if (!cancelled && definition.name) {
          setLatestCase(rememberLatestStartedCase(identity, {
            caseInstanceId: latestCase.caseInstanceId,
            caseDefinitionKey: latestCase.caseDefinitionKey,
            name: definition.name,
          }));
        }
      })
      .catch(() => undefined);
    return () => { cancelled = true; };
  }, [identity, latestCase]);
  const displayedInstances = mergeLatestCase(
    workInstances.filter((i) => i.scopeType === 'case'), latestCase)
    .concat(workInstances.filter((i) => i.scopeType !== 'case'));

  // Mở detail từ global search / reports / Create New: ghim lựa chọn
  // (kể cả item ngoài danh sách hiện tại) để auto-select không nhảy.
  const [pinnedKey, setPinnedKey] = useState<string | null>(null);
  const [uploadedFiles, setUploadedFiles] = useState<FileRef[]>([]);
  const [filesNonce, setFilesNonce] = useState(0);
  // Search is scoped per section (wave1b adv-5, sổ tay §5.3):
  // a Tasks search must not silently filter the Work list (and
  // vice versa) when switching sections — each list keeps its
  // own query, and the placeholder names its scope.
  const [taskSearch, setTaskSearch] = useState('');
  const [workSearch, setWorkSearch] = useState('');
  const listSearch = section === 'tasks' ? taskSearch : workSearch;
  const setListSearch = useCallback((value: string) => {
    // Typing a new query is a new list context: drop any pinned
    // detail from the previous context so a 0-result search can
    // never keep showing (and acting on) a task that is no
    // longer in the list (wave1b ui-2).
    setPinnedKey(null);
    if (section === 'tasks') setTaskSearch(value);
    else setWorkSearch(value);
  }, [section]);
  // Tìm kiếm phía server (q) trên toàn bộ theo filter, không chỉ
  // trang đã tải; debounce để không gọi API mỗi phím.
  const [taskDebouncedSearch, setTaskDebouncedSearch] = useState('');
  const [workDebouncedSearch, setWorkDebouncedSearch] = useState('');
  useEffect(() => {
    const timer = setTimeout(
      () => setTaskDebouncedSearch(taskSearch.trim()), 300);
    return () => clearTimeout(timer);
  }, [taskSearch]);
  useEffect(() => {
    const timer = setTimeout(
      () => setWorkDebouncedSearch(workSearch.trim()), 300);
    return () => clearTimeout(timer);
  }, [workSearch]);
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
  // Ctrl+K trong Work: global search (Design giữ Ctrl+K riêng của nó).
  useEffect(() => {
    if (searchTypes.length === 0) return undefined;
    const onKey = (event: KeyboardEvent) => {
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
        event.preventDefault();
        setSearchOpen(true);
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [searchTypes.join(',')]);

  // Sort/SLA/search/filter/paging are server-side over the whole
  // set; the client only prepends a pinned item (just claimed /
  // deep-linked) that is not on the loaded page yet, so the detail
  // always has its row visible + highlighted in the list.
  const visibleTasks = useMemo(() => (extraTask
      && !tasks.some((t) => t.taskId === extraTask.taskId)
      ? [extraTask, ...tasks] : tasks),
  [tasks, extraTask]);

  const visibleWorkItems = useMemo(() => [
    ...(extraWorkItem
        && !displayedInstances.some((i) => i.id === extraWorkItem.id)
        ? [extraWorkItem] : []),
    ...displayedInstances.map((i) => ({
      ...i,
      kind: (i.scopeType === 'case' ? 'Case' : 'Process') as 'Case' | 'Process',
    })),
  ].filter((item, index, all) =>
      all.findIndex((o) => `${o.kind}-${o.id}` === `${item.kind}-${item.id}`) === index),
  [displayedInstances, extraWorkItem]);

  const WORK_PAGE_SIZE = 20;
  const pagedWorkItems = visibleWorkItems;

  // Vào lại Work/Tasks: chọn ngay mục đầu tiên.
  useEffect(() => {
    if (pinnedKey) return;
    if (section === 'work') { setForceWorkSelection(true); setWorkAutoSuppressed(false); }
    if (section === 'tasks') { setForceTaskSelection(true); setTaskAutoSuppressed(false); }
  }, [section, pinnedKey]);
  // Đổi filter/search/sort là ngữ cảnh danh sách mới: hết suppressed,
  // nhưng giữ lựa chọn nếu vẫn còn trong danh sách.
  const listContextRef = useRef(
    `${taskFilter}|${workFilter}|${listSearch}|${listSort}|${slaFilter}`);
  useEffect(() => {
    const context =
      `${taskFilter}|${workFilter}|${listSearch}|${listSort}|${slaFilter}`;
    if (listContextRef.current !== context) {
      listContextRef.current = context;
      setWorkAutoSuppressed(false);
      setTaskAutoSuppressed(false);
      setWorkPage(0);
      // Ngữ cảnh list mới (filter/search/sort): về đầu danh sách,
      // không giữ scroll cũ làm khuất card đầu (wave1 ui-4).
      document.querySelector('.work-listcards')
        ?.scrollTo({ top: 0 });
    }
  }, [taskFilter, workFilter, listSearch, listSort, slaFilter]);

  const refreshTasks = useCallback(async (
    start = 0, append = false,
  ): Promise<WorkTask[]> => {
    setLoadingTasks(true);
    try {
      const body = await workApi.listTasksFiltered(
        identity, taskFilter, start, 20, taskDebouncedSearch,
        listSort, slaFilter);
      const items = Array.isArray(body.items)
        ? (body.items as WorkTask[]).map((t) => ({
          ...t, sla: normalizeWorkSla(t.sla),
          urgency: normalizeTaskUrgency(t.urgency),
        })) : [];
      setTasks((current) => append
        ? [...current, ...items.filter(
            (item) => !current.some((t) => t.taskId === item.taskId))]
        : items);
      setTaskTotal(typeof body.total === 'number' ? body.total : items.length);
      setTaskCounts(isRecord(body.counts)
        ? body.counts as Record<string, number> : null);
      setTaskTotalCounts(isRecord(body.totalCounts)
        ? body.totalCounts as Record<string, number> : null);
      setTaskError(null);
      return items;
    } catch (loadError) {
      setTaskError(describeError(loadError));
      return [];
    } finally {
      setLoadingTasks(false);
    }
    }, [identity, taskFilter, taskDebouncedSearch, listSort, slaFilter]);

  useEffect(() => {
    void refreshTasks();
  }, [refreshTasks]);

  const refreshInstances = useCallback(async () => {
    setLoadingInstances(true);
    try {
      const page = await workApi.listInstances(
        identity, workPage * WORK_PAGE_SIZE, WORK_PAGE_SIZE,
        workDebouncedSearch,
        // sort=urgency chỉ hợp lệ cho Việc; Hồ sơ/Quy trình dùng
        // hạn SLA gần nhất thay vì gửi urgency gây 400.
        listSort === 'urgency' ? 'slaDue' : listSort,
        slaFilter, workFilter);
      setWorkInstances(page.items);
      setInstanceTotal(page.total);
      setInstanceCounts(page.counts ?? null);
      setInstanceFilterCounts(page.filterCounts ?? null);
      setInstanceError(null);
    } catch (loadError) {
      setInstanceError(describeError(loadError));
    } finally {
      setLoadingInstances(false);
    }
  }, [identity, workDebouncedSearch, listSort, slaFilter, workFilter,
    workPage]);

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

  useEffect(() => {
    setTaskHasForm(Boolean(detailTask?.formKey));
  }, [detailTask?.taskId, detailTask?.formKey]);

  const selectTask = useCallback((task: WorkTask) => {
    setPinnedKey(null);
    setDetailTask(task);
    setForceTaskSelection(false);
    setTaskAutoSuppressed(false);
  }, []);

  // Đổi filter = ngữ cảnh list mới (wave1 ui-1): gỡ ghim/extra của
  // task vừa claim (pinnedKey giữ detail ngoài filter) và auto-select
  // mục đầu của list mới, URL khớp task đang hiện.
  const changeTaskFilter = useCallback((filter: TaskFilter) => {
    setTaskFilter(filter);
    setPinnedKey(null);
    setExtraTask(null);
    setForceTaskSelection(true);
    setTaskAutoSuppressed(false);
  }, []);

  // Lấy việc tiếp theo theo mức khẩn SLA (pha 1): mở đúng việc khẩn
  // nhất qua deep-link; không có việc/lỗi thì nói rõ, không đoán.
  const [gettingNext, setGettingNext] = useState(false);
  const getNextWork = useCallback(async () => {
    setGettingNext(true);
    try {
      const next = await slaClient.getNextWork(identity);
      if (!next?.taskId) {
        toastWarning(tr('work.getNextEmpty'));
        return;
      }
      const reason = breakdownLabel(next.breakdown);
      toastSuccess([
        tr('work.getNextClaimed', [next.taskName ?? tr('common.task')]),
        next.urgencyScore != null
          ? tr('sla.urgencyLabel', [next.urgencyScore]) : null,
        reason ? `${tr('sla.urgencyWhy')}: ${reason}` : null,
      ].filter(Boolean).join(' · '));
      setSection('tasks');
      window.location.hash = taskHash('open', next.taskId);
    } catch {
      toastError(tr('work.getNextFailed'));
    } finally {
      setGettingNext(false);
    }
  }, [identity]);

  // Detail thật đã tải: đồng bộ mọi bề mặt đang giữ object task
  // (detail + grid tóm tắt, card ghim đầu list, hàng list) để
  // placeholder deep-link không ghi sai assignee/thiếu trường
  // (regression runtime-2/ui-2/adv-1). Guard changed tránh loop.
  const syncTaskDetail = useCallback((merged: WorkTask) => {
    const sync = (current: WorkTask | null) => (
      current && current.taskId === merged.taskId
        && taskSummaryChanged(current, merged)
        ? { ...current, ...merged, sla: current.sla ?? merged.sla }
        : current);
    setDetailTask(sync);
    setExtraTask(sync);
    setTasks((list) => list.map((t) => sync(t) ?? t));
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

  // Search with 0 results: detail returns to the empty state,
  // never keeps the previous item actionable (wave1b ui-2).
  useEffect(() => {
    if (section === 'tasks' && taskDebouncedSearch && !loadingTasks
        && tasks.length === 0) {
      setDetailTask(null);
      setExtraTask(null);
      setPinnedKey(null);
    }
  }, [section, taskDebouncedSearch, loadingTasks, tasks.length]);
  useEffect(() => {
    if (section === 'work' && workDebouncedSearch && !loadingInstances
        && workInstances.length === 0) {
      setSelectedWorkKey(null);
      setSelectedCaseView(null);
      setSelectedProcess(null);
      setExtraWorkItem(null);
      setPinnedKey(null);
    }
  }, [section, workDebouncedSearch, loadingInstances,
    workInstances.length]);

  // Deep-link #/tasks/<filter>[/<taskId>]: mở đúng filter/task khi
  // vào trang (lạnh) và khi hash đổi lúc app đang mở (ấm — dán
  // link, back/forward; regression runtime-1). Đồng bộ hash khi
  // đổi filter/lựa chọn trong Tasks dùng replaceState nên không
  // kích hoạt hashchange, không vòng lặp.
  const applyTaskLink = useCallback((
    link: { filter: TaskFilter; taskId: string | null },
  ) => {
    // Hash trỏ đúng lựa chọn hiện tại: giữ nguyên detail đã tải.
    if (link.taskId && link.taskId === detailTask?.taskId
        && link.filter === taskFilter) {
      setSection('tasks');
      return;
    }
    setSection('tasks');
    setTaskFilter(link.filter);
    setTaskAutoSuppressed(false);
    if (link.taskId) {
      const task: WorkTask = {
        taskId: link.taskId, name: tr('common.task'),
        candidateUsers: [], candidateGroups: [],
      };
      setExtraTask(task);
      setDetailTask(task);
      setPinnedKey(`Task-${task.taskId}`);
      setForceTaskSelection(false);
    } else {
      // Link chỉ có filter: ngữ cảnh list mới, bỏ ghim/placeholder
      // của filter cũ và auto-select mục đầu như deep-link lạnh.
      setExtraTask(null);
      setPinnedKey(null);
      setForceTaskSelection(true);
    }
  }, [detailTask?.taskId, taskFilter]);
  const initialTaskAppliedRef = useRef(false);
  useEffect(() => {
    if (initialTaskAppliedRef.current || !initialTaskLink?.taskId) return;
    initialTaskAppliedRef.current = true;
    applyTaskLink(initialTaskLink);
  }, [initialTaskLink, applyTaskLink]);
  useEffect(() => {
    const onHashChange = () => {
      const link = parseTaskHash(window.location.hash);
      if (link) applyTaskLink(link);
    };
    window.addEventListener('hashchange', onHashChange);
    return () => window.removeEventListener('hashchange', onHashChange);
  }, [applyTaskLink]);
  useEffect(() => {
    if (section !== 'tasks') return;
    const hash = taskHash(taskFilter, detailTask?.taskId);
    if (window.location.hash !== hash) {
      window.history.replaceState(null, '', hash);
    }
  }, [section, taskFilter, detailTask?.taskId]);

  // Keep the selected row visible in its list (e.g. right after
  // claim switches filter and the row is pinned at the top).
  useEffect(() => {
    if (section !== 'tasks' || !detailTask) return;
    document.querySelector(
      `[data-task-id="${CSS.escape(detailTask.taskId)}"]`)
      ?.scrollIntoView({ block: 'nearest' });
  }, [section, detailTask, visibleTasks]);
  useEffect(() => {
    if (section !== 'work' || !selectedWorkKey) return;
    document.querySelector(
      `[data-work-key="${CSS.escape(selectedWorkKey)}"]`)
      ?.scrollIntoView({ block: 'nearest' });
  }, [section, selectedWorkKey, visibleWorkItems]);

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
      if (body.resolved === true && body.completed === false) {
        // Delegatee resolved back to the owner: task stays open.
        toastSuccess(tr('work.resolvedToOwner'));
        void refreshTasks();
        void refreshInstances();
        return;
      }
      toastSuccess(tr('work.completedTask')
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
        } else {
          // Giữ nguyên từ khoá lọc sau complete (wave1b ui-6):
          // hết kết quả trong tập lọc thì empty state cạnh ô tìm
          // kiếm có nút Xoá tìm kiếm, không tự nhảy ngữ cảnh.
          setForceTaskSelection(true);
        }
      });
      void refreshInstances();
    }
    if (result.kind === 'processScope' || result.kind === 'caseScope') {
      toastSuccess(tr('work.taskUpdated'));
      void refreshInstances();
      void refreshTasks();
    }
  }, [detailTask, listSearch, refreshInstances, refreshTasks]);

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
        caseInstanceId: instanceId, caseDefinitionKey: definitionKey, name,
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

  // Roving tabindex in the card list: Tab enters once, arrows move
  // between cards, Enter/Space opens (button semantics kept).
  const onCardKeyDown = (event: React.KeyboardEvent<HTMLElement>) => {
    if (event.key !== 'ArrowDown' && event.key !== 'ArrowUp') return;
    event.preventDefault();
    const cards = [...document.querySelectorAll<HTMLElement>(
      '.work-listcards .work-listcard')];
    const index = cards.indexOf(event.currentTarget);
    const next = cards[index + (event.key === 'ArrowDown' ? 1 : -1)];
    next?.focus();
    next?.scrollIntoView({ block: 'nearest' });
  };
  const scrollDetailIntoView = () => {
    if (window.innerWidth <= 900) {
      window.setTimeout(() => document.querySelector(
        '.work-detailcol')?.scrollIntoView({ block: 'start' }), 60);
    }
  };

  const listLoading = section === 'tasks' ? loadingTasks : loadingInstances;
  const listEmpty = section === 'tasks'
    ? visibleTasks.length === 0 : visibleWorkItems.length === 0;
  // Search-no-results: cột list (cạnh ô tìm kiếm) là nơi duy nhất
  // hiện empty state + Xoá tìm kiếm; panel detail chỉ giữ
  // placeholder yên tĩnh, không lặp thông điệp/hành động
  // (sổ tay §2 không bề mặt trùng lặp; NN/g: một message + một
  // hành động cho mỗi trạng thái trống).
  const searchEmptyDetail = (
    <div className="work-empty-state work-empty-quiet" role="status">
      <InboxOutlined aria-hidden className="work-empty-icon" />
      <p className="muted">{tr('work.searchEmptyDetail')}</p>
    </div>
  );

  return (
    <WorkspaceAppWork
      identity={identity}
      locale={locale}
      route={pageRoute}
      onNavigate={navigateHash}
      fullScreen={ordinaryUser}
    >
    <div className="work-shell" data-region="work.shell">
      {/* Sidebar: desktop cột dọc, mobile một hàng cuộn ngang —
          TabScrollCue cho cue bóng mép CÓ ĐIỀU KIỆN theo scroll thật
          ở mobile (CSS round4 tắt cue + trả cuộn dọc ở desktop). */}
      {/* Tạo mới nằm NGOÀI vùng cuộn ngang của nav: mobile strip cuộn
          dưới nút sticky cũ (đè tab Work/Việc), nay nút cố định một
          cột riêng, nav cuộn trong phần còn lại — không chồng lấn. */}
      <div className="work-sidebar-wrap">
        {canCreate && (
        <Btn variant="secondary" className="work-create"
          onClick={() => setCreateOpen(true)}>
          <PlusOutlined aria-hidden /> {tr('work.createNew')}
        </Btn>
        )}
      <TabScrollCue className="work-sidebar" label={tr('common.work')}>
        {(searchTypes.length > 0 || canWrite) && (
        <div className="work-sidebar-searchrow">
          {searchTypes.length > 0 && (
          <Btn variant="ghost" className="work-nav"
            onClick={() => setSearchOpen(true)}>
            <SearchOutlined aria-hidden /> {tr('form.search')}
            <kbd className="work-nav-kbd">{tr('common.ctrlK')}</kbd>
          </Btn>
          )}
          {canWrite && (
          <WorkActions identity={identity} locale={locale} labeled
            excludeKeys={['createLoanCaseAction']}
            onExecuted={() => { void refreshInstances(); void refreshTasks(); }} />
          )}
        </div>
        )}
        {!ordinaryUser && (
        <Btn variant="ghost"
          className={`work-nav${section === 'home' ? ' active' : ''}`}
          onClick={() => { setPinnedKey(null); setSection('home'); }}>
          <HomeOutlined aria-hidden /> {tr('common.home')}
        </Btn>)}
        {ordinaryUser && apps.length > 0 && (
          <>
            <div className="work-nav-group">
              {tr('work.apps')} · {apps.length}
            </div>
            {apps.length > 8 && (
            <div className="work-app-search">
              <TextField type="search" size="sm"
                placeholder={tr('work.appsSearch')}
                aria-label={tr('work.appsSearch')} value={appSearch}
                onChange={(e) => setAppSearch(e.target.value)} />
            </div>
            )}
            <ScrollCue className="work-app-list"
              total={apps.filter((a) => a.appName.toLowerCase()
                .includes(appSearch.toLowerCase())).length}
              label={tr('work.apps')}>
              <div>
                {apps
                  .filter((a) => a.appName.toLowerCase()
                    .includes(appSearch.toLowerCase()))
                  .map((app) => {
                    // R106/R107: menu app hiện ngay trong Work, tách
                    // khỏi section hệ thống Work/Task; nhóm menu giữ
                    // header nhóm, ẩn mục ngoài accessGroups của user,
                    // Form/Report legacy vẫn render kèm badge cũ.
                    const myGroups = new Set(identity.groups.split(',')
                      .map((g) => g.trim()).filter(Boolean));
                    const navItems: Array<{key:string;label:string;kind:string;targetKey?:string;path?:string;group?:string}> = [];
                    const walk = (nodes: unknown[], group?: string) => nodes.forEach((raw) => {
                      const n = raw as {type?:string;label?:{vi?:string;en?:string};targetKind?:string;targetKey?:string;path?:string;hidden?:boolean;accessGroups?:string[];accessPermissions?:string[];children?:unknown[]};
                      const label = (locale === 'en' ? n.label?.en : n.label?.vi) || n.label?.vi || n.targetKey || 'Menu';
                      // R109 khớp backend canSeeShellAccess: cả
                      // accessGroups lẫn accessPermissions; node cha
                      // hidden/không quyền chặn cả cây con (trước đây
                      // con của menu ẩn vẫn lọt vào Work sidebar).
                      const okList = (list?: string[]) => !list?.length
                        || list.some((g) => myGroups.has(g));
                      const allowed = !n.hidden && !(ordinaryUser && (n.targetKind==='caseList'||n.targetKind==='taskList')) && okList(n.accessGroups)
                        && okList(n.accessPermissions);
                      if (!allowed) return;
                      if (n.type === 'item') navItems.push({
                        key: `${n.targetKind}/${n.targetKey ?? n.path ?? navItems.length}`,
                        label,
                        kind: n.targetKind ?? 'page', targetKey: n.targetKey, path: n.path, group,
                      });
                      if (Array.isArray(n.children)) {
                        walk(n.children, (n.type === 'menu' || n.type === 'submenu') ? label : group);
                      }
                    });
                    walk(((app.layout as {shell?:{navigation?:unknown[]}})?.shell?.navigation) ?? []);
                    const items = navItems.length ? navItems : app.pages.map((pg) => ({
                      key: pg.pageKey, label: (typeof pg.label === 'string' ? pg.label : (locale === 'en' ? pg.label.en : pg.label.vi)) || pg.pageKey,
                      kind: 'page', targetKey: pg.pageKey, path: pg.urlSegment,
                    }));
                    return (
                    <div key={app.appKey}>
                    <Btn variant="ghost"
                      className="work-nav" title={app.appName}
                      onClick={() => {
                        const pg = app.pages[0];
                        if (pg) navigateHash(
                          pageHash(app.urlSegment, pg.urlSegment));
                      }}>
                      <AppstoreOutlined aria-hidden />
                      <span>{app.appName}</span>
                    </Btn>
                    {items.map((item, itemIndex) => (
                      <span key={item.key} style={{ display: 'contents' }}>
                      {'group' in item && item.group
                        && item.group !== (items[itemIndex - 1] as {group?:string} | undefined)?.group && (
                        <div className="work-nav-group work-app-menu-group"
                          style={{ paddingLeft: 34, fontSize: 10.5 }}>
                          {item.group}
                        </div>
                      )}
                      <Btn variant="ghost"
                        className="work-nav work-app-menu-item"
                        aria-current={pageRoute
                          && pageRoute.appUrl === app.urlSegment
                          && (item.path === pageRoute.pageUrl
                            || app.pages.find((x) =>
                              x.pageKey === item.targetKey)
                              ?.urlSegment === pageRoute.pageUrl)
                          ? 'page' : undefined}
                        style={{ paddingLeft: 34, fontSize: 12.5 }}
                        onClick={() => {
                          const pg = app.pages.find((x) => x.pageKey === item.targetKey || x.urlSegment === item.path) ?? app.pages[0];
                          if (!pg) return;
                          if (item.kind === 'form' || item.kind === 'report') {
                            sessionStorage.setItem('waPendingDestination', JSON.stringify({
                              appUrl: app.urlSegment, targetKind: item.kind,
                              targetKey: item.targetKey, label: item.label,
                            }));
                          }
                          navigateHash(pageHash(app.urlSegment, pg.urlSegment));
                        }}>
                        <span>{item.label}</span>
                        <span className="muted" style={{ marginLeft: 6, fontSize: 10.5 }}
                          title={item.kind === 'form' || item.kind === 'report'
                            ? (locale === 'en'
                              ? 'Legacy menu item — open from a Page action'
                              : 'Mục menu kiểu cũ — nên mở bằng hành động từ Trang')
                            : undefined}>
                          {item.kind === 'form'
                            ? `Form · ${locale === 'en' ? 'legacy' : 'cũ'}`
                            : item.kind === 'report'
                              ? `Report · ${locale === 'en' ? 'legacy' : 'cũ'}`
                              : item.kind === 'caseList' || item.kind === 'taskList'
                                ? (locale === 'en' ? 'System' : 'Hệ thống')
                                : 'Page'}
                        </span>
                      </Btn>
                      </span>
                    ))}
                    </div>
                    );
                  })}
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
        {!ordinaryUser && (<>
        <div className="work-nav-group">{tr('work.general')}</div>
        {([['work', <InboxOutlined aria-hidden />, 'Work'],
           ['tasks', <CheckSquareOutlined aria-hidden />, tr('work.taskLabel')],
           ['reports', <BarChartOutlined aria-hidden />, tr('reports.reports')],
           ['dashboards', <DashboardOutlined aria-hidden />, tr('dashboards.dashboards')],
           ['documents', <FolderOutlined aria-hidden />, tr('common.documents')]] as const)
          .filter(([key]) => workSections.includes(key))
          .map(([key, icon, label]) => (
            <Btn variant="ghost" key={key}
              className={`work-nav${section === key ? ' active' : ''}`}
              onClick={() => { setPinnedKey(null); setSection(key); }}>
              {icon} {label}
            </Btn>
          ))}
        </>)}
      </TabScrollCue>
      </div>
      <div className="work-main">
        {canCreate && (
        <CreateNewModal identity={identity} locale={locale} open={createOpen}
          apps={apps} handlers={handlers}
          onClose={() => setCreateOpen(false)}
          onOpenApp={(appUrl, pageUrl) => navigateHash(pageHash(appUrl, pageUrl))}
          onStarted={handleStarted}
          onCreatedTask={(task) => {
            setTaskFilter(task.assignee === identity.user
              ? 'mine' : 'open');
            setExtraTask(task);
            setDetailTask(task);
            setPinnedKey(`Task-${task.taskId}`);
            setForceTaskSelection(false);
            setTaskAutoSuppressed(false);
            setSection('tasks');
            void refreshTasks();
          }} />
        )}
        {section === 'dashboards' && workSections.includes('dashboards') && <DashboardsPanel identity={identity} />}
        {section === 'documents' && workSections.includes('documents') && (
          <DocumentsPanel identity={identity} refreshNonce={filesNonce}
            openItem={pendingDocument ?? pendingAuditDocument}
            onOpenItemConsumed={() => {
              onPendingDocumentConsumed?.();
              setPendingAuditDocument(null);
            }} />
        )}
        {section === 'reports' && workSections.includes('reports') && (
          <ReportsPanel identity={identity} onOpenItem={openSearchItem} />
        )}
        {searchTypes.length > 0 && (
        <GlobalSearch identity={identity} open={searchOpen}
          onClose={() => setSearchOpen(false)} onOpenItem={openSearchItem} />
        )}
        {section === 'home' && workSections.includes('home') && (
          <section className="card" style={{ marginBottom: 16 }}>
            <div className="row" style={{ justifyContent: 'space-between' }}>
              <h2>{tr('common.home')}</h2>
              <NotificationInbox identity={identity} />
            </div>
            <div className="work-report-grid">
              {workSections.includes('tasks') && (
              <Btn variant="ghost" className="work-report-card"
                onClick={() => setSection('tasks')}>
                <CheckSquareOutlined aria-hidden /><span>{tr('work.taskLabel')}</span>
                <strong>{(taskTotalCounts ?? taskCounts)?.open ?? tasks.length}</strong>
              </Btn>
              )}
              {workSections.includes('tasks') && (
              <Btn variant="ghost" className="work-report-card"
                onClick={() => {
                  setTaskFilter('mine');
                  setSection('tasks');
                }}>
                <UserOutlined aria-hidden /><span>{tr('common.forMe')}</span>
                <strong>{(taskTotalCounts ?? taskCounts)?.mine ?? '…'}</strong>
              </Btn>
              )}
              {workSections.includes('work') && (
              <Btn variant="ghost" className="work-report-card"
                onClick={() => setSection('work')}>
                <ApartmentOutlined aria-hidden /><span>{tr('common.case')}</span>
                <strong>{instanceCounts?.case ?? '…'}</strong>
              </Btn>
              )}
              {workSections.includes('work') && (
              <Btn variant="ghost" className="work-report-card"
                onClick={() => setSection('work')}>
                <RocketOutlined aria-hidden /><span>{tr('common.process')}</span>
                <strong>{instanceCounts?.process ?? '…'}</strong>
              </Btn>
              )}
            </div>
          </section>
        )}
        {((section === 'work' && workSections.includes('work'))
          || (section === 'tasks' && workSections.includes('tasks'))) && (
        <div className="work-columns">
          <div className="work-listcol" data-region="work.list">
            <div className="work-list-search">
              <TextField type="search"
                placeholder={tr(section === 'tasks'
                  ? 'work.searchTasks' : 'work.searchWork')}
                aria-label={tr(section === 'tasks'
                  ? 'work.searchTasks' : 'work.searchWork')}
                value={listSearch}
                onChange={(e) => setListSearch(e.target.value)} />
            </div>
            {section === 'work' && (
            <TabScrollCue className="work-list-filters">
              {([['mine', tr('common.forMe')],
                 ['open', tr('common.open')],
                 ['completed', tr('common.completed')],
                 ['all', tr('common.all')]] as const).map(
                ([value, label]) => (
                <Chip key={value} aria-label={label}
                  className={workFilter === value ? 'active' : undefined}
                  active={workFilter === value}
                  onClick={() => setWorkFilter(value)}>
                  {/* Cùng pattern chip+count như Tasks (wave1b ui-3). */}
                  {workFilter === value && (
                    <CanonicalIcon action="check" />)}
                  {label}{instanceFilterCounts
                    ? <span className="work-chip-count">
                        ({instanceFilterCounts[value]})</span> : ''}
                </Chip>
              ))}
            </TabScrollCue>
            )}
            {section === 'tasks' && (
            <TabScrollCue className="work-list-filters">
              {TASK_FILTERS.map((filter) => (
                <Chip key={filter.value} aria-label={filter.label}
                  className={taskFilter === filter.value
                    ? 'active' : undefined}
                  active={taskFilter === filter.value}
                  onClick={() => changeTaskFilter(filter.value)}>
                  {taskFilter === filter.value && (
                    <CanonicalIcon action="check" />)}
                  {filter.label}{(taskTotalCounts ?? taskCounts)
                    ? <span className="work-chip-count">
                        ({(taskTotalCounts ?? taskCounts)?.[filter.value] ?? 0})
                      </span> : ''}
                </Chip>
              ))}
            </TabScrollCue>
            )}
            <div className="work-list-sortrow">
              <SelectField value={listSort}
                onChange={(e) => setListSort(e.target.value)}
                className="work-sort-field"
                controlClassName="work-list-sort"
                aria-label={tr('common.sort')} title={tr('common.sort')}>
                <option value="default">{tr('work.sortByDefault')}</option>
                <option value="newest">{tr('work.sortByNewest')}</option>
                <option value="oldest">{tr('work.sortByOldest')}</option>
                <option value="name">{tr('work.sortByName')}</option>
                {slaAllowed && <option value="slaDue">{tr('work.sortBySLADue')}</option>}
                {slaAllowed && <option value="urgency">{tr('work.sortByUrgency')}</option>}
              </SelectField>
              {section === 'tasks' && canWrite && (
                <Btn variant="secondary" className="work-get-next"
                  disabled={gettingNext} aria-label={tr('work.getNext')}
                  title={tr('work.getNext')}
                  onClick={() => void getNextWork()}>
                  <span>{tr('work.getNextShort')}</span>
                  <ArrowRightOutlined aria-hidden />
                </Btn>
              )}
              {slaAllowed && (
              <SelectField value={slaFilter}
                onChange={(e) => setSlaFilter(e.target.value as SlaStatusFilter)}
                className="work-sla-field"
                controlClassName="work-list-sort work-sla-filter"
                aria-label={tr('work.filterSLA')} title={tr('work.filterSLA')}>
                {SLA_FILTER_OPTIONS.map((o) => (
                  <option key={o.value} value={o.value}>{o.label}</option>
                ))}
              </SelectField>
              )}
              <DsIconBtn label={tr('common.refresh')}
                icon={<CanonicalIcon action="refresh"
                  spin={loadingTasks || loadingInstances} />}
                dataIcon="refresh" className="work-refresh"
                onClick={() => { void refreshTasks(); void refreshInstances(); }} />
            </div>
            {taskError && section === 'tasks' && (
              <InlineError error={visibleTasks.length > 0
                  ? `${tr('work.staleData')} ${taskError}` : taskError}
                onRetry={() => void refreshTasks()}
                onDismiss={() => setTaskError(null)} />
            )}
            {instanceError && section === 'work' && (
              <InlineError error={visibleWorkItems.length > 0
                  ? `${tr('work.staleData')} ${instanceError}`
                  : instanceError}
                onRetry={() => void refreshInstances()}
                onDismiss={() => setInstanceError(null)} />
            )}
            <ScrollCue className="work-listcards"
              chip={!((section !== 'tasks'
                  && instanceTotal > WORK_PAGE_SIZE)
                || (section === 'tasks' && taskTotal > 20))}
              total={undefined}>
            <div className="work-listcards-inner">
              {listLoading && listEmpty && <EditorLoading centered />}
              {section === 'tasks'
                ? visibleTasks.map((t, cardIndex) => (
                    <Btn variant="ghost" key={t.taskId} data-row="work.task"
                      data-task-id={t.taskId}
                      tabIndex={detailTask?.taskId === t.taskId
                        || (!detailTask && cardIndex === 0) ? 0 : -1}
                      onKeyDown={onCardKeyDown}
                      className={`work-listcard${detailTask?.taskId === t.taskId ? ' active' : ''}`}
                      onClick={() => { selectTask(t); scrollDetailIntoView(); }}>
                      <strong className="work-card-title"
                        title={t.name}>{t.name}</strong>
                      {(t.rootName || t.parentName) && (
                        <span className="work-card-instance"
                          title={[t.rootName, t.parentName]
                            .filter(Boolean).join(' · ')}>
                          {[t.rootName,
                            t.parentName !== t.rootName
                              ? t.parentName : null]
                            .filter(Boolean).join(' · ')}
                        </span>
                      )}
                      <span>
                        <CalendarOutlined aria-hidden />
                        <span className="work-meta-text">
                          {formatDate(t.createTime)}
                          {isCompletedTask(t)
                            ? ` · ${t.state === 'abandoned'
                                ? tr('work.abandonedState')
                                : tr('common.completed')} ${formatDate(t.endTime)}`
                            : t.dueDate
                              ? ` · ${tr('work.due')} ${formatDate(t.dueDate)}`
                              : ` · ${tr('work.noDueDate')}`}
                        </span>
                      </span>
                      <span>
                        <span className={`task-badge task-badge-${taskBadge(t).toLowerCase()}`}>
                          {taskBadgeLabel(taskBadge(t))}
                        </span>
                        {!isCompletedTask(t) && (
                          <span className="work-meta-text">
                            · <UserOutlined aria-hidden />
                            {' '}{assigneeDisplayLabel(t, userOptions)}
                          </span>
                        )}
                      </span>
                      {slaAllowed && t.sla && <span><SlaChip sla={t.sla} /></span>}
                      {slaAllowed && t.urgency?.score != null && t.urgency.score > 0 && (
                        <span>
                          <span className={t.urgency.score >= 65
                            ? 'badge danger' : t.urgency.score >= 25
                              ? 'badge warning' : 'badge'}>
                            {tr('sla.urgencyLabel', [t.urgency.score])}
                          </span>
                          {breakdownLabel(t.urgency.breakdown) && (
                            <span className="muted">
                              {' '}· {tr('sla.urgencyWhy')}:{' '}
                              {breakdownLabel(t.urgency.breakdown)}
                            </span>
                          )}
                        </span>
                      )}
                    </Btn>))
                : pagedWorkItems.map((i, cardIndex) => (
                    <Btn variant="ghost" key={`${i.kind}-${i.id}`}
                      data-row="work.instance"
                      data-work-key={`${i.kind}-${i.id}`}
                      tabIndex={selectedWorkKey === `${i.kind}-${i.id}`
                        || (!selectedWorkKey && cardIndex === 0) ? 0 : -1}
                      onKeyDown={onCardKeyDown}
                      className={`work-listcard${selectedWorkKey === `${i.kind}-${i.id}` ? ' active' : ''}`}
                      onClick={() => { selectWorkItem(i); scrollDetailIntoView(); }}>
                      <strong className="work-card-title"
                        title={i.name}>{i.name}</strong>
                      <span>
                        <span className="badge">
                          {i.kind === 'Case'
                            ? <ApartmentOutlined aria-hidden />
                            : <RocketOutlined aria-hidden />}{' '}
                          {i.kind === 'Case'
                            ? tr('work.kindCase') : tr('work.kindProcess')}
                        </span>
                        <CalendarOutlined aria-hidden />
                        <span className="work-meta-text">
                          {formatDate(i.startTime)}
                          {i.endTime
                            ? ` · ${tr('common.completed')} ${formatDate(i.endTime)}`
                            : ''}
                          {i.businessKey ? (
                            <span title={tr('work.businessKey')}>
                              {` · ${i.businessKey}`}
                            </span>
                          ) : ''}
                        </span>
                      </span>
                      {slaAllowed && i.sla && <span><SlaChip sla={i.sla} /></span>}
                    </Btn>))}
              {/* Trống không tìm kiếm: panel chi tiết là nơi duy nhất
                  hiện câu hướng dẫn + hành động tiếp theo; cột list
                  chỉ giữ khung + số đếm (0) trên chip, không lặp câu.
                  Tìm kiếm không kết quả thì ngược lại: cột list cạnh
                  ô tìm kiếm sở hữu thông điệp + xoá tìm kiếm. */}
              {listEmpty && !listLoading && !listSearch
                && !(section === 'tasks' ? taskError : instanceError) && (
                <div className="work-empty-state" role="status">
                  {/* Work: panel detail sở hữu câu hướng dẫn duy
                      nhất; cột list chỉ icon yên tĩnh, không lặp
                      cùng câu (wave1 ui-6). Tasks: list giữ hint
                      theo filter, detail chỉ nhãn filter + hành
                      động, hai câu khác nhau. */}
                  {section === 'tasks'
                    ? <p className="muted">{emptyTaskHint(taskFilter)}</p>
                    : <InboxOutlined aria-hidden
                        className="work-empty-icon" />}
                </div>
              )}
              {listEmpty && !listLoading && listSearch
                && !(section === 'tasks' ? taskError : instanceError) && (
                <div className="work-empty-state" role="status">
                  <p className="muted">
                    {tr('work.noResultsFor', [listSearch])}
                  </p>
                    <>
                    <Btn variant="secondary"
                      onClick={() => setListSearch('')}>
                      {tr('work.clearSearch')}
                    </Btn>
                    {section === 'tasks' && taskCounts
                      && (taskCounts[taskFilter] ?? 0) === 0
                      && TASK_FILTERS.filter((f) =>
                        f.value !== taskFilter
                        && (taskCounts[f.value] ?? 0) > 0)
                        .slice(0, 1).map((f) => (
                        <Btn variant="secondary" key={f.value}
                         
                          onClick={() => changeTaskFilter(f.value)}>
                          {tr('work.resultsInFilter',
                            [f.label, taskCounts[f.value]])}
                        </Btn>
                      ))}
                    </>
                </div>
              )}
            </div>
            </ScrollCue>
            {((section !== 'tasks' && instanceTotal > WORK_PAGE_SIZE)
              || (section === 'tasks' && taskTotal > 20)) && (
            <div className="work-list-footer">
              {section !== 'tasks' ? (
                <>
                  {instanceTotal > WORK_PAGE_SIZE && (
                  <span className="muted">
                    {`${workPage * WORK_PAGE_SIZE + 1}–${Math.min(
                          instanceTotal,
                          workPage * WORK_PAGE_SIZE
                            + pagedWorkItems.length)}/${instanceTotal}`}
                  </span>)}
                  <Pager page={workPage} perPage={WORK_PAGE_SIZE}
                    total={instanceTotal} onPage={setWorkPage} />
                </>
              ) : (
                <>
                  {taskTotal > 20 && (
                  <span className="muted">
                    {`1–${Math.min(taskTotal, tasks.length)}/${taskTotal}`}
                  </span>)}
                  {tasks.length < taskTotal && (
                    <Btn variant="secondary"
                      disabled={loadingTasks}
                      onClick={() => void refreshTasks(tasks.length, true)}>
                      {tr('work.loadMore')} ({tasks.length}/{taskTotal})
                    </Btn>
                  )}
                </>
              )}
            </div>
            )}
          </div>
          <div className="work-detailcol" data-region="work.detail">
            <FileDownloadLinks identity={identity} files={uploadedFiles} />
            {section === 'work' && !selectedCaseView && !selectedProcess && (
              <section className="card work-empty-detail">
                {loadingInstances
                  ? <EditorLoading centered />
                  : workDetailEmptyVariant({
                      hasError: Boolean(instanceError),
                      listEmpty, listSearch,
                    }) === 'search' ? (
                    searchEmptyDetail
                  ) : workDetailEmptyVariant({
                      hasError: Boolean(instanceError),
                      listEmpty, listSearch,
                    }) === 'error' ? (
                    <div className="work-empty-state" role="status">
                      <InboxOutlined aria-hidden
                        className="work-empty-icon" />
                      <p><strong>{tr('work.loadFailedHint')}</strong></p>
                      <Btn variant="secondary"
                        onClick={() => void refreshInstances()}>
                        {tr('common.retry')}
                      </Btn>
                    </div>
                  ) : (
                    <div className="work-empty-state" role="status">
                      <InboxOutlined aria-hidden
                        className="work-empty-icon" />
                      <p><strong>{listEmpty
                        ? tr('work.noWorkHint')
                        : tr('work.selectWorkHint')}</strong></p>
                      {/* UI Gate 2026-12-24: không có app để mở thì
                          panel trống phải có CTA Tạo mới tại chỗ
                          (sidebar mobile nằm ngoài khung cuộn);
                          có app thì app là CTA, không lặp Tạo mới. */}
                      {listEmpty && canCreate && apps.length === 0 && (
                        <>
                          <p className="muted work-empty-hint">
                            {tr('work.noWorkDetailHint')}</p>
                          <Btn variant="primary"
                            className="work-empty-cta"
                            onClick={() => setCreateOpen(true)}>
                            <PlusOutlined aria-hidden />
                            {tr('work.createNew')}
                          </Btn>
                        </>
                      )}
                      {listEmpty && apps.length > 0 && (
                        <div className="work-empty-apps">
                          {apps.slice(0, 6).map((app) => (
                            <Btn variant="secondary" size="sm" key={app.appKey}
                             
                              title={app.appName}
                              onClick={() => {
                                const pg = app.pages[0];
                                if (pg) navigateHash(
                                  pageHash(app.urlSegment, pg.urlSegment));
                              }}>
                              <AppstoreOutlined aria-hidden /> {app.appName}
                            </Btn>
                          ))}
                        </div>
                      )}
                      {listSearch ? (
                        <Btn variant="secondary"
                          onClick={() => setListSearch('')}>
                          {tr('work.clearSearch')}
                        </Btn>
                      ) : listEmpty ? null : (
                        <Btn variant="secondary"
                          onClick={() => visibleWorkItems[0]
                            && selectWorkItem(visibleWorkItems[0])}>
                          {tr('work.selectFirst')}
                        </Btn>
                      )}
                    </div>
                  )}
              </section>
            )}
            {section === 'tasks' && !detailTask && (
              <section className="card work-empty-detail">
                {loadingTasks
                  ? <EditorLoading centered />
                  : workDetailEmptyVariant({
                      hasError: Boolean(taskError),
                      listEmpty, listSearch,
                    }) === 'search' ? (
                    searchEmptyDetail
                  ) : workDetailEmptyVariant({
                      hasError: Boolean(taskError),
                      listEmpty, listSearch,
                    }) === 'error' ? (
                    <div className="work-empty-state" role="status">
                      <InboxOutlined aria-hidden
                        className="work-empty-icon" />
                      <p><strong>{tr('work.loadFailedHint')}</strong></p>
                      <Btn variant="secondary"
                        onClick={() => void refreshTasks()}>
                        {tr('common.retry')}
                      </Btn>
                    </div>
                  ) : (
                    <div className="work-empty-state" role="status">
                      <InboxOutlined aria-hidden
                        className="work-empty-icon" />
                      <p><strong>{listEmpty
                        ? tr('work.noTasksDetailTitle')
                        : tr('work.selectTaskHint')}</strong></p>
                      {listEmpty && canCreate
                        && canCreateFromTaskEmpty(taskFilter) && (
                        <p className="muted work-empty-hint">
                          {tr('work.noTasksDetailHint')}</p>
                      )}
                      {/* Completed/Chưa giao trống: Tạo mới/app
                          không tạo mục thuộc filter này và trùng
                          nút sidebar — hành động tiếp theo là xem
                          việc đang sống (wave1 ui-1). */}
                      {/* UI Gate 2026-12-24: filter tạo được mà
                          không có app thì CTA Tạo mới tại chỗ;
                          có app thì app là CTA (không lặp). */}
                      {listEmpty && canCreate
                        && canCreateFromTaskEmpty(taskFilter)
                        && apps.length === 0 && (
                        <Btn variant="primary"
                          className="work-empty-cta"
                          onClick={() => setCreateOpen(true)}>
                          <PlusOutlined aria-hidden />
                          {tr('work.createNew')}
                        </Btn>
                      )}
                      {listEmpty && !listSearch
                        && !canCreateFromTaskEmpty(taskFilter) && (
                        <Btn variant="secondary"
                          onClick={() => changeTaskFilter(
                            taskFilter === 'completed' ? 'open' : 'mine')}>
                          {taskFilter === 'completed'
                            ? tr('work.viewOpenTasks')
                            : tr('work.viewMyTasks')}
                        </Btn>
                      )}
                      {listEmpty && canCreateFromTaskEmpty(taskFilter)
                        && apps.length > 0 && (
                        <div className="work-empty-apps">
                          {apps.slice(0, 6).map((app) => (
                            <Btn variant="secondary" size="sm" key={app.appKey}
                             
                              title={app.appName}
                              onClick={() => {
                                const pg = app.pages[0];
                                if (pg) navigateHash(
                                  pageHash(app.urlSegment, pg.urlSegment));
                              }}>
                              <AppstoreOutlined aria-hidden /> {app.appName}
                            </Btn>
                          ))}
                        </div>
                      )}
                      {listSearch ? (
                        <Btn variant="secondary"
                          onClick={() => setListSearch('')}>
                          {tr('work.clearSearch')}
                        </Btn>
                      ) : listEmpty ? null : (
                        <Btn variant="secondary"
                          onClick={() => visibleTasks[0]
                            && selectTask(visibleTasks[0])}>
                          {tr('work.selectFirst')}
                        </Btn>
                      )}
                    </div>
                  )}
              </section>
            )}
            {section === 'tasks' && detailTask && (
              <>
                <TaskDetailPanel identity={identity} task={detailTask}
                  hasForm={taskHasForm}
                  onDetailLoaded={syncTaskDetail}
                  onNotFound={(taskId) => {
                    // Link id không tồn tại/khác tenant: bỏ card +
                    // detail ma, toast sạch, auto-select việc thật
                    // đầu tiên trong filter (wave1b adv-1).
                    setExtraTask((extra) => (
                      extra?.taskId === taskId ? null : extra));
                    setDetailTask((current) => (
                      current?.taskId === taskId ? null : current));
                    setPinnedKey(null);
                    setTaskAutoSuppressed(false);
                    setForceTaskSelection(true);
                    toastWarning(tr('work.taskNotFoundLink'), 10);
                  }}
                  headerActions={(
                    <WorkActions identity={identity} locale={locale}
                      scopeType="task" scopeId={detailTask.taskId}
                      onExecuted={() => {
                        void refreshTasks();
                        void refreshInstances();
                      }} />
                  )}
                  getFormValues={() => formValuesRef.current}
                  onClaimed={() => {
                    // Nhận việc: giữ nguyên hàng đợi đang xem
                    // (Chưa giao vẫn là Chưa giao, wave1 ui-4);
                    // việc vừa nhận ở lại detail đang mở, list
                    // refresh bỏ nó khỏi hàng đợi.
                    // Cập nhật ngay detailTask + hàng list: tóm tắt
                    // "Chưa gắn form" đọc detailTask.assignee, header
                    // đọc detail refetch — thiếu dòng này hai chỗ
                    // lệch nhau (header olivia, tóm tắt Chưa giao).
                    const claimed = { ...detailTask,
                      assignee: identity.user };
                    setDetailTask(claimed);
                    setTasks((list) => list.map((t) => (
                      t.taskId === claimed.taskId ? claimed : t)));
                    setExtraTask(null);
                    setPinnedKey(`Task-${detailTask.taskId}`);
                    setTaskAutoSuppressed(false);
                    void refreshTasks();
                  }}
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
                      } else {
                        // Giữ search đang lọc (wave1b ui-6).
                        setForceTaskSelection(true);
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
                      onFormPresence={setTaskHasForm}
                      summary={[
                        ...(detailTask.assignee ? [{
                          label: tr('common.assignee'),
                          value: personLabel(detailTask.assignee, userOptions),
                        }] : []),
                        ...(detailTask.endTime ? [{
                          label: tr('common.completed'),
                          value: formatDate(detailTask.endTime),
                        }] : []),
                        ...(detailTask.owner
                            && detailTask.owner !== detailTask.assignee
                          ? [{ label: tr('work.owner').replace(/:$/, ''),
                              value: personLabel(detailTask.owner, userOptions) }] : []),
                        ...((detailTask.candidateUsers.length > 0
                            || detailTask.candidateGroups.length > 0)
                          ? [{ label: tr('work.candidate'),
                              value: [...detailTask.candidateUsers.map(
                                  (u) => personLabel(u, userOptions)),
                                ...detailTask.candidateGroups].join(', ') }]
                          : []),
                        ...(detailTask.rootName ? [{
                          label: tr('common.work'),
                          value: detailTask.rootName,
                        }] : []),
                        ...(detailTask.createTime ? [{
                          label: tr('work.createdAt'),
                          value: formatDate(detailTask.createTime),
                        }] : []),
                        ...(detailTask.description ? [{
                          label: tr('common.description'),
                          value: detailTask.description,
                        }] : []),
                      ]}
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
                {slaAllowed && <SlaDetail sla={selectedCaseView.sla} />}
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
                aria-label={tr('work.processDetail')}>
                <div className="row"
                  style={{ justifyContent: 'space-between', flexWrap: 'wrap' }}>
                  <h2 className="work-detail-title" title={selectedProcess.name}>{selectedProcess.name}</h2>
                  <WorkActions identity={identity} locale={locale}
                    scopeType="bpmn" scopeId={selectedProcess.id}
                    definitionKey={selectedProcess.definitionKey}
                    state={selectedProcess.status ?? undefined}
                    onExecuted={() => {
                      void refreshInstances();
                      void refreshTasks();
                    }} />
                  <DsIconBtn label={tr('common.close')}
                    icon={<CloseOutlined aria-hidden />} dataIcon="close"
                    onClick={closeWorkDetail} />
                </div>
                <div className="work-detail-meta">
                  <span className="badge">
                    <RocketOutlined aria-hidden /> {tr('work.kindProcess')}
                  </span>
                  {displayPersonName(selectedProcess.startedBy) !== '—' && (
                    <span className="work-meta-item"
                      title={tr('work.startedBy')}>
                      <UserOutlined aria-hidden />
                      {' '}{displayPersonName(selectedProcess.startedBy)}
                    </span>
                  )}
                  <span className="work-meta-item"
                    title={tr('common.started')}>
                    <CalendarOutlined aria-hidden />
                    {' '}{formatDate(selectedProcess.startTime)}
                  </span>
                  {selectedProcess.businessKey && (
                    <span className="work-meta-item">
                      {tr('work.businessKey')}:{' '}
                      {selectedProcess.businessKey}
                    </span>
                  )}
                </div>
                {selectedProcess.status === 'suspended' && (
                  <div className="work-detail-meta">
                    <span className="badge">{tr('work.stateSuspended')}</span>
                  </div>
                )}
                {slaAllowed && <SlaDetail sla={selectedProcess.sla} />}
                <Tabs className="work-detail-tabs" renderTabBar={cueTabBar}
                  locale={{ dropdownAriaLabel: tr('work.tabsMore') }}
                  more={tabsMoreProps(tr('work.tabsMore'))} items={[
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
