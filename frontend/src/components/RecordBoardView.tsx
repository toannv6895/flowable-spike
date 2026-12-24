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
import { IconBtn, TextField } from '../ui';
import {
  filterCards, swimlaneGroups, wipBlocksMove, wipState,
} from '../formspike/kanbanCalendar';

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
  reloadKey, disabled, onOpenRecord, onMoved,
  wipLimits, swimlaneField, allowMove = true, searchable = false }: {
  identity: Identity;
  binding: RecordBinding;
  locale: Locale;
  reloadKey?: number;
  disabled?: boolean;
  onOpenRecord?: (typeKey: string, recordId: string) => void;
  onMoved?: () => void;
  /** Giới hạn thẻ mỗi cột (element kanban); cột đủ giới hạn
   *  không nhận thêm thẻ, hiện n/giới hạn trên đầu cột. */
  wipLimits?: Record<string, number>;
  /** Nhóm hàng theo giá trị trường; thả thẻ sang hàng khác ghi
   *  lại trường đó qua API bản ghi trước khi chuyển trạng thái. */
  swimlaneField?: string;
  allowMove?: boolean;
  searchable?: boolean;
}) {
  const typeKey = binding.typeKey ?? '';
  const [definition, setDefinition] = useState<RecordTypeDefinition | null>(
    null);
  const [records, setRecords] = useState<RecordView[] | null>(null);
  const [failed, setFailed] = useState(false);
  const [dragId, setDragId] = useState<string | null>(null);
  const [overKey, setOverKey] = useState<string | null>(null);
  const [movingId, setMovingId] = useState<string | null>(null);
  const [moveFailed, setMoveFailed] = useState(false);
  const [wipBlocked, setWipBlocked] = useState(false);
  const [keyword, setKeyword] = useState('');
  const [announce, setAnnounce] = useState('');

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
  const visible = filterCards(records, keyword, binding);
  const lanes = swimlaneGroups(visible, swimlaneField);
  const fieldLabels = Object.fromEntries(definition.fields.map((field) => [
    field.name,
    field.labels?.[locale] ?? field.labels?.vi ?? field.name,
  ]));
  const dragRecord = records.find((record) => record.id === dragId);
  const canMove = allowMove && !disabled;

  const move = async (record: RecordView, toStatus: string,
    laneKey?: string) => {
    if (!canMove || movingId) return;
    const laneChanged = Boolean(swimlaneField) && laneKey !== undefined
      && String(record.data[swimlaneField!] ?? '') !== laneKey;
    const transition = transitionToStatus(
      transitions, record.status, toStatus);
    if (!transition && !laneChanged) return;
    if (transition && wipBlocksMove(
      { wipLimits }, record.status, toStatus,
      (groups.get(toStatus) ?? []).length)) {
      setWipBlocked(true);
      setAnnounce(tr('formBuilder.kanbanWipFull'));
      return;
    }
    setMovingId(record.id);
    setMoveFailed(false);
    setWipBlocked(false);
    try {
      let rowVersion = record.rowVersion;
      if (laneChanged) {
        const updated = await recordBuilderApi.updateRecord(
          identity, typeKey, record.id, {
            rowVersion,
            data: {
              ...record.data,
              [swimlaneField!]: laneKey === '' ? null : laneKey,
            },
          });
        rowVersion = updated.rowVersion;
      }
      if (transition) {
        await recordBuilderApi.transitionRecord(
          identity, typeKey, record.id, transition.name, rowVersion);
      }
      await load();
      setAnnounce(tr('formBuilder.kanbanMoved'));
      onMoved?.();
    } catch {
      setMoveFailed(true);
      await load().catch(() => { /* giữ board cũ, banner đã báo */ });
    } finally {
      setMovingId(null);
      setDragId(null);
      setOverKey(null);
    }
  };

  const renderColumn = (status: string, laneKey: string,
    laneRecords: RecordView[]) => {
    const column = laneRecords.filter(
      (record) => record.status === status);
    const total = (groups.get(status) ?? []).length;
    const wip = wipState(total, wipLimits?.[status]);
    const sum = columnSum(column, binding.sumField);
    const dropKey = `${laneKey}\u0000${status}`;
    const laneChanged = Boolean(dragRecord && swimlaneField)
      && String(dragRecord!.data[swimlaneField!] ?? '') !== laneKey;
    const droppable = Boolean(canMove && dragRecord
      && (transitionToStatus(transitions, dragRecord.status, status)
        || laneChanged)
      && !wipBlocksMove({ wipLimits }, dragRecord.status, status, total));
    const highlighted = overKey === dropKey && droppable;
    return (
      <section key={dropKey}
        aria-label={statusLabel(binding, status, locale)}
        data-kanban-column={status}
        onDragOver={(event) => {
          if (droppable) {
            event.preventDefault();
            setOverKey(dropKey);
          }
        }}
        onDragLeave={() => setOverKey((current) =>
          (current === dropKey ? null : current))}
        onDrop={(event) => {
          event.preventDefault();
          if (dragRecord && droppable) {
            void move(dragRecord, status, laneKey);
          } else if (dragRecord && wip.full
            && dragRecord.status !== status) {
            setWipBlocked(true);
            setAnnounce(tr('formBuilder.kanbanWipFull'));
          }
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
              color: wip.over ? 'var(--ds-danger)'
                : 'var(--ds-text-muted)',
              fontSize: 'var(--ds-font-sm)',
              fontWeight: wip.full ? 700 : undefined,
            }}>
              {wip.limit !== undefined
                ? `${column.length} · ${total}/${wip.limit}`
                : column.length}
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
            const title = recordTitle(record, binding.titleField);
            return (
              <article key={record.id}
                data-kanban-card={record.id}
                tabIndex={canMove ? 0 : undefined}
                aria-label={`${title} — ${
                  statusLabel(binding, record.status, locale)}`}
                draggable={canMove && movingId !== record.id}
                onDragStart={() => setDragId(record.id)}
                onDragEnd={() => {
                  setDragId(null);
                  setOverKey(null);
                }}
                onKeyDown={(event) => {
                  if (!event.altKey || !canMove) return;
                  if (event.key === 'ArrowLeft' && prev) {
                    event.preventDefault();
                    void move(record, prev.status, laneKey);
                  } else if (event.key === 'ArrowRight' && next) {
                    event.preventDefault();
                    void move(record, next.status, laneKey);
                  }
                }}
                style={{
                  background: 'var(--ds-surface)',
                  border: '1px solid var(--ds-border-subtle)',
                  borderRadius: 'var(--ds-radius)',
                  padding: '8px 10px',
                  opacity: movingId === record.id ? 0.55 : 1,
                  cursor: canMove ? 'grab' : 'default',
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
                  {title}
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
                {canMove && (
                  <div style={{
                    display: 'flex', justifyContent: 'flex-end',
                    gap: 2, marginTop: 4,
                  }}>
                    <IconBtn size="sm"
                      label={tr('formBuilder.recordKanbanMovePrev')}
                      dataIcon="chevronLeft"
                      icon={<CanonicalIcon action="chevronLeft" />}
                      disabled={!prev || movingId === record.id}
                      onClick={() => {
                        if (prev) void move(record, prev.status, laneKey);
                      }} />
                    <IconBtn size="sm"
                      label={tr('formBuilder.recordKanbanMoveNext')}
                      dataIcon="chevronRight"
                      icon={<CanonicalIcon action="chevronRight" />}
                      disabled={!next || movingId === record.id}
                      onClick={() => {
                        if (next) void move(record, next.status, laneKey);
                      }} />
                  </div>
                )}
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
  };

  return (
    <div data-testid="kanban-board">
      <span aria-live="polite" style={{
        position: 'absolute', width: 1, height: 1,
        overflow: 'hidden', clip: 'rect(0 0 0 0)',
      }}>
        {announce}
      </span>
      {(moveFailed || wipBlocked) && (
        <p role="alert" style={{
          margin: '0 0 8px', color: 'var(--ds-danger)',
          fontSize: 'var(--ds-font-sm)',
        }}>
          {wipBlocked
            ? tr('formBuilder.kanbanWipFull')
            : tr('formBuilder.recordKanbanMoveFailed')}
        </p>
      )}
      {searchable && (
        <div style={{ maxWidth: 280, marginBottom: 10 }}>
          <TextField type="search"
            aria-label={tr('formBuilder.kanbanSearchPlaceholder')}
            placeholder={tr('formBuilder.kanbanSearchPlaceholder')}
            value={keyword}
            onChange={(event) => setKeyword(event.target.value)} />
        </div>
      )}
      {lanes.map((lane) => (
        <div key={lane.key || '__unassigned'}
          style={{ marginBottom: swimlaneField ? 14 : 0 }}>
          {swimlaneField && (
            <h4 style={{
              margin: '0 0 6px', fontSize: 'var(--ds-font)',
              color: 'var(--ds-text)',
            }}>
              {fieldLabels[swimlaneField]
                ? `${fieldLabels[swimlaneField]}: ` : ''}
              {lane.key || tr('formBuilder.kanbanUnassigned')}
            </h4>
          )}
          <div style={{
            display: 'flex', gap: 12, overflowX: 'auto',
            alignItems: 'flex-start', paddingBottom: 8,
          }}>
            {statuses.map((status) =>
              renderColumn(status, lane.key, lane.records))}
          </div>
        </div>
      ))}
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
