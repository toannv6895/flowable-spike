// Composer rich text bình luận: contentEditable + toolbar icon-only
// phía trên ô nhập, chỉ hiện khi focus/có nội dung (gọn khi chưa viết). Định dạng:
// đậm/nghiêng/gạch chân/danh sách/liên kết/@nhắc tên/emoji/đính kèm.
// Dán (paste) chỉ nhận text thuần + tệp — HTML từ Word/web không vào
// editor; khi gửi, richText.editorHtmlToPayload cho payload contract
// ADR-0005: có định dạng -> bodyHtml allowlist hẹp, không định dạng
// -> body plain text như cũ.
import {
  useCallback, useEffect, useRef, useState,
} from 'react';
import { Avatar, Button, Popover } from 'antd';
import {
  BoldOutlined, CloseOutlined, ItalicOutlined, LinkOutlined,
  OrderedListOutlined, PaperClipOutlined, SendOutlined,
  SmileOutlined, UnderlineOutlined, UnorderedListOutlined,
} from '@ant-design/icons';
import { t as tr, useLocale } from '../../i18n';
import { IconBtn as UiIconBtn } from '../ui';
import { Btn, IconBtn as DsIconBtn } from '../../ui';
import {
  filterMentionUsers, formatFileSize, initialsOf, mentionQueryAt,
  type MentionUser,
} from './logic';
import {
  bodyToEditorHtml, editorHtmlToPayload, safeHref,
  type CommentBodyPayload,
} from './richText';

/** Backend CommentConstants.MAX_BODY_LENGTH. */
export const COMMENT_BODY_MAX = 4000;

const EMOJI_CHOICES = ['😀', '👍', '❤️', '😂', '🎉', '👀', '🙏', '✅'];

/** Icon @ vẽ nét SVG cùng hệ icon (antd không có mention icon;
 * constitution cấm glyph text làm icon). */
function MentionIcon() {
  return (
    <svg width="1em" height="1em" viewBox="0 0 24 24" fill="none"
      stroke="currentColor" strokeWidth="2" strokeLinecap="round"
      aria-hidden="true">
      <circle cx="12" cy="12" r="4" />
      <path d="M16 8v5a3 3 0 0 0 6 0v-1a10 10 0 1 0-4 8" />
    </svg>
  );
}

export interface RichComposerProps {
  users: MentionUser[];
  placeholder: string;
  submitLabel: string;
  initial?: string;
  initialBodyHtml?: string | null;
  autoFocus?: boolean;
  allowFiles?: boolean;
  busy?: boolean;
  narrow?: boolean;
  /** Danh sách chưa tải được / không có quyền: khóa viết. */
  disabled?: boolean;
  onSubmit: (payload: CommentBodyPayload, files: File[])
    => Promise<boolean>;
  onCancel?: () => void;
}

interface Formats {
  bold: boolean;
  italic: boolean;
  underline: boolean;
  bullet: boolean;
  ordered: boolean;
}

const NO_FORMATS: Formats = {
  bold: false, italic: false, underline: false,
  bullet: false, ordered: false,
};

export function RichComposer({
  users, placeholder, submitLabel, initial = '', initialBodyHtml,
  autoFocus,
  allowFiles = true, busy, narrow, disabled, onSubmit, onCancel,
}: RichComposerProps) {
  useLocale();
  const editorRef = useRef<HTMLDivElement>(null);
  const fileRef = useRef<HTMLInputElement>(null);
  const savedRange = useRef<Range | null>(null);
  const [focused, setFocused] = useState(false);
  const [hasContent, setHasContent] = useState(initial.trim() !== '');
  const [bodyLength, setBodyLength] = useState(0);
  const [files, setFiles] = useState<File[]>([]);
  const [mention, setMention] = useState<{ query: string } | null>(null);
  const [active, setActive] = useState(0);
  const [formats, setFormats] = useState<Formats>(NO_FORMATS);
  const [linkOpen, setLinkOpen] = useState(false);
  const [linkUrl, setLinkUrl] = useState('');
  const [linkError, setLinkError] = useState(false);
  const [emojiOpen, setEmojiOpen] = useState(false);

  const suggestions = mention
    ? filterMentionUsers(users, mention.query) : [];
  const tooLong = bodyLength > COMMENT_BODY_MAX;
  const toolbarVisible = !disabled
    && (focused || hasContent || linkOpen || emojiOpen);

  const currentPayload = useCallback((): CommentBodyPayload => {
    const editor = editorRef.current;
    return editor ? editorHtmlToPayload(editor.innerHTML) : { body: '' };
  }, []);

  const syncState = useCallback(() => {
    // Giới hạn 4000 tính trên text thuần, không tính thẻ HTML.
    const { body } = currentPayload();
    setHasContent(body.trim() !== '');
    setBodyLength(body.length);
  }, [currentPayload]);

  // Nạp nội dung sửa một lần: bodyHtml -> HTML subset đã sanitize,
  // plain cũ -> đoạn văn đã escape (bodyToEditorHtml). innerHTML ở
  // đây chỉ nhận chuỗi do serializer của mình sinh, không phải HTML
  // thô từ server/user.
  useEffect(() => {
    const editor = editorRef.current;
    if (!editor) return;
    editor.innerHTML = initial || initialBodyHtml
      ? bodyToEditorHtml(initial, initialBodyHtml) : '';
    syncState();
    if (autoFocus) {
      editor.focus();
      const selection = window.getSelection();
      if (selection) {
        selection.selectAllChildren(editor);
        selection.collapseToEnd();
      }
    }
    // Chỉ nạp lúc mount; initial đổi giữa chừng là composer khác.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const saveSelection = useCallback(() => {
    const selection = window.getSelection();
    const editor = editorRef.current;
    if (selection && selection.rangeCount > 0 && editor
      && editor.contains(selection.anchorNode)) {
      savedRange.current = selection.getRangeAt(0).cloneRange();
    }
  }, []);

  const restoreSelection = useCallback(() => {
    const editor = editorRef.current;
    if (!editor) return;
    editor.focus();
    const selection = window.getSelection();
    if (selection && savedRange.current) {
      selection.removeAllRanges();
      selection.addRange(savedRange.current);
    }
  }, []);

  const refreshFormats = useCallback(() => {
    try {
      setFormats({
        bold: document.queryCommandState('bold'),
        italic: document.queryCommandState('italic'),
        underline: document.queryCommandState('underline'),
        bullet: document.queryCommandState('insertUnorderedList'),
        ordered: document.queryCommandState('insertOrderedList'),
      });
    } catch {
      setFormats(NO_FORMATS);
    }
  }, []);

  const textBeforeCaret = useCallback((): string => {
    const selection = window.getSelection();
    const editor = editorRef.current;
    if (!selection || selection.rangeCount === 0 || !editor
      || !editor.contains(selection.anchorNode)) return '';
    const range = selection.getRangeAt(0).cloneRange();
    range.selectNodeContents(editor);
    range.setEnd(selection.anchorNode!, selection.anchorOffset);
    return range.toString();
  }, []);

  const syncMention = useCallback(() => {
    const before = textBeforeCaret();
    const found = mentionQueryAt(before, before.length);
    setMention(found ? { query: found.query } : null);
    setActive(0);
  }, [textBeforeCaret]);

  const exec = useCallback((command: string, value?: string) => {
    restoreSelection();
    // Sinh <b>/<i>/<u> thay vì span style để serializer gọn.
    document.execCommand('styleWithCSS', false, 'false');
    document.execCommand(command, false, value);
    saveSelection();
    refreshFormats();
    syncState();
  }, [restoreSelection, saveSelection, refreshFormats, syncState]);

  const insertText = useCallback((text: string) => {
    restoreSelection();
    document.execCommand('insertText', false, text);
    saveSelection();
    syncState();
  }, [restoreSelection, saveSelection, syncState]);

  const pickMention = useCallback((user: MentionUser) => {
    if (!mention) return;
    restoreSelection();
    const selection = window.getSelection() as Selection & {
      modify?: (alter: string, direction: string, granularity: string) => void;
    } | null;
    // Chọn ngược cụm "@query" rồi thay bằng "@userId ".
    if (selection?.modify) {
      for (let i = 0; i < mention.query.length + 1; i += 1) {
        selection.modify('extend', 'backward', 'character');
      }
    }
    document.execCommand('insertText', false, `@${user.id} `);
    setMention(null);
    saveSelection();
    syncState();
  }, [mention, restoreSelection, saveSelection, syncState]);

  const applyLink = useCallback(() => {
    const href = safeHref(linkUrl.trim());
    if (!href) { setLinkError(true); return; }
    setLinkError(false);
    setLinkOpen(false);
    setLinkUrl('');
    restoreSelection();
    const selection = window.getSelection();
    if (selection && selection.isCollapsed) {
      document.execCommand('insertText', false, href);
      const extendable = selection as Selection & {
        modify?: (a: string, d: string, g: string) => void;
      };
      if (extendable.modify) {
        for (let i = 0; i < href.length; i += 1) {
          extendable.modify('extend', 'backward', 'character');
        }
      }
    }
    document.execCommand('createLink', false, href);
    // Đưa con trỏ ra cuối link để gõ tiếp không dính định dạng link.
    selection?.collapseToEnd();
    saveSelection();
    syncState();
  }, [linkUrl, restoreSelection, saveSelection, syncState]);

  const submit = useCallback(async () => {
    const payload = currentPayload();
    if (!payload.body.trim() || busy || disabled
      || payload.body.length > COMMENT_BODY_MAX) {
      return;
    }
    if (await onSubmit(payload, files)) {
      const editor = editorRef.current;
      if (editor) editor.innerHTML = '';
      setFiles([]);
      setMention(null);
      syncState();
    }
  }, [currentPayload, busy, disabled, onSubmit, files, syncState]);

  const addFiles = useCallback((incoming: File[]) => {
    if (incoming.length > 0) {
      setFiles((current) => [...current, ...incoming]);
    }
  }, []);

  const toolButton = (
    label: string, dataIcon: string, icon: React.ReactNode,
    onClick: () => void, activeState?: boolean,
  ) => (
    <DsIconBtn key={label} label={label} size="sm"
      dataIcon={`domain:${dataIcon}`} icon={icon}
      active={activeState} disabled={busy || disabled}
      onMouseDown={(e) => { e.preventDefault(); saveSelection(); }}
      onClick={onClick} />
  );

  return (
    <div className="comments-composer">
      <div className="comments-composer-box">
        {toolbarVisible && (
          <div className="comments-rich-toolbar" role="toolbar"
            aria-label={tr('comments.formatToolbar')}>
            {toolButton(tr('comments.bold'), 'rich-bold',
              <BoldOutlined />, () => exec('bold'), formats.bold)}
            {toolButton(tr('comments.italic'), 'rich-italic',
              <ItalicOutlined />, () => exec('italic'), formats.italic)}
            {toolButton(tr('comments.underline'), 'rich-underline',
              <UnderlineOutlined />, () => exec('underline'),
              formats.underline)}
            <span className="comments-rich-sep" aria-hidden />
            {toolButton(tr('comments.bulletList'), 'rich-bullet-list',
              <UnorderedListOutlined />,
              () => exec('insertUnorderedList'), formats.bullet)}
            {toolButton(tr('comments.numberedList'), 'rich-numbered-list',
              <OrderedListOutlined />,
              () => exec('insertOrderedList'), formats.ordered)}
            <span className="comments-rich-sep" aria-hidden />
            <Popover trigger="click" placement="topLeft" open={linkOpen}
              onOpenChange={(open) => {
                setLinkOpen(open);
                if (open) saveSelection();
                if (!open) setLinkError(false);
              }}
              content={(
                <div className="comments-rich-linkbox">
                  <input
                    className="comments-rich-linkinput"
                    type="url"
                    value={linkUrl}
                    placeholder={tr('comments.linkPlaceholder')}
                    aria-label={tr('comments.linkPlaceholder')}
                    aria-invalid={linkError || undefined}
                    autoFocus
                    onChange={(e) => {
                      setLinkUrl(e.target.value);
                      setLinkError(false);
                    }}
                    onKeyDown={(e) => {
                      if (e.key === 'Enter') {
                        e.preventDefault();
                        applyLink();
                      }
                    }}
                  />
                  <Button size="small" type="primary"
                    style={narrow ? { minHeight: 40 } : undefined}
                    onClick={applyLink}>
                    {tr('comments.applyLink')}
                  </Button>
                  {linkError && (
                    <span className="comments-rich-linkerror" role="alert">
                      {tr('comments.invalidLink')}
                    </span>
                  )}
                </div>
              )}>
              <span style={{ display: 'inline-flex' }}>
                {toolButton(tr('comments.link'), 'link',
                  <LinkOutlined />, () => undefined)}
              </span>
            </Popover>
            {toolButton(tr('comments.mention'), 'rich-mention',
              <MentionIcon />, () => {
                insertText('@');
                syncMention();
              })}
            <Popover trigger="click" placement="topLeft" open={emojiOpen}
              onOpenChange={(open) => {
                setEmojiOpen(open);
                if (open) saveSelection();
              }}
              content={(
                <div className="comments-reaction-picker">
                  {EMOJI_CHOICES.map((emoji) => (
                    <Btn variant="ghost" key={emoji} type="button"
                      aria-label={tr('comments.reaction', [emoji])}
                      title={tr('comments.reaction', [emoji])}
                      onMouseDown={(e) => e.preventDefault()}
                      onClick={() => {
                        setEmojiOpen(false);
                        insertText(emoji);
                      }}>
                      {emoji}
                    </Btn>
                  ))}
                </div>
              )}>
              <span style={{ display: 'inline-flex' }}>
                {toolButton(tr('comments.emoji'), 'rich-emoji',
                  <SmileOutlined />, () => undefined)}
              </span>
            </Popover>
            {allowFiles && toolButton(
              tr('comments.attachFile'), 'attach',
              <PaperClipOutlined />, () => fileRef.current?.click())}
          </div>
        )}
        <div
          ref={editorRef}
          className="comments-rich-editor"
          role="textbox"
          aria-multiline="true"
          aria-label={placeholder}
          aria-disabled={disabled || undefined}
          data-placeholder={placeholder}
          data-empty={!hasContent || undefined}
          contentEditable={!disabled}
          suppressContentEditableWarning
          onFocus={() => {
            setFocused(true);
            document.execCommand('styleWithCSS', false, 'false');
            refreshFormats();
          }}
          onBlur={() => {
            saveSelection();
            window.setTimeout(() => {
              setFocused(false);
              setMention(null);
            }, 150);
          }}
          onInput={() => { syncState(); syncMention(); refreshFormats(); }}
          onKeyUp={() => { saveSelection(); refreshFormats(); }}
          onMouseUp={() => { saveSelection(); refreshFormats(); syncMention(); }}
          onPaste={(e) => {
            e.preventDefault();
            const pastedFiles = Array.from(e.clipboardData.files ?? []);
            if (allowFiles && pastedFiles.length > 0) addFiles(pastedFiles);
            const text = e.clipboardData.getData('text/plain');
            if (text) {
              document.execCommand('insertText', false, text);
              saveSelection();
              syncState();
              syncMention();
            }
          }}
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
                pickMention(suggestions[active]);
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
                <Btn variant="ghost" type="button" role="option"
                  aria-selected={index === active}
                  className={index === active ? 'active' : undefined}
                  onMouseDown={(e) => {
                    e.preventDefault();
                    pickMention(user);
                  }}>
                  <Avatar size={22} className="comments-avatar">
                    {initialsOf(user.label)}
                  </Avatar>
                  <span>{user.label}</span>
                  <span className="comments-mention-id">@{user.id}</span>
                </Btn>
              </li>
            ))}
          </ul>
        )}
      </div>
      {allowFiles && (
        <input ref={fileRef} type="file" multiple hidden
          aria-label={tr('comments.attachFile')}
          onChange={(e) => {
            addFiles(Array.from(e.target.files ?? []));
            e.target.value = '';
          }} />
      )}
      {files.length > 0 && (
        <ul className="comments-file-chips">
          {files.map((file, index) => (
            <li key={`${file.name}-${index}`}>
              <PaperClipOutlined aria-hidden />
              <span title={file.name}>{file.name}</span>
              <span className="muted">{formatFileSize(file.size)}</span>
              <UiIconBtn label={tr('comments.removeFile', [file.name])}
                onClick={() => setFiles(files.filter((_, i) => i !== index))}>
                <CloseOutlined />
              </UiIconBtn>
            </li>
          ))}
        </ul>
      )}
      <div className="comments-composer-actions">
        {tooLong && (
          <span className="comments-rich-too-long" role="alert">
            {tr('comments.tooLong', [COMMENT_BODY_MAX])}
          </span>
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
          loading={busy} disabled={disabled || !hasContent || tooLong}
          onClick={() => void submit()}>
          {submitLabel}
        </Button>
      </div>
    </div>
  );
}
