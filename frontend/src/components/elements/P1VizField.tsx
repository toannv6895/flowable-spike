import { t as tr } from '../../i18n';
import { useEffect, useMemo, useRef, useState } from 'react';
import {
  Alert, Avatar, Badge, Button, Card, Dropdown, Empty, Input, List,
  Modal, Pagination, Segmented, Space, Spin, Tag, Tooltip, Typography,
} from 'antd';
import {
  DownloadOutlined, LeftOutlined, MinusOutlined, PlusOutlined,
  QuestionCircleOutlined, RightOutlined, SearchOutlined,
  SendOutlined, UserAddOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { DS_TOKENS } from '../../designSystem';
import { downloadFile } from '../../formspike/api';
import {
  clampHeight, fileDisplayName, neutralLoadError,
} from '../../formspike/antdAdapter';
import { attachmentConfig, formatBytes, type RuntimeScope }
  from '../../formspike/attachment';
import {
  A11Y_DEFAULT_PREFS, A11Y_STORAGE_KEY, A11yPrefs, a11yDocumentAttrs,
  appendChatMessage, chatMaxLength, chartBounds, filterGalleryItems,
  formatMiniValue, funnelRows, galleryKindOf, galleryKindsPresent,
  gaugeFraction, heatmapCells, initialsOf, lightboxStep, miniChartPoints,
  normalizeA11yPrefs, normalizeChatMessages, orgNodesFromUnknown,
  orgTree, OrgTreeNode, parseMentions, sparklinePolyline, stepFontScale,
  GalleryKind,
} from '../../formspike/p1Viz';
import {
  ChatMessage, FormComponent, Locale, PresenceState, resolveLabel,
} from '../../formspike/schema';
import {
  GalleryKindIcon, GalleryPreview, useGalleryItems,
} from '../AntdDisplay';

// Adapter antd cho element P1 cụm C — lazy-load từ AntdFormView để
// chart/org/chat/a11y/gallery nâng cấp không vào bundle chính khi
// form không dùng. Schema riêng là nguồn sự thật; biểu đồ vẽ SVG tự
// thân (không thêm dependency), màu từ DS_TOKENS.

function CenteredEmpty({ text }: { text: string }) {
  return (
    <div style={{
      minHeight: 120, display: 'flex', alignItems: 'center',
      justifyContent: 'center', width: '100%',
    }}>
      <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={text} />
    </div>
  );
}

function presenceBadge(presence: PresenceState | undefined) {
  if (!presence) return null;
  const status = presence === 'online' ? 'success'
    : presence === 'away' ? 'warning' : 'default';
  const label = presence === 'online' ? tr('form.presenceOnline')
    : presence === 'away' ? tr('form.presenceAway')
      : tr('form.presenceOffline');
  return (
    <Tooltip title={label}>
      <Badge status={status} aria-label={label} />
    </Tooltip>
  );
}

// ------------------------------------------------------------- miniChart

export function MiniChartField(props: {
  component: FormComponent; locale: Locale;
  variableValue?: unknown;
}) {
  const c = props.component;
  const config = c.miniChart ?? {};
  const kind = config.kind ?? 'gauge';
  const points = miniChartPoints(c, props.variableValue, props.locale);
  const height = clampHeight(config.height, 180);
  const showValues = config.showValues !== false;
  const label = resolveLabel(c.label, props.locale);
  let body: React.ReactNode;
  if (points.length === 0) {
    body = <CenteredEmpty text={tr('form.miniChartNoData')} />;
  } else if (kind === 'gauge') {
    const { min, max } = chartBounds(points, config);
    const value = points[0].value;
    const fraction = gaugeFraction(value, min, max);
    const radius = 64;
    const circumference = Math.PI * radius;
    body = (
      <div style={{ textAlign: 'center' }} data-testid="mini-chart-gauge">
        <svg viewBox="0 0 160 96" style={{ width: 200, maxWidth: '100%' }}
          role="img" aria-label={label}>
          <path d="M 16 88 A 64 64 0 0 1 144 88" fill="none"
            stroke={DS_TOKENS.color.borderSubtle} strokeWidth={14}
            strokeLinecap="round" />
          <path d="M 16 88 A 64 64 0 0 1 144 88" fill="none"
            stroke={DS_TOKENS.color.primary} strokeWidth={14}
            strokeLinecap="round"
            strokeDasharray={`${fraction * circumference} ${circumference}`} />
          <text x={80} y={76} textAnchor="middle" fontSize={22}
            fontWeight={600} fill={DS_TOKENS.color.text}>
            {formatMiniValue(value, config.unit, props.locale)}
          </text>
          <text x={24} y={96} fontSize={10} fill={DS_TOKENS.color.textMuted}>
            {formatMiniValue(min, undefined, props.locale)}
          </text>
          <text x={136} y={96} textAnchor="end" fontSize={10}
            fill={DS_TOKENS.color.textMuted}>
            {formatMiniValue(max, undefined, props.locale)}
          </text>
        </svg>
        {points[0].label ? (
          <Typography.Text type="secondary">{points[0].label}</Typography.Text>
        ) : null}
      </div>
    );
  } else if (kind === 'sparkline') {
    const width = 320;
    const plotHeight = Math.max(64, height - 56);
    body = (
      <div data-testid="mini-chart-sparkline">
        <svg viewBox={`0 0 ${width} ${plotHeight}`}
          style={{ width: '100%', maxWidth: width, display: 'block' }}
          role="img" aria-label={label}>
          <polyline fill="none" stroke={DS_TOKENS.color.primary}
            strokeWidth={2.5} strokeLinejoin="round" strokeLinecap="round"
            points={sparklinePolyline(points, width, plotHeight)} />
        </svg>
        <Space wrap size={[12, 2]}>
          {points.map((point, index) => (
            <Typography.Text key={index} type="secondary">
              {point.label}
              {showValues
                ? `: ${formatMiniValue(point.value, config.unit, props.locale)}`
                : ''}
            </Typography.Text>
          ))}
        </Space>
      </div>
    );
  } else if (kind === 'heatmap') {
    const cells = heatmapCells(points);
    body = (
      <div data-testid="mini-chart-heatmap" style={{
        display: 'grid', gap: 6,
        gridTemplateColumns: 'repeat(auto-fit,minmax(72px,1fr))',
      }}>
        {cells.map((cell, index) => (
          <div key={index} title={`${cell.label}: ${cell.value}`}
            style={{
              borderRadius: 6, padding: '10px 6px', textAlign: 'center',
              background: `color-mix(in srgb, ${DS_TOKENS.color.primary} `
                + `${Math.round(14 + cell.intensity * 86)}%, `
                + `${DS_TOKENS.color.surface})`,
              // Chữ trắng chỉ khi nền đủ đậm đạt AA cho chữ nhỏ.
              color: cell.intensity > 0.9
                ? DS_TOKENS.color.surface : DS_TOKENS.color.text,
            }}>
            <div style={{ fontSize: 12 }}>{cell.label}</div>
            {showValues ? (
              <div style={{ fontWeight: 600 }}>
                {formatMiniValue(cell.value, config.unit, props.locale)}
              </div>
            ) : null}
          </div>
        ))}
      </div>
    );
  } else {
    const rows = funnelRows(points);
    body = (
      <Space orientation="vertical" style={{ width: '100%' }}
        data-testid="mini-chart-funnel">
        {rows.map((row, index) => (
          <div key={index} style={{
            display: 'flex', alignItems: 'center', gap: 10,
          }}>
            <Typography.Text style={{ width: 120 }} ellipsis
              title={row.label}>{row.label}</Typography.Text>
            <div style={{
              height: 22, borderRadius: 4, minWidth: 24,
              width: `${row.widthPercent}%`, maxWidth: 420,
              background: DS_TOKENS.color.primary,
              opacity: 1 - index * 0.14,
            }} />
            {showValues ? (
              <Typography.Text type="secondary">
                {formatMiniValue(row.value, config.unit, props.locale)}
                {row.conversionPercent !== null && index > 0
                  ? ` (${row.conversionPercent}%)` : ''}
              </Typography.Text>
            ) : null}
          </div>
        ))}
      </Space>
    );
  }
  return (
    <Card size="small" aria-label={label || undefined}
      data-testid="mini-chart" data-kind={kind}>
      {body}
    </Card>
  );
}

// -------------------------------------------------------------- orgChart

function OrgNodeCard(props: {
  entry: OrgTreeNode; locale: Locale; showPresence: boolean;
  horizontal: boolean;
}) {
  const { node, children } = props.entry;
  const name = resolveLabel(node.name, props.locale) || node.id;
  const title = resolveLabel(node.title, props.locale);
  return (
    <div style={{
      display: 'flex', minWidth: 0, maxWidth: '100%',
      flexDirection: props.horizontal ? 'row' : 'column',
      alignItems: props.horizontal ? 'flex-start' : 'center',
      gap: 8,
    }}>
      <div style={{
        display: 'flex', alignItems: 'center', gap: 8,
        border: `1px solid ${DS_TOKENS.color.borderSubtle}`,
        borderRadius: 8, padding: '8px 12px',
        background: DS_TOKENS.color.surface,
        minWidth: 0, width: 220, maxWidth: '100%',
      }}>
        <Avatar size={32} style={{
          background: DS_TOKENS.color.primary, flex: 'none',
        }}>{initialsOf(name)}</Avatar>
        <div style={{ minWidth: 0 }}>
          <div style={{ display: 'flex', gap: 6, alignItems: 'center' }}>
            <Typography.Text strong ellipsis title={name}>
              {name}
            </Typography.Text>
            {props.showPresence ? presenceBadge(node.presence) : null}
          </div>
          {title ? (
            <Typography.Text type="secondary" ellipsis title={title}
              style={{ display: 'block', fontSize: 12 }}>
              {title}
            </Typography.Text>
          ) : null}
        </div>
      </div>
      {children.length > 0 ? (
        <div style={{
          display: 'flex', gap: 16, flexWrap: 'wrap',
          flexDirection: props.horizontal ? 'column' : 'row',
          justifyContent: 'center',
          borderTop: props.horizontal
            ? undefined : `1px solid ${DS_TOKENS.color.borderSubtle}`,
          borderLeft: props.horizontal
            ? `1px solid ${DS_TOKENS.color.borderSubtle}` : undefined,
          paddingTop: props.horizontal ? 0 : 10,
          paddingLeft: props.horizontal ? 12 : 0,
        }}>
          {children.map((child) => (
            <OrgNodeCard key={child.node.id} entry={child}
              locale={props.locale} showPresence={props.showPresence}
              horizontal={props.horizontal} />
          ))}
        </div>
      ) : null}
    </div>
  );
}

export function OrgChartField(props: {
  component: FormComponent; locale: Locale;
  variableValue?: unknown;
}) {
  const c = props.component;
  const fromVariable = orgNodesFromUnknown(props.variableValue);
  const nodes = fromVariable.length > 0
    ? fromVariable : (c.orgChart?.nodes ?? []);
  const tree = orgTree(nodes);
  const horizontal = c.orgChart?.orientation === 'horizontal';
  return (
    <Card size="small"
      aria-label={resolveLabel(c.label, props.locale) || undefined}
      data-testid="org-chart">
      {tree.length === 0
        ? <CenteredEmpty text={tr('form.orgChartEmpty')} />
        : (
          <div style={{
            display: 'flex', gap: 24, flexWrap: 'wrap',
            flexDirection: horizontal ? 'column' : 'row',
            justifyContent: 'center', overflowX: 'auto', padding: 4,
          }}>
            {tree.map((entry) => (
              <OrgNodeCard key={entry.node.id} entry={entry}
                locale={props.locale}
                showPresence={c.orgChart?.showPresence !== false}
                horizontal={horizontal} />
            ))}
          </div>
        )}
    </Card>
  );
}

// ------------------------------------------------------------ chatThread

export function ChatThreadField(props: {
  component: FormComponent; locale: Locale; disabled?: boolean;
  placeholder?: string; value?: unknown;
  onChange?: (value: unknown) => void;
  currentUser: { id: string; name: string };
}) {
  const c = props.component;
  const config = c.chatThread ?? {};
  const participants = config.participants ?? [];
  const messages = useMemo(
    () => normalizeChatMessages(props.value), [props.value]);
  const [draft, setDraft] = useState('');
  const listRef = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const el = listRef.current;
    if (el) el.scrollTop = el.scrollHeight;
  }, [messages.length]);
  const nameOf = (message: ChatMessage) => message.authorName
    || resolveLabel(
      participants.find((item) => item.id === message.authorId)?.name,
      props.locale)
    || message.authorId;
  const send = () => {
    const text = draft.trim().slice(0, chatMaxLength(config));
    if (!text || props.disabled) return;
    const message: ChatMessage = {
      id: `m-${Date.now()}-${messages.length + 1}`,
      authorId: props.currentUser.id,
      authorName: props.currentUser.name || props.currentUser.id,
      text,
      at: new Date().toISOString(),
      mentions: config.allowMention === false
        ? undefined
        : parseMentions(text, participants, props.locale),
    };
    if (!message.mentions?.length) delete message.mentions;
    props.onChange?.(appendChatMessage(messages, message, config));
    setDraft('');
  };
  const mentionOptions = participants
    .filter((item) => item.id !== props.currentUser.id)
    .map((item) => ({
      value: item.id,
      label: resolveLabel(item.name, props.locale) || item.id,
    }));
  return (
    <div data-testid="chat-thread">
      {participants.length > 0 ? (
        <Space wrap size={[8, 4]} style={{ marginBottom: 8 }}>
          {participants.map((participant) => (
            <Space key={participant.id} size={4}>
              <Avatar size={22} style={{
                background: DS_TOKENS.color.primary, fontSize: 11,
              }}>
                {initialsOf(
                  resolveLabel(participant.name, props.locale)
                  || participant.id)}
              </Avatar>
              <Typography.Text>
                {resolveLabel(participant.name, props.locale)
                  || participant.id}
              </Typography.Text>
              {presenceBadge(participant.presence)}
            </Space>
          ))}
        </Space>
      ) : null}
      <div ref={listRef} style={{
        maxHeight: 320, overflowY: 'auto', display: 'flex',
        flexDirection: 'column', gap: 8, padding: 4,
        border: `1px solid ${DS_TOKENS.color.borderSubtle}`,
        borderRadius: 8, background: DS_TOKENS.color.surface2,
      }}>
        {messages.length === 0
          ? <CenteredEmpty text={tr('form.chatEmpty')} />
          : messages.map((message) => {
            const own = message.authorId === props.currentUser.id;
            return (
              <div key={message.id} style={{
                alignSelf: own ? 'flex-end' : 'flex-start',
                maxWidth: '78%',
              }}>
                <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                  {nameOf(message)}
                  {' · '}
                  {new Date(message.at).toLocaleString(
                    props.locale === 'vi' ? 'vi-VN' : 'en-US')}
                </Typography.Text>
                <div style={{
                  borderRadius: 10, padding: '6px 10px',
                  background: own
                    ? DS_TOKENS.color.primary : DS_TOKENS.color.surface,
                  color: own
                    ? DS_TOKENS.color.surface : DS_TOKENS.color.text,
                  border: own
                    ? undefined
                    : `1px solid ${DS_TOKENS.color.borderSubtle}`,
                  whiteSpace: 'pre-wrap', wordBreak: 'break-word',
                }}>
                  {message.text}
                </div>
                {message.mentions?.length ? (
                  <Space size={4} wrap style={{ marginTop: 2 }}>
                    {message.mentions.map((mention) => (
                      <Tag key={mention} color="cyan" style={{
                        maxWidth: '100%', whiteSpace: 'normal',
                        overflowWrap: 'anywhere',
                      }}>
                        @{resolveLabel(
                          participants.find((item) => item.id === mention)
                            ?.name, props.locale) || mention}
                      </Tag>
                    ))}
                  </Space>
                ) : null}
              </div>
            );
          })}
      </div>
      <Space.Compact style={{ width: '100%', marginTop: 8 }}>
        {config.allowMention !== false && mentionOptions.length > 0 ? (
          <Dropdown disabled={props.disabled} trigger={['click']}
            menu={{
              items: mentionOptions.map((option) => ({
                key: option.value, label: option.label,
              })),
              onClick: ({ key }) => {
                const picked = mentionOptions.find(
                  (option) => option.value === key);
                if (picked) {
                  setDraft((current) => `${current}@${picked.label} `);
                }
              },
            }}>
            <Button disabled={props.disabled}
              icon={<UserAddOutlined aria-hidden />}
              aria-label={tr('form.chatMention')}
              title={tr('form.chatMention')} />
          </Dropdown>
        ) : null}
        <Input
          value={draft} disabled={props.disabled}
          maxLength={chatMaxLength(config)}
          placeholder={props.placeholder ?? tr('form.chatPlaceholder')}
          aria-label={resolveLabel(c.label, props.locale)}
          onChange={(event) => setDraft(event.target.value)}
          onPressEnter={send}
        />
        <Button type="primary" icon={<SendOutlined />}
          style={{ flex: 'none', whiteSpace: 'nowrap' }}
          disabled={props.disabled || !draft.trim()} onClick={send}>
          {tr('form.chatSend')}
        </Button>
      </Space.Compact>
    </div>
  );
}

// ----------------------------------------------------------- a11yToolbar

function loadA11yPrefs(persist: boolean): A11yPrefs {
  if (!persist) return { ...A11Y_DEFAULT_PREFS };
  try {
    const raw = window.localStorage.getItem(A11Y_STORAGE_KEY);
    return normalizeA11yPrefs(raw ? JSON.parse(raw) : null);
  } catch {
    return { ...A11Y_DEFAULT_PREFS };
  }
}

export function A11yToolbarField(props: {
  component: FormComponent; locale: Locale;
}) {
  const c = props.component;
  const config = c.a11yToolbar ?? {};
  const persist = config.persist !== false;
  const [prefs, setPrefs] = useState<A11yPrefs>(() => loadA11yPrefs(persist));
  const [helpOpen, setHelpOpen] = useState(false);
  useEffect(() => {
    const root = document.documentElement;
    const attrs = a11yDocumentAttrs(prefs);
    for (const [name, value] of Object.entries(attrs)) {
      if (value === null) root.removeAttribute(name);
      else root.setAttribute(name, value);
    }
    root.style.fontSize = prefs.fontScale !== 100
      ? `${prefs.fontScale}%` : '';
    const contrastVars: Record<string, string> = {
      '--ds-text': '#000000', '--ds-text-muted': '#1f2937',
      '--ds-placeholder': '#1f2937', '--ds-border-subtle': '#64748b',
      '--ds-border-mid': '#475569', '--ds-frame': '#334155',
      '--ds-primary': '#0b556e', '--text': '#000000',
      '--muted': '#1f2937', '--border': '#64748b',
      '--accent': '#0b556e',
    };
    // Tắt tương phản: khôi phục giá trị token gốc, không xoá biến
    // (applyDesignTokens bơm biến inline trên <html>).
    const tokenVars: Record<string, string> = {
      '--ds-text': DS_TOKENS.color.text,
      '--ds-text-muted': DS_TOKENS.color.textMuted,
      '--ds-placeholder': DS_TOKENS.color.placeholder,
      '--ds-border-subtle': DS_TOKENS.color.borderSubtle,
      '--ds-border-mid': DS_TOKENS.color.borderMid,
      '--ds-frame': DS_TOKENS.color.frame,
      '--ds-primary': DS_TOKENS.color.primary,
      '--text': DS_TOKENS.color.text,
      '--muted': DS_TOKENS.color.textMuted,
      '--border': DS_TOKENS.color.frame,
      '--accent': DS_TOKENS.color.primary,
    };
    for (const [name, value] of Object.entries(contrastVars)) {
      root.style.setProperty(
        name, prefs.contrast ? value : tokenVars[name]);
    }
    if (persist) {
      try {
        window.localStorage.setItem(A11Y_STORAGE_KEY, JSON.stringify(prefs));
      } catch { /* lưu cục bộ lỗi: bỏ qua, prefs vẫn áp phiên này */ }
    }
  }, [prefs, persist]);
  const toggle = (key: 'contrast' | 'reducedMotion' | 'focusHighlight') =>
    setPrefs((current) => ({ ...current, [key]: !current[key] }));
  const label = resolveLabel(c.label, props.locale);
  return (
    <div data-testid="a11y-toolbar" role="toolbar"
      aria-label={label || tr('form.a11yShortcuts')}
      style={{
        display: 'flex', gap: 8, flexWrap: 'wrap', alignItems: 'center',
      }}>
      {config.fontScale !== false ? (
        <Space.Compact>
          <Button icon={<MinusOutlined />}
            aria-label={tr('form.a11yFontSmaller')}
            title={tr('form.a11yFontSmaller')}
            disabled={prefs.fontScale <= 90}
            onClick={() => setPrefs((current) => ({
              ...current,
              fontScale: stepFontScale(current.fontScale, -1),
            }))} />
          <span aria-live="polite" style={{
            display: 'inline-flex', alignItems: 'center',
            padding: '0 12px', border: `1px solid ${DS_TOKENS.color.borderSubtle}`,
            borderLeft: 0, borderRight: 0, minHeight: 32,
          }}>
            {prefs.fontScale}%
          </span>
          <Button icon={<PlusOutlined />}
            aria-label={tr('form.a11yFontLarger')}
            title={tr('form.a11yFontLarger')}
            disabled={prefs.fontScale >= 125}
            onClick={() => setPrefs((current) => ({
              ...current,
              fontScale: stepFontScale(current.fontScale, 1),
            }))} />
        </Space.Compact>
      ) : null}
      {config.contrast !== false ? (
        <Button aria-pressed={prefs.contrast}
          type={prefs.contrast ? 'primary' : 'default'}
          onClick={() => toggle('contrast')}>
          {tr('form.a11yContrast')}
        </Button>
      ) : null}
      {config.reducedMotion !== false ? (
        <Button aria-pressed={prefs.reducedMotion}
          type={prefs.reducedMotion ? 'primary' : 'default'}
          onClick={() => toggle('reducedMotion')}>
          {tr('form.a11yReducedMotion')}
        </Button>
      ) : null}
      {config.focusHighlight !== false ? (
        <Button aria-pressed={prefs.focusHighlight}
          type={prefs.focusHighlight ? 'primary' : 'default'}
          onClick={() => toggle('focusHighlight')}>
          {tr('form.a11yFocus')}
        </Button>
      ) : null}
      {config.shortcutHelp !== false ? (
        <Button icon={<QuestionCircleOutlined />}
          onClick={() => setHelpOpen(true)}>
          {tr('form.a11yShortcuts')}
        </Button>
      ) : null}
      <Modal open={helpOpen} footer={null}
        title={tr('form.a11yShortcuts')}
        onCancel={() => setHelpOpen(false)}>
        <Typography.Paragraph>{tr('form.a11yShortcutHelp')}</Typography.Paragraph>
      </Modal>
    </div>
  );
}

// ------------------------------------------------------- documentGallery

export function DocumentGalleryField(props: {
  identity: Identity; component: FormComponent; locale: Locale;
  values: Record<string, unknown>;
  runtimeScope?: RuntimeScope;
}) {
  const c = props.component;
  const config = c.documentGallery ?? {};
  const previewType = attachmentConfig(c).previewType;
  const layout = config.layout
    ?? (previewType === 'list' || previewType === 'icon' ? 'list' : 'grid');
  const { items, loading, error } = useGalleryItems(
    props.identity, c, props.values, props.runtimeScope);
  const [keyword, setKeyword] = useState('');
  const [kind, setKind] = useState<GalleryKind | 'all'>('all');
  const [page, setPage] = useState(1);
  const [lightboxIndex, setLightboxIndex] = useState(-1);
  const [downloadError, setDownloadError] = useState('');
  const pageSize = Math.max(1, Math.min(100, config.pageSize ?? 12));
  const kinds = galleryKindsPresent(items);
  const filtered = filterGalleryItems(
    items, config.search === false ? '' : keyword,
    config.filterByType === false ? 'all' : kind,
    (ref) => fileDisplayName(ref.name));
  const paged = filtered.slice((page - 1) * pageSize, page * pageSize);
  const openDocument = c.openDocument !== false
    && config.lightbox !== false;
  const lightboxRef = lightboxIndex >= 0 ? filtered[lightboxIndex] : null;
  const download = (ref: (typeof items)[number]) => {
    setDownloadError('');
    downloadFile(props.identity, ref)
      .catch(() => setDownloadError(neutralLoadError()));
  };
  const openAt = (ref: (typeof items)[number]) => {
    if (openDocument) setLightboxIndex(filtered.indexOf(ref));
    else download(ref);
  };
  const kindOptions = [
    { value: 'all', label: tr('form.galleryAll') },
    ...(kinds.includes('image')
      ? [{ value: 'image', label: tr('form.galleryImages') }] : []),
    ...(kinds.includes('pdf')
      ? [{ value: 'pdf', label: tr('form.galleryPdfs') }] : []),
    ...(kinds.includes('file')
      ? [{ value: 'file', label: tr('form.galleryFiles') }] : []),
  ];
  return (
    <Card size="small"
      aria-label={resolveLabel(c.label, props.locale)}
      data-testid="document-gallery">
      {error || downloadError ? (
        <Alert type="error" message={error || downloadError}
          style={{ marginBottom: 8 }} />
      ) : null}
      <Space wrap style={{ marginBottom: 8 }}>
        {config.search !== false ? (
          <Input aria-label={tr('form.search')}
            placeholder={tr('form.search')} allowClear
            prefix={<SearchOutlined aria-hidden />}
            style={{ width: 280 }}
            onPressEnter={(event) => {
              setKeyword((event.target as HTMLInputElement).value);
              setPage(1);
            }}
            onChange={(event) => {
              if (!event.target.value) { setKeyword(''); setPage(1); }
            }}
          />
        ) : null}
        {config.filterByType !== false && kinds.length > 1 ? (
          <Segmented options={kindOptions} value={kind}
            aria-label={tr('form.galleryAll')}
            onChange={(value) => {
              setKind(value as GalleryKind | 'all');
              setPage(1);
            }} />
        ) : null}
      </Space>
      {loading ? (
        <div style={{
          display: 'flex', justifyContent: 'center', padding: 24,
        }}><Spin /></div>
      ) : filtered.length === 0 ? (
        <CenteredEmpty text={tr('form.noDocuments')} />
      ) : previewType === 'none' && !config.layout ? (
        <Space wrap size={[4, 4]}>
          {paged.map((ref) => (
            <Tag key={ref.fileId} style={{ margin: 0 }}>
              {fileDisplayName(ref.name)}
            </Tag>
          ))}
        </Space>
      ) : layout === 'list' ? (
        <List size="small" dataSource={paged} renderItem={(ref) => (
          <List.Item actions={[
            openDocument ? (
              <Button key="open" size="small" type="link"
                onClick={() => openAt(ref)}>
                {tr('common.open')}
              </Button>
            ) : null,
            <Button key="download" size="small" type="link"
              icon={<DownloadOutlined />}
              onClick={() => download(ref)}>
              {tr('common.download')}
            </Button>,
          ]}>
            <List.Item.Meta
              avatar={<GalleryKindIcon fileRef={ref} size={20} />}
              title={fileDisplayName(ref.name)}
              description={(
                <Space size={4} wrap>
                  <Tag>{galleryKindOf(ref.name, ref.contentType) === 'pdf'
                    ? 'PDF'
                    : galleryKindOf(ref.name, ref.contentType) === 'image'
                      ? tr('form.galleryImages') : tr('form.galleryFiles')}
                  </Tag>
                  {ref.size !== undefined ? (
                    <Typography.Text type="secondary">
                      {formatBytes(ref.size)}
                    </Typography.Text>
                  ) : null}
                </Space>
              )}
            />
          </List.Item>
        )} />
      ) : (
        <div style={{
          display: 'grid', gap: 8,
          gridTemplateColumns: 'repeat(auto-fill,minmax(140px,1fr))',
        }} data-testid="document-gallery-grid">
          {paged.map((ref) => (
            <div key={ref.fileId} className="flw-attach-card">
              <button type="button" className="flw-attach-thumb"
                style={{ background: DS_TOKENS.color.surface2 }}
                aria-label={fileDisplayName(ref.name)}
                onClick={() => openAt(ref)}>
                <GalleryPreview identity={props.identity} fileRef={ref}
                  height={clampHeight(c.height, 104)} />
              </button>
              <Typography.Text ellipsis title={fileDisplayName(ref.name)}
                style={{ display: 'block', fontSize: 12 }}>
                {fileDisplayName(ref.name)}
              </Typography.Text>
              <div className="flw-attach-card-foot">
                {ref.size !== undefined ? (
                  <Typography.Text type="secondary">
                    {formatBytes(ref.size)}
                  </Typography.Text>
                ) : <span />}
                <Button size="small" type="link"
                  icon={<DownloadOutlined />}
                  aria-label={tr('common.download')}
                  title={tr('common.download')}
                  onClick={() => download(ref)} />
              </div>
            </div>
          ))}
        </div>
      )}
      {filtered.length > pageSize ? (
        <Pagination
          current={page} pageSize={pageSize} total={filtered.length}
          showTotal={(count) => tr('form.total', [count])}
          onChange={setPage} style={{ marginTop: 8 }}
        />
      ) : null}
      <Modal open={lightboxRef !== null} footer={null}
        title={lightboxRef ? fileDisplayName(lightboxRef.name) : undefined}
        onCancel={() => setLightboxIndex(-1)} width={760}
        style={{ maxWidth: '100vw' }}>
        {lightboxRef ? (
          <Space orientation="vertical" style={{ width: '100%' }}>
            <GalleryPreview identity={props.identity} fileRef={lightboxRef}
              height={500} large />
            <div style={{
              display: 'flex', alignItems: 'center', gap: 12,
              width: '100%',
            }}>
              <Button icon={<LeftOutlined />}
                aria-label={tr('form.galleryPrevious')}
                title={tr('form.galleryPrevious')}
                disabled={filtered.length < 2}
                onClick={() => setLightboxIndex(
                  lightboxStep(lightboxIndex, filtered.length, -1))} />
              <Typography.Text type="secondary"
                style={{ flex: 1, textAlign: 'center' }}>
                {lightboxIndex + 1} / {filtered.length}
              </Typography.Text>
              <Button icon={<DownloadOutlined aria-hidden />}
                onClick={() => download(lightboxRef)}>
                {tr('common.download')}
              </Button>
              <Button icon={<RightOutlined />}
                aria-label={tr('form.galleryNext')}
                title={tr('form.galleryNext')}
                disabled={filtered.length < 2}
                onClick={() => setLightboxIndex(
                  lightboxStep(lightboxIndex, filtered.length, 1))} />
            </div>
          </Space>
        ) : null}
      </Modal>
    </Card>
  );
}
