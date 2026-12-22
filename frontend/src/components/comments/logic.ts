// Logic thuần của bình luận cộng tác: cây trả lời, thời gian tương
// đối tiếng Việt, nhắc tên @, phản ứng lạc quan. Tách khỏi component
// để test không cần DOM/backend.
import type { CollabComment, CommentReaction } from '../../api/comments';
import { t } from '../../i18n';

export interface CommentNode {
  comment: CollabComment;
  children: CommentNode[];
  depth: number;
}

const timeOf = (c: CollabComment): number => {
  const parsed = Date.parse(c.createdAt ?? '');
  return Number.isNaN(parsed) ? 0 : parsed;
};

/**
 * Cây trả lời từ danh sách phẳng: cha không còn tồn tại (đã xoá
 * cứng/khác trang) thì lên gốc, chu trình parentId bị cắt thay vì
 * lặp vô hạn, anh em sắp cũ -> mới như luồng thảo luận.
 */
export function buildCommentTree(comments: CollabComment[]): CommentNode[] {
  const byId = new Map(comments.map((c) => [c.id, c]));
  const childrenOf = new Map<string, CollabComment[]>();
  const roots: CollabComment[] = [];
  for (const comment of comments) {
    const parentId = comment.parentId;
    if (parentId && parentId !== comment.id && byId.has(parentId)) {
      const siblings = childrenOf.get(parentId) ?? [];
      siblings.push(comment);
      childrenOf.set(parentId, siblings);
    } else {
      roots.push(comment);
    }
  }
  const byTime = (a: CollabComment, b: CollabComment) =>
    timeOf(a) - timeOf(b) || a.id.localeCompare(b.id);
  const seen = new Set<string>();
  const build = (comment: CollabComment, depth: number): CommentNode => {
    seen.add(comment.id);
    const children = (childrenOf.get(comment.id) ?? [])
      .filter((child) => !seen.has(child.id))
      .sort(byTime)
      .map((child) => build(child, depth + 1));
    return { comment, children, depth };
  };
  const tree = roots.sort(byTime).map((root) => build(root, 0));
  // Node mắc chu trình không tới được từ gốc: đưa lên gốc, không mất.
  for (const comment of comments) {
    if (!seen.has(comment.id)) tree.push(build(comment, 0));
  }
  return tree;
}

/** Gộp danh sách mới vào cũ theo id (SSE/polling không nhân đôi). */
export function mergeComments(
  current: CollabComment[], incoming: CollabComment[],
): CollabComment[] {
  const byId = new Map(current.map((c) => [c.id, c]));
  for (const comment of incoming) byId.set(comment.id, comment);
  return [...byId.values()];
}

export function relativeTimeVi(
  value: string | undefined, now: Date = new Date(),
): string {
  if (!value) return '';
  const then = Date.parse(value);
  if (Number.isNaN(then)) return '';
  const seconds = Math.round((now.getTime() - then) / 1000);
  if (seconds < 45) return 'vừa xong';
  const minutes = Math.round(seconds / 60);
  if (minutes < 60) return `${minutes} phút trước`;
  const hours = Math.round(minutes / 60);
  if (hours < 24) return `${hours} giờ trước`;
  const days = Math.round(hours / 24);
  if (days < 7) return days === 1 ? 'hôm qua' : `${days} ngày trước`;
  const weeks = Math.round(days / 7);
  if (weeks < 5) return `${weeks} tuần trước`;
  const months = Math.round(days / 30);
  if (months < 12) return `${months} tháng trước`;
  return `${Math.round(days / 365)} năm trước`;
}

export interface MentionUser { id: string; label: string }

const MENTION_TOKEN = /@([\p{L}\p{N}._-]+)/gu;

/** @userId trong nội dung, chỉ giữ người có thật trong danh bạ. */
export function extractMentions(
  message: string, known: MentionUser[],
): string[] {
  const knownIds = new Set(known.map((u) => u.id));
  const found: string[] = [];
  for (const match of message.matchAll(MENTION_TOKEN)) {
    const id = match[1].replace(/[._-]+$/, '');
    if (knownIds.has(id) && !found.includes(id)) found.push(id);
  }
  return found;
}

/** Cụm @đang-gõ ngay trước con trỏ, để mở gợi ý nhắc tên. */
export function mentionQueryAt(
  text: string, caret: number,
): { query: string; start: number } | null {
  const before = text.slice(0, caret);
  const match = /(?:^|\s)@([\p{L}\p{N}._-]*)$/u.exec(before);
  if (!match) return null;
  return { query: match[1], start: caret - match[1].length - 1 };
}

/** Chèn @userId thay cụm đang gõ, trả nội dung + vị trí con trỏ mới. */
export function applyMention(
  text: string, start: number, caret: number, userId: string,
): { text: string; caret: number } {
  const inserted = `@${userId} `;
  return {
    text: text.slice(0, start) + inserted + text.slice(caret),
    caret: start + inserted.length,
  };
}

export function filterMentionUsers(
  users: MentionUser[], query: string, limit = 6,
): MentionUser[] {
  const needle = query.trim().toLowerCase();
  return users
    .filter((u) => !needle
      || u.id.toLowerCase().includes(needle)
      || u.label.toLowerCase().includes(needle))
    .slice(0, limit);
}

/** Bật/tắt phản ứng của mình tại chỗ (lạc quan, đếm không âm). */
export function toggleReaction(
  reactions: CommentReaction[], emoji: string,
): CommentReaction[] {
  const found = reactions.find((r) => r.emoji === emoji);
  if (!found) return [...reactions, { emoji, count: 1, reactedByMe: true }];
  const next = reactions.map((r) => r.emoji !== emoji ? r : {
    ...r,
    reactedByMe: !r.reactedByMe,
    count: Math.max(0, r.count + (r.reactedByMe ? -1 : 1)),
  });
  return next.filter((r) => r.count > 0);
}

export function initialsOf(name: string): string {
  const parts = name.trim().split(/[\s._-]+/).filter(Boolean);
  if (parts.length === 0) return '?';
  const first = parts[0].charAt(0);
  const last = parts.length > 1 ? parts[parts.length - 1].charAt(0) : '';
  return (first + last).toUpperCase();
}

export function formatFileSize(size?: number): string {
  if (size == null || !Number.isFinite(size) || size < 0) return '';
  if (size < 1024) return `${size} B`;
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`;
  return `${(size / (1024 * 1024)).toFixed(1)} MB`;
}

/** Tên hiển thị: bỏ id thô dạng UUID, không lộ mã kỹ thuật. */
const UUID_LIKE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
export function personDisplayName(
  authorName: string, authorId: string,
  known: MentionUser[] = [],
): string {
  const fromDirectory = known.find((u) => u.id === authorId)?.label;
  if (fromDirectory && !UUID_LIKE.test(fromDirectory)) return fromDirectory;
  if (authorName && !UUID_LIKE.test(authorName)) {
    return authorName.includes(' ')
      ? authorName
      : authorName.split(/[._-]+/).filter(Boolean)
        .map((p) => p.charAt(0).toUpperCase() + p.slice(1)).join(' ')
        || authorName;
  }
  return t('comments.unknownUser');
}
