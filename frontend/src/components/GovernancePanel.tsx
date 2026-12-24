import { t as tr } from '../i18n';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  Button, Checkbox, Input, Modal, Segmented, Select, Switch, Tabs, Tag,
} from 'antd';
import {
  BranchesOutlined, CheckOutlined, CloseOutlined, CloudDownloadOutlined,
  CommentOutlined, DiffOutlined, HistoryOutlined, PlusOutlined,
  ReloadOutlined, RollbackOutlined, SafetyCertificateOutlined,
  SendOutlined, TeamOutlined, UserOutlined, UsergroupAddOutlined,
} from '@ant-design/icons';
import type { Identity } from '../api/types';
import { MODEL_TYPES } from '../api/design';
import type { DesignModel } from '../api/design';
import {
  governanceApi, GovApproval, GovBranch, GovChange, GovCommit, GovDiff,
  GovPolicy, GovPullRequest, GovRevision, GovRoles,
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
    const [history, result] = await Promise.all([
      governanceApi.revisions(identity, appKey, workspaceKey,
        target.type, target.key),
      governanceApi.diff(identity, appKey, workspaceKey,
        target.type, target.key, from, to),
    ]);
    setRevisions(history);
    setDiff(result);
    setFromSeq(result.from.seq);
    setToSeq(result.to.seq);
  }, [identity, appKey, workspaceKey]);

  const loadAll = useCallback(async (scopeOverride?: string) => {
    const [pol, apps, history, roleData, branchData] = await Promise.all([
      governanceApi.policy(identity, appKey, workspaceKey),
      governanceApi.approvals(identity, appKey, workspaceKey,
        scopeOverride ?? scope),
      governanceApi.gitHistory(identity, appKey, workspaceKey),
      governanceApi.roles(identity, appKey, workspaceKey),
      governanceApi.gitBranches(identity, appKey, workspaceKey),
    ]);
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
  }, [identity, appKey, workspaceKey, scope]);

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
                  value={fromSeq} options={revisionOptions}
                  onChange={(value) => {
                    setFromSeq(value);
                    if (model) void run(() => loadDiff(model, value, toSeq));
                  }} />
                <span aria-hidden>→</span>
                <span className="muted">{tr('gov.to')}</span>
                <Select aria-label={tr('gov.to')} className="gov-version-select" popupMatchSelectWidth={false}
                  value={toSeq} options={revisionOptions}
                  onChange={(value) => {
                    setToSeq(value);
                    if (model) void run(() => loadDiff(model, fromSeq, value));
                  }} />
                <Button type="primary" icon={<HistoryOutlined />}
                  loading={busy} disabled={!model || !can('edit')}
                  onClick={() => model && void run(async () => {
                    await governanceApi.capture(identity, appKey,
                      workspaceKey, model.type, model.key);
                    await loadDiff(model);
                  })}>
                  {tr('gov.capture')}
                </Button>
                {diff && <Tag>{diffSummary(diff)}</Tag>}
              </div>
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
