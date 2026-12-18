import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Identity } from '../api/types';
import { describeError, FormApiError, workApi } from '../formspike/api';
import {
  caseInstanceSubmitUrl,
  processInstanceSubmitUrl,
  SAMPLE_PROCESS_KEY,
  START_SAMPLE_CASE_URL,
  startSubmitUrl,
  taskSubmitUrl,
} from '../formspike/constants';
import { FormHandlers, SubmitResult } from '../formspike/env';
import {
  extractFileRefs,
  FileRef,
  FormProblem,
  isRecord,
  normalizeFormDefinition,
  normalizeRuntimeForm,
  normalizeScopeForm,
  normalizeWorkSla,
  WorkInstance,
  WorkTask,
} from '../formspike/normalize';
import { FormSchema, Locale } from '../formspike/schema';
import { AntdFormView } from './AntdFormView';
import { FileDownloadLinks } from './FileDownloadLinks';
import { FormProblems } from './FormProblems';
import { DocumentsPanel } from './documents/DocumentsPanel';
import type { DocumentItem } from '../formspike/api';
import {
  ApartmentOutlined, AppstoreOutlined, BarChartOutlined, CheckSquareOutlined,
  CloseOutlined, DashboardOutlined, DownOutlined, EyeOutlined, FolderOutlined, FormOutlined, HomeOutlined,
  InboxOutlined, MoreOutlined, PlayCircleOutlined, PlusOutlined,
  ReloadOutlined, RocketOutlined, SearchOutlined, TeamOutlined, UserOutlined,
} from '@ant-design/icons';
import { Dropdown, Input, Select, Tooltip } from 'antd';
import {
  readLatestStartedCase, rememberLatestStartedCase,
  type LatestStartedCase,
} from '../api/modeling';
import { CaseViewPanel } from './CaseViewPanel';
import { WorkActions } from './modeltypes/WorkActions';
import { TaskDetailPanel } from './TaskDetailPanel';
import { Segmented } from 'antd';
import { mergeLatestCase } from './caseViewLogic';
import { nextAutoSelection } from './workSelectionLogic';
import { Hint, IconBtn } from './ui';
import { WorkspaceAppWork } from './workspaceapp/WorkspaceAppWork';
import { DashboardsPanel } from './DashboardsPanel';
import { ReportsPanel } from './reports/ReportsPanel';
import { GlobalSearch } from './reports/GlobalSearch';
import type { SearchItem } from './reports/api';
import { parsePageHash } from './workspaceapp/logic';
import { WorkspaceAppRef, WorkspaceAppSummary, workspaceAppApi } from './workspaceapp/api';
import { pageHash } from './workspaceapp/logic';
import { SlaChip, SlaDetail } from './sla/SlaIndicator';
import {
  SLA_FILTER_OPTIONS, SlaStatusFilter, compareSlaDue, matchesSlaFilter,
} from './sla/slaIndicator';

// Work UI: deploy + start process mẫu qua start form, danh sách task thật
// (GET /api/work/tasks) kèm dueDate/SLA, mở form từ task; form scope theo
// process/case instance (GET /api/work/process-instances|case-instances,
// GET/POST /api/forms/process-instances/{id}|case-instances/{id}[/submit]),
// start case mẫu POST /api/work/sample-case/start và case view
// model-driven (GET /api/modeling/cases/{id}/view) chọn từ danh sách case.
// Case modeling start gần nhất (Design/Work) được chèn vào list nếu
// /api/work/case-instances chưa liệt kê — chỉ nhớ id/key/tenant ở
// trình duyệt này. Mọi lỗi API hiển thị rõ, không crash.

function formatDate(value?: string | null): string {
  if (!value) return '—';
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString('vi-VN');
}

function summarizeDeploy(body: Record<string, unknown>): string {
  const parts = ['key', 'processDefinitionKey', 'processDefinitionId', 'id', 'version', 'deploymentId']
    .filter((field) => body[field] !== undefined && body[field] !== null)
    .map((field) => `${field}=${String(body[field])}`);
  return parts.length > 0 ? parts.join(', ') : 'backend đã nhận deploy';
}

function extractProcessInstanceId(body: unknown): string | null {
  if (!isRecord(body)) return null;
  if (typeof body.processInstanceId === 'string') return body.processInstanceId;
  if (isRecord(body.processInstance) && typeof body.processInstance.id === 'string') {
    return body.processInstance.id;
  }
  return typeof body.id === 'string' ? body.id : null;
}

function extractCaseInstanceId(body: unknown): string | null {
  if (!isRecord(body)) return null;
  if (typeof body.caseInstanceId === 'string') return body.caseInstanceId;
  if (isRecord(body.caseInstance) && typeof body.caseInstance.id === 'string') {
    return body.caseInstance.id;
  }
  return typeof body.id === 'string' ? body.id : null;
}

export function WorkPanel({ identity, locale, pendingDocument = null,
  onPendingDocumentConsumed }: {
  identity: Identity; locale: Locale; onLocaleChange: (locale: Locale) => void;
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
  const [tasks, setTasks] = useState<WorkTask[]>([]);
  const [loadingTasks, setLoadingTasks] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  const [deploying, setDeploying] = useState(false);
  const [startSchema, setStartSchema] = useState<FormSchema | null>(null);
  const [startVariables, setStartVariables] = useState<Record<string, unknown>>({});
  const [startLoading, setStartLoading] = useState(false);
  const [startProblems, setStartProblems] = useState<FormProblem[]>([]);
  const [processInstanceId, setProcessInstanceId] = useState<string | null>(null);
  const [startNonce, setStartNonce] = useState(0);

  const [selectedTask, setSelectedTask] = useState<WorkTask | null>(null);
  const [taskSchema, setTaskSchema] = useState<FormSchema | null>(null);
  const [taskVariables, setTaskVariables] = useState<Record<string, unknown>>({});
  const [taskLoading, setTaskLoading] = useState(false);
  const [taskProblems, setTaskProblems] = useState<FormProblem[]>([]);

  const [processInstances, setProcessInstances] = useState<WorkInstance[]>([]);
  const [caseInstances, setCaseInstances] = useState<WorkInstance[]>([]);
  const [loadingInstances, setLoadingInstances] = useState(false);
  const [instanceError, setInstanceError] = useState<string | null>(null);
  const [startingCase, setStartingCase] = useState(false);
  const [latestCase, setLatestCase] = useState<LatestStartedCase | null>(null);
  const [selectedCaseView, setSelectedCaseView] = useState<WorkInstance | null>(null);

  useEffect(() => {
    setLatestCase(readLatestStartedCase(identity));
  }, [identity]);

  const displayedCaseInstances = mergeLatestCase(caseInstances, latestCase);

  const [scopeInstance, setScopeInstance] = useState<WorkInstance | null>(null);
  const [scopeSchema, setScopeSchema] = useState<FormSchema | null>(null);
  const [scopeVariables, setScopeVariables] = useState<Record<string, unknown>>({});
  const [scopeFormKey, setScopeFormKey] = useState<string | null>(null);
  // Instance không gắn scope form: empty state trung tính, không phải lỗi.
  const [scopeNoForm, setScopeNoForm] = useState(false);
  const [scopeLoading, setScopeLoading] = useState(false);
  const [scopeProblems, setScopeProblems] = useState<FormProblem[]>([]);
  const [scopeResult, setScopeResult] = useState<Record<string, unknown> | null>(null);

  const [uploadedFiles, setUploadedFiles] = useState<FileRef[]>([]);
  const [taskFilter, setTaskFilter] = useState('open');
  const [taskCounts, setTaskCounts] = useState<Record<string, number>>({});
  const [detailTask, setDetailTask] = useState<WorkTask | null>(null);
  const [claimingId, setClaimingId] = useState<string | null>(null);
  const [filesNonce, setFilesNonce] = useState(0);
  const [section, setSection] = useState<'home'|'work'|'tasks'|'reports'|'dashboards'|'documents'>('work');
  useEffect(() => {
    if (pendingDocument) setSection('documents');
  }, [pendingDocument]);
  const [listSearch, setListSearch] = useState('');
  const [listSort, setListSort] = useState('newest');
  const [slaFilter, setSlaFilter] = useState<SlaStatusFilter>('all');
  const [apps, setApps] = useState<WorkspaceAppSummary[]>([]);
  useEffect(() => { workspaceAppApi.list(identity).then((l) => setApps(l.apps)).catch(() => setApps([])); }, [identity]);
  // Tự chọn mục đầu tiên để cột phải không trống khi vào Work/Tasks.
  // User chủ động đóng detail thì suppressed cho tới khi đổi
  // filter/search/sort hoặc vào lại section.
  const [selectedWorkKey, setSelectedWorkKey] = useState<string | null>(null);
  const [workAutoSuppressed, setWorkAutoSuppressed] = useState(false);
  const [taskAutoSuppressed, setTaskAutoSuppressed] = useState(false);
  const [forceWorkSelection, setForceWorkSelection] = useState(true);
  const [forceTaskSelection, setForceTaskSelection] = useState(false);
  const [searchOpen, setSearchOpen] = useState(false);
  // Mở detail từ global search / reports: ghim lựa chọn (kể cả item ngoài
  // danh sách hiện tại) để auto-select không nhảy về mục đầu tiên.
  const [pinnedKey, setPinnedKey] = useState<string | null>(null);
  const [extraWorkItem, setExtraWorkItem] =
    useState<(WorkInstance & { kind: 'Case' | 'Process' }) | null>(null);
  const [extraTask, setExtraTask] = useState<WorkTask | null>(null);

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
      : String(b.createTime).localeCompare(String(a.createTime))),
  [tasks, extraTask, listSearch, listSort, slaFilter]);
  const visibleWorkItems = useMemo(() => [
    ...(extraWorkItem ? [extraWorkItem] : []),
    ...displayedCaseInstances.map((i) => ({ ...i, kind: 'Case' as const })),
    ...processInstances.map((i) => ({ ...i, kind: 'Process' as const })),
  ].filter((item, index, all) =>
      all.findIndex((o) => `${o.kind}-${o.id}` === `${item.kind}-${item.id}`) === index).filter((i) => `${i.name} ${i.definitionKey}`.toLowerCase()
      .includes(listSearch.toLowerCase()))
    .filter((i) => matchesSlaFilter(i.sla, slaFilter))
    .sort((a, b) => listSort === 'name' ? a.name.localeCompare(b.name)
      : listSort === 'slaDue' ? compareSlaDue(a.sla, b.sla)
        || String(b.startTime).localeCompare(String(a.startTime))
      : listSort === 'oldest' ? String(a.startTime).localeCompare(String(b.startTime))
      : String(b.startTime).localeCompare(String(a.startTime))),
  [displayedCaseInstances, processInstances, extraWorkItem, listSearch, listSort, slaFilter]);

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

  const refreshTasks = useCallback(async (clearErrorOnSuccess = true) => {
    setLoadingTasks(true);
    try {
      const body = await workApi.listTasksFiltered(identity, taskFilter);
      setTasks(Array.isArray(body.items)
        ? (body.items as WorkTask[]).map((t) => ({
          ...t, sla: normalizeWorkSla(t.sla),
        })) : []);
      setTaskCounts(isRecord(body.counts) ? body.counts as Record<string, number> : {});
      if (clearErrorOnSuccess) setError(null);
    } catch (loadError) {
      setError(`Task: ${describeError(loadError)}`);
    } finally {
      setLoadingTasks(false);
    }
  }, [identity, taskFilter]);

  useEffect(() => {
    void refreshTasks();
  }, [refreshTasks]);

  const claimTask = async (task: WorkTask) => {
    setClaimingId(task.taskId);
    setError(null);
    setNotice(null);
    try {
      await workApi.claimTask(identity, task.taskId);
      setNotice(`✓ Claim ${task.name} · ${identity.user}`);
      await refreshTasks(false);
    } catch (claimError) {
      // 409: task đã có assignee (người khác claim trước) — hiện rõ lỗi.
      setError(`Claim ${task.name}: ${describeError(claimError)}`);
      await refreshTasks(false);
    } finally {
      setClaimingId(null);
    }
  };

  const refreshInstances = useCallback(async () => {
    setLoadingInstances(true);
    const errors: string[] = [];
    try {
      setProcessInstances(await workApi.listProcessInstances(identity));
    } catch (loadError) {
      errors.push(`process instances: ${describeError(loadError)}`);
    }
    try {
      setCaseInstances(await workApi.listCaseInstances(identity));
    } catch (loadError) {
      errors.push(`case instances: ${describeError(loadError)}`);
    }
    setInstanceError(errors.length > 0 ? `Instance: ${errors.join('; ')}` : null);
    setLoadingInstances(false);
  }, [identity]);

  useEffect(() => {
    void refreshInstances();
  }, [refreshInstances]);

  const startSampleCase = async () => {
    setStartingCase(true);
    setError(null);
    setNotice(null);
    try {
      const body = await workApi.startSampleCase(identity);
      const caseInstanceId = extractCaseInstanceId(body);
      if (caseInstanceId) {
        const definitionKey = isRecord(body)
          && typeof body.caseDefinitionKey === 'string'
          ? body.caseDefinitionKey : undefined;
        setLatestCase(rememberLatestStartedCase(
          identity, { caseInstanceId, caseDefinitionKey: definitionKey }));
        setSelectedWorkKey(`Case-${caseInstanceId}`);
        setForceWorkSelection(false);
        setWorkAutoSuppressed(false);
        setSelectedCaseView({
          id: caseInstanceId,
          scopeType: 'case',
          definitionKey: definitionKey ?? '',
          name: definitionKey ?? caseInstanceId,
        });
      }
      setNotice('✓ Case mẫu đã bắt đầu');
      await refreshInstances();
      await refreshTasks(false);
    } catch (startError) {
      // Backend đặt tên endpoint khác thì lỗi hiện rõ tại đây để đối chiếu.
      setError(`Case mẫu POST ${START_SAMPLE_CASE_URL}: ` + describeError(startError));
    } finally {
      setStartingCase(false);
    }
  };

  const openScopeForm = async (instance: WorkInstance) => {
    setScopeInstance(instance);
    setScopeSchema(null);
    setScopeFormKey(null);
    setScopeNoForm(false);
    setScopeProblems([]);
    setScopeResult(null);
    setError(null);
    setScopeLoading(true);
    const label = instance.scopeType === 'process' ? 'Process' : 'Case';
    try {
      const payload = instance.scopeType === 'process'
        ? await workApi.getProcessInstanceForm(identity, instance.id)
        : await workApi.getCaseInstanceForm(identity, instance.id);
      const scope = normalizeScopeForm(payload);
      let schema = scope.schema;
      if (!schema && scope.formKey) {
        const definition = await workApi.getFormDefinition(identity, scope.formKey);
        schema = normalizeFormDefinition(definition, scope.formKey);
      }
      if (!schema) {
        // Backend mới: 200 formKey/definition null. Chưa gắn form là
        // trạng thái hợp lệ -> empty state trong panel, không banner đỏ.
        setScopeNoForm(true);
        setScopeVariables(scope.variables);
        return;
      }
      setScopeSchema(schema);
      setScopeVariables(scope.variables);
      setScopeFormKey(scope.formKey ?? schema.key);
      setUploadedFiles((current) => mergeFiles(current, extractFileRefs(scope.variables)));
    } catch (loadError) {
      // Backend cũ (chưa redeploy) còn trả 404 no-form: cùng empty state.
      if (loadError instanceof FormApiError
          && (loadError.errorCode === 'FORM_PROCESS_HAS_NO_FORM'
            || loadError.errorCode === 'FORM_CASE_HAS_NO_FORM')) {
        setScopeNoForm(true);
        return;
      }
      setError(`Form ${label.toLowerCase()} ${instance.name || instance.definitionKey}: ${describeError(loadError)}`);
    } finally {
      setScopeLoading(false);
    }
  };

  const loadStartForm = useCallback(async () => {
    setStartLoading(true);
    try {
      const payload = await workApi.getStartForm(identity, SAMPLE_PROCESS_KEY);
      const { schema, variables } = normalizeRuntimeForm(payload, SAMPLE_PROCESS_KEY);
      if (!schema) {
        setError(`Start form ${SAMPLE_PROCESS_KEY}: không có components[].`);
        return;
      }
      setStartSchema(schema);
      setStartVariables(variables);
      setStartProblems([]);
    } catch (loadError) {
      setError(`Start form: ${describeError(loadError)}`);
    } finally {
      setStartLoading(false);
    }
  }, [identity]);

  const deployAndStart = async () => {
    setDeploying(true);
    setError(null);
    setNotice(null);
    try {
      const body = await workApi.deploySampleProcess(identity);
      setNotice(`✓ ${SAMPLE_PROCESS_KEY} (${summarizeDeploy(body ?? {})})`);
      await loadStartForm();
      // Không xóa lỗi tải start form (nếu có) khi refresh task thành công.
      await refreshTasks(false);
    } catch (deployError) {
      setError(`Deploy ${SAMPLE_PROCESS_KEY}: ${describeError(deployError)}`);
    } finally {
      setDeploying(false);
    }
  };

  const openTask = async (task: WorkTask) => {
    setSelectedTask(task);
    setTaskSchema(null);
    setTaskProblems([]);
    setError(null);
    setTaskLoading(true);
    try {
      const payload = await workApi.getTaskForm(identity, task.taskId);
      const runtime = normalizeRuntimeForm(payload, task.formKey ?? undefined);
      let schema = runtime.schema;
      if (!schema && (runtime.formKey || task.formKey)) {
        const definition = await workApi.getFormDefinition(
          identity, runtime.formKey ?? task.formKey ?? '');
        schema = normalizeFormDefinition(definition, runtime.formKey ?? task.formKey ?? undefined);
      }
      if (!schema) {
        setError(`Task ${task.name}: chưa gắn form.`);
        return;
      }
      setTaskSchema(schema);
      setTaskVariables(runtime.variables);
      setUploadedFiles((current) => mergeFiles(current, extractFileRefs(runtime.variables)));
    } catch (loadError) {
      setError(`Form task ${task.name}: ${describeError(loadError)}`);
    } finally {
      setTaskLoading(false);
    }
  };

  const selectWorkItem = useCallback((item: WorkInstance & { kind: 'Case' | 'Process' }) => {
    setPinnedKey(null);
    setSelectedWorkKey(`${item.kind}-${item.id}`);
    setForceWorkSelection(false);
    setWorkAutoSuppressed(false);
    if (item.kind === 'Case') {
      setScopeInstance(null);
      setScopeSchema(null);
      setSelectedCaseView(item);
    } else {
      setSelectedCaseView(null);
      void openScopeForm(item);
    }
    // openScopeForm ổn định theo identity trong thực tế; tránh vòng lặp effect.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity]);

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
        setScopeInstance(null);
        setScopeSchema(null);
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

  const handleSubmit = useCallback((result: SubmitResult) => {
    if (result.kind === 'start') {
      if (result.ok) {
        const instanceId = extractProcessInstanceId(result.body);
        setProcessInstanceId(instanceId);
        setStartProblems([]);
        setNotice('✓ Process đã bắt đầu');
        setStartNonce((nonce) => nonce + 1);
        void refreshTasks();
      } else {
        setStartProblems(result.problems);
      }
    }
    if (result.kind === 'processScope' || result.kind === 'caseScope') {
      if (result.ok) {
        setScopeResult(isRecord(result.body) ? result.body : { result: result.body });
        setScopeProblems([]);
        setNotice('✓ Đã gửi form');
        void refreshInstances();
        void refreshTasks(false);
      } else {
        setScopeResult(null);
        setScopeProblems(result.problems);
      }
    }
    if (result.kind === 'task') {
      if (result.ok) {
        const body = isRecord(result.body) ? result.body : {};
        setNotice(`✓ Task${selectedTask ? ` ${selectedTask.name}` : ''}`
          + `${body.outcome ? ` · ${String(body.outcome)}` : ''}`);
        setTaskProblems([]);
        setSelectedTask(null);
        setTaskSchema(null);
        void refreshTasks();
      } else {
        setTaskProblems(result.problems);
      }
    }
  }, [refreshInstances, refreshTasks, scopeInstance, selectedTask]);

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
    const instance: WorkInstance & { kind: 'Case' | 'Process' } = {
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
      setScopeInstance(null);
      setScopeSchema(null);
      setSelectedCaseView(instance);
    } else {
      setSelectedCaseView(null);
      void openScopeForm(instance);
    }
    // openScopeForm ổn định theo identity trong thực tế.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity]);

  const handlers: FormHandlers = {
    onSubmit: handleSubmit,
    onUpload: (file) => {
      setUploadedFiles((current) => mergeFiles(current, [file]));
      setFilesNonce((nonce) => nonce + 1);
    },
    onApiError: (message) => setError(message),
    // taskList/processList/caseList trong form bấm Mở -> mở form thật
    // tại đây (task form / scope form) như danh sách Work bên dưới.
    onOpenWorkItem: (item) => {
      if (item.kind === 'task') {
        const task = tasks.find((t) => t.taskId === item.id) ?? {
          taskId: item.id,
          name: typeof item.row?.name === 'string' ? item.row.name : item.id,
          candidateUsers: [],
          candidateGroups: [],
        };
        void openTask(task);
      } else {
        void openScopeForm({
          id: item.id,
          scopeType: item.kind,
          definitionKey: '',
          name: typeof item.row?.name === 'string' ? item.row.name : item.id,
        });
      }
    },
  };

  return (
    <WorkspaceAppWork
      identity={identity}
      locale={locale}
      route={pageRoute}
      onNavigate={navigateHash}
    >
    <div className="work-shell">
      <aside className="work-sidebar" aria-label="Work">
        <Dropdown trigger={['click']} placement="bottomLeft" menu={{ items: [
          { key: 'case', icon: <PlayCircleOutlined />, label: startingCase ? 'Case…' : 'Case mẫu', disabled: startingCase },
          { key: 'process', icon: <RocketOutlined />, label: 'Process mẫu', disabled: deploying },
          { key: 'start-form', icon: <FormOutlined />, label: 'Start form', disabled: startLoading },
        ], onClick: ({ key }) => { setSection('work');
          if (key === 'case') void startSampleCase();
          if (key === 'process') void deployAndStart();
          if (key === 'start-form') void loadStartForm(); } }}>
          <button type="button" className="btn work-create"><PlusOutlined aria-hidden /> Create New</button>
        </Dropdown>
        <button type="button" className="work-nav" onClick={() => setSearchOpen(true)}>
          <SearchOutlined aria-hidden /> Search <kbd className="work-nav-kbd">Ctrl K</kbd>
        </button>
        <button type="button" className={`work-nav${section === 'home' ? ' active' : ''}`} onClick={() => { setPinnedKey(null); setSection('home'); }}><HomeOutlined aria-hidden /> Home</button>
        {apps.length > 0 && <div className="work-nav-group">APPS</div>}
        {apps.map((app) => (
          <button key={app.appKey} type="button" className="work-nav"
            onClick={() => { const pg = app.pages[0]; if (pg) navigateHash(pageHash(app.urlSegment, pg.urlSegment)); }}>
            <AppstoreOutlined aria-hidden /> {app.appName}
          </button>
        ))}
        <div className="work-nav-group">GENERAL</div>
        {([['work', <InboxOutlined aria-hidden />, 'Work'],
           ['tasks', <CheckSquareOutlined aria-hidden />, 'Tasks'],
           ['reports', <BarChartOutlined aria-hidden />, 'Reports'],
           ['dashboards', <DashboardOutlined aria-hidden />, 'Dashboards'],
           ['documents', <FolderOutlined aria-hidden />, 'Documents']] as const).map(([key, icon, label]) => (
          <button key={key} type="button" className={`work-nav${section === key ? ' active' : ''}`}
            onClick={() => { setPinnedKey(null); setSection(key); }}>{icon} {label}</button>
        ))}
      </aside>
      <div className="work-main">
      {section === 'dashboards' && <DashboardsPanel identity={identity} />}
      {section === 'documents' && (
        <DocumentsPanel identity={identity} refreshNonce={filesNonce}
          openItem={pendingDocument}
          onOpenItemConsumed={onPendingDocumentConsumed} />
      )}
      {section === 'reports' && (
        <ReportsPanel identity={identity} onOpenItem={openSearchItem} />
      )}
      <GlobalSearch identity={identity} open={searchOpen}
        onClose={() => setSearchOpen(false)} onOpenItem={openSearchItem} />
      {section === 'home' && (
        <section className="card" style={{ marginBottom: 16 }}>
          <h2>Home</h2>
          <div className="work-report-grid">
            <button type="button" className="work-report-card" onClick={() => setSection('tasks')}><CheckSquareOutlined aria-hidden /><span>Tasks</span><strong>{taskCounts.open ?? tasks.length}</strong></button>
            <button type="button" className="work-report-card" onClick={() => setSection('work')}><InboxOutlined aria-hidden /><span>Case</span><strong>{displayedCaseInstances.length}</strong></button>
            <button type="button" className="work-report-card" onClick={() => setSection('work')}><RocketOutlined aria-hidden /><span>Process</span><strong>{processInstances.length}</strong></button>
          </div>
        </section>
      )}
      {(section === 'work' || section === 'home') && (
      <section className="card" style={{ marginBottom: 16 }}>
        <div className="row" style={{ justifyContent: 'space-between' }}>
          <h2 style={{ margin: 0 }}>Work</h2>
        </div>
        <div className="row">
          <Tooltip title="Deploy + start process mẫu">
            <button type="button" className="btn" disabled={deploying || startLoading}
              aria-label="Deploy + start process mẫu"
              onClick={() => void deployAndStart()}>
              <RocketOutlined aria-hidden /> {deploying ? 'Deploy…' : 'Process mẫu'}
            </button>
          </Tooltip>
          <Dropdown trigger={['click']} placement="bottomLeft" menu={{
            items: [
              { key: 'start-form', icon: <PlayCircleOutlined />,
                label: 'Start form', disabled: startLoading },
              { key: 'case', icon: <PlayCircleOutlined />,
                label: startingCase ? 'Case…' : 'Case mẫu', disabled: startingCase },
              { type: 'divider' },
              { key: 'tasks', icon: <ReloadOutlined spin={loadingTasks} />,
                label: 'Tải lại task', disabled: loadingTasks },
              { key: 'instances', icon: <ReloadOutlined spin={loadingInstances} />,
                label: 'Tải lại instance', disabled: loadingInstances },
            ],
            onClick: ({ key }) => {
              if (key === 'start-form') void loadStartForm();
              if (key === 'case') void startSampleCase();
              if (key === 'tasks') void refreshTasks();
              if (key === 'instances') void refreshInstances();
            },
          }}>
            <button type="button" className="icon-btn" aria-label="Hành động khác"
              title="Hành động khác"><MoreOutlined aria-hidden /></button>
          </Dropdown>
          <WorkActions identity={identity} locale={locale}
            onExecuted={() => { void refreshInstances(); void refreshTasks(false); }} />
        </div>
        {notice && <div className="alert success" style={{ marginTop: 12 }}>{notice}</div>}
        {error && <div className="alert error" style={{ marginTop: 12 }}>{error}</div>}
        <FileDownloadLinks identity={identity} files={uploadedFiles} />

        {startLoading && <p className="muted">Loading…</p>}
        {startSchema && (
          <div style={{ marginTop: 16 }}>
            <h3>Start form — {SAMPLE_PROCESS_KEY}</h3>
            <AntdFormView
              key={`start-${locale}-${startNonce}-${identity.tenant}-${identity.user}-${identity.groups}`}
              identity={identity}
              schema={startSchema}
              locale={locale}
              submitUrl={startSubmitUrl(SAMPLE_PROCESS_KEY)}
              initialData={startVariables}
              handlers={handlers}
            />
            {processInstanceId && (
              <div className="alert success" style={{ marginTop: 12 }}>
                ✓ Process đã bắt đầu
              </div>
            )}
            {startProblems.length > 0 && (
              <div className="alert error" style={{ marginTop: 12 }}>
                Lỗi:
                <FormProblems problems={startProblems} />
              </div>
            )}
          </div>
        )}
      </section>
      )}

      {(section === 'work' || section === 'tasks') && (
      <div className="work-columns">
      <div className="work-listcol">
        <div className="work-list-search">
          <Input allowClear prefix={<SearchOutlined aria-hidden />} placeholder="Search"
            value={listSearch} onChange={(e) => setListSearch(e.target.value)} />
          <IconBtn label="Tải lại" onClick={() => { void refreshTasks(false); void refreshInstances(); }}>
            <ReloadOutlined spin={loadingTasks || loadingInstances} />
          </IconBtn>
        </div>
        <div className="work-list-filters">
          {[['forMe', 'For me'], ['createdByMe', 'Created by me'], ['open', 'Open']].map(([v, l]) => (
            <button key={v} type="button" className={`work-chip${taskFilter === v ? ' active' : ''}`}
              onClick={() => setTaskFilter(v)}>{l} ({taskCounts[v] ?? 0})</button>
          ))}
          <Dropdown trigger={['click']} placement="bottomRight" menu={{
            items: [{ key: 'unassigned', label: `Unassigned (${taskCounts.unassigned ?? 0})` }],
            onClick: () => setTaskFilter('unassigned'),
          }}>
            <button type="button" aria-label="Thêm bộ lọc"
              className={`work-chip work-chip-more${taskFilter === 'unassigned' ? ' active' : ''}`}>
              {taskFilter === 'unassigned' ? `Unassigned (${taskCounts.unassigned ?? 0})` : null}
              <DownOutlined />
            </button>
          </Dropdown>
        </div>
        <div className="work-list-sortrow">
          <select value={listSort} onChange={(e) => setListSort(e.target.value)}
            className="work-list-sort" aria-label="Sắp xếp">
            <option value="newest">Sort by: Newest</option>
            <option value="oldest">Sort by: Oldest</option>
            <option value="name">Sort by: Name</option>
            <option value="slaDue">Sort by: SLA due</option>
          </select>
          <select value={slaFilter}
            onChange={(e) => setSlaFilter(e.target.value as SlaStatusFilter)}
            className="work-list-sort work-sla-filter" aria-label="Lọc SLA">
            {SLA_FILTER_OPTIONS.map((o) => (
              <option key={o.value} value={o.value}>{o.label}</option>
            ))}
          </select>
        </div>
        <div className="work-listcards">
          {section === 'tasks'
            ? visibleTasks.map((t) => (
                  <div key={t.taskId} role="button" tabIndex={0}
                    className={`work-listcard${detailTask?.taskId === t.taskId ? ' active' : ''}`}
                    onClick={() => selectTask(t)}
                    onKeyDown={(e) => { if (e.key === 'Enter') selectTask(t); }}>
                    <strong>{t.name}</strong>
                    <span>Created: {formatDate(t.createTime)}</span>
                    <span>Due: {t.dueDate ? formatDate(t.dueDate) : 'No due date'}</span>
                    {t.sla && <span><SlaChip sla={t.sla} /></span>}
                    <span className="work-card-foot">
                      <span className="work-open">○ Open</span>
                      <span className="work-card-actions"
                        onClick={(e) => e.stopPropagation()}>
                        <IconBtn label="Mở form"
                          disabled={taskLoading && selectedTask?.taskId === t.taskId}
                          onClick={() => void openTask(t)}>
                          <FormOutlined />
                        </IconBtn>
                        <IconBtn label="Xem chi tiết" onClick={() => selectTask(t)}>
                          <EyeOutlined />
                        </IconBtn>
                      </span>
                    </span>
                  </div>))
            : visibleWorkItems.map((i) => (
                  <button key={`${i.kind}-${i.id}`} type="button"
                    className={`work-listcard${selectedWorkKey === `${i.kind}-${i.id}` ? ' active' : ''}`}
                    onClick={() => selectWorkItem(i)}>
                    <strong>{i.name || i.definitionKey}</strong>
                    <span>Created: {formatDate(i.startTime)}</span>
                    <span>{i.kind} · {i.definitionKey}</span>
                    {i.sla && <span><SlaChip sla={i.sla} /></span>}
                    <span className="work-open">○ Open</span>
                  </button>))}
          {(section === 'tasks' ? visibleTasks.length === 0 && !loadingTasks
              : visibleWorkItems.length === 0 && !loadingInstances) && (
            <p className="muted work-empty">Chưa có mục nào.</p>
          )}
        </div>
      </div>
      <div className="work-detailcol">
      {section === 'work' && visibleWorkItems.length === 0 && !loadingInstances
        && !selectedCaseView && !scopeInstance && (
        <section className="card work-empty-detail"><p className="muted">Chưa có mục nào.</p></section>
      )}
      {section === 'tasks' && detailTask && (
        <>
        <div className="row" style={{ marginBottom: 8 }}>
          <WorkActions identity={identity} locale={locale}
            scopeType="task" scopeId={detailTask.taskId}
            onExecuted={() => { void refreshTasks(false); void refreshInstances(); }} />
        </div>
        <TaskDetailPanel identity={identity} task={detailTask}
          onClose={() => { setDetailTask(null); setPinnedKey(null); setTaskAutoSuppressed(true); }}
          onChanged={() => void refreshTasks(false)}
          onOpenForm={() => void openTask(detailTask)} />
        </>
      )}
      {instanceError && (
        <div className="alert error" style={{ marginBottom: 16 }}>{instanceError}</div>
      )}

      {section === 'work' && selectedCaseView && (
        <>
        <SlaDetail sla={selectedCaseView.sla} />
        <CaseViewPanel
          key={`${identity.tenant}-${selectedCaseView.id}`}
          identity={identity}
          instance={selectedCaseView}
          tasks={tasks.filter((t) => t.caseInstanceId === selectedCaseView.id)}
          onOpenTask={(task) => selectTask(task)}
          onOpenWorkForm={() => void openScopeForm(selectedCaseView)}
          onClose={() => { setSelectedCaseView(null); setSelectedWorkKey(null); setPinnedKey(null); setWorkAutoSuppressed(true); }}
          onChanged={() => {
            void refreshInstances();
            void refreshTasks(false);
          }}
        />
        </>
      )}

      {section === 'work' && scopeInstance && (
        <section className="card" style={{ marginBottom: 16 }}>
          <div className="row" style={{ justifyContent: 'space-between' }}>
            <h2 style={{ margin: 0 }}>
              {scopeInstance.name
                || (scopeInstance.scopeType === 'process' ? 'Process' : 'Case')}
            </h2>
            <IconBtn label="Đóng"
              onClick={() => { setScopeInstance(null); setScopeSchema(null);
                setScopeFormKey(null); setScopeNoForm(false); setPinnedKey(null);
                setSelectedWorkKey(null); setWorkAutoSuppressed(true); }}>
              <CloseOutlined />
            </IconBtn>
          </div>
          <div className="row" style={{ marginTop: 8 }}>
            <WorkActions identity={identity} locale={locale}
              scopeType={scopeInstance.scopeType === 'process' ? 'bpmn' : 'cmmn'}
              scopeId={scopeInstance.id}
              definitionKey={scopeInstance.definitionKey}
              state={scopeInstance.status ?? undefined}
              onExecuted={() => { void refreshInstances(); void refreshTasks(false); }} />
          </div>
          {(scopeInstance.definitionKey || scopeFormKey) && (
            <p className="muted">
              {scopeInstance.definitionKey && <code>{scopeInstance.definitionKey}</code>}
              {scopeInstance.definitionKey && scopeFormKey && ' · '}
              {scopeFormKey && <code>{scopeFormKey}</code>}
            </p>
          )}
          <SlaDetail sla={scopeInstance.sla} />
          {scopeLoading && <p className="muted">Loading…</p>}
          {!scopeLoading && scopeNoForm && !scopeSchema && (
            <p className="muted work-empty">
              {locale === 'en' ? 'No form attached' : 'Chưa gắn form'}
            </p>
          )}
          {scopeSchema && (
            <AntdFormView
              key={`scope-${scopeInstance.scopeType}-${scopeInstance.id}-${locale}`
                + `-${identity.tenant}-${identity.user}-${identity.groups}`}
              identity={identity}
              schema={scopeSchema}
              locale={locale}
              submitUrl={scopeInstance.scopeType === 'process'
                ? processInstanceSubmitUrl(scopeInstance.id)
                : caseInstanceSubmitUrl(scopeInstance.id)}
              initialData={scopeVariables}
              handlers={handlers}
            />
          )}
          {scopeResult && (
            <div className="alert success" style={{ marginTop: 12 }}>
              ✓

              {scopeResult.outcome
                ? <> · <code>{String(scopeResult.outcome)}</code></> : null}
            </div>
          )}
          {scopeProblems.length > 0 && (
            <div className="alert error" style={{ marginTop: 12 }}>
              Lỗi:
              <FormProblems problems={scopeProblems} />
            </div>
          )}
        </section>
      )}

      {selectedTask && (
        <section className="card">
          <div className="row" style={{ justifyContent: 'space-between' }}>
            <h2 style={{ margin: 0 }}>
              {selectedTask.name}
            </h2>
            <IconBtn label="Đóng"
              onClick={() => { setSelectedTask(null); setTaskSchema(null); }}>
              <CloseOutlined />
            </IconBtn>
          </div>
          <p className="muted">Due {formatDate(selectedTask.dueDate)}</p>
          <SlaDetail sla={selectedTask.sla} />
          {taskLoading && <p className="muted">Loading…</p>}
          {taskSchema && (
            <AntdFormView
              key={`task-${selectedTask.taskId}-${locale}-${identity.tenant}-${identity.user}-${identity.groups}`}
              identity={identity}
              schema={taskSchema}
              locale={locale}
              submitUrl={taskSubmitUrl(selectedTask.taskId)}
              initialData={taskVariables}
              handlers={handlers}
            />
          )}
          {taskProblems.length > 0 && (
            <div className="alert error" style={{ marginTop: 12 }}>
              Lỗi:
              <FormProblems problems={taskProblems} />
            </div>
          )}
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

function InstanceSection({ title, instances, loading, emptyText, scopeLoading,
  selectedId, onOpen, onOpenCaseView, selectedCaseViewId, recentId, hint }: {
  title: string;
  instances: WorkInstance[];
  loading: boolean;
  emptyText: string;
  scopeLoading: boolean;
  selectedId: string | null;
  onOpen: (instance: WorkInstance) => void;
  onOpenCaseView?: (instance: WorkInstance) => void;
  selectedCaseViewId?: string | null;
  recentId?: string | null;
  hint?: string;
}) {
  return (
    <section className="card" style={{ marginBottom: 16 }}>
      <h2>{title}{hint && <> <Hint text={hint} /></>}</h2>
      {instances.length === 0 && !loading && <p className="muted">{emptyText}</p>}
      {instances.length > 0 && (
        <div style={{ overflowX: 'auto' }}>
          <table>
            <thead>
              <tr>
                <th>Instance</th>
                <th>Definition</th>
                <th>Bắt đầu</th>
                <th />
              </tr>
            </thead>
            <tbody>
              {instances.map((instance) => (
                <tr key={instance.id} style={
                  selectedCaseViewId === instance.id
                    ? { background: 'var(--surface-2)' } : undefined}>
                  <td>
                    <div>
                      {instance.name}
                      {recentId === instance.id && (
                        <> <span className="badge" title="Case start gần nhất">
                          gần nhất</span></>
                      )}
                    </div>
                  </td>
                  <td><code>{instance.definitionKey || '—'}</code></td>
                  <td>{formatDate(instance.startTime)}</td>
                  <td>
                    <div className="row" style={{ gap: 4, flexWrap: 'nowrap' }}>
                      {onOpenCaseView && (
                        <IconBtn label="Case view"
                          active={selectedCaseViewId === instance.id}
                          onClick={() => onOpenCaseView(instance)}>
                          <ApartmentOutlined />
                        </IconBtn>
                      )}
                      <IconBtn label="Mở form"
                        disabled={scopeLoading && selectedId === instance.id}
                        onClick={() => onOpen(instance)}>
                        <FormOutlined />
                      </IconBtn>
                    </div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}
