import { useCallback, useEffect, useState } from 'react';
import { Button, Dropdown, Input, Modal, Tabs, Tag, message } from 'antd';
import {
  CheckOutlined, CloseOutlined, DeleteOutlined, MoreOutlined,
  PlusOutlined, SaveOutlined, UploadOutlined,
} from '@ant-design/icons';
import { Identity } from '../api/types';
import { describeError, workApi } from '../formspike/api';
import { isRecord, normalizeWorkSla, WorkTask } from '../formspike/normalize';
import { SlaDetail } from './sla/SlaIndicator';
import { formatDurationSeconds } from './sla/slaIndicator';
import { taskDocumentContentUrl } from '../formspike/constants';
import { IconBtn } from './ui';

type Row = Record<string, unknown>;
const rows = (v: unknown): Row[] => Array.isArray(v) ? v.filter(isRecord) : [];
const text = (v: unknown): string => v == null ? '—' : String(v);

/** Task detail: actions + Comments/People/Subtasks/Documents/Audit/History. */
export function TaskDetailPanel({ identity, task, onClose, onChanged, onOpenForm }: {
  identity: Identity;
  task: WorkTask;
  onClose: () => void;
  onChanged: () => void;
  onOpenForm: () => void;
}) {
  const [detail, setDetail] = useState<Row | null>(null);
  const [comment, setComment] = useState('');
  const [subtask, setSubtask] = useState('');
  const [watcher, setWatcher] = useState('');
  const [busy, setBusy] = useState(false);

  const load = useCallback(async () => {
    try { setDetail(await workApi.taskDetail(identity, task.taskId)); }
    catch (e) { void message.error(describeError(e)); }
  }, [identity, task.taskId]);
  useEffect(() => { void load(); }, [load]);

  const act = async (body: Row, done?: () => void) => {
    setBusy(true);
    try {
      await workApi.taskAction(identity, task.taskId, body);
      void message.success('✓');
      onChanged();
      if (done) done(); else await load();
    } catch (e) { void message.error(describeError(e)); }
    finally { setBusy(false); }
  };

  const promptValue = (title: string, action: string, key: string) => {
    let value = '';
    Modal.confirm({
      title,
      content: <Input onChange={(e) => { value = e.target.value; }} />,
      onOk: () => act({ action, [key]: value }),
    });
  };

  const people = isRecord(detail?.people) ? detail.people : {};
  const subtasks = rows(detail?.subtasks);
  const comments = rows(detail?.comments);
  const documents = rows(detail?.documents);
  const history = rows(detail?.history);
  const detailTask = isRecord(detail?.task) ? detail.task : {};
  const sla = task.sla ?? normalizeWorkSla(detailTask.sla);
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
      await load(); onChanged();
    } catch (e) { void message.error(describeError(e)); }
    finally { setBusy(false); }
  };

  return (
    <section className="card work-detail-card" style={{ marginBottom: 16 }} aria-label="Task detail">
      <div className="row" style={{ justifyContent: 'space-between', flexWrap: 'wrap' }}>
        <h2 style={{ margin: 0 }}>{task.name}</h2>
        <div className="row" style={{ flexWrap: 'wrap' }}>
          <Button icon={<SaveOutlined />} loading={busy}
            onClick={() => void act({ action: 'save', variables: { draftSavedAt: new Date().toISOString() } })}>
            Save
          </Button>
          <Button type="primary" icon={<CheckOutlined />} loading={busy}
            onClick={() => task.formKey ? onOpenForm()
              : Modal.confirm({ title: 'Complete task?',
                onOk: () => act({ action: 'complete' }, onClose) })}>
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
              { key: 'abandon', label: 'Abandon…', danger: true, icon: <DeleteOutlined /> },
            ],
            onClick: ({ key }) => {
              if (key === 'claim') void workApi.claimTask(identity, task.taskId)
                .then(() => { onChanged(); void load(); })
                .catch((e) => void message.error(describeError(e)));
              if (key === 'unclaim') void act({ action: 'unclaim' });
              if (key === 'delegate') promptValue('Delegate to', 'delegate', 'assignee');
              if (key === 'reassign') promptValue('Reassign to', 'reassign', 'assignee');
              if (key === 'due') promptValue('Due date (ISO)', 'dueDate', 'dueDate');
              if (key === 'priority') promptValue('Priority', 'priority', 'priority');
              if (key === 'abandon') promptValue('Abandon reason', 'abandon', 'reason');
            },
          }}>
            <Button icon={<MoreOutlined />}>More Actions</Button>
          </Dropdown>
          <IconBtn label="Đóng" onClick={onClose}><CloseOutlined /></IconBtn>
        </div>
      </div>
      <div className="work-detail-meta">
        <span className="badge">Task</span>
        <span><b>Assignee:</b> {text(people.assignee ?? task.assignee)}</span>
        <span><b>Due:</b> {task.dueDate ? fmt(task.dueDate) : 'No due date'}</span>
        <span><b>Started:</b> {fmt(task.createTime)}</span>
        <span><b>Status:</b> {text(detailTask.status ?? (task.assignee ? 'assigned' : 'unassigned'))}</span>
        {task.formKey && <code className="muted">{task.formKey}</code>}
      </div>
      <SlaDetail sla={sla} />
      <Tabs className="work-detail-tabs" items={[
        { key: 'work-form', label: 'Work form', children: (
          <div>
            <div className="row" style={{ justifyContent: 'space-between' }}>
              <strong>{task.name}</strong>
              <Button type="primary" onClick={onOpenForm}>Mở form</Button>
            </div>
            <div className="work-people-grid">
              <p><b>Assignee</b><br />{text(people.assignee ?? task.assignee)}</p>
              <p><b>Owner</b><br />{text(people.owner ?? task.owner)}</p>
              <p><b>Due</b><br />{task.dueDate ? fmt(task.dueDate) : 'No due date'}</p>
              <p><b>Priority</b><br />{text(detailTask.priority ?? task.priority)}</p>
              <p><b>Form</b><br />{text(task.formKey)}</p>
              <p><b>Instance</b><br />{task.caseInstanceId ? 'Case' : task.processInstanceId ? 'Process' : '—'}</p>
              {sla && (<>
                <p><b>SLA reaction</b><br />{fmt(sla.reactionDue)}</p>
                <p><b>SLA completion</b><br />{fmt(sla.completionDue)}</p>
                <p><b>SLA suspended</b><br />{sla.suspendedAt
                  ? fmt(sla.suspendedAt)
                  : sla.suspendedTotalSeconds
                    ? formatDurationSeconds(sla.suspendedTotalSeconds) : '—'}</p>
              </>)}
            </div>
          </div>) },
        { key: 'comments', label: `Comments (${comments.length})`, children: (
          <div>
            {comments.map((c) => (
              <p key={text(c.id)}><b>{text(c.userId)}</b> · {text(c.message)}
                <span className="muted"> {text(c.time)}</span></p>
            ))}
            <div className="row">
              <Input value={comment} onChange={(e) => setComment(e.target.value)}
                placeholder="@user …" aria-label="Comment" />
              <Button icon={<PlusOutlined />} disabled={!comment.trim()} onClick={async () => {
                await workApi.addTaskComment(identity, task.taskId, comment);
                setComment(''); await load();
              }}>Add</Button>
            </div>
          </div>) },
        { key: 'people', label: 'People', children: (
          <div>
            <p>Assignee: <b>{text(people.assignee)}</b> · Owner: {text(people.owner)}</p>
            <p>Candidate: {[...(people.candidateUsers as string[] ?? []),
              ...(people.candidateGroups as string[] ?? [])].join(', ') || '—'}</p>
            <p>Watchers: {(people.watchers as string[] ?? []).map((w) => (
              <Tag key={w} closable onClose={async () => {
                setDetail(await workApi.taskWatcher(identity, task.taskId,
                  { userId: w, remove: true }));
              }}>{w}</Tag>))}</p>
            <div className="row">
              <Input value={watcher} onChange={(e) => setWatcher(e.target.value)}
                placeholder="Watcher" aria-label="Watcher" />
              <Button icon={<PlusOutlined />} disabled={!watcher.trim()} onClick={async () => {
                setDetail(await workApi.taskWatcher(identity, task.taskId,
                  { userId: watcher.trim() }));
                setWatcher('');
              }}>Add</Button>
            </div>
          </div>) },
        { key: 'subtasks', label: `Sub-items (${subtasks.length})`, children: (
          <div>
            {subtasks.map((s) => (
              <div key={text(s.taskId)} className="row" style={{ justifyContent: 'space-between' }}>
                <span>{text(s.name)} · {text(s.assignee)}</span>
                <Button size="small" icon={<CheckOutlined />} onClick={async () => {
                  await workApi.taskAction(identity, text(s.taskId), { action: 'complete' });
                  await load(); onChanged();
                }}>Complete</Button>
              </div>
            ))}
            <div className="row">
              <Input value={subtask} onChange={(e) => setSubtask(e.target.value)}
                placeholder="Subtask" aria-label="Subtask" />
              <Button icon={<PlusOutlined />} disabled={!subtask.trim()} onClick={async () => {
                await workApi.createSubtask(identity, task.taskId, { name: subtask.trim() });
                setSubtask(''); await load(); onChanged();
              }}>Add</Button>
            </div>
          </div>) },
        { key: 'documents', label: `Documents (${documents.length})`, children: (
          <div>
            {documents.map((d) => (
              <p key={text(d.id)}>
                <a href={taskDocumentContentUrl(task.taskId, text(d.id))}
                  target="_blank" rel="noreferrer">{text(d.name)}</a>
                <span className="muted"> {text(d.type)} · {text(d.userId)}</span>
              </p>
            ))}
            <label className="btn">
              <UploadOutlined /> Upload
              <input type="file" hidden aria-label="Upload document"
                onChange={(e) => { const f = e.target.files?.[0]; if (f) void upload(f); }} />
            </label>
          </div>) },
        { key: 'audit', label: 'Audit trail', children: (
          <div>{history.map((h, i) => (
            <p key={i}><Tag>{text(h.type)}</Tag>{text(h.detail)}
              <span className="muted"> {text(h.userId)} · {text(h.time)}</span></p>))}</div>) },
        { key: 'history', label: 'History', children: (
          <div>{history.map((h, i) => (
            <p key={i}>{text(h.time)} · {text(h.type)} · {text(h.detail)}</p>))}</div>) },
      ]} />
    </section>
  );
}
