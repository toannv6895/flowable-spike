import type {
  DocumentDefinition, DocumentFolder, DocumentItem, DocumentPermission,
} from '../../formspike/api';
import { FOLDER_MIME_TYPE, type DocSortField, type DocSortOrder }
  from '../../formspike/constants';

// Pure Work Documents logic (unit-tested): permission gating, sorting,
// size/date formatting, and defensive normalizers for the content API
// payloads (list wrappers and metadata maps vary by endpoint).

export function isFolder(item: Pick<DocumentItem, 'folder' | 'mimeType' | 'simpleType'>): boolean {
  return item.folder === true
    || item.mimeType === FOLDER_MIME_TYPE
    || item.simpleType === 'folder';
}

export type DocFileKind = 'folder' | 'pdf' | 'image' | 'file';

export function fileKind(item: DocumentItem): DocFileKind {
  if (isFolder(item)) return 'folder';
  const mime = (item.mimeType ?? '').toLowerCase();
  const name = (item.name ?? '').toLowerCase();
  if (mime === 'application/pdf' || name.endsWith('.pdf')) return 'pdf';
  if (mime.startsWith('image/') || /\.(png|jpe?g|gif|webp)$/.test(name)) {
    return 'image';
  }
  return 'file';
}

/**
 * Permission gate. When the backend sends permissions[] it is the source
 * of truth; when it omits them, readOnly alone decides (view allowed,
 * mutations blocked).
 */
export function hasPermission(
  item: Pick<DocumentItem, 'permissions' | 'readOnly'> | null | undefined,
  permission: DocumentPermission,
): boolean {
  if (!item) return false;
  if (Array.isArray(item.permissions) && item.permissions.length > 0) {
    return item.permissions.includes(permission);
  }
  return permission === 'document.view' || item.readOnly !== true;
}

export const canCreateIn = (folder: DocumentFolder | null | undefined): boolean =>
  !!folder && folder.readOnly !== true && hasPermission(folder, 'document.create');
export const canDownload = (item: DocumentItem): boolean =>
  hasPermission(item, 'document.view');
export const canEdit = (item: DocumentItem): boolean =>
  item.readOnly !== true && hasPermission(item, 'document.edit');
export const canMoveCopy = (item: DocumentItem): boolean =>
  item.special !== true && hasPermission(item, 'document.move-or-copy');
export const canDelete = (item: DocumentItem): boolean =>
  item.special !== true && item.readOnly !== true
  && hasPermission(item, 'document.delete');
export const canNewVersion = (item: DocumentItem): boolean =>
  !isFolder(item) && canEdit(item);

const SIZE_UNITS = ['B', 'KB', 'MB', 'GB', 'TB'] as const;

export function formatSize(size?: number | null): string {
  if (size === undefined || size === null || Number.isNaN(size) || size < 0) {
    return '—';
  }
  let value = size;
  let unit = 0;
  while (value >= 1024 && unit < SIZE_UNITS.length - 1) {
    value /= 1024;
    unit += 1;
  }
  const rounded = unit === 0 ? String(Math.round(value))
    : String(Math.round(value * 10) / 10).replace(/\.0$/, '');
  return `${rounded} ${SIZE_UNITS[unit]}`;
}

export function formatDocDate(value?: string | null): string {
  if (!value) return '—';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return '—';
  return date.toLocaleString('vi-VN', {
    day: '2-digit', month: '2-digit', year: 'numeric',
    hour: '2-digit', minute: '2-digit',
  });
}

export function versionLabel(item: Pick<DocumentItem, 'version'>): string | null {
  return item.version === undefined || item.version === null
    ? null : `v${item.version}`;
}

/** Folders first, then the requested field/order (stable, non-mutating). */
export function sortItems(
  items: DocumentItem[], sort: DocSortField, order: DocSortOrder,
): DocumentItem[] {
  const direction = order === 'desc' ? -1 : 1;
  return [...items].sort((a, b) => {
    const folderDelta = Number(isFolder(b)) - Number(isFolder(a));
    if (folderDelta !== 0) return folderDelta;
    const compared = sort === 'name'
      ? (a.name ?? '').localeCompare(b.name ?? '')
      : String(a.lastModified ?? '').localeCompare(String(b.lastModified ?? ''));
    return compared * direction
      || (a.name ?? '').localeCompare(b.name ?? '');
  });
}

export interface BreadcrumbEntry { id: string; name: string }

/** Breadcrumb from folder.path; falls back to Top > current folder. */
export function buildBreadcrumb(
  folder: DocumentFolder | null | undefined,
): BreadcrumbEntry[] {
  if (!folder) return [{ id: 'top', name: 'Top' }];
  const path = (folder.path ?? []).filter((entry) => entry.id && entry.name);
  if (path.length > 0) {
    return path[path.length - 1].id === folder.id
      ? path : [...path, { id: folder.id, name: folder.name }];
  }
  return folder.id === 'top'
    ? [{ id: 'top', name: folder.name || 'Top' }]
    : [{ id: 'top', name: 'Top' }, { id: folder.id, name: folder.name }];
}

// ---------- Defensive normalizers ----------

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function asString(value: unknown): string | undefined {
  return typeof value === 'string' && value !== '' ? value : undefined;
}

function asNumber(value: unknown): number | undefined {
  if (typeof value === 'number' && Number.isFinite(value)) return value;
  if (typeof value === 'string' && value.trim() !== '') {
    const parsed = Number(value);
    return Number.isFinite(parsed) ? parsed : undefined;
  }
  return undefined;
}

export function normalizeItem(raw: unknown): DocumentItem | null {
  if (!isRecord(raw)) return null;
  const id = asString(raw.id);
  if (!id) return null;
  const permissions = Array.isArray(raw.permissions)
    ? raw.permissions.filter(
      (entry): entry is DocumentPermission => typeof entry === 'string')
    : undefined;
  return {
    id,
    name: asString(raw.name) ?? id,
    mimeType: asString(raw.mimeType),
    simpleType: asString(raw.simpleType),
    size: asNumber(raw.size),
    version: asNumber(raw.version),
    parentFolderId: asString(raw.parentFolderId),
    scopeType: asString(raw.scopeType),
    definitionId: asString(raw.definitionId),
    definitionName: asString(raw.definitionName),
    createdBy: asString(raw.createdBy),
    lastModified: asString(raw.lastModified) ?? asString(raw.lastModifiedDate)
      ?? asString(raw.modifiedDate),
    readOnly: raw.readOnly === true,
    folder: raw.folder === true || asString(raw.mimeType) === FOLDER_MIME_TYPE
      || asString(raw.simpleType) === 'folder' || asString(raw.type) === 'folder',
    special: raw.special === true,
    permissions,
  };
}

function normalizeItems(raw: unknown): DocumentItem[] {
  const list = Array.isArray(raw) ? raw
    : isRecord(raw) && Array.isArray(raw.content) ? raw.content
    : isRecord(raw) && Array.isArray(raw.items) ? raw.items
    : [];
  return list
    .map(normalizeItem)
    .filter((item): item is DocumentItem => item !== null);
}

export function normalizeFolder(raw: unknown): DocumentFolder | null {
  const base = normalizeItem(raw);
  if (!base || !isRecord(raw)) return null;
  const path = Array.isArray(raw.path)
    ? raw.path
      .filter(isRecord)
      .map((entry) => ({ id: asString(entry.id) ?? '', name: asString(entry.name) ?? '' }))
      .filter((entry) => entry.id !== '')
    : undefined;
  return { ...base, folder: true, path, content: normalizeItems(raw.content) };
}

/** Versions arrive newest-first; accept a bare list or a wrapped one. */
export function normalizeVersions(raw: unknown): DocumentItem[] {
  if (isRecord(raw) && Array.isArray(raw.versions)) {
    return normalizeItems(raw.versions);
  }
  return normalizeItems(raw);
}

export function normalizeDefinitions(raw: unknown): DocumentDefinition[] {
  const list = Array.isArray(raw) ? raw
    : isRecord(raw) && Array.isArray(raw.items) ? raw.items
    : isRecord(raw) && Array.isArray(raw.content) ? raw.content
    : [];
  return list.filter(isRecord).flatMap((entry) => {
    const id = asString(entry.id) ?? asString(entry.key);
    if (!id) return [];
    const key = asString(entry.key) ?? id;
    const forms = isRecord(entry.forms) ? entry.forms : undefined;
    const slot = (name: string) => {
      const node = forms?.[name];
      const formKey = isRecord(node) ? asString(node.key) : asString(node);
      return formKey ? { key: formKey } : undefined;
    };
    const create = slot('create');
    const edit = slot('edit');
    return [{
      id, key, name: asString(entry.name) ?? key,
      version: asNumber(entry.version),
      ...(create || edit ? { forms: { create, edit } } : {}),
    }];
  });
}

export interface MetadataState {
  /** Definition key carried as metadataProperties.type, when present. */
  type?: string;
  properties: Record<string, string>;
}

const METADATA_SKIP_KEYS = new Set([
  'id', 'definitionId', 'definitionName', 'name', 'mimeType',
]);

/**
 * Metadata GET returns a map; accept {k:v}, {metadataProperties:{k:v}},
 * {attachments:[{metadataProperties}]}, or {<id>:{k:v}} shapes.
 */
export function normalizeMetadata(raw: unknown): MetadataState {
  let source: Record<string, unknown> = {};
  if (isRecord(raw)) {
    if (isRecord(raw.metadataProperties)) {
      source = raw.metadataProperties;
    } else if (Array.isArray(raw.attachments) && isRecord(raw.attachments[0])
      && isRecord(raw.attachments[0].metadataProperties)) {
      source = raw.attachments[0].metadataProperties;
    } else {
      const values = Object.values(raw);
      source = values.length === 1 && isRecord(values[0])
        && !Object.values(raw).some((v) => typeof v === 'string')
        ? values[0] : raw;
    }
  }
  const properties: Record<string, string> = {};
  let type: string | undefined;
  for (const [key, value] of Object.entries(source)) {
    if (key === 'type') {
      type = asString(value);
    } else if (!METADATA_SKIP_KEYS.has(key)
      && (typeof value === 'string' || typeof value === 'number'
        || typeof value === 'boolean')) {
      properties[key] = String(value);
    }
  }
  return { type, properties };
}

export interface MetadataRow { key: string; value: string }

export function propertiesToRows(
  properties: Record<string, string>,
): MetadataRow[] {
  return Object.entries(properties).map(([key, value]) => ({ key, value }));
}

/** Trim keys, drop blank rows, last duplicate wins. */
export function rowsToProperties(rows: MetadataRow[]): Record<string, string> {
  const properties: Record<string, string> = {};
  for (const row of rows) {
    const key = row.key.trim();
    if (key) properties[key] = row.value;
  }
  return properties;
}

// ---------- Move/copy destinations ----------

export interface DestinationOption { id: string; label: string }

/**
 * Personal/Work plus their first-level subfolders, labelled
 * "Personal / Sub". The item being moved/copied is excluded.
 */
export function destinationOptions(
  roots: DocumentItem[],
  subfoldersByRoot: Record<string, DocumentItem[]>,
  excludeId?: string,
): DestinationOption[] {
  const options: DestinationOption[] = [];
  for (const root of roots.filter(isFolder)) {
    if (root.id !== excludeId) {
      options.push({ id: root.id, label: root.name });
    }
    for (const sub of (subfoldersByRoot[root.id] ?? []).filter(isFolder)) {
      if (sub.id !== excludeId) {
        options.push({ id: sub.id, label: `${root.name} / ${sub.name}` });
      }
    }
  }
  return options;
}

/**
 * Metadata form for a definition: the create form when the type is first
 * attached, the edit form when editing saved metadata; each slot falls
 * back to the other (observed models often carry only one slot).
 */
export function metadataFormKey(
  definition: DocumentDefinition | undefined,
  mode: 'create' | 'edit',
): string | undefined {
  if (!definition?.forms) return undefined;
  const primary = mode === 'create'
    ? definition.forms.create?.key : definition.forms.edit?.key;
  const fallback = mode === 'create'
    ? definition.forms.edit?.key : definition.forms.create?.key;
  return primary ?? fallback;
}

/**
 * Form values -> metadataProperties strings (observed contract stores
 * strings). Blanks drop out; arrays/objects JSON-encode.
 */
export function valuesToProperties(
  values: Record<string, unknown>,
): Record<string, string> {
  const properties: Record<string, string> = {};
  for (const [key, value] of Object.entries(values)) {
    if (value === undefined || value === null || value === '') continue;
    properties[key] = typeof value === 'string' ? value
      : typeof value === 'number' || typeof value === 'boolean'
        ? String(value)
        : JSON.stringify(value);
  }
  return properties;
}
