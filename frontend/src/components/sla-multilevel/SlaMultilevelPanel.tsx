import { formatDateTime, t as tr, useLocale } from '../../i18n';
import { useCallback, useEffect, useState } from 'react';
import {
  Button, Input, InputNumber, Modal, Rate, Select,
} from 'antd';
import {
  CheckOutlined, CloseOutlined, FireOutlined, PauseCircleOutlined,
  PlayCircleOutlined, ReloadOutlined, SendOutlined, StarOutlined,
  ThunderboltOutlined, WarningOutlined,
} from '@ant-design/icons';
import {
  PAUSE_REASON_CODES, SlaApiError, slaClient,
  type PauseReasonCode, type SlaClock,
  type SlaDesignWarning, type SlaMultilevelReport,
} from '../../api/slaClient';
import type { Identity } from '../../api/types';
import { IconBtn, toastError, toastSuccess } from '../ui';
import {
  anchorLabel, antiGamingPairs, breachedNowCount, canPause,
  canRequestOverride, canResume, clockDisplayName, clockRun,
  clockStateLabel, csatCaseClock, deadlinePassed, dedupeWarnings,
  goalPassed, hasOpenCaseClock, isClosedClock, isOwnOverride,
  displayPersonLabel, levelLabel, onTimeCell, pauseReasonLabel,
  sortClocks,
} from './multilevelLogic';

/* Score-9 vòng 2 (SCL-1/4/10): cấp bậc ClockCard — pill chỉ cho
   trạng thái thật, mốc giờ là nhãn:giá trị chữ tabular, mobile một
   cột không cắt/gãy. Style component-local, không chạm styles.css. */
const LOCAL_CSS = `
.sla9-body,.sla9-body>*{min-width:0;max-width:100%}
.sla9-clock{border:1px solid var(--border);border-left:3px solid var(--border);
  border-radius:8px;padding:12px 16px;display:grid;gap:12px;min-width:0;
  max-width:100%;box-sizing:border-box;background:var(--surface,#fff)}
.sla9-clock-head{display:flex;justify-content:space-between;align-items:flex-start;
  gap:8px 16px;flex-wrap:wrap;min-width:0}
.sla9-clock-id{min-width:0;flex:1 1 220px}
.sla9-level{display:block;font-size:11px;font-weight:600;letter-spacing:.06em;
  text-transform:uppercase;color:var(--muted);line-height:16px}
.sla9-name{display:block;font-size:15px;font-weight:600;line-height:20px;
  overflow-wrap:anywhere}
.sla9-meta{display:block;font-size:12px;color:var(--muted);line-height:16px;
  overflow-wrap:anywhere}
.sla9-clock-state{display:flex;align-items:center;gap:8px;flex-wrap:wrap;
  justify-content:flex-end}
.sla9-urgency{font-size:13px;font-weight:700;font-variant-numeric:tabular-nums;
  white-space:nowrap}
.sla9-urgency.danger{color:var(--ds-danger,#b42318)}
.sla9-urgency.warning{color:var(--ds-warning,#b54708)}
/* Vòng 5: mốc giờ giãn đầy card (trước khóa cột 330px, nửa phải
   card trống khi chỉ 2 mốc); dải tóm tắt đầu tab Hồ sơ. */
.sla9-milestones{display:grid;gap:8px 24px;margin:0;min-width:0;
  justify-content:space-between;
  grid-template-columns:repeat(auto-fit,minmax(230px,380px))}
.sla9-summary{display:grid;gap:1px;grid-template-columns:repeat(3,1fr);
  background:var(--border);border:1px solid var(--border);
  border-radius:8px;overflow:hidden;font-variant-numeric:tabular-nums}
.sla9-summary>span{display:grid;gap:2px;padding:10px 12px;
  background:var(--surface,#fff);font-size:12px;color:var(--muted)}
.sla9-summary strong{font-size:18px;line-height:22px;color:var(--text)}
.sla9-summary .danger strong{color:var(--ds-danger,#b42318)}
.sla9-milestone{display:grid;grid-template-columns:112px minmax(0,1fr);
  gap:8px;align-items:baseline;min-width:0}
.sla9-milestone dt{font-size:12px;color:var(--muted);line-height:16px}
.sla9-milestone dd{margin:0;font-size:13px;line-height:18px;
  font-variant-numeric:tabular-nums;overflow-wrap:anywhere}
.sla9-milestone dd.passed{color:var(--ds-danger,#b42318);font-weight:600}
.sla9-actions{display:flex;gap:8px;flex-wrap:wrap}
.sla9-pairs{display:grid;gap:8px 24px;min-width:0;
  grid-template-columns:repeat(auto-fit,minmax(230px,1fr))}
.sla9-required{color:var(--ds-danger,#b42318);font-weight:700}
.sla9-hint{font-size:12px;color:var(--muted)}
/* Vòng 3: disclosure là hàng có khung rõ (không trần), chevron của
   ds-disclosure giữ nguyên; rỗng gộp một empty-state. */
.sla9-body .ds-disclosure{border:1px solid var(--border);border-radius:8px;
  padding:0 12px;background:var(--surface,#fff);box-sizing:border-box}
.sla9-body .ds-disclosure>summary{min-height:44px;padding:6px 0}
.sla9-body .ds-disclosure[open]{padding-bottom:12px}
.sla9-empty{border:1px dashed var(--border);border-radius:8px;
  padding:20px 16px;text-align:center;color:var(--muted);
  display:grid;gap:4px;justify-items:center}
.sla9-empty strong{color:var(--text);font-size:14px}
.sla9-modal .ant-modal-footer{display:flex;justify-content:flex-end;gap:8px}
@media (max-width:640px){
  .sla9-modal{max-width:calc(100vw - 24px)}
  .sla9-modal .ant-modal-footer{display:grid;
    grid-template-columns:1fr 1fr}
  .sla9-modal .ant-btn{min-height:44px;min-width:44px;width:100%}
  .sla9-modal .ant-input,.sla9-modal .ant-input-number,
  .sla9-modal .ant-select{min-height:44px}
  .sla9-modal .ant-modal-close{width:44px;height:44px}
  .sla9-body .ds-disclosure>summary{min-height:44px}
  /* Vòng 4: bảng báo cáo mobile thành thẻ nhãn:giá trị — header
     không gãy từng chữ, không cuộn ngang giấu cột. */
  .sla9-body .sla9-report{width:100%;min-width:0}
  .sla9-body .sla9-report thead{display:none}
  .sla9-body .sla9-report,.sla9-body .sla9-report tbody{display:block}
  .sla9-body .sla9-report tr{display:grid;gap:6px 16px;
    grid-template-columns:1fr 1fr;padding:10px 0;
    border-bottom:1px solid var(--border)}
  .sla9-body .sla9-report td{display:flex;justify-content:space-between;
    align-items:baseline;gap:12px;padding:0;border:0;font-size:13px;
    font-variant-numeric:tabular-nums;white-space:nowrap}
  .sla9-body .sla9-report td::before{content:attr(data-label);
    font-size:11px;font-weight:600;letter-spacing:.04em;
    text-transform:uppercase;color:var(--muted);white-space:normal}
  .sla9-body .sla9-report td:first-child{grid-column:1/-1;
    font-size:14px;font-weight:600;white-space:normal}
  .sla9-body .sla9-report td:first-child::before{content:none}
  .sla9-body .sla9-report td[data-wide]{grid-column:1/-1}
  .sla9-clock{padding:12px}
  .sla9-milestones,.sla9-pairs{grid-template-columns:minmax(0,1fr)}
  .sla9-milestone{grid-template-columns:104px minmax(0,1fr)}
  .sla9-clock-state{justify-content:flex-start}
  .sla9-actions .ant-btn{min-height:40px}
}
`;

type Section<T> =
  | { status: 'loading' }
  | { status: 'ok'; data: T }
  | { status: 'notReady' }
  | { status: 'failed' };

const sectionOf = async <T,>(load: () => Promise<T>): Promise<Section<T>> => {
  try {
    return { status: 'ok', data: await load() };
  } catch (error) {
    return error instanceof SlaApiError && error.notReady
      ? { status: 'notReady' }
      : { status: 'failed' };
  }
};

/**
 * Panel SLA đa cấp (pha 2/3): đồng hồ Hồ sơ/Giai đoạn/Quy trình/Bước
 * độc lập theo lượt, Goal/Deadline/Passed, mức khẩn + lý do, pause có
 * mã lý do, xin/duyệt gia hạn, cảnh báo thiết kế, báo cáo tách cấp +
 * roll-up, cặp chỉ số chống lách, CSAT/thúc giục. API đa cấp đang
 * triển khai song song: phần chưa có hiện "chưa sẵn sàng" trung thực,
 * không dữ liệu giả. variant=case gắn trong Hồ sơ, overview ở Tổng quan.
 */
export function SlaMultilevelPanel({ identity, caseId, variant }: {
  identity: Identity;
  caseId?: string;
  variant: 'case' | 'overview';
}) {
  useLocale();
  const [clocks, setClocks] = useState<Section<SlaClock[]>>({ status: 'loading' });
  const [clocksTruncated, setClocksTruncated] = useState(false);
  const [warnings, setWarnings] = useState<Section<SlaDesignWarning[]>>({ status: 'loading' });
  const [report, setReport] = useState<Section<SlaMultilevelReport>>({ status: 'loading' });
  const [busyId, setBusyId] = useState<string | null>(null);
  const [pauseTarget, setPauseTarget] = useState<SlaClock | null>(null);
  const [pauseReason, setPauseReason] = useState<PauseReasonCode>('WAITING_CUSTOMER_INFO');
  const [pauseNote, setPauseNote] = useState('');
  const [overrideTarget, setOverrideTarget] = useState<SlaClock | null>(null);
  const [overrideHours, setOverrideHours] = useState<number>(4);
  const [overrideReason, setOverrideReason] = useState('');
  const [csatScore, setCsatScore] = useState(0);

  const load = useCallback(async () => {
    // Một request duy nhất: pendingOverride đã nằm trong từng
    // đồng hồ của list response (AG-3, hết N request).
    const nextClocks = await sectionOf(async () => {
      const list = await slaClient.listClocks(identity, caseId);
      setClocksTruncated(list.scanTruncated);
      return list.clocks;
    });
    setClocks(nextClocks);
    const [nextWarnings, nextReport] = await Promise.all([
      sectionOf(() => slaClient.designWarnings(
        identity, nextClocks.status === 'ok' ? nextClocks.data : [])),
      sectionOf(() => slaClient.report(identity, caseId)),
    ]);
    setWarnings(nextWarnings);
    setReport(nextReport);
  }, [identity, caseId]);

  useEffect(() => { void load(); }, [load]);

  const act = async (
    clock: SlaClock, run: () => Promise<unknown>, done: string,
  ) => {
    setBusyId(clock.id);
    try {
      await run();
      toastSuccess(done);
      await load();
    } catch {
      toastError(tr('sla.mlActionFailed'));
    } finally {
      setBusyId(null);
    }
  };

  const sectionState = <T,>(section: Section<T>, empty: string) => {
    if (section.status === 'loading') {
      return <p className="muted">{tr('common.loading01fc')}</p>;
    }
    if (section.status === 'notReady') {
      return <p className="muted">{tr('sla.mlNotReady')}</p>;
    }
    if (section.status === 'failed') {
      return (
        <div className="empty-state">
          <WarningOutlined aria-hidden />
          <span>{tr('sla.mlLoadFailed')}</span>
          <Button size="small" onClick={() => void load()}>
            {tr('common.retry')}
          </Button>
        </div>
      );
    }
    return <p className="muted">{empty}</p>;
  };

  const clockRow = (clock: SlaClock) => {
    const run = clockRun(clock);
    const why = deadlinePassed(clock)
      ? tr('sla.mlDeadlineReached')
      : goalPassed(clock) ? tr('sla.mlGoalReached') : null;
    const anchor = anchorLabel(clock.anchor);
    const busy = busyId === clock.id;
    const milestone = (
      label: string, at: string | null | undefined, passed: boolean,
    ) => at ? (
      <div className="sla9-milestone">
        <dt>{label}</dt>
        <dd className={passed ? 'passed' : undefined}>
          {formatDateTime(at)}
        </dd>
      </div>
    ) : null;
    const name = clockDisplayName(clock);
    const recipient = displayPersonLabel(clock.recipient);
    const stateTone = isClosedClock(clock)
      ? (clock.breached ? 'badge danger' : 'badge success')
      : clock.state.toUpperCase() === 'BREACHED' ? 'badge danger'
        : canResume(clock) ? 'badge warning' : 'badge';
    const urgencyTone = deadlinePassed(clock) ? 'sla9-urgency danger'
      : goalPassed(clock) ? 'sla9-urgency warning' : 'sla9-urgency';
    const accent = deadlinePassed(clock)
      ? 'var(--ds-danger,#b42318)'
      : goalPassed(clock) || canResume(clock)
        ? 'var(--ds-warning,#b54708)' : undefined;
    return (
      <article key={clock.id} className="sla9-clock"
        style={{ borderLeftColor: accent }}>
        <div className="sla9-clock-head">
          <span className="sla9-clock-id">
            <span className="sla9-level">{levelLabel(clock.level)}</span>
            <strong className="sla9-name">{name}</strong>
            {(run != null || recipient || anchor) && (
              <span className="sla9-meta">
                {run != null && tr('sla.mlRun', [run])}
                {run != null && recipient ? ' · ' : ''}
                {recipient}
                {(run != null || recipient) && anchor ? ' · ' : ''}
                {anchor}
              </span>
            )}
          </span>
          <span className="sla9-clock-state">
            {clock.urgency != null && !isClosedClock(clock) && (
              <span className={urgencyTone}
                title={why ? `${tr('sla.urgencyWhy')}: ${why}` : undefined}>
                <FireOutlined aria-hidden />{' '}
                {tr('sla.urgencyLabel', [clock.urgency])}
              </span>
            )}
            <span className={stateTone}>
              {clockStateLabel(clock.state)}
            </span>
          </span>
        </div>
        <dl className="sla9-milestones">
          {milestone(tr('sla.mlGoal'), clock.goalAt, goalPassed(clock))}
          {milestone(
            tr('sla.mlDeadline'), clock.deadlineAt, deadlinePassed(clock))}
          {milestone(tr('sla.mlPassedDeadline'),
            (clock.passedDeadlineAts ?? []).find(
              (at) => Date.parse(at) > Date.now())
            ?? (clock.passedDeadlineAts ?? []).at(-1), false)}
          {clock.regulatorDeadlineAt && milestone(
            tr('sla.mlRegulatorShort'), clock.regulatorDeadlineAt, false)}
        </dl>
        {deadlinePassed(clock) && why && (
          <span className="muted">
            {tr('sla.urgencyWhy')}: {why}
          </span>
        )}
        {clock.pendingOverride && (
          <div style={{ display: 'grid', gap: 8 }}>
            <div className="row" style={{ gap: 8, flexWrap: 'wrap' }}>
              <span className="ds-alert warning"
                style={{ flex: '1 1 220px', minWidth: 0 }}>
                <WarningOutlined aria-hidden />
                <span>{tr('sla.mlOverridePending', [
                  clock.pendingOverride.newDeadlineAt
                    ? formatDateTime(clock.pendingOverride.newDeadlineAt)
                    : '—',
                ])}</span>
              </span>
              {!isOwnOverride(clock.pendingOverride, identity.user) && (
                <>
                  <Button size="small" type="primary" loading={busy}
                    icon={<CheckOutlined />}
                    onClick={() => void act(clock,
                      () => slaClient.decideOverride(
                        identity, clock.pendingOverride!.id, true,
                        String(clock.version ?? '')),
                      tr('sla.mlOverrideApproved'))}>
                    {tr('sla.mlApprove')}
                  </Button>
                  <Button size="small" danger loading={busy}
                    icon={<CloseOutlined />}
                    onClick={() => void act(clock,
                      () => slaClient.decideOverride(
                        identity, clock.pendingOverride!.id, false,
                        String(clock.version ?? '')),
                      tr('sla.mlOverrideRejected'))}>
                    {tr('sla.mlReject')}
                  </Button>
                </>
              )}
            </div>
            {(displayPersonLabel(
              clock.pendingOverride.requestedByName,
              clock.pendingOverride.requestedBy)
              || clock.pendingOverride.reason) && (
              <span className="muted">
                {displayPersonLabel(
                  clock.pendingOverride.requestedByName,
                  clock.pendingOverride.requestedBy) && tr(
                  'sla.mlOverrideRequestedBy',
                  [displayPersonLabel(
                    clock.pendingOverride.requestedByName,
                    clock.pendingOverride.requestedBy)])}
                {displayPersonLabel(
                  clock.pendingOverride.requestedByName,
                  clock.pendingOverride.requestedBy)
                  && clock.pendingOverride.reason ? ' · ' : ''}
                {clock.pendingOverride.reason && tr(
                  'sla.mlOverrideReasonShown',
                  [clock.pendingOverride.reason])}
              </span>
            )}
            {isOwnOverride(clock.pendingOverride, identity.user) && (
              <span className="muted">{tr('sla.mlOverrideOwn')}</span>
            )}
          </div>
        )}
        <div className="sla9-actions">
          {canPause(clock) && (
            <Button size="small" loading={busy}
              icon={<PauseCircleOutlined />}
              onClick={() => setPauseTarget(clock)}>
              {tr('sla.mlPause')}
            </Button>
          )}
          {canResume(clock) && (
            <Button size="small" type="primary" loading={busy}
              icon={<PlayCircleOutlined />}
              onClick={() => void act(clock,
                () => slaClient.resumeClock(identity, clock.id),
                tr('sla.mlResumedOk'))}>
              {tr('sla.mlResume')}
            </Button>
          )}
          {canRequestOverride(clock) && (
            <Button size="small" loading={busy}
              icon={<ThunderboltOutlined />}
              onClick={() => setOverrideTarget(clock)}>
              {tr('sla.mlOverride')}
            </Button>
          )}
          {canPause(clock) && (
            <Button size="small" loading={busy} icon={<SendOutlined />}
              onClick={() => void act(clock,
                () => slaClient.nudgeClock(identity, clock.id),
                tr('sla.mlNudgeSent'))}>
              {tr('sla.mlNudge')}
            </Button>
          )}
        </div>
      </article>
    );
  };

  const openClocks = clocks.status === 'ok'
    ? sortClocks(clocks.data.filter((c) => !isClosedClock(c))) : [];
  const closedClocks = clocks.status === 'ok'
    ? sortClocks(clocks.data.filter(isClosedClock)) : [];
  const clocksSection = (
    <div style={{ display: 'grid', gap: 8 }}>
      {clocks.status === 'ok' && clocksTruncated && (
        <span className="badge warning">
          <WarningOutlined aria-hidden /> {tr('sla.scanTruncated')}
        </span>
      )}
      {clocks.status === 'ok' && clocks.data.length > 0 ? (
        <>
          {variant === 'case' && (
            <div className="sla9-summary" aria-label={tr('sla.mlTitle')}>
              <span>{tr('sla.mlStateActive')}
                <strong>{openClocks.length}</strong></span>
              <span className={breachedNowCount(clocks.data) > 0
                ? 'danger' : undefined}>
                {tr('sla.mlBreachedNow')}
                <strong>{breachedNowCount(clocks.data)}</strong></span>
              <span>{tr('sla.mlStateCompleted')}
                <strong>{closedClocks.length}</strong></span>
            </div>
          )}
          {openClocks.map(clockRow)}
          {closedClocks.length > 0 && (
            <details className="ds-disclosure">
              <summary>
                {tr('sla.mlClosedClocks', [closedClocks.length])}
              </summary>
              <div style={{ display: 'grid', gap: 8, marginTop: 8 }}>
                {closedClocks.map(clockRow)}
              </div>
            </details>
          )}
        </>
      ) : sectionState(clocks, tr('sla.mlEmpty'))}
    </div>
  );

  const warningRows = warnings.status === 'ok'
    ? dedupeWarnings(warnings.data) : [];
  const warningsSection = (
    <details className="ds-disclosure">
      <summary>
        <WarningOutlined aria-hidden /> {tr('sla.mlWarnings')}
        {warningRows.length > 0 ? ` (${warningRows.length})` : ''}
      </summary>
      <div style={{ display: 'grid', gap: 8, marginTop: 8 }}>
        {warningRows.length > 0
          ? warningRows.map((warning) => (
            <div key={warning.key} className="ds-alert warning">
              <WarningOutlined aria-hidden />
              <span>{warning.label}</span>
            </div>
          ))
          : sectionState(warnings, tr('sla.mlWarningsEmpty'))}
      </div>
    </details>
  );

  const allClocks = clocks.status === 'ok' ? clocks.data : [];
  const reportSection = (
    <details className="ds-disclosure"
      open={variant === 'overview' && report.status === 'ok'
        && report.data.byLevel.length > 0}>
      <summary>{tr('sla.mlReport')}</summary>
      <div style={{ marginTop: 8, overflowX: 'auto' }}>
        {report.status === 'ok' && report.data.scanTruncated && (
          <p style={{ margin: '0 0 8px' }}>
            <span className="badge warning">
              <WarningOutlined aria-hidden /> {tr('sla.scanTruncated')}
            </span>
          </p>
        )}
        {report.status === 'ok' && report.data.byLevel.length > 0 ? (
          <>
            <table className="ds-table sla9-report">
              <thead>
                <tr>
                  <th>{tr('sla.mlTitle')}</th>
                  <th>{tr('sla.mlTotalCount')}</th>
                  <th>{tr('sla.mlOnTime')}</th>
                  <th>{tr('sla.mlBreachedNow')}</th>
                  <th>{tr('sla.mlBreachedCount')}</th>
                </tr>
              </thead>
              <tbody>
                {report.data.byLevel.map((row) => (
                  <tr key={row.level}>
                    <td>{levelLabel(row.level)}</td>
                    <td data-label={tr('sla.mlTotalCount')}>{row.total}</td>
                    <td data-wide data-label={tr('sla.mlOnTime')}>
                      {onTimeCell(row)}</td>
                    <td data-label={tr('sla.mlBreachedNow')}>
                      {breachedNowCount(allClocks, row.level)}</td>
                    <td data-label={tr('sla.mlBreachedCount')}>
                      {row.breached}</td>
                  </tr>
                ))}
                {report.data.rollup && (
                  <tr>
                    <td><strong>{tr('sla.mlRollup')}</strong></td>
                    <td data-label={tr('sla.mlTotalCount')}>
                      {report.data.rollup.total}</td>
                    <td data-wide data-label={tr('sla.mlOnTime')}>
                      {onTimeCell(report.data.rollup)}</td>
                    <td data-label={tr('sla.mlBreachedNow')}>
                      {breachedNowCount(allClocks, 'CASE')}</td>
                    <td data-label={tr('sla.mlBreachedCount')}>
                      {report.data.rollup.breached}</td>
                  </tr>
                )}
              </tbody>
            </table>
            <p className="muted" style={{ marginTop: 8 }}>
              {tr('sla.mlReportNote')}
            </p>
          </>
        ) : sectionState(report, tr('sla.mlReportEmpty'))}
      </div>
    </details>
  );

  const antiGamingSection = (
    <details className="ds-disclosure">
      <summary>{tr('sla.mlAntiGaming')}</summary>
      <div style={{ marginTop: 8, display: 'grid', gap: 8 }}>
        {report.status === 'ok' ? (
          <>
            <dl className="sla9-pairs">
              {antiGamingPairs(
                report.data.antiGaming, breachedNowCount(allClocks),
              ).map((pair) => (
                <div key={pair.key} className="sla9-milestone">
                  <dt>{pair.label}</dt>
                  <dd className={pair.key === 'breachedNow'
                    && pair.value !== '0' ? 'passed' : undefined}>
                    {pair.value}
                  </dd>
                </div>
              ))}
            </dl>
            {(report.data.antiGaming.pauseByReason ?? []).length > 0 && (
              <div className="row" style={{ gap: 8, flexWrap: 'wrap' }}>
                <span className="muted">{tr('sla.mlPauseByReason')}:</span>
                {report.data.antiGaming.pauseByReason!.map((entry) => (
                  <span key={entry.reasonCode}>
                    {pauseReasonLabel(entry.reasonCode)}:{' '}
                    <strong>{entry.count} {tr('sla.unitMinute')}</strong>
                  </span>
                ))}
              </div>
            )}
          </>
        ) : sectionState(report, tr('sla.mlReportEmpty'))}
      </div>
    </details>
  );

  const csatSection = (
    <details className="ds-disclosure">
      <summary>
        <StarOutlined aria-hidden /> {tr('sla.mlCsat')}
      </summary>
      <div style={{ marginTop: 8, display: 'grid', gap: 8 }}>
        {report.status === 'ok' ? (
          <>
            <span className="muted">
              {report.data.csat.count > 0 && report.data.csat.average != null
                ? tr('sla.mlCsatAvg', [
                  Math.round(report.data.csat.average * 10) / 10,
                  report.data.csat.count,
                ])
                : tr('sla.mlCsatEmpty')}
            </span>
            {caseId && clocks.status === 'ok'
              && hasOpenCaseClock(clocks.data)
              && !csatCaseClock(clocks.data) && (
              <span className="muted">{tr('sla.mlCsatAfterClose')}</span>
            )}
            {caseId && clocks.status === 'ok'
              && csatCaseClock(clocks.data) && (
              <div className="row" style={{ gap: 8, flexWrap: 'wrap' }}>
                <Rate aria-label={tr('sla.mlCsat')} value={csatScore}
                  onChange={setCsatScore} />
                <Button size="small" type="primary" disabled={csatScore === 0}
                  onClick={() => void (async () => {
                    try {
                      const caseClock = csatCaseClock(
                        clocks.status === 'ok' ? clocks.data : []);
                      if (!caseClock) return;
                      await slaClient.submitCsat(
                        identity, caseClock.id, csatScore);
                      toastSuccess(tr('sla.mlCsatSent'));
                      setCsatScore(0);
                      await load();
                    } catch {
                      toastError(tr('sla.mlActionFailed'));
                    }
                  })()}>
                  {tr('sla.mlCsatSubmit')}
                </Button>
              </div>
            )}
          </>
        ) : sectionState(report, tr('sla.mlCsatEmpty'))}
      </div>
    </details>
  );

  /* Rỗng thật (mọi mục ok + không dữ liệu): một empty-state thay
     4 disclosure trần + dòng trống chết. Lỗi/chưa sẵn sàng ở bất kỳ
     mục nào thì giữ nguyên từng mục để không nuốt trạng thái. */
  const allEmpty = clocks.status === 'ok' && clocks.data.length === 0
    && warnings.status === 'ok' && warningRows.length === 0
    && report.status === 'ok' && report.data.byLevel.length === 0
    && report.data.csat.count === 0;
  const body = allEmpty ? (
    <div className="sla9-body">
      <div className="sla9-empty">
        <strong>{tr('sla.mlEmpty')}</strong>
        <span>{tr('sla.mlReportEmpty')}</span>
      </div>
    </div>
  ) : (
    <div className="sla9-body"
      style={{ display: 'grid', gap: 12, minWidth: 0 }}>
      {clocksSection}
      {warningsSection}
      {reportSection}
      {antiGamingSection}
      {csatSection}
    </div>
  );

  return (
    <>
      <style>{LOCAL_CSS}</style>
      {variant === 'overview' ? (
        <section className="card" style={{ marginBottom: 16 }}
          aria-label={tr('sla.mlTitle')}>
          <div className="row" style={{ justifyContent: 'space-between' }}>
            <h2 style={{ margin: 0 }}>{tr('sla.mlTitle')}</h2>
            <IconBtn label={tr('common.refresh')}
              onClick={() => void load()}>
              <ReloadOutlined />
            </IconBtn>
          </div>
          <div style={{ marginTop: 12 }}>{body}</div>
        </section>
      ) : body}

      <Modal className="sla9-modal" title={tr('sla.mlPauseTitle')} open={pauseTarget != null}
        okText={tr('sla.mlPause')} cancelText={tr('common.cancel')}
        okButtonProps={{ disabled: !pauseNote.trim() }}
        onCancel={() => setPauseTarget(null)}
        onOk={() => {
          if (!pauseTarget || !pauseNote.trim()) return;
          const target = pauseTarget;
          setPauseTarget(null);
          void act(target, () => slaClient.pauseClock(identity, target.id, {
            reasonCode: pauseReason,
            note: pauseNote.trim(),
          }), tr('sla.mlPausedOk'));
          setPauseNote('');
        }}>
        <div style={{ display: 'grid', gap: 12 }}>
          <label className="sla-field">
            <span>{tr('sla.mlPauseReason')}</span>
            <Select aria-label={tr('sla.mlPauseReason')} value={pauseReason}
              style={{ width: '100%' }}
              options={PAUSE_REASON_CODES.map((code) => ({
                value: code, label: pauseReasonLabel(code),
              }))}
              onChange={setPauseReason} />
          </label>
          <label className="sla-field">
            <span>{tr('sla.mlPauseNote')}{' '}<span className="sla9-required" aria-hidden>*</span></span>
            <Input.TextArea aria-label={tr('sla.mlPauseNote')} rows={2}
              aria-invalid={!pauseNote.trim()} aria-required
              value={pauseNote}
              onChange={(e) => setPauseNote(e.target.value)} />
            {!pauseNote.trim() && (
              <span className="sla9-hint">
                {tr('sla.mlPauseNoteRequired')}
              </span>
            )}
          </label>
        </div>
      </Modal>

      <Modal className="sla9-modal" title={tr('sla.mlOverrideTitle')} open={overrideTarget != null}
        okText={tr('sla.mlOverride')} cancelText={tr('common.cancel')}
        okButtonProps={{
          disabled: !(overrideHours > 0) || !overrideReason.trim(),
        }}
        onCancel={() => setOverrideTarget(null)}
        onOk={() => {
          if (!overrideTarget || !(overrideHours > 0)) return;
          const target = overrideTarget;
          setOverrideTarget(null);
          // Version mới nhất trong list (modal mở lâu có thể cũ).
          const latest = clocks.status === 'ok'
            ? clocks.data.find((c) => c.id === target.id) : undefined;
          void act(target, () => slaClient.requestOverride(
            identity, target.id, {
              extensionBusinessMinutes: Math.round(overrideHours * 60),
              reason: overrideReason.trim(),
              expectedVersion: String(
                latest?.version ?? target.version ?? ''),
            }), tr('sla.mlOverrideSent'));
          setOverrideReason('');
        }}>
        <div style={{ display: 'grid', gap: 12 }}>
          <label className="sla-field">
            <span>{tr('sla.mlOverrideHours')}{' '}<span className="sla9-required" aria-hidden>*</span></span>
            <InputNumber aria-label={tr('sla.mlOverrideHours')}
              min={1} value={overrideHours} aria-required
              onChange={(v) => setOverrideHours(v ?? 0)}
              style={{ width: '100%' }} />
          </label>
          <label className="sla-field">
            <span>{tr('sla.mlOverrideReason')}{' '}<span className="sla9-required" aria-hidden>*</span></span>
            <Input.TextArea aria-label={tr('sla.mlOverrideReason')} rows={2}
              aria-invalid={!overrideReason.trim()} aria-required
              value={overrideReason}
              onChange={(e) => setOverrideReason(e.target.value)} />
            {!overrideReason.trim() && (
              <span className="sla9-hint">
                {tr('form.isRequired', [tr('sla.mlOverrideReason')])}
              </span>
            )}
          </label>
        </div>
      </Modal>
    </>
  );
}
