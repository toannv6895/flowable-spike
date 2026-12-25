import { useEffect, useMemo, useState } from 'react';
import {
  Avatar, Badge, Breadcrumb, Button, Descriptions, Dropdown, Empty,
  Input, Progress, Rate, Space, Table, Tag, Timeline, Tooltip,
} from 'antd';
import {
  CheckOutlined, EllipsisOutlined, PlusOutlined,
} from '@ant-design/icons';
import {
  FormComponent, Locale, resolveLabel,
} from '../../formspike/schema';
import {
  duplicateGroups, initialsOf, MediaAnnotation, splitOverflow,
  versionDiff,
} from '../../formspike/p1Supplement';
import { requestJson } from '../../formspike/api';
import type { Identity } from '../../api/types';
import { t as tr } from '../../i18n';

// Adapter antd P1 bổ sung — lazy-load. Adopt Ant Design MIT sẵn có
// (Breadcrumb/Dropdown/Avatar/Rate/Timeline/Table), schema riêng là
// nguồn sự thật; không thêm dependency nặng (spreadsheet chỉ xem
// bảng, video native, annotation toạ độ % tự sở hữu).

export interface P1SupplementFieldProps {
  component: FormComponent;
  locale: Locale;
  disabled?: boolean;
  value?: unknown;
  values?: Record<string, unknown>;
  identity?: Identity;
  onChange?: (value: unknown) => void;
}

const FRAME: React.CSSProperties = {
  border: '1px solid var(--ds-border-subtle)',
  borderRadius: 8,
  background: 'var(--ds-surface)',
  padding: 12,
  minHeight: 96,
  height: '100%',
  boxSizing: 'border-box',
};
const MUTED: React.CSSProperties = {
  color: 'var(--ds-text-muted)', fontSize: 12,
};

function EmptyBox({ testId }: { testId: string }) {
  return (
    <div style={{ ...FRAME, display: 'flex', alignItems: 'center',
      justifyContent: 'center' }} data-testid={testId}>
      <Empty image={Empty.PRESENTED_IMAGE_SIMPLE}
        description={tr('form.p1sEmpty')} />
    </div>
  );
}

function NavigationBarField(props: P1SupplementFieldProps) {
  const { component: c, locale } = props;
  const config = c.navigationBar;
  const mode = config?.mode ?? 'breadcrumb';
  const items = config?.items ?? [];
  const selected = Array.isArray(props.value)
    ? props.value.filter((v): v is string => typeof v === 'string') : [];
  if (!items.length) return <EmptyBox testId="p1s-navigation" />;
  const toggle = (id: string) => {
    if (props.disabled) return;
    if (config?.multiSelect) {
      props.onChange?.(selected.includes(id)
        ? selected.filter((v) => v !== id) : [...selected, id]);
    } else {
      props.onChange?.(selected.includes(id) && config?.clearable
        ? [] : [id]);
    }
  };
  if (mode === 'filters') {
    return (
      <div data-testid="p1s-navigation" role="group"
        aria-label={resolveLabel(c.label, locale)}
        style={{ display: 'flex', gap: 8, flexWrap: 'wrap',
          alignItems: 'center' }}>
        {items.slice(0, config?.maxVisible ?? items.length)
          .map((item) => {
          const active = selected.includes(item.id);
          return (
            <Button key={item.id} size="small" shape="round"
              type={active ? 'primary' : 'default'}
              aria-pressed={active}
              disabled={item.disabled || props.disabled}
              onClick={() => toggle(item.id)}>
              {resolveLabel(item.label, locale)}
              {item.badge ? ` · ${item.badge}` : ''}
            </Button>
          );
        })}
        {items.length > (config?.maxVisible ?? items.length) ? (
          <span style={MUTED}>+{items.length
            - (config?.maxVisible ?? items.length)}</span>
        ) : null}
        {config?.clearable && selected.length ? (
          <Button type="link" size="small" disabled={props.disabled}
            onClick={() => props.onChange?.([])}>
            {tr('form.p1sClear')}
          </Button>
        ) : null}
      </div>
    );
  }
  const { visible, overflow } = splitOverflow(
    items, config?.maxVisible ?? 5, mode === 'breadcrumb');
  const menuItems = overflow.map((item) => ({
    key: item.id,
    label: resolveLabel(item.label, locale),
    disabled: item.disabled,
    danger: item.danger,
  }));
  const overflowMenu = overflow.length ? (
    <Dropdown trigger={['click']} menu={{
      items: menuItems,
      onClick: ({ key }) => toggle(key),
    }}>
      <Button type="text" size="small" aria-label={tr('form.p1sMore')}
        icon={<EllipsisOutlined />} disabled={props.disabled} />
    </Dropdown>
  ) : null;
  if (mode === 'menu') {
    return (
      <div data-testid="p1s-navigation" role="toolbar"
        aria-label={resolveLabel(c.label, locale)}
        style={{ display: 'flex', gap: 4, flexWrap: 'wrap',
          alignItems: 'center' }}>
        {visible.map((item) => (
          <Button key={item.id} size="small"
            type={selected.includes(item.id) ? 'primary' : 'default'}
            danger={item.danger} disabled={item.disabled || props.disabled}
            aria-pressed={selected.includes(item.id)}
            onClick={() => toggle(item.id)}>
            {resolveLabel(item.label, locale)}
            {item.badge ? <Badge count={item.badge} size="small"
              style={{ marginLeft: 6 }} /> : null}
          </Button>
        ))}
        {overflowMenu}
      </div>
    );
  }
  return (
    <div data-testid="p1s-navigation"
      style={{ display: 'flex', alignItems: 'center', gap: 4 }}>
      <Breadcrumb aria-label={resolveLabel(c.label, locale)}
        items={visible.map((item, index) => ({
          key: item.id,
          title: item.href && !item.disabled ? (
            <a href={item.href} aria-current={
              index === visible.length - 1 ? 'page' : undefined}>
              {resolveLabel(item.label, locale)}
            </a>
          ) : (
            <span aria-current={
              index === visible.length - 1 ? 'page' : undefined}>
              {resolveLabel(item.label, locale)}
            </span>
          ),
        }))} />
      {overflowMenu}
    </div>
  );
}

interface LiveRecord {
  title?: string;
  status?: string;
  fields: { key: string; value: string }[];
}

function RecordSummaryField(props: P1SupplementFieldProps) {
  const { component: c, locale } = props;
  const config = c.recordSummary;
  const [live, setLive] = useState<LiveRecord | null>(null);
  const [liveError, setLiveError] = useState(false);
  const sourceId = config?.sourceIdVariable
    ? props.values?.[config.sourceIdVariable] : undefined;
  useEffect(() => {
    let cancelled = false;
    setLive(null); setLiveError(false);
    if (!config?.sourceTypeKey || !props.identity
      || typeof sourceId !== 'string' || !sourceId) return undefined;
    // Nguồn thật: API bản ghi ép tenant/RBAC/ABAC/field-masking.
    requestJson<Record<string, unknown>>(props.identity,
      `/api/records/${encodeURIComponent(config.sourceTypeKey)}`
      + `/instances/${encodeURIComponent(sourceId)}`)
      .then((body) => {
        if (cancelled) return;
        const data = (body.data && typeof body.data === 'object'
          ? body.data : body) as Record<string, unknown>;
        const pick = (key?: string) => key && data[key] != null
          ? String(data[key]) : undefined;
        setLive({
          title: pick(config.titleField),
          status: pick(config.statusField),
          fields: (config.fields ?? []).map((f) => ({
            key: f.key, value: pick(f.key) ?? '—',
          })),
        });
      })
      .catch(() => { if (!cancelled) setLiveError(true); });
    return () => { cancelled = true; };
  }, [config, props.identity, sourceId]);

  const people = config?.people ?? [];
  const maxPeople = Math.max(1, config?.maxPeople ?? 5);
  const fields = live?.fields ?? (config?.fields ?? []).map((f) => ({
    key: f.key, value: f.value ?? '—',
  }));
  const hasContent = live || fields.length || people.length
    || config?.related?.length || config?.activity?.length;
  if (!hasContent && !liveError) {
    return <EmptyBox testId="p1s-record-summary" />;
  }
  if (liveError) {
    return (
      <section data-testid="p1s-record-summary" style={FRAME}
        aria-label={resolveLabel(c.label, locale)}>
        <div style={MUTED} role="status">{tr('form.p1sNoAccess')}</div>
      </section>
    );
  }
  return (
    <section data-testid="p1s-record-summary" style={FRAME}
      aria-label={resolveLabel(c.label, locale)}>
      <div style={{ display: 'flex', gap: 12, alignItems: 'flex-start',
        flexWrap: 'wrap' }}>
        <div style={{ flex: 1, minWidth: 220 }}>
          <div style={{ fontWeight: 600, fontSize: 15 }}>
            {live?.title ?? resolveLabel(c.label, locale)}
          </div>
          {liveError ? (
            <div style={MUTED} role="status">{tr('form.p1sNoAccess')}</div>
          ) : null}
          {fields.length ? (
            <Descriptions size="small" column={2}
              style={{ marginTop: 8 }}
              items={fields.map((f) => ({
                key: f.key,
                label: resolveLabel(
                  config?.fields?.find((x) => x.key === f.key)?.label,
                  locale) || f.key,
                children: f.value,
              }))} />
          ) : null}
        </div>
        <Space orientation="vertical" size={6} align="end">
          {(live?.status ?? config?.fields?.find(
            (f) => f.key === config?.statusField)?.value) ? (
            <Tag color="blue">{live?.status ?? config?.fields?.find(
              (f) => f.key === config?.statusField)?.value}</Tag>
          ) : null}
          {config?.rating !== undefined ? (
            <Rate disabled allowHalf value={config.rating}
              aria-label={tr('form.p1sRating')} />
          ) : null}
          {config?.progress !== undefined ? (
            <Progress percent={config.progress} size="small"
              style={{ width: 140 }} />
          ) : null}
        </Space>
      </div>
      {people.length ? (
        <div style={{ marginTop: 12, display: 'flex', gap: 10,
          alignItems: 'center', flexWrap: 'wrap' }}>
          <Avatar.Group max={{ count: maxPeople }}>
            {people.map((person) => (
              <Tooltip key={person.id} title={
                `${resolveLabel(person.name, locale)}`
                + (person.role
                  ? ` · ${resolveLabel(person.role, locale)}` : '')}>
                <Badge dot status={person.presence === 'online'
                  ? 'success' : person.presence === 'away'
                    ? 'warning' : 'default'}>
                  <Avatar style={{ background: 'var(--ds-primary)' }}>
                    {initialsOf(resolveLabel(person.name, locale))}
                  </Avatar>
                </Badge>
              </Tooltip>
            ))}
          </Avatar.Group>
          <span style={MUTED}>
            {people.slice(0, 3).map((p) => resolveLabel(p.name, locale))
              .join(', ')}
            {people.length > 3 ? ` +${people.length - 3}` : ''}
          </span>
        </div>
      ) : null}
      {config?.related?.length ? (
        <div style={{ marginTop: 12 }}>
          <div style={{ fontWeight: 600, marginBottom: 6 }}>
            {tr('form.p1sRelated')}
          </div>
          <Space wrap>
            {config.related.map((item) => (
              <Tag key={item.id}>
                {resolveLabel(item.label, locale)}
                {item.status ? ` · ${item.status}` : ''}
              </Tag>
            ))}
          </Space>
        </div>
      ) : null}
      {config?.activity?.length ? (
        <Timeline style={{ marginTop: 14 }}
          items={config.activity.slice(0, 8).map((item) => ({
            key: item.id,
            content: (
              <span>{resolveLabel(item.label, locale)}
                {item.at ? <span style={MUTED}> · {item.at}</span> : null}
              </span>
            ),
          }))} />
      ) : null}
    </section>
  );
}

function MediaViewerField(props: P1SupplementFieldProps) {
  const { component: c, locale } = props;
  const config = c.mediaViewer;
  const items = config?.items ?? [];
  const [activeId, setActiveId] = useState(items[0]?.id ?? '');
  const [draft, setDraft] = useState('');
  const annotations = (Array.isArray(props.value)
    ? props.value : []) as MediaAnnotation[];
  const active = items.find((i) => i.id === activeId) ?? items[0];
  if (!items.length || !active) {
    return <EmptyBox testId="p1s-media-viewer" />;
  }
  const activeNotes = annotations.filter((a) => a.mediaId === active.id);
  const addNote = (x: number, y: number) => {
    if (!draft.trim() || props.disabled) return;
    if (annotations.length
      >= Math.min(200, config?.maxAnnotations ?? 50)) return;
    const next: MediaAnnotation = {
      id: `note-${Date.now().toString(36)}-${Math.round(x)}-${Math.round(y)}`,
      mediaId: active.id, x, y, text: draft.trim().slice(0, 500),
    };
    props.onChange?.([...annotations, next]);
    setDraft('');
  };
  return (
    <section data-testid="p1s-media-viewer" style={FRAME}
      aria-label={resolveLabel(c.label, locale)}>
      <Space wrap style={{ marginBottom: 10 }}>
        {items.map((item) => (
          <Button key={item.id} size="small"
            type={item.id === active.id ? 'primary' : 'default'}
            aria-pressed={item.id === active.id}
            onClick={() => setActiveId(item.id)}>
            {resolveLabel(item.title, locale)}
          </Button>
        ))}
      </Space>
      {active.kind === 'spreadsheet' ? (
        <Table size="small" pagination={false} scroll={{ x: true }}
          rowKey="key"
          dataSource={(active.rows ?? []).slice(1).map((row, index) => ({
            key: index, cells: row,
          }))}
          columns={(active.rows?.[0] ?? []).map((head, index) => ({
            title: head, key: index,
            render: (_: unknown, row: { cells: string[] }) =>
              row.cells[index] ?? '',
          }))} />
      ) : active.kind === 'video' && active.src ? (
        <video controls style={{ width: '100%', maxHeight: 360,
          borderRadius: 6, background: '#000' }} src={active.src}
          aria-label={resolveLabel(active.title, locale)} />
      ) : active.kind === 'document' && active.src ? (
        <div style={{ padding: 24, textAlign: 'center' }}>
          <Button href={active.src} target="_blank" rel="noreferrer">
            {resolveLabel(active.title, locale)}
          </Button>
        </div>
      ) : active.src ? (
        <div style={{ position: 'relative' }}>
          <img src={active.src} alt={resolveLabel(active.title, locale)}
            style={{ width: '100%', maxHeight: 360, objectFit: 'contain',
              borderRadius: 6, display: 'block',
              background: 'var(--ds-surface-muted)' }}
            onClick={(event) => {
              if (!config?.allowAnnotate) return;
              const rect = event.currentTarget.getBoundingClientRect();
              addNote(
                Math.round(((event.clientX - rect.left) / rect.width) * 100),
                Math.round(((event.clientY - rect.top) / rect.height) * 100));
            }} />
          {activeNotes.map((note, index) => (
            <Tooltip key={note.id} title={note.text}>
              <span aria-label={note.text} style={{
                position: 'absolute', left: `${note.x}%`, top: `${note.y}%`,
                transform: 'translate(-50%,-50%)', width: 22, height: 22,
                borderRadius: '50%', background: 'var(--ds-primary)',
                color: '#fff', display: 'flex', alignItems: 'center',
                justifyContent: 'center', fontSize: 11, fontWeight: 700,
              }}>{index + 1}</span>
            </Tooltip>
          ))}
        </div>
      ) : (
        <div style={{ ...MUTED, padding: 24, textAlign: 'center' }}>
          {tr('form.p1sNoMedia')}
        </div>
      )}
      {config?.allowAnnotate && active.kind === 'image' ? (
        <Space.Compact style={{ width: '100%', marginTop: 10 }}>
          <Input value={draft} disabled={props.disabled}
            placeholder={tr('form.p1sAnnotationHint')}
            aria-label={tr('form.p1sAnnotationHint')}
            onChange={(e) => setDraft(e.target.value)}
            onPressEnter={() => addNote(50, 50)} />
          <Button icon={<PlusOutlined />} disabled={props.disabled
            || !draft.trim()} onClick={() => addNote(50, 50)}
            style={{ whiteSpace: 'nowrap', flex: 'none' }}>
            {tr('form.p1sAddNote')}
          </Button>
        </Space.Compact>
      ) : null}
      {activeNotes.length ? (
        <ol style={{ margin: '10px 0 0', paddingLeft: 20 }}>
          {activeNotes.map((note) => (
            <li key={note.id}>{note.text}
              <span style={MUTED}> · {note.x}%, {note.y}%</span></li>
          ))}
        </ol>
      ) : null}
    </section>
  );
}

const STATUS_LABEL = {
  pending: 'form.p1sStatusPending', running: 'form.p1sStatusRunning',
  done: 'form.p1sStatusDone', failed: 'form.p1sStatusFailed',
  approved: 'form.p1sStatusApproved', rejected: 'form.p1sStatusRejected',
} as const;
const STATUS_COLOR: Record<string, string> = {
  pending: 'default', running: 'processing', done: 'success',
  failed: 'error', approved: 'success', rejected: 'error',
};

function OperationsPanelField(props: P1SupplementFieldProps) {
  const { component: c, locale } = props;
  const config = c.operationsPanel;
  const mode = config?.mode ?? 'jobs';
  const items = useMemo(() => config?.items ?? [], [config]);
  const selected = Array.isArray(props.value)
    ? props.value.filter((v): v is string => typeof v === 'string') : [];
  if (!items.length) return <EmptyBox testId="p1s-operations" />;
  const toggle = (id: string) => {
    if (props.disabled || !config?.selectable) return;
    props.onChange?.(selected.includes(id)
      ? selected.filter((v) => v !== id) : [...selected, id]);
  };
  if (mode === 'approval') {
    return (
      <section data-testid="p1s-operations" style={FRAME}
        aria-label={resolveLabel(c.label, locale)}>
        <Timeline items={items.slice(0, config?.maxVisible ?? 20).map((item) => ({
          key: item.id,
          color: item.status === 'approved' || item.status === 'done'
            ? 'green' : item.status === 'rejected' || item.status === 'failed'
              ? 'red' : item.status === 'running' ? 'blue' : 'gray',
          icon: item.status === 'approved' || item.status === 'done'
            ? <CheckOutlined /> : undefined,
          content: (
            <span><strong>{resolveLabel(item.label, locale)}</strong>
              {item.detail ? <span style={MUTED}>
                {' '}· {resolveLabel(item.detail, locale)}</span> : null}
              {item.status ? <Tag style={{ marginLeft: 8 }}
                color={STATUS_COLOR[item.status]}>{tr(STATUS_LABEL[item.status])}</Tag> : null}
            </span>
          ),
        }))} />
      </section>
    );
  }
  if (mode === 'versions') {
    const diff = versionDiff(items[0], items[1], locale);
    return (
      <section data-testid="p1s-operations" style={FRAME}
        aria-label={resolveLabel(c.label, locale)}>
        <Space wrap style={{ marginBottom: 8 }}>
          {items.map((item) => (
            <Tag key={item.id} color="blue">
              {item.version ?? resolveLabel(item.label, locale)}
            </Tag>
          ))}
        </Space>
        {diff.length ? (
          <Table size="small" pagination={false} rowKey="field"
            dataSource={diff}
            columns={[
              { title: tr('form.p1sField'), dataIndex: 'field' },
              { title: tr('form.p1sBefore'), dataIndex: 'before' },
              { title: tr('form.p1sAfter'), dataIndex: 'after' },
            ]} />
        ) : <div style={MUTED}>{tr('form.p1sNoDiff')}</div>}
      </section>
    );
  }
  const groups = mode === 'duplicates' ? duplicateGroups(items) : [];
  const visible = mode === 'duplicates'
    ? groups.flatMap((g) => g.items) : items;
  return (
    <section data-testid="p1s-operations" style={FRAME}
      aria-label={resolveLabel(c.label, locale)}>
      {mode === 'duplicates' ? (
        <div style={{ marginBottom: 8, fontWeight: 600 }}>
          {groups.length} {tr('form.p1sDuplicateGroups')}
        </div>
      ) : null}
      <Table size="small" pagination={false} rowKey="id"
        dataSource={visible.slice(0, config?.maxVisible ?? 20)}
        rowSelection={config?.selectable ? {
          selectedRowKeys: selected,
          onChange: (keys) => props.onChange?.(keys.map(String)),
          getCheckboxProps: () => ({ disabled: props.disabled }),
        } : undefined}
        onRow={(row) => ({ onClick: () => toggle(row.id) })}
        columns={[
          { title: tr('form.p1sItem'), key: 'label',
            render: (_: unknown, row: typeof items[number]) => (
              <span>{resolveLabel(row.label, locale)}
                {row.detail ? <span style={MUTED}>
                  {' '}· {resolveLabel(row.detail, locale)}</span> : null}
              </span>) },
          { title: tr('form.p1sStatus'), key: 'status', width: 130,
            render: (_: unknown, row: typeof items[number]) => row.status
              ? <Tag color={STATUS_COLOR[row.status]}>{tr(STATUS_LABEL[row.status])}</Tag>
              : '—' },
          { title: tr('form.p1sProgress'), key: 'progress', width: 160,
            render: (_: unknown, row: typeof items[number]) =>
              row.progress !== undefined
                ? <Progress percent={row.progress} size="small" /> : '—' },
        ]} />
      <div style={{ ...MUTED, marginTop: 8 }} role="status">
        {Math.min(visible.length, config?.maxVisible ?? 20)}
        /{visible.length}
        {config?.selectable
          ? ` · ${selected.length} ${tr('form.p1sSelected')}` : ''}
      </div>
    </section>
  );
}

export default function P1SupplementField(props: P1SupplementFieldProps) {
  switch (props.component.type) {
    case 'navigationBar': return <NavigationBarField {...props} />;
    case 'recordSummary': return <RecordSummaryField {...props} />;
    case 'mediaViewer': return <MediaViewerField {...props} />;
    case 'operationsPanel': return <OperationsPanelField {...props} />;
    default: return null;
  }
}
