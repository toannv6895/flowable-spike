// Unified audit panel (Hub/Identity) ít chữ: lọc category/actor/action,
// export CSV/JSON. GET /api/audit, GET /api/audit/export.
import { formatDateTime, t as tr } from '../i18n';
import { useCallback, useEffect, useState } from 'react';
import {
  DownloadOutlined, ReloadOutlined, UnorderedListOutlined,
} from '@ant-design/icons';
import { Input, Select } from 'antd';
import type { Identity } from '../api/types';
import { csrfHeaders } from '../api/identitySession';
import { IconBtn, toastError } from './ui';

interface AuditItem {
  id: number; category: string; action: string; actorType: string;
  actor?: string | null; resourceType?: string | null;
  resourceId?: string | null; outcome: string; detail?: string | null;
  createdAt: string;
}

const CATEGORIES = [
  'LOGIN', 'LOGOUT', 'DENIED', 'CONFIG', 'SYNC', 'DEPROVISION', 'RESOLVE',
  'AUTHORITY', 'ABAC', 'SESSION', 'SECRET',
];

const shortTime = (value: string): string => {
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value
    : formatDateTime(date, {
      day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit',
    });
};

export function AuditPanel({ identity }: { identity: Identity }) {
  const [items, setItems] = useState<AuditItem[]>([]);
  const [category, setCategory] = useState<string | undefined>();
  const [actor, setActor] = useState('');
  const [action, setAction] = useState('');
  const [loading, setLoading] = useState(false);

  const headers = useCallback((): Record<string, string> => ({
    'X-Tenant': identity.tenant || 'default',
    'X-User': identity.user || 'anonymous',
    ...(identity.groups ? { 'X-Groups': identity.groups } : {}),
    ...csrfHeaders(),
  }), [identity.tenant, identity.user, identity.groups]);

  const query = useCallback((): string => {
    const params = new URLSearchParams({ limit: '100' });
    if (category) params.set('category', category);
    if (actor.trim()) params.set('actor', actor.trim());
    if (action.trim()) params.set('action', action.trim());
    return params.toString();
  }, [category, actor, action]);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const response = await fetch(`/api/audit?${query()}`, {
        credentials: 'same-origin', headers: headers(),
      });
      const body = await response.json().catch(() => null);
      if (!response.ok) {
        throw new Error(body?.message ?? `HTTP ${response.status}`);
      }
      setItems(Array.isArray(body?.items) ? body.items : []);
    } catch (e) {
      toastError(e instanceof Error ? e.message : String(e));
    } finally {
      setLoading(false);
    }
  }, [query, headers]);

  useEffect(() => { void load(); }, [load]);

  const exportAs = async (format: 'csv' | 'json') => {
    try {
      const response = await fetch(
        `/api/audit/export?format=${format}&${query()}`,
        { credentials: 'same-origin', headers: headers() });
      if (!response.ok) throw new Error(`HTTP ${response.status}`);
      const blob = await response.blob();
      const url = URL.createObjectURL(blob);
      const link = document.createElement('a');
      link.href = url;
      link.download = `audit.${format}`;
      link.click();
      URL.revokeObjectURL(url);
    } catch (e) {
      toastError(e instanceof Error ? e.message : String(e));
    }
  };

  return (
    <section className="audit-panel" aria-label={tr('common.audit')}>
      <div className="assignment-row">
        <UnorderedListOutlined aria-hidden /> {tr('common.audit')}
        <Select<string>
          aria-label={tr('audit.auditCategory')}
          value={category}
          allowClear
          placeholder="category"
          onChange={setCategory}
          options={CATEGORIES.map((c) => ({ value: c, label: c }))}
        />
        <Input aria-label={tr('audit.auditActor')} placeholder="actor" value={actor}
          onChange={(e) => setActor(e.target.value)}
          onPressEnter={() => void load()} />
        <Input aria-label={tr('audit.auditAction')} placeholder="action" value={action}
          onChange={(e) => setAction(e.target.value)}
          onPressEnter={() => void load()} />
        <IconBtn label={tr('audit.reloadAudit')} onClick={() => void load()}>
          <ReloadOutlined spin={loading} aria-hidden />
        </IconBtn>
        <IconBtn label={tr('audit.exportAuditCSV')} onClick={() => void exportAs('csv')}>
          <DownloadOutlined aria-hidden /> CSV
        </IconBtn>
        <IconBtn label={tr('audit.exportAuditJSON')}
          onClick={() => void exportAs('json')}>
          <DownloadOutlined aria-hidden /> JSON
        </IconBtn>
      </div>
      <table className="audit-table">
        <thead>
          <tr>
            <th>{tr('common.time')}</th><th>{tr('common.category')}</th><th>{tr('common.action')}</th><th>{tr('audit.actor')}</th>
            <th>{tr('audit.resource')}</th><th>{tr('audit.outcome')}</th>
          </tr>
        </thead>
        <tbody>
          {items.map((item) => (
            <tr key={item.id} title={item.detail ?? undefined}>
              <td>{shortTime(item.createdAt)}</td>
              <td>{item.category}</td>
              <td>{item.action}</td>
              <td>{item.actor ?? item.actorType}</td>
              <td>{[item.resourceType, item.resourceId]
                .filter(Boolean).join(':') || '—'}</td>
              <td>{item.outcome}</td>
            </tr>
          ))}
          {items.length === 0 && (
            <tr><td colSpan={6}>—</td></tr>
          )}
        </tbody>
      </table>
    </section>
  );
}
