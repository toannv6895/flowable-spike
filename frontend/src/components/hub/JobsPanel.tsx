import { t as tr } from '../../i18n';
import { useCallback, useEffect, useState } from 'react';
import { Button, Checkbox, Drawer, Input, Segmented, Select, Tag } from 'antd';
import {
  CalendarOutlined, ReloadOutlined, SearchOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { IconBtn, toastError, toastSuccess } from '../ui';
import { HubJob, hubApi } from './api';
import {
  JOB_KINDS, JOB_KIND_LABELS, JobKind, formatDateTime, jobActions, jobTitle,
} from './logic';
import {
  ACTION_ICONS, ACTION_LABELS, DueDateInput, HubEmpty, HubError, HubPager,
  MetaRow, confirmWithReason,
} from './shared';

const PER_PAGE = 20;

export function JobsPanel({ identity }: { identity: Identity }) {
  const [kind, setKind] = useState<JobKind>('deadletter');
  const [engine, setEngine] = useState('');
  const [query, setQuery] = useState('');
  const [onlyException, setOnlyException] = useState(false);
  const [page, setPage] = useState(0);
  const [items, setItems] = useState<HubJob[]>([]);
  const [total, setTotal] = useState(0);
  const [counts, setCounts] = useState<Record<string, number>>({});
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [detail, setDetail] = useState<HubJob | null>(null);
  const [nonce, setNonce] = useState(0);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const result = await hubApi.listJobs(identity, {
        kind, engine: engine || undefined, q: query.trim() || undefined,
        onlyException, page, perPage: PER_PAGE,
      });
      setItems(result.items);
      setTotal(result.total);
      setCounts(result.counts ?? {});
      setError(null);
    } catch (loadError) {
      setError(describeError(loadError));
    } finally {
      setLoading(false);
    }
  }, [identity, kind, engine, query, onlyException, page]);

  useEffect(() => {
    const timer = setTimeout(() => { void load(); }, 250);
    return () => clearTimeout(timer);
  }, [load, nonce]);

  const openDetail = async (job: HubJob) => {
    try {
      setDetail(await hubApi.jobDetail(identity, job.engine, job.kind, job.id));
    } catch (detailError) {
      toastError(describeError(detailError));
    }
  };

  const run = async (job: HubJob, body: {
    action: string; retries?: number; executeNow?: boolean;
    dueDate?: string; reason?: string;
  }) => {
    await hubApi.jobAction(identity, job.engine, job.kind, job.id, body);
    toastSuccess(`${ACTION_LABELS[body.action] ?? body.action} ✓`);
    setDetail(null);
    setNonce((n) => n + 1);
  };

  const runAction = (job: HubJob, action: string) => {
    if (action === 'reschedule') {
      let dueDate = '';
      confirmWithReason({
        title: `Reschedule ${jobTitle(job)}?`,
        okText: tr('hub.reschedule'),
        extra: <DueDateInput onChange={(iso) => { dueDate = iso; }} />,
        onOk: async (reason) => {
          if (!dueDate) {
            toastError(tr('common.dueDate'));
            throw new Error('dueDate required');
          }
          try {
            await run(job, { action, dueDate, reason: reason || undefined });
          } catch (actionError) {
            toastError(describeError(actionError));
            throw actionError;
          }
        },
      });
      return;
    }
    if (action === 'retry') {
      let executeNow = true;
      confirmWithReason({
        title: `Retry ${jobTitle(job)}?`,
        okText: tr('common.retry'),
        extra: (
          <Checkbox defaultChecked
            onChange={(event) => { executeNow = event.target.checked; }}>
            {tr('hub.executeNow')}
          </Checkbox>
        ),
        onOk: async (reason) => {
          try {
            await run(job, { action, executeNow, reason: reason || undefined });
          } catch (actionError) {
            toastError(describeError(actionError));
            throw actionError;
          }
        },
      });
      return;
    }
    confirmWithReason({
      title: `${ACTION_LABELS[action]} ${jobTitle(job)}?`,
      danger: action === 'delete',
      okText: ACTION_LABELS[action],
      onOk: async (reason) => {
        try {
          await run(job, { action, reason: reason || undefined });
        } catch (actionError) {
          toastError(describeError(actionError));
          throw actionError;
        }
      },
    });
  };

  return (
    <section className="hub-panel" aria-label={tr('hub.jobs')}>
      <div className="hub-filters">
        <Segmented value={kind}
          options={JOB_KINDS.map((value) => ({
            value,
            label: counts[value] != null
              ? `${JOB_KIND_LABELS[value]} ${counts[value]}`
              : JOB_KIND_LABELS[value],
          }))}
          onChange={(value) => { setKind(value as JobKind); setPage(0); }} />
        <Select className="hub-filter" value={engine} aria-label={tr('common.engine')}
          options={[
            { value: '', label: tr('common.engine') },
            { value: 'bpmn', label: 'BPMN' },
            { value: 'cmmn', label: 'CMMN' },
          ]}
          onChange={(value) => { setEngine(value); setPage(0); }} />
        <Input className="hub-search" placeholder={tr('form.search')} aria-label={tr('form.search')}
          prefix={<SearchOutlined aria-hidden />} value={query}
          onChange={(event) => { setQuery(event.target.value); setPage(0); }} />
        <Checkbox checked={onlyException}
          onChange={(event) => {
            setOnlyException(event.target.checked); setPage(0);
          }}>
          {tr('hub.exception')}
        </Checkbox>
        <IconBtn label={tr('hub.reload')} onClick={() => setNonce((n) => n + 1)}>
          <ReloadOutlined aria-hidden />
        </IconBtn>
      </div>
      <HubError error={error} />
      <div className="hub-list" aria-busy={loading}>
        {items.map((job) => (
          <div key={`${job.kind}-${job.id}`} className="hub-row">
            <button type="button" className="hub-row-main"
              onClick={() => { void openDetail(job); }}>
              <strong>{jobTitle(job)}</strong>
              <span className="muted">
                {job.engine.toUpperCase()} · {job.handlerType ?? '—'}
                {job.exceptionMessage ? ` · ${job.exceptionMessage}` : ''}
              </span>
            </button>
            <span className="hub-row-meta muted">
              {job.dueDate ? formatDateTime(job.dueDate)
                : formatDateTime(job.createTime)}
            </span>
            <Tag color={job.kind === 'deadletter' ? 'red' : 'default'}>
              {JOB_KIND_LABELS[job.kind] ?? job.kind}
            </Tag>
            <span className="muted">↻{job.retries ?? 0}</span>
            <span className="hub-row-actions">
              {jobActions(job.kind).map((action) => (
                <IconBtn key={action} label={ACTION_LABELS[action]}
                  danger={action === 'delete'}
                  onClick={() => runAction(job, action)}>
                  {action === 'reschedule'
                    ? <CalendarOutlined aria-hidden />
                    : ACTION_ICONS[action]}
                </IconBtn>
              ))}
            </span>
          </div>
        ))}
        {!loading && items.length === 0 && <HubEmpty text="—" />}
      </div>
      <HubPager page={page} perPage={PER_PAGE} total={total}
        onPage={setPage} />

      <Drawer open={detail != null} onClose={() => setDetail(null)}
        width="min(560px, 100vw)" title={detail ? jobTitle(detail) : ''}>
        {detail && (
          <div className="hub-detail">
            <div className="hub-detail-head">
              <Tag color={detail.kind === 'deadletter' ? 'red' : 'blue'}>
                {JOB_KIND_LABELS[detail.kind] ?? detail.kind}
              </Tag>
              <span className="muted">{detail.engine.toUpperCase()}</span>
              <span className="hub-row-actions">
                {jobActions(detail.kind).map((action) => (
                  <Button key={action} size="small"
                    danger={action === 'delete'}
                    icon={action === 'reschedule'
                      ? <CalendarOutlined aria-hidden />
                      : ACTION_ICONS[action]}
                    onClick={() => runAction(detail, action)}>
                    {ACTION_LABELS[action]}
                  </Button>
                ))}
              </span>
            </div>
            <MetaRow label={tr('hub.handler')}>{detail.handlerType ?? '—'}</MetaRow>
            <MetaRow label={tr('hub.retries')}>{detail.retries ?? 0}</MetaRow>
            <MetaRow label={tr('form.due')}>{formatDateTime(detail.dueDate)}</MetaRow>
            <MetaRow label={tr('hub.created')}>{formatDateTime(detail.createTime)}</MetaRow>
            <MetaRow label={tr('hub.lock')}>
              {detail.lockOwner
                ? `${detail.lockOwner} · ${formatDateTime(detail.lockExpirationTime)}`
                : '—'}
            </MetaRow>
            {detail.exceptionMessage && (
              <MetaRow label={tr('hub.exception')}>{detail.exceptionMessage}</MetaRow>
            )}
            {detail.stacktrace && (
              <>
                <h4>{tr('hub.stacktrace')}</h4>
                <pre className="hub-code">{detail.stacktrace}</pre>
              </>
            )}
            <details className="hub-tech">
              <summary>{tr('hub.jobID')}</summary>
              <code>{detail.id}</code>
              {detail.processInstanceId && (
                <code>{detail.processInstanceId}</code>
              )}
              {detail.scopeId && <code>{detail.scopeId}</code>}
            </details>
          </div>
        )}
      </Drawer>
    </section>
  );
}
