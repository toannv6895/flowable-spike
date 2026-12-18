import { useCallback, useEffect, useState } from 'react';
import { Button, Input, Select, Tag } from 'antd';
import { ReloadOutlined, SearchOutlined, SyncOutlined } from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { IconBtn, toastError, toastSuccess } from '../ui';
import {
  HubAuditItem, HubIdentity, HubIndexStatus, hubApi,
} from './api';
import { formatDateTime } from './logic';
import { HubEmpty, HubError, MetaRow, confirmWithReason } from './shared';

// Indexes / Identity (read-only) / Audit của Hub.

export function IndexesPanel({ identity }: { identity: Identity }) {
  const [status, setStatus] = useState<HubIndexStatus | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [rebuilding, setRebuilding] = useState(false);
  const [nonce, setNonce] = useState(0);

  useEffect(() => {
    let cancelled = false;
    hubApi.indexStatus(identity)
      .then((loaded) => { if (!cancelled) { setStatus(loaded); setError(null); } })
      .catch((loadError) => {
        if (!cancelled) setError(describeError(loadError));
      });
    return () => { cancelled = true; };
  }, [identity, nonce]);

  const rebuild = () => {
    confirmWithReason({
      title: 'Rebuild index?',
      okText: 'Rebuild',
      onOk: async () => {
        setRebuilding(true);
        try {
          const job = await hubApi.indexRebuild(identity);
          toastSuccess(`Rebuild ✓ ${job.indexed?.total ?? 0}`);
          setNonce((n) => n + 1);
        } catch (actionError) {
          toastError(describeError(actionError));
          throw actionError;
        } finally {
          setRebuilding(false);
        }
      },
    });
  };

  return (
    <section className="hub-panel" aria-label="Indexes">
      <div className="hub-filters">
        <Button type="primary" icon={<SyncOutlined aria-hidden />}
          loading={rebuilding} onClick={rebuild}>
          Rebuild
        </Button>
        <IconBtn label="Reload" onClick={() => setNonce((n) => n + 1)}>
          <ReloadOutlined aria-hidden />
        </IconBtn>
      </div>
      <HubError error={error} />
      {status && (
        <div className="hub-cards">
          <div className="hub-card">
            <span className="muted">Total</span>
            <strong>{status.total}</strong>
          </div>
          {Object.entries(status.byType ?? {}).map(([key, value]) => (
            <div key={key} className="hub-card">
              <span className="muted">{key}</span>
              <strong>{value}</strong>
            </div>
          ))}
          <div className="hub-card">
            <span className="muted">Content</span>
            <strong>{status.contentItems ?? 0}</strong>
          </div>
        </div>
      )}
      {status?.lastRebuild && (
        <div className="hub-detail">
          <MetaRow label="Last rebuild">
            <Tag color={status.lastRebuild.status === 'completed'
              ? 'green' : 'red'}>
              {status.lastRebuild.status}
            </Tag>
            {' '}{formatDateTime(status.lastRebuild.finishedAt
              ?? status.lastRebuild.startedAt)}
          </MetaRow>
          <MetaRow label="Indexed">
            case {status.lastRebuild.indexed?.case ?? 0}
            {' · '}process {status.lastRebuild.indexed?.process ?? 0}
            {' · '}task {status.lastRebuild.indexed?.task ?? 0}
          </MetaRow>
          {status.lastRebuild.error && (
            <MetaRow label="Error">{status.lastRebuild.error}</MetaRow>
          )}
        </div>
      )}
      {status && Object.keys(status.byStatus ?? {}).length > 0 && (
        <div className="hub-chips">
          {Object.entries(status.byStatus ?? {}).map(([key, value]) => (
            <span key={key} className="hub-chip">{key} {value}</span>
          ))}
        </div>
      )}
    </section>
  );
}

export function IdentityPanel({ identity }: { identity: Identity }) {
  const [data, setData] = useState<HubIdentity | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [query, setQuery] = useState('');
  const [nonce, setNonce] = useState(0);

  useEffect(() => {
    let cancelled = false;
    hubApi.identity(identity)
      .then((loaded) => { if (!cancelled) { setData(loaded); setError(null); } })
      .catch((loadError) => {
        if (!cancelled) setError(describeError(loadError));
      });
    return () => { cancelled = true; };
  }, [identity, nonce]);

  const needle = query.trim().toLowerCase();
  const users = (data?.users ?? []).filter((user) => !needle
    || `${user.id} ${user.label ?? ''} ${user.email ?? ''}`
      .toLowerCase().includes(needle));
  const groups = (data?.groups ?? []).filter((group) => !needle
    || `${group.id} ${group.label ?? ''}`.toLowerCase().includes(needle));

  return (
    <section className="hub-panel" aria-label="Identity">
      <div className="hub-filters">
        <Input className="hub-search" placeholder="Search" aria-label="Search"
          prefix={<SearchOutlined aria-hidden />} value={query}
          onChange={(event) => setQuery(event.target.value)} />
        <IconBtn label="Reload" onClick={() => setNonce((n) => n + 1)}>
          <ReloadOutlined aria-hidden />
        </IconBtn>
      </div>
      <HubError error={error} />
      {data && (
        <>
          <div className="hub-chips">
            {data.tenants.map((tenant) => (
              <span key={tenant.id} className="hub-chip">{tenant.label}</span>
            ))}
          </div>
          <h4>Users</h4>
          <div className="hub-list">
            {users.map((user) => (
              <div key={user.id} className="hub-row">
                <div className="hub-row-main hub-row-static">
                  <strong>{user.label ?? user.id}</strong>
                  <span className="muted">
                    {user.id}{user.email ? ` · ${user.email}` : ''}
                  </span>
                </div>
                <span className="hub-chips">
                  {(user.groups ?? []).slice(0, 4).map((group) => (
                    <span key={group} className="hub-chip">{group}</span>
                  ))}
                </span>
                {user.active === false && <Tag color="red">Inactive</Tag>}
              </div>
            ))}
            {users.length === 0 && <HubEmpty text="—" />}
          </div>
          <h4>Groups</h4>
          <div className="hub-list">
            {groups.map((group) => (
              <div key={`${group.kind ?? ''}-${group.id}`} className="hub-row">
                <div className="hub-row-main hub-row-static">
                  <strong>{group.label ?? group.id}</strong>
                  <span className="muted">{group.id}</span>
                </div>
                {group.kind && <Tag>{group.kind}</Tag>}
                {group.source && (
                  <span className="muted">{group.source}</span>
                )}
              </div>
            ))}
            {groups.length === 0 && <HubEmpty text="—" />}
          </div>
        </>
      )}
    </section>
  );
}

export function AuditPanel({ identity }: { identity: Identity }) {
  const [category, setCategory] = useState('HUB');
  const [action, setAction] = useState('');
  const [items, setItems] = useState<HubAuditItem[]>([]);
  const [categories, setCategories] = useState<string[]>(['HUB']);
  const [error, setError] = useState<string | null>(null);
  const [nonce, setNonce] = useState(0);

  const load = useCallback(async () => {
    try {
      const result = await hubApi.audit(identity, {
        category: category || undefined,
        action: action.trim() || undefined,
        limit: 100,
      });
      setItems(result.items);
      setCategories(result.categories);
      setError(null);
    } catch (loadError) {
      setError(describeError(loadError));
    }
  }, [identity, category, action]);

  useEffect(() => {
    const timer = setTimeout(() => { void load(); }, 250);
    return () => clearTimeout(timer);
  }, [load, nonce]);

  return (
    <section className="hub-panel" aria-label="Audit">
      <div className="hub-filters">
        <Select className="hub-filter" value={category} aria-label="Category"
          options={[
            { value: '', label: 'Category' },
            ...categories.map((value) => ({ value, label: value })),
          ]}
          onChange={setCategory} />
        <Input className="hub-search" placeholder="Action" aria-label="Action"
          prefix={<SearchOutlined aria-hidden />} value={action}
          onChange={(event) => setAction(event.target.value)} />
        <IconBtn label="Reload" onClick={() => setNonce((n) => n + 1)}>
          <ReloadOutlined aria-hidden />
        </IconBtn>
      </div>
      <HubError error={error} />
      <div className="hub-list">
        {items.map((item) => (
          <div key={item.id} className="hub-row">
            <div className="hub-row-main hub-row-static">
              <strong>{item.action}</strong>
              <span className="muted">
                {item.actor ?? '—'}
                {item.detail ? ` · ${item.detail}` : ''}
              </span>
            </div>
            <span className="hub-row-meta muted">
              {formatDateTime(item.createdAt)}
            </span>
            <Tag>{item.category}</Tag>
            <Tag color={item.outcome === 'SUCCESS' ? 'green' : 'red'}>
              {item.outcome}
            </Tag>
          </div>
        ))}
        {items.length === 0 && <HubEmpty text="—" />}
      </div>
    </section>
  );
}
