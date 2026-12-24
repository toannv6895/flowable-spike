import { formatDateTime, t as tr } from '../i18n';
import { ReactNode, useCallback, useEffect, useRef, useState } from 'react';
import {
  Button, DatePicker, Dropdown, Input, Modal, Select, Tabs, Tag,
} from 'antd';
import dayjs from 'dayjs';
import {
  CalendarOutlined, CheckOutlined, CloseOutlined, DeleteOutlined,
  DownOutlined, FlagOutlined, MoreOutlined, UserOutlined,
} from '@ant-design/icons';
import { Identity } from '../api/types';
import { describeError, documentsApi, workApi } from '../formspike/api';
import { isRecord, normalizeWorkSla, WorkTask } from '../formspike/normalize';
import { SlaDetail } from './sla/SlaIndicator';
import { taskDocumentContentUrl } from '../formspike/constants';
import { assignmentApi } from './assignment/api';
import { saveBlob } from './documents/blob';
import {
  assigneeDisplayLabel, canTask, isCompletedTask, isUnassignedTask,
  mergeTaskDetail,
  personLabel, priorityLabel,
  taskBadge, taskBadgeLabel, taskHistoryDetail, taskHistoryLabel,
} from './taskLogic';
import { EditorLoading, tabsMoreProps, toastApiError, toastError, toastSuccess } from './ui';
import { Btn, IconBtn as DsIconBtn } from '../ui';
import { CanonicalIcon } from '../icons';
import { CommentsPanel } from './comments/CommentsPanel';
import { RecordApprovalPanel } from './RecordApprovalPanel';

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
  onChanged, getFormValues, onCompleted, onClaimed, onDetailLoaded,
  onNotFound, hasForm = true, headerActions }: {
  identity: Identity;
  task: WorkTask;
  formContent: ReactNode;
  onClose: () => void;
  onChanged: () => void;
  /** Detail thật đã tải: cha đồng bộ card list + grid tóm tắt
   * (placeholder deep-link không còn ghi sai assignee). */
  onDetailLoaded?: (task: WorkTask) => void;
  getFormValues?: () => Record<string, unknown>;
  onCompleted?: (nextTaskId: string | null) => void;
  onClaimed?: () => void;
  /** Detail 404 (link hỏng/khác tenant): cha bỏ placeholder + toast. */
  onNotFound?: (taskId: string) => void;
  /** False when no form is attached: Save would save nothing. */
  hasForm?: boolean;
  /** Scope actions grouped into the header row, not an orphan row. */
  headerActions?: ReactNode;
}) {
  const [detail, setDetail] = useState<Row | null>(null);
  // Detail thuộc task nào: đổi hash filter+id lúc panel đang mở
  // thì render đầu tiên vẫn giữ detail/loading của task cũ, gate
  // theo cờ loading lọt và form pane placeholder (formKey
  // chưa biết) dò endpoint nhận 404 (wave1 runtime-2 reopen).
  const [detailFor, setDetailFor] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [activeTab, setActiveTab] = useState('form');
  const [commentCount, setCommentCount] = useState<number | null>(null);
  const [subName, setSubName] = useState('');
  const [subAssignee, setSubAssignee] = useState<string | undefined>();
  const [subDue, setSubDue] = useState('');
  const [subDescription, setSubDescription] = useState('');
  const [person, setPerson] = useState<string | undefined>();
  const [userOptions, setUserOptions] = useState<
    { value: string; label: string }[]>([]);
  const [docSort, setDocSort] = useState<'name' | 'date'>('date');
  const [busy, setBusy] = useState(false);
  const uploadInputRef = useRef<HTMLInputElement>(null);
  // Synchronous guard: state updates are async, so a double-click
  // on Complete/Claim would otherwise fire two requests and show
  // a success toast plus a conflict toast (wave1 ui-1).
  const busyRef = useRef(false);
  const beginBusy = () => {
    if (busyRef.current) return false;
    busyRef.current = true;
    setBusy(true);
    return true;
  };
  const endBusy = () => {
    busyRef.current = false;
    setBusy(false);
  };
  // Controlled prompt modal (inside the theme provider, unlike
  // Modal.confirm): OK stays disabled until a value is chosen and
  // the error sits at the field, not as a pageerror.
  const [prompt, setPrompt] = useState<{
    title: string; action: string; key: string;
    kind: 'input' | 'select' | 'confirm'; okText?: string;
    note?: string;
    done?: (result: Row) => void;
  } | null>(null);
  const [promptValueState, setPromptValueState] = useState<
    string | undefined>(undefined);
  const [promptTouched, setPromptTouched] = useState(false);

  // Mọi đường nhận detail (load, thêm/gỡ người) đều báo lên cha
  // để mọi bề mặt cùng một dữ liệu.
  const applyDetail = useCallback((next: Row) => {
    setDetail(next);
    setDetailFor(task.taskId);
    const row = isRecord(next.task) ? next.task : {};
    const peopleRow = isRecord(next.people) ? next.people : {};
    onDetailLoaded?.(mergeTaskDetail(task, row, peopleRow));
    // task là placeholder/list row lúc mở; merge theo id hiện tại.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [task.taskId, onDetailLoaded]);

  const load = useCallback(async () => {
    try {
      applyDetail(await workApi.taskDetail(identity, task.taskId));
    } catch (e) {
      // Detail lỗi: coi như đã settled cho task này để form pane
      // không kẹt spinner (hành vi cũ sau khi load xong).
      setDetailFor(task.taskId);
      const status = (e as { status?: unknown })?.status;
      if (status === 404) {
        // Không dựng task ma từ placeholder: báo cha gỡ lựa chọn,
        // toast sạch + về danh sách thật (wave1b adv-1).
        onNotFound?.(task.taskId);
      } else {
        toastError(describeError(e));
      }
    } finally {
      setLoading(false);
    }
  }, [identity, task.taskId, applyDetail, onNotFound]);
  // Chỉ tải lại khi đổi task/identity: load đổi identity mỗi lần
  // cha render (callback inline) mà effect theo [load] thì detail
  // fetch lặp vô hạn, header action chớp tắt (wave1b fresh).
  const loadRef = useRef(load);
  loadRef.current = load;
  useEffect(() => {
    setDetail(null);
    setLoading(true);
    setActiveTab('form');
    void loadRef.current();
  }, [task.taskId, identity.tenant, identity.user, identity.groups]);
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
  const documents = rows(detail?.documents);
  const history = rows(detail?.history);
  const permissions = list(detail?.permissions);
  const completed = isCompletedTask({
    state: (detailTask.state as string) ?? task.state,
    endTime: (detailTask.endTime as string) ?? task.endTime,
  });
  const assignee = (people.assignee as string | null) ?? task.assignee;
  const taskStatus = (detailTask.status as string | undefined)
    ?? task.status;
  const unassigned = isUnassignedTask({
    assignee, state: completed ? 'completed' : 'open', endTime: null,
    status: taskStatus,
  });
  const sla = task.sla ?? normalizeWorkSla(detailTask.sla);
  const priority = detailTask.priority ?? task.priority;
  const name = text(detailTask.name ?? task.name);
  const rootName = text(detailTask.rootName ?? task.rootName);
  const parentName = text(detailTask.parentName ?? task.parentName);
  const fmt = (v: unknown) => {
    if (v == null || v === '') return '—';
    const d = new Date(String(v));
    return Number.isNaN(d.getTime()) ? '—' : formatDateTime(d, {
      day: '2-digit', month: '2-digit', year: 'numeric',
      hour: '2-digit', minute: '2-digit',
    });
  };
  const can = (permission: string) =>
    canTask(permissions, permission, completed);

  const act = async (body: Row, done?: (result: Row) => void) => {
    if (!beginBusy()) return null;
    try {
      const result = await workApi.taskAction(identity, task.taskId, body);
      if (result.saved === false) {
        toastError(tr('work.nothingToSave'));
      } else {
        toastSuccess(body.action === 'complete'
          ? tr('work.completedTask')
          : body.action === 'resolve'
            ? tr('work.resolvedToOwner')
            : tr('work.taskUpdated'));
      }
      onChanged();
      if (done) done(result); else await load();
      return result;
    } catch (e) {
      toastApiError(e);
      return null;
    } finally {
      endBusy();
    }
  };

  const openPrompt = (next: NonNullable<typeof prompt>) => {
    setPromptValueState(undefined);
    setPromptTouched(false);
    setPrompt(next);
  };

  const promptValue = (title: string, action: string, key: string,
    done?: (result: Row) => void) => openPrompt({
      title, action, key, kind: 'input', done,
    });

  const promptDelegate = () => {
    // Resolve trả việc về owner [docs]; owner khác người đang giao
    // thì nói rõ trước khi xác nhận, không mất việc lặng lẽ (adv-1).
    const ownerId = text(people.owner ?? detailTask.owner);
    const owner = personLabel(ownerId, userOptions);
    openPrompt({
      title: tr('work.delegateTo'), action: 'delegate',
      key: 'assignee', kind: 'select',
      note: ownerId && ownerId !== '—' && ownerId !== identity.user
        ? tr('work.delegateReturnsTo', [owner]) : undefined,
    });
  };

  // Claim is reversible (unclaim), so one click + toast; no
  // confirm modal in the way of every task.
  const claim = () => {
    if (!beginBusy()) return;
    void (async () => {
      try {
        await workApi.claimTask(identity, task.taskId);
        toastSuccess(tr('work.claimedTask'));
        if (onClaimed) onClaimed(); else onChanged();
        await load();
      } catch (e) {
        toastError(describeError(e));
      } finally {
        endBusy();
      }
    })();
  };

  const saveDraft = () => void act({
    action: 'save',
    variables: getFormValues?.() ?? {},
  });

  const complete = () => {
    if (task.formKey || detailTask.formKey) {
      setActiveTab('form');
      // Hoàn thành đi qua đúng nút kết quả chính của form: submit
      // validate hiện lỗi đỏ tại từng trường thiếu + toast nêu
      // trường cần sửa, không chỉ nhảy focus im lặng (wave1b ui-1;
      // NN/g lỗi cạnh trường). Nút ignoreValidation (Từ chối)
      // không phải đường Hoàn thành.
      window.setTimeout(() => {
        const outcome = document.querySelector<HTMLElement>(
          '.work-form-pane .flw-outcome-btn.ant-btn-primary:not([disabled])');
        if (outcome) {
          outcome.click();
          return;
        }
        toastError(tr('work.completeNeedsForm'));
      }, 50);
      return;
    }
    // No form to fill: complete is irreversible, so confirm first
    // naming the consequence (wave1 ui-8; NN/g #3/#5). A PENDING
    // delegation resolves back to the owner instead.
    const pending = detailTask.delegationState === 'PENDING'
      || task.delegationState === 'PENDING';
    openPrompt({
      title: pending ? tr('work.resolveTask')
        : tr('work.completeTask'),
      action: pending ? 'resolve' : 'complete',
      key: 'complete', kind: 'confirm',
      okText: pending ? tr('work.resolveTask')
        : tr('common.complete'),
      note: pending ? tr('work.resolveConfirmNote')
        : tr('work.completeConfirmNote'),
      done: (result) => {
      if (result.resolved === true && result.completed === false) {
        // Resolved back to owner: stay on the task, refresh.
        void load();
        return;
      }
      const nextTaskId = typeof result.nextTaskId === 'string'
        ? result.nextTaskId : null;
      if (onCompleted) onCompleted(nextTaskId); else onClose();
      },
    });
  };

  const promptNeedsValue = prompt?.kind !== 'confirm';
  const promptValid = !promptNeedsValue
    || (promptValueState != null && promptValueState.trim() !== '');
  const submitPrompt = async () => {
    if (!prompt || !promptValid) {
      setPromptTouched(true);
      return;
    }
    const current = prompt;
    setPrompt(null);
    if (current.action === 'claim') {
      if (!beginBusy()) return;
      try {
        await workApi.claimTask(identity, task.taskId);
        toastSuccess(tr('work.claimedTask'));
        if (onClaimed) onClaimed(); else onChanged();
        await load();
      } catch (e) {
        toastError(describeError(e));
      } finally {
        endBusy();
      }
      return;
    }
    await act(current.kind === 'confirm'
      ? { action: current.action }
      : {
          action: current.action,
          [current.key]: current.key === 'priority'
            ? Number(promptValueState) : promptValueState,
        }, current.done);
  };

  const upload = async (file: File) => {
    const buf = await file.arrayBuffer();
    let binary = '';
    new Uint8Array(buf).forEach((b) => { binary += String.fromCharCode(b); });
    if (!beginBusy()) return;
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
      endBusy();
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
    { key: 'form', get label() { return tr('common.form'); },
      // Placeholder deep-link/search chưa biết formKey: chờ detail
      // (mang formKey thật) rồi mới mount form pane, không dò
      // endpoint form nhận 404 (wave1 runtime-2).
      children: detailFor !== task.taskId
        ? <EditorLoading /> : formContent },
    ...(can('task.comment.view') ? [{
      key: 'comments',
      label: !commentCount ? tr('work.comment')
        : tr('work.comments', [commentCount]),
      children: (
        <CommentsPanel showHeading={false} identity={identity} scopeType="TASK"
          scopeId={task.taskId}
          readOnly={completed || !can('task.comment.create')}
          participants={[
            ...userOptions.map((o) => ({ id: o.value, label: o.label })),
            ...[assignee, text(people.owner),
              ...list(people.candidateUsers),
              ...list(people.participants ?? people.watchers)]
              .filter((id): id is string => Boolean(id) && id !== '—')
              .map((id) => ({ id, label: personLabel(id, userOptions) })),
          ]}
          onCountChange={setCommentCount} />
      ),
    }] : []),
    ...(can('task.identitylink.view') ? [{
      key: 'people', label: tr('work.people'), children: (
        <div>
          <p>
            {tr('work.assignee')} <b>{personLabel(assignee, userOptions)}</b>
            {' · '}{tr('work.owner')} {personLabel(text(people.owner), userOptions)}
          </p>
          <p>
            {tr('work.candidate4b16')}{' '}
            {list(people.candidateUsers).map((personId) => (
              <Tag key={personId}
                closable={!completed && can('task.identitylink.delete')}
                onClose={() => void guard(async () => {
                  applyDetail(await workApi.taskWatcher(
                    identity, task.taskId,
                    { userId: personId, remove: true, type: 'candidate' }));
                })}>{personLabel(personId, userOptions)}</Tag>
            ))}
            {list(people.candidateGroups).join(', ')}
            {list(people.candidateUsers).length === 0
              && list(people.candidateGroups).length === 0 ? '—' : null}
          </p>
          {list(people.participants ?? people.watchers).length > 0 && (
          <p>
            {tr('work.participants')}{' '}
            {list(people.participants ?? people.watchers)
              .map((id) => personLabel(id, userOptions)).join(', ')}
          </p>
          )}
          {can('task.identitylink.create') && (
            <div className="row">
              <Select showSearch allowClear value={person}
                placeholder={tr('work.select')} aria-label={tr('work.addPerson')}
                options={userOptions} style={{ minWidth: 220 }}
                onChange={(value) => setPerson(value)} />
              <Btn variant="secondary" disabled={!person}
                onClick={() => void guard(async () => {
                  applyDetail(await workApi.taskWatcher(
                    identity, task.taskId,
                    { userId: person, type: 'candidate' }));
                  setPerson(undefined);
                })}>{tr('common.add9b1c')}</Btn>
            </div>
          )}
        </div>
      ),
    }] : []),
    {
      key: 'subtasks', label: <span className="work-tab-secondary">{subtasks.length ? tr('work.subItemsCount', [subtasks.length]) : tr('work.subItems')}</span>,
      children: (
        <div>
          {subtasks.map((s) => (
            <div key={text(s.taskId)} className="row"
              style={{ justifyContent: 'space-between' }}>
              <span>
                {text(s.name)} · {personLabel(text(s.assignee), userOptions)}
                {' '}<span className="task-badge">{s.state === 'completed'
                  ? tr('common.completed') : tr('common.open')}</span>
              </span>
              {s.state !== 'completed' && !completed && (
                <Btn variant="secondary" size="sm"
                  onClick={() => void guard(async () => {
                    await workApi.taskAction(
                      identity, text(s.taskId), { action: 'complete' });
                    await load();
                    onChanged();
                  })}>{tr('common.complete')}</Btn>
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
              <DatePicker showTime format="DD/MM/YYYY HH:mm"
                value={subDue ? dayjs(subDue) : null}
                aria-label={tr('work.subtaskDueDate')}
                onChange={(value) => setSubDue(
                  value ? value.toISOString() : '')} />
              <Input.TextArea value={subDescription}
                placeholder={tr('common.description')} aria-label={tr('work.subtaskDescription')}
                onChange={(e) => setSubDescription(e.target.value)} />
              <Btn variant="secondary" disabled={!subName.trim()}
                onClick={() => void guard(async () => {
                  await workApi.createSubtask(identity, task.taskId, {
                    name: subName.trim(),
                    ...(subAssignee ? { assignee: subAssignee } : {}),
                    ...(subDue ? { dueDate: subDue } : {}),
                    ...(subDescription
                      ? { description: subDescription } : {}),
                  });
                  setSubName('');
                  setSubAssignee(undefined);
                  setSubDue('');
                  setSubDescription('');
                  await load();
                  onChanged();
                })}>{tr('work.createSubtask')}</Btn>
            </div>
          )}
        </div>
      ),
    },
    ...(can('task.document.view') ? [{
      key: 'documents', label: <span className="work-tab-secondary">{documents.length ? `${tr('common.documents')} (${documents.length})` : tr('common.documents')}</span>,
      children: (
        <div>
          <div className="row" style={{ marginBottom: 8 }}>
            {can('task.document.create') && (
              <>
                <Btn variant="secondary"
                  icon={<CanonicalIcon action="upload" />}
                  dataIcon="upload"
                  aria-label={tr('work.uploadDocument')}
                  onClick={() => uploadInputRef.current?.click()}>
                  {tr('work.uploadFile')}
                </Btn>
                <input ref={uploadInputRef} type="file" hidden
                  aria-label={tr('work.uploadDocument')} tabIndex={-1}
                  onChange={(e) => {
                    const f = e.target.files?.[0];
                    e.target.value = '';
                    if (f) void upload(f);
                  }} />
              </>
            )}
            {folderId && documents.length > 0 && (
              <Btn variant="secondary"
                onClick={() => void guard(async () => {
                  saveBlob(
                    await documentsApi.downloadFolderZip(identity, folderId),
                    `${name}.zip`);
                })}>{tr('work.downloadAll')}</Btn>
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
                      <Btn variant="ghost" size="sm" className="work-doc-sort"
                        onClick={() => setDocSort('name')}>{tr('common.name60f6')}</Btn>
                    </th>
                    <th>{tr('work.by')}</th><th>{tr('common.type')}</th>
                    <th>
                      <Btn variant="ghost" size="sm" className="work-doc-sort"
                        onClick={() => setDocSort('date')}>{tr('work.date')}</Btn>
                    </th>
                  </tr>
                </thead>
                <tbody>
                  {sortedDocuments.map((d) => (
                    <tr key={text(d.id)} data-row="work.document">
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
      key: 'history', label: <span className="work-tab-secondary">{tr('common.history')}</span>, children: (
        <div>
          {history.map((h, i) => (
            <p key={i}>
              <Tag>{taskHistoryLabel(h.type)}</Tag>
              {personLabel(text(h.userId), userOptions)} · {fmt(h.time)}
              {taskHistoryDetail(h.detail) ? <span className="muted"> · {taskHistoryDetail(h.detail)}</span> : null}
            </p>
          ))}
          {history.length === 0 && !loading && (
            <p className="muted work-empty">{tr('work.noHistoryYet')}</p>
          )}
        </div>
      ),
    },
  ];

  // IA tab như case detail: Biểu mẫu/Bình luận/Người luôn hiện;
  // Mục con/Tài liệu/Lịch sử gom vào menu "Thêm tab" có nhãn, tab
  // phụ đang mở hiện thành tab thật cạnh menu.
  const moreTabItems = [
    { key: 'subtasks', label: subtasks.length
      ? tr('work.subItemsCount', [subtasks.length]) : tr('work.subItems') },
    ...(can('task.document.view') ? [{
      key: 'documents', label: documents.length
        ? `${tr('common.documents')} (${documents.length})`
        : tr('common.documents'),
    }] : []),
    { key: 'history', label: tr('common.history') },
  ];
  const activeMoreTab = moreTabItems.find((item) => item.key === activeTab);
  const visibleTabItems = tabItems.filter((item) => item.key === activeTab
    || !moreTabItems.some((more) => more.key === item.key));

  // Card detail giãn hết cột tới cùng mốc đáy với sidebar/list
  // như case detail (wave1b runtime-1, sổ tay §5.3/§8.3): không
  // form thì vùng tab + hộp tóm tắt giãn theo card, không để nửa
  // dưới cột là nền xám trống không khung.
  return (
    <section className="card work-detail-card" data-region="work.taskDetail"
      aria-label={tr('work.taskDetail')}>
      {(rootName !== '—' || parentName !== '—') && (
        <div className="task-breadcrumb" title={name}>
          {[rootName, parentName].filter((part) => part !== '—')
            .join(' / ')}
          {' / '}{name}
        </div>
      )}
      <div className="row work-detail-head">
        <h2 className="work-detail-title" title={name}>{name}</h2>
        <div className="row" style={{ flexWrap: 'wrap' }}>
          {!completed && unassigned && (
            <Btn variant="primary" loading={busy} onClick={claim}>
              {tr('work.claim')}
            </Btn>
          )}
          {!completed && !unassigned && can('task.complete') && (
            <>
              {hasForm && (
              <Btn variant="secondary" loading={busy}
                onClick={saveDraft}>
                {tr('common.save')}
              </Btn>
              )}
              <Btn variant="primary" loading={busy}
                icon={<CanonicalIcon action="check" context="primary" />}
                dataIcon="check"
                onClick={complete}>
                {(detailTask.delegationState === 'PENDING'
                  || task.delegationState === 'PENDING')
                  ? tr('work.resolveTask') : tr('common.complete')}
              </Btn>
            </>
          )}
          {!completed && (can('task.name.edit')
            || can('task.change-assignee') || can('task.edit')
            || can('task.delete')) && (
            <Dropdown trigger={['click']} menu={{
              items: [
                ...(can('task.name.edit')
                  ? [{ key: 'rename', label: tr('work.rename') }] : []),
                ...(can('task.change-assignee') ? [
                  // State-aware menu: nobody holds an unassigned
                  // task, so there is nothing to unclaim (ui-2).
                  ...(unassigned ? [] : [
                    { key: 'unclaim', label: tr('work.unclaim') },
                  ]),
                  { key: 'delegate', label: tr('work.delegate') },
                ] : []),
                ...(can('task.edit')
                  ? [{ key: 'priority', label: tr('work.priorityff08') }]
                  : []),
                ...(can('task.delete') ? [
                  { type: 'divider' as const },
                  {
                    key: 'abandon', label: tr('work.abandon8da1'),
                    danger: true, icon: <DeleteOutlined />,
                  },
                ] : []),
              ],
              onClick: ({ key }) => {
                if (key === 'rename') promptValue(tr('work.renameTask'), 'rename', 'name');
                if (key === 'unclaim') void act({ action: 'unclaim' });
                if (key === 'delegate') promptDelegate();
                if (key === 'priority') promptValue(tr('work.priority'), 'priority', 'priority');
                if (key === 'abandon') {
                  promptValue(tr('work.abandonReason'), 'abandon', 'reason',
                    () => onClose());
                }
              },
            }}>
              <Button icon={<MoreOutlined />}
                aria-label={tr('work.moreActions')}
                title={tr('work.moreActions')} />
            </Dropdown>
          )}
          {headerActions}
          <DsIconBtn label={tr('common.close')}
            icon={<CloseOutlined aria-hidden />} dataIcon="close"
            onClick={onClose} />
        </div>
      </div>
      <div className="work-detail-meta">
        <span className={`task-badge task-badge-${taskBadge({
          state: (detailTask.state as string) ?? task.state,
          endTime: (detailTask.endTime as string) ?? task.endTime, dueDate: task.dueDate,
          overdue: task.overdue,
        }).toLowerCase()}`}>
          {taskBadgeLabel(taskBadge({
            state: (detailTask.state as string) ?? task.state,
            endTime: (detailTask.endTime as string) ?? task.endTime, dueDate: task.dueDate,
            overdue: task.overdue,
          }))}
        </span>
        <span title={tr('common.assignee')}>
          <UserOutlined aria-hidden />{' '}
          {completed || !can('task.change-assignee')
            ? assigneeDisplayLabel(
                { assignee, status: taskStatus }, userOptions)
            : (
              <Select showSearch allowClear size="small"
                value={assignee ?? undefined} placeholder={tr('work.nobody')}
                aria-label={tr('common.assignee')}
                options={assignee
                    && !userOptions.some((o) => o.value === assignee)
                  ? [{ value: assignee,
                      label: personLabel(assignee, userOptions) },
                    ...userOptions]
                  : userOptions}
                style={{ minWidth: 150 }}
                onChange={(value) => void act({
                  action: 'reassign', assignee: value ?? null,
                })} />
            )}
        </span>
        {!completed && (
        <span title={tr('form.due')}>
          <CalendarOutlined aria-hidden />{' '}
          {!can('task.edit')
            ? (task.dueDate ? fmt(task.dueDate) : tr('work.noDueDate'))
            : (
              <DatePicker showTime size="small"
                format="DD/MM/YYYY HH:mm"
                aria-label={tr('common.dueDate')} style={{ width: 190 }}
                value={task.dueDate ? dayjs(task.dueDate) : null}
                onChange={(value) => void act({
                  action: 'dueDate',
                  dueDate: value ? value.toISOString() : null,
                })} />
            )}
        </span>
        )}
        {completed && detailTask.endTime != null && (
          <span title={((detailTask.state as string) ?? task.state)
              === 'abandoned'
            ? tr('work.abandonedState') : tr('common.completed')}>
            <CheckOutlined aria-hidden /> {fmt(detailTask.endTime)}
          </span>
        )}
        {priority != null && priority !== '' && (
          <span className="work-priority-meta" title={tr('work.priority')}>
            <FlagOutlined aria-hidden />
            {' '}{tr('work.priorityLabel', [priorityLabel(priority)])}
          </span>
        )}
      </div>
      <SlaDetail sla={sla} hideCompletionDue />
      <RecordApprovalPanel identity={identity} taskId={task.taskId}
        onChanged={onChanged} />
      {loading && !detail && activeTab !== 'form' && <EditorLoading />}
      <Tabs className="work-detail-tabs" activeKey={activeTab}
        tabBarExtraContent={{ right: (
          <Dropdown trigger={['click']} placement="bottomRight" menu={{
            items: moreTabItems,
            selectedKeys: activeMoreTab ? [activeMoreTab.key] : [],
            onClick: ({ key }) => setActiveTab(key),
          }}>
            <Button size="small"
              className={`work-tabs-more-btn${activeMoreTab ? ' active' : ''}`}
              aria-haspopup="menu">
              {activeMoreTab ? activeMoreTab.label : tr('work.tabsMore')}
              {' '}<DownOutlined aria-hidden />
            </Button>
          </Dropdown>
        ) }}
        locale={{ dropdownAriaLabel: tr('work.tabsMore') }}
        more={tabsMoreProps(tr('work.tabsMore'))}
        onChange={setActiveTab} items={visibleTabItems} />
      <Modal centered open={prompt != null} title={prompt?.title}
        onCancel={() => setPrompt(null)}
        onOk={() => void submitPrompt()}
        okText={prompt?.okText}
        okButtonProps={{ disabled: !promptValid, loading: busy }}
        destroyOnHidden>
        {prompt?.kind === 'select' && (
          <>
            <Select showSearch allowClear style={{ width: '100%' }}
              placeholder={tr('work.select')}
              aria-label={prompt.title} options={userOptions}
              status={promptTouched && !promptValid ? 'error' : undefined}
              value={promptValueState}
              onChange={(selected) => {
                setPromptValueState(selected);
                setPromptTouched(true);
              }} />
            {prompt.note && (
              <p className="muted work-delegate-note">{prompt.note}</p>
            )}
            {promptTouched && !promptValid && (
              <p className="field-error" role="alert">
                {tr('work.delegateRequired')}
              </p>
            )}
          </>
        )}
        {prompt?.kind === 'confirm' && prompt.note && (
          <p className="muted work-delegate-note">{prompt.note}</p>
        )}
        {prompt?.kind === 'input' && (
          <Input aria-label={prompt.title} autoFocus
            type={prompt.key === 'priority' ? 'number' : 'text'}
            min={prompt.key === 'priority' ? 0 : undefined}
            max={prompt.key === 'priority' ? 100 : undefined}
            value={promptValueState ?? ''}
            onChange={(e) => {
              setPromptValueState(e.target.value);
              setPromptTouched(true);
            }}
            onPressEnter={() => void submitPrompt()} />
        )}
      </Modal>
    </section>
  );
}
