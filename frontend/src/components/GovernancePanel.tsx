import { formatDateTime, t as tr } from '../i18n';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  Button, Checkbox, Input, Modal, Segmented, Select, Switch, Tabs, Tag,
} from 'antd';
import {
  BranchesOutlined, CheckOutlined, CloseOutlined, CloudDownloadOutlined,
  CloudUploadOutlined, CommentOutlined, DiffOutlined, GlobalOutlined,
  HistoryOutlined, InboxOutlined, PlusOutlined,
  ReloadOutlined, RollbackOutlined, SafetyCertificateOutlined,
  SendOutlined, TeamOutlined, UserOutlined, UsergroupAddOutlined,
} from '@ant-design/icons';
import type { Identity } from '../api/types';
import { MODEL_TYPES } from '../api/design';
import type { DesignModel } from '../api/design';
import {
  governanceApi, GovApproval, GovBranch, GovChange, GovCommit, GovDiff,
  GovEnvironment, GovInboundPromotion, GovPolicy, GovPromotion,
  GovPullRequest, GovRevision, GovRoles,
} from '../api/governance';
import {
  canDecide, changeMark, diffSummary, humanizeSegment, isInternalChange,
  revisionLabel, summarizeChanges,
} from './governanceLogic';
import { cueTabBar, IconBtn, toastApiError, toastSuccess } from './ui';

const FIELD_LABEL_KEYS: Record<string, string> = {
  name: 'gov.fieldName', label: 'gov.fieldLabel',
  labels: 'gov.fieldLabels', type: 'gov.fieldType',
  required: 'gov.fieldRequired', fields: 'gov.fieldFields',
  types: 'gov.fieldTypes', start: 'gov.fieldStart',
  description: 'gov.fieldDescription', key: 'gov.fieldKey',
  value: 'gov.fieldValue', version: 'gov.fieldVersion',
  vi: 'VI', en: 'EN',
};

function fieldLabel(segment: string): string {
  const key = FIELD_LABEL_KEYS[segment];
  if (!key) return humanizeSegment(segment);
  return key.startsWith('gov.') ? tr(key as never) : key;
}

const STATUS_LABEL_KEYS: Record<string, string> = {
  PENDING: 'gov.statusPending', DEPLOYED: 'gov.statusDeployed',
  REJECTED: 'gov.statusRejected', FAILED: 'gov.statusFailed',
  APPROVED: 'gov.statusApproved',
};

export function approvalStatusLabel(status: string): string {
  const key = STATUS_LABEL_KEYS[status];
  return key ? tr(key as never) : status;
}

const ENV_STATUS_LABEL_KEYS: Record<string, string> = {
  PENDING_APPROVAL: 'gov.envStatusPendingApproval',
  APPLIED: 'gov.envStatusApplied',
  PARTIAL: 'gov.envStatusPartial',
  ROLLED_BACK: 'gov.envStatusRolledBack',
  ROLLBACK_PARTIAL: 'gov.envStatusRollbackPartial',
  SUCCESS: 'gov.envStatusSuccess',
  SENDING: 'gov.envStatusSending',
  FAILED: 'gov.statusFailed',
  REJECTED: 'gov.statusRejected',
};

export function envStatusLabel(status: string): string {
  const key = ENV_STATUS_LABEL_KEYS[status];
  return key ? tr(key as never) : status;
}

const SOURCE_LABEL_KEYS: Record<string, string> = {
  manual: 'gov.sourceManual', auto: 'gov.sourceAuto',
  'approval-submit': 'gov.sourceApprovalSubmit',
  'git-commit': 'gov.sourceGitCommit',
  'git-restore': 'gov.sourceGitRestore',
};

function sourceLabel(source: string): string {
  const key = SOURCE_LABEL_KEYS[source];
  return key ? tr(key as never) : source;
}

export function permissionLabel(permission: string): string {
  const key = permission === 'approve' ? 'gov.approvePerm'
    : `gov.${permission}`;
  const label = tr(key as never);
  return label === key ? humanizeSegment(permission) : label;
}

/**
 * Diff cho người duyệt: tóm tắt theo phần tử/trường trước, chi tiết
 * kỹ thuật (path đầy đủ) thu gọn trong <details>. Trường nội bộ
 * (tenantId…) không hiện ở cả hai lớp.
 */
export function DiffView({ changes }: { changes: GovChange[] }) {
  const visible = changes.filter((c) => !isInternalChange(c));
  if (visible.length === 0) {
    return <p className="muted">{tr('gov.noChanges')}</p>;
  }
  const groups = summarizeChanges(visible, fieldLabel);
  return (
    <div className="gov-diff-wrap">
      <div className="gov-diff-summary" aria-label={tr('gov.diff')}>
        {groups.map((group) => (
          <div key={group.label} className="gov-diff-group">
            <div className="row gov-diff-group-head">
              <strong>{group.label}</strong>
              <Tag>{diffSummary(group)}</Tag>
              <span className="muted">
                {tr('gov.summaryFields', [group.totalFields])}
              </span>
            </div>
            <ul className="gov-diff-fields">
              {group.fields.map((field, index) => {
                const mark = changeMark(field.kind);
                return (
                  <li key={`${field.label}-${index}`}
                    className={mark.className}>
                    <span className="gov-sign" aria-hidden>{mark.sign}</span>
                    <span>{field.label}</span>
                    {field.before != null && (
                      <span className="gov-before">{field.before}</span>)}
                    {field.before != null && field.after != null && (
                      <span aria-hidden> → </span>)}
                    {field.after != null && (
                      <span className="gov-after">{field.after}</span>)}
                  </li>
                );
              })}
              {group.totalFields > group.fields.length && (
                <li className="muted">
                  {tr('gov.moreChanges',
                    [group.totalFields - group.fields.length])}
                </li>
              )}
            </ul>
          </div>
        ))}
      </div>
      <details className="gov-diff-detail">
        <summary>{tr('gov.technicalDetail')}</summary>
        <div className="gov-diff" role="table" aria-label={tr('gov.diff')}>
          {visible.map((change, index) => {
            const mark = changeMark(change.kind);
            return (
              <div key={`${change.path}-${index}`} role="row"
                className={`gov-diff-row ${mark.className}`}>
                <span className="gov-sign" aria-hidden>{mark.sign}</span>
                <code className="gov-path">{change.path}</code>
                <span className="gov-values">
                  {change.before != null && (
                    <span className="gov-before">{change.before}</span>)}
                  {change.before != null && change.after != null && (
                    <span aria-hidden> → </span>)}
                  {change.after != null && (
                    <span className="gov-after">{change.after}</span>)}
                </span>
              </div>
            );
          })}
        </div>
      </details>
    </div>
  );
}

export function GovernancePanel({ identity, workspaceKey, appKey, appName,
  models, initialModel, open, onClose }: {
  identity: Identity;
  workspaceKey: string;
  appKey: string;
  appName?: string;
  models: DesignModel[];
  initialModel?: DesignModel | null;
  open: boolean;
  onClose: () => void;
}) {
  const [tab, setTab] = useState('diff');
  const [modelId, setModelId] = useState('');
  const [revisions, setRevisions] = useState<GovRevision[]>([]);
  const [fromSeq, setFromSeq] = useState<number | undefined>();
  const [toSeq, setToSeq] = useState<number | undefined>();
  const [diff, setDiff] = useState<GovDiff | null>(null);
  // Mô hình chưa có nội dung -> chưa có phiên bản nào để so sánh.
  // Backend mới trả diff rỗng; backend cũ trả 404 cho cả revisions/diff.
  // Cả hai đều là trạng thái trống trung tính, không toast lỗi.
  const [diffEmpty, setDiffEmpty] = useState(false);
  const [policy, setPolicy] = useState<GovPolicy | null>(null);
  const [approvals, setApprovals] = useState<GovApproval[]>([]);
  const [selectedApproval, setSelectedApproval] =
    useState<GovApproval | null>(null);
  const [reason, setReason] = useState('');
  const [commits, setCommits] = useState<GovCommit[]>([]);
  const [commitMessage, setCommitMessage] = useState('');
  const [commitDiff, setCommitDiff] = useState<{
    files: { status: string; path: string }[]; patch: string;
  } | null>(null);
  const [roles, setRoles] = useState<GovRoles | null>(null);
  const [roleKey, setRoleKey] = useState('');
  const [rolePerms, setRolePerms] = useState<string[]>(['view']);
  const [scope, setScope] = useState('all');
  const [commentText, setCommentText] = useState('');
  const [branches, setBranches] = useState<GovBranch[]>([]);
  const [pullRequests, setPullRequests] =
    useState<GovPullRequest[]>([]);
  const [prTitle, setPrTitle] = useState('');
  const [newBranch, setNewBranch] = useState('');
  const [approverUsersText, setApproverUsersText] = useState('');
  const [approverGroupsText, setApproverGroupsText] = useState('');
  const [subject, setSubject] = useState('');
  const [assignRole, setAssignRole] = useState('');
  const [busy, setBusy] = useState(false);
  const [envs, setEnvs] = useState<GovEnvironment[]>([]);
  const [envKey, setEnvKey] = useState('');
  const [envForm, setEnvForm] = useState<Partial<GovEnvironment>>({});
  const [promotions, setPromotions] = useState<GovPromotion[]>([]);
  const [inbound, setInbound] = useState<GovInboundPromotion[]>([]);
  const [promoteReason, setPromoteReason] = useState('');

  const model = useMemo(() => models.find(
    (m) => `${m.type}/${m.key}` === modelId) ?? models[0],
  [models, modelId]);
  const myPermissions = roles?.myPermissions ?? [];
  const can = (permission: string) =>
    myPermissions.length === 0 || myPermissions.includes(permission);

  const run = useCallback(async (action: () => Promise<void>) => {
    setBusy(true);
    try {
      await action();
    } catch (e) {
      toastApiError(e);
    } finally {
      setBusy(false);
    }
  }, []);

  const loadDiff = useCallback(async (target: DesignModel,
    from?: number, to?: number) => {
    try {
      const [history, result] = await Promise.all([
        governanceApi.revisions(identity, appKey, workspaceKey,
          target.type, target.key),
        governanceApi.diff(identity, appKey, workspaceKey,
          target.type, target.key, from, to),
      ]);
      setRevisions(history);
      if (!result.from || !result.to || history.length === 0) {
        setDiff(null);
        setFromSeq(undefined);
        setToSeq(undefined);
        setDiffEmpty(true);
        return;
      }
      setDiffEmpty(false);
      setDiff(result);
      setFromSeq(result.from.seq);
      setToSeq(result.to.seq);
    } catch (e) {
      if ((e as { status?: number })?.status === 404) {
        setRevisions([]);
        setDiff(null);
        setFromSeq(undefined);
        setToSeq(undefined);
        setDiffEmpty(true);
        return;
      }
      throw e;
    }
  }, [identity, appKey, workspaceKey]);

  const loadAll = useCallback(async (scopeOverride?: string) => {
    const [pol, apps, history, roleData, branchData, envData] =
      await Promise.all([
        governanceApi.policy(identity, appKey, workspaceKey),
        governanceApi.approvals(identity, appKey, workspaceKey,
          scopeOverride ?? scope),
        governanceApi.gitHistory(identity, appKey, workspaceKey),
        governanceApi.roles(identity, appKey, workspaceKey),
        governanceApi.gitBranches(identity, appKey, workspaceKey),
        governanceApi.environments(identity, appKey, workspaceKey),
      ]);
    setEnvs(envData);
    const selected = envData.find((e) => e.envKey === envKey)
      ?? envData[0];
    if (selected) {
      setEnvKey(selected.envKey);
      setEnvForm(selected);
      const [promoData, inboundData] = await Promise.all([
        governanceApi.promotions(identity, appKey, workspaceKey,
          selected.envKey),
        governanceApi.inboundPromotions(identity, appKey,
          workspaceKey, selected.envKey),
      ]);
      setPromotions(promoData);
      setInbound(inboundData);
    } else {
      setPromotions([]);
      setInbound([]);
    }
    setPolicy(pol);
    setApproverUsersText((pol.approverUsers ?? []).join(', '));
    setApproverGroupsText((pol.approverGroups ?? []).join(', '));
    setApprovals(apps);
    setCommits(history);
    setRoles(roleData);
    setBranches(branchData.branches);
    try {
      const prs = await governanceApi.gitPullRequests(
        identity, appKey, workspaceKey);
      setPullRequests(prs.items ?? []);
    } catch {
      setPullRequests([]);
    }
    if (apps[0]) {
      setSelectedApproval(await governanceApi.approval(identity,
        apps[0].id));
    } else {
      setSelectedApproval(null);
    }
  }, [identity, appKey, workspaceKey, scope, envKey]);

  // Only reset to the diff tab when the panel (re)opens for a model;
  // parent re-renders must not yank the user back from other tabs.
  const openedForRef = useRef('');
  useEffect(() => {
    if (!open || !appKey) {
      openedForRef.current = '';
      return;
    }
    const openedFor = `${appKey}:${initialModel?.type ?? ''}/`
      + `${initialModel?.key ?? ''}`;
    if (openedForRef.current === openedFor) return;
    openedForRef.current = openedFor;
    if (initialModel) {
      setModelId(`${initialModel.type}/${initialModel.key}`);
      setTab('diff');
    }
    void run(loadAll);
  }, [open, appKey, initialModel, loadAll, run]);

  useEffect(() => {
    if (!open || !model) return;
    void run(() => loadDiff(model));
    // Reload only when the chosen model changes, not on seq picks.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, model?.type, model?.key]);

  const revisionOptions = revisions.map((r) => ({
    value: r.seq,
    label: revisionLabel(r, sourceLabel),
  }));

  // UI-GOV-20: mỗi tab đúng MỘT primary. Tab Duyệt primary là hành
  // động kế tiếp: Duyệt khi có yêu cầu mình quyết được, còn lại
  // Gửi duyệt; nút kia hạ default, giữ nguyên chức năng.
  const approvalsPrimary = selectedApproval
    && canDecide(selectedApproval, identity.user, myPermissions)
    ? 'approve' : 'submit';

  const decide = (approve: boolean) => {
    if (!selectedApproval) return;
    void run(async () => {
      const result = await governanceApi.decide(identity,
        selectedApproval.id, approve, reason || undefined);
      toastSuccess(tr('gov.decided',
        [result.requestKey, approvalStatusLabel(result.status)]));
      setReason('');
      await loadAll();
      setSelectedApproval(result);
    });
  };

  return (
    <Modal open={open} onCancel={onClose} footer={null}
      width="min(920px, calc(100vw - 24px))" className="gov-modal"
      title={<span><SafetyCertificateOutlined aria-hidden />{' '}
        {tr('gov.title')} · {appName ?? appKey}</span>}>
      <Tabs activeKey={tab} onChange={setTab} renderTabBar={cueTabBar}
        items={[
        {
          key: 'diff',
          label: <span><DiffOutlined aria-hidden /> {tr('gov.diff')}</span>,
          children: (
            <div className="gov-tab">
              <div className="row gov-diff-controls">
                <Select aria-label={tr('gov.model')} showSearch optionFilterProp="label" className="gov-model-select" popupMatchSelectWidth={false}
                  value={model ? `${model.type}/${model.key}` : undefined}
                  placeholder={tr('gov.selectModel')}
                  options={models.map((m) => ({
                    value: `${m.type}/${m.key}`,
                    label: `${m.name} · ${MODEL_TYPES.find((t) => t.type === m.type)?.label ?? m.type}`,
                  }))}
                  onChange={setModelId} />
                <span className="muted">{tr('gov.from')}</span>
                <Select aria-label={tr('gov.from')} className="gov-version-select" popupMatchSelectWidth={false}
                  value={fromSeq} options={revisionOptions} disabled={diffEmpty}
                  placeholder={diffEmpty ? tr('gov.noRevisions') : undefined}
                  onChange={(value) => {
                    setFromSeq(value);
                    if (model) void run(() => loadDiff(model, value, toSeq));
                  }} />
                <span aria-hidden>→</span>
                <span className="muted">{tr('gov.to')}</span>
                <Select aria-label={tr('gov.to')} className="gov-version-select" popupMatchSelectWidth={false}
                  value={toSeq} options={revisionOptions} disabled={diffEmpty}
                  placeholder={diffEmpty ? tr('gov.noRevisions') : undefined}
                  onChange={(value) => {
                    setToSeq(value);
                    if (model) void run(() => loadDiff(model, fromSeq, value));
                  }} />
                <Button type="primary" icon={<HistoryOutlined />}
                  loading={busy} disabled={!model || !can('edit') || diffEmpty}
                  onClick={() => model && void run(async () => {
                    await governanceApi.capture(identity, appKey,
                      workspaceKey, model.type, model.key);
                    await loadDiff(model);
                  })}>
                  {tr('gov.capture')}
                </Button>
                {diff && <Tag>{diffSummary(diff)}</Tag>}
              </div>
              {diffEmpty && !diff && (
                <div className="gov-empty">
                  <HistoryOutlined aria-hidden />
                  <strong>{tr('gov.noRevisionsTitle')}</strong>
                  <p>{tr('gov.noRevisionsHint')}</p>
                </div>
              )}
              {diff && <DiffView changes={diff.changes} />}
            </div>
          ),
        },
        {
          key: 'approvals',
          label: <span><SendOutlined aria-hidden />{' '}
            {tr('gov.approvals')}</span>,
          children: (
            <div className="gov-tab">
              <div className="row">
                <Switch aria-label={tr('gov.approvalRequired')}
                  checked={policy?.approvalRequired ?? false}
                  disabled={busy || !can('admin')}
                  onChange={(checked) => void run(async () => {
                    setPolicy(await governanceApi.savePolicy(identity,
                      appKey, workspaceKey,
                      { approvalRequired: checked }));
                    toastSuccess(tr('gov.saved'));
                  })} />
                <span>{tr('gov.approvalRequired')}</span>
                <Input aria-label={tr('gov.reason')} value={reason}
                  placeholder={tr('gov.reason')} style={{ maxWidth: 280 }}
                  onChange={(e) => setReason(e.target.value)} />
                <Button type={approvalsPrimary === 'submit'
                    ? 'primary' : 'default'}
                  icon={<SendOutlined />} loading={busy}
                  disabled={!can('deploy')}
                  onClick={() => void run(async () => {
                    const result = await governanceApi.submitApproval(
                      identity, appKey, workspaceKey, reason || undefined);
                    toastSuccess(tr('gov.submitted', [result.requestKey]));
                    setReason('');
                    await loadAll();
                    setSelectedApproval(result);
                  })}>
                  {tr('gov.submit')}
                </Button>
              </div>
              <div className="row">
                <Segmented size="small" value={scope}
                  aria-label={tr('gov.approvals')}
                  options={[
                    { value: 'outstanding', label: tr('gov.outstanding') },
                    { value: 'historic', label: tr('gov.historic') },
                    { value: 'all', label: tr('gov.allRequests') },
                  ]}
                  onChange={(value) => {
                    setScope(value);
                    void run(() => loadAll(value));
                  }} />
              </div>
              <div className="row">
                <span className="muted">
                  <TeamOutlined aria-hidden /> {tr('gov.approvers')}
                </span>
                <Input aria-label={tr('gov.approverUsers')}
                  placeholder={tr('gov.approverUsers')}
                  style={{ maxWidth: 260 }} value={approverUsersText}
                  disabled={!can('admin')}
                  onChange={(e) => setApproverUsersText(e.target.value)} />
                <Input aria-label={tr('gov.approverGroups')}
                  placeholder={tr('gov.approverGroups')}
                  style={{ maxWidth: 260 }} value={approverGroupsText}
                  disabled={!can('admin')}
                  onChange={(e) => setApproverGroupsText(e.target.value)} />
                <Button loading={busy} disabled={!can('admin')}
                  onClick={() => void run(async () => {
                    const split = (text: string) => text.split(',')
                      .map((v) => v.trim()).filter(Boolean);
                    setPolicy(await governanceApi.savePolicy(identity,
                      appKey, workspaceKey, {
                        approverUsers: split(approverUsersText),
                        approverGroups: split(approverGroupsText),
                      }));
                    toastSuccess(tr('gov.saved'));
                  })}>
                  {tr('gov.savePolicy')}
                </Button>
              </div>
              {approvals.length === 0 ? (
                <div className="gov-empty">
                  <InboxOutlined aria-hidden />
                  <strong>{tr('gov.noApprovals')}</strong>
                  <p>{tr('gov.noApprovalsHint')}</p>
                </div>
              ) : (
              <div className="row">
                <Select aria-label={tr('gov.approvals')}
                  style={{ minWidth: 340 }}
                  value={selectedApproval?.id}
                  options={approvals.map((a) => ({
                    value: a.id,
                    label: `${a.requestKey} · ${approvalStatusLabel(a.status)} · ${a.requester}`,
                  }))}
                  onChange={(id) => void run(async () => {
                    setSelectedApproval(await governanceApi.approval(
                      identity, id));
                  })} />
                {selectedApproval && (
                  <>
                    <Tag>{approvalStatusLabel(selectedApproval.status)}</Tag>
                    <span className="muted">
                      {tr('gov.requester')}: {selectedApproval.requester}
                    </span>
                    <Button type={approvalsPrimary === 'approve'
                        ? 'primary' : 'default'}
                      icon={<CheckOutlined />} loading={busy}
                      disabled={!canDecide(selectedApproval, identity.user,
                        myPermissions)}
                      title={selectedApproval.requester === identity.user
                        ? tr('gov.selfApproval') : undefined}
                      onClick={() => decide(true)}>
                      {tr('gov.approve')}
                    </Button>
                    <Button danger icon={<CloseOutlined />} loading={busy}
                      disabled={!canDecide(selectedApproval, identity.user,
                        myPermissions)}
                      onClick={() => decide(false)}>
                      {tr('gov.reject')}
                    </Button>
                  </>
                )}
              </div>
              )}
              {selectedApproval?.overview && (
                <div className="gov-overview"
                  aria-label={tr('gov.overview')}>
                  <strong>{tr('gov.overview')}</strong>
                  <Tag color="green">
                    +{selectedApproval.overview.added}{' '}
                    {tr('gov.modelAdded')}
                  </Tag>
                  <Tag color="gold">
                    ~{selectedApproval.overview.modified}{' '}
                    {tr('gov.modelModified')}
                  </Tag>
                  <Tag color="red">
                    −{selectedApproval.overview.deleted}{' '}
                    {tr('gov.modelDeleted')}
                  </Tag>
                  <Tag>
                    {selectedApproval.overview.unchanged}{' '}
                    {tr('gov.modelUnchanged')}
                  </Tag>
                  <div className="gov-overview-models">
                    {selectedApproval.overview.models
                      .filter((m) => m.modelChange !== 'unchanged')
                      .map((m) => (
                        <span key={`${m.type}/${m.key}`}
                          className={`gov-overview-model ${m.modelChange}`}>
                          {m.modelChange === 'added' ? '+'
                            : m.modelChange === 'deleted' ? '−' : '~'}{' '}
                          {m.name} · {MODEL_TYPES.find((t) => t.type === m.type)?.label ?? m.type}
                        </span>
                      ))}
                  </div>
                </div>
              )}
              {selectedApproval && (
                <div className="gov-comments"
                  aria-label={tr('gov.comments')}>
                  <strong>
                    <CommentOutlined aria-hidden /> {tr('gov.comments')}
                    {selectedApproval.commentCount != null
                      ? ` (${selectedApproval.commentCount})` : ''}
                  </strong>
                  {(selectedApproval.comments ?? []).map((comment) => (
                    <div key={comment.id} className="gov-comment">
                      <span className="gov-subject">
                        <UserOutlined aria-hidden /> {comment.author}
                      </span>
                      <span>{comment.body}</span>
                      <span className="muted">
                        {comment.createdAt?.slice(0, 16).replace('T', ' ')}
                      </span>
                    </div>
                  ))}
                  <div className="row">
                    <Input aria-label={tr('gov.comments')}
                      placeholder={tr('gov.commentPlaceholder')}
                      style={{ maxWidth: 420 }} value={commentText}
                      onChange={(e) => setCommentText(e.target.value)}
                      onPressEnter={() => {
                        if (commentText.trim()) {
                          document.getElementById(
                            'gov-send-comment')?.click();
                        }
                      }} />
                    <Button id="gov-send-comment"
                      icon={<SendOutlined />} loading={busy}
                      disabled={!commentText.trim()}
                      onClick={() => void run(async () => {
                        await governanceApi.addComment(identity,
                          selectedApproval.id, commentText.trim());
                        setCommentText('');
                        setSelectedApproval(
                          await governanceApi.approval(identity,
                            selectedApproval.id));
                      })}>
                      {tr('gov.sendComment')}
                    </Button>
                  </div>
                </div>
              )}
              {selectedApproval?.diff && (() => {
                const changed = selectedApproval.diff.filter(
                  (d) => summarizeChanges(d.changes).length > 0);
                const unchanged = selectedApproval.diff.length
                  - changed.length;
                return (
                  <>
                    <div className="row">
                      <Tag>{tr('gov.changedModels', [changed.length])}</Tag>
                      {unchanged > 0 && (
                        <span className="muted">
                          {tr('gov.unchangedModels', [unchanged])}
                        </span>
                      )}
                    </div>
                    {changed.map((modelDiff) => (
                      <div key={`${modelDiff.type}/${modelDiff.key}`}>
                        <div className="row">
                          <strong>{modelDiff.name}</strong>
                          <Tag>{diffSummary(modelDiff)}</Tag>
                        </div>
                        <DiffView changes={modelDiff.changes} />
                      </div>
                    ))}
                  </>
                );
              })()}
            </div>
          ),
        },
        {
          key: 'git',
          label: <span><BranchesOutlined aria-hidden /> {tr('gov.git')}</span>,
          children: (
            <div className="gov-tab">
              <div className="row">
                <Input aria-label={tr('gov.remoteUrl')}
                  placeholder={tr('gov.remoteUrl')} style={{ maxWidth: 300 }}
                  value={policy?.gitRemoteUrl ?? ''}
                  onChange={(e) => setPolicy(policy
                    ? { ...policy, gitRemoteUrl: e.target.value } : policy)} />
                <Input aria-label={tr('gov.branch')}
                  placeholder={tr('gov.branch')} style={{ maxWidth: 120 }}
                  value={policy?.gitBranch ?? 'main'}
                  onChange={(e) => setPolicy(policy
                    ? { ...policy, gitBranch: e.target.value } : policy)} />
                <Select aria-label={tr('gov.provider')}
                  style={{ maxWidth: 150 }}
                  value={policy?.gitProvider ?? 'NONE'}
                  disabled={!can('admin')}
                  onChange={(value) => setPolicy(policy
                    ? { ...policy, gitProvider: value } : policy)}
                  options={[
                    { value: 'NONE',
                      label: tr('gov.providerNone') },
                    { value: 'GITHUB', label: 'GitHub' },
                    { value: 'GITLAB', label: 'GitLab' },
                  ]} />
                <Input aria-label={tr('gov.baseBranch')}
                  placeholder={tr('gov.baseBranch')}
                  style={{ maxWidth: 120 }}
                  value={policy?.gitBaseBranch ?? 'main'}
                  onChange={(e) => setPolicy(policy
                    ? { ...policy, gitBaseBranch: e.target.value }
                    : policy)} />
                <Input aria-label={tr('gov.secretRef')}
                  placeholder={tr('gov.secretRef')} style={{ maxWidth: 220 }}
                  value={policy?.gitSecretRef ?? ''}
                  onChange={(e) => setPolicy(policy
                    ? { ...policy, gitSecretRef: e.target.value } : policy)} />
                <Button loading={busy} disabled={!can('admin')}
                  onClick={() => policy && void run(async () => {
                    setPolicy(await governanceApi.savePolicy(identity,
                      appKey, workspaceKey, {
                        gitRemoteUrl: policy.gitRemoteUrl || null,
                        gitBranch: policy.gitBranch,
                        gitSecretRef: policy.gitSecretRef || null,
                        gitProvider: policy.gitProvider ?? 'NONE',
                        gitBaseBranch:
                          policy.gitBaseBranch || 'main',
                      }));
                    toastSuccess(tr('gov.saved'));
                  })}>
                  {tr('gov.savePolicy')}
                </Button>
                <Button loading={busy} disabled={!can('deploy')}
                  onClick={() => void run(async () => {
                    const result = await governanceApi.gitPush(identity,
                      appKey, workspaceKey);
                    toastSuccess(`${result.status}`
                      + (result.detail ? `: ${result.detail}` : ''));
                  })}>
                  {tr('gov.push')}
                </Button>
              </div>
              <div className="row">
                <Input aria-label={tr('gov.commitMessage')}
                  placeholder={tr('gov.commitMessage')}
                  style={{ maxWidth: 320 }} value={commitMessage}
                  onChange={(e) => setCommitMessage(e.target.value)} />
                <Button type="primary" icon={<PlusOutlined />}
                  loading={busy} disabled={!can('edit')}
                  onClick={() => void run(async () => {
                    const result = await governanceApi.gitCommit(identity,
                      appKey, workspaceKey, commitMessage || undefined);
                    toastSuccess(tr('gov.committed', [result.commit]));
                    setCommitMessage('');
                    await loadAll();
                  })}>
                  {tr('gov.commit')}
                </Button>
                <IconBtn label={tr('gov.history')} disabled={busy}
                  onClick={() => void run(loadAll)}>
                  <ReloadOutlined />
                </IconBtn>
              </div>
              <div className="row" aria-label={tr('gov.branches')}>
                <span className="muted">
                  <BranchesOutlined aria-hidden /> {tr('gov.branches')}
                </span>
                {branches.map((branch) => (
                  <Button key={branch.name} size="small"
                    className={branch.current
                      ? 'gov-branch-current' : undefined}
                    icon={branch.current ? <CheckOutlined /> : undefined}
                    aria-pressed={branch.current}
                    title={branch.current
                      ? tr('gov.currentBranch')
                      : tr('gov.switchBranch')}
                    disabled={busy || !can('edit')}
                    onClick={() => !branch.current && void run(async () => {
                      const result = await governanceApi
                        .gitSwitchBranch(identity, appKey, workspaceKey,
                          branch.name, false);
                      setBranches(result.branches);
                      await loadAll();
                    })}>
                    {branch.name}
                    {branch.head ? ` · ${branch.head}` : ''}
                  </Button>
                ))}
                <Input aria-label={tr('gov.newBranch')}
                  placeholder={tr('gov.newBranch')}
                  style={{ maxWidth: 180 }} value={newBranch}
                  onChange={(e) => setNewBranch(e.target.value)} />
                <Button icon={<PlusOutlined />} loading={busy}
                  disabled={!can('edit') || !newBranch.trim()}
                  onClick={() => void run(async () => {
                    const result = await governanceApi.gitSwitchBranch(
                      identity, appKey, workspaceKey,
                      newBranch.trim(), true);
                    setBranches(result.branches);
                    setNewBranch('');
                    await loadAll();
                  })}>
                  {tr('gov.createBranch')}
                </Button>
                <Button icon={<CloudDownloadOutlined />} loading={busy}
                  disabled={!can('edit')}
                  onClick={() => void run(async () => {
                    const result = await governanceApi.gitPull(
                      identity, appKey, workspaceKey);
                    toastSuccess(tr('gov.pullResult', [
                      result.status
                      + (result.commit ? ` ${result.commit}` : '')
                      + (result.detail ? `: ${result.detail}` : ''),
                    ]));
                    await loadAll();
                  })}>
                  {tr('gov.pull')}
                </Button>
              </div>
              <div className="row" aria-label={tr('gov.pullRequests')}>
                <span className="muted">
                  <BranchesOutlined aria-hidden />{' '}
                  {tr('gov.pullRequests')}
                </span>
                <Input aria-label={tr('gov.prTitle')}
                  placeholder={tr('gov.prTitle')}
                  style={{ maxWidth: 260 }} value={prTitle}
                  onChange={(e) => setPrTitle(e.target.value)} />
                <Button loading={busy}
                  disabled={!can('deploy') || !prTitle.trim()}
                  onClick={() => void run(async () => {
                    const created = await governanceApi
                      .gitPullRequestCreate(identity, appKey,
                        workspaceKey, prTitle.trim());
                    toastSuccess(tr(created.existed
                      ? 'gov.prExisted' : 'gov.prCreated',
                      [created.number]));
                    setPrTitle('');
                    await loadAll();
                  })}>
                  {tr('gov.createPr')}
                </Button>
                <IconBtn label={tr('common.refresh')}
                  disabled={busy}
                  onClick={() => void run(loadAll)}>
                  <ReloadOutlined />
                </IconBtn>
              </div>
              {pullRequests.length === 0 ? (
                <p className="muted">{tr('gov.noPr')}</p>
              ) : pullRequests.map((pr) => (
                <div key={`${pr.provider}-${pr.number}`}
                  className="gov-commit-row">
                  <Tag>{pr.provider === 'GITLAB'
                    ? 'GitLab' : 'GitHub'} #{pr.number}</Tag>
                  {pr.url ? (
                    <a href={pr.url} target="_blank"
                      rel="noreferrer">{pr.title}</a>
                  ) : <span>{pr.title}</span>}
                  <span className="muted">
                    {pr.headBranch} → {pr.baseBranch}
                  </span>
                  <Tag>{pr.merged ? tr('gov.prMerged')
                    : pr.state === 'open' ? tr('gov.prOpen')
                      : tr('gov.prClosed')}</Tag>
                  {pr.draft ? <Tag>{tr('gov.prDraft')}</Tag>
                    : null}
                </div>
              ))}
              {commits.map((commit) => (
                <div key={commit.commit} className="gov-commit-row">
                  <code>{commit.commit}</code>
                  <span>{commit.message}</span>
                  <span className="muted">{commit.author}</span>
                  <IconBtn label={`${tr('gov.diff')} ${commit.commit}`}
                    disabled={busy}
                    onClick={() => void run(async () => {
                      setCommitDiff(await governanceApi.gitDiff(identity,
                        appKey, workspaceKey, commit.commit));
                    })}>
                    <DiffOutlined />
                  </IconBtn>
                  <IconBtn label={`${tr('gov.restore')} ${commit.commit}`}
                    disabled={busy || !can('edit')}
                    onClick={() => void run(async () => {
                      const result = await governanceApi.gitRestore(
                        identity, appKey, workspaceKey, commit.commit);
                      toastSuccess(tr('gov.restored',
                        [result.restored.length]));
                    })}>
                    <RollbackOutlined />
                  </IconBtn>
                </div>
              ))}
              {commitDiff && (
                <>
                  <div className="row">
                    {commitDiff.files.map((file) => (
                      <Tag key={file.path}>{file.status} {file.path}</Tag>
                    ))}
                  </div>
                  <details className="gov-diff-detail">
                    <summary>{tr('gov.patch')}</summary>
                    <pre className="gov-patch" aria-label={tr('gov.patch')}>
                      {commitDiff.patch}
                    </pre>
                  </details>
                </>
              )}
            </div>
          ),
        },
        {
          key: 'environments',
          label: <span><GlobalOutlined aria-hidden />{' '}
            {tr('gov.environments')}</span>,
          children: (
            <div className="gov-tab">
              <div className="row">
                <Select aria-label={tr('gov.environments')}
                  style={{ minWidth: 200 }}
                  value={envKey || undefined}
                  placeholder={tr('gov.envNoEnvironments')}
                  options={envs.map((e) => ({
                    value: e.envKey,
                    label: e.displayName
                      ? `${e.displayName} (${e.envKey})` : e.envKey,
                  }))}
                  onChange={(value) => {
                    setEnvKey(value);
                    const found = envs.find((e) => e.envKey === value);
                    if (found) setEnvForm(found);
                  }} />
                <Button icon={<PlusOutlined />} loading={busy}
                  disabled={!can('admin')}
                  onClick={() => {
                    setEnvKey('');
                    setEnvForm({ inboundEnabled: false,
                      production: false, approvalRequired: false });
                  }}>
                  {tr('gov.envNew')}
                </Button>
                {envForm.production && (
                  <Tag color="red">{tr('gov.envProduction')}</Tag>)}
              </div>
              <div className="row">
                <Input aria-label={tr('gov.envKey')}
                  placeholder={tr('gov.envKey')}
                  style={{ maxWidth: 160 }}
                  value={envForm.envKey ?? envKey}
                  disabled={envs.some((e) => e.envKey === envKey)
                    && !!envKey}
                  onChange={(e) => setEnvForm(
                    { ...envForm, envKey: e.target.value })} />
                <Input aria-label={tr('gov.envName')}
                  placeholder={tr('gov.envName')}
                  style={{ maxWidth: 200 }}
                  value={envForm.displayName ?? ''}
                  onChange={(e) => setEnvForm(
                    { ...envForm, displayName: e.target.value })} />
                <Switch aria-label={tr('gov.envProduction')}
                  checked={envForm.production ?? false}
                  disabled={busy || !can('admin')}
                  onChange={(checked) => setEnvForm({ ...envForm,
                    production: checked,
                    approvalRequired: checked
                      || envForm.approvalRequired })} />
                <span>{tr('gov.envProduction')}</span>
                <Switch aria-label={tr('gov.approvalRequired')}
                  checked={envForm.approvalRequired ?? false}
                  disabled={busy || !can('admin')
                    || (envForm.production ?? false)}
                  onChange={(checked) => setEnvForm(
                    { ...envForm, approvalRequired: checked })} />
                <span>{tr('gov.approvalRequired')}</span>
              </div>
              <div className="row">
                <Input aria-label={tr('gov.envTargetUrl')}
                  placeholder={tr('gov.envTargetUrl')}
                  style={{ maxWidth: 300 }}
                  value={envForm.targetBaseUrl ?? ''}
                  onChange={(e) => setEnvForm(
                    { ...envForm, targetBaseUrl: e.target.value })} />
                <Input aria-label={tr('gov.envTargetSecret')}
                  placeholder={tr('gov.envTargetSecret')}
                  style={{ maxWidth: 240 }}
                  value={envForm.targetSecretRef ?? ''}
                  onChange={(e) => setEnvForm(
                    { ...envForm, targetSecretRef: e.target.value })} />
              </div>
              <div className="row">
                <Switch aria-label={tr('gov.envInbound')}
                  checked={envForm.inboundEnabled ?? false}
                  disabled={busy || !can('admin')}
                  onChange={(checked) => setEnvForm(
                    { ...envForm, inboundEnabled: checked })} />
                <span>{tr('gov.envInbound')}</span>
                <Input aria-label={tr('gov.envInboundSecret')}
                  placeholder={tr('gov.envInboundSecret')}
                  style={{ maxWidth: 240 }}
                  value={envForm.inboundSecretRef ?? ''}
                  onChange={(e) => setEnvForm(
                    { ...envForm, inboundSecretRef: e.target.value })} />
                <Button loading={busy}
                  disabled={!can('admin')
                    || !(envForm.envKey ?? envKey)}
                  onClick={() => void run(async () => {
                    const key = (envForm.envKey ?? envKey).trim();
                    const saved = await governanceApi
                      .saveEnvironment(identity, appKey, workspaceKey,
                        key, {
                          displayName: envForm.displayName || null,
                          gitRemoteUrl: envForm.gitRemoteUrl || null,
                          gitBranch: envForm.gitBranch || null,
                          gitBaseBranch: envForm.gitBaseBranch || null,
                          gitProvider: envForm.gitProvider || null,
                          gitSecretRef: envForm.gitSecretRef || null,
                          targetBaseUrl: envForm.targetBaseUrl || null,
                          targetSecretRef:
                            envForm.targetSecretRef || null,
                          inboundEnabled:
                            envForm.inboundEnabled ?? false,
                          inboundSecretRef:
                            envForm.inboundSecretRef || null,
                          production: envForm.production ?? false,
                          approvalRequired:
                            envForm.approvalRequired ?? false,
                          expectedVersion: envForm.version ?? 0,
                        });
                    setEnvKey(saved.envKey);
                    setEnvForm(saved);
                    toastSuccess(tr('gov.saved'));
                    await loadAll();
                  })}>
                  {tr('gov.envSave')}
                </Button>
              </div>
              <div className="row">
                <Input aria-label={tr('gov.reason')}
                  placeholder={tr('gov.reason')}
                  style={{ maxWidth: 280 }} value={promoteReason}
                  onChange={(e) => setPromoteReason(e.target.value)} />
                <Button type="primary"
                  icon={<CloudUploadOutlined />} loading={busy}
                  disabled={!can('deploy') || !envKey
                    || !envForm.targetBaseUrl}
                  onClick={() => void run(async () => {
                    const result = await governanceApi.promoteDirect(
                      identity, appKey, workspaceKey, envKey,
                      promoteReason || undefined);
                    toastSuccess(tr('gov.envPromoted',
                      [envStatusLabel(result.remoteStatus
                        ?? result.status)]));
                    setPromoteReason('');
                    await loadAll();
                  })}>
                  {tr('gov.envPromoteDirect')}
                </Button>
                {envForm.production && (
                  <span className="muted">
                    {tr('gov.envPromoteWarn')}</span>)}
              </div>
              <div className="row">
                <span className="muted">
                  <HistoryOutlined aria-hidden />{' '}
                  {tr('gov.envHistory')}
                </span>
              </div>
              {promotions.map((promo) => (
                <div key={promo.id} className="gov-commit-row">
                  <Tag>{promo.channel ?? 'GIT'}</Tag>
                  <Tag>{envStatusLabel(promo.status)}</Tag>
                  {promo.remoteStatus && (
                    <span className="muted">
                      {envStatusLabel(promo.remoteStatus)}</span>)}
                  {promo.packageHash && (
                    <code>{promo.packageHash.slice(0, 12)}</code>)}
                  <span className="muted">{promo.actor}</span>
                  <span className="muted">{formatDateTime(promo.createdAt)}</span>
                </div>
              ))}
              <div className="row">
                <span className="muted">
                  <InboxOutlined aria-hidden />{' '}
                  {tr('gov.envInboundList')}
                </span>
                <IconBtn label={tr('gov.envInboundList')}
                  disabled={busy}
                  onClick={() => void run(loadAll)}>
                  <ReloadOutlined />
                </IconBtn>
              </div>
              {inbound.length === 0 && (
                <p className="muted">{tr('gov.envNoInbound')}</p>)}
              {inbound.map((pkg) => (
                <div key={pkg.id} className="gov-commit-row">
                  <Tag>{envStatusLabel(pkg.status)}</Tag>
                  {pkg.packageHash && (
                    <code>{pkg.packageHash.slice(0, 12)}</code>)}
                  <span className="muted">
                    {tr('gov.envFrom', [pkg.sourceActor ?? ''])}
                  </span>
                  <span className="muted">{formatDateTime(pkg.createdAt)}</span>
                  {pkg.status === 'PENDING_APPROVAL' && (
                    <>
                      <Button size="small"
                        icon={<CheckOutlined />} loading={busy}
                        disabled={!can('approve')}
                        onClick={() => void run(async () => {
                          await governanceApi.decideInbound(identity,
                            appKey, workspaceKey, envKey, pkg.id,
                            'approve', promoteReason || undefined);
                          await loadAll();
                        })}>
                        {tr('gov.approve')}
                      </Button>
                      <Button size="small" danger
                        icon={<CloseOutlined />} loading={busy}
                        disabled={!can('approve')}
                        onClick={() => void run(async () => {
                          await governanceApi.decideInbound(identity,
                            appKey, workspaceKey, envKey, pkg.id,
                            'reject', promoteReason || undefined);
                          await loadAll();
                        })}>
                        {tr('gov.reject')}
                      </Button>
                    </>
                  )}
                  {['APPLIED', 'PARTIAL', 'FAILED']
                    .includes(pkg.status) && (
                    <Button size="small"
                      icon={<RollbackOutlined />} loading={busy}
                      disabled={!can('deploy') || !promoteReason}
                      title={tr('gov.reason')}
                      onClick={() => void run(async () => {
                        await governanceApi.decideInbound(identity,
                          appKey, workspaceKey, envKey, pkg.id,
                          'rollback', promoteReason);
                        await loadAll();
                      })}>
                      {tr('gov.envRollback')}
                    </Button>
                  )}
                </div>
              ))}
            </div>
          ),
        },
        {
          key: 'roles',
          label: <span><TeamOutlined aria-hidden /> {tr('gov.roles')}</span>,
          children: (
            <div className="gov-tab">
              <div className="row">
                <span className="muted">{tr('gov.myPermissions')}:</span>
                {myPermissions.map((permission) => (
                  <Tag key={permission}>{permissionLabel(permission)}</Tag>
                ))}
              </div>
              {(roles?.roles ?? []).map((role) => (
                <div key={role.key} className="gov-commit-row">
                  <strong>{role.name}</strong>
                  {role.permissions.map((permission) => (
                    <Tag key={permission}>{permissionLabel(permission)}</Tag>
                  ))}
                  <span className="gov-subjects">
                    {(roles?.assignments ?? [])
                      .filter((a) => a.roleKey === role.key)
                      .map((a) => (
                        <span key={`${a.subjectType}-${a.subjectKey}`}
                          className="gov-subject"
                          title={a.subjectType === 'group'
                            ? tr('gov.group') : tr('gov.user')}>
                          {a.subjectType === 'group'
                            ? <UsergroupAddOutlined aria-hidden />
                            : <UserOutlined aria-hidden />}
                          {a.subjectKey}
                        </span>
                      ))}
                  </span>
                </div>
              ))}
              <div className="row">
                <Input aria-label={tr('gov.roleKey')}
                  placeholder={tr('gov.roleKey')} style={{ maxWidth: 180 }}
                  value={roleKey}
                  onChange={(e) => setRoleKey(e.target.value)} />
                <Checkbox.Group aria-label={tr('gov.permissions')}
                  value={rolePerms}
                  options={(roles?.allPermissions
                    ?? ['view', 'edit', 'deploy', 'approve', 'admin'])
                    .map((permission) => ({
                      value: permission,
                      label: permissionLabel(permission),
                    }))}
                  onChange={(values) => setRolePerms(values as string[])} />
                <Button type="primary" icon={<PlusOutlined />}
                  loading={busy} disabled={!can('admin') || !roleKey}
                  onClick={() => void run(async () => {
                    await governanceApi.saveRole(identity, appKey,
                      workspaceKey, {
                        key: roleKey, name: roleKey,
                        permissions: rolePerms,
                      });
                    setRoleKey('');
                    await loadAll();
                  })}>
                  {tr('gov.addRole')}
                </Button>
              </div>
              <div className="row">
                <Select aria-label={tr('gov.roles')} style={{ width: 200 }}
                  placeholder={tr('gov.selectRole')}
                  value={assignRole || undefined}
                  options={(roles?.roles ?? []).map((role) => ({
                    value: role.key, label: role.name,
                  }))}
                  onChange={setAssignRole} />
                <Input aria-label={tr('gov.subject')}
                  placeholder={tr('gov.subject')} style={{ maxWidth: 220 }}
                  value={subject}
                  onChange={(e) => setSubject(e.target.value)} />
                <Button loading={busy}
                  disabled={!can('admin') || !assignRole || !subject}
                  onClick={() => void run(async () => {
                    const [subjectType, subjectKey] = subject.includes(':')
                      ? subject.split(/:(.*)/s).slice(0, 2)
                      : ['user', subject];
                    setRoles(await governanceApi.assign(identity, appKey,
                      workspaceKey, { roleKey: assignRole, subjectType,
                        subjectKey }));
                    setSubject('');
                  })}>
                  {tr('gov.assign')}
                </Button>
              </div>
            </div>
          ),
        },
      ]} />
    </Modal>
  );
}
