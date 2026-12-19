import { formatDateTime, t as tr } from '../i18n';
import { ReactNode, useCallback, useEffect, useState } from 'react';
import { Button, Dropdown, Input, Modal, Select, Tabs, Tag } from 'antd';
import {
  CalendarOutlined, CheckOutlined, CloseOutlined, DeleteOutlined,
  DownloadOutlined, EditOutlined, FlagOutlined, MoreOutlined,
  PlusOutlined, SaveOutlined, UploadOutlined, UserOutlined,
} from '@ant-design/icons';
import { Identity } from '../api/types';
import { describeError, documentsApi, workApi } from '../formspike/api';
import { isRecord, normalizeWorkSla, WorkTask } from '../formspike/normalize';
import { SlaDetail } from './sla/SlaIndicator';
import { taskDocumentContentUrl } from '../formspike/constants';
import { assignmentApi } from './assignment/api';
import { saveBlob } from './documents/blob';
import {
  canTask, isCompletedTask, isUnassignedTask, taskBadge,
} from './taskLogic';
import { EditorLoading, IconBtn, toastApiError, toastError, toastSuccess } from './ui';

type Row = Record<string, unknown>;
const rows = (v: unknown): Row[] => Array.isArray(v) ? v.filter(isRecord) : [];
const text = (v: unknown): string => v == null || v === '' ? '—' : String(v);
const list = (v: unknown): string[] => Array.isArray(v)
  ? v.map((item) => String(item)) : [];

/**
 * Task detail T2-T7: breadcrumb root/parent, claim thay Complete khi
 * unassigned (form read-only tới khi claim), assignee/due inline,
 * Save giữ form values thật, tab Form/Comments/People/Sub-items/
 * Documents/History typed — không tab Audit (thuộc case/process).
 * Ngoài tab Form header chỉ còn More Actions [observed-screenshot].
 * Completed: read-only, badge + endTime.
 */
export function TaskDetailPanel({ identity, task, formContent, onClose,
  onChanged, getFormValues, onCompleted }: {
  identity: Identity;
  task: WorkTask;
  formContent: ReactNode;
  onClose: () => void;
  onChanged: () => void;
  getFormValues?: () => Record<string, unknown>;
  onCompleted?: (nextTaskId: string | null) => void;
}) {
  const [detail, setDetail] = useState<Row | null>(null);
  const [loading, setLoading] = useState(true);
  const [activeTab, setActiveTab] = useState('form');
  const [comment, setComment] = useState('');
  const [editingComment, setEditingComment] = useState<string | null>(null);
  const [subName, setSubName] = useState('');
  const [subAssignee, setSubAssignee] = useState<string | undefined>();
  const [subDue, setSubDue] = useState('');
  const [subDescription, setSubDescription] = useState('');
  const [person, setPerson] = useState<string | undefined>();
  const [userOptions, setUserOptions] = useState<
    { value: string; label: string }[]>([]);
  const [docSort, setDocSort] = useState<'name' | 'date'>('date');
  const [busy, setBusy] = useState(false);

  const load = useCallback(async () => {
    try {
      setDetail(await workApi.taskDetail(identity, task.taskId));
    } catch (e) {
      const status = (e as { status?: unknown })?.status;
      if (status !== 404) toastError(describeError(e));
    } finally {
      setLoading(false);
    }
  }, [identity, task.taskId]);
  useEffect(() => {
    setDetail(null);
    setLoading(true);
    setActiveTab('form');
    void load();
  }, [load]);
  useEffect(() => {
    assignmentApi.options(identity, 'user')
      .then((options) => setUserOptions(options.map((option) => ({
        value: option.key, label: option.label,
      }))))
      .catch(() => setUserOptions([]));
  }, [identity]);

  const detailTask = isRecord(detail?.task) ? detail.task : {};
  const people = isRecord(detail?.people) ? detail.people : {};
  const subtasks = rows(detail?.subtasks);
  const comments = rows(detail?.comments);
  const documents = rows(detail?.documents);
  const history = rows(detail?.history);
  const permissions = list(detail?.permissions);
  const completed = isCompletedTask({
    state: (detailTask.state as string) ?? task.state,
    endTime: (detailTask.endTime as string) ?? task.endTime,
  });
  const assignee = (people.assignee as string | null) ?? task.assignee;
  const unassigned = isUnassignedTask({
    assignee, state: completed ? 'completed' : 'open', endTime: null,
  });
  const sla = task.sla ?? normalizeWorkSla(detailTask.sla);
  const priority = detailTask.priority ?? task.priority;
  const name = text(detailTask.name ?? task.name);
  const rootName = text(detailTask.rootName ?? task.rootName);
  const parentName = text(detailTask.parentName ?? task.parentName);
  const fmt = (v: unknown) => {
    if (v == null || v === '') return '—';
    const d = new Date(String(v));
    return Number.isNaN(d.getTime()) ? String(v) : formatDateTime(d);
  };
  const can = (permission: string) =>
    canTask(permissions, permission, completed);

  const act = async (body: Row, done?: (result: Row) => void) => {
    setBusy(true);
    try {
      const result = await workApi.taskAction(identity, task.taskId, body);
      toastSuccess('✓');
      onChanged();
      if (done) done(result); else await load();
      return result;
    } catch (e) {
      toastApiError(e);
      return null;
    } finally {
      setBusy(false);
    }
  };

  const promptValue = (title: string, action: string, key: string,
    done?: (result: Row) => void) => {
    let value = '';
    Modal.confirm({
      title,
      content: <Input onChange={(e) => { value = e.target.value; }} />,
      onOk: () => act({ action, [key]: value }, done),
    });
  };

  const claim = () => {
    Modal.confirm({
      title: tr('work.claimTask'),
      okText: tr('work.claim'),
      onOk: async () => {
        setBusy(true);
        try {
          await workApi.claimTask(identity, task.taskId);
          toastSuccess('✓');
          onChanged();
          await load();
        } catch (e) {
          toastError(describeError(e));
        } finally {
          setBusy(false);
        }
      },
    });
  };

  const saveDraft = () => void act({
    action: 'save',
    variables: getFormValues?.() ?? {},
  });

  const complete = () => {
    if (task.formKey || detailTask.formKey) {
      setActiveTab('form');
      return;
    }
    Modal.confirm({
      title: tr('work.completeTask'),
      okText: tr('common.complete'),
      onOk: () => act({ action: 'complete' }, (result) => {
        const nextTaskId = typeof result.nextTaskId === 'string'
          ? result.nextTaskId : null;
        if (onCompleted) onCompleted(nextTaskId); else onClose();
      }),
    });
  };

  const upload = async (file: File) => {
    const buf = await file.arrayBuffer();
    let binary = '';
    new Uint8Array(buf).forEach((b) => { binary += String.fromCharCode(b); });
    setBusy(true);
    try {
      await workApi.addTaskDocument(identity, task.taskId, {
        name: file.name, contentType: file.type || 'application/octet-stream',
        contentBase64: btoa(binary),
      });
      await load();
      onChanged();
    } catch (e) {
      toastApiError(e);
    } finally {
      setBusy(false);
    }
  };

  const guard = async (run: () => Promise<void>) => {
    try {
      await run();
    } catch (e) {
      toastApiError(e);
    }
  };

  const sortedDocuments = [...documents].sort((a, b) => docSort === 'name'
    ? text(a.name).localeCompare(text(b.name))
    : text(b.time).localeCompare(text(a.time)));
  const folderId = documents
    .map((d) => isRecord(d.content) ? d.content.parentFolderId : null)
    .find((value) => typeof value === 'string') as string | undefined;

  const tabItems = [
    { key: 'form', get label() { return tr('common.form'); }, children: formContent },
    ...(can('task.comment.view') ? [{
      key: 'comments', label: `Comments (${comments.length})`,
      children: (
        <div>
          {comments.map((c) => (
            <p key={text(c.id)}>
              <b>{text(c.userId)}</b> · {text(c.message)}
              <span className="muted"> {fmt(c.time)}</span>
              {!completed && text(c.userId) === identity.user && (
                <>
                  {' '}
                  <IconBtn label={tr('work.editComment')} onClick={() => {
                    setEditingComment(text(c.id));
                    setComment(text(c.message));
                  }}><EditOutlined /></IconBtn>
                  <IconBtn label={tr('work.deleteComment')} danger onClick={() => void guard(async () => {
                    await workApi.deleteTaskComment(
                      identity, task.taskId, text(c.id));
                    await load();
                  })}><DeleteOutlined /></IconBtn>
                </>
              )}
            </p>
          ))}
          {comments.length === 0 && !loading && (
            <p className="muted work-empty">{tr('work.thereAreNoCommentsYet')}</p>
          )}
          {can('task.comment.create') && (
            <div className="row">
              <Input value={comment}
                onChange={(e) => setComment(e.target.value)}
                placeholder={tr('work.typeYourCommentHere')}
                aria-label={tr('work.comment')} />
              <Button icon={<PlusOutlined />} disabled={!comment.trim()}
                onClick={() => void guard(async () => {
                  if (editingComment) {
                    await workApi.editTaskComment(
                      identity, task.taskId, editingComment, comment);
                    setEditingComment(null);
                  } else {
                    await workApi.addTaskComment(
                      identity, task.taskId, comment);
                  }
                  setComment('');
                  await load();
                })}>{editingComment ? 'Save' : 'Submit'}</Button>
            </div>
          )}
        </div>
      ),
    }] : []),
    ...(can('task.identitylink.view') ? [{
      key: 'people', label: tr('work.people'), children: (
        <div>
          <p>
            {tr('work.assignee')} <b>{assignee ?? 'nobody'}</b>
            {' · '}{tr('work.owner')} {text(people.owner)}
          </p>
          <p>
            {tr('work.candidate4b16')} {[
              ...list(people.candidateUsers),
              ...list(people.candidateGroups),
            ].join(', ') || '—'}
          </p>
          <p>
            {tr('work.participants')} {list(people.participants ?? people.watchers)
              .map((personId) => (
                <Tag key={personId}
                  closable={!completed && can('task.identitylink.delete')}
                  onClose={() => void guard(async () => {
                    setDetail(await workApi.taskWatcher(
                      identity, task.taskId,
                      { userId: personId, remove: true, type: 'participant' }));
                  })}>{personId}</Tag>
              ))}
          </p>
          {can('task.identitylink.create') && (
            <div className="row">
              <Select showSearch allowClear value={person}
                placeholder={tr('work.select')} aria-label={tr('work.addPerson')}
                options={userOptions} style={{ minWidth: 220 }}
                onChange={(value) => setPerson(value)} />
              <Button icon={<PlusOutlined />} disabled={!person}
                onClick={() => void guard(async () => {
                  setDetail(await workApi.taskWatcher(
                    identity, task.taskId,
                    { userId: person, type: 'participant' }));
                  setPerson(undefined);
                })}>{tr('common.add9b1c')}</Button>
            </div>
          )}
        </div>
      ),
    }] : []),
    {
      key: 'subtasks', label: `Sub-items (${subtasks.length})`,
      children: (
        <div>
          {subtasks.map((s) => (
            <div key={text(s.taskId)} className="row"
              style={{ justifyContent: 'space-between' }}>
              <span>
                {text(s.name)} · {text(s.assignee)}
                {' '}<span className="task-badge">{text(s.state ?? 'open')}</span>
              </span>
              {s.state !== 'completed' && !completed && (
                <Button size="small" icon={<CheckOutlined />}
                  onClick={() => void guard(async () => {
                    await workApi.taskAction(
                      identity, text(s.taskId), { action: 'complete' });
                    await load();
                    onChanged();
                  })}>{tr('common.complete')}</Button>
              )}
            </div>
          ))}
          {subtasks.length === 0 && !loading && (
            <p className="muted work-empty">{tr('work.noTasksToShow')}</p>
          )}
          {!completed && (
            <div className="doc-model-fields" style={{ marginTop: 10 }}>
              <Input value={subName} placeholder={tr('common.name60f6')} aria-label={tr('work.subtask')}
                onChange={(e) => setSubName(e.target.value)} />
              <Select showSearch allowClear value={subAssignee}
                placeholder={tr('common.assignee')} aria-label={tr('work.subtaskAssignee')}
                options={userOptions}
                onChange={(value) => setSubAssignee(value)} />
              <Input type="datetime-local" value={subDue}
                aria-label={tr('work.subtaskDueDate')}
                onChange={(e) => setSubDue(e.target.value)} />
              <Input.TextArea value={subDescription}
                placeholder={tr('common.description')} aria-label={tr('work.subtaskDescription')}
                onChange={(e) => setSubDescription(e.target.value)} />
              <Button icon={<PlusOutlined />} disabled={!subName.trim()}
                onClick={() => void guard(async () => {
                  await workApi.createSubtask(identity, task.taskId, {
                    name: subName.trim(),
                    ...(subAssignee ? { assignee: subAssignee } : {}),
                    ...(subDue
                      ? { dueDate: new Date(subDue).toISOString() } : {}),
                    ...(subDescription
                      ? { description: subDescription } : {}),
                  });
                  setSubName('');
                  setSubAssignee(undefined);
                  setSubDue('');
                  setSubDescription('');
                  await load();
                  onChanged();
                })}>{tr('work.createSubtask')}</Button>
            </div>
          )}
        </div>
      ),
    },
    ...(can('task.document.view') ? [{
      key: 'documents', label: `Documents (${documents.length})`,
      children: (
        <div>
          <div className="row" style={{ marginBottom: 8 }}>
            {can('task.document.create') && (
              <label className="btn">
                <UploadOutlined /> {tr('work.uploadFile')}
                <input type="file" hidden aria-label={tr('work.uploadDocument')}
                  onChange={(e) => {
                    const f = e.target.files?.[0];
                    if (f) void upload(f);
                  }} />
              </label>
            )}
            {folderId && documents.length > 0 && (
              <Button icon={<DownloadOutlined />}
                onClick={() => void guard(async () => {
                  saveBlob(
                    await documentsApi.downloadFolderZip(identity, folderId),
                    `${name}.zip`);
                })}>{tr('work.downloadAll')}</Button>
            )}
          </div>
          {documents.length === 0 && !loading
            ? <p className="muted work-empty">
                {tr('work.noDocumentsAvailableInThisFolder')}
              </p>
            : (
              <table className="task-doc-table">
                <thead>
                  <tr>
                    <th>
                      <button type="button"
                        onClick={() => setDocSort('name')}>{tr('common.name60f6')}</button>
                    </th>
                    <th>{tr('work.by')}</th><th>{tr('common.type')}</th>
                    <th>
                      <button type="button"
                        onClick={() => setDocSort('date')}>{tr('work.date')}</button>
                    </th>
                  </tr>
                </thead>
                <tbody>
                  {sortedDocuments.map((d) => (
                    <tr key={text(d.id)}>
                      <td>
                        <a href={taskDocumentContentUrl(task.taskId, text(d.id))}
                          target="_blank" rel="noreferrer">{text(d.name)}</a>
                        {isRecord(d.content) && d.content.version != null
                          ? <span className="muted">
                              {' '}v{text(d.content.version)}
                            </span> : null}
                      </td>
                      <td>{text(d.userId)}</td>
                      <td>{text(d.type)}</td>
                      <td>{fmt(d.time)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
        </div>
      ),
    }] : []),
    {
      key: 'history', label: tr('common.history'), children: (
        <div>
          {history.map((h, i) => (
            <p key={i}>
              <Tag>{text(h.type)}</Tag>
              {text(h.userId)} · {fmt(h.time)}
              {h.detail ? <span className="muted"> · {text(h.detail)}</span> : null}
            </p>
          ))}
          {history.length === 0 && !loading && (
            <p className="muted work-empty">{tr('work.noHistoryYet')}</p>
          )}
        </div>
      ),
    },
  ];

  return (
    <section className="card work-detail-card" style={{ marginBottom: 16 }}
      aria-label={tr('work.taskDetail')}>
      {(rootName !== '—' || parentName !== '—') && (
        <div className="task-breadcrumb">
          {[rootName, parentName].filter((part) => part !== '—')
            .join(' / ')}
          {' / '}{name}
        </div>
      )}
      <div className="row" style={{ justifyContent: 'space-between', flexWrap: 'wrap' }}>
        <h2 style={{ margin: 0 }}>{name}</h2>
        <div className="row" style={{ flexWrap: 'wrap' }}>
          {!completed && unassigned && (
            <Button type="primary" loading={busy} onClick={claim}>
              {tr('work.claim')}
            </Button>
          )}
          {!completed && !unassigned && activeTab === 'form' && (
            <>
              <Button icon={<SaveOutlined />} loading={busy}
                onClick={saveDraft}>
                {tr('common.save')}
              </Button>
              <Button type="primary" icon={<CheckOutlined />} loading={busy}
                onClick={complete}>
                {tr('common.complete')}
              </Button>
            </>
          )}
          {!completed && (
            <Dropdown trigger={['click']} menu={{
              items: [
                { key: 'rename', label: tr('work.rename') },
                { key: 'unclaim', label: tr('work.unclaim') },
                { key: 'delegate', label: tr('work.delegate') },
                { key: 'priority', label: tr('work.priorityff08') },
                { type: 'divider' },
                {
                  key: 'abandon', label: tr('work.abandon8da1'), danger: true,
                  icon: <DeleteOutlined />,
                },
              ],
              onClick: ({ key }) => {
                if (key === 'rename') promptValue('Rename task', 'rename', 'name');
                if (key === 'unclaim') void act({ action: 'unclaim' });
                if (key === 'delegate') promptValue('Delegate to', 'delegate', 'assignee');
                if (key === 'priority') promptValue('Priority', 'priority', 'priority');
                if (key === 'abandon') {
                  promptValue('Abandon reason', 'abandon', 'reason',
                    () => onClose());
                }
              },
            }}>
              <Button icon={<MoreOutlined />}>{tr('work.moreActions')}</Button>
            </Dropdown>
          )}
          <IconBtn label={tr('common.close')} onClick={onClose}><CloseOutlined /></IconBtn>
        </div>
      </div>
      <div className="work-detail-meta">
        <span className="badge">{tr('common.task')}</span>
        <span className={`task-badge task-badge-${taskBadge({
          state: completed ? 'completed' : 'open',
          endTime: task.endTime, dueDate: task.dueDate,
          overdue: task.overdue,
        }).toLowerCase()}`}>
          {taskBadge({
            state: completed ? 'completed' : 'open',
            endTime: task.endTime, dueDate: task.dueDate,
            overdue: task.overdue,
          })}
        </span>
        <span title={tr('common.assignee')}>
          <UserOutlined aria-hidden />{' '}
          {completed || !can('task.change-assignee')
            ? (assignee ?? 'nobody')
            : (
              <Select showSearch allowClear size="small"
                value={assignee ?? undefined} placeholder="nobody"
                aria-label={tr('common.assignee')} options={userOptions}
                style={{ minWidth: 150 }}
                onChange={(value) => void act({
                  action: 'reassign', assignee: value ?? null,
                })} />
            )}
        </span>
        <span title={tr('form.due')}>
          <CalendarOutlined aria-hidden />{' '}
          {completed || !can('task.edit')
            ? (task.dueDate ? fmt(task.dueDate) : 'No due date')
            : (
              <Input type="datetime-local" size="small"
                aria-label={tr('common.dueDate')} style={{ width: 190 }}
                value={task.dueDate
                  ? new Date(task.dueDate).toISOString().slice(0, 16) : ''}
                onChange={(e) => void act({
                  action: 'dueDate',
                  dueDate: e.target.value
                    ? new Date(e.target.value).toISOString() : null,
                })} />
            )}
        </span>
        {completed && detailTask.endTime != null && (
          <span title={tr('common.completed')}>
            <CheckOutlined aria-hidden /> {fmt(detailTask.endTime)}
          </span>
        )}
        {priority != null && priority !== '' && (
          <span title={tr('work.priority')}>
            <FlagOutlined aria-hidden /> {text(priority)}
          </span>
        )}
      </div>
      <SlaDetail sla={sla} />
      {loading && !detail && <EditorLoading />}
      <Tabs className="work-detail-tabs" activeKey={activeTab}
        onChange={setActiveTab} items={tabItems} />
    </section>
  );
}
