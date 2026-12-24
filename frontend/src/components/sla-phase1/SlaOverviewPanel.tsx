import { t as tr, useLocale } from '../../i18n';
import { useCallback, useEffect, useState } from 'react';
import { DashboardOutlined, FireOutlined, ReloadOutlined, WarningOutlined } from '@ant-design/icons';
import type { Identity } from '../../api/types';
import { slaClient } from '../../api/slaClient';
import { Button } from 'antd';
import { IconBtn } from '../ui';
import { displayPersonLabel } from '../sla-multilevel/multilevelLogic';
import { remainingLabel } from '../slaDashboardLogic';
import {
  breakdownLabel, displayName, inboxHref, isScanTruncated,
  isStaleOverview,
  percentileLabel, scopeLabel, sortInbox, urgencyTone,
  type SlaOverview,
} from './slaOverviewLogic';

/**
 * Tình hình SLA (phase 1, card trong trang Tổng quan): KPI + hộp việc xếp theo mức khẩn cộng dồn,
 * đọc GET /api/sla/dashboard/overview. Urgency có nhãn riêng
 * (sla.urgencyLabel), không đội nhãn Mức ưu tiên; hàng bấm được để mở
 * việc; tone dùng class badge dùng chung; có trạng thái
 * loading/rỗng/lỗi + thử lại thay vì biến mất im lặng (review M3).
 */

/* Score-9 vòng 2 (SCL-2/4): hàng khẩn hai tầng phân biệt được, hạn +
   mức khẩn là chữ tabular cùng baseline (không pill gãy dọc mobile),
   KPI nhãn:giá trị. Style component-local. */
const LOCAL_CSS = `
.sla9o{min-width:0;max-width:100%;box-sizing:border-box}
.sla9o-kpis{display:grid;gap:1px;margin-top:12px;
  grid-template-columns:repeat(5,minmax(0,1fr));
  background:var(--border);border:1px solid var(--border);
  border-radius:8px;overflow:hidden;font-variant-numeric:tabular-nums}
.sla9o-pcts{display:grid;grid-template-columns:1fr 1fr;gap:0;margin-top:12px;
  border-top:1px solid var(--border);border-bottom:1px solid var(--border)}
.sla9o-pct{padding:8px 16px 8px 0;font-size:13px;color:var(--muted);
  font-variant-numeric:tabular-nums;line-height:20px}
.sla9o-pct+.sla9o-pct{border-left:1px solid var(--border);padding-left:16px}
.sla9o-flags{display:flex;gap:8px;flex-wrap:wrap;margin-top:8px}
.sla9o-kpi{display:grid;gap:2px;padding:10px 12px;white-space:nowrap;
  background:var(--ds-surface);font-size:12px;color:var(--muted)}
.sla9o-kpi strong{font-size:18px;line-height:22px;color:var(--text)}
.sla9o-kpi.warn strong{color:var(--ds-warning)}
.sla9o-kpi.danger strong{color:var(--ds-danger)}
.sla9o-row{display:flex;justify-content:space-between;align-items:center;
  gap:8px 16px;padding:10px 0;color:inherit;text-decoration:none;
  border-bottom:1px solid var(--border);min-width:0}
.sla9o-main{min-width:0;flex:1 1 auto}
.sla9o-title{display:block;min-width:0;overflow:hidden;
  text-overflow:ellipsis;white-space:nowrap;line-height:20px}
.sla9o-sub{display:block;min-width:0;overflow:hidden;
  text-overflow:ellipsis;white-space:nowrap;font-size:12px;
  color:var(--muted);line-height:16px}
.sla9o-side{display:flex;align-items:baseline;gap:12px;flex:0 0 auto;
  font-variant-numeric:tabular-nums;white-space:nowrap}
.sla9o-due{font-size:13px;color:var(--muted)}
.sla9o-due.overdue{color:var(--ds-danger);font-weight:600}
.sla9o-urgency{font-size:13px;font-weight:700;min-width:76px;text-align:right}
.sla9o-urgency.danger{color:var(--ds-danger)}
.sla9o-urgency.warning{color:var(--ds-warning)}
@media (max-width:640px){
  .sla9o-kpis{grid-template-columns:1fr 1fr}
  .sla9o-kpi:last-child{grid-column:1/-1}
  .sla9o-kpi:last-child{display:flex;align-items:baseline;gap:8px}
  .sla9o-pcts{grid-template-columns:minmax(0,1fr)}
  .sla9o-pct{padding:8px 0}
  .sla9o-pct+.sla9o-pct{border-left:0;border-top:1px solid var(--border);
    padding-left:0}
  .sla9o-row{flex-direction:column;align-items:stretch;gap:4px;
    padding:12px 0;min-height:40px}
  .sla9o-title,.sla9o-sub{white-space:normal;overflow-wrap:anywhere}
  .sla9o-side{justify-content:space-between}
  .sla9o-urgency{min-width:0}
}
`;

export function SlaOverviewPanel({ identity }: { identity: Identity }) {
  useLocale();
  const [overview, setOverview] = useState<SlaOverview | null>(null);
  const [failed, setFailed] = useState(false);
  const [loading, setLoading] = useState(true);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      setOverview(await slaClient.overview<SlaOverview>(identity, 4));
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
      <section data-region="sla.overview" className="card sla9o" style={{ marginBottom: 16 }}
        aria-label={tr('sla.sLADashboard')} aria-busy={loading}>
        <style>{LOCAL_CSS}</style>
        {header}
        {failed && !loading ? (
          <div className="empty-state">
            <WarningOutlined />
            <span>{tr('sla.overviewLoadFailed')}</span>
            <Button size="small" onClick={() => void load()}>
              {tr('common.retry')}
            </Button>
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
    <section data-region="sla.overview" className="card sla9o" style={{ marginBottom: 16 }}
      aria-label={tr('sla.sLADashboard')} aria-busy={loading}>
      <style>{LOCAL_CSS}</style>
      {header}
      {kpis.total === 0 ? (
        <>
          {(overview.auditDegraded || isStaleOverview(overview)
            || isScanTruncated(overview)) && (
            <div className="sla9o-flags">
              {isScanTruncated(overview) && (
                <span className="badge warning">
                  <WarningOutlined /> {tr('sla.scanTruncated')}
                </span>
              )}
              {overview.auditDegraded && (
                <span className="badge warning">
                  <WarningOutlined /> {tr('sla.auditDegraded')}
                </span>
              )}
              {isStaleOverview(overview) && (
                <span className="badge warning">
                  <WarningOutlined /> {tr('sla.staleData')}
                </span>
              )}
            </div>
          )}
          {/* total=0: không hiện KPI 0/0 (0%) vô nghĩa — trạng thái
              rỗng trung tính, cùng câu chữ dùng chung toàn hệ. */}
          <div className="empty-state" role="status">
            <span>{tr('common.noData')}</span>
          </div>
        </>
      ) : (
      <>
      {/* Vòng 5: thứ tự đọc Tổng → Đang hoạt động → rủi ro/vi phạm →
          Xong (trước rủi ro đứng trước Tổng); vi phạm ghi rõ mẫu số. */}
      <div className="sla9o-kpis">
        <span className="sla9o-kpi">
          {tr('common.total')} <strong>{kpis.total}</strong>
        </span>
        <span className="sla9o-kpi">
          {tr('common.active')} <strong>{kpis.active}</strong>
        </span>
        <span className={`sla9o-kpi${kpis.atRisk > 0 ? ' warn' : ''}`}>
          {tr('common.atRisk')} <strong>{kpis.atRisk}</strong>
        </span>
        <span className={`sla9o-kpi${kpis.breached > 0 ? ' danger' : ''}`}>
          {tr('common.breached')}
          <strong>
            {kpis.breached}/{kpis.total} ({kpis.breachRatePercent}%)
          </strong>
        </span>
        <span className="sla9o-kpi">
          {tr('common.done')} <strong>{kpis.completed}</strong>
        </span>
      </div>
      {(overview.auditDegraded || isStaleOverview(overview)
        || isScanTruncated(overview)) && (
        <div className="sla9o-flags">
          {isScanTruncated(overview) && (
            <span className="badge warning">
              <WarningOutlined /> {tr('sla.scanTruncated')}
            </span>
          )}
          {overview.auditDegraded && (
            <span className="badge warning">
              <WarningOutlined /> {tr('sla.auditDegraded')}
            </span>
          )}
          {isStaleOverview(overview) && (
            <span className="badge warning">
              <WarningOutlined /> {tr('sla.staleData')}
            </span>
          )}
        </div>
      )}
      {kpis.total > 0 && (percentileLabel('reaction', overview.reactionDuration)
        || percentileLabel('completion', overview.completionDuration)) && (
        <div className="sla9o-pcts">
          {percentileLabel('reaction', overview.reactionDuration) && (
            <span className="sla9o-pct">
              {percentileLabel('reaction', overview.reactionDuration)}
            </span>
          )}
          {percentileLabel('completion', overview.completionDuration) && (
            <span className="sla9o-pct">
              {percentileLabel('completion', overview.completionDuration)}
            </span>
          )}
        </div>
      )}
      {inbox.length === 0 ? (
        <p className="muted" style={{ marginTop: 12 }}>
          {tr('sla.urgencyInboxEmpty')}
        </p>
      ) : (
        <div style={{ marginTop: 12 }}>
          {inbox.map((item) => {
            const name = displayName(item);
            const tone = urgencyTone(item);
            const assignee = displayPersonLabel(
              item.assigneeName, item.assignee);
            const why = breakdownLabel(item.breakdown);
            return (
              <a key={item.instanceId} href={inboxHref(item)}
                className="sla9o-row"
                aria-label={`${tr('common.open')}: ${scopeLabel(item.scopeType)}${name ? ` · ${name}` : ''}`}>
                <span className="sla9o-main">
                  <span className="sla9o-title"
                    title={`${scopeLabel(item.scopeType)}${name ? ` · ${name}` : ''}`}>
                    <strong>{scopeLabel(item.scopeType)}</strong>
                    {name && <span> · {name}</span>}
                  </span>
                  {(assignee || why) && (
                    <span className="sla9o-sub"
                      title={`${assignee}${assignee && why ? ' · ' : ''}${why}`}>
                      {assignee}
                      {assignee && why ? ' · ' : ''}
                      {why}
                    </span>
                  )}
                </span>
                <span className="sla9o-side">
                  {item.minutesRemaining != null && (
                    <span className={`sla9o-due${item.overdue ? ' overdue' : ''}`}>
                      {item.minutesRemaining < 0
                        ? `${tr('work.overdue')} ${remainingLabel(-item.minutesRemaining)}`
                        : `${tr('work.due')}: ${remainingLabel(item.minutesRemaining)}`}
                    </span>)}
                  {item.urgency > 0 && (
                  <span className={`sla9o-urgency${tone === 'danger' ? ' danger' : tone === 'warn' ? ' warning' : ''}`}
                    title={why
                      ? `${tr('sla.urgencyWhy')}: ${why}` : undefined}>
                    <FireOutlined aria-hidden />{' '}
                    {tr('sla.urgencyLabel', [item.urgency])}
                  </span>)}
                </span>
              </a>
            );
          })}
          {overview.urgencyInboxHasMore && (
            <p className="muted">{tr('sla.inboxHasMore')}</p>
          )}
        </div>
      )}
      </>
      )}
    </section>
  );
}
