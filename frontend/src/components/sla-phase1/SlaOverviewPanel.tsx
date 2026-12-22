import { t as tr, useLocale } from '../../i18n';
import { useCallback, useEffect, useState } from 'react';
import { DashboardOutlined, FireOutlined, ReloadOutlined, WarningOutlined } from '@ant-design/icons';
import type { Identity } from '../../api/types';
import { identityHeaders } from '../../formspike/api';
import { csrfHeaders } from '../../api/identitySession';
import { IconBtn } from '../ui';
import { remainingLabel } from '../slaDashboardLogic';
import {
  displayName, inboxHref, scopeLabel, sortInbox, urgencyBadgeClass,
  type SlaOverview,
} from './slaOverviewLogic';

/**
 * Tổng quan SLA (phase 1): KPI + hộp việc xếp theo mức khẩn cộng dồn,
 * đọc GET /api/sla/dashboard/overview. Urgency có nhãn riêng
 * (sla.urgencyLabel), không đội nhãn Mức ưu tiên; hàng bấm được để mở
 * việc; tone dùng class badge dùng chung; có trạng thái
 * loading/rỗng/lỗi + thử lại thay vì biến mất im lặng (review M3).
 */
export function SlaOverviewPanel({ identity }: { identity: Identity }) {
  useLocale();
  const [overview, setOverview] = useState<SlaOverview | null>(null);
  const [failed, setFailed] = useState(false);
  const [loading, setLoading] = useState(true);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const res = await fetch('/api/sla/dashboard/overview?atRiskWithinHours=4', {
        headers: { ...identityHeaders(identity), ...csrfHeaders() },
      });
      if (!res.ok) throw new Error(String(res.status));
      setOverview(await res.json() as SlaOverview);
      setFailed(false);
    } catch {
      setFailed(true);
    } finally {
      setLoading(false);
    }
  }, [identity]);

  useEffect(() => { void load(); }, [load]);

  const header = (
    <div className="row" style={{ justifyContent: 'space-between' }}>
      <h2 style={{ margin: 0 }}>
        <DashboardOutlined /> {tr('sla.sLADashboard')}
      </h2>
      <IconBtn label={tr('common.refresh')} onClick={() => void load()}>
        <ReloadOutlined />
      </IconBtn>
    </div>
  );

  if (!overview) {
    return (
      <section className="card" style={{ marginBottom: 16 }}
        aria-label={tr('sla.sLADashboard')} aria-busy={loading}>
        {header}
        {failed && !loading ? (
          <div className="empty-state">
            <WarningOutlined />
            <span>{tr('sla.overviewLoadFailed')}</span>
            <button type="button" className="btn secondary"
              onClick={() => void load()}>
              {tr('common.retry')}
            </button>
          </div>
        ) : (
          <p className="muted" style={{ marginTop: 12 }}>
            {tr('common.loading01fc')}
          </p>
        )}
      </section>
    );
  }

  const { kpis } = overview.dashboard;
  const inbox = sortInbox(overview.urgencyInbox).slice(0, 8);

  return (
    <section className="card" style={{ marginBottom: 16 }}
      aria-label={tr('sla.sLADashboard')} aria-busy={loading}>
      {header}
      <div className="row" style={{ gap: 8, flexWrap: 'wrap', marginTop: 12 }}>
        <span className="badge">{tr('common.total')}: {kpis.total}</span>
        <span className="badge">{tr('common.active')}: {kpis.active}</span>
        <span className="badge warning">
          <WarningOutlined /> {tr('common.atRisk')}: {kpis.atRisk}
        </span>
        <span className="badge danger">
          <FireOutlined /> {tr('common.breached')}: {kpis.breached}
          {' '}({kpis.breachRatePercent}%)
        </span>
        <span className="badge">{tr('common.done')}: {kpis.completed}</span>
        {overview.auditDegraded && (
          <span className="badge warning">
            <WarningOutlined /> {tr('sla.auditDegraded')}
          </span>
        )}
      </div>
      {inbox.length === 0 ? (
        <p className="muted" style={{ marginTop: 12 }}>
          {tr('sla.urgencyInboxEmpty')}
        </p>
      ) : (
        <div style={{ marginTop: 12 }}>
          {inbox.map((item) => {
            const name = displayName(item);
            return (
              <a key={item.instanceId} href={inboxHref(item)}
                className="row"
                aria-label={`${tr('common.open')}: ${scopeLabel(item.scopeType)}${name ? ` · ${name}` : ''}`}
                style={{
                  justifyContent: 'space-between', flexWrap: 'nowrap',
                  padding: '6px 0', color: 'inherit',
                  textDecoration: 'none',
                  borderBottom: '1px solid var(--border, #eee)',
                }}>
                <span style={{ minWidth: 0, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                  <strong>{scopeLabel(item.scopeType)}</strong>
                  {name && <span className="muted"> · {name}</span>}
                  {item.assignee && (
                    <span className="muted"> · {item.assignee}</span>)}
                  {item.overdue && (
                    <span className="badge danger" style={{ marginLeft: 8 }}>
                      <FireOutlined /> {tr('work.overdue')}
                    </span>)}
                </span>
                <span className="row" style={{ gap: 8, flexWrap: 'nowrap' }}>
                  {item.minutesRemaining != null && (
                    <span className="muted">
                      {item.minutesRemaining < 0
                        ? `${tr('work.overdue')} ${remainingLabel(-item.minutesRemaining)}`
                        : `${tr('work.due')}: ${remainingLabel(item.minutesRemaining)}`}
                    </span>)}
                  <span className={urgencyBadgeClass(item)}>
                    {tr('sla.urgencyLabel', [item.urgency])}
                  </span>
                </span>
              </a>
            );
          })}
        </div>
      )}
    </section>
  );
}
