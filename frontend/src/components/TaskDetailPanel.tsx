import { ReactNode, useCallback, useEffect, useState } from 'react';
import { Button, Dropdown, Input, Modal, Tabs, Tag } from 'antd';
import {
  CalendarOutlined, CheckOutlined, CloseOutlined, DeleteOutlined,
  FlagOutlined, MoreOutlined, PlusOutlined, SaveOutlined,
  UploadOutlined, UserOutlined,
} from '@ant-design/icons';
import { Identity } from '../api/types';
import { describeError, workApi } from '../formspike/api';
import { isRecord, normalizeWorkSla, WorkTask } from '../formspike/normalize';
import { SlaDetail } from './sla/SlaIndicator';
import { taskDocumentContentUrl } from '../formspike/constants';
import { EditorLoading, IconBtn, toastApiError, toastError, toastSuccess } from './ui';

type Row = Record<string, unknown>;
const rows = (v: unknown): Row[] => Array.isArray(v) ? v.filter(isRecord) : [];
const text = (v: unknown): string => v == null || v === '' ? '—' : String(v);

/**
 * Task detail: header gọn (assignee/due/priority + SLA), tab Form chứa
 * form thật (formContent do WorkPanel render bằng form engine),
 * Comments/People/Sub-items/Documents/Audit/History.
 */
export function TaskDetailPanel({ identity, task, formContent, onClose,
  onChanged }: {
  identity: Identity;
  task: WorkTask;
  formContent: ReactNode;
  onClose: () => void;
  onChanged: () => void;
}) {
  const [detail, setDetail] = useState<Row | null>(null);
  const [loading, setLoading] = useState(true);
  const [activeTab, setActiveTab] = useState('form');
  const [comment, setComment] = useState('');
  const [subtask, setSubtask] = useState('');
  const [watcher, setWatcher] = useState('');
  const [busy, setBusy] = useState(false);

  const load = useCallback(async () => {
    try {
      setDetail(await workApi.taskDetail(identity, task.taskId));
    } catch (e) {
      // Task vừa complete/abandon ở nơi khác: detail sắp tự chuyển
      // sang task tiếp, không toast lỗi 404 gây nhiễu.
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

  const act = async (body: Row, done?: () => void) => {
    setBusy(true);
    try {
      await workApi.taskAction(identity, task.taskId, body);
      toastSuccess('✓');
      onChanged();
      if (done) done(); else await load();
    } catch (e) {
      toastApiError(e);
    } finally {
      setBusy(false);
    }
  };

  const promptValue = (title: string, action: string, key: string,
    done?: () => void) => {
    let value = '';
    Modal.confirm({
      title,
      content: <Input onChange={(e) => { value = e.target.value; }} />,
      onOk: () => act({ action, [key]: value }, done),
    });
  };

  const people = isRecord(detail?.people) ? detail.people : {};
  const subtasks = rows(detail?.subtasks);
  const comments = rows(detail?.comments);
  const documents = rows(detail?.documents);
  const history = rows(detail?.history);
  const detailTask = isRecord(detail?.task) ? detail.task : {};
  const sla = task.sla ?? normalizeWorkSla(detailTask.sla);
  const assignee = people.assignee ?? task.assignee;
  const priority = detailTask.priority ?? task.priority;
  const fmt = (v: unknown) => {
    if (v == null || v === '') return '—';
    const d = new Date(String(v));
    return Number.isNaN(d.getTime()) ? String(v) : d.toLocaleString('vi-VN');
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

  return (
    <section className="card work-detail-card" style={{ marginBottom: 16 }}
      aria-label="Task detail">
      <div className="row" style={{ justifyContent: 'space-between', flexWrap: 'wrap' }}>
        <h2 style={{ margin: 0 }}>{task.name}</h2>
        <div className="row" style={{ flexWrap: 'wrap' }}>
          <Button icon={<SaveOutlined />} loading={busy}
            onClick={() => void act({
              action: 'save',
              variables: { draftSavedAt: new Date().toISOString() },
            })}>
            Save
          </Button>
          <Button type="primary" icon={<CheckOutlined />} loading={busy}
            onClick={() => task.formKey
              ? setActiveTab('form')
              : Modal.confirm({
                  title: 'Complete task?',
                  okText: 'Complete',
                  onOk: () => act({ action: 'complete' }, onClose),
                })}>
            Complete
          </Button>
          <Dropdown trigger={['click']} menu={{
            items: [
              { key: 'claim', label: 'Claim' },
              { key: 'unclaim', label: 'Unclaim' },
              { key: 'delegate', label: 'Delegate…' },
              { key: 'reassign', label: 'Reassign…' },
              { key: 'due', label: 'Due date…' },
              { key: 'priority', label: 'Priority…' },
              { type: 'divider' },
              {
                key: 'abandon', label: 'Abandon…', danger: true,
                icon: <DeleteOutlined />,
              },
            ],
            onClick: ({ key }) => {
              if (key === 'claim') {
                void workApi.claimTask(identity, task.taskId)
                  .then(() => { toastSuccess('✓'); onChanged(); void load(); })
                  .catch((e) => toastError(describeError(e)));
              }
              if (key === 'unclaim') void act({ action: 'unclaim' });
              if (key === 'delegate') promptValue('Delegate to', 'delegate', 'assignee');
              if (key === 'reassign') promptValue('Reassign to', 'reassign', 'assignee');
              if (key === 'due') promptValue('Due date (ISO)', 'dueDate', 'dueDate');
              if (key === 'priority') promptValue('Priority', 'priority', 'priority');
              if (key === 'abandon') {
                promptValue('Abandon reason', 'abandon', 'reason', onClose);
              }
            },
          }}>
            <Button icon={<MoreOutlined />}>More Actions</Button>
          </Dropdown>
          <IconBtn label="Đóng" onClick={onClose}><CloseOutlined /></IconBtn>
        </div>
      </div>
      <div className="work-detail-meta">
        <span className="badge">Task</span>
        <span title="Assignee">
          <UserOutlined aria-hidden /> {text(assignee)}
        </span>
        {task.dueDate && (
          <span title="Due">
            <CalendarOutlined aria-hidden /> {fmt(task.dueDate)}
          </span>
        )}
        {priority != null && priority !== '' && (
          <span title="Priority">
            <FlagOutlined aria-hidden /> {text(priority)}
          </span>
        )}
      </div>
      <SlaDetail sla={sla} />
      {loading && !detail && <EditorLoading />}
      <Tabs className="work-detail-tabs" activeKey={activeTab}
        onChange={setActiveTab} items={[
          { key: 'form', label: 'Form', children: formContent },
          {
            key: 'comments', label: `Comments (${comments.length})`,
            children: (
              <div>
                {comments.map((c) => (
                  <p key={text(c.id)}>
                    <b>{text(c.userId)}</b> · {text(c.message)}
                    <span className="muted"> {fmt(c.time)}</span>
                  </p>
                ))}
                {comments.length === 0 && !loading && (
                  <p className="muted work-empty">Chưa có comment.</p>
                )}
                <div className="row">
                  <Input value={comment}
                    onChange={(e) => setComment(e.target.value)}
                    placeholder="@user …" aria-label="Comment" />
                  <Button icon={<PlusOutlined />} disabled={!comment.trim()}
                    onClick={() => void guard(async () => {
                      await workApi.addTaskComment(
                        identity, task.taskId, comment);
                      setComment('');
                      await load();
                    })}>Add</Button>
                </div>
              </div>
            ),
          },
          {
            key: 'people', label: 'People', children: (
              <div>
                <p>
                  Assignee: <b>{text(people.assignee)}</b>
                  {' · '}Owner: {text(people.owner)}
                </p>
                <p>
                  Candidate: {[
                    ...(people.candidateUsers as string[] ?? []),
                    ...(people.candidateGroups as string[] ?? []),
                  ].join(', ') || '—'}
                </p>
                <p>
                  Watchers: {(people.watchers as string[] ?? []).map((w) => (
                    <Tag key={w} closable onClose={() => void guard(async () => {
                      setDetail(await workApi.taskWatcher(
                        identity, task.taskId, { userId: w, remove: true }));
                    })}>{w}</Tag>
                  ))}
                </p>
                <div className="row">
                  <Input value={watcher}
                    onChange={(e) => setWatcher(e.target.value)}
                    placeholder="Watcher" aria-label="Watcher" />
                  <Button icon={<PlusOutlined />} disabled={!watcher.trim()}
                    onClick={() => void guard(async () => {
                      setDetail(await workApi.taskWatcher(
                        identity, task.taskId, { userId: watcher.trim() }));
                      setWatcher('');
                    })}>Add</Button>
                </div>
              </div>
            ),
          },
          {
            key: 'subtasks', label: `Sub-items (${subtasks.length})`,
            children: (
              <div>
                {subtasks.map((s) => (
                  <div key={text(s.taskId)} className="row"
                    style={{ justifyContent: 'space-between' }}>
                    <span>{text(s.name)} · {text(s.assignee)}</span>
                    <Button size="small" icon={<CheckOutlined />}
                      onClick={() => void guard(async () => {
                        await workApi.taskAction(
                          identity, text(s.taskId), { action: 'complete' });
                        await load();
                        onChanged();
                      })}>Complete</Button>
                  </div>
                ))}
                {subtasks.length === 0 && !loading && (
                  <p className="muted work-empty">Chưa có sub-item.</p>
                )}
                <div className="row">
                  <Input value={subtask}
                    onChange={(e) => setSubtask(e.target.value)}
                    placeholder="Subtask" aria-label="Subtask" />
                  <Button icon={<PlusOutlined />} disabled={!subtask.trim()}
                    onClick={() => void guard(async () => {
                      await workApi.createSubtask(
                        identity, task.taskId, { name: subtask.trim() });
                      setSubtask('');
                      await load();
                      onChanged();
                    })}>Add</Button>
                </div>
              </div>
            ),
          },
          {
            key: 'documents', label: `Documents (${documents.length})`,
            children: (
              <div>
                {documents.map((d) => (
                  <p key={text(d.id)}>
                    <a href={taskDocumentContentUrl(task.taskId, text(d.id))}
                      target="_blank" rel="noreferrer">{text(d.name)}</a>
                    <span className="muted"> {text(d.type)} · {text(d.userId)}</span>
                  </p>
                ))}
                {documents.length === 0 && !loading && (
                  <p className="muted work-empty">Chưa có document.</p>
                )}
                <label className="btn">
                  <UploadOutlined /> Upload
                  <input type="file" hidden aria-label="Upload document"
                    onChange={(e) => {
                      const f = e.target.files?.[0];
                      if (f) void upload(f);
                    }} />
                </label>
              </div>
            ),
          },
          {
            key: 'audit', label: 'Audit trail', children: (
              <div>
                {history.map((h, i) => (
                  <p key={i}>
                    <Tag>{text(h.type)}</Tag>{text(h.detail)}
                    <span className="muted"> {text(h.userId)} · {fmt(h.time)}</span>
                  </p>
                ))}
                {history.length === 0 && !loading && (
                  <p className="muted work-empty">Chưa có audit.</p>
                )}
              </div>
            ),
          },
          {
            key: 'history', label: 'History', children: (
              <div>
                {history.map((h, i) => (
                  <p key={i}>
                    {fmt(h.time)} · {text(h.type)} · {text(h.detail)}
                  </p>
                ))}
                {history.length === 0 && !loading && (
                  <p className="muted work-empty">Chưa có history.</p>
                )}
              </div>
            ),
          },
        ]} />
    </section>
  );
}
