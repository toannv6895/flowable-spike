import { t as tr } from '../i18n';
import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Button, Checkbox, Input, Modal, Select, Switch, Tabs, Tag,
} from 'antd';
import {
  BranchesOutlined, CheckOutlined, CloseOutlined, DiffOutlined,
  HistoryOutlined, PlusOutlined, ReloadOutlined, RollbackOutlined,
  SafetyCertificateOutlined, SendOutlined, TeamOutlined,
} from '@ant-design/icons';
import type { Identity } from '../api/types';
import type { DesignModel } from '../api/design';
import {
  governanceApi, GovApproval, GovChange, GovCommit, GovDiff, GovPolicy,
  GovRevision, GovRoles,
} from '../api/governance';
import { canDecide, changeMark, diffSummary } from './governanceLogic';
import { IconBtn, toastError, toastSuccess } from './ui';

/** Visual structural diff: + added / − removed / ~ changed rows. */
export function DiffView({ changes }: { changes: GovChange[] }) {
  if (changes.length === 0) {
    return <p className="muted">{tr('gov.noChanges')}</p>;
  }
  return (
    <div className="gov-diff" role="table" aria-label={tr('gov.diff')}>
      {changes.map((change, index) => {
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
  );
}

export function GovernancePanel({ identity, workspaceKey, appKey, models,
  initialModel, open, onClose }: {
  identity: Identity;
  workspaceKey: string;
  appKey: string;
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
      toastError(e instanceof Error ? e.message : String(e));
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

  const loadAll = useCallback(async () => {
    const [pol, apps, history, roleData] = await Promise.all([
      governanceApi.policy(identity, appKey, workspaceKey),
      governanceApi.approvals(identity, appKey, workspaceKey),
      governanceApi.gitHistory(identity, appKey, workspaceKey),
      governanceApi.roles(identity, appKey, workspaceKey),
    ]);
    setPolicy(pol);
    setApprovals(apps);
    setCommits(history);
    setRoles(roleData);
    if (apps[0]) {
      setSelectedApproval(await governanceApi.approval(identity,
        apps[0].id));
    }
  }, [identity, appKey, workspaceKey]);

  useEffect(() => {
    if (!open || !appKey) return;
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
    label: `v${r.seq} · ${r.actor ?? ''} · ${r.source ?? ''}`,
  }));

  const decide = (approve: boolean) => {
    if (!selectedApproval) return;
    void run(async () => {
      const result = await governanceApi.decide(identity,
        selectedApproval.id, approve, reason || undefined);
      toastSuccess(tr('gov.decided', [result.requestKey, result.status]));
      setReason('');
      await loadAll();
      setSelectedApproval(result);
    });
  };

  return (
    <Modal open={open} onCancel={onClose} footer={null} width={920}
      title={<span><SafetyCertificateOutlined aria-hidden />{' '}
        {tr('gov.title')} · {appKey}</span>}>
      <Tabs activeKey={tab} onChange={setTab} items={[
        {
          key: 'diff',
          label: <span><DiffOutlined aria-hidden /> {tr('gov.diff')}</span>,
          children: (
            <div className="gov-tab">
              <div className="row">
                <Select aria-label={tr('gov.model')} showSearch optionFilterProp="label" style={{ minWidth: 260 }}
                  value={model ? `${model.type}/${model.key}` : undefined}
                  placeholder={tr('gov.selectModel')}
                  options={models.map((m) => ({
                    value: `${m.type}/${m.key}`,
                    label: `${m.name} · ${m.type}`,
                  }))}
                  onChange={setModelId} />
                <Select aria-label={tr('gov.from')} style={{ width: 190 }}
                  value={fromSeq} options={revisionOptions}
                  onChange={(value) => {
                    setFromSeq(value);
                    if (model) void run(() => loadDiff(model, value, toSeq));
                  }} />
                <span aria-hidden>→</span>
                <Select aria-label={tr('gov.to')} style={{ width: 190 }}
                  value={toSeq} options={revisionOptions}
                  onChange={(value) => {
                    setToSeq(value);
                    if (model) void run(() => loadDiff(model, fromSeq, value));
                  }} />
                <IconBtn label={tr('gov.capture')} disabled={busy || !model
                  || !can('edit')}
                  onClick={() => model && void run(async () => {
                    await governanceApi.capture(identity, appKey,
                      workspaceKey, model.type, model.key);
                    await loadDiff(model);
                  })}>
                  <HistoryOutlined />
                </IconBtn>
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
                <Button icon={<SendOutlined />} loading={busy}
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
                <Select aria-label={tr('gov.approvals')}
                  style={{ minWidth: 340 }}
                  value={selectedApproval?.id}
                  options={approvals.map((a) => ({
                    value: a.id,
                    label: `${a.requestKey} · ${a.status} · ${a.requester}`,
                  }))}
                  onChange={(id) => void run(async () => {
                    setSelectedApproval(await governanceApi.approval(
                      identity, id));
                  })} />
                {selectedApproval && (
                  <>
                    <Tag>{selectedApproval.status}</Tag>
                    <span className="muted">
                      {tr('gov.requester')}: {selectedApproval.requester}
                    </span>
                    <Button icon={<CheckOutlined />} loading={busy}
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
              {selectedApproval?.diff?.map((modelDiff) => (
                <div key={`${modelDiff.type}/${modelDiff.key}`}>
                  <div className="row">
                    <strong>{modelDiff.name}</strong>
                    <span className="muted">{modelDiff.type}</span>
                    <Tag>{diffSummary(modelDiff)}</Tag>
                  </div>
                  <DiffView changes={modelDiff.changes} />
                </div>
              ))}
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
                <Button icon={<PlusOutlined />} loading={busy}
                  disabled={!can('edit')}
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
                  <pre className="gov-patch" aria-label={tr('gov.patch')}>
                    {commitDiff.patch}
                  </pre>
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
                  <Tag key={permission}>{permission}</Tag>
                ))}
              </div>
              {(roles?.roles ?? []).map((role) => (
                <div key={role.key} className="gov-commit-row">
                  <strong>{role.name}</strong>
                  <code>{role.key}</code>
                  {role.permissions.map((permission) => (
                    <Tag key={permission}>{permission}</Tag>
                  ))}
                  <span className="muted">
                    {(roles?.assignments ?? [])
                      .filter((a) => a.roleKey === role.key)
                      .map((a) => `${a.subjectType}:${a.subjectKey}`)
                      .join(', ')}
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
                      label: tr(`gov.${permission === 'approve'
                        ? 'approvePerm' : permission}` as never),
                    }))}
                  onChange={(values) => setRolePerms(values as string[])} />
                <Button icon={<PlusOutlined />} loading={busy}
                  disabled={!can('admin') || !roleKey}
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
