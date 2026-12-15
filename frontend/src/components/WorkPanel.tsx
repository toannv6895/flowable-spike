import { useCallback, useEffect, useState } from 'react';
import { Identity } from '../api/types';
import { describeError, workApi } from '../formspike/api';
import { SAMPLE_PROCESS_KEY, startSubmitUrl, taskSubmitUrl } from '../formspike/constants';
import { AmisEnvHandlers, SubmitResult } from '../formspike/env';
import {
  extractFileRefs,
  FileRef,
  FormProblem,
  isRecord,
  normalizeFormDefinition,
  normalizeRuntimeForm,
  WorkTask,
} from '../formspike/normalize';
import { FormSchema, Locale } from '../formspike/schema';
import { AmisFormView } from './AmisFormView';
import { FileDownloadLinks } from './FileDownloadLinks';
import { FormProblems } from './FormProblems';

// Work UI tối thiểu: deploy + start process mẫu qua start form, danh sách
// task thật (GET /api/work/tasks) kèm dueDate/SLA, mở form từ task và
// submit outcome hoàn thành task. Mọi lỗi API hiển thị rõ, không crash.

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

  const [uploadedFiles, setUploadedFiles] = useState<FileRef[]>([]);

  const refreshTasks = useCallback(async (clearErrorOnSuccess = true) => {
    setLoadingTasks(true);
    try {
      setTasks(await workApi.listTasks(identity));
      if (clearErrorOnSuccess) setError(null);
    } catch (loadError) {
      setError(`Tải danh sách task thất bại: ${describeError(loadError)}`);
    } finally {
      setLoadingTasks(false);
    }
  }, [identity]);

  useEffect(() => {
    void refreshTasks();
  }, [refreshTasks]);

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
  }, [refreshTasks, selectedTask]);

  const handlers: AmisEnvHandlers = {
    onSubmit: handleSubmit,
    onUpload: (file) => setUploadedFiles((current) => mergeFiles(current, [file])),
    onApiError: (message) => setError(message),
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
        <h2>Task ({tasks.length})</h2>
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
                      <button type="button" className="btn secondary"
                        disabled={taskLoading && selectedTask?.taskId === task.taskId}
                        onClick={() => void openTask(task)}>
                        Mở form
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>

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
