// Bình luận cộng tác dùng chung cho Hồ sơ / nhiệm vụ / quy trình:
// luồng trả lời thụt cấp, @nhắc tên, đính kèm, phản ứng, sửa/xóa
// của mình, lịch sử chỉnh sửa, SSE + polling dự phòng.
// Mọi chuỗi qua i18n catalog (comments.* VI/EN); thuật ngữ chuẩn
// Hồ sơ/Biểu mẫu/Trang mẫu/Tổng quan, hành động Xóa/Hủy một cách viết.
import {
  useCallback, useEffect, useMemo, useRef, useState,
} from 'react';
import {
  Avatar, Button, Input, Modal, Popconfirm, Popover, Spin,
  Tooltip,
} from 'antd';
import {
  CloseOutlined, DeleteOutlined, DownloadOutlined, EditOutlined,
  MessageOutlined, PaperClipOutlined, SendOutlined,
  SmileOutlined,
} from '@ant-design/icons';
import type { Identity } from '../../api/types';
import {
  commentsApi, subscribeComments, COMMENTS_PAGE_SIZE,
  type CollabComment, type CommentAttachment,
  type CommentHistoryEntry, type CommentScopeType,
} from '../../api/comments';
import { describeError } from '../../formspike/api';
import { formatDateTime, t as tr, useLocale } from '../../i18n';
import { assignmentApi } from '../assignment/api';
import { saveBlob } from '../documents/blob';
import { IconBtn, InlineError, toastApiError, toastSuccess } from '../ui';
import {
  applyMention, buildCommentTree, extractMentions, filterMentionUsers,
  formatFileSize, initialsOf, mentionQueryAt, mergeComments,
  personDisplayName, toggleReaction,
  type CommentNode, type MentionUser,
} from './logic';

// Chỉ emoji backend cho phép (CommentConstants.ALLOWED_EMOJIS).
const REACTION_CHOICES = ['👍', '❤️', '😂', '🎉', '👀'];
const POLL_MS = 15_000;

/** Màn hẹp: cụm icon head cố định, vùng chạm 40 (SCL-12). */
function useNarrow(): boolean {
  const [narrow, setNarrow] = useState(
    () => typeof window !== 'undefined'
      && window.matchMedia('(max-width: 560px)').matches);
  useEffect(() => {
    const query = window.matchMedia('(max-width: 560px)');
    const onChange = () => setNarrow(query.matches);
    onChange();
    query.addEventListener('change', onChange);
    return () => query.removeEventListener('change', onChange);
  }, []);
  return narrow;
}

/** Thời gian tương đối theo locale (ngưỡng như logic.relativeTimeVi). */
function relativeTime(value: string | undefined): string {
  if (!value) return '';
  const then = Date.parse(value);
  if (Number.isNaN(then)) return '';
  const seconds = Math.round((Date.now() - then) / 1000);
  if (seconds < 45) return tr('comments.justNow');
  const minutes = Math.round(seconds / 60);
  if (minutes < 60) return tr('comments.minutesAgo', [minutes]);
  const hours = Math.round(minutes / 60);
  if (hours < 24) return tr('comments.hoursAgo', [hours]);
  const days = Math.round(hours / 24);
  if (days < 7) {
    return days === 1 ? tr('comments.yesterday')
      : tr('comments.daysAgo', [days]);
  }
  const weeks = Math.round(days / 7);
  if (weeks < 5) return tr('comments.weeksAgo', [weeks]);
  const months = Math.round(days / 30);
  if (months < 12) return tr('comments.monthsAgo', [months]);
  return tr('comments.yearsAgo', [Math.round(days / 365)]);
}
const RECONNECT_MS = 20_000;

export interface CommentsPanelProps {
  identity: Identity;
  scopeType: CommentScopeType;
  scopeId: string;
  /** Người tham gia đã biết (gợi ý @ + tên hiển thị). */
  participants?: MentionUser[];
  readOnly?: boolean;
  /** Panel tự hiện tiêu đề cùng hàng trạng thái trực tiếp;
   * host đã có tiêu đề riêng thì tắt để không trùng. */
  showHeading?: boolean;
  onCountChange?: (count: number) => void;
}

interface ComposerProps {
  users: MentionUser[];
  placeholder: string;
  submitLabel: string;
  initial?: string;
  autoFocus?: boolean;
  allowFiles?: boolean;
  busy?: boolean;
  /** Danh sách chưa tải được: khóa viết, placeholder giải thích. */
  disabled?: boolean;
  onSubmit: (message: string, files: File[]) => Promise<boolean>;
  onCancel?: () => void;
}

function Composer({
  users, placeholder, submitLabel, initial = '', autoFocus,
  allowFiles = true, busy, disabled, onSubmit, onCancel,
}: ComposerProps) {
  useLocale();
  const narrow = useNarrow();
  const [text, setText] = useState(initial);
  const [files, setFiles] = useState<File[]>([]);
  const [mention, setMention] = useState<
    { query: string; start: number; caret: number } | null>(null);
  const [active, setActive] = useState(0);
  const areaRef = useRef<{
    resizableTextArea?: { textArea: HTMLTextAreaElement };
  } | null>(null);
  const fileRef = useRef<HTMLInputElement>(null);

  const suggestions = mention
    ? filterMentionUsers(users, mention.query) : [];

  const syncMention = (value: string, caret: number) => {
    const found = mentionQueryAt(value, caret);
    setMention(found ? { ...found, caret } : null);
    setActive(0);
  };

  const pick = (user: MentionUser) => {
    if (!mention) return;
    const next = applyMention(text, mention.start, mention.caret, user.id);
    setText(next.text);
    setMention(null);
    requestAnimationFrame(() => {
      const area = areaRef.current?.resizableTextArea?.textArea;
      area?.focus();
      area?.setSelectionRange(next.caret, next.caret);
    });
  };

  const submit = async () => {
    if (!text.trim() || busy) return;
    if (await onSubmit(text.trim(), files)) {
      setText('');
      setFiles([]);
      setMention(null);
    }
  };

  return (
    <div className="comments-composer">
      <div className="comments-composer-box">
        <Input.TextArea
          ref={areaRef as never}
          value={text}
          disabled={disabled}
          autoFocus={autoFocus}
          autoSize={{ minRows: 2, maxRows: 5 }}
          placeholder={placeholder}
          aria-label={placeholder}
          onChange={(e) => {
            setText(e.target.value);
            syncMention(e.target.value, e.target.selectionStart ?? 0);
          }}
          onSelect={(e) => {
            const target = e.target as HTMLTextAreaElement;
            syncMention(target.value, target.selectionStart ?? 0);
          }}
          onBlur={() => window.setTimeout(() => setMention(null), 150)}
          onKeyDown={(e) => {
            if (suggestions.length > 0) {
              if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
                e.preventDefault();
                setActive((i) => (i
                  + (e.key === 'ArrowDown' ? 1 : suggestions.length - 1))
                  % suggestions.length);
                return;
              }
              if (e.key === 'Enter' || e.key === 'Tab') {
                e.preventDefault();
                pick(suggestions[active]);
                return;
              }
              if (e.key === 'Escape') { setMention(null); return; }
            }
            if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) {
              e.preventDefault();
              void submit();
            }
          }}
        />
        {suggestions.length > 0 && (
          <ul className="comments-mentions" role="listbox"
            aria-label={tr('comments.mention')}>
            {suggestions.map((user, index) => (
              <li key={user.id}>
                <button type="button" role="option"
                  aria-selected={index === active}
                  className={index === active ? 'active' : undefined}
                  onMouseDown={(e) => { e.preventDefault(); pick(user); }}>
                  <Avatar size={22} className="comments-avatar">
                    {initialsOf(user.label)}
                  </Avatar>
                  <span>{user.label}</span>
                  <span className="comments-mention-id">@{user.id}</span>
                </button>
              </li>
            ))}
          </ul>
        )}
      </div>
      {files.length > 0 && (
        <ul className="comments-file-chips">
          {files.map((file, index) => (
            <li key={`${file.name}-${index}`}>
              <PaperClipOutlined aria-hidden />
              <span title={file.name}>{file.name}</span>
              <span className="muted">{formatFileSize(file.size)}</span>
              <IconBtn label={tr('comments.removeFile', [file.name])}
                onClick={() => setFiles(files.filter((_, i) => i !== index))}>
                <CloseOutlined />
              </IconBtn>
            </li>
          ))}
        </ul>
      )}
      <div className="comments-composer-actions">
        {allowFiles && (
          <>
            <Button size="small" icon={<PaperClipOutlined />}
              disabled={disabled}
              style={narrow ? { minHeight: 40 } : undefined}
              onClick={() => fileRef.current?.click()}>
              {tr('comments.attach')}
            </Button>
            <input ref={fileRef} type="file" multiple hidden
              aria-label={tr('comments.attachFile')}
              onChange={(e) => {
                setFiles([...files, ...Array.from(e.target.files ?? [])]);
                e.target.value = '';
              }} />
          </>
        )}
        <span className="comments-composer-spacer" />
        {onCancel && (
          <Button size="small" onClick={onCancel}
            style={narrow ? { minHeight: 40 } : undefined}>
            {tr('common.cancel')}
          </Button>
        )}
        <Button size="small" type="primary" icon={<SendOutlined />}
          style={narrow ? { minHeight: 40 } : undefined}
          loading={busy} disabled={disabled || !text.trim()}
          onClick={() => void submit()}>
          {submitLabel}
        </Button>
      </div>
    </div>
  );
}

export function CommentsPanel({
  identity, scopeType, scopeId, participants = [], readOnly,
  showHeading = true, onCountChange,
}: CommentsPanelProps) {
  useLocale();
  const narrow = useNarrow();
  const [comments, setComments] = useState<CollabComment[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [directory, setDirectory] = useState<MentionUser[]>([]);
  const [replyTo, setReplyTo] = useState<string | null>(null);
  const [editing, setEditing] = useState<string | null>(null);
  const [busy, setBusy] = useState<string | null>(null);
  const [historyOf, setHistoryOf] = useState<CollabComment | null>(null);
  const [history, setHistory] = useState<CommentHistoryEntry[]>([]);
  const [historyLoading, setHistoryLoading] = useState(false);
  const [live, setLive] = useState(false);
  const [, setTick] = useState(0);
  // Phân trang: total từ backend + số hàng đã tải qua listPage
  // (offset trang sau). Bình luận SSE gộp vào không tính vào
  // fetched — chúng ở cuối luồng, offset cũ vẫn đúng.
  const [total, setTotal] = useState(0);
  const [fetched, setFetched] = useState(0);
  const [loadingMore, setLoadingMore] = useState(false);
  const fetchedRef = useRef(0);
  const hasLoadedRef = useRef(false);
  const loadingMoreRef = useRef(false);
  const scopeKeyRef = useRef(`${scopeType}:${scopeId}`);
  const loadSeq = useRef(0);
  const attachRef = useRef<HTMLInputElement>(null);
  const attachTarget = useRef<string | null>(null);

  const noteFetched = useCallback((count: number) => {
    fetchedRef.current = count;
    setFetched(count);
  }, []);

  const load = useCallback(async (silent = false) => {
    const seq = ++loadSeq.current;
    if (!silent) setLoading(true);
    try {
      // Tải đầu: trang đầu tiên. Tải ngầm (polling/SSE mở): tải lại
      // toàn bộ phần đã hiện (tối đa một trang backend 500) rồi gộp,
      // không vứt các trang "xem thêm" đã tải hay bình luận SSE.
      const limit = silent
        ? Math.min(500, Math.max(COMMENTS_PAGE_SIZE, fetchedRef.current))
        : COMMENTS_PAGE_SIZE;
      const page = await commentsApi.listPage(
        identity, scopeType, scopeId, limit, 0);
      if (seq !== loadSeq.current) return;
      hasLoadedRef.current = true;
      setTotal(page.total);
      if (silent) {
        setComments((current) => mergeComments(current, page.items));
        if (page.items.length > fetchedRef.current) {
          noteFetched(page.items.length);
        }
      } else {
        setComments(page.items);
        noteFetched(page.items.length);
      }
      setError(null);
    } catch (loadError) {
      if (seq !== loadSeq.current) return;
      // Tải ngầm (polling) lỗi thì giữ danh sách cũ, không nháy lỗi;
      // nhưng chưa tải thành công lần nào (kể cả race SSE mở đè lần
      // tải đầu) thì phải hiện lỗi + Thử lại, không giả trạng thái rỗng.
      if (!silent || !hasLoadedRef.current) {
        setError(describeError(loadError));
      }
    } finally {
      // Tải ngầm chiếm seq của lần tải đầu thì vẫn phải tắt spinner,
      // không kẹt "Đang tải…" khi SSE mở nhanh hơn danh sách.
      if (seq === loadSeq.current) setLoading(false);
    }
  }, [identity, scopeType, scopeId, noteFetched]);

  const loadMore = useCallback(async () => {
    if (loadingMoreRef.current) return;
    loadingMoreRef.current = true;
    setLoadingMore(true);
    const scopeKey = `${scopeType}:${scopeId}`;
    try {
      const page = await commentsApi.listPage(
        identity, scopeType, scopeId,
        COMMENTS_PAGE_SIZE, fetchedRef.current);
      // Đổi scope giữa chừng: trang của scope cũ không được gộp
      // vào danh sách scope mới.
      if (scopeKeyRef.current !== scopeKey) return;
      setTotal(page.total);
      setComments((current) => mergeComments(current, page.items));
      noteFetched(fetchedRef.current + page.items.length);
    } catch (loadError) {
      toastApiError(loadError);
    } finally {
      loadingMoreRef.current = false;
      setLoadingMore(false);
    }
  }, [identity, scopeType, scopeId, noteFetched]);

  useEffect(() => {
    scopeKeyRef.current = `${scopeType}:${scopeId}`;
    hasLoadedRef.current = false;
    setComments([]);
    setTotal(0);
    noteFetched(0);
    setReplyTo(null);
    setEditing(null);
    void load();
  }, [load, noteFetched, scopeType, scopeId]);

  // Danh bạ nhắc tên: identity/org qua assignment options; lỗi thì
  // vẫn còn người tham gia + tác giả bình luận làm gợi ý.
  useEffect(() => {
    let cancelled = false;
    assignmentApi.options(identity, 'user')
      .then((options) => {
        if (!cancelled) {
          setDirectory(options.map((o) => ({ id: o.key, label: o.label })));
        }
      })
      .catch(() => { /* gợi ý dự phòng ở dưới */ });
    return () => { cancelled = true; };
  }, [identity]);

  // SSE trực tiếp; đứt thì polling 15s + thử nối lại sau 20s.
  useEffect(() => {
    let cancelled = false;
    let unsubscribe: (() => void) | null = null;
    let poll: number | undefined;
    let reconnect: number | undefined;
    let reloadTimer: number | undefined;
    const stopPolling = () => {
      if (poll !== undefined) window.clearInterval(poll);
      poll = undefined;
    };
    const connect = () => {
      if (cancelled) return;
      unsubscribe = subscribeComments(identity, scopeType, scopeId,
        (event) => {
          if (event.comment) {
            const incoming = event.comment;
            setComments((current) => mergeComments(current, [incoming]));
          } else {
            window.clearTimeout(reloadTimer);
            reloadTimer = window.setTimeout(() => void load(true), 300);
          }
        },
        () => {
          if (cancelled) return;
          setLive(false);
          if (poll === undefined) {
            poll = window.setInterval(() => void load(true), POLL_MS);
          }
          reconnect = window.setTimeout(connect, RECONNECT_MS);
        },
        () => {
          if (cancelled) return;
          setLive(true);
          stopPolling();
          void load(true);
        });
    };
    connect();
    return () => {
      cancelled = true;
      unsubscribe?.();
      stopPolling();
      window.clearTimeout(reconnect);
      window.clearTimeout(reloadTimer);
    };
  }, [identity, scopeType, scopeId, load]);

  useEffect(() => {
    const timer = window.setInterval(() => setTick((t) => t + 1), 60_000);
    return () => window.clearInterval(timer);
  }, []);

  const visibleCount = comments.filter((c) => !c.deleted).length;
  const hasMore = fetched < total;
  // Chưa tải hết thì badge theo total backend, không đếm thiếu lặng;
  // tải hết rồi thì đếm đúng phần chưa xóa.
  const reportedCount = hasMore ? total : visibleCount;
  useEffect(() => { onCountChange?.(reportedCount); },
    [reportedCount, onCountChange]);

  const users = useMemo<MentionUser[]>(() => {
    const byId = new Map<string, MentionUser>();
    for (const user of [...directory, ...participants]) {
      if (user.id && !byId.has(user.id)) byId.set(user.id, user);
    }
    for (const comment of comments) {
      if (comment.authorId && !byId.has(comment.authorId)) {
        byId.set(comment.authorId, {
          id: comment.authorId,
          label: personDisplayName(comment.authorName, comment.authorId),
        });
      }
    }
    return [...byId.values()];
  }, [directory, participants, comments]);

  const tree = useMemo(() => buildCommentTree(comments), [comments]);

  const replace = (next: CollabComment) =>
    setComments((current) => mergeComments(current, [next]));

  const uploadFiles = async (commentId: string, files: File[]) => {
    let failed = 0;
    for (const file of files) {
      try {
        const attachment = await commentsApi.uploadAttachment(
          identity, commentId, file);
        if (attachment) {
          setComments((current) => current.map((c) => c.id !== commentId
            ? c : { ...c, attachments: [...c.attachments, attachment] }));
        }
      } catch { failed += 1; }
    }
    if (failed > 0) {
      toastApiError(new Error('upload'), tr('comments.uploadFailed'));
    }
  };

  const create = async (
    message: string, files: File[], parentId?: string,
  ): Promise<boolean> => {
    setBusy(parentId ?? 'root');
    try {
      const created = await commentsApi.create(identity, {
        scopeType, scopeId, parentId, message,
        mentions: extractMentions(message, users),
      });
      if (created) {
        replace(created);
        if (files.length > 0) await uploadFiles(created.id, files);
      } else {
        await load(true);
      }
      setReplyTo(null);
      return true;
    } catch (createError) {
      toastApiError(createError);
      return false;
    } finally {
      setBusy(null);
    }
  };

  const saveEdit = async (
    comment: CollabComment, message: string,
  ): Promise<boolean> => {
    setBusy(comment.id);
    try {
      const updated = await commentsApi.update(
        identity, comment.id, message, comment.version,
        extractMentions(message, users));
      if (updated) replace(updated); else await load(true);
      setEditing(null);
      return true;
    } catch (editError) {
      toastApiError(editError);
      if ((editError as { status?: number })?.status === 409) {
        await load(true);
        setEditing(null);
      }
      return false;
    } finally {
      setBusy(null);
    }
  };

  const remove = async (comment: CollabComment) => {
    setBusy(comment.id);
    try {
      await commentsApi.remove(identity, comment.id, comment.version);
      const hasReplies = comments.some((c) => c.parentId === comment.id);
      setComments((current) => hasReplies
        ? current.map((c) => c.id === comment.id
          ? { ...c, deleted: true, message: '', attachments: [] } : c)
        : current.filter((c) => c.id !== comment.id));
      toastSuccess(tr('comments.deletedToast'));
    } catch (removeError) {
      toastApiError(removeError);
    } finally {
      setBusy(null);
    }
  };

  const react = async (comment: CollabComment, emoji: string) => {
    const before = comment.reactions;
    replace({ ...comment, reactions: toggleReaction(before, emoji) });
    try {
      const reactions = await commentsApi.react(
        identity, comment.id, emoji);
      if (reactions) replace({ ...comment, reactions });
    } catch (reactError) {
      replace({ ...comment, reactions: before });
      toastApiError(reactError);
    }
  };

  const openHistory = async (comment: CollabComment) => {
    setHistoryOf(comment);
    setHistory([]);
    setHistoryLoading(true);
    try {
      setHistory(await commentsApi.history(identity, comment.id));
    } catch (historyError) {
      toastApiError(historyError);
      setHistoryOf(null);
    } finally {
      setHistoryLoading(false);
    }
  };

  const download = async (
    comment: CollabComment, attachment: CommentAttachment,
  ) => {
    try {
      saveBlob(
        await commentsApi.downloadAttachment(identity, comment.id, attachment),
        attachment.name);
    } catch (downloadError) {
      toastApiError(downloadError);
    }
  };

  const renderMessage = (comment: CollabComment) => {
    const parts = comment.message.split(/(@[\p{L}\p{N}._-]+)/gu);
    return parts.map((part, index) => {
      const id = part.startsWith('@') ? part.slice(1) : null;
      const user = id ? users.find((u) => u.id === id) : undefined;
      return user
        ? <span key={index} className="comments-mention-chip"
            title={`@${user.id}`}>@{user.label}</span>
        : <span key={index}>{part}</span>;
    });
  };

  const renderNode = (node: CommentNode) => {
    const { comment } = node;
    const mine = comment.authorId === identity.user;
    const name = personDisplayName(
      comment.authorName, comment.authorId, users);
    return (
      <li key={comment.id} className="comments-node">
        <article className="comments-item"
          style={{ marginLeft: Math.min(node.depth, 4) * (narrow ? 12 : 16) }}>
          <Avatar size={28} className="comments-avatar" aria-hidden>
            {initialsOf(name)}
          </Avatar>
          <div className="comments-body">
            {/* Head hai cụm cố định (SCL-12): meta co giãn ellipsis,
                cụm icon không wrap lẻ / không rơi dòng ở mobile. */}
            <div className="comments-head" style={{
              flexWrap: 'nowrap', gap: 8,
              flexDirection: 'row', alignItems: 'center',
              minHeight: narrow ? 40 : 32,
            }}>
              <span style={{
                display: 'flex',
                flexDirection: narrow ? 'column' : 'row',
                alignItems: narrow ? 'flex-start' : 'center',
                gap: narrow ? 0 : 8,
                minWidth: 0, flex: '1 1 auto', overflow: 'hidden',
              }}>
                <strong style={{
                  overflow: 'hidden', textOverflow: 'ellipsis',
                  whiteSpace: 'nowrap', lineHeight: 1.4,
                  maxWidth: '100%',
                }}>{name}</strong>
                <span style={{
                  display: 'flex', alignItems: 'center', gap: 8,
                  minWidth: 0,
                }}>
                {comment.createdAt && (
                  <Tooltip title={formatDateTime(comment.createdAt)}>
                    <span className="muted" style={{
                      whiteSpace: 'nowrap', flexShrink: 0, lineHeight: 1.4,
                    }}>
                      {relativeTime(comment.createdAt)}
                    </span>
                  </Tooltip>
                )}
                {comment.edited && !comment.deleted
                  && (mine || identity.groups.split(',')
                    .map((g) => g.trim()).includes('admin')) && (
                  <button type="button" className="comments-edited"
                    style={{
                      display: 'inline-flex', alignItems: 'center',
                      minHeight: 24, lineHeight: 1.4, flexShrink: 0,
                      whiteSpace: 'nowrap',
                    }}
                    onClick={() => void openHistory(comment)}>
                    {tr('comments.edited')}
                  </button>
                )}
                </span>
              </span>
              {!readOnly && !comment.deleted && mine && editing !== comment.id && (
                <span style={{
                  display: 'flex', alignItems: 'center', gap: 4,
                  flexShrink: 0, flexWrap: 'nowrap',
                  marginLeft: 'auto',
                }}>
                  {([
                    [tr('comments.editComment'), <EditOutlined key="e" />,
                      () => setEditing(comment.id)],
                    [tr('comments.attachFile'), <PaperClipOutlined key="a" />,
                      () => {
                        attachTarget.current = comment.id;
                        attachRef.current?.click();
                      }],
                  ] as const).map(([label, icon, onClick]) => (
                    <Tooltip key={label} title={label}>
                      <button type="button" className="icon-btn"
                        aria-label={label} onClick={onClick}
                        style={{
                          width: narrow ? 40 : 32,
                          height: narrow ? 40 : 32, flexShrink: 0,
                        }}>
                        {icon}
                      </button>
                    </Tooltip>
                  ))}
                  <Popconfirm title={tr('comments.deleteTitle')}
                    okText={tr('common.delete')}
                    cancelText={tr('common.cancel')}
                    okButtonProps={{ danger: true }}
                    onConfirm={() => void remove(comment)}>
                    <span style={{ display: 'inline-flex', flexShrink: 0 }}>
                      <Tooltip title={tr('comments.deleteComment')}>
                        <button type="button" className="icon-btn danger"
                          aria-label={tr('comments.deleteComment')}
                          style={{
                            width: narrow ? 40 : 32,
                            height: narrow ? 40 : 32, flexShrink: 0,
                          }}>
                          <DeleteOutlined />
                        </button>
                      </Tooltip>
                    </span>
                  </Popconfirm>
                </span>
              )}
            </div>
            {comment.deleted ? (
              <p className="muted comments-text">{tr('comments.deleted')}</p>
            ) : editing === comment.id ? (
              <Composer users={users} initial={comment.message}
                placeholder={tr('comments.editPlaceholder')}
                submitLabel={tr('comments.save')}
                allowFiles={false} autoFocus busy={busy === comment.id}
                onCancel={() => setEditing(null)}
                onSubmit={(message) => saveEdit(comment, message)} />
            ) : (
              <p className="comments-text">{renderMessage(comment)}</p>
            )}
            {comment.attachments.length > 0 && (
              <ul className="comments-attachments">
                {comment.attachments.map((attachment) => (
                  <li key={attachment.id || attachment.name}>
                    <button type="button" className="comments-attachment"
                      onClick={() => void download(comment, attachment)}>
                      <PaperClipOutlined aria-hidden />
                      <span title={attachment.name}>{attachment.name}</span>
                      {attachment.size != null && (
                        <span className="muted">
                          {formatFileSize(attachment.size)}
                        </span>
                      )}
                      <DownloadOutlined aria-hidden />
                    </button>
                  </li>
                ))}
              </ul>
            )}
            {!comment.deleted && (
              <div className="comments-actions">
                {comment.reactions.map((reaction) => (
                  <button key={reaction.emoji} type="button"
                    disabled={readOnly}
                    aria-pressed={reaction.reactedByMe}
                    aria-label={tr('comments.reactionCount',
                      [reaction.emoji, reaction.count])}
                    className={`comments-reaction${reaction.reactedByMe ? ' active' : ''}`}
                    onClick={() => void react(comment, reaction.emoji)}>
                    {reaction.emoji} {reaction.count}
                  </button>
                ))}
                {!readOnly && (
                  <>
                    <Popover trigger="click" placement="topLeft"
                      content={(
                        <div className="comments-reaction-picker">
                          {REACTION_CHOICES.map((emoji) => (
                            <button key={emoji} type="button"
                              aria-label={tr('comments.reaction', [emoji])}
                              onClick={() => void react(comment, emoji)}>
                              {emoji}
                            </button>
                          ))}
                        </div>
                      )}>
                      <Button size="small" type="text"
                        icon={<SmileOutlined />}
                        aria-label={tr('comments.addReaction')} />
                    </Popover>
                    <Button size="small" type="text"
                      icon={<MessageOutlined />}
                      onClick={() => setReplyTo(
                        replyTo === comment.id ? null : comment.id)}>
                      {tr('comments.reply')}
                    </Button>
                  </>
                )}
              </div>
            )}
            {replyTo === comment.id && !readOnly && (
              <Composer users={users} autoFocus
                placeholder={tr('comments.replyTo', [name])}
                submitLabel={tr('comments.send')}
                busy={busy === comment.id}
                onCancel={() => setReplyTo(null)}
                onSubmit={(message, files) =>
                  create(message, files, comment.id)} />
            )}
          </div>
        </article>
        {node.children.length > 0 && (
          <ul className="comments-list"
            style={{ marginTop: 12, gap: 12 }}>
            {node.children.map(renderNode)}
          </ul>
        )}
      </li>
    );
  };

  // Const de guard narrow duoc cho formatDateTime (property access
  // tren state khong narrow qua (a || b) && ...).
  const historyAt = historyOf?.updatedAt || historyOf?.createdAt;

  return (
    <div className="comments-panel" style={{ gap: 12 }}>
      <div style={{
        display: 'flex', alignItems: 'center', gap: 8,
        minHeight: 28, minWidth: 0,
      }}>
        {showHeading && (
          <strong style={{
            fontSize: 15, lineHeight: 1.4, minWidth: 0,
            overflow: 'hidden', textOverflow: 'ellipsis',
            whiteSpace: 'nowrap',
          }}>
            {tr('comments.title')}
            {reportedCount > 0 && (
              <span className="muted" style={{ fontWeight: 400 }}>
                {' '}({reportedCount})
              </span>
            )}
          </strong>
        )}
        <span style={{ flex: '1 1 auto' }} />
        <span className="comments-status" role="status" style={{
          display: 'inline-flex', alignItems: 'center', gap: 6,
          flexShrink: 0, lineHeight: 1.4,
        }}>
          <span className={`comments-live${live ? ' on' : ''}`}
            aria-hidden />
          <span className="muted">
            {live ? tr('comments.live') : tr('comments.autoRefresh')}
          </span>
        </span>
      </div>
      {error && (
        // Chưa tải được lần nào thì không có nút đóng: đóng lỗi sẽ
        // giả trạng thái rỗng. Chỉ Thử lại, composer khóa ở dưới.
        <InlineError error={error} onRetry={() => void load()}
          onDismiss={comments.length > 0
            ? () => setError(null) : undefined} />
      )}
      {loading ? (
        <div className="comments-loading" role="status">
          <Spin size="small" /> <span>{tr('comments.loading')}</span>
        </div>
      ) : tree.length === 0 && !error ? (
        <div className="comments-empty" role="status" style={{
          display: 'flex', flexDirection: 'column', gap: 4,
          alignItems: 'center', textAlign: 'center',
          padding: '16px 12px 8px',
        }}>
          <span aria-hidden style={{
            width: 44, height: 44, borderRadius: '50%',
            display: 'inline-flex', alignItems: 'center',
            justifyContent: 'center', fontSize: 20, marginBottom: 4,
            background: 'var(--ds-primary-tint, var(--surface))',
            color: 'var(--accent)',
          }}>
            <MessageOutlined />
          </span>
          <strong style={{ fontSize: 15, lineHeight: 1.4 }}>
            {tr('comments.empty')}
          </strong>
          <span className="muted" style={{
            fontSize: 12, lineHeight: 1.4, maxWidth: 320,
          }}>
            {tr('comments.emptyHint')}
          </span>
        </div>
      ) : (
        <ul className="comments-list" style={{ gap: 12 }}>
          {tree.map(renderNode)}
        </ul>
      )}
      {!loading && hasMore && (
        <div style={{
          display: 'flex', justifyContent: 'center',
        }}>
          <Button size="small" loading={loadingMore}
            style={narrow
              ? { minHeight: 40, width: '100%' } : undefined}
            onClick={() => void loadMore()}>
            {tr('comments.loadMore', [total - fetched])}
          </Button>
        </div>
      )}
      {!readOnly && !loading && (
        <Composer users={users}
          disabled={Boolean(error) && comments.length === 0}
          placeholder={error && comments.length === 0
            ? tr('comments.composerUnavailable')
            : tr('comments.writePlaceholder')}
          submitLabel={tr('comments.send')} busy={busy === 'root'}
          onSubmit={(message, files) => create(message, files)} />
      )}
      <input ref={attachRef} type="file" multiple hidden
        aria-label={tr('comments.attachToComment')}
        onChange={(e) => {
          const target = attachTarget.current;
          const files = Array.from(e.target.files ?? []);
          e.target.value = '';
          if (target && files.length > 0) void uploadFiles(target, files);
        }} />
      <Modal centered open={historyOf != null}
        title={tr('comments.history')}
        width={560}
        style={{ maxWidth: 'calc(100vw - 32px)' }}
        footer={(
          <Button style={{ minHeight: 40 }}
            onClick={() => setHistoryOf(null)}>
            {tr('comments.close')}
          </Button>
        )}
        onCancel={() => setHistoryOf(null)} destroyOnHidden>
        {historyLoading ? (
          <div className="comments-loading" role="status">
            <Spin size="small" /> <span>{tr('comments.loading')}</span>
          </div>
        ) : (
          // Backend history = các bản đã bị thay (cũ -> mới), không
          // gồm bản hiện tại. Hiện bản hiện tại trên cùng có dấu,
          // rồi bản cũ mới -> cũ, để không đọc nhầm bản cũ là hiện tại.
          <ol className="comments-history" style={{
            paddingLeft: 0, margin: 0, listStyle: 'none',
            display: 'flex', flexDirection: 'column',
          }}>
            {historyOf && (
              <li style={{
                padding: '0 0 12px 12px',
                borderLeft: '2px solid var(--accent)',
              }}>
                <div style={{
                  display: 'flex', alignItems: 'center',
                  flexWrap: 'wrap', gap: '4px 8px', lineHeight: 1.4,
                }}>
                  <strong>{personDisplayName(
                    historyOf.authorName, historyOf.authorId, users)}</strong>
                  <span style={{
                    display: 'inline-flex', alignItems: 'center',
                    minHeight: 20, padding: '0 8px', borderRadius: 999,
                    fontSize: 12, lineHeight: 1.4, fontWeight: 600,
                    background: 'var(--ds-primary-tint, var(--surface))',
                    color: 'var(--accent)',
                  }}>
                    {tr('comments.currentVersion')}
                  </span>
                  {historyAt && (
                    <span className="muted" style={{ fontSize: 12 }}>
                      {relativeTime(historyAt)}
                      {' · '}{formatDateTime(historyAt)}
                    </span>
                  )}
                </div>
                <p className="comments-text" style={{ marginTop: 4 }}>
                  {historyOf.message}
                </p>
              </li>
            )}
            {[...history].reverse().map((entry, index) => (
              <li key={entry.version ?? index} style={{
                padding: '12px 0 12px 12px',
                borderTop: '1px solid var(--border)',
                borderLeft: '2px solid transparent',
              }}>
                <div style={{
                  display: 'flex', alignItems: 'baseline',
                  flexWrap: 'wrap', gap: '0 8px', lineHeight: 1.4,
                }}>
                  {entry.editedBy && (
                    <strong>{personDisplayName(
                      entry.editedBy, entry.editedBy, users)}</strong>
                  )}
                  {entry.editedAt && (
                    <span className="muted" style={{ fontSize: 12 }}>
                      {relativeTime(entry.editedAt)}
                      {' · '}{formatDateTime(entry.editedAt)}
                    </span>
                  )}
                </div>
                <p className="comments-text" style={{ marginTop: 4 }}>
                  {entry.message}
                </p>
              </li>
            ))}
          </ol>
        )}
      </Modal>
    </div>
  );
}
