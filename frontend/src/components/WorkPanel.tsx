import { useCallback, useEffect, useState } from 'react';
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
import { AmisEnvHandlers, SubmitResult } from '../formspike/env';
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
import { AmisFormView } from './AmisFormView';
import { FileDownloadLinks } from './FileDownloadLinks';
import { FormProblems } from './FormProblems';
import { UploadedFilesPanel } from './UploadedFilesPanel';

// Work UI: deploy + start process mẫu qua start form, danh sách task thật
// (GET /api/work/tasks) kèm dueDate/SLA, mở form từ task; form scope theo
// process/case instance (GET /api/work/process-instances|case-instances,
// GET/POST /api/forms/process-instances/{id}|case-instances/{id}[/submit])
// và start case mẫu POST /api/work/sample-case/start.
// Mọi lỗi API hiển thị rõ, không crash.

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

export function WorkPanel({ identity }: { identity: Identity }) {
  const [locale, setLocale] = useState<Locale>('vi');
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

  const [scopeInstance, setScopeInstance] = useState<WorkInstance | null>(null);
  const [scopeSchema, setScopeSchema] = useState<FormSchema | null>(null);
  const [scopeVariables, setScopeVariables] = useState<Record<string, unknown>>({});
  const [scopeFormKey, setScopeFormKey] = useState<string | null>(null);
  const [scopeLoading, setScopeLoading] = useState(false);
  const [scopeProblems, setScopeProblems] = useState<FormProblem[]>([]);
  const [scopeResult, setScopeResult] = useState<Record<string, unknown> | null>(null);

  const [uploadedFiles, setUploadedFiles] = useState<FileRef[]>([]);
  const [mineOnly, setMineOnly] = useState(false);
  const [claimingId, setClaimingId] = useState<string | null>(null);
  const [filesNonce, setFilesNonce] = useState(0);

  const refreshTasks = useCallback(async (clearErrorOnSuccess = true) => {
    setLoadingTasks(true);
    try {
      setTasks(await workApi.listTasks(identity, mineOnly));
      if (clearErrorOnSuccess) setError(null);
    } catch (loadError) {
      setError(`Tải danh sách task thất bại: ${describeError(loadError)}`);
    } finally {
      setLoadingTasks(false);
    }
  }, [identity, mineOnly]);

  useEffect(() => {
    void refreshTasks();
  }, [refreshTasks]);

  const claimTask = async (task: WorkTask) => {
    setClaimingId(task.taskId);
    setError(null);
    setNotice(null);
    try {
      await workApi.claimTask(identity, task.taskId);
      setNotice(`Đã claim task ${task.taskId} cho ${identity.user}.`);
      await refreshTasks(false);
    } catch (claimError) {
      // 409: task đã có assignee (người khác claim trước) — hiện rõ lỗi.
      setError(`Claim task ${task.taskId} thất bại: ${describeError(claimError)}`);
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
    setInstanceError(errors.length > 0
      ? `Tải danh sách instance thất bại (${errors.join('; ')}).`
      : null);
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
      setNotice(caseInstanceId
        ? `Đã start case mẫu, caseInstanceId: ${caseInstanceId}`
        : `Đã gọi ${START_SAMPLE_CASE_URL} nhưng backend không trả caseInstanceId/id.`);
      await refreshInstances();
      await refreshTasks(false);
    } catch (startError) {
      // Backend đặt tên endpoint khác thì lỗi hiện rõ tại đây để đối chiếu.
      setError(`Start case mẫu qua POST ${START_SAMPLE_CASE_URL} thất bại: `
        + describeError(startError));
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
        setError(`${label} instance ${instance.id}: backend không trả form definition `
          + 'có components[] (scope chưa gắn form?).');
        return;
      }
      setScopeSchema(schema);
      setScopeVariables(scope.variables);
      setScopeFormKey(scope.formKey ?? schema.key);
      setUploadedFiles((current) => mergeFiles(current, extractFileRefs(scope.variables)));
    } catch (loadError) {
      setError(`Mở form scope của ${label.toLowerCase()} instance ${instance.id} `
        + `thất bại: ${describeError(loadError)}`);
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
        setError(`Start form ${SAMPLE_PROCESS_KEY}: backend trả definition không có components[].`);
        return;
      }
      setStartSchema(schema);
      setStartVariables(variables);
      setStartProblems([]);
    } catch (loadError) {
      setError(`Tải start form thất bại: ${describeError(loadError)}`);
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
      setNotice(`Đã deploy process mẫu ${SAMPLE_PROCESS_KEY} (${summarizeDeploy(body ?? {})}). `
        + 'Điền start form bên dưới để khởi tạo process.');
      await loadStartForm();
      // Không xóa lỗi tải start form (nếu có) khi refresh task thành công.
      await refreshTasks(false);
    } catch (deployError) {
      setError(`Deploy process mẫu thất bại: ${describeError(deployError)}`);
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
        setError(`Task ${task.taskId}: backend không trả form definition có components[].`);
        return;
      }
      setTaskSchema(schema);
      setTaskVariables(runtime.variables);
      setUploadedFiles((current) => mergeFiles(current, extractFileRefs(runtime.variables)));
    } catch (loadError) {
      setError(`Mở form của task ${task.taskId} thất bại: ${describeError(loadError)}`);
    } finally {
      setTaskLoading(false);
    }
  };

  const handleSubmit = useCallback((result: SubmitResult) => {
    if (result.kind === 'start') {
      if (result.ok) {
        const instanceId = extractProcessInstanceId(result.body);
        setProcessInstanceId(instanceId);
        setStartProblems([]);
        setNotice(instanceId
          ? `Đã khởi tạo process, processInstanceId: ${instanceId}`
          : 'Đã submit start form nhưng backend không trả processInstanceId.');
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
        setNotice(`Đã submit form scope${scopeInstance
          ? ` của ${scopeInstance.scopeType} instance ${scopeInstance.id}` : ''}.`);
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
        setNotice(`Đã hoàn thành task${selectedTask ? ` ${selectedTask.taskId}` : ''}`
          + `${body.submissionId ? `, submissionId ${String(body.submissionId)}` : ''}`
          + `${body.outcome ? `, outcome ${String(body.outcome)}` : ''}.`);
        setTaskProblems([]);
        setSelectedTask(null);
        setTaskSchema(null);
        void refreshTasks();
      } else {
        setTaskProblems(result.problems);
      }
    }
  }, [refreshInstances, refreshTasks, scopeInstance, selectedTask]);

  const handlers: AmisEnvHandlers = {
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
    <div>
      <section className="card" style={{ marginBottom: 16 }}>
        <div className="row" style={{ justifyContent: 'space-between' }}>
          <h2 style={{ margin: 0 }}>Work</h2>
          <div className="tabs" style={{ marginBottom: 0 }}>
            <button type="button" className={`tab${locale === 'vi' ? ' active' : ''}`}
              onClick={() => setLocale('vi')}>VI</button>
            <button type="button" className={`tab${locale === 'en' ? ' active' : ''}`}
              onClick={() => setLocale('en')}>EN</button>
          </div>
        </div>
        <p className="muted">
          Deploy process mẫu <code>{SAMPLE_PROCESS_KEY}</code> rồi khởi tạo qua start form
          (GET/POST /api/forms/start/{SAMPLE_PROCESS_KEY}); task thật từ GET /api/work/tasks,
          mở form qua GET /api/forms/tasks/{'{taskId}'} và submit outcome để hoàn thành task.
          Form scope theo instance: GET /api/work/process-instances | case-instances,
          mở form GET /api/forms/process-instances/{'{id}'} | case-instances/{'{id}'},
          submit POST .../submit {'{outcome, variables}'}. Case mẫu:
          POST {START_SAMPLE_CASE_URL}.
        </p>
        <div className="row">
          <button type="button" className="btn" disabled={deploying || startLoading}
            onClick={() => void deployAndStart()}>
            {deploying ? 'Đang deploy…' : 'Deploy + mở start form process mẫu'}
          </button>
          <button type="button" className="btn secondary" disabled={startLoading}
            onClick={() => void loadStartForm()}>
            Chỉ tải start form
          </button>
          <button type="button" className="btn secondary" disabled={loadingTasks}
            onClick={() => void refreshTasks()}>
            {loadingTasks ? 'Đang tải task…' : 'Refresh task'}
          </button>
          <button type="button" className="btn secondary" disabled={startingCase}
            onClick={() => void startSampleCase()}>
            {startingCase ? 'Đang start case…' : 'Start case mẫu'}
          </button>
          <button type="button" className="btn secondary" disabled={loadingInstances}
            onClick={() => void refreshInstances()}>
            {loadingInstances ? 'Đang tải instance…' : 'Refresh instance'}
          </button>
        </div>
        {notice && <div className="alert success" style={{ marginTop: 12 }}>{notice}</div>}
        {error && <div className="alert error" style={{ marginTop: 12 }}>{error}</div>}
        <FileDownloadLinks identity={identity} files={uploadedFiles} />

        {startLoading && <p className="muted">Đang tải start form…</p>}
        {startSchema && (
          <div style={{ marginTop: 16 }}>
            <h3>Start form — {SAMPLE_PROCESS_KEY}</h3>
            <AmisFormView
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
                processInstanceId: <code>{processInstanceId}</code>
              </div>
            )}
            {startProblems.length > 0 && (
              <div className="alert error" style={{ marginTop: 12 }}>
                Start form bị từ chối (problems):
                <FormProblems problems={startProblems} />
              </div>
            )}
          </div>
        )}
      </section>

      <section className="card" style={{ marginBottom: 16 }}>
        <div className="row" style={{ justifyContent: 'space-between' }}>
          <h2 style={{ margin: 0 }}>Task ({tasks.length})</h2>
          <label className="builder-check">
            <input type="checkbox" checked={mineOnly}
              onChange={(event) => setMineOnly(event.target.checked)} />
            Của tôi (mine=true: assignee/candidate của {identity.user})
          </label>
        </div>
        {tasks.length === 0 && !loadingTasks && (
          <p className="muted">Chưa có task nào. Deploy + start process mẫu ở trên, hoặc Refresh.</p>
        )}
        {tasks.length > 0 && (
          <div style={{ overflowX: 'auto' }}>
            <table>
              <thead>
                <tr>
                  <th>Task</th>
                  <th>Assignee</th>
                  <th>Candidate</th>
                  <th>Tạo lúc</th>
                  <th>Due date</th>
                  <th>SLA</th>
                  <th>Process instance</th>
                  <th>Form</th>
                  <th />
                </tr>
              </thead>
              <tbody>
                {tasks.map((task) => (
                  <tr key={task.taskId}>
                    <td>
                      <div>{task.name}</div>
                      <code className="muted">{task.taskId}</code>
                    </td>
                    <td>{task.assignee ?? '—'}</td>
                    <td>
                      {task.candidateUsers.length > 0 && (
                        <div>user: {task.candidateUsers.join(', ')}</div>
                      )}
                      {task.candidateGroups.length > 0 && (
                        <div>group: {task.candidateGroups.join(', ')}</div>
                      )}
                      {task.candidateUsers.length === 0
                        && task.candidateGroups.length === 0 && '—'}
                    </td>
                    <td>{formatDate(task.createTime)}</td>
                    <td>{formatDate(task.dueDate)}</td>
                    <td>
                      {task.sla ? (
                        <div>
                          <span className={`badge ${task.sla.breached ? 'error' : 'success'}`}>
                            {task.sla.state ?? 'sla'}{task.sla.breached ? ' · breached' : ''}
                          </span>
                          {task.sla.completionDue && (
                            <div className="muted">completion: {formatDate(task.sla.completionDue)}</div>
                          )}
                          {task.sla.reactionDue && (
                            <div className="muted">reaction: {formatDate(task.sla.reactionDue)}</div>
                          )}
                        </div>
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
                            {claimingId === task.taskId ? 'Đang claim…' : 'Claim'}
                          </button>
                        )}
                        <button type="button" className="btn secondary"
                          disabled={taskLoading && selectedTask?.taskId === task.taskId}
                          onClick={() => void openTask(task)}>
                          Mở form
                        </button>
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>

      <UploadedFilesPanel identity={identity} refreshNonce={filesNonce} />

      <InstanceSection
        title={`Process instance (${processInstances.length})`}
        instances={processInstances}
        loading={loadingInstances}
        emptyText="Chưa có process instance nào. Deploy + start process mẫu ở trên, hoặc Refresh instance."
        scopeLoading={scopeLoading}
        selectedId={scopeInstance?.scopeType === 'process' ? scopeInstance.id : null}
        onOpen={(instance) => void openScopeForm(instance)}
      />
      <InstanceSection
        title={`Case instance (${caseInstances.length})`}
        instances={caseInstances}
        loading={loadingInstances}
        emptyText="Chưa có case instance nào. Bấm Start case mẫu ở trên, hoặc Refresh instance."
        scopeLoading={scopeLoading}
        selectedId={scopeInstance?.scopeType === 'case' ? scopeInstance.id : null}
        onOpen={(instance) => void openScopeForm(instance)}
      />
      {instanceError && (
        <div className="alert error" style={{ marginBottom: 16 }}>{instanceError}</div>
      )}

      {scopeInstance && (
        <section className="card" style={{ marginBottom: 16 }}>
          <div className="row" style={{ justifyContent: 'space-between' }}>
            <h2 style={{ margin: 0 }}>
              Form scope — {scopeInstance.scopeType} instance{' '}
              <code className="muted">{scopeInstance.id}</code>
            </h2>
            <button type="button" className="btn secondary"
              onClick={() => { setScopeInstance(null); setScopeSchema(null); }}>
              Đóng
            </button>
          </div>
          <p className="muted">
            {scopeInstance.definitionKey && (
              <>Definition <code>{scopeInstance.definitionKey}</code> · </>
            )}
            {scopeFormKey && <>form <code>{scopeFormKey}</code> · </>}
            Submit outcome POST /api/forms/
            {scopeInstance.scopeType === 'process' ? 'process-instances' : 'case-instances'}
            /{scopeInstance.id}/submit {'{outcome, variables}'}.
          </p>
          {scopeLoading && <p className="muted">Đang tải form scope…</p>}
          {scopeSchema && (
            <AmisFormView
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
              Đã submit form scope
              {scopeResult.submissionId
                ? <>, submissionId <code>{String(scopeResult.submissionId)}</code></> : null}
              {scopeResult.outcome
                ? <>, outcome <code>{String(scopeResult.outcome)}</code></> : null}
              .
              <pre style={{ marginTop: 8 }}>{JSON.stringify(scopeResult, null, 2)}</pre>
            </div>
          )}
          {scopeProblems.length > 0 && (
            <div className="alert error" style={{ marginTop: 12 }}>
              Submit bị từ chối (problems):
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
            <button type="button" className="btn secondary"
              onClick={() => { setSelectedTask(null); setTaskSchema(null); }}>
              Đóng
            </button>
          </div>
          <p className="muted">
            Due date: {formatDate(selectedTask.dueDate)}
            {selectedTask.sla
              ? ` · SLA ${selectedTask.sla.state ?? ''}`
                + `${selectedTask.sla.breached ? ' (breached)' : ''}`
                + `${selectedTask.sla.completionDue
                  ? `, completion due ${formatDate(selectedTask.sla.completionDue)}` : ''}`
              : ''}
            . Submit outcome POST /api/forms/tasks/{selectedTask.taskId}/submit để hoàn thành task.
          </p>
          {taskLoading && <p className="muted">Đang tải form của task…</p>}
          {taskSchema && (
            <AmisFormView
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
              Submit bị từ chối (problems):
              <FormProblems problems={taskProblems} />
            </div>
          )}
        </section>
      )}
    </div>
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
  selectedId, onOpen }: {
  title: string;
  instances: WorkInstance[];
  loading: boolean;
  emptyText: string;
  scopeLoading: boolean;
  selectedId: string | null;
  onOpen: (instance: WorkInstance) => void;
}) {
  return (
    <section className="card" style={{ marginBottom: 16 }}>
      <h2>{title}</h2>
      {instances.length === 0 && !loading && <p className="muted">{emptyText}</p>}
      {instances.length > 0 && (
        <div style={{ overflowX: 'auto' }}>
          <table>
            <thead>
              <tr>
                <th>Instance</th>
                <th>Definition</th>
                <th>Bắt đầu lúc</th>
                <th />
              </tr>
            </thead>
            <tbody>
              {instances.map((instance) => (
                <tr key={instance.id}>
                  <td>
                    <div>{instance.name}</div>
                    <code className="muted">{instance.id}</code>
                  </td>
                  <td><code>{instance.definitionKey || '—'}</code></td>
                  <td>{formatDate(instance.startTime)}</td>
                  <td>
                    <button type="button" className="btn secondary"
                      disabled={scopeLoading && selectedId === instance.id}
                      onClick={() => onOpen(instance)}>
                      Mở form scope
                    </button>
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
