import { useEffect, useMemo, useState } from 'react';
import {
  Avatar, Badge, Breadcrumb, Button, Descriptions, Dropdown, Empty,
  Input, Modal, Progress, Rate, Space, Table, Tag, Timeline, Tooltip,
} from 'antd';
import {
  CalendarOutlined, CheckOutlined, CloseOutlined, CreditCardOutlined,
  DeleteOutlined, DownloadOutlined, EditOutlined, EllipsisOutlined,
  FileOutlined, FilterOutlined, HomeOutlined, MenuOutlined,
  PaperClipOutlined, PlusOutlined, PrinterOutlined, ReloadOutlined,
  SearchOutlined, SettingOutlined, TableOutlined, UploadOutlined,
  UserOutlined,
} from '@ant-design/icons';
import {
  CommandIcon, CommandItem, FormComponent, Locale, resolveLabel,
} from '../../formspike/schema';
import {
  badgeToneColor, duplicateGroups, initialsOf, MediaAnnotation,
  resolveBadgeTone, splitCommandOverflow,
  splitOverflow, versionDiff, visibleCommandItems,
  visibleNavigationItems,
} from '../../formspike/p1Supplement';
import { requestJson } from '../../formspike/api';
import type { Identity } from '../../api/types';
import { t as tr } from '../../i18n';
import { BoundApprovalPanel } from './BoundApprovalPanel';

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
  userGroups?: string[];
  onChange?: (value: unknown) => void;
  onSiblingChange?: (patch: Record<string, unknown>) => void;
  onCommand?: (item: CommandItem) => void;
  /** R119: chạy chuỗi FormAction của nút Toolbar (openForm/...). */
  onRunActions?: (actions: import('../../formspike/schema').FormAction[]) => void;
}

export const COMMAND_ICONS: Record<CommandIcon, React.ReactNode> = {
  plus: <PlusOutlined aria-hidden />,
  refresh: <ReloadOutlined aria-hidden />,
  search: <SearchOutlined aria-hidden />,
  filter: <FilterOutlined aria-hidden />,
  download: <DownloadOutlined aria-hidden />,
  upload: <UploadOutlined aria-hidden />,
  print: <PrinterOutlined aria-hidden />,
  check: <CheckOutlined aria-hidden />,
  close: <CloseOutlined aria-hidden />,
  edit: <EditOutlined aria-hidden />,
  delete: <DeleteOutlined aria-hidden />,
  more: <EllipsisOutlined aria-hidden />,
  settings: <SettingOutlined aria-hidden />,
  home: <HomeOutlined aria-hidden />,
  file: <FileOutlined aria-hidden />,
  menu: <MenuOutlined aria-hidden />,
  grid: <TableOutlined aria-hidden />,
  card: <CreditCardOutlined aria-hidden />,
  note: <FileOutlined aria-hidden />,
  paperclip: <PaperClipOutlined aria-hidden />,
  calendar: <CalendarOutlined aria-hidden />,
  user: <UserOutlined aria-hidden />,
};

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
  const mode = config?.variant ?? config?.mode ?? 'breadcrumb';
  const items = visibleNavigationItems(
    config?.items ?? [], props.userGroups ?? []);
  const [collapsed, setCollapsed] = useState(
    config?.defaultCollapsed ?? false);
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
  if (mode === 'filters' || mode === 'chips') {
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
              {item.badge ? <Badge count={item.badge} size="small"
                color={badgeToneColor(resolveBadgeTone(item))}
                data-badge-tone={resolveBadgeTone(item)}
                style={{ marginLeft: 6 }} /> : null}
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
  if (mode === 'menu' || mode === 'tabs' || mode === 'rail') {
    const vertical = config?.orientation === 'vertical' || mode === 'rail';
    const active = (id: string) => selected.includes(id)
      || config?.activeId === id;
    return (
      <nav data-testid="p1s-navigation"
        aria-label={resolveLabel(c.label, locale)}
        style={{
          display: 'flex', gap: 4,
          flexDirection: vertical ? 'column' : 'row',
          flexWrap: vertical ? 'nowrap' : 'wrap',
          alignItems: vertical ? 'stretch' : 'center',
          width: '100%', boxSizing: 'border-box', minWidth: 0,
          height: vertical ? '100%' : undefined,
          minHeight: vertical ? 0 : undefined,
          overflowY: vertical ? 'auto' : undefined,
        }}>
        {config?.collapsible ? (
          <Button type="text" size="small" aria-expanded={!collapsed}
            aria-label={tr(collapsed ? 'form.p1sExpand' : 'form.p1sCollapse')}
            icon={<MenuOutlined aria-hidden />}
            onClick={() => setCollapsed((v) => !v)} />
        ) : null}
        {!collapsed && visible.map((item) => {
          const button = (
            <Button key={item.id} size="small"
              type={active(item.id) ? 'primary' : 'text'}
              danger={item.danger}
              disabled={item.disabled || props.disabled}
              aria-current={active(item.id) ? 'page' : undefined}
              aria-haspopup={item.children?.length ? 'menu' : undefined}
              icon={item.icon ? COMMAND_ICONS[item.icon] : undefined}
              style={vertical ? { justifyContent: 'flex-start' } : undefined}
              onClick={() => {
                if (item.href) window.location.hash = item.href;
                toggle(item.id);
              }}>
              {resolveLabel(item.label, locale)}
              {item.badge ? <Badge count={item.badge} size="small"
                color={badgeToneColor(resolveBadgeTone(item))}
                data-badge-tone={resolveBadgeTone(item)}
                style={{ marginLeft: 6 }} /> : null}
            </Button>
          );
          return item.children?.length ? (
            <Dropdown key={item.id} trigger={['click']} menu={{
              items: item.children.map((child) => ({
                key: child.id,
                label: resolveLabel(child.label, locale),
                disabled: child.disabled, danger: child.danger,
              })),
              onClick: ({ key }) => {
                const child = item.children?.find((x) => x.id === key);
                if (child?.href) window.location.hash = child.href;
                toggle(key);
              },
            }}>{button}</Dropdown>
          ) : button;
        })}
        {!collapsed && overflowMenu}
      </nav>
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
  if (mode === 'approval' && config?.approvalBindingKey) {
    const recordId = config.recordIdVariable
      ? props.values?.[config.recordIdVariable] : undefined;
    return (
      <section data-testid="p1s-operations" style={FRAME}
        aria-label={resolveLabel(c.label, locale)}>
        <BoundApprovalPanel identity={props.identity}
          bindingKey={config.approvalBindingKey}
          recordId={typeof recordId === 'string' && recordId
            ? recordId : undefined}
          disabled={props.disabled} />
      </section>
    );
  }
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

function CommandBarField(props: P1SupplementFieldProps) {
  const { component: c, locale } = props;
  const config = c.commandBar;
  const items = visibleCommandItems(
    config?.items ?? [], props.userGroups ?? []);
  const [toggled, setToggled] = useState<string[]>([]);
  if (!items.length) return null;
  const run = (item: CommandItem) => {
    if (props.disabled || item.disabled) return;
    const execute = () => {
      if (item.kind === 'toggle') {
        setToggled((prev) => prev.includes(item.id)
          ? prev.filter((id) => id !== item.id) : [...prev, item.id]);
      }
      if (item.actions?.length) {
        props.onRunActions?.(item.actions);
      } else if (item.action?.kind === 'navigate' && item.action.href) {
        window.location.hash = item.action.href;
      } else if (item.action?.kind === 'refresh') {
        window.dispatchEvent(new CustomEvent('flw:refresh'));
      } else if (item.action?.kind === 'customEvent'
        && item.action.eventName) {
        window.dispatchEvent(new CustomEvent(
          `flw:command:${item.action.eventName}`, { detail: item }));
      }
      props.onCommand?.(item);
    };
    if (item.confirm) {
      Modal.confirm({
        title: resolveLabel(item.confirm, locale),
        okText: tr('form.oK'), cancelText: tr('common.cancel'),
        onOk: execute,
      });
    } else execute();
  };
  const { visible, overflow } = splitCommandOverflow(
    items, config?.maxVisible ?? 6);
  const renderItem = (item: CommandItem) => {
    if (item.kind === 'separator') {
      return <span key={item.id} role="separator" aria-hidden
        style={{ width: 1, alignSelf: 'stretch',
          background: 'var(--ds-border-subtle)' }} />;
    }
    if (item.kind === 'search' || item.kind === 'filter') {
      const variable = config?.searchVariable ?? 'keyword';
      return (
        <Input key={item.id} allowClear size="middle"
          aria-label={resolveLabel(item.label, locale)}
          placeholder={resolveLabel(item.label, locale)}
          prefix={COMMAND_ICONS[item.icon ?? 'search']}
          disabled={props.disabled || item.disabled}
          style={{ width: 220, maxWidth: '40vw' }}
          value={String(props.values?.[variable] ?? '')}
          onChange={(event) => props.onSiblingChange?.({
            [variable]: event.target.value,
          })} />
      );
    }
    const button = (
      <Button key={item.id}
        type={item.primary ? 'primary' : 'default'}
        danger={item.danger}
        disabled={props.disabled || item.disabled}
        aria-pressed={item.kind === 'toggle'
          ? toggled.includes(item.id) : undefined}
        aria-haspopup={item.children?.length ? 'menu' : undefined}
        aria-describedby={item.disabled && item.disabledReason
          ? `${c.id}-${item.id}-reason` : undefined}
        title={item.shortcut}
        icon={item.icon ? COMMAND_ICONS[item.icon] : undefined}
        onClick={() => { if (!item.children?.length) run(item); }}>
        {resolveLabel(item.label, locale)}
        {item.badge ? <Badge count={item.badge} size="small"
          color={badgeToneColor(resolveBadgeTone(item))}
          data-badge-tone={resolveBadgeTone(item)}
          style={{ marginLeft: 6 }} /> : null}
        {item.disabled && item.disabledReason ? (
          <span id={`${c.id}-${item.id}-reason`} className="sr-only">
            {resolveLabel(item.disabledReason, locale)}
          </span>) : null}
      </Button>
    );
    return item.children?.length ? (
      <Dropdown key={item.id} trigger={['click']} menu={{
        items: item.children.map((child) => ({
          key: child.id, label: resolveLabel(child.label, locale),
          disabled: child.disabled, danger: child.danger,
        })),
        onClick: ({ key }) => {
          const child = item.children?.find((x) => x.id === key);
          if (child) run(child);
        },
      }}>{button}</Dropdown>
    ) : button;
  };
  const menubar = config?.variant === 'menu';
  // R119 Toolbar root: panel bao bọc, MỘT hàng duy nhất — nút bên
  // trái, overflow sau nút, ô tìm kiếm dồn phải (DevExpress XAF /
  // Appsmith Table toolbar). Search không nằm lẫn giữa các nút.
  const leftItems = visible.filter(
    (item) => item.kind !== 'search' && item.kind !== 'filter');
  const searchItems = visible.filter(
    (item) => item.kind === 'search' || item.kind === 'filter');
  const panel = config?.panel ?? !menubar;
  return (
    <div data-testid="p1s-command-bar" data-toolbar-panel={panel || undefined}
      role={menubar ? 'menubar' : 'toolbar'}
      aria-label={resolveLabel(c.label, locale)}
      onKeyDown={(event) => {
        if (!['ArrowRight', 'ArrowLeft', 'Home', 'End']
          .includes(event.key)) return;
        const buttons = Array.from(event.currentTarget
          .querySelectorAll<HTMLButtonElement>('button:not(:disabled)'));
        const index = buttons.indexOf(
          document.activeElement as HTMLButtonElement);
        if (index < 0) return;
        event.preventDefault();
        const next = event.key === 'Home' ? 0
          : event.key === 'End' ? buttons.length - 1
            : (index + (event.key === 'ArrowRight' ? 1 : -1)
              + buttons.length) % buttons.length;
        buttons[next]?.focus();
      }}
      style={{
        display: 'flex', gap: 8, flexWrap: 'nowrap', alignItems: 'center',
        width: '100%', boxSizing: 'border-box', minWidth: 0,
        overflowX: 'auto',
        padding: panel ? '8px 10px' : '8px 0',
        border: panel
          ? '1px solid var(--ds-frame, #8496a1)' : undefined,
        borderRadius: panel ? 10 : undefined,
        position: config?.position?.startsWith('sticky')
          ? 'sticky' : undefined,
        top: config?.position === 'sticky-top' ? 0 : undefined,
        bottom: config?.position === 'sticky-bottom' ? 0 : undefined,
        zIndex: 5, background: 'var(--ds-surface)',
      }}>
      {leftItems.map(renderItem)}
      {overflow.length ? (
        <Dropdown trigger={['click']} menu={{
          items: overflow.map((item) => ({
            key: item.id, label: resolveLabel(item.label, locale),
            disabled: item.disabled, danger: item.danger,
          })),
          onClick: ({ key }) => {
            const item = overflow.find((x) => x.id === key);
            if (item) run(item);
          },
        }}>
          <Button aria-label={tr('form.p1sMoreActions')}
            icon={<EllipsisOutlined aria-hidden />}>
            {tr('form.p1sMoreActions')}
          </Button>
        </Dropdown>
      ) : null}
      {searchItems.length ? (
        <span style={{ marginLeft: 'auto', display: 'inline-flex',
          gap: 8, alignItems: 'center', flex: '0 0 auto' }}>
          {searchItems.map(renderItem)}
        </span>
      ) : null}
    </div>
  );
}

export function SidePanelShell(props: P1SupplementFieldProps & {
  children: React.ReactNode;
  header?: React.ReactNode;
}) {
  const config = props.component.sidePanel;
  const [open, setOpen] = useState(config?.defaultOpen ?? true);
  const desired = Math.max(180, Math.min(520, config?.width ?? 280));
  // Có span = cột đã được cấp bề rộng: fill 100% cột (không để
  // dead-gap giữa panel 280px và cột span). Không span: width là
  // bề rộng mong muốn dạng max-width, panel vẫn co theo khung hẹp.
  const hasSpan = typeof props.component.span === 'number'
    && Number.isFinite(props.component.span);
  return (
    <aside data-testid="p1s-side-panel" data-ui-gate-fill="panel"
      data-panel-fill={hasSpan ? 'column' : 'desired'}
      aria-label={resolveLabel(props.component.label, props.locale)}
      style={{
        width: open ? '100%' : 48,
        maxWidth: open && !hasSpan ? desired : undefined,
        flex: '1 1 auto', minHeight: 0, height: '100%',
        boxSizing: 'border-box', display: 'flex',
        flexDirection: 'column', overflow: 'hidden',
        border: '1px solid var(--ds-border-subtle)', borderRadius: 8,
        background: 'var(--ds-surface)', padding: open ? 12 : 6,
        position: config?.sticky ? 'sticky' : undefined,
        top: config?.sticky ? 12 : undefined,
        maxHeight: config?.sticky ? 'calc(100dvh - 24px)' : undefined,
        marginLeft: config?.side === 'right' ? 'auto' : undefined,
      }}>
      {(config?.collapsible || (open && props.header)) ? (
        <div data-testid="p1s-side-panel-header" style={{
          display: 'flex', alignItems: 'center', gap: 8,
          flex: '0 0 auto', position: 'sticky', top: 0, zIndex: 1,
          background: 'var(--ds-surface)',
          paddingBottom: open && props.header ? 8 : 0,
        }}>
          {open ? props.header : null}
          {config?.collapsible ? (
            <Button type="text" size="small" aria-expanded={open}
              style={{ marginLeft: 'auto' }}
              aria-label={tr(open ? 'form.p1sCollapse' : 'form.p1sExpand')}
              icon={<MenuOutlined aria-hidden />}
              onClick={() => setOpen((v) => !v)} />
          ) : null}
        </div>
      ) : null}
      {open ? (
        <div data-testid="p1s-side-panel-body" style={{
          flex: '1 1 auto', minHeight: 0, overflowY: 'auto',
          overflowX: 'hidden',
        }}>{props.children}</div>
      ) : null}
    </aside>
  );
}

export default function P1SupplementField(props: P1SupplementFieldProps) {
  switch (props.component.type) {
    case 'navigationBar': return <NavigationBarField {...props} />;
    case 'recordSummary': return <RecordSummaryField {...props} />;
    case 'mediaViewer': return <MediaViewerField {...props} />;
    case 'operationsPanel': return <OperationsPanelField {...props} />;
    case 'commandBar': return <CommandBarField {...props} />;
    default: return null;
  }
}
