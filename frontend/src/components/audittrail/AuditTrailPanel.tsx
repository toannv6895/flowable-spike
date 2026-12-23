import { formatDateTime, t as tr } from '../../i18n';
import { useCallback, useEffect, useState } from 'react';
import {
  BranchesOutlined, CheckSquareOutlined, CommentOutlined,
  FileOutlined, FlagOutlined, HistoryOutlined, RobotOutlined,
  TagOutlined, UserOutlined,
} from '@ant-design/icons';
import { Select, Tag } from 'antd';
import type { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { EditorLoading, InlineError, Pager, ScrollCue } from '../ui';
import { CanonicalIcon } from '../../icons';
import { auditTrailApi, isForbidden, type AuditTypeInfo } from './api';
import {
  auditFailed, auditIconKind, auditTarget, auditTypeLabel,
  payloadEntries,
  type AuditEntry, type AuditTarget,
} from './logic';
import { Btn } from '../../ui';
// Tab Audit trail (batch E): filter type/subType từ type-info, payload
// key:value gọn, creator System/user, Pager, click entry có đích local
// (task/document/conversation) thì điều hướng. 403 → báo parent ẩn tab.

const PAGE_SIZE = 20;

const ICONS = {
  task: <CheckSquareOutlined aria-hidden />,
  document: <FileOutlined aria-hidden />,
  comment: <CommentOutlined aria-hidden />,
  decision: <BranchesOutlined aria-hidden />,
  variable: <TagOutlined aria-hidden />,
  status: <FlagOutlined aria-hidden />,
  user: <UserOutlined aria-hidden />,
  system: <RobotOutlined aria-hidden />,
  other: <HistoryOutlined aria-hidden />,
};

export function AuditTrailPanel({ identity, scopeType, scopeId,
  onForbidden, onOpenTarget }: {
  identity: Identity;
  scopeType: 'cmmn' | 'bpmn';
  scopeId: string;
  onForbidden?: () => void;
  onOpenTarget?: (target: AuditTarget) => void;
}) {
  const [types, setTypes] = useState<AuditTypeInfo[]>([]);
  const [type, setType] = useState<string | undefined>();
  const [subType, setSubType] = useState<string | undefined>();
  const [items, setItems] = useState<AuditEntry[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    auditTrailApi.typeInfo(identity, scopeType, scopeId)
      .then((body) => { if (!cancelled) setTypes(body.types ?? []); })
      .catch((e) => { if (!cancelled && isForbidden(e)) onForbidden?.(); });
    return () => { cancelled = true; };
  }, [identity, scopeType, scopeId, onForbidden]);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const body = await auditTrailApi.trail(
        identity, scopeType, scopeId, page, PAGE_SIZE, type, subType);
      setItems(body.items ?? []);
      setTotal(body.total ?? 0);
      setError(null);
    } catch (e) {
      if (isForbidden(e)) { onForbidden?.(); return; }
      setError(describeError(e));
    } finally {
      setLoading(false);
    }
  }, [identity, scopeType, scopeId, page, type, subType, onForbidden]);

  useEffect(() => { void load(); }, [load]);

  const subTypes = types.find((t) => t.type === type)?.subTypes ?? [];
  const fmt = (v?: string | null) => {
    if (!v) return '—';
    const d = new Date(v);
    return Number.isNaN(d.getTime()) ? '—' : formatDateTime(d, {
      day: '2-digit', month: '2-digit', year: 'numeric',
      hour: '2-digit', minute: '2-digit',
    });
  };

  return (
    <div data-region="audit-trail.panel" className="audit-trail">
      <div className="audit-trail-filters">
        <Select allowClear size="small" value={type}
          placeholder={tr('auditTrail.allTypes')}
          aria-label={tr('work.auditType')} style={{ minWidth: 180 }}
          options={types.map((t) => ({
            value: t.type,
            label: `${auditTypeLabel(t.type)} (${t.count})`,
          }))}
          onChange={(value) => {
            setType(value); setSubType(undefined); setPage(0);
          }} />
        <Select allowClear size="small" value={subType} disabled={!type}
          placeholder={tr('auditTrail.allSubTypes')}
          aria-label={tr('auditTrail.allSubTypes')} style={{ minWidth: 160 }}
          options={subTypes.map((s) => ({
            value: s, label: auditTypeLabel(s),
          }))}
          onChange={(value) => { setSubType(value); setPage(0); }} />
        <span className="muted">{tr('common.total')}: {total}</span>
      </div>
      {error && (
        <InlineError error={error} onRetry={() => void load()}
          onDismiss={() => setError(null)} />
      )}
      {loading && items.length === 0 && <EditorLoading />}
      {!loading && !error && items.length === 0 && (
        <p className="muted">{tr('auditTrail.empty')}</p>
      )}
      <ScrollCue className="audit-trail-list" total={total}>
        <div>
          {items.map((entry) => {
            const target = auditTarget(entry);
            const payload = payloadEntries(entry.payload);
            const failed = auditFailed(entry);
            const creator = entry.creationType === 'system'
              ? tr('auditTrail.creatorSystem')
              : entry.creatorId ?? tr('auditTrail.creatorSystem');
            const body = (
              <>
                <span className="audit-trail-icon">
                  {ICONS[auditIconKind(entry)]}
                </span>
                <span className="audit-trail-main">
                  <strong title={failed ? undefined
                    : entry.content ?? undefined}>
                    {/* Thất bại: không hiện content lỗi thô, nhãn
                        sự kiện + chip Thất bại bên dưới. */}
                    {failed
                      ? auditTypeLabel(entry.subType ?? entry.type)
                      : entry.content
                        || auditTypeLabel(entry.subType ?? entry.type)}
                  </strong>
                  {failed && (
                    <Tag color="red">{tr('audit.outcomeFailure')}</Tag>
                  )}
                  <span className="muted">
                    {auditTypeLabel(entry.type)}
                    {' · '}{creator} · {fmt(entry.creationTime)}
                  </span>
                  {payload.length > 0 && (
                    <span className="audit-trail-payload">
                      {payload.map(([k, v]) => (
                        <span key={k} className="audit-kv" title={`${k}: ${v}`}>
                          <b>{k}</b> {v}
                        </span>
                      ))}
                    </span>
                  )}
                </span>
                {target && (
                  <span className="audit-trail-open">{tr('auditTrail.open')}{' '}
                    <CanonicalIcon action="chevronRight"
                      context="navigation" /></span>
                )}
              </>
            );
            return target && onOpenTarget ? (
              <Btn variant="ghost" key={entry.id} type="button"
                className="audit-trail-row clickable"
                onClick={() => onOpenTarget(target)}>
                {body}
              </Btn>
            ) : (
              <div key={entry.id} className="audit-trail-row">{body}</div>
            );
          })}
        </div>
      </ScrollCue>
      <Pager page={page} perPage={PAGE_SIZE} total={total}
        onPage={setPage} />
    </div>
  );
}
