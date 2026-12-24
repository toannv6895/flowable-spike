import { formatDateTime, t as tr } from '../../i18n';
import { DS_TOKENS } from '../../designSystem';
import { useCallback, useEffect, useRef, useState } from 'react';
import {
  ClearOutlined, PlayCircleOutlined,
  SaveOutlined, StopOutlined,
} from '@ant-design/icons';
import {
  Button, Input, InputNumber, Modal, Radio, Select, Steps, Switch,
  Tag,
} from 'antd';
import type { Identity } from '../../api/types';
import { describeError, requestJson } from '../../formspike/api';
import {
  EditorLoading, InlineError, Pager, ScrollCue,
  toastError, toastSuccess, RefreshBtn } from '../ui';
import {
  can, hasPermission, usePermissions,
} from '../../api/rbacPermissions';
import { dayLabel } from '../audit/auditSearchLogic';
import { HubEmpty } from './shared';

// Hub housekeeping: retention + lịch tự động, wizard chạy thủ công
// 3 bước (phạm vi -> lọc & xem trước -> xác nhận) [docs], monitor
// runs lọc theo trạng thái, dừng run đang chạy. Ít chữ, không tên
// công nghệ, không UUID thô.

interface Counts {
  processInstances?: number; caseInstances?: number; auditRows?: number;
  documentRows?: number; commentRows?: number; indexRows?: number;
  decisionRows?: number; truncated?: boolean;
}
interface RunRow {
  id: string; status?: string; dryRun?: boolean; retentionDays?: number;
  startedBy?: string; startedAt?: string; finishedAt?: string | null;
  counts?: Counts; truncated?: boolean; errorMessage?: string | null;
  name?: string | null; scopeType?: string | null;
  definitionKey?: string | null;
}
interface StatusBody {
  config?: { retentionDays?: number; scheduleEnabled?: boolean };
  eligible?: Counts;
  lastRun?: RunRow | null;
}
interface PreviewBody {
  cutoff?: string; counts?: Counts; truncated?: boolean;
  sample?: {
    type?: string; name?: string | null;
    definitionKey?: string | null; finishedAt?: string | null;
  }[];
}

const PAGE_SIZE = 10;
const COUNT_LABELS: [keyof Counts, () => string][] = [
  ['processInstances', () => tr('common.process')],
  ['caseInstances', () => tr('common.case')],
  ['auditRows', () => tr('hub.countAudit')],
  ['documentRows', () => tr('hub.countDocuments')],
  ['commentRows', () => tr('hub.countComments')],
  ['indexRows', () => tr('hub.countIndex')],
  ['decisionRows', () => tr('hub.countDecisions')],
];

function CountsChips({ counts }: { counts?: Counts | null }) {
  if (!counts) return null;
  return (
    <span className="hub-chips">
      {COUNT_LABELS.map(([key, label]) => (
        <span key={key} className="hub-chip">
          {label()} <b>{counts[key] ?? 0}</b>
        </span>
      ))}
      {counts.truncated && <Tag color="gold">…</Tag>}
    </span>
  );
}

function totalOf(counts?: Counts | null): number {
  return (counts?.processInstances ?? 0)
    + (counts?.caseInstances ?? 0);
}

export function HousekeepingPanel({ identity }: { identity: Identity }) {
  const [status, setStatus] = useState<StatusBody | null>(null);
  const [retentionDays, setRetentionDays] =
    useState<number | null>(365);
  const retentionDirty = useRef(false);
  const retentionValid = retentionDays != null
    && Number.isInteger(retentionDays)
    && retentionDays >= 1 && retentionDays <= 3650;
  const [scheduleEnabled, setScheduleEnabled] = useState(false);
  const [runs, setRuns] = useState<RunRow[]>([]);
  const [runsTotal, setRunsTotal] = useState(0);
  const [page, setPage] = useState(0);
  const [statusFilter, setStatusFilter] = useState('');
  const [trend, setTrend] = useState<{ date: string; count: number }[]>([]);
  const [loading, setLoading] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [dryResult, setDryResult] = useState<RunRow | null>(null);
  // Wizard state; preview stale khi đổi bất kỳ filter nào.
  const [wizardOpen, setWizardOpen] = useState(false);
  const [step, setStep] = useState(0);
  const [scopeType, setScopeType] = useState('process');
  const [definitionKey, setDefinitionKey] = useState('');
  const [preview, setPreview] = useState<PreviewBody | null>(null);
  const [runName, setRunName] = useState('');
  const [batchSize, setBatchSize] = useState<number | null>(100);
  const batchValid = batchSize != null
    && Number.isInteger(batchSize)
    && batchSize >= 1 && batchSize <= 500;
  const { permissions } = usePermissions(identity);
  const canExecute = can(permissions,
    'hubHousekeepingExecute');
  const canWrite = hasPermission(permissions,
    'hub:instance:housekeeping:update');

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const filter = statusFilter
        ? `&status=${encodeURIComponent(statusFilter)}` : '';
      const [statusBody, runsBody, trendBody] = await Promise.all([
        requestJson<StatusBody>(identity, '/api/hub/housekeeping'),
        requestJson<{ items: RunRow[]; total: number }>(identity,
          `/api/hub/housekeeping/runs?start=${page * PAGE_SIZE}`
          + `&size=${PAGE_SIZE}${filter}`),
        requestJson<{ byDay?: { key: string; count: number }[] }>(
          identity, '/api/hub/domain-events/trend?days=14')
          .catch(() => ({ byDay: [] })),
      ]);
      setStatus(statusBody);
      // Không ghi đè số người dùng đang nhập (dry-run/refresh
      // từng nhảy ô về config 365 mà không giải thích).
      if (!retentionDirty.current) {
        setRetentionDays(statusBody.config?.retentionDays ?? 365);
      }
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
  }, [identity, page, statusFilter]);

  useEffect(() => { void load(); }, [load]);

  // Run đang chạy: tự refresh monitor để thấy tiến độ/kết thúc.
  const anyRunning = runs.some((r) => r.status === 'RUNNING');
  useEffect(() => {
    if (!anyRunning) return undefined;
    const timer = setInterval(() => { void load(); }, 3000);
    return () => clearInterval(timer);
  }, [anyRunning, load]);

  const saveConfig = async () => {
    if (!retentionValid) return;
    setBusy(true);
    try {
      await requestJson(identity, '/api/hub/housekeeping/config', {
        method: 'PUT',
        body: JSON.stringify({ retentionDays, scheduleEnabled }),
      });
      toastSuccess(tr('common.saved'));
      retentionDirty.current = false;
      await load();
    } catch (e) {
      toastError(describeError(e));
    } finally {
      setBusy(false);
    }
  };

  const dryRun = async () => {
    if (!retentionValid) return;
    setBusy(true);
    try {
      const result = await requestJson<RunRow>(
        identity, '/api/hub/housekeeping/run', {
          method: 'POST',
          // Manual preview/dry-run cũng bắt buộc filter thu hẹp
          // [docs]: dùng scope/definition đang chọn, không 'all'.
          body: JSON.stringify({
            dryRun: true, retentionDays, scopeType,
            definitionKey: definitionKey.trim() || undefined,
          }),
        });
      setDryResult(result);
      await load();
    } catch (e) {
      toastError(describeError(e));
    } finally {
      setBusy(false);
    }
  };

  const openWizard = () => {
    setStep(0);
    setPreview(null);
    setWizardOpen(true);
  };

  const loadPreview = async () => {
    if (!retentionValid) return;
    setBusy(true);
    try {
      const body = await requestJson<PreviewBody>(
        identity, '/api/hub/housekeeping/preview', {
          method: 'POST',
          body: JSON.stringify({
            retentionDays, scopeType,
            definitionKey: definitionKey.trim() || undefined,
          }),
        });
      setPreview(body);
    } catch (e) {
      toastError(describeError(e));
    } finally {
      setBusy(false);
    }
  };

  const startRun = async () => {
    if (!retentionValid || !batchValid) return;
    setBusy(true);
    try {
      await requestJson(identity, '/api/hub/housekeeping/run', {
        method: 'POST',
        body: JSON.stringify({
          dryRun: false, retentionDays, scopeType,
          definitionKey: definitionKey.trim() || undefined,
          batchSize, name: runName.trim() || undefined,
        }),
      });
      setWizardOpen(false);
      setDryResult(null);
      toastSuccess(tr('housekeeping.started'));
      await load();
    } catch (e) {
      toastError(describeError(e));
    } finally {
      setBusy(false);
    }
  };

  const stopRun = (runRow: RunRow) => {
    Modal.confirm({
      title: tr('housekeeping.stopConfirm'),
      okText: tr('housekeeping.stop'), okButtonProps: { danger: true },
      cancelText: tr('common.cancel'),
      onOk: async () => {
        try {
          await requestJson(identity,
            `/api/hub/housekeeping/runs/${runRow.id}/stop`,
            { method: 'POST' });
          await load();
        } catch (e) {
          toastError(describeError(e));
        }
      },
    });
  };

  const fmt = (v?: string | null) => {
    if (!v) return '—';
    const d = new Date(v);
    return Number.isNaN(d.getTime()) ? v : formatDateTime(d);
  };
  const trendMax = Math.max(1, ...trend.map((d) => d.count));
  const statusColor = (s?: string) => {
    const key = (s ?? '').toLowerCase();
    return key === 'completed' || key === 'success' ? 'green'
      : key === 'failed' || key === 'error' ? 'red'
        : key === 'running' ? DS_TOKENS.color.primary : 'default';
  };
  const statusText = (s?: string) => {
    const key = (s ?? '').toLowerCase();
    if (key === 'completed' || key === 'success') {
      return tr('hub.runCompleted');
    }
    if (key === 'failed' || key === 'error') return tr('hub.runFailed');
    if (key === 'running') return tr('hub.runRunning');
    if (key === 'stopped') return tr('hub.runStopped');
    return s ?? '—';
  };
  const previewTotal = totalOf(preview?.counts);
  const cutoff = preview?.cutoff
    ? new Date(preview.cutoff)
    : new Date(Date.now()
      - (retentionDays ?? 365) * 24 * 60 * 60 * 1000);

  return (
    <section data-region="hub.housekeeping" className="hub-panel housekeeping" aria-label={tr('housekeeping.title')}>
      <div className="hub-filters">
        <strong><ClearOutlined aria-hidden /> {tr('housekeeping.title')}</strong>
        <span className="audit-head-actions">
          <RefreshBtn label={tr('hub.reload')} disabled={loading} loading={loading} onClick={() => void load()} />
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
          <InputNumber min={0} max={9999} value={retentionDays}
            disabled={!canWrite}
            status={retentionValid ? undefined : 'error'}
            aria-label={tr('housekeeping.retention')}
            aria-invalid={!retentionValid}
            onChange={(v) => {
              retentionDirty.current = true;
              setRetentionDays(v);
              setDryResult(null);
              setPreview(null);
            }} />
          {tr('housekeeping.days')}
          {!retentionValid && (
            <span className="housekeeping-field-error" role="alert">
              {tr('housekeeping.retentionInvalid')}
            </span>
          )}
        </label>
        <label>
          {tr('housekeeping.schedule')}
          <Switch checked={scheduleEnabled} disabled={!canWrite}
            aria-label={tr('housekeeping.schedule')}
            onChange={setScheduleEnabled} />
        </label>
        {canWrite && (
          <Button icon={<SaveOutlined />} loading={busy}
            disabled={!retentionValid}
            onClick={() => void saveConfig()}>
            {tr('common.save')}
          </Button>)}
        {canWrite && (
          <Button icon={<PlayCircleOutlined />} loading={busy}
            disabled={!retentionValid}
            onClick={() => void dryRun()}>
            {tr('housekeeping.dryRun')}
          </Button>)}
        {canExecute && (
          <span className="housekeeping-danger">
            <Button danger icon={<PlayCircleOutlined />} loading={busy}
              onClick={openWizard}>
              {tr('housekeeping.wizard')}
            </Button>
          </span>
        )}
      </div>

      <p className="housekeeping-eligible">
        <span className="muted">{tr('housekeeping.eligible')}
          {dryResult ? ` · ${tr(dryResult.scopeType === 'case'
            ? 'common.case' : 'common.process')}` : ''}:</span>{' '}
        <CountsChips counts={dryResult?.counts ?? status?.eligible} />
      </p>

      {trend.length > 0 && (
        <div className="audit-agg" aria-label={tr('housekeeping.trend')}>
          <span className="muted">{tr('housekeeping.trend')}</span>
          <div className="audit-bars">
            {trend.map((day) => (
              <span key={day.date} className="audit-bar"
                title={`${dayLabel(day.date)} · ${day.count}`}>
                <small className="audit-bar-count">{day.count}</small>
                <span className="audit-bar-fill" style={{
                  height: `${Math.max(6, (day.count / trendMax) * 56)}px`,
                }} />
                <span className="audit-bar-label">
                  {dayLabel(day.date)}
                </span>
              </span>
            ))}
          </div>
        </div>
      )}

      <div className="hub-filters">
        <h3>{tr('housekeeping.runs')} · {runsTotal}</h3>
        <Select value={statusFilter} style={{ width: 160 }}
          aria-label={tr('common.status')}
          onChange={(v) => { setStatusFilter(v); setPage(0); }}
          options={[
            { value: '', label: tr('housekeeping.allStatuses') },
            { value: 'RUNNING', label: tr('hub.runRunning') },
            { value: 'COMPLETED', label: tr('hub.runCompleted') },
            { value: 'FAILED', label: tr('hub.runFailed') },
            { value: 'STOPPED', label: tr('hub.runStopped') },
          ]} />
      </div>
      {!loading && runs.length === 0 && (
        <HubEmpty text={tr('housekeeping.empty')}
          actionLabel={statusFilter
            ? tr('hub.clearFilters') : undefined}
          onAction={statusFilter ? () => {
            setStatusFilter(''); setPage(0);
          } : undefined} />
      )}
      {runs.length > 0 && (
      <ScrollCue className="hub-list housekeeping-runs" total={runsTotal}>
        <div>
          {runs.map((runRow) => (
            <div key={runRow.id} className="hub-row" data-row="true">
              <span className="hub-row-main">
                <strong>
                  {runRow.name
                    || (runRow.dryRun ? tr('housekeeping.dryRun')
                      : tr('housekeeping.run'))}
                  {' · '}{runRow.retentionDays ?? retentionDays ?? 365}
                  {' '}{tr('housekeeping.days')}
                  {runRow.definitionKey
                    ? ` · ${runRow.definitionKey}` : ''}
                </strong>
                <span className="muted">
                  {fmt(runRow.startedAt)}
                  {runRow.startedBy ? ` · ${runRow.startedBy}` : ''}
                  {runRow.errorMessage ? ` · ${runRow.errorMessage}` : ''}
                </span>
                <CountsChips counts={runRow.counts} />
              </span>
              {runRow.status === 'RUNNING' && canExecute && (
                <Button size="small" danger icon={<StopOutlined />}
                  onClick={() => stopRun(runRow)}>
                  {tr('housekeeping.stop')}
                </Button>
              )}
              <Tag color={statusColor(runRow.status)}>
                {statusText(runRow.status)}
              </Tag>
            </div>
          ))}
        </div>
      </ScrollCue>
      )}
      <Pager page={page} perPage={PAGE_SIZE} total={runsTotal}
        onPage={setPage} />

      <Modal open={wizardOpen} title={tr('housekeeping.wizard')}
        onCancel={() => setWizardOpen(false)} footer={null}
        destroyOnClose>
        <Steps size="small" current={step} items={[
          { title: tr('housekeeping.stepScope') },
          { title: tr('housekeeping.stepFilter') },
          { title: tr('housekeeping.stepConfirm') },
        ]} />
        {step === 0 && (
          <div className="housekeeping-wizard-step">
            <Radio.Group value={scopeType}
              onChange={(e) => {
                setScopeType(e.target.value);
                setPreview(null);
              }}
              options={[
                { value: 'process', label: tr('common.process') },
                { value: 'case', label: tr('common.case') },
              ]} />
          </div>
        )}
        {step === 1 && (
          <div className="housekeeping-wizard-step">
            <label>
              {tr('housekeeping.retention')}
              <InputNumber min={0} max={9999} value={retentionDays}
                status={retentionValid ? undefined : 'error'}
                aria-label={tr('housekeeping.retention')}
                aria-invalid={!retentionValid}
                onChange={(v) => {
                  retentionDirty.current = true;
                  setRetentionDays(v);
                  setPreview(null);
                }} />
              {tr('housekeeping.days')}
              {!retentionValid && (
                <span className="housekeeping-field-error"
                  role="alert">
                  {tr('housekeeping.retentionInvalid')}
                </span>
              )}
            </label>
            <Input value={definitionKey}
              placeholder={tr('housekeeping.vdDefinitionKey')}
              aria-label={tr('housekeeping.definitionKey')}
              onChange={(e) => {
                setDefinitionKey(e.target.value);
                setPreview(null);
              }} />
            <Button icon={<PlayCircleOutlined />} loading={busy}
              disabled={!retentionValid}
              onClick={() => void loadPreview()}>
              {tr('housekeeping.preview')}
            </Button>
            {preview && (previewTotal === 0 ? (
              <p className="muted">{tr('housekeeping.previewEmpty')}</p>
            ) : (
              <>
                <p>
                  {tr('housekeeping.confirmDetail',
                    [retentionDays ?? 365, formatDateTime(cutoff)])}
                </p>
                <CountsChips counts={preview.counts} />
                {(preview.sample?.length ?? 0) > 0 && (
                  <>
                    <p className="muted">
                      {tr('housekeeping.previewSample')}
                    </p>
                    <ul className="housekeeping-sample">
                      {preview.sample?.map((row, i) => (
                        <li key={i}>
                          {row.name || row.definitionKey || '—'}
                          {' · '}{fmt(row.finishedAt)}
                        </li>
                      ))}
                    </ul>
                  </>
                )}
              </>
            ))}
          </div>
        )}
        {step === 2 && (
          <div className="housekeeping-wizard-step">
            <p>
              {tr('housekeeping.confirmDetail',
                [retentionDays ?? 365, formatDateTime(cutoff)])}
            </p>
            <CountsChips counts={preview?.counts} />
            <Input value={runName}
              placeholder={tr('housekeeping.vdRunName')}
              aria-label={tr('housekeeping.runName')}
              onChange={(e) => setRunName(e.target.value)} />
            <label>
              {tr('housekeeping.batchSize')}
              <InputNumber min={0} max={9999} value={batchSize}
                status={batchValid ? undefined : 'error'}
                aria-label={tr('housekeeping.batchSize')}
                aria-invalid={!batchValid}
                onChange={(v) => setBatchSize(v)} />
            </label>
          </div>
        )}
        <div className="housekeeping-wizard-footer">
          {step > 0 && (
            <Button onClick={() => setStep(step - 1)}>
              {tr('housekeeping.back')}
            </Button>
          )}
          {step < 2 && (
            <Button type="primary"
              disabled={step === 1 && previewTotal === 0}
              onClick={() => setStep(step + 1)}>
              {tr('housekeeping.next')}
            </Button>
          )}
          {step === 2 && (
            <Button danger type="primary" loading={busy}
              disabled={previewTotal === 0 || !retentionValid
                || !batchValid}
              onClick={() => void startRun()}>
              {tr('housekeeping.startDeletion')}
            </Button>
          )}
        </div>
      </Modal>
    </section>
  );
}
