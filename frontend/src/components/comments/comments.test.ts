import { describe, expect, it } from 'vitest';
import {
  normalizeCommentPage, normalizeComments, normalizeHistory,
  normalizeReactions,
} from '../../api/comments';
import {
  applyMention, buildCommentTree, extractMentions, filterMentionUsers,
  formatFileSize, initialsOf, mentionQueryAt, mergeComments,
  personDisplayName, relativeTimeVi, toggleReaction,
} from './logic';
import type { CollabComment } from '../../api/comments';

const comment = (partial: Partial<CollabComment>): CollabComment => ({
  id: '1', parentId: null, authorId: 'an', authorName: 'An',
  message: 'hi', mentions: [], reactions: [], attachments: [],
  edited: false, deleted: false, version: 1, ...partial,
});

describe('buildCommentTree', () => {
  it('nests replies, sorts siblings old to new, orphans go to root', () => {
    const tree = buildCommentTree([
      comment({ id: 'b', parentId: 'a', createdAt: '2026-12-22T10:02:00Z' }),
      comment({ id: 'a', createdAt: '2026-12-22T10:00:00Z' }),
      comment({ id: 'c', parentId: 'missing', createdAt: '2026-12-22T10:01:00Z' }),
      comment({ id: 'd', parentId: 'b', createdAt: '2026-12-22T10:03:00Z' }),
    ]);
    expect(tree.map((n) => n.comment.id)).toEqual(['a', 'c']);
    expect(tree[0].children[0].comment.id).toBe('b');
    expect(tree[0].children[0].children[0].depth).toBe(2);
  });

  it('survives parent cycles without losing comments', () => {
    const tree = buildCommentTree([
      comment({ id: 'x', parentId: 'y' }),
      comment({ id: 'y', parentId: 'x' }),
    ]);
    const ids: string[] = [];
    const walk = (nodes: typeof tree) => nodes.forEach((n) => {
      ids.push(n.comment.id); walk(n.children);
    });
    walk(tree);
    expect(ids.sort()).toEqual(['x', 'y']);
  });
});

describe('mergeComments', () => {
  it('dedupes by id, incoming wins', () => {
    const merged = mergeComments(
      [comment({ id: '1', message: 'old' })],
      [comment({ id: '1', message: 'new' }), comment({ id: '2' })]);
    expect(merged).toHaveLength(2);
    expect(merged.find((c) => c.id === '1')?.message).toBe('new');
  });
});

describe('relativeTimeVi', () => {
  const now = new Date('2026-12-22T12:00:00Z');
  it('formats Vietnamese relative time', () => {
    expect(relativeTimeVi('2026-12-22T11:59:40Z', now)).toBe('vừa xong');
    expect(relativeTimeVi('2026-12-22T11:30:00Z', now)).toBe('30 phút trước');
    expect(relativeTimeVi('2026-12-22T09:00:00Z', now)).toBe('3 giờ trước');
    expect(relativeTimeVi('2026-12-21T12:00:00Z', now)).toBe('hôm qua');
    expect(relativeTimeVi('2026-12-19T12:00:00Z', now)).toBe('3 ngày trước');
    expect(relativeTimeVi(undefined, now)).toBe('');
    expect(relativeTimeVi('not-a-date', now)).toBe('');
  });
});

describe('mentions', () => {
  const users = [
    { id: 'an.nguyen', label: 'An Nguyễn' },
    { id: 'binh', label: 'Bình Trần' },
  ];
  it('extracts only known @userId, deduped', () => {
    expect(extractMentions(
      '@an.nguyen xem giúp, @unknown bỏ qua, @binh @binh', users,
    )).toEqual(['an.nguyen', 'binh']);
    expect(extractMentions('email a@b.com không phải nhắc', users))
      .toEqual([]);
  });
  it('detects the @query at the caret and applies a pick', () => {
    const text = 'Chào @an';
    expect(mentionQueryAt(text, text.length))
      .toEqual({ query: 'an', start: 5 });
    expect(mentionQueryAt('Chào an', 7)).toBeNull();
    const applied = applyMention(text, 5, text.length, 'an.nguyen');
    expect(applied.text).toBe('Chào @an.nguyen ');
    expect(applied.caret).toBe(applied.text.length);
  });
  it('filters by id or label', () => {
    expect(filterMentionUsers(users, 'bình').map((u) => u.id))
      .toEqual(['binh']);
    expect(filterMentionUsers(users, '')).toHaveLength(2);
  });
});

describe('toggleReaction', () => {
  it('adds, toggles off and drops zero counts', () => {
    const added = toggleReaction([], '👍');
    expect(added).toEqual([{ emoji: '👍', count: 1, reactedByMe: true }]);
    expect(toggleReaction(added, '👍')).toEqual([]);
    const others = toggleReaction(
      [{ emoji: '❤️', count: 3, reactedByMe: false }], '❤️');
    expect(others[0]).toEqual({ emoji: '❤️', count: 4, reactedByMe: true });
  });
});

describe('normalize contract tolerance', () => {
  it('accepts {items}, alternate field names and reaction maps', () => {
    const [c] = normalizeComments({ items: [{
      id: 7, userId: 'an', body: 'xin chào', time: '2026-12-22T10:00:00Z',
      version: 2, mentions: [{ userId: 'binh' }],
      reactions: { '👍': ['an', 'binh'], '❤️': 1 },
      attachments: [{ id: 'f1', fileName: 'a.pdf', fileSize: 2048 }],
    }] }, 'an');
    expect(c.id).toBe('7');
    expect(c.message).toBe('xin chào');
    expect(c.edited).toBe(true);
    expect(c.mentions).toEqual(['binh']);
    expect(c.reactions).toContainEqual(
      { emoji: '👍', count: 2, reactedByMe: true });
    expect(c.attachments[0]).toMatchObject({ name: 'a.pdf', size: 2048 });
  });

  it('flattens nested children with parentId filled in', () => {
    const flat = normalizeComments([{
      id: 'a', authorId: 'an', message: 'gốc',
      children: [{ id: 'b', authorId: 'binh', message: 'trả lời' }],
    }]);
    expect(flat.map((c) => [c.id, c.parentId]))
      .toEqual([['a', null], ['b', 'a']]);
  });

  it('keeps bodyHtml separate from plain body (ADR-0005)', () => {
    const [rich, plain] = normalizeComments([
      { id: 'r', authorId: 'an', body: 'Xin chào',
        bodyHtml: '<p>Xin <strong>chào</strong></p>' },
      { id: 'p', authorId: 'an', body: '<b>cũ</b>', bodyHtml: null },
    ]);
    expect(rich.message).toBe('Xin chào');
    expect(rich.bodyHtml).toBe('<p>Xin <strong>chào</strong></p>');
    expect(plain.message).toBe('<b>cũ</b>');
    expect(plain.bodyHtml).toBeNull();
    expect(normalizeHistory([
      { version: 1, body: 'cũ', bodyHtml: '<p><em>cũ</em></p>' },
    ])[0].bodyHtml).toBe('<p><em>cũ</em></p>');
  });

  it('normalizes reaction arrays and history rows', () => {
    expect(normalizeReactions(
      [{ emoji: '🎉', users: ['an'] }], 'an',
    )).toEqual([{ emoji: '🎉', count: 1, reactedByMe: true }]);
    expect(normalizeHistory([
      { version: 1, message: 'bản đầu', editedBy: 'an' },
      { message: '' },
    ])).toHaveLength(1);
    expect(normalizeComments(null)).toEqual([]);
    expect(normalizeComments([{ message: 'thiếu id' }])).toEqual([]);
  });
});

describe('normalizeCommentPage', () => {
  it('keeps backend total so load-more knows what remains', () => {
    const page = normalizeCommentPage({
      total: 250,
      items: [{ id: 1, authorId: 'an', body: 'một' }],
    }, 'an', 100);
    expect(page.total).toBe(250);
    expect(page.items).toHaveLength(1);
    expect(page.items[0].id).toBe('1');
  });

  it('never reports a total below what was already fetched', () => {
    // Backend cũ không trả total: suy từ offset + trang hiện tại,
    // nút xem thêm ẩn đúng lúc hết thay vì cắt lặng.
    expect(normalizeCommentPage(
      [{ id: 1, authorId: 'an', body: 'một' }], 'an', 100,
    ).total).toBe(101);
    expect(normalizeCommentPage(
      { total: 3, items: [] }, 'an', 100,
    ).total).toBe(100);
  });
});

describe('display helpers', () => {
  it('initials, file size, and no raw UUID names', () => {
    expect(initialsOf('An Nguyễn')).toBe('AN');
    expect(initialsOf('')).toBe('?');
    expect(formatFileSize(512)).toBe('512 B');
    expect(formatFileSize(2048)).toBe('2.0 KB');
    expect(formatFileSize(undefined)).toBe('');
    const uuid = '123e4567-e89b-12d3-a456-426614174000';
    expect(personDisplayName(uuid, uuid)).toBe('Người dùng');
    expect(personDisplayName('an.nguyen', 'an.nguyen')).toBe('An Nguyen');
    expect(personDisplayName('x', 'an', [{ id: 'an', label: 'An Nguyễn' }]))
      .toBe('An Nguyễn');
  });
});
