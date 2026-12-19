import { formatDateTime, t as tr } from '../../i18n';
import { useCallback, useEffect, useState } from 'react';
import {
  ClearOutlined, PlayCircleOutlined, ReloadOutlined,
  SaveOutlined, ThunderboltOutlined,
} from '@ant-design/icons';
import { Button, InputNumber, Modal, Switch, Tag } from 'antd';
import type { Identity } from '../../api/types';
import { describeError, requestJson } from '../../formspike/api';
import {
  EditorLoading, IconBtn, InlineError, Pager, ScrollCue,
  toastError, toastSuccess,
} from '../ui';

// Hub housekeeping (batch E): retention + lịch tự động, chạy thử
// (dry-run counts) → chạy thật có confirm, monitor runs, trend sự
// kiện theo ngày. Ít chữ, không tên công nghệ, không UUID thô.

interface Counts {
  processInstances?: number; caseInstances?: number; auditRows?: number;
  documentRows?: number; commentRows?: number; indexRows?: number;
  decisionRows?: number; truncated?: boolean;
}
interface RunRow {
  id: string; status?: string; dryRun?: boolean; retentionDays?: number;
  startedBy?: string; startedAt?: string; finishedAt?: string | null;
  counts?: Counts; truncated?: boolean; errorMessage?: string | null;
}
interface StatusBody {
  config?: { retentionDays?: number; scheduleEnabled?: boolean };
  eligible?: Counts;
  lastRun?: RunRow | null;
}

const PAGE_SIZE = 10;
const COUNT_LABELS: [keyof Counts, string][] = [
  ['processInstances', 'Process'], ['caseInstances', 'Case'],
  ['auditRows', 'Audit'], ['documentRows', 'Documents'],
  ['commentRows', 'Comments'], ['indexRows', 'Index'],
  ['decisionRows', 'Decisions'],
];

function CountsChips({ counts }: { counts?: Counts | null }) {
  if (!counts) return null;
  return (
    <span className="hub-chips">
      {COUNT_LABELS.map(([key, label]) => (
        <span key={key} className="hub-chip">
          {label} <b>{counts[key] ?? 0}</b>
        </span>
      ))}
      {counts.truncated && <Tag color="gold">…</Tag>}
    </span>
  );
}

export function HousekeepingPanel({ identity }: { identity: Identity }) {
  const [status, setStatus] = useState<StatusBody | null>(null);
  const [retentionDays, setRetentionDays] = useState(365);
  const [scheduleEnabled, setScheduleEnabled] = useState(false);
  const [runs, setRuns] = useState<RunRow[]>([]);
  const [runsTotal, setRunsTotal] = useState(0);
  const [page, setPage] = useState(0);
  const [trend, setTrend] = useState<{ date: string; count: number }[]>([]);
  const [loading, setLoading] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [dryResult, setDryResult] = useState<RunRow | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const [statusBody, runsBody, trendBody] = await Promise.all([
        requestJson<StatusBody>(identity, '/api/hub/housekeeping'),
        requestJson<{ items: RunRow[]; total: number }>(identity,
          `/api/hub/housekeeping/runs?start=${page * PAGE_SIZE}&size=${PAGE_SIZE}`),
        requestJson<{ byDay?: { key: string; count: number }[] }>(
          identity, '/api/hub/domain-events/trend?days=14')
          .catch(() => ({ byDay: [] })),
      ]);
      setStatus(statusBody);
      setRetentionDays(statusBody.config?.retentionDays ?? 365);
      setScheduleEnabled(Boolean(statusBody.config?.scheduleEnabled));
      setRuns(runsBody.items ?? []);
      setRunsTotal(runsBody.total ?? 0);
      setTrend((trendBody.byDay ?? []).slice(-14)
        .map((d) => ({ date: d.key, count: d.count })));
      setError(null);
    } catch (e) {
      setError(describeError(e));
    } finally {
      setLoading(false);
    }
  }, [identity, page]);

  useEffect(() => { void load(); }, [load]);

  const saveConfig = async () => {
    setBusy(true);
    try {
      await requestJson(identity, '/api/hub/housekeeping/config', {
        method: 'PUT',
        body: JSON.stringify({ retentionDays, scheduleEnabled }),
      });
      toastSuccess('✓');
      await load();
    } catch (e) {
      toastError(describeError(e));
    } finally {
      setBusy(false);
    }
  };

  const run = async (dryRun: boolean) => {
    setBusy(true);
    try {
      const result = await requestJson<RunRow>(
        identity, '/api/hub/housekeeping/run', {
          method: 'POST',
          body: JSON.stringify({ dryRun, retentionDays }),
        });
      if (dryRun) setDryResult(result);
      else { setDryResult(null); toastSuccess('✓'); }
      await load();
    } catch (e) {
      toastError(describeError(e));
    } finally {
      setBusy(false);
    }
  };

  const confirmRun = () => Modal.confirm({
    title: tr('housekeeping.confirmRun'),
    okText: tr('housekeeping.run'), okButtonProps: { danger: true },
    cancelText: tr('common.cancel'),
    onOk: () => run(false),
  });

  const fmt = (v?: string | null) => {
    if (!v) return '—';
    const d = new Date(v);
    return Number.isNaN(d.getTime()) ? v : formatDateTime(d);
  };
  const trendMax = Math.max(1, ...trend.map((d) => d.count));
  const statusColor = (s?: string) => s === 'completed' || s === 'success'
    ? 'green' : s === 'failed' || s === 'error' ? 'red'
      : s === 'running' ? 'blue' : 'default';

  return (
    <section className="hub-panel housekeeping" aria-label={tr('housekeeping.title')}>
      <div className="hub-filters">
        <strong><ClearOutlined aria-hidden /> {tr('housekeeping.title')}</strong>
        <span className="audit-head-actions">
          <IconBtn label={tr('common.refresh')} disabled={loading}
            onClick={() => void load()}>
            <ReloadOutlined spin={loading} />
          </IconBtn>
        </span>
      </div>
      {error && (
        <InlineError error={error} onRetry={() => void load()}
          onDismiss={() => setError(null)} />
      )}
      {loading && !status && <EditorLoading />}

      <div className="housekeeping-config">
        <label>
          {tr('housekeeping.retention')}
          <InputNumber min={1} max={3650} value={retentionDays}
            aria-label={tr('housekeeping.retention')}
            onChange={(v) => setRetentionDays(v ?? 365)} />
          {tr('housekeeping.days')}
        </label>
        <label>
          {tr('housekeeping.schedule')}
          <Switch checked={scheduleEnabled}
            aria-label={tr('housekeeping.schedule')}
            onChange={setScheduleEnabled} />
        </label>
        <Button icon={<SaveOutlined />} loading={busy}
          onClick={() => void saveConfig()}>
          {tr('common.save')}
        </Button>
        <Button icon={<PlayCircleOutlined />} loading={busy}
          onClick={() => void run(true)}>
          {tr('housekeeping.dryRun')}
        </Button>
        <Button danger icon={<ThunderboltOutlined />} loading={busy}
          onClick={confirmRun}>
          {tr('housekeeping.run')}
        </Button>
      </div>

      <p className="housekeeping-eligible">
        <span className="muted">{tr('housekeeping.eligible')}:</span>{' '}
        <CountsChips counts={dryResult?.counts ?? status?.eligible} />
      </p>

      {trend.length > 0 && (
        <div className="audit-agg" aria-label={tr('housekeeping.trend')}>
          <span className="muted">{tr('housekeeping.trend')}</span>
          <div className="audit-bars">
            {trend.map((day) => (
              <span key={day.date} className="audit-bar"
                title={`${day.date}: ${day.count}`}>
                <span className="audit-bar-fill" style={{
                  height: `${Math.max(6, (day.count / trendMax) * 56)}px`,
                }} />
                <span className="audit-bar-label">
                  {day.date.slice(5)}
                </span>
              </span>
            ))}
          </div>
        </div>
      )}

      <h3>{tr('housekeeping.runs')} · {runsTotal}</h3>
      {!loading && runs.length === 0 && (
        <p className="muted">{tr('housekeeping.empty')}</p>
      )}
      <ScrollCue className="hub-list housekeeping-runs" total={runsTotal}>
        <div>
          {runs.map((runRow) => (
            <div key={runRow.id} className="hub-row">
              <span className="hub-row-main">
                <strong>
                  {runRow.dryRun ? tr('housekeeping.dryRun')
                    : tr('housekeeping.run')}
                  {' · '}{runRow.retentionDays ?? retentionDays}
                  {' '}{tr('housekeeping.days')}
                </strong>
                <span className="muted">
                  {fmt(runRow.startedAt)}
                  {runRow.startedBy ? ` · ${runRow.startedBy}` : ''}
                  {runRow.errorMessage ? ` · ${runRow.errorMessage}` : ''}
                </span>
                <CountsChips counts={runRow.counts} />
              </span>
              <Tag color={statusColor(runRow.status)}>
                {runRow.status ?? '—'}
              </Tag>
            </div>
          ))}
        </div>
      </ScrollCue>
      <Pager page={page} perPage={PAGE_SIZE} total={runsTotal}
        onPage={setPage} />
    </section>
  );
}
