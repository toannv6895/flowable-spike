import { t as tr, formatDateTime, useLocale } from '../../i18n';
import { useCallback, useEffect, useState } from 'react';
import { Modal, Spin } from 'antd';
import {
  CheckCircleOutlined, WarningOutlined,
} from '@ant-design/icons';
import type { Identity } from '../../api/types';
import {
  slaClient, type FailedPendingSignal,
} from '../../api/slaClient';
import { RefreshBtn, toastApiError, toastSuccess } from '../ui';
import { Btn } from '../../ui';
import {
  failedSignalKindKey, sanitizeSignalError, withoutSignal,
} from './slaFailedSignalsLogic';

/**
 * Tín hiệu SLA lỗi (FAILED) trong Tổng quan: danh sách tối thiểu +
 * đưa lại hàng đợi có xác nhận. Ít chữ: loại · số lần thử · thời
 * gian · lỗi một dòng đã sanitize; refresh icon-only; nút hàng
 * secondary text-only (constitution: icon chỉ cho primary/utility).
 * Rỗng/lỗi đều có trạng thái rõ + thử lại, không biến mất im lặng.
 */
const LOCAL_CSS = `
.slafs{min-width:0;max-width:100%;box-sizing:border-box}
.slafs-head{display:flex;align-items:center;gap:8px}
.slafs-head h2{margin:0;display:flex;align-items:center;gap:8px}
.slafs-row{display:flex;justify-content:space-between;align-items:center;
  gap:8px 16px;padding:10px 0;border-bottom:1px solid var(--border);
  min-width:0}
.slafs-row:last-child{border-bottom:0}
.slafs-main{min-width:0;flex:1 1 auto}
.slafs-title{display:block;line-height:20px;font-weight:600}
.slafs-meta{display:block;font-size:12px;color:var(--muted);
  line-height:16px;font-variant-numeric:tabular-nums}
.slafs-error{display:block;min-width:0;overflow:hidden;
  text-overflow:ellipsis;white-space:nowrap;font-size:12px;
  color:var(--muted);line-height:16px}
@media (max-width:640px){
  .slafs-row{flex-direction:column;align-items:stretch;gap:8px;
    padding:12px 0}
  .slafs-row .ds-btn{align-self:flex-start}
  .slafs-error{white-space:normal;overflow-wrap:anywhere}
}
`;

export function SlaFailedSignalsPanel(
  { identity }: { identity: Identity },
) {
  useLocale();
  const [rows, setRows] = useState<FailedPendingSignal[] | null>(null);
  const [failed, setFailed] = useState(false);
  const [loading, setLoading] = useState(true);
  const [busyId, setBusyId] = useState<number | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      setRows(await slaClient.failedPendingSignals(identity));
      setFailed(false);
    } catch {
      setFailed(true);
    } finally {
      setLoading(false);
    }
  }, [identity]);

  useEffect(() => { void load(); }, [load]);

  const confirmRequeue = (row: FailedPendingSignal) => {
    Modal.confirm({
      title: tr('sla.failedSignalRequeueConfirm'),
      okText: tr('sla.failedSignalRequeue'),
      cancelText: tr('common.cancel'),
      centered: true,
      onOk: async () => {
        setBusyId(row.id);
        try {
          await slaClient.requeuePendingSignal(identity, row.id);
          setRows((prev) => (prev ? withoutSignal(prev, row.id) : prev));
          toastSuccess(tr('sla.failedSignalRequeueDone'));
        } catch (error) {
          toastApiError(error, tr('sla.failedSignalsLoadFailed'));
          void load();
        } finally {
          setBusyId(null);
        }
      },
    });
  };

  return (
    <section data-region="sla.failed-signals" className="card slafs"
      aria-label={tr('sla.failedSignals')} aria-busy={loading}>
      <style>{LOCAL_CSS}</style>
      <div className="row" style={{ justifyContent: 'space-between' }}>
        <div className="slafs-head">
          <h2>
            <WarningOutlined aria-hidden />
            {tr('sla.failedSignals')}
          </h2>
          {rows != null && rows.length > 0 && (
            <span className="badge danger">{rows.length}</span>
          )}
        </div>
        <RefreshBtn loading={loading} onClick={() => void load()} />
      </div>
      {rows == null && loading ? (
        <div className="empty-state">
          <Spin />
          <span>{tr('common.loading')}</span>
        </div>
      ) : failed && rows == null ? (
        <div className="empty-state">
          <WarningOutlined aria-hidden />
          <span>{tr('sla.failedSignalsLoadFailed')}</span>
          <Btn variant="secondary" size="sm"
            onClick={() => void load()}>
            {tr('common.retry')}
          </Btn>
        </div>
      ) : rows != null && rows.length === 0 ? (
        <div className="empty-state">
          <CheckCircleOutlined aria-hidden />
          <span>{tr('sla.failedSignalsEmpty')}</span>
        </div>
      ) : (
        <div style={{ marginTop: 4 }}>
          {(rows ?? []).map((row) => {
            const kindKey = failedSignalKindKey(row.kind);
            const error = sanitizeSignalError(row.lastError);
            return (
              <div key={row.id} className="slafs-row">
                <div className="slafs-main">
                  <span className="slafs-title">
                    {kindKey
                      ? tr(kindKey as Parameters<typeof tr>[0])
                      : row.kind}
                  </span>
                  <span className="slafs-meta">
                    {tr('sla.failedSignalAttempts', [row.attempts])}
                    {' · '}
                    {formatDateTime(row.updatedAt, {
                      day: '2-digit', month: '2-digit',
                      hour: '2-digit', minute: '2-digit',
                    })}
                  </span>
                  {error && (
                    <span className="slafs-error">{error}</span>
                  )}
                </div>
                <Btn variant="secondary" size="sm"
                  loading={busyId === row.id}
                  disabled={busyId != null && busyId !== row.id}
                  onClick={() => confirmRequeue(row)}>
                  {tr('sla.failedSignalRequeue')}
                </Btn>
              </div>
            );
          })}
        </div>
      )}
    </section>
  );
}
