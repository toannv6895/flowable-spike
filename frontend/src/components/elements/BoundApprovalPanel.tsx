import { useCallback, useEffect, useState } from 'react';
import { Modal, Progress, Tag, Timeline } from 'antd';
import { t as tr } from '../../i18n';
import type { Identity } from '../../api/types';
import { describeError, workApi } from '../../formspike/api';
import { isRecord } from '../../formspike/normalize';
import { Btn, TextAreaField } from '../../ui';
import { toastError, toastSuccess } from '../ui';

type Row = Record<string, unknown>;

/**
 * Element Vận hành/duyệt bind thật: snapshot/quorum/phiếu từ lõi
 * duyệt theo (bindingKey, recordId), quyết định qua API thật.
 * Không dữ liệu mẫu khi đã bind; trạng thái rỗng/lỗi/không quyền
 * hiển thị trung tính.
 */
export function BoundApprovalPanel({ identity, bindingKey, recordId,
  disabled }: {
  identity?: Identity;
  bindingKey: string;
  recordId?: string;
  disabled?: boolean;
}) {
  const [view, setView] = useState<Row | null>(null);
  const [state, setState] = useState<'loading' | 'ready' | 'empty'
    | 'error'>('loading');
  const [busy, setBusy] = useState(false);
  const [confirm, setConfirm] = useState<string | null>(null);
  const [note, setNote] = useState('');

  const load = useCallback(async () => {
    if (!identity || !recordId) {
      setState('empty');
      return;
    }
    setState('loading');
    try {
      setView(await workApi.recordApprovalByRecord(
        identity, bindingKey, recordId));
      setState('ready');
    } catch {
      setView(null);
      setState('empty');
    }
  }, [identity, bindingKey, recordId]);

  useEffect(() => { void load(); }, [load]);

  if (!recordId) {
    return <p className="muted" data-testid="bound-approval">
      {tr('form.approvalBoundNoRecord')}</p>;
  }
  if (state === 'loading') {
    return <p className="muted" data-testid="bound-approval"
      aria-busy="true">{tr('common.loading')}</p>;
  }
  if (!view) {
    return <p className="muted" data-testid="bound-approval">
      {tr('form.approvalBoundEmpty')}</p>;
  }

  const fields = isRecord(view.snapshotFields)
    ? view.snapshotFields : {};
  const votes = Array.isArray(view.votes)
    ? view.votes.filter(isRecord) : [];
  const quorumRequired = Number(view.quorumRequired ?? 1);
  const approvals = Number(view.approvals ?? 0);
  const open = view.state === 'OPEN';
  const canDecide = open && view.canDecide === true && !disabled;

  const decide = async (decision: string) => {
    if (!identity) return;
    setBusy(true);
    try {
      const result = await workApi.recordApprovalDecide(
        identity, bindingKey, recordId, decision,
        note.trim() || undefined);
      toastSuccess(result.finalOutcome == null
        ? tr('work.approvalVoteRecorded')
        : decision === 'approve'
          ? tr('work.approvalApproved')
          : decision === 'reject'
            ? tr('work.approvalRejected')
            : tr('work.approvalChangesRequested'));
      setConfirm(null);
      setNote('');
      await load();
    } catch (e) {
      toastError(describeError(e));
    } finally {
      setBusy(false);
    }
  };

  return (
    <section data-testid="bound-approval">
      <div className="row" style={{ gap: 8, flexWrap: 'wrap',
        alignItems: 'center' }}>
        <strong>{tr('work.approval')}</strong>
        <Tag>{String(view.outcome ?? view.state ?? '—')}</Tag>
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
      </div>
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
                {' · '}{String(vote.decision ?? '')}
                {vote.note
                  ? <span className="muted">
                      {' '}· {String(vote.note)}
                    </span>
                  : null}
              </span>
            ),
          }))} />
      )}
      {canDecide && (
        <div className="row" style={{ gap: 8, flexWrap: 'wrap' }}>
          <Btn variant="primary" loading={busy}
            onClick={() => setConfirm('approve')}>
            {tr('work.approve')}
          </Btn>
          <Btn variant="secondary" loading={busy}
            onClick={() => setConfirm('reject')}>
            {tr('work.reject')}
          </Btn>
          <Btn variant="secondary" loading={busy}
            onClick={() => setConfirm('request-changes')}>
            {tr('work.requestChanges')}
          </Btn>
        </div>
      )}
      <Modal centered open={confirm != null}
        title={confirm === 'approve' ? tr('work.approve')
          : confirm === 'reject' ? tr('work.reject')
            : tr('work.requestChanges')}
        onCancel={() => setConfirm(null)}
        onOk={() => confirm && void decide(confirm)}
        okButtonProps={{ loading: busy }}
        destroyOnHidden>
        <p>{tr('work.approvalConfirm')}</p>
        <TextAreaField rows={3} value={note}
          placeholder={tr('work.approvalNote')}
          onChange={(event) => setNote(event.target.value)} />
      </Modal>
    </section>
  );
}
