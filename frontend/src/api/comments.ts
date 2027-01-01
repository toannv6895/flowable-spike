import { fetchWithTimeout } from './http';
// Client bình luận cộng tác (/api/comments). Contract thật
// (CommentController/ApiPaths): body (không phải message), PATCH sửa,
// DELETE ?expectedVersion=, reactions trả {commentId,reactions},
// tải tệp /attachments/{id}/content, SSE /events. Chuẩn hoá chịu lệch:
// nhận cả mảng trần lẫn {items|comments|content}, tên trường thay
// thế (userId/authorId, message/body, time/createdAt...), reactions
// dạng mảng hoặc map. Lỗi đi qua requestJson/describeError nên UI
// chỉ hiện câu sạch, không mã lỗi/UUID thô.
import type { Identity } from './types';
import { identityHeaders, requestJson } from '../formspike/api';
import { apiErrorFallback } from './errorSanitize';
import { t } from '../i18n';

export type CommentScopeType = 'TASK' | 'CASE' | 'PROCESS';

export interface CommentReaction {
  emoji: string;
  count: number;
  reactedByMe: boolean;
}

export interface CommentAttachment {
  id: string;
  name: string;
  size?: number;
  contentType?: string;
}

export interface CollabComment {
  id: string;
  scopeType?: string;
  scopeId?: string;
  parentId: string | null;
  authorId: string;
  authorName: string;
  /** Text thuần (backend trích từ bodyHtml khi có định dạng). */
  message: string;
  /** HTML đã sanitize phía backend; null/thiếu = plain text cũ. */
  bodyHtml?: string | null;
  mentions: string[];
  reactions: CommentReaction[];
  attachments: CommentAttachment[];
  createdAt?: string;
  updatedAt?: string;
  edited: boolean;
  deleted: boolean;
  version: number;
}

export interface CommentHistoryEntry {
  version?: number;
  message: string;
  bodyHtml?: string | null;
  editedBy?: string;
  editedAt?: string;
}

type Row = Record<string, unknown>;
const isRow = (v: unknown): v is Row =>
  typeof v === 'object' && v !== null && !Array.isArray(v);
const str = (v: unknown): string | undefined =>
  typeof v === 'string' && v.trim() ? v : undefined;
const num = (v: unknown): number | undefined =>
  typeof v === 'number' && Number.isFinite(v) ? v : undefined;

function rowsOf(raw: unknown): Row[] {
  if (Array.isArray(raw)) return raw.filter(isRow);
  if (isRow(raw)) {
    for (const key of ['items', 'comments', 'content', 'data', 'history']) {
      if (Array.isArray(raw[key])) return (raw[key] as unknown[]).filter(isRow);
    }
    // Một bình luận đơn lẻ (POST/PUT trả về) cũng là một hàng.
    if (raw.id != null) return [raw];
  }
  return [];
}

export function normalizeReactions(
  raw: unknown, currentUser?: string,
): CommentReaction[] {
  const out: CommentReaction[] = [];
  const push = (emoji: string, count: number, mine: boolean) => {
    if (!emoji) return;
    const found = out.find((r) => r.emoji === emoji);
    if (found) {
      found.count = Math.max(found.count, count);
      found.reactedByMe = found.reactedByMe || mine;
    } else out.push({ emoji, count, reactedByMe: mine });
  };
  if (Array.isArray(raw)) {
    for (const item of raw) {
      if (typeof item === 'string') { push(item, 1, false); continue; }
      if (!isRow(item)) continue;
      const users = Array.isArray(item.users) ? item.users.map(String)
        : Array.isArray(item.userIds) ? item.userIds.map(String) : [];
      push(
        str(item.emoji) ?? str(item.reaction) ?? '',
        num(item.count) ?? (users.length || 1),
        item.reactedByMe === true || item.me === true
          || item.mine === true
          || (currentUser != null && users.includes(currentUser)),
      );
    }
  } else if (isRow(raw)) {
    for (const [emoji, value] of Object.entries(raw)) {
      if (typeof value === 'number') push(emoji, value, false);
      else if (Array.isArray(value)) {
        push(emoji, value.length,
          currentUser != null && value.map(String).includes(currentUser));
      } else if (isRow(value)) {
        push(emoji, num(value.count) ?? 1, value.reactedByMe === true);
      }
    }
  }
  return out.filter((r) => r.count > 0);
}

export function normalizeAttachment(raw: unknown): CommentAttachment | null {
  if (!isRow(raw)) return null;
  const id = raw.id != null ? String(raw.id) : '';
  const name = str(raw.name) ?? str(raw.fileName) ?? str(raw.filename);
  if (!id && !name) return null;
  return {
    id,
    name: name ?? t('comments.attachmentFallback'),
    size: num(raw.size) ?? num(raw.fileSize) ?? num(raw.sizeBytes),
    contentType: str(raw.contentType) ?? str(raw.mimeType),
    // Không tin downloadUrl/url/href từ payload: URL tải luôn dựng
    // nội bộ theo comment+attachment id, tránh fetch kèm header
    // identity sang host lạ nếu payload bị chèn (QA F08).
  };
}

export function normalizeComment(
  raw: unknown, currentUser?: string,
): CollabComment | null {
  if (!isRow(raw) || raw.id == null) return null;
  const author = isRow(raw.author) ? raw.author : {};
  const authorId = str(raw.authorId) ?? str(raw.userId)
    ?? str(raw.createdBy) ?? str(author.id) ?? str(author.userId) ?? '';
  const mentionsRaw = Array.isArray(raw.mentions) ? raw.mentions : [];
  const version = num(raw.version) ?? 1;
  const createdAt = str(raw.createdAt) ?? str(raw.time)
    ?? str(raw.creationTime);
  const updatedAt = str(raw.updatedAt) ?? str(raw.modifiedAt)
    ?? str(raw.lastModifiedTime);
  return {
    id: String(raw.id),
    scopeType: str(raw.scopeType),
    scopeId: raw.scopeId != null ? String(raw.scopeId) : undefined,
    parentId: raw.parentId != null && raw.parentId !== ''
      ? String(raw.parentId) : null,
    authorId,
    authorName: str(raw.authorName) ?? str(raw.displayName)
      ?? str(author.name) ?? str(author.displayName) ?? authorId,
    message: typeof raw.message === 'string' ? raw.message
      : typeof raw.body === 'string' ? raw.body
        : typeof raw.content === 'string' ? raw.content : '',
    bodyHtml: typeof raw.bodyHtml === 'string' && raw.bodyHtml
      ? raw.bodyHtml : null,
    mentions: mentionsRaw.map((m) => isRow(m)
      ? (str(m.userId) ?? str(m.id) ?? '') : String(m)).filter(Boolean),
    reactions: normalizeReactions(raw.reactions, currentUser),
    attachments: (Array.isArray(raw.attachments) ? raw.attachments : [])
      .map(normalizeAttachment)
      .filter((a): a is CommentAttachment => a !== null),
    createdAt,
    updatedAt,
    edited: raw.edited === true || version > 1
      || (updatedAt != null && createdAt != null && updatedAt !== createdAt),
    deleted: raw.deleted === true || raw.state === 'deleted',
    version,
  };
}

export function normalizeComments(
  raw: unknown, currentUser?: string,
): CollabComment[] {
  // Backend có thể trả cây lồng (children/replies) thay vì phẳng.
  const flat: CollabComment[] = [];
  const walk = (rows: Row[], parentId: string | null) => {
    for (const row of rows) {
      const comment = normalizeComment(
        parentId && row.parentId == null ? { ...row, parentId } : row,
        currentUser);
      if (!comment) continue;
      flat.push(comment);
      const children = Array.isArray(row.children) ? row.children
        : Array.isArray(row.replies) ? row.replies : [];
      walk(children.filter(isRow), comment.id);
    }
  };
  walk(rowsOf(raw), null);
  return flat;
}

export function normalizeHistory(raw: unknown): CommentHistoryEntry[] {
  return rowsOf(raw).map((row) => ({
    version: num(row.version),
    message: typeof row.message === 'string' ? row.message
      : typeof row.body === 'string' ? row.body
        : typeof row.previousMessage === 'string'
          ? row.previousMessage : '',
    bodyHtml: typeof row.bodyHtml === 'string' && row.bodyHtml
      ? row.bodyHtml : null,
    editedBy: str(row.editedBy) ?? str(row.userId) ?? str(row.authorId),
    editedAt: str(row.editedAt) ?? str(row.time) ?? str(row.createdAt),
  })).filter((entry) => entry.message !== '' || entry.bodyHtml);
}

const BASE = '/api/comments';
const scopeQuery = (scopeType: CommentScopeType, scopeId: string) =>
  `scopeType=${encodeURIComponent(scopeType)}`
  + `&scopeId=${encodeURIComponent(scopeId)}`;

/** Một trang bình luận; backend sắp cũ -> mới, offset ổn định vì
 * bình luận mới luôn ở cuối và xóa là tombstone (hàng còn đó). */
export const COMMENTS_PAGE_SIZE = 100;

export interface CommentPage {
  items: CollabComment[];
  total: number;
}

/** Chuẩn hoá {total, items}; thiếu total thì suy từ trang đã tải
 * (không bao giờ báo total nhỏ hơn số đã thấy). */
export function normalizeCommentPage(
  raw: unknown, currentUser?: string, offset = 0,
): CommentPage {
  const items = normalizeComments(raw, currentUser);
  const total = isRow(raw) ? num(raw.total) : undefined;
  return {
    items,
    total: Math.max(total ?? 0, offset + items.length),
  };
}

export const commentsApi = {
  async listPage(
    identity: Identity, scopeType: CommentScopeType, scopeId: string,
    limit: number = COMMENTS_PAGE_SIZE, offset = 0,
  ): Promise<CommentPage> {
    const raw = await requestJson<unknown>(
      identity, `${BASE}?${scopeQuery(scopeType, scopeId)}`
        + `&limit=${limit}&offset=${offset}`);
    return normalizeCommentPage(raw, identity.user, offset);
  },

  async list(
    identity: Identity, scopeType: CommentScopeType, scopeId: string,
  ): Promise<CollabComment[]> {
    return (await commentsApi.listPage(identity, scopeType, scopeId))
      .items;
  },

  async create(identity: Identity, body: {
    scopeType: CommentScopeType;
    scopeId: string;
    parentId?: string;
    message: string;
    bodyHtml?: string;
    mentions: string[];
  }): Promise<CollabComment | null> {
    // Contract ADR-0005: có định dạng gửi bodyHtml (nguồn sự thật,
    // backend tự trích body text); không định dạng gửi body plain
    // như cũ. Không bao giờ nhét HTML vào body.
    const raw = await requestJson<unknown>(identity, BASE, {
      method: 'POST',
      body: JSON.stringify({
        scopeType: body.scopeType, scopeId: body.scopeId,
        parentId: body.parentId ? Number(body.parentId) : null,
        ...(body.bodyHtml
          ? { bodyHtml: body.bodyHtml } : { body: body.message }),
        mentions: body.mentions,
      }),
    });
    return normalizeComments(raw, identity.user)[0] ?? null;
  },

  async update(
    identity: Identity, id: string, message: string,
    expectedVersion: number, mentions: string[] = [],
    bodyHtml?: string,
  ): Promise<CollabComment | null> {
    // Như create: bodyHtml khi có định dạng; body plain khi không
    // (backend xoá HTML đã lưu khi PATCH không có bodyHtml).
    const raw = await requestJson<unknown>(
      identity, `${BASE}/${encodeURIComponent(id)}`, {
        method: 'PATCH',
        body: JSON.stringify({
          ...(bodyHtml ? { bodyHtml } : { body: message }),
          expectedVersion, mentions,
        }),
      });
    return normalizeComments(raw, identity.user)[0] ?? null;
  },

  remove: (identity: Identity, id: string, expectedVersion?: number) =>
    requestJson<unknown>(identity,
      `${BASE}/${encodeURIComponent(id)}`
        + (expectedVersion != null
          ? `?expectedVersion=${expectedVersion}` : ''),
      { method: 'DELETE' }),

  /** Backend trả ReactionResult {commentId, emoji, reacted, reactions}. */
  async react(
    identity: Identity, id: string, emoji: string,
  ): Promise<CommentReaction[] | null> {
    const raw = await requestJson<unknown>(
      identity, `${BASE}/${encodeURIComponent(id)}/reactions`, {
        method: 'POST', body: JSON.stringify({ emoji }),
      });
    if (isRow(raw) && Array.isArray(raw.reactions)) {
      return normalizeReactions(raw.reactions, identity.user);
    }
    return normalizeComments(raw, identity.user)[0]?.reactions ?? null;
  },

  async history(
    identity: Identity, id: string,
  ): Promise<CommentHistoryEntry[]> {
    const raw = await requestJson<unknown>(
      identity, `${BASE}/${encodeURIComponent(id)}/history`);
    return normalizeHistory(raw);
  },

  async uploadAttachment(
    identity: Identity, id: string, file: File,
  ): Promise<CommentAttachment | null> {
    const form = new FormData();
    form.append('file', file, file.name);
    const raw = await requestJson<unknown>(
      identity, `${BASE}/${encodeURIComponent(id)}/attachments`,
      { method: 'POST', body: form });
    const rows = rowsOf(raw);
    return normalizeAttachment(isRow(raw) && raw.id != null ? raw : rows[0])
      ?? normalizeComments(raw, identity.user)[0]?.attachments.at(-1)
      ?? null;
  },

  /** URL tải tệp luôn nội bộ theo id (không tin URL từ payload). */
  attachmentUrl(commentId: string, attachment: CommentAttachment): string {
    return `${BASE}/${encodeURIComponent(commentId)}/attachments/`
      + `${encodeURIComponent(attachment.id)}/content`;
  },

  async downloadAttachment(
    identity: Identity, commentId: string,
    attachment: CommentAttachment,
  ): Promise<Blob> {
    const response = await fetchWithTimeout(
      commentsApi.attachmentUrl(commentId, attachment),
      { credentials: 'same-origin', headers: identityHeaders(identity) });
    if (!response.ok) {
      // Message là câu thân thiện theo status (UI render trực tiếp);
      // status giữ kèm cho logic/console, body HTML không đọc lên UI.
      console.debug('[api-error]', 'download', response.status);
      throw Object.assign(
        new Error(apiErrorFallback(response.status)),
        { status: response.status });
    }
    return response.blob();
  },
};

export interface CommentStreamEvent {
  type: string;
  comment: CollabComment | null;
}

/**
 * SSE qua fetch streaming (EventSource không gắn được header
 * X-Tenant/X-User của dev-header mode). Trả hàm huỷ; onError gọi
 * một lần khi stream đứt/không mở được để UI chuyển polling.
 */
export function subscribeComments(
  identity: Identity,
  scopeType: CommentScopeType,
  scopeId: string,
  onEvent: (event: CommentStreamEvent) => void,
  onError: () => void,
  onOpen?: () => void,
): () => void {
  const controller = new AbortController();
  let closed = false;
  void (async () => {
    try {
      const response = await fetchWithTimeout(
        `${BASE}/events?${scopeQuery(scopeType, scopeId)}`, {
          credentials: 'same-origin',
          headers: { ...identityHeaders(identity), Accept: 'text/event-stream' },
          signal: controller.signal,
          timeoutMs: 0, // SSE stream dài hạn, không deadline 30s (L77)
        });
      if (!response.ok || !response.body) {
        throw new Error(apiErrorFallback(response.status));
      }
      if (!closed) onOpen?.();
      const reader = response.body.getReader();
      const decoder = new TextDecoder();
      let buffer = '';
      for (;;) {
        const { done, value } = await reader.read();
        if (done) break;
        buffer += decoder.decode(value, { stream: true });
        let split = buffer.indexOf('\n\n');
        while (split >= 0) {
          const block = buffer.slice(0, split);
          buffer = buffer.slice(split + 2);
          let type = 'message';
          const data: string[] = [];
          for (const line of block.split('\n')) {
            if (line.startsWith('event:')) type = line.slice(6).trim();
            else if (line.startsWith('data:')) data.push(line.slice(5).trim());
          }
          if (data.length > 0 && !closed) {
            let comment: CollabComment | null = null;
            try {
              const parsed: unknown = JSON.parse(data.join('\n'));
              const payload = isRow(parsed) && isRow(parsed.comment)
                ? parsed.comment : parsed;
              comment = normalizeComment(payload, identity.user);
              if (isRow(parsed) && typeof parsed.type === 'string') {
                type = parsed.type;
              }
            } catch { /* heartbeat/text thường: vẫn báo để UI tải lại */ }
            if (type !== 'comment.ready') onEvent({ type, comment });
          }
          split = buffer.indexOf('\n\n');
        }
      }
      if (!closed) onError();
    } catch {
      if (!closed) onError();
    }
  })();
  return () => {
    closed = true;
    controller.abort();
  };
}
