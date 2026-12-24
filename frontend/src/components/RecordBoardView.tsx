import { formatDateTime, t as tr } from '../i18n';
import { useCallback, useEffect, useState } from 'react';
import { Empty, Spin } from 'antd';
import type { Identity } from '../api/types';
import {
  recordBuilderApi, type RecordTypeDefinition, type RecordView,
} from '../api/recordBuilder';
import {
  Locale, RecordBinding, resolveLabel,
} from '../formspike/schema';
import {
  adjacentMove, columnSum, groupByStatus, kanbanStatuses,
  mergeTimeline, recordTitle, transitionToStatus,
} from '../formspike/recordBoard';
import { CanonicalIcon } from '../icons';
import { IconBtn } from '../ui';

// Hai mặt bản ghi dùng chung (lát CRM D, generic theo vòng đời):
// kanban cột giai đoạn — kéo-thả hoặc nút ‹ ›, chuyển cột chạy
// đúng transition đã khai trong định nghĩa loại bản ghi (guard/
// phân quyền phía server quyết, lỗi hiện toast trung tính rồi nạp
// lại); timeline hợp nhất nhiều loại bản ghi quanh bản ghi neo.
// Token --ds-* + IconBtn/CanonicalIcon sẵn có, ít text, không UUID.

const UUID_LIKE = /^[0-9a-f]{8}-[0-9a-f-]{27,}$/i;

function Loading() {
  return (
    <div style={{ display: 'flex', justifyContent: 'center', padding: 24 }}>
      <Spin />
    </div>
  );
}

function NeutralEmpty({ text }: { text: string }) {
  return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={text} />;
}

function fieldText(value: unknown, locale: Locale): string {
  if (value == null || value === '') return '';
  if (typeof value === 'number'
    || (typeof value === 'string' && /^-?\d+(\.\d+)?$/.test(value)
      && value.length > 4)) {
    const numeric = Number(value);
    if (Number.isFinite(numeric)) {
      return numeric.toLocaleString(locale === 'vi' ? 'vi-VN' : 'en-US');
    }
  }
  const text = String(value);
  if (UUID_LIKE.test(text)) return '';
  const date = /^(\d{4})-(\d{2})-(\d{2})/.exec(text);
  return date ? `${date[3]}/${date[2]}/${date[1]}` : text;
}

/** Ngày timeline thống nhất dd/MM/yyyy dù nguồn là date hay datetime. */
function timelineDate(at: string): string {
  const match = /^(\d{4})-(\d{2})-(\d{2})/.exec(at);
  return match ? `${match[3]}/${match[2]}/${match[1]}`
    : formatDateTime(at);
}

function statusLabel(
  binding: RecordBinding, status: string, locale: Locale,
): string {
  return resolveLabel(binding.statusLabels?.[status], locale) || status;
}

export function RecordKanbanView({ identity, binding, locale,
  reloadKey, disabled, onOpenRecord, onMoved }: {
  identity: Identity;
  binding: RecordBinding;
  locale: Locale;
  reloadKey?: number;
  disabled?: boolean;
  onOpenRecord?: (typeKey: string, recordId: string) => void;
  onMoved?: () => void;
}) {
  const typeKey = binding.typeKey ?? '';
  const [definition, setDefinition] = useState<RecordTypeDefinition | null>(
    null);
  const [records, setRecords] = useState<RecordView[] | null>(null);
  const [failed, setFailed] = useState(false);
  const [dragId, setDragId] = useState<string | null>(null);
  const [overStatus, setOverStatus] = useState<string | null>(null);
  const [movingId, setMovingId] = useState<string | null>(null);
  const [moveFailed, setMoveFailed] = useState(false);

  const load = useCallback(async () => {
    const [def, page] = await Promise.all([
      recordBuilderApi.getType(identity, typeKey),
      recordBuilderApi.queryRecords(identity, typeKey, { limit: 200 }),
    ]);
    setDefinition(def);
    setRecords(page.items);
  }, [identity, typeKey]);

  useEffect(() => {
    let cancelled = false;
    setRecords(null);
    setFailed(false);
    load().catch(() => { if (!cancelled) setFailed(true); });
    return () => { cancelled = true; };
  }, [load, reloadKey]);

  if (failed) return <NeutralEmpty text={tr('formBuilder.recordLoadFailed')} />;
  if (!definition || records === null) return <Loading />;

  const transitions = definition.transitions ?? [];
  const statuses = kanbanStatuses(
    binding, definition.initialStatus, transitions, records);
  const groups = groupByStatus(statuses, records);
  const fieldLabels = Object.fromEntries(definition.fields.map((field) => [
    field.name,
    field.labels?.[locale] ?? field.labels?.vi ?? field.name,
  ]));
  const dragRecord = records.find((record) => record.id === dragId);

  const move = async (record: RecordView, toStatus: string) => {
    const transition = transitionToStatus(
      transitions, record.status, toStatus);
    if (!transition || movingId) return;
    setMovingId(record.id);
    setMoveFailed(false);
    try {
      await recordBuilderApi.transitionRecord(
        identity, typeKey, record.id, transition.name, record.rowVersion);
      await load();
      onMoved?.();
    } catch {
      setMoveFailed(true);
      await load().catch(() => { /* giữ board cũ, banner đã báo */ });
    } finally {
      setMovingId(null);
      setDragId(null);
      setOverStatus(null);
    }
  };

  return (
    <div>
      {moveFailed && (
        <p role="alert" style={{
          margin: '0 0 8px', color: 'var(--ds-danger)',
          fontSize: 'var(--ds-font-sm)',
        }}>
          {tr('formBuilder.recordKanbanMoveFailed')}
        </p>
      )}
      <div style={{
        display: 'flex', gap: 12, overflowX: 'auto',
        alignItems: 'flex-start', paddingBottom: 8,
      }}>
        {statuses.map((status) => {
          const column = groups.get(status) ?? [];
          const sum = columnSum(column, binding.sumField);
          const droppable = Boolean(dragRecord && transitionToStatus(
            transitions, dragRecord.status, status));
          const highlighted = overStatus === status && droppable;
          return (
            <section key={status}
              aria-label={statusLabel(binding, status, locale)}
              onDragOver={(event) => {
                if (droppable) {
                  event.preventDefault();
                  setOverStatus(status);
                }
              }}
              onDragLeave={() => setOverStatus((current) =>
                (current === status ? null : current))}
              onDrop={(event) => {
                event.preventDefault();
                if (dragRecord && droppable) void move(dragRecord, status);
              }}
              style={{
                flex: '1 1 180px', minWidth: 180,
                background: highlighted
                  ? 'var(--ds-primary-tint)' : 'var(--ds-surface-2)',
                border: `1px solid ${highlighted
                  ? 'var(--ds-primary)' : 'var(--ds-border-subtle)'}`,
                borderRadius: 'var(--ds-radius-lg)', padding: 8,
              }}>
              <header style={{ padding: '2px 4px 8px' }}>
                <div style={{
                  display: 'flex', alignItems: 'baseline', gap: 6,
                }}>
                <strong style={{ fontSize: 'var(--ds-font)' }}>
                  {statusLabel(binding, status, locale)}
                </strong>
                <span style={{
                  color: 'var(--ds-text-muted)',
                  fontSize: 'var(--ds-font-sm)',
                }}>
                  {column.length}
                </span>
                </div>
                {sum !== undefined && (
                  <div style={{
                    color: 'var(--ds-text-muted)',
                    fontSize: 'var(--ds-font-sm)', marginTop: 1,
                  }}>
                    {sum.toLocaleString(
                      locale === 'vi' ? 'vi-VN' : 'en-US')}
                  </div>
                )}
              </header>
              <div style={{ display: 'grid', gap: 8 }}>
                {column.map((record) => {
                  const prev = adjacentMove(
                    statuses, transitions, record, -1);
                  const next = adjacentMove(
                    statuses, transitions, record, 1);
                  const cardLines = (binding.cardFields ?? [])
                    .slice(0, 3)
                    .map((field) => ({
                      field,
                      text: fieldText(record.data[field], locale),
                    }))
                    .filter((line) => line.text);
                  return (
                    <article key={record.id}
                      draggable={!disabled && movingId !== record.id}
                      onDragStart={() => setDragId(record.id)}
                      onDragEnd={() => {
                        setDragId(null);
                        setOverStatus(null);
                      }}
                      style={{
                        background: 'var(--ds-surface)',
                        border: '1px solid var(--ds-border-subtle)',
                        borderRadius: 'var(--ds-radius)',
                        padding: '8px 10px',
                        opacity: movingId === record.id ? 0.55 : 1,
                        cursor: 'grab',
                      }}>
                      <button type="button"
                        onClick={() => onOpenRecord?.(typeKey, record.id)}
                        style={{
                          all: 'unset', cursor: 'pointer', display: 'block',
                          width: '100%', fontWeight: 600,
                          fontSize: 'var(--ds-font)', lineHeight: 1.35,
                          color: 'var(--ds-text)',
                          overflowWrap: 'anywhere',
                        }}>
                        {recordTitle(record, binding.titleField)}
                      </button>
                      {cardLines.map((line) => (
                        <p key={line.field} style={{
                          margin: '3px 0 0',
                          color: 'var(--ds-text-muted)',
                          fontSize: 'var(--ds-font-sm)',
                          overflowWrap: 'anywhere',
                        }}>
                          {fieldLabels[line.field]
                            ? `${fieldLabels[line.field]}: ` : ''}
                          {line.text}
                        </p>
                      ))}
                      <div style={{
                        display: 'flex', justifyContent: 'flex-end',
                        gap: 2, marginTop: 4,
                      }}>
                        <IconBtn size="sm"
                          label={tr('formBuilder.recordKanbanMovePrev')}
                          dataIcon="chevronLeft"
                          icon={<CanonicalIcon action="chevronLeft" />}
                          disabled={disabled || !prev
                            || movingId === record.id}
                          onClick={() => {
                            if (prev) void move(record, prev.status);
                          }} />
                        <IconBtn size="sm"
                          label={tr('formBuilder.recordKanbanMoveNext')}
                          dataIcon="chevronRight"
                          icon={<CanonicalIcon action="chevronRight" />}
                          disabled={disabled || !next
                            || movingId === record.id}
                          onClick={() => {
                            if (next) void move(record, next.status);
                          }} />
                      </div>
                    </article>
                  );
                })}
                {column.length === 0 && (
                  <p style={{
                    margin: 0, padding: '10px 4px', textAlign: 'center',
                    color: 'var(--ds-text-muted)',
                    fontSize: 'var(--ds-font-sm)',
                  }}>
                    —
                  </p>
                )}
              </div>
            </section>
          );
        })}
      </div>
    </div>
  );
}

export function RecordTimelineView({ identity, binding, recordId, locale,
  reloadKey, onOpenRecord }: {
  identity: Identity;
  binding: RecordBinding;
  recordId: string;
  locale: Locale;
  reloadKey?: number;
  onOpenRecord?: (typeKey: string, recordId: string) => void;
}) {
  const [items, setItems] = useState<
    ReturnType<typeof mergeTimeline> | null>(null);
  const [sourceLabels, setSourceLabels] = useState<Record<string, string>>(
    {});
  const [failed, setFailed] = useState(false);
  const sources = (binding.sources ?? []).filter((source) =>
    source.typeKey?.trim() && source.referenceField?.trim());
  const sourcesKey = JSON.stringify(sources);

  useEffect(() => {
    let cancelled = false;
    setItems(null);
    setFailed(false);
    const parsed = JSON.parse(sourcesKey) as typeof sources;
    Promise.all(parsed.map(async (source) => {
      const [page, definition] = await Promise.all([
        recordBuilderApi.queryRecords(identity, source.typeKey, {
          filter: {
            field: source.referenceField, op: 'eq', value: recordId,
          },
          limit: 100,
        }),
        recordBuilderApi.getType(identity, source.typeKey)
          .catch(() => null),
      ]);
      return { source, records: page.items, definition };
    })).then((batches) => {
      if (cancelled) return;
      setSourceLabels(Object.fromEntries(batches.map((batch) => [
        batch.source.typeKey,
        resolveLabel(batch.source.label, locale)
          || batch.definition?.labels?.[locale]
          || batch.definition?.labels?.vi
          || batch.source.typeKey,
      ])));
      setItems(mergeTimeline(batches, binding.limit ?? 50));
    }).catch(() => { if (!cancelled) setFailed(true); });
    return () => { cancelled = true; };
    // sourcesKey là dạng chuỗi ổn định của sources.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity, recordId, locale, reloadKey, sourcesKey]);

  if (failed) return <NeutralEmpty text={tr('formBuilder.recordLoadFailed')} />;
  if (items === null) return <Loading />;
  if (items.length === 0) {
    return <NeutralEmpty text={tr('formBuilder.recordTimelineEmpty')} />;
  }
  return (
    <ol style={{ listStyle: 'none', margin: 0, padding: 0 }}>
      {items.map(({ source, record, at }, index) => (
        <li key={`${source.typeKey}-${record.id}`} style={{
          position: 'relative', paddingLeft: 22,
          paddingBottom: index === items.length - 1 ? 0 : 14,
        }}>
          {index < items.length - 1 && (
            <span aria-hidden style={{
              position: 'absolute', left: 5, top: 14, bottom: 0,
              width: 1, background: 'var(--ds-border-subtle)',
            }} />
          )}
          <span aria-hidden style={{
            position: 'absolute', left: 0, top: 4, width: 11, height: 11,
            borderRadius: '50%', background: 'var(--ds-surface)',
            border: '2px solid var(--ds-primary)',
          }} />
          <div style={{
            display: 'flex', alignItems: 'baseline', gap: 8,
            flexWrap: 'wrap',
          }}>
            <span style={{
              background: 'var(--ds-primary-tint)',
              color: 'var(--ds-primary)',
              borderRadius: 'var(--ds-radius-pill, 999px)',
              padding: '1px 8px', fontSize: 'var(--ds-font-xs)',
              fontWeight: 600, whiteSpace: 'nowrap',
            }}>
              {sourceLabels[source.typeKey] ?? source.typeKey}
            </span>
            <button type="button"
              onClick={() => onOpenRecord?.(source.typeKey, record.id)}
              style={{
                all: 'unset', cursor: 'pointer', fontWeight: 600,
                fontSize: 'var(--ds-font)', color: 'var(--ds-text)',
                overflowWrap: 'anywhere',
              }}>
              {recordTitle(record, source.titleField)}
            </button>
            <span style={{
              color: 'var(--ds-text-muted)',
              fontSize: 'var(--ds-font-sm)',
            }}>
              {statusLabel(binding, record.status, locale)}
            </span>
            <span style={{
              marginLeft: 'auto', color: 'var(--ds-text-muted)',
              fontSize: 'var(--ds-font-sm)', whiteSpace: 'nowrap',
            }}>
              {timelineDate(at)}
            </span>
          </div>
        </li>
      ))}
    </ol>
  );
}
