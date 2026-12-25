import { useCallback, useEffect, useState } from 'react';
import { Modal, Progress, Tag, Timeline } from 'antd';
import { formatDateTime, t as tr } from '../i18n';
import type { Identity } from '../api/types';
import { describeError, workApi } from '../formspike/api';
import { isRecord } from '../formspike/normalize';
import { Btn, TextAreaField } from '../ui';
import { CanonicalIcon } from '../icons';
import { toastError, toastSuccess } from './ui';

type Row = Record<string, unknown>;

const BLOCKER_KEYS: Record<string, string> = {
  APPROVAL_SOD_VIOLATION: 'work.approvalBlockerSod',
  APPROVAL_SNAPSHOT_STALE: 'work.approvalBlockerStale',
  APPROVAL_FORBIDDEN: 'work.approvalBlockerForbidden',
  APPROVAL_ALREADY_VOTED: 'work.approvalBlockerVoted',
  APPROVAL_EXPIRED: 'work.approvalBlockerExpired',
  APPROVAL_CLOSED: 'work.approvalBlockerClosed',
};

function voteLabel(decision: string): string {
  switch (decision) {
    case 'approve': return tr('work.approve');
    case 'reject': return tr('work.reject');
    case 'request-changes': return tr('work.requestChanges');
    case 'cancel': return tr('common.cancel');
    default: return decision;
  }
}

/**
 * Panel duyệt bản ghi trong chi tiết việc Work: nội dung đóng băng
 * (snapshot + hash + version), tiến độ quorum, phiếu đã ghi, quyết
 * định duyệt/từ chối/yêu cầu sửa/huỷ qua lõi duyệt phía server.
 * Trường ẩn vắng mặt theo quyền đọc của người xem.
 */
export function RecordApprovalPanel({ identity, taskId, onChanged }: {
  identity: Identity;
  taskId: string;
  onChanged: () => void;
}) {
  const [view, setView] = useState<Row | null>(null);
  const [loadError, setLoadError] = useState(false);
  const [busy, setBusy] = useState(false);
  const [confirm, setConfirm] = useState<string | null>(null);
  const [note, setNote] = useState('');

  const load = useCallback(async () => {
    try {
      setView(await workApi.taskApproval(identity, taskId));
      setLoadError(false);
    } catch {
      setView(null);
      setLoadError(true);
    }
  }, [identity, taskId]);

  useEffect(() => { void load(); }, [load]);

  if (!view) {
    return loadError ? null : (
      <div className="card" data-region="work.recordApproval"
        style={{ padding: 12, margin: '8px 0' }} aria-busy="true">
        <span className="muted">{tr('common.loading')}</span>
      </div>
    );
  }
  const record = isRecord(view.record) ? view.record : null;
  const snapshotFields = isRecord(view.snapshotFields)
    ? view.snapshotFields : null;
  const fields = snapshotFields
    ?? (record && isRecord(record.fields) ? record.fields : {});
  const slaState = String(view.slaState ?? '');
  const dueAt = view.dueAt ? new Date(String(view.dueAt)) : null;
  const open = view.state === 'OPEN';
  const quorumRequired = Number(view.quorumRequired ?? 1);
  const approvals = Number(view.approvals ?? 0);
  const votes = Array.isArray(view.votes)
    ? view.votes.filter(isRecord) : [];
  const blocker = typeof view.decideBlocker === 'string'
    ? BLOCKER_KEYS[view.decideBlocker] : undefined;

  const decide = async (decision: string) => {
    setBusy(true);
    try {
      const result = await workApi.taskApprovalDecision(
        identity, taskId, decision, note.trim() || undefined);
      toastSuccess(result.completed === false
        ? tr('work.approvalVoteRecorded')
        : decision === 'approve'
          ? tr('work.approvalApproved')
          : decision === 'reject'
            ? tr('work.approvalRejected')
            : decision === 'request-changes'
              ? tr('work.approvalChangesRequested')
              : tr('work.approvalCancelled'));
      setConfirm(null);
      setNote('');
      onChanged();
      await load();
    } catch (e) {
      toastError(describeError(e));
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="card" data-region="work.recordApproval"
      style={{ padding: 12, margin: '8px 0' }}>
      <div className="row" style={{ gap: 8, flexWrap: 'wrap',
        alignItems: 'center' }}>
        <strong>{String(view.label ?? tr('work.approval'))}</strong>
        {record && (
          <Tag>{String(record.status ?? '—')}</Tag>
        )}
        {typeof view.snapshotHash === 'string' && (
          <Tag title={view.snapshotHash}>
            {tr('work.approvalSnapshot')} v
            {String(view.snapshotVersion ?? 1)} · #
            {view.snapshotHash.slice(0, 8)}
          </Tag>
        )}
        {view.snapshotStale === true && (
          <Tag color="red">{tr('work.approvalStale')}</Tag>
        )}
        {open && slaState === 'breached' && (
          <Tag color="red">{tr('work.approvalOverdue')}</Tag>
        )}
        {open && slaState === 'atRisk' && (
          <Tag color="orange">{tr('work.approvalAtRisk')}</Tag>
        )}
        {dueAt && !Number.isNaN(dueAt.getTime()) && (
          <span className="muted">
            {tr('work.approvalDue')}: {formatDateTime(dueAt, {
              day: '2-digit', month: '2-digit', year: 'numeric',
              hour: '2-digit', minute: '2-digit',
            })}
          </span>
        )}
      </div>
      {record ? (
        <dl style={{ display: 'grid',
          gridTemplateColumns: 'repeat(auto-fit, minmax(160px, 1fr))',
          gap: '4px 16px', margin: '8px 0' }}>
          {Object.entries(fields).map(([name, value]) => (
            <div key={name}>
              <dt className="muted" style={{ fontSize: 12 }}>{name}</dt>
              <dd style={{ margin: 0 }}>{String(value ?? '—')}</dd>
            </div>
          ))}
        </dl>
      ) : (
        <p className="muted">{tr('work.approvalNoAccess')}</p>
      )}
      {quorumRequired > 1 && (
        <div style={{ margin: '8px 0' }}>
          <span className="muted">
            {tr('work.approvalQuorum')}: {approvals}/
            {quorumRequired}
          </span>
          <Progress percent={Math.round(
            (approvals / quorumRequired) * 100)} size="small"
            showInfo={false} />
        </div>
      )}
      {votes.length > 0 && (
        <Timeline style={{ marginTop: 8 }} items={votes.map(
          (vote, index) => ({
            key: index,
            color: vote.decision === 'approve' ? 'green'
              : vote.decision === 'reject' ? 'red' : 'orange',
            content: (
              <span>
                <strong>{String(vote.voterUser ?? '')}</strong>
                {vote.onBehalfOf
                  ? <span className="muted">
                      {' '}({tr('work.approvalOnBehalfOf')}{' '}
                      {String(vote.onBehalfOf)})
                    </span>
                  : null}
                {' · '}{voteLabel(String(vote.decision ?? ''))}
                {vote.note
                  ? <span className="muted">
                      {' '}· {String(vote.note)}
                    </span>
                  : null}
              </span>
            ),
          }))} />
      )}
      {open && blocker && (
        <p className="muted" role="status">
          {tr(blocker as Parameters<typeof tr>[0])}
        </p>
      )}
      {open && record && (
        <div className="row" style={{ gap: 8, flexWrap: 'wrap' }}>
          {view.canApprove === true && (
            <Btn variant="primary" loading={busy}
              icon={<CanonicalIcon action="check"
                context="primary" />}
              dataIcon="check"
              onClick={() => setConfirm('approve')}>
              {tr('work.approve')}
            </Btn>
          )}
          {view.canReject === true && (
            <Btn variant="secondary" loading={busy}
              onClick={() => setConfirm('reject')}>
              {tr('work.reject')}
            </Btn>
          )}
          {view.canRequestChanges === true && (
            <Btn variant="secondary" loading={busy}
              onClick={() => setConfirm('request-changes')}>
              {tr('work.requestChanges')}
            </Btn>
          )}
          {view.canCancel === true && (
            <Btn variant="secondary" loading={busy}
              onClick={() => setConfirm('cancel')}>
              {tr('common.cancel')}
            </Btn>
          )}
        </div>
      )}
      <Modal centered open={confirm != null}
        title={confirm ? voteLabel(confirm) : ''}
        onCancel={() => setConfirm(null)}
        onOk={() => confirm && void decide(confirm)}
        okButtonProps={{ loading: busy }}
        destroyOnHidden>
        <p>{tr('work.approvalConfirm')}</p>
        <TextAreaField rows={3} value={note}
          placeholder={tr('work.approvalNote')}
          onChange={(event) => setNote(event.target.value)} />
      </Modal>
    </div>
  );
}
