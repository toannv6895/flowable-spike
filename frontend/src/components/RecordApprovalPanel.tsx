import { useCallback, useEffect, useState } from 'react';
import { Modal, Tag } from 'antd';
import { formatDateTime, t as tr } from '../i18n';
import type { Identity } from '../api/types';
import { describeError, workApi } from '../formspike/api';
import { isRecord } from '../formspike/normalize';
import { Btn } from '../ui';
import { CanonicalIcon } from '../icons';
import { toastError, toastSuccess } from './ui';

type Row = Record<string, unknown>;

/**
 * Panel duyệt bản ghi trong chi tiết việc Work: chỉ hiện khi việc
 * gắn với bản ghi chờ duyệt (khai báo generic phía server). Chi
 * tiết đơn lấy qua cổng phân quyền bản ghi — trường ẩn vắng mặt.
 * Duyệt/từ chối/huỷ chạy đúng hành động đã khai, không phải nút
 * Hoàn thành thường.
 */
export function RecordApprovalPanel({ identity, taskId, onChanged }: {
  identity: Identity;
  taskId: string;
  onChanged: () => void;
}) {
  const [view, setView] = useState<Row | null>(null);
  const [busy, setBusy] = useState(false);
  const [confirm, setConfirm] = useState<string | null>(null);

  const load = useCallback(async () => {
    try {
      setView(await workApi.taskApproval(identity, taskId));
    } catch {
      setView(null);
    }
  }, [identity, taskId]);

  useEffect(() => { void load(); }, [load]);

  if (!view) return null;
  const record = isRecord(view.record) ? view.record : null;
  const fields = record && isRecord(record.fields)
    ? record.fields : {};
  const slaState = String(view.slaState ?? '');
  const dueAt = view.dueAt ? new Date(String(view.dueAt)) : null;
  const open = view.state === 'OPEN';

  const decide = async (decision: string) => {
    setBusy(true);
    try {
      await workApi.taskApprovalDecision(identity, taskId, decision);
      toastSuccess(decision === 'approve'
        ? tr('work.approvalApproved')
        : decision === 'reject'
          ? tr('work.approvalRejected')
          : tr('work.approvalCancelled'));
      setConfirm(null);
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
          {view.canCancel === true && (
            <Btn variant="secondary" loading={busy}
              onClick={() => setConfirm('cancel')}>
              {tr('common.cancel')}
            </Btn>
          )}
        </div>
      )}
      <Modal centered open={confirm != null}
        title={confirm === 'approve' ? tr('work.approve')
          : confirm === 'reject' ? tr('work.reject')
            : tr('common.cancel')}
        onCancel={() => setConfirm(null)}
        onOk={() => confirm && void decide(confirm)}
        okButtonProps={{ loading: busy }}
        destroyOnHidden>
        <p>{tr('work.approvalConfirm')}</p>
      </Modal>
    </div>
  );
}
