import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Identity } from '../api/types';
import { describeError, workApi } from '../formspike/api';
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
  WorkInstance,
  WorkTask,
} from '../formspike/normalize';
import { FormSchema, Locale } from '../formspike/schema';
import { AntdFormView } from './AntdFormView';
import { FileDownloadLinks } from './FileDownloadLinks';
import { FormProblems } from './FormProblems';
import { UploadedFilesPanel } from './UploadedFilesPanel';
import {
  ApartmentOutlined, AppstoreOutlined, BarChartOutlined, CheckSquareOutlined,
  CloseOutlined, DashboardOutlined, FolderOutlined, FormOutlined, HomeOutlined,
  InboxOutlined, MoreOutlined, PlayCircleOutlined, PlusOutlined,
  ReloadOutlined, RocketOutlined, SearchOutlined, TeamOutlined, UserOutlined,
} from '@ant-design/icons';
import { Dropdown, Input, Select, Tooltip } from 'antd';
import {
  readLatestStartedCase, rememberLatestStartedCase,
  type LatestStartedCase,
} from '../api/modeling';
import { CaseViewPanel } from './CaseViewPanel';
import { TaskDetailPanel } from './TaskDetailPanel';
import { Segmented } from 'antd';
import { mergeLatestCase } from './caseViewLogic';
import { nextAutoSelection } from './workSelectionLogic';
import { Hint, IconBtn } from './ui';
import { WorkspaceAppWork } from './workspaceapp/WorkspaceAppWork';
import { DashboardsPanel } from './DashboardsPanel';
import { parsePageHash } from './workspaceapp/logic';
import { WorkspaceAppRef, WorkspaceAppSummary, workspaceAppApi } from './workspaceapp/api';
import { pageHash } from './workspaceapp/logic';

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

export function WorkPanel({ identity, locale }: {
  identity: Identity; locale: Locale; onLocaleChange: (locale: Locale) => void;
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
  const [listSearch, setListSearch] = useState('');
  const [listSort, setListSort] = useState('newest');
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

  const visibleTasks = useMemo(() => tasks
    .filter((t) => t.name.toLowerCase().includes(listSearch.toLowerCase()))
    .sort((a, b) => listSort === 'name' ? a.name.localeCompare(b.name)
      : listSort === 'oldest' ? String(a.createTime).localeCompare(String(b.createTime))
      : String(b.createTime).localeCompare(String(a.createTime))),
  [tasks, listSearch, listSort]);
  const visibleWorkItems = useMemo(() => [
    ...displayedCaseInstances.map((i) => ({ ...i, kind: 'Case' as const })),
    ...processInstances.map((i) => ({ ...i, kind: 'Process' as const })),
  ].filter((i) => `${i.name} ${i.definitionKey}`.toLowerCase()
      .includes(listSearch.toLowerCase()))
    .sort((a, b) => listSort === 'name' ? a.name.localeCompare(b.name)
      : listSort === 'oldest' ? String(a.startTime).localeCompare(String(b.startTime))
      : String(b.startTime).localeCompare(String(a.startTime))),
  [displayedCaseInstances, processInstances, listSearch, listSort]);

  // Vào lại Work/Tasks: chọn ngay mục đầu tiên.
  useEffect(() => {
    if (section === 'work') { setForceWorkSelection(true); setWorkAutoSuppressed(false); }
    if (section === 'tasks') { setForceTaskSelection(true); setTaskAutoSuppressed(false); }
  }, [section]);
  // Đổi filter/search/sort là ngữ cảnh danh sách mới: hết suppressed,
  // nhưng giữ lựa chọn nếu vẫn còn trong danh sách.
  const listContextRef = useRef(`${taskFilter}|${listSearch}|${listSort}`);
  useEffect(() => {
    const context = `${taskFilter}|${listSearch}|${listSort}`;
    if (listContextRef.current !== context) {
      listContextRef.current = context;
      setWorkAutoSuppressed(false);
      setTaskAutoSuppressed(false);
    }
  }, [taskFilter, listSearch, listSort]);

  const refreshTasks = useCallback(async (clearErrorOnSuccess = true) => {
    setLoadingTasks(true);
    try {
      const body = await workApi.listTasksFiltered(identity, taskFilter);
      setTasks(Array.isArray(body.items) ? body.items as WorkTask[] : []);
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
      setNotice(`✓ Claim ${task.taskId} · ${identity.user}`);
      await refreshTasks(false);
    } catch (claimError) {
      // 409: task đã có assignee (người khác claim trước) — hiện rõ lỗi.
      setError(`Claim ${task.taskId}: ${describeError(claimError)}`);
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
      setNotice(caseInstanceId
        ? `✓ Case ${caseInstanceId}`
        : `✓ ${START_SAMPLE_CASE_URL} · không có caseInstanceId`);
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
        setError(`${label} ${instance.id}: chưa gắn form.`);
        return;
      }
      setScopeSchema(schema);
      setScopeVariables(scope.variables);
      setScopeFormKey(scope.formKey ?? schema.key);
      setUploadedFiles((current) => mergeFiles(current, extractFileRefs(scope.variables)));
    } catch (loadError) {
      setError(`Form ${label.toLowerCase()} ${instance.id}: ${describeError(loadError)}`);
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
        setError(`Task ${task.taskId}: chưa gắn form.`);
        return;
      }
      setTaskSchema(schema);
      setTaskVariables(runtime.variables);
      setUploadedFiles((current) => mergeFiles(current, extractFileRefs(runtime.variables)));
    } catch (loadError) {
      setError(`Form task ${task.taskId}: ${describeError(loadError)}`);
    } finally {
      setTaskLoading(false);
    }
  };

  const selectWorkItem = useCallback((item: WorkInstance & { kind: 'Case' | 'Process' }) => {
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
    setDetailTask(task);
    setForceTaskSelection(false);
    setTaskAutoSuppressed(false);
  }, []);

  useEffect(() => {
    if (section !== 'work') return;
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
    workAutoSuppressed, loadingInstances, selectWorkItem]);

  useEffect(() => {
    if (section !== 'tasks') return;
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
    taskAutoSuppressed, loadingTasks, selectTask]);

  const handleSubmit = useCallback((result: SubmitResult) => {
    if (result.kind === 'start') {
      if (result.ok) {
        const instanceId = extractProcessInstanceId(result.body);
        setProcessInstanceId(instanceId);
        setStartProblems([]);
        setNotice(instanceId
          ? `✓ Process ${instanceId}`
          : '✓ Start form · không có processInstanceId');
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
        setNotice(`✓ ${scopeInstance
          ? `${scopeInstance.scopeType} ${scopeInstance.id}` : 'Form scope'}`);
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
        setNotice(`✓ Task${selectedTask ? ` ${selectedTask.taskId}` : ''}`
          + `${body.submissionId ? ` · ${String(body.submissionId)}` : ''}`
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
        <button type="button" className={`work-nav${section === 'home' ? ' active' : ''}`} onClick={() => setSection('home')}><HomeOutlined aria-hidden /> Home</button>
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
            onClick={() => setSection(key)}>{icon} {label}</button>
        ))}
      </aside>
      <div className="work-main">
      {section === 'dashboards' && <DashboardsPanel identity={identity} />}
      {section === 'documents' && <UploadedFilesPanel identity={identity} refreshNonce={filesNonce} />}
      {section === 'reports' && (
        <section className="card" style={{ marginBottom: 16 }}>
          <h2>Reports</h2>
          <div className="work-report-grid">
            {[
              ['Case Instance Count', displayedCaseInstances.length],
              ['Case instances', displayedCaseInstances.length],
              ['Process Instance Count', processInstances.length],
              ['Process instances', processInstances.length],
              ['Tasks', tasks.length],
              ['Heat map', processInstances.length],
            ].map(([name, count]) => (
              <button key={String(name)} type="button" className="work-report-card"
                onClick={() => setSection(name === 'Tasks' ? 'tasks' : 'work')}>
                <BarChartOutlined aria-hidden /><span>{name}</span><strong>{count}</strong>
              </button>
            ))}
          </div>
          <p className="muted">Group by definition · {[...new Set([...displayedCaseInstances, ...processInstances].map((i) => i.definitionKey).filter(Boolean))].join(', ') || '—'}</p>
        </section>
      )}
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
                Process <code>{processInstanceId}</code>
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
        <div className="row" style={{ gap: 6 }}>
          <Input allowClear prefix={<SearchOutlined aria-hidden />} placeholder="Search"
            value={listSearch} onChange={(e) => setListSearch(e.target.value)} />
          <IconBtn label="Tải lại" onClick={() => { void refreshTasks(false); void refreshInstances(); }}>
            <ReloadOutlined spin={loadingTasks || loadingInstances} />
          </IconBtn>
        </div>
        <div className="row" style={{ gap: 6, marginTop: 8, flexWrap: 'wrap' }}>
          {[['forMe', 'For me'], ['createdByMe', 'Created by me'], ['open', 'Open'], ['unassigned', 'Unassigned']].map(([v, l]) => (
            <button key={v} type="button" className={`work-chip${taskFilter === v ? ' active' : ''}`}
              onClick={() => setTaskFilter(v)}>{l} ({taskCounts[v] ?? 0})</button>
          ))}
        </div>
        <Select value={listSort} onChange={setListSort} style={{ width: '100%', marginTop: 8 }}
          options={[{ value: 'newest', label: 'Sort: Newest' }, { value: 'oldest', label: 'Sort: Oldest' }, { value: 'name', label: 'Sort: Name' }]} />
        <div className="work-listcards">
          {section === 'tasks'
            ? visibleTasks.map((t) => (
                  <button key={t.taskId} type="button"
                    className={`work-listcard${detailTask?.taskId === t.taskId ? ' active' : ''}`}
                    onClick={() => selectTask(t)}>
                    <strong>{t.name}</strong>
                    <span>Created: {formatDate(t.createTime)}</span>
                    <span>Due: {t.dueDate ? formatDate(t.dueDate) : 'No due date'}</span>
                    <span className="work-open">○ Open</span>
                  </button>))
            : visibleWorkItems.map((i) => (
                  <button key={`${i.kind}-${i.id}`} type="button"
                    className={`work-listcard${selectedWorkKey === `${i.kind}-${i.id}` ? ' active' : ''}`}
                    onClick={() => selectWorkItem(i)}>
                    <strong>{i.name || i.definitionKey}</strong>
                    <span>Created: {formatDate(i.startTime)}</span>
                    <span>{i.kind} · {i.definitionKey}</span>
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
      <section className="card" style={{ marginBottom: 16, display: section === 'tasks' ? undefined : 'none' }}>
        <div className="row" style={{ justifyContent: 'space-between' }}>
          <h2 style={{ margin: 0 }}>Task ({visibleTasks.length})</h2>
          <Segmented value={taskFilter} onChange={(v) => setTaskFilter(String(v))}
            options={[
              { value: 'forMe', label: `For me (${taskCounts.forMe ?? 0})` },
              { value: 'createdByMe', label: `Created by me (${taskCounts.createdByMe ?? 0})` },
              { value: 'open', label: `Open (${taskCounts.open ?? 0})` },
              { value: 'unassigned', label: `Unassigned (${taskCounts.unassigned ?? 0})` },
            ]} />
        </div>
        {visibleTasks.length === 0 && !loadingTasks && (
          <p className="muted">Chưa có mục nào.</p>
        )}
        {visibleTasks.length > 0 && (
          <div style={{ overflowX: 'auto' }}>
            <table>
              <thead>
                <tr>
                  <th>Task</th>
                  <th>Assignee</th>
                  <th>Candidate</th>
                  <th>Tạo</th>
                  <th>Due</th>
                  <th>SLA</th>
                  <th>Instance</th>
                  <th>Form</th>
                  <th />
                </tr>
              </thead>
              <tbody>
                {visibleTasks.map((task) => (
                  <tr key={task.taskId}>
                    <td>
                      <button type="button" className="link-btn" onClick={() => selectTask(task)}>{task.name}</button>
                      <code className="muted">{task.taskId}</code>
                    </td>
                    <td>{task.assignee ?? '—'}</td>
                    <td>
                      {task.candidateUsers.length > 0 && (
                        <div title="Candidate user"><UserOutlined aria-hidden />{' '}
                          {task.candidateUsers.join(', ')}</div>
                      )}
                      {task.candidateGroups.length > 0 && (
                        <div title="Candidate group"><TeamOutlined aria-hidden />{' '}
                          {task.candidateGroups.join(', ')}</div>
                      )}
                      {task.candidateUsers.length === 0
                        && task.candidateGroups.length === 0 && '—'}
                    </td>
                    <td>{formatDate(task.createTime)}</td>
                    <td>{formatDate(task.dueDate)}</td>
                    <td>
                      {task.sla ? (
                        <span title={[
                          task.sla.breached ? 'Breached' : 'On track',
                          task.sla.completionDue
                            ? `completion ${formatDate(task.sla.completionDue)}` : '',
                          task.sla.reactionDue
                            ? `reaction ${formatDate(task.sla.reactionDue)}` : '',
                        ].filter(Boolean).join(' · ')}>
                          <span aria-hidden
                            className={`status-dot ${task.sla.breached ? 'new' : 'clean'}`} />{' '}
                          {task.sla.state ?? 'SLA'}
                        </span>
                      ) : '—'}
                    </td>
                    <td><code>{task.processInstanceId ?? '—'}</code></td>
                    <td>{task.formKey ?? '—'}</td>
                    <td>
                      <div className="row">
                        {!task.assignee && (
                          <button type="button" className="btn"
                            disabled={claimingId === task.taskId}
                            onClick={() => void claimTask(task)}>
                            {claimingId === task.taskId ? 'Claim…' : 'Claim'}
                          </button>
                        )}
                        <IconBtn label="Mở form"
                          disabled={taskLoading && selectedTask?.taskId === task.taskId}
                          onClick={() => void openTask(task)}>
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

      {detailTask && (
        <TaskDetailPanel identity={identity} task={detailTask}
          onClose={() => { setDetailTask(null); setTaskAutoSuppressed(true); }}
          onChanged={() => void refreshTasks(false)}
          onOpenForm={() => void openTask(detailTask)} />
      )}
      <div style={{ display: 'none' }}><InstanceSection
        title={`Process (${processInstances.length})`}
        instances={processInstances}
        loading={loadingInstances}
        emptyText="Chưa có process."
        scopeLoading={scopeLoading}
        selectedId={scopeInstance?.scopeType === 'process' ? scopeInstance.id : null}
        onOpen={(instance) => void openScopeForm(instance)}
      />
      <InstanceSection
        title={`Case (${displayedCaseInstances.length})`}
        instances={displayedCaseInstances}
        loading={loadingInstances}
        emptyText="Chưa có case."
        scopeLoading={scopeLoading}
        selectedId={scopeInstance?.scopeType === 'case' ? scopeInstance.id : null}
        onOpen={(instance) => void openScopeForm(instance)}
        onOpenCaseView={setSelectedCaseView}
        selectedCaseViewId={selectedCaseView?.id ?? null}
        recentId={latestCase?.caseInstanceId ?? null}
        hint={'Case view: GET /api/modeling/cases/{id}/view. Case modeling '
          + 'start gần nhất được chèn vào list nếu '
          + 'GET /api/work/case-instances chưa liệt kê (chỉ nhớ id/key/tenant '
          + 'trên trình duyệt này).'}
      />
      </div>
      {instanceError && (
        <div className="alert error" style={{ marginBottom: 16 }}>{instanceError}</div>
      )}

      {selectedCaseView && (
        <CaseViewPanel
          key={`${identity.tenant}-${selectedCaseView.id}`}
          identity={identity}
          instance={selectedCaseView}
          tasks={tasks.filter((t) => t.caseInstanceId === selectedCaseView.id)}
          onOpenTask={(task) => selectTask(task)}
          onOpenWorkForm={() => void openScopeForm(selectedCaseView)}
          onClose={() => { setSelectedCaseView(null); setSelectedWorkKey(null); setWorkAutoSuppressed(true); }}
          onChanged={() => {
            void refreshInstances();
            void refreshTasks(false);
          }}
        />
      )}

      {scopeInstance && (
        <section className="card" style={{ marginBottom: 16 }}>
          <div className="row" style={{ justifyContent: 'space-between' }}>
            <h2 style={{ margin: 0 }}>
              {scopeInstance.scopeType === 'process' ? 'Process' : 'Case'}{' '}
              <code className="muted">{scopeInstance.id}</code>
              <Hint text={`POST /api/forms/${scopeInstance.scopeType === 'process'
                ? 'process-instances' : 'case-instances'}/${scopeInstance.id}/submit {outcome, variables}`} />
            </h2>
            <IconBtn label="Đóng"
              onClick={() => { setScopeInstance(null); setScopeSchema(null);
                setSelectedWorkKey(null); setWorkAutoSuppressed(true); }}>
              <CloseOutlined />
            </IconBtn>
          </div>
          {(scopeInstance.definitionKey || scopeFormKey) && (
            <p className="muted">
              {scopeInstance.definitionKey && <code>{scopeInstance.definitionKey}</code>}
              {scopeInstance.definitionKey && scopeFormKey && ' · '}
              {scopeFormKey && <code>{scopeFormKey}</code>}
            </p>
          )}
          {scopeLoading && <p className="muted">Loading…</p>}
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
              {scopeResult.submissionId
                ? <> <code>{String(scopeResult.submissionId)}</code></> : null}
              {scopeResult.outcome
                ? <> · <code>{String(scopeResult.outcome)}</code></> : null}
              <pre style={{ marginTop: 8 }}>{JSON.stringify(scopeResult, null, 2)}</pre>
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
              {selectedTask.name} <code className="muted">{selectedTask.taskId}</code>
            </h2>
            <IconBtn label="Đóng"
              onClick={() => { setSelectedTask(null); setTaskSchema(null); }}>
              <CloseOutlined />
            </IconBtn>
          </div>
          <p className="muted">
            Due {formatDate(selectedTask.dueDate)}
            {selectedTask.sla && (<>
              {' · '}<span aria-hidden
                className={`status-dot ${selectedTask.sla.breached ? 'new' : 'clean'}`} />{' '}
              SLA {selectedTask.sla.state ?? ''}
              {selectedTask.sla.completionDue
                ? ` · ${formatDate(selectedTask.sla.completionDue)}` : ''}
            </>)}
            <Hint text={`POST /api/forms/tasks/${selectedTask.taskId}/submit`} />
          </p>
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
                    <code className="muted">{instance.id}</code>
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
