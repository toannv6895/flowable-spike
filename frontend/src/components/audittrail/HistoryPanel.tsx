import { formatDateTime, t as tr } from '../../i18n';
import { useCallback, useEffect, useState } from 'react';
import {
  BranchesOutlined, CheckCircleOutlined, ClockCircleOutlined,
  PlayCircleOutlined,
} from '@ant-design/icons';
import { Segmented } from 'antd';
import type { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { EditorLoading, InlineError, Pager, ScrollCue } from '../ui';
import { CanonicalIcon } from '../../icons';
import { historyApi, type HistoryRow } from './api';
import {
  decisionEntries, displayValue, formatDuration, historyKindLabel,
  historyStateLabel,
} from './logic';
import { Btn } from '../../ui';
// Tab History (batch E): timeline activity (process) / plan-item
// (case) + decisions DMN list/detail inputs/outputs (redact sẵn ở
// backend). Phân trang server start/size.

const PAGE_SIZE = 20;
const text = (v: unknown) => (v == null || v === '' ? '—' : String(v));
const fmt = (v: unknown) => {
  if (typeof v !== 'string' || !v) return '—';
  const d = new Date(v);
  return Number.isNaN(d.getTime()) ? '—' : formatDateTime(d, {
    day: '2-digit', month: '2-digit', year: 'numeric',
    hour: '2-digit', minute: '2-digit',
  });
};

export function HistoryPanel({ identity, scope, scopeId }: {
  identity: Identity;
  scope: 'case' | 'process';
  scopeId: string;
}) {
  const [view, setView] = useState<'timeline' | 'decisions'>('timeline');
  const [rows, setRows] = useState<HistoryRow[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [selected, setSelected] = useState<HistoryRow | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const start = page * PAGE_SIZE;
      const body = view === 'decisions'
        ? await historyApi.decisions(identity, scope, scopeId, start, PAGE_SIZE)
        : scope === 'case'
          ? await historyApi.planItems(identity, scopeId, start, PAGE_SIZE)
          : await historyApi.activities(identity, scopeId, start, PAGE_SIZE);
      setRows(body.items ?? []);
      setTotal(body.total ?? 0);
      setError(null);
    } catch (e) {
      setError(describeError(e));
      setRows([]);
      setTotal(0);
    } finally {
      setLoading(false);
    }
  }, [identity, scope, scopeId, page, view]);

  useEffect(() => { void load(); }, [load]);

  const openDecision = async (row: HistoryRow) => {
    setSelected(row);
    if (typeof row.id !== 'string') return;
    try {
      setSelected(await historyApi.decision(identity, row.id));
    } catch {
      // Giữ row list (đã có inputs/outputs) nếu detail lỗi.
    }
  };

  return (
    <div data-region="history.panel" className="history-panel">
      <div className="audit-trail-filters">
        <Segmented size="small" value={view}
          options={[
            { value: 'timeline', label: scope === 'case'
              ? tr('history.planItems') : tr('history.activities') },
            { value: 'decisions', label: tr('history.decisions') },
          ]}
          onChange={(value) => {
            setView(value as typeof view); setPage(0); setSelected(null);
          }} />
        <span className="muted">{tr('common.total')}: {total}</span>
      </div>
      {error && (
        <InlineError error={error} onRetry={() => void load()}
          onDismiss={() => setError(null)} />
      )}
      {loading && rows.length === 0 && <EditorLoading />}
      {!loading && !error && rows.length === 0 && (
        <p className="muted">{tr('history.empty')}</p>
      )}
      <ScrollCue className="audit-trail-list" total={total}>
        <div>
          {view === 'timeline' && rows.map((row, i) => {
            const done = Boolean(row.endTime ?? row.completedTime
              ?? row.endedTime ?? row.exitTime);
            const kind = historyKindLabel(row.activityType
              ?? row.planItemDefinitionType ?? row.state);
            const name = row.activityName ?? row.name
              ? text(row.activityName ?? row.name) : kind;
            const start = row.startTime ?? row.createTime
              ?? row.lastStartedTime;
            const end = row.endTime ?? row.completedTime
              ?? row.endedTime ?? row.exitTime;
            return (
              <div key={String(row.id ?? i)} className="audit-trail-row">
                <span className="audit-trail-icon">
                  {done ? <CheckCircleOutlined aria-hidden />
                    : <PlayCircleOutlined aria-hidden />}
                </span>
                <span className="audit-trail-main">
                  <strong title={name}>{name}</strong>
                  <span className="muted">
                    {kind}
                    {row.state
                      ? ` · ${historyStateLabel(row.state)}` : ''}
                    {row.assignee ? ` · ${text(row.assignee)}` : ''}
                    {row.completedBy ? ` · ${text(row.completedBy)}` : ''}
                  </span>
                  <span className="muted">
                    <ClockCircleOutlined aria-hidden /> {fmt(start)}
                    {end ? ` → ${fmt(end)}` : ''}
                    {typeof row.durationInMillis === 'number'
                      ? ` · ${formatDuration(row.durationInMillis)}` : ''}
                  </span>
                </span>
              </div>
            );
          })}
          {view === 'decisions' && rows.map((row, i) => (
            <Btn variant="ghost" key={String(row.id ?? i)} type="button"
              className={`audit-trail-row clickable${selected?.id === row.id ? ' active' : ''}`}
              onClick={() => void openDecision(row)}>
              <span className="audit-trail-icon">
                <BranchesOutlined aria-hidden />
              </span>
              <span className="audit-trail-main">
                <strong>
                  {text(row.decisionName ?? row.decisionKey
                    ?? row.decisionServiceKey)}
                </strong>
                <span className="muted">
                  <CanonicalIcon action={row.failed ? 'x' : 'check'}
                    context="status" />{' '}
                  {fmt(row.createdAt)}
                  {typeof row.durationMs === 'number'
                    ? ` · ${formatDuration(row.durationMs)}` : ''}
                  {row.actor ? ` · ${text(row.actor)}` : ''}
                </span>
              </span>
            </Btn>
          ))}
        </div>
      </ScrollCue>
      {view === 'decisions' && selected && (
        <div className="history-decision-detail">
          {([['history.inputs', selected.inputs],
             ['history.outputs', selected.outputs ?? selected.results]] as const)
            .map(([labelKey, value]) => {
              const entries = decisionEntries(value);
              return (
                <div key={labelKey}>
                  <b>{tr(labelKey)}</b>
                  {entries.length === 0
                    ? <p className="muted">—</p>
                    : entries.map(([k, v]) => (
                      <p key={k} className="history-kv" title={`${k}: ${v}`}>
                        <code>{k}</code> {v}
                      </p>
                    ))}
                </div>
              );
            })}
          {selected.errorMessage != null && (
            <p className="muted">{displayValue(selected.errorMessage)}</p>
          )}
        </div>
      )}
      <Pager page={page} perPage={PAGE_SIZE} total={total}
        onPage={setPage} />
    </div>
  );
}
