import { t as tr } from '../../i18n';
import { useCallback, useEffect, useState } from 'react';
import { Button, Drawer, Input, Segmented, Select, Tag } from 'antd';
import { ReloadOutlined, SearchOutlined } from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { IconBtn, toastError, toastSuccess } from '../ui';
import {
  HubInstance, HubInstanceDetail, hubApi,
} from './api';
import {
  INSTANCE_STATUS_OPTIONS, INSTANCE_TYPES, InstanceType,
  formatBytes, formatDateTime, instanceActions, instanceSubtitle,
  instanceTitle, typeLabel, variableText,
} from './logic';
import {
  ACTION_ICONS, ACTION_LABELS, HubEmpty, HubError, HubPager, MetaRow,
  StatusTag, confirmWithReason,
} from './shared';

const PER_PAGE = 20;

export function InstancesPanel({ identity }: { identity: Identity }) {
  const [type, setType] = useState<InstanceType>('case');
  const [status, setStatus] = useState('');
  const [definitionKey, setDefinitionKey] = useState('');
  const [query, setQuery] = useState('');
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [page, setPage] = useState(0);
  const [items, setItems] = useState<HubInstance[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [detail, setDetail] = useState<HubInstanceDetail | null>(null);
  const [nonce, setNonce] = useState(0);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const result = await hubApi.listInstances(identity, {
        type, status: status || undefined,
        definitionKey: definitionKey.trim() || undefined,
        q: query.trim() || undefined,
        from: from || undefined, to: to || undefined,
        page, perPage: PER_PAGE,
      });
      setItems(result.items);
      setTotal(result.total);
      setError(null);
    } catch (loadError) {
      setError(describeError(loadError));
    } finally {
      setLoading(false);
    }
  }, [identity, type, status, definitionKey, query, from, to, page]);

  useEffect(() => {
    const timer = setTimeout(() => { void load(); }, 250);
    return () => clearTimeout(timer);
  }, [load, nonce]);

  const openDetail = async (item: HubInstance) => {
    try {
      setDetail(await hubApi.instanceDetail(identity, item.type, item.id));
    } catch (detailError) {
      toastError(describeError(detailError));
    }
  };

  const runAction = (item: HubInstance, action: string) => {
    const dangerous = action === 'terminate' || action === 'delete';
    confirmWithReason({
      title: `${ACTION_LABELS[action]} ${instanceTitle(item)}?`,
      danger: dangerous,
      okText: ACTION_LABELS[action],
      onOk: async (reason) => {
        try {
          await hubApi.instanceAction(identity, item.type, item.id, action,
            reason || undefined);
          toastSuccess(`${ACTION_LABELS[action]} ✓`);
          setDetail(null);
          setNonce((n) => n + 1);
        } catch (actionError) {
          toastError(describeError(actionError));
          throw actionError;
        }
      },
    });
  };

  return (
    <section className="hub-panel" aria-label={tr('common.instances')}>
      <div className="hub-filters">
        <Segmented value={type} options={INSTANCE_TYPES.map((o) => ({ ...o }))}
          onChange={(value) => { setType(value as InstanceType); setPage(0); }} />
        <Select className="hub-filter" value={status}
          options={INSTANCE_STATUS_OPTIONS.map((o) => ({ ...o }))} aria-label={tr('common.status')}
          onChange={(value) => { setStatus(value); setPage(0); }} />
        <Input className="hub-filter" placeholder={tr('common.definition')}
          aria-label={tr('common.definition')} value={definitionKey}
          onChange={(event) => { setDefinitionKey(event.target.value); setPage(0); }} />
        <Input className="hub-search" placeholder={tr('form.search')} aria-label={tr('form.search')}
          prefix={<SearchOutlined aria-hidden />} value={query}
          onChange={(event) => { setQuery(event.target.value); setPage(0); }} />
        <input type="date" className="hub-date" aria-label={tr('common.from')} value={from}
          onChange={(event) => { setFrom(event.target.value); setPage(0); }} />
        <input type="date" className="hub-date" aria-label={tr('common.to')} value={to}
          onChange={(event) => { setTo(event.target.value); setPage(0); }} />
        <IconBtn label={tr('hub.reload')} onClick={() => setNonce((n) => n + 1)}>
          <ReloadOutlined aria-hidden />
        </IconBtn>
      </div>
      <HubError error={error} />
      <div className="hub-list" aria-busy={loading}>
        {items.map((item) => (
          <div key={`${item.type}-${item.id}`} className="hub-row">
            <button type="button" className="hub-row-main"
              onClick={() => { void openDetail(item); }}>
              <strong>{instanceTitle(item)}</strong>
              <span className="muted">{instanceSubtitle(item)}</span>
            </button>
            <span className="hub-row-meta muted">
              {formatDateTime(item.startTime)}
            </span>
            <StatusTag status={item.status} />
            <span className="hub-row-actions">
              {instanceActions(item.type, item.status).map((action) => (
                <IconBtn key={action} label={ACTION_LABELS[action]}
                  danger={action === 'delete' || action === 'terminate'}
                  onClick={() => runAction(item, action)}>
                  {ACTION_ICONS[action]}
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
        width="min(560px, 100vw)"
        title={detail ? instanceTitle(detail) : ''}>
        {detail && (
          <div className="hub-detail">
            <div className="hub-detail-head">
              <StatusTag status={detail.status} />
              <span className="muted">{instanceSubtitle(detail)}</span>
              <span className="hub-row-actions">
                {instanceActions(detail.type, detail.status).map((action) => (
                  <Button key={action} size="small"
                    danger={action === 'delete' || action === 'terminate'}
                    icon={ACTION_ICONS[action]}
                    onClick={() => runAction(detail, action)}>
                    {ACTION_LABELS[action]}
                  </Button>
                ))}
              </span>
            </div>
            <MetaRow label={tr('common.started')}>
              {formatDateTime(detail.startTime)}
              {detail.startedBy ? ` · ${detail.startedBy}` : ''}
            </MetaRow>
            {detail.endTime && (
              <MetaRow label={tr('hub.ended')}>{formatDateTime(detail.endTime)}</MetaRow>
            )}
            {detail.businessStatus && (
              <MetaRow label={tr('hub.businessStatus')}>{detail.businessStatus}</MetaRow>
            )}
            {(detail.currentActivities?.length ?? 0) > 0 && (
              <MetaRow label={tr('common.current')}>
                {detail.currentActivities!.map((name) => (
                  <Tag key={name} color="blue">{name}</Tag>
                ))}
              </MetaRow>
            )}
            <h4>{tr('common.variables')}</h4>
            {Object.keys(detail.variables ?? {}).length === 0
              ? <HubEmpty text="—" />
              : Object.entries(detail.variables ?? {}).map(([key, value]) => (
                <MetaRow key={key} label={key}>{variableText(value)}</MetaRow>
              ))}
            {(detail.tasks?.length ?? 0) > 0 && (
              <>
                <h4>{tr('common.tasks')}</h4>
                {detail.tasks!.map((task) => (
                  <div key={task.id} className="hub-mini-row">
                    <span>{instanceTitle(task)}</span>
                    <span className="muted">{task.assignee ?? '—'}</span>
                    <StatusTag status={task.status} />
                  </div>
                ))}
              </>
            )}
            {(detail.documents?.length ?? 0) > 0 && (
              <>
                <h4>{tr('common.documents')}</h4>
                {detail.documents!.map((doc) => (
                  <div key={doc.id} className="hub-mini-row">
                    <span>{doc.name}</span>
                    <span className="muted">
                      v{doc.version ?? 1} · {formatBytes(doc.size)}
                    </span>
                  </div>
                ))}
              </>
            )}
            {(detail.history?.length ?? 0) > 0 && (
              <>
                <h4>{tr('common.history')}</h4>
                {detail.history!.map((activity) => (
                  <div key={activity.id} className="hub-mini-row">
                    <span>{activity.name ?? activity.elementId ?? '—'}</span>
                    <span className="muted">
                      {activity.state ?? activity.type ?? ''}
                      {' · '}{formatDateTime(activity.startTime)}
                    </span>
                  </div>
                ))}
              </>
            )}
            <details className="hub-tech">
              <summary>{typeLabel(detail.type)} ID</summary>
              <code>{detail.id}</code>
              {detail.definitionId && <code>{detail.definitionId}</code>}
            </details>
          </div>
        )}
      </Drawer>
    </section>
  );
}
