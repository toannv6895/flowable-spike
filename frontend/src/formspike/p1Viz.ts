import {
  ChatMessage, ChatParticipant, ChatThreadConfig, ChartPoint, FormComponent,
  Locale, MiniChartConfig, OrgChartNode, PresenceState, resolveLabel,
} from './schema';

// P1 cụm C viz/collab/a11y: logic thuần cho miniChart/orgChart/
// chatThread/a11yToolbar + lọc documentGallery. Schema riêng là nguồn
// sự thật; adapter antd (components/elements/P1VizField, lazy-load)
// chỉ render. Không import React/antd ở đây để unit test nhanh.

export const P1C_ELEMENT_TYPES = [
  'miniChart', 'orgChart', 'chatThread', 'a11yToolbar',
] as const;
export type P1CElementType = (typeof P1C_ELEMENT_TYPES)[number];

export function isP1CElementType(type: string): type is P1CElementType {
  return (P1C_ELEMENT_TYPES as readonly string[]).includes(type);
}

/** Display cụm C (không payload; variable nếu có chỉ đọc). */
export function isP1CDisplayType(type: string): boolean {
  return type === 'miniChart' || type === 'orgChart'
    || type === 'a11yToolbar';
}

// ------------------------------------------------------------- miniChart

export interface MiniPoint { label: string; value: number }

/** Điểm vẽ: biến tham chiếu (số / mảng số / mảng {label,value}) thắng
 *  points tĩnh; dữ liệu xấu bị loại, không bịa số. */
export function miniChartPoints(
  component: FormComponent, variableValue: unknown, locale: Locale,
): MiniPoint[] {
  const fromVariable = pointsFromUnknown(variableValue, locale);
  if (fromVariable.length > 0) return fromVariable;
  return (component.miniChart?.points ?? [])
    .filter((point) => Number.isFinite(point.value))
    .map((point) => ({
      label: resolveLabel(point.label, locale), value: point.value,
    }));
}

function pointsFromUnknown(value: unknown, locale: Locale): MiniPoint[] {
  if (typeof value === 'number' && Number.isFinite(value)) {
    return [{ label: '', value }];
  }
  if (!Array.isArray(value)) return [];
  const out: MiniPoint[] = [];
  value.forEach((item, index) => {
    if (typeof item === 'number' && Number.isFinite(item)) {
      out.push({ label: String(index + 1), value: item });
    } else if (item && typeof item === 'object') {
      const record = item as Record<string, unknown>;
      const num = typeof record.value === 'number' ? record.value
        : typeof record.value === 'string' ? Number(record.value) : NaN;
      if (Number.isFinite(num)) {
        const rawLabel = record.label as ChartPoint['label'] | undefined;
        out.push({
          label: rawLabel === undefined ? String(index + 1)
            : resolveLabel(rawLabel, locale),
          value: num,
        });
      }
    }
  });
  return out;
}

export function chartBounds(
  points: MiniPoint[], config: MiniChartConfig | undefined,
): { min: number; max: number } {
  const values = points.map((point) => point.value);
  let min = Number.isFinite(config?.min) ? (config!.min as number)
    : Math.min(0, ...values);
  let max = Number.isFinite(config?.max) ? (config!.max as number)
    : Math.max(0, ...values);
  if (max <= min) max = min + 1;
  return { min, max };
}

/** Tỉ lệ gauge 0..1 đã kẹp trong [min,max]. */
export function gaugeFraction(
  value: number, min: number, max: number,
): number {
  if (!Number.isFinite(value) || max <= min) return 0;
  return Math.max(0, Math.min(1, (value - min) / (max - min)));
}

/** Polyline sparkline trong hộp width×height (padding đều). */
export function sparklinePolyline(
  points: MiniPoint[], width: number, height: number, padding = 6,
): string {
  if (points.length === 0) return '';
  const values = points.map((point) => point.value);
  const min = Math.min(...values);
  const max = Math.max(...values);
  const range = max - min || 1;
  const innerW = Math.max(1, width - padding * 2);
  const innerH = Math.max(1, height - padding * 2);
  return points.map((point, index) => {
    const x = points.length === 1
      ? width / 2 : padding + (index / (points.length - 1)) * innerW;
    const y = padding + (1 - (point.value - min) / range) * innerH;
    return `${round2(x)},${round2(y)}`;
  }).join(' ');
}

function round2(value: number): number {
  return Math.round(value * 100) / 100;
}

export interface HeatCell extends MiniPoint { intensity: number }

/** Ô heatmap: intensity 0..1 theo min/max của tập (âm vẫn đúng thang). */
export function heatmapCells(points: MiniPoint[]): HeatCell[] {
  if (points.length === 0) return [];
  const values = points.map((point) => point.value);
  const min = Math.min(...values);
  const max = Math.max(...values);
  const range = max - min || 1;
  return points.map((point) => ({
    ...point, intensity: round2((point.value - min) / range),
  }));
}

export interface FunnelRow extends MiniPoint {
  /** Bề rộng thanh % so với bước đầu (kẹp 4..100 để còn nhìn thấy). */
  widthPercent: number;
  /** % so với bước trước; bước đầu = 100, bước trước 0 = null. */
  conversionPercent: number | null;
}

export function funnelRows(points: MiniPoint[]): FunnelRow[] {
  const first = points[0]?.value ?? 0;
  return points.map((point, index) => ({
    ...point,
    widthPercent: first > 0
      ? Math.max(4, Math.min(100,
        Math.round((point.value / first) * 1000) / 10))
      : 4,
    conversionPercent: index === 0 ? 100
      : points[index - 1].value > 0
        ? Math.round((point.value / points[index - 1].value) * 1000) / 10
        : null,
  }));
}

export function formatMiniValue(
  value: number, unit: string | undefined, locale: Locale,
): string {
  const text = value.toLocaleString(locale === 'vi' ? 'vi-VN' : 'en-US', {
    maximumFractionDigits: 2,
  });
  return unit ? `${text} ${unit}` : text;
}

// -------------------------------------------------------------- orgChart

export interface OrgTreeNode {
  node: OrgChartNode;
  depth: number;
  children: OrgTreeNode[];
}

/**
 * Dựng cây tổ chức từ nodes phẳng: mồ côi (cha không tồn tại) thành
 * gốc, vòng lặp bị cắt (node đã thăm không gắn lại), id trùng giữ
 * node đầu. Dữ liệu xấu không treo renderer.
 */
export function orgTree(nodes: OrgChartNode[] | undefined): OrgTreeNode[] {
  const byId = new Map<string, OrgChartNode>();
  for (const node of nodes ?? []) {
    if (node.id && !byId.has(node.id)) byId.set(node.id, node);
  }
  const childrenOf = new Map<string, OrgChartNode[]>();
  const roots: OrgChartNode[] = [];
  for (const node of byId.values()) {
    const parent = node.parentId && node.parentId !== node.id
      ? byId.get(node.parentId) : undefined;
    if (parent) {
      const list = childrenOf.get(parent.id) ?? [];
      list.push(node);
      childrenOf.set(parent.id, list);
    } else {
      roots.push(node);
    }
  }
  const seen = new Set<string>();
  const build = (node: OrgChartNode, depth: number): OrgTreeNode | null => {
    if (seen.has(node.id)) return null;
    seen.add(node.id);
    const children = (childrenOf.get(node.id) ?? [])
      .map((child) => build(child, depth + 1))
      .filter((child): child is OrgTreeNode => child !== null);
    return { node, depth, children };
  };
  const out = roots
    .map((node) => build(node, 0))
    .filter((node): node is OrgTreeNode => node !== null);
  // Node trong chu trình cha không tới được từ gốc: đưa lên gốc.
  for (const node of byId.values()) {
    if (!seen.has(node.id)) {
      const built = build(node, 0);
      if (built) out.push(built);
    }
  }
  return out;
}

export function orgNodesFromUnknown(value: unknown): OrgChartNode[] {
  if (!Array.isArray(value)) return [];
  const out: OrgChartNode[] = [];
  for (const item of value) {
    if (!item || typeof item !== 'object') continue;
    const record = item as Record<string, unknown>;
    if (typeof record.id !== 'string' || !record.id) continue;
    const name = record.name;
    if (typeof name !== 'string'
      && !(name && typeof name === 'object')) continue;
    out.push({
      id: record.id,
      name: name as OrgChartNode['name'],
      title: record.title as OrgChartNode['title'],
      parentId: typeof record.parentId === 'string'
        ? record.parentId : undefined,
      presence: isPresence(record.presence) ? record.presence : undefined,
    });
  }
  return out;
}

export function isPresence(value: unknown): value is PresenceState {
  return value === 'online' || value === 'away' || value === 'offline';
}

/** Chữ cái đầu cho avatar (tối đa 2), từ tên hiển thị. */
export function initialsOf(name: string): string {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return '?';
  const first = parts[0][0] ?? '';
  const last = parts.length > 1 ? parts[parts.length - 1][0] ?? '' : '';
  return (first + last).toUpperCase();
}

// ------------------------------------------------------------ chatThread

export const CHAT_MAX_MESSAGES_CAP = 1000;
export const CHAT_MAX_LENGTH_CAP = 4000;

export function chatMaxMessages(config: ChatThreadConfig | undefined): number {
  const raw = config?.maxMessages;
  return typeof raw === 'number' && Number.isFinite(raw) && raw > 0
    ? Math.min(CHAT_MAX_MESSAGES_CAP, Math.floor(raw))
    : 200;
}

export function chatMaxLength(config: ChatThreadConfig | undefined): number {
  const raw = config?.maxLength;
  return typeof raw === 'number' && Number.isFinite(raw) && raw > 0
    ? Math.min(CHAT_MAX_LENGTH_CAP, Math.floor(raw))
    : 1000;
}

/** Chuẩn hoá mảng tin nhắn từ giá trị biến; mục xấu bị loại. */
export function normalizeChatMessages(value: unknown): ChatMessage[] {
  if (!Array.isArray(value)) return [];
  const out: ChatMessage[] = [];
  const seen = new Set<string>();
  for (const item of value) {
    if (!item || typeof item !== 'object' || Array.isArray(item)) continue;
    const record = item as Record<string, unknown>;
    const id = typeof record.id === 'string' ? record.id : '';
    const authorId = typeof record.authorId === 'string'
      ? record.authorId : '';
    const text = typeof record.text === 'string' ? record.text.trim() : '';
    const at = typeof record.at === 'string' ? record.at : '';
    if (!id || !authorId || !text || !at || seen.has(id)) continue;
    if (Number.isNaN(Date.parse(at))) continue;
    seen.add(id);
    const mentions = Array.isArray(record.mentions)
      ? [...new Set(record.mentions.filter(
        (mention): mention is string => typeof mention === 'string'
          && mention.length > 0))]
      : undefined;
    out.push({
      id, authorId, text, at,
      authorName: typeof record.authorName === 'string'
        ? record.authorName : undefined,
      mentions: mentions?.length ? mentions : undefined,
    });
  }
  return out;
}

/** Lỗi hình dạng giá trị chat (null = hợp lệ); rỗng là hợp lệ. */
export function validateChatValue(
  value: unknown, config: ChatThreadConfig | undefined,
): 'shape' | 'tooMany' | 'tooLong' | 'mention' | null {
  if (value === null || value === undefined || value === '') return null;
  if (!Array.isArray(value)) return 'shape';
  if (value.length > chatMaxMessages(config)) return 'tooMany';
  const normalized = normalizeChatMessages(value);
  if (normalized.length !== value.length) return 'shape';
  const maxLength = chatMaxLength(config);
  if (normalized.some((message) => message.text.length > maxLength)) {
    return 'tooLong';
  }
  const participants = config?.participants ?? [];
  if (participants.length > 0) {
    const ids = new Set(participants.map((participant) => participant.id));
    if (normalized.some((message) => (message.mentions ?? [])
      .some((mention) => !ids.has(mention)))) {
      return 'mention';
    }
  }
  return null;
}

/** Nhắc tên trong text: @Tên hiển thị (khớp dài nhất trước). */
export function parseMentions(
  text: string, participants: ChatParticipant[], locale: Locale,
): string[] {
  const found: string[] = [];
  const sorted = [...participants].sort((a, b) =>
    resolveLabel(b.name, locale).length
    - resolveLabel(a.name, locale).length);
  for (const participant of sorted) {
    const name = resolveLabel(participant.name, locale);
    if (name && text.includes(`@${name}`)
      && !found.includes(participant.id)) {
      found.push(participant.id);
    }
  }
  return found;
}

/** Thêm tin nhắn cuối mảng (append-only), cắt theo trần cấu hình. */
export function appendChatMessage(
  messages: ChatMessage[], message: ChatMessage,
  config: ChatThreadConfig | undefined,
): ChatMessage[] {
  const next = [...normalizeChatMessages(messages), message];
  const max = chatMaxMessages(config);
  return next.length > max ? next.slice(next.length - max) : next;
}

// ----------------------------------------------------------- a11yToolbar

export interface A11yPrefs {
  /** 100 = mặc định; các mức 90/100/110/125. */
  fontScale: number;
  contrast: boolean;
  reducedMotion: boolean;
  focusHighlight: boolean;
}

export const A11Y_FONT_SCALES = [90, 100, 110, 125] as const;
export const A11Y_STORAGE_KEY = 'flw-a11y-toolbar';
export const A11Y_DEFAULT_PREFS: A11yPrefs = {
  fontScale: 100, contrast: false, reducedMotion: false,
  focusHighlight: false,
};

export function normalizeA11yPrefs(value: unknown): A11yPrefs {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    return { ...A11Y_DEFAULT_PREFS };
  }
  const record = value as Record<string, unknown>;
  const fontScale = (A11Y_FONT_SCALES as readonly number[])
    .includes(record.fontScale as number)
    ? (record.fontScale as number) : 100;
  return {
    fontScale,
    contrast: record.contrast === true,
    reducedMotion: record.reducedMotion === true,
    focusHighlight: record.focusHighlight === true,
  };
}

/** Mức cỡ chữ kế tiếp (direction +1/-1), kẹp hai đầu. */
export function stepFontScale(current: number, direction: 1 | -1): number {
  const index = (A11Y_FONT_SCALES as readonly number[]).indexOf(current);
  const at = index === -1 ? 1 : index;
  const next = Math.max(0, Math.min(
    A11Y_FONT_SCALES.length - 1, at + direction));
  return A11Y_FONT_SCALES[next];
}

/** Thuộc tính documentElement áp từ prefs (runtime gán/xoá theo map). */
export function a11yDocumentAttrs(
  prefs: A11yPrefs,
): Record<string, string | null> {
  return {
    'data-a11y-font-scale': prefs.fontScale !== 100
      ? String(prefs.fontScale) : null,
    'data-a11y-contrast': prefs.contrast ? 'high' : null,
    'data-a11y-motion': prefs.reducedMotion ? 'reduced' : null,
    'data-a11y-focus': prefs.focusHighlight ? 'strong' : null,
  };
}

// ------------------------------------------------------- documentGallery

export type GalleryKind = 'image' | 'pdf' | 'file';

export function galleryKindOf(
  name: string | undefined, mimeType: string | undefined,
): GalleryKind {
  const mime = (mimeType ?? '').toLowerCase();
  const lower = (name ?? '').toLowerCase();
  if (mime === 'application/pdf' || lower.endsWith('.pdf')) return 'pdf';
  if (mime.startsWith('image/')
    || /\.(png|jpe?g|gif|webp|svg|bmp|avif)$/.test(lower)) {
    return 'image';
  }
  return 'file';
}

export interface GalleryFilterable {
  name?: string;
  contentType?: string;
  definitionKey?: string;
}

/** Lọc gallery theo từ khoá (tên) + loại; kind 'all' = mọi loại. */
export function filterGalleryItems<T extends GalleryFilterable>(
  items: T[], keyword: string, kind: GalleryKind | 'all',
  displayName: (item: T) => string,
): T[] {
  const needle = keyword.trim().toLowerCase();
  return items.filter((item) => {
    if (kind !== 'all'
      && galleryKindOf(item.name, item.contentType) !== kind) {
      return false;
    }
    return !needle
      || displayName(item).toLowerCase().includes(needle);
  });
}

/** Các loại thật có trong tập (để hiện chip lọc, không chip rỗng). */
export function galleryKindsPresent<T extends GalleryFilterable>(
  items: T[],
): GalleryKind[] {
  const present = new Set(items.map(
    (item) => galleryKindOf(item.name, item.contentType)));
  return (['image', 'pdf', 'file'] as GalleryKind[])
    .filter((kind) => present.has(kind));
}

/** Chỉ số lightbox kế tiếp vòng tròn; -1 khi danh sách rỗng. */
export function lightboxStep(
  index: number, length: number, direction: 1 | -1,
): number {
  if (length <= 0) return -1;
  return ((index + direction) % length + length) % length;
}
