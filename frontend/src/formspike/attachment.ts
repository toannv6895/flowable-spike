import { t as tr } from '../i18n';
import {
  AttachmentAllowDelete, AttachmentPreviewType, ContentQuery,
  FormComponent, GalleryScopeType, Locale, resolveLabel,
} from './schema';
import { mimeMatchesExtension } from './media';

// DOC-06 attachment logic, pure (no React/antd): config parsing with the
// same defaults as the backend AttachmentConfig, value <-> reference
// conversion, client validation, delete policy, gallery query resolving.

export interface AttachmentConfig {
  multiple: boolean;
  minFiles: number;
  /** null = unlimited (only possible when multiple). */
  maxFiles: number | null;
  validExtensions: string[];
  maxSize?: number;
  previewType: AttachmentPreviewType;
  autoupload: boolean;
  allowDelete: AttachmentAllowDelete;
  hasContentModel: boolean;
  requireContentModel: boolean;
  allowedContentModels: string[];
}

export interface AttachmentRef {
  fileId: string;
  id?: string;
  name?: string;
  size?: number;
  contentType?: string;
  value?: string;
  url?: string;
  definitionId?: string;
  definitionKey?: string;
  metadataProperties?: Record<string, string>;
  /** true once a successful submit referenced the file (server flag);
   *  undefined = unknown (initial value), false = fresh upload. */
  submitted?: boolean;
  /** autoupload=false: staged locally, uploaded on submit. */
  pending?: boolean;
  localId?: string;
  /** DOC-08 rendition fields when the value/upload carries them. */
  thumbnailUrl?: string | null;
  previewUrl?: string | null;
}

const PREVIEW_TYPES = new Set(['none', 'icon', 'thumbnail', 'list', 'gallery']);
const DELETE_POLICIES = new Set(['newOnly', 'all', 'none']);
export const ATTACHMENT_MAX_SIZE_CAP = 10 * 1024 * 1024;

export function normalizeExtension(entry: unknown): string | null {
  if (typeof entry !== 'string') return null;
  const value = entry.trim().toLowerCase().replace(/^\./, '');
  return /^[a-z0-9]{1,16}$/.test(value) ? value : null;
}

export function extensionOf(fileName: string | undefined): string | null {
  if (!fileName) return null;
  const dot = fileName.lastIndexOf('.');
  if (dot <= 0 || dot === fileName.length - 1) return null;
  return normalizeExtension(fileName.slice(dot + 1));
}

function extensionsFromAccept(accept: string | undefined): string[] {
  if (!accept) return [];
  const mimeExt: Record<string, string> = {
    'application/pdf': 'pdf', 'image/png': 'png', 'image/jpeg': 'jpeg',
    'image/gif': 'gif', 'text/plain': 'txt', 'text/csv': 'csv',
  };
  const result: string[] = [];
  for (const token of accept.split(',')) {
    const trimmed = token.trim().toLowerCase();
    const ext = trimmed.startsWith('.')
      ? normalizeExtension(trimmed) : mimeExt[trimmed];
    if (ext && !result.includes(ext)) result.push(ext);
  }
  return result;
}

export function attachmentConfig(c: FormComponent): AttachmentConfig {
  const multiple = c.multiple === true;
  let maxFiles: number | null = typeof c.maxFiles === 'number'
    && Number.isFinite(c.maxFiles) && c.maxFiles > 0
    ? Math.floor(c.maxFiles) : null;
  if (maxFiles === null && !multiple) maxFiles = 1;
  const declared = (c.validExtensions ?? [])
    .map(normalizeExtension)
    .filter((ext): ext is string => ext !== null);
  const validExtensions = declared.length > 0
    ? [...new Set(declared)] : extensionsFromAccept(c.accept);
  const requireContentModel = c.requireContentModel === true;
  const allowedContentModels = (c.allowedContentModels ?? [])
    .filter((key) => typeof key === 'string' && key.trim() !== '')
    .map((key) => key.trim());
  return {
    multiple,
    minFiles: typeof c.minFiles === 'number' && Number.isFinite(c.minFiles)
      ? Math.max(0, Math.floor(c.minFiles)) : 0,
    maxFiles,
    validExtensions,
    maxSize: typeof c.maxSize === 'number' && c.maxSize > 0
      ? c.maxSize : undefined,
    previewType: c.previewType && PREVIEW_TYPES.has(c.previewType)
      ? c.previewType : 'thumbnail',
    autoupload: c.autoupload !== false,
    allowDelete: c.allowDelete === true ? 'all'
      : c.allowDelete === false ? 'none'
        : typeof c.allowDelete === 'string'
          && DELETE_POLICIES.has(c.allowDelete)
          ? c.allowDelete : 'newOnly',
    hasContentModel: c.hasContentModel === true || requireContentModel
      || allowedContentModels.length > 0,
    requireContentModel,
    allowedContentModels,
  };
}

/** Effective minimum honouring required. */
export function effectiveMinFiles(
  config: AttachmentConfig, required: boolean,
): number {
  return Math.max(config.minFiles, required ? 1 : 0);
}

/** HTML accept attribute from config (extensions win over legacy). */
export function acceptAttribute(c: FormComponent): string | undefined {
  const config = attachmentConfig(c);
  if (config.validExtensions.length > 0) {
    return config.validExtensions.map((ext) => `.${ext}`).join(',');
  }
  return c.accept || undefined;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function asString(value: unknown): string | undefined {
  return typeof value === 'string' && value !== '' ? value : undefined;
}

/** One stored value entry (string id / reference object / pending) -> ref. */
export function toAttachmentRef(value: unknown): AttachmentRef | null {
  if (typeof value === 'string' && value.trim() !== '') {
    return { fileId: value.trim(), id: value.trim(), value: value.trim() };
  }
  if (!isRecord(value)) return null;
  const pending = value.pending === true;
  const fileId = asString(value.fileId) ?? asString(value.id)
    ?? asString(value.value) ?? '';
  if (!fileId && !pending) return null;
  const metadata = isRecord(value.metadataProperties)
    ? Object.fromEntries(Object.entries(value.metadataProperties)
      .filter(([, v]) => typeof v === 'string')) as Record<string, string>
    : undefined;
  return {
    fileId,
    id: asString(value.id) ?? (fileId || undefined),
    name: asString(value.name),
    size: typeof value.size === 'number' ? value.size : undefined,
    contentType: asString(value.contentType) ?? asString(value.mimeType),
    value: asString(value.value) ?? (fileId || undefined),
    url: asString(value.url) ?? asString(value.downloadUrl),
    definitionId: asString(value.definitionId),
    definitionKey: asString(value.definitionKey),
    ...(metadata && Object.keys(metadata).length > 0
      ? { metadataProperties: metadata } : {}),
    ...(typeof value.submitted === 'boolean'
      ? { submitted: value.submitted } : {}),
    ...(pending ? { pending: true, localId: asString(value.localId) } : {}),
    ...(value.thumbnailUrl === null || asString(value.thumbnailUrl)
      ? { thumbnailUrl: asString(value.thumbnailUrl) ?? null } : {}),
    ...(value.previewUrl === null || asString(value.previewUrl)
      ? { previewUrl: asString(value.previewUrl) ?? null } : {}),
  };
}

/** Form value (single object / string / array) -> reference list. */
export function attachmentRefs(value: unknown): AttachmentRef[] {
  const list = Array.isArray(value) ? value
    : value === null || value === undefined || value === '' ? [] : [value];
  return list.flatMap((item) => {
    const ref = toAttachmentRef(item);
    return ref ? [ref] : [];
  });
}

/** Reference list -> form value: array for multiple, object/undefined
 *  for single (legacy shape kept). */
export function attachmentValue(
  refs: AttachmentRef[], multiple: boolean,
): unknown {
  if (multiple) return refs;
  return refs[0];
}

/** Contract reference for submit: pending/local fields stripped. */
export function submitRef(ref: AttachmentRef): Record<string, unknown> {
  return {
    fileId: ref.fileId,
    id: ref.id ?? ref.fileId,
    ...(ref.name ? { name: ref.name } : {}),
    ...(ref.size !== undefined ? { size: ref.size } : {}),
    ...(ref.contentType ? { contentType: ref.contentType } : {}),
    value: ref.value ?? ref.fileId,
    url: ref.url ?? `/api/forms/files/${encodeURIComponent(ref.fileId)}`,
    ...(ref.definitionId ? { definitionId: ref.definitionId } : {}),
    ...(ref.definitionKey ? { definitionKey: ref.definitionKey } : {}),
  };
}

/** Payload value for a file field: sanitized refs, pending dropped. */
export function attachmentPayload(
  c: FormComponent, value: unknown,
): unknown {
  const config = attachmentConfig(c);
  const refs = attachmentRefs(value)
    .filter((ref) => !ref.pending && ref.fileId !== '')
    .map(submitRef);
  return config.multiple ? refs : refs[0];
}

export function canDeleteAttachment(
  config: AttachmentConfig, ref: AttachmentRef,
): boolean {
  if (ref.pending) return true;
  if (config.allowDelete === 'none') return false;
  if (config.allowDelete === 'all') return true;
  // newOnly: only a known-fresh (not yet submitted) file.
  return ref.submitted === false;
}

const MSG = {
  vi: {
    tooFew: (label: string, min: number) =>
      tr('form.atLeastFilesRequired', [label, min]),
    tooMany: (label: string, max: number) =>
      tr('form.atMostFiles', [label, max]),
    ext: (label: string, name: string, exts: string) =>
      tr('form.fileIsTheWrongType', [label, name, exts]),
    empty: (label: string, name: string) =>
      tr('form.fileIsEmpty', [label, name]),
    size: (label: string, name: string, max: string) =>
      tr('form.fileExceeds', [label, name, max]),
    modelRequired: (label: string, name: string) =>
      tr('form.fileHasNoDocumentTypeSelected', [label, name]),
    modelNotAllowed: (label: string, name: string) =>
      tr('form.documentTypeOfFileIsNotAllowed', [label, name]),
  },
  en: {
    tooFew: (label: string, min: number) =>
      `${label}: at least ${min} file(s) required.`,
    tooMany: (label: string, max: number) =>
      `${label}: at most ${max} file(s) allowed.`,
    ext: (label: string, name: string, exts: string) =>
      `${label}: file ${name} has a disallowed type (${exts}).`,
    empty: (label: string, name: string) =>
      `${label}: file ${name} is empty.`,
    size: (label: string, name: string, max: string) =>
      `${label}: file ${name} exceeds ${max}.`,
    modelRequired: (label: string, name: string) =>
      `${label}: file ${name} has no document type.`,
    modelNotAllowed: (label: string, name: string) =>
      `${label}: document type of file ${name} is not allowed.`,
  },
} as const;

export function formatBytes(size: number): string {
  if (size < 1024) return `${size} B`;
  if (size < 1024 * 1024) return `${Math.round(size / 102.4) / 10} KB`;
  return `${Math.round(size / (1024 * 102.4)) / 10} MB`;
}

/** Candidate check before upload/stage; null = accepted. */
export function checkAttachmentCandidate(
  c: FormComponent,
  candidate: { name: string; size: number; type?: string },
  locale: Locale = 'vi',
): string | null {
  const config = attachmentConfig(c);
  const label = resolveLabel(c.label, locale) || c.variable || c.id;
  const msg = MSG[locale];
  if (!(candidate.size > 0)) {
    return msg.empty(label, candidate.name);
  }
  const ext = extensionOf(candidate.name);
  if (!mimeMatchesExtension(ext, candidate.type)) {
    return msg.ext(label, candidate.name,
      config.validExtensions.map((e) => `.${e}`).join(', ')
        || (ext ? `.${ext}` : ''));
  }
  if (config.validExtensions.length > 0) {
    if (!ext || !config.validExtensions.includes(ext)) {
      return msg.ext(label, candidate.name,
        config.validExtensions.map((e) => `.${e}`).join(', '));
    }
  }
  const cap = Math.min(config.maxSize ?? ATTACHMENT_MAX_SIZE_CAP,
    ATTACHMENT_MAX_SIZE_CAP);
  if (candidate.size > cap) {
    return msg.size(label, candidate.name, formatBytes(cap));
  }
  return null;
}

/**
 * Client validation of a file field value: count min/max (required
 * raises the minimum to 1), extension, size, content-model rules.
 * Pending (autoupload=false) files count and are checked by name/size.
 */
export function validateAttachmentValue(
  c: FormComponent,
  value: unknown,
  locale: Locale = 'vi',
  required = Boolean(c.required),
): string[] {
  const config = attachmentConfig(c);
  const label = resolveLabel(c.label, locale) || c.variable || c.id;
  const msg = MSG[locale];
  const refs = attachmentRefs(value);
  const errors: string[] = [];
  const min = effectiveMinFiles(config, required);
  if (refs.length < min) errors.push(msg.tooFew(label, min));
  if (config.maxFiles !== null && refs.length > config.maxFiles) {
    errors.push(msg.tooMany(label, config.maxFiles));
  }
  for (const ref of refs) {
    const name = ref.name ?? ref.fileId;
    if (name) {
      const candidateError = checkAttachmentCandidate(
        c, { name, size: ref.size ?? 1, type: ref.contentType }, locale);
      if (candidateError) errors.push(candidateError);
    }
    if (config.requireContentModel
      && !ref.definitionKey && !ref.definitionId) {
      errors.push(msg.modelRequired(label, name || ref.fileId));
    } else if (config.allowedContentModels.length > 0 && ref.definitionKey
      && !config.allowedContentModels.includes(ref.definitionKey)) {
      errors.push(msg.modelNotAllowed(label, name || ref.fileId));
    }
  }
  return [...new Set(errors)];
}

/** Builder extensions text ("pdf, .png") <-> validExtensions[]. */
export function parseExtensionsInput(text: string): string[] {
  return [...new Set(text.split(/[,\s]+/)
    .map(normalizeExtension)
    .filter((ext): ext is string => ext !== null))];
}

export interface RuntimeScope {
  taskId?: string;
  caseInstanceId?: string;
  processInstanceId?: string;
  userId?: string;
}

/** Runtime scope from a submit URL + initial variables. */
export function runtimeScopeFrom(
  submitUrl: string | undefined,
  values: Record<string, unknown> = {},
  userId?: string,
): RuntimeScope {
  const scope: RuntimeScope = { userId };
  const path = (submitUrl ?? '').split('?')[0];
  const task = /\/api\/forms\/tasks\/([^/]+)/.exec(path);
  const caseInstance = /\/api\/forms\/case-instances\/([^/]+)/.exec(path);
  const processInstance = /\/api\/forms\/process-instances\/([^/]+)/.exec(path);
  if (task) scope.taskId = decodeURIComponent(task[1]);
  if (caseInstance) scope.caseInstanceId = decodeURIComponent(caseInstance[1]);
  if (processInstance) {
    scope.processInstanceId = decodeURIComponent(processInstance[1]);
  }
  const fromValues = (key: string) => typeof values[key] === 'string'
    && values[key] !== '' ? values[key] as string : undefined;
  scope.taskId = scope.taskId ?? fromValues('taskId');
  scope.caseInstanceId = scope.caseInstanceId
    ?? fromValues('caseInstanceId');
  scope.processInstanceId = scope.processInstanceId
    ?? fromValues('processInstanceId');
  return scope;
}

function scopeIdFor(type: GalleryScopeType, runtime: RuntimeScope): string | undefined {
  switch (type) {
    case 'task': return runtime.taskId;
    case 'cmmn': return runtime.caseInstanceId;
    case 'bpmn': return runtime.processInstanceId;
    case 'user': return runtime.userId;
    default: return undefined;
  }
}

/**
 * Resolve a gallery contentQuery against runtime scope + form values:
 * scopeId empty -> runtime id for the scope type; {{var}} template or a
 * bare variable name -> form value; literal id kept. When no scopeType
 * is configured but a runtime scope exists, scope to it (task > case >
 * process) so the gallery shows the current item's documents.
 */
export function resolveGalleryQuery(
  query: ContentQuery | undefined,
  runtime: RuntimeScope,
  values: Record<string, unknown> = {},
): ContentQuery {
  const q: ContentQuery = { ...(query ?? {}) };
  let scopeType = q.scopeType;
  if (!scopeType) {
    scopeType = runtime.taskId ? 'task'
      : runtime.caseInstanceId ? 'cmmn'
        : runtime.processInstanceId ? 'bpmn' : undefined;
  }
  let scopeId = q.scopeId?.trim() || undefined;
  if (scopeId) {
    const template = /^\{\{\s*([\w.$]+)\s*\}\}$/.exec(scopeId);
    const variable = template?.[1] ?? (scopeId in values ? scopeId : undefined);
    if (variable) {
      const raw = values[variable];
      scopeId = typeof raw === 'string' && raw !== '' ? raw : undefined;
    }
  }
  if (!scopeId && scopeType) scopeId = scopeIdFor(scopeType, runtime);
  return {
    ...(scopeType ? { scopeType } : {}),
    ...(scopeId ? { scopeId } : {}),
    ...(q.definitionKeys?.length
      ? { definitionKeys: q.definitionKeys } : {}),
    ...(q.nameLike?.trim() ? { nameLike: q.nameLike.trim() } : {}),
    ...(q.mimeType?.trim() ? { mimeType: q.mimeType.trim() } : {}),
  };
}

export function hasContentQuery(c: FormComponent): boolean {
  const q = c.contentQuery;
  return Boolean(q && (q.scopeType || q.scopeId?.trim()
    || q.definitionKeys?.length || q.nameLike?.trim() || q.mimeType?.trim()));
}
