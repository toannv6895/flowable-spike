import { fetchWithTimeout } from '../api/http';
// Unified audit panel (Hub/Identity) ít chữ: lọc category/actor/action,
// export CSV/JSON. GET /api/audit, GET /api/audit/export.
import { formatDateTime, t as tr, type MessageKey } from '../i18n';
import {
  actorLabel, auditActionLabel, auditDetailText, resourceLabel,
} from './audit/auditSearchLogic';
import { useCallback, useEffect, useState } from 'react';
import {
  DownloadOutlined, ReloadOutlined, UnorderedListOutlined,
} from '@ant-design/icons';
import { Input, Select } from 'antd';
import type { Identity } from '../api/types';
import { csrfHeaders } from '../api/identitySession';
import { IconBtn, toastError } from './ui';
import { Btn } from '../ui';
interface AuditItem {
  id: number; category: string; action: string; actorType: string;
  actor?: string | null; resourceType?: string | null;
  resourceId?: string | null; outcome: string; detail?: string | null;
  createdAt: string;
}

const CATEGORIES = [
  'LOGIN', 'LOGOUT', 'DENIED', 'CONFIG', 'SYNC', 'DEPROVISION', 'RESOLVE',
  'AUTHORITY', 'ABAC', 'SESSION', 'SECRET', 'CONTENT', 'HUB', 'INSPECT',
  'GOVERNANCE', 'BUSINESS',
];

// Raw category/outcome codes never reach the panel (sổ tay §2):
// every value renders as a locale label, unknown ones as "—".
const CATEGORY_KEYS: Record<string, MessageKey> = {
  LOGIN: 'audit.catLogin', LOGOUT: 'audit.catLogout',
  DENIED: 'audit.catDenied', CONFIG: 'audit.catConfig',
  SYNC: 'audit.catSync', DEPROVISION: 'audit.catDeprovision',
  RESOLVE: 'audit.catResolve', AUTHORITY: 'audit.catAuthority',
  ABAC: 'audit.catAbac', SESSION: 'audit.catSession',
  SECRET: 'audit.catSecret', CONTENT: 'audit.catContent',
  HUB: 'audit.catHub', INSPECT: 'audit.catInspect',
  GOVERNANCE: 'audit.catGovernance', BUSINESS: 'audit.catBusiness',
};
const OUTCOME_KEYS: Record<string, MessageKey> = {
  SUCCESS: 'audit.outcomeSuccess', FAILURE: 'audit.outcomeFailure',
  DENIED: 'audit.outcomeDenied', ALLOW: 'audit.outcomeAllow',
  DENY: 'audit.outcomeDeny',
};
const categoryLabel = (value: string): string =>
  CATEGORY_KEYS[value] ? tr(CATEGORY_KEYS[value]) : '—';
const outcomeLabel = (value: string): string =>
  OUTCOME_KEYS[value] ? tr(OUTCOME_KEYS[value]) : '—';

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
      const response = await fetchWithTimeout(`/api/audit?${query()}`, {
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
      const response = await fetchWithTimeout(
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
    <section data-region="audit.panel" className="audit-panel" aria-label={tr('common.audit')}>
      <div style={{
        display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap',
        marginBottom: 8,
      }}>
        <strong style={{
          display: 'inline-flex', alignItems: 'center', gap: 6,
          marginRight: 'auto',
        }}>
          <UnorderedListOutlined aria-hidden /> {tr('common.audit')}
        </strong>
        <IconBtn label={tr('audit.reloadAudit')} onClick={() => void load()}>
          <ReloadOutlined spin={loading} aria-hidden />
        </IconBtn>
        <Btn variant="secondary" size="sm" type="button"
          aria-label={tr('audit.exportAuditCSV')}
          onClick={() => void exportAs('csv')}>
          <DownloadOutlined aria-hidden /> CSV
        </Btn>
        <Btn variant="secondary" size="sm" type="button"
          aria-label={tr('audit.exportAuditJSON')}
          onClick={() => void exportAs('json')}>
          <DownloadOutlined aria-hidden /> JSON
        </Btn>
      </div>
      <div className="assignment-row" style={{ flexWrap: 'wrap', gap: 8, marginBottom: 8 }}>
        <Select<string>
          aria-label={tr('audit.auditCategory')}
          value={category}
          allowClear
          placeholder={tr('common.category')}
          onChange={setCategory}
          style={{ flex: '1 1 140px', minWidth: 140 }}
          options={CATEGORIES.map((c) => ({ value: c, label: categoryLabel(c) }))}
        />
        <Input aria-label={tr('audit.auditActor')} placeholder={tr('audit.actor')} value={actor}
          style={{ flex: '1 1 150px', minWidth: 150 }}
          onChange={(e) => setActor(e.target.value)}
          onPressEnter={() => void load()} />
        <Input aria-label={tr('audit.auditAction')} placeholder={tr('common.action')} value={action}
          style={{ flex: '1 1 150px', minWidth: 150 }}
          onChange={(e) => setAction(e.target.value)}
          onPressEnter={() => void load()} />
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
            <tr key={item.id}
              title={auditDetailText(item.detail) || undefined}>
              <td>{shortTime(item.createdAt)}</td>
              <td>{categoryLabel(item.category)}</td>
              <td>{auditActionLabel(item.action)}</td>
              <td>{actorLabel({
                actorId: item.actor, actorType: item.actorType,
              })}</td>
              <td>{resourceLabel({ resourceType: item.resourceType })}</td>
              <td>{outcomeLabel(item.outcome)}</td>
            </tr>
          ))}
          {items.length === 0 && !loading && (
            <tr><td colSpan={6}>
              <span className="muted">{tr('common.noData')}</span>
            </td></tr>
          )}
        </tbody>
      </table>
    </section>
  );
}
