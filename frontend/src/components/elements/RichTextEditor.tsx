import { useEffect, useRef, useState } from 'react';
import { Button, Input, Space, Tooltip } from 'antd';
import {
  BoldOutlined, CodeOutlined, CommentOutlined, ItalicOutlined,
  LinkOutlined,
  OrderedListOutlined, RedoOutlined, StrikethroughOutlined,
  UnderlineOutlined, UndoOutlined, UnorderedListOutlined,
} from '@ant-design/icons';
import { EditorContent, useEditor } from '@tiptap/react';
import StarterKit from '@tiptap/starter-kit';
import Link from '@tiptap/extension-link';
import { t as tr } from '../../i18n';
import { FormComponent, Locale, RichTextTool, resolveLabel } from '../../formspike/schema';
import {
  resolveRichTextConfig, richTextPlainText, safeRichTextHref,
} from '../../formspike/p0eElements';

// Adapter Tiptap (MIT) lazy-load: schema/giá trị HTML canonical của mình,
// editor chỉ là cơ học soạn thảo. Server sanitize lại mọi lần nộp.

const TOOL_ICONS: Partial<Record<RichTextTool, React.ReactNode>> = {
  bold: <BoldOutlined />, italic: <ItalicOutlined />,
  underline: <UnderlineOutlined />, strike: <StrikethroughOutlined />,
  bulletList: <UnorderedListOutlined />,
  orderedList: <OrderedListOutlined />, codeBlock: <CodeOutlined />,
  link: <LinkOutlined />, undo: <UndoOutlined />, redo: <RedoOutlined />,
};

const TOOL_LABEL_KEYS = {
  bold: 'element.richBold', italic: 'element.richItalic',
  underline: 'element.richUnderline', strike: 'element.richStrike',
  heading2: 'element.richHeading2', heading3: 'element.richHeading3',
  bulletList: 'element.richBulletList', orderedList: 'element.richOrderedList',
  blockquote: 'element.richBlockquote', codeBlock: 'element.richCodeBlock',
  link: 'element.richLink', undo: 'element.richUndo', redo: 'element.richRedo',
} as const;

export default function RichTextEditor(props: {
  component: FormComponent;
  value?: string;
  onChange?: (value: string) => void;
  disabled?: boolean;
  locale: Locale;
  placeholder?: string;
  id?: string;
}) {
  const cfg = resolveRichTextConfig(props.component);
  const tools = new Set(cfg.toolbar);
  const [linkOpen, setLinkOpen] = useState(false);
  const [linkUrl, setLinkUrl] = useState('');
  const lastEmitted = useRef<string>(props.value ?? '');
  const [, setTick] = useState(0);

  const editor = useEditor({
    extensions: [
      StarterKit.configure({
        bold: tools.has('bold') ? undefined : false,
        italic: tools.has('italic') ? undefined : false,
        underline: tools.has('underline') ? undefined : false,
        strike: tools.has('strike') ? undefined : false,
        heading: tools.has('heading2') || tools.has('heading3')
          ? { levels: [
              ...(tools.has('heading2') ? [2 as const] : []),
              ...(tools.has('heading3') ? [3 as const] : []),
            ] }
          : false,
        bulletList: tools.has('bulletList') ? undefined : false,
        orderedList: tools.has('orderedList') ? undefined : false,
        blockquote: tools.has('blockquote') ? undefined : false,
        codeBlock: tools.has('codeBlock') ? undefined : false,
        undoRedo: tools.has('undo') || tools.has('redo') ? undefined : false,
        link: false,
      }),
      ...(tools.has('link')
        ? [Link.configure({
            openOnClick: false, autolink: false, linkOnPaste: false,
            HTMLAttributes: { rel: 'noopener noreferrer' },
            isAllowedUri: (url) => safeRichTextHref(url) !== null,
          })]
        : []),
    ],
    content: props.value ?? '',
    editable: !props.disabled,
    editorProps: {
      attributes: {
        'data-testid': 'antd-rich-text',
        role: 'textbox', 'aria-multiline': 'true',
        'aria-label': resolveLabel(props.component.label, props.locale),
        ...(props.id ? { id: props.id } : {}),
        class: 'p0e-rich-content',
        style: `min-height:${cfg.minHeight}px`,
      },
    },
    onUpdate: ({ editor: ed }) => {
      const html = richTextPlainText(ed.getHTML()) === '' ? '' : ed.getHTML();
      lastEmitted.current = html;
      props.onChange?.(html);
      setTick((n) => n + 1);
    },
    onSelectionUpdate: () => setTick((n) => n + 1),
  });

  useEffect(() => {
    editor?.setEditable(!props.disabled);
  }, [editor, props.disabled]);

  useEffect(() => {
    if (!editor) return;
    const next = props.value ?? '';
    if (next !== lastEmitted.current && next !== editor.getHTML()) {
      lastEmitted.current = next;
      editor.commands.setContent(next, { emitUpdate: false });
    }
  }, [editor, props.value]);

  if (!editor) return null;

  const run = (tool: RichTextTool) => {
    const chain = editor.chain().focus();
    switch (tool) {
      case 'bold': chain.toggleBold().run(); break;
      case 'italic': chain.toggleItalic().run(); break;
      case 'underline': chain.toggleUnderline().run(); break;
      case 'strike': chain.toggleStrike().run(); break;
      case 'heading2': chain.toggleHeading({ level: 2 }).run(); break;
      case 'heading3': chain.toggleHeading({ level: 3 }).run(); break;
      case 'bulletList': chain.toggleBulletList().run(); break;
      case 'orderedList': chain.toggleOrderedList().run(); break;
      case 'blockquote': chain.toggleBlockquote().run(); break;
      case 'codeBlock': chain.toggleCodeBlock().run(); break;
      case 'undo': chain.undo().run(); break;
      case 'redo': chain.redo().run(); break;
      case 'link': {
        const current = editor.getAttributes('link').href as string | undefined;
        setLinkUrl(current ?? '');
        setLinkOpen((open) => !open);
        break;
      }
    }
  };

  const isActive = (tool: RichTextTool): boolean => {
    switch (tool) {
      case 'heading2': return editor.isActive('heading', { level: 2 });
      case 'heading3': return editor.isActive('heading', { level: 3 });
      case 'bulletList': return editor.isActive('bulletList');
      case 'orderedList': return editor.isActive('orderedList');
      case 'blockquote': return editor.isActive('blockquote');
      case 'codeBlock': return editor.isActive('codeBlock');
      case 'link': return editor.isActive('link');
      case 'undo': case 'redo': return false;
      default: return editor.isActive(tool);
    }
  };

  const plainLength = richTextPlainText(props.value ?? editor.getHTML()).length;
  const empty = plainLength === 0;

  return (
    <div className="p0e-rich">
      <Space size={4} wrap className="p0e-rich-toolbar" role="toolbar"
        aria-label={tr('element.toolbar')}>
        {cfg.toolbar.map((tool) => (
          <Tooltip key={tool} title={tr(TOOL_LABEL_KEYS[tool])}>
            <Button
              size="small"
              disabled={props.disabled
                || (tool === 'undo' && !editor.can().undo())
                || (tool === 'redo' && !editor.can().redo())}
              type={isActive(tool) ? 'primary' : 'default'}
              aria-label={tr(TOOL_LABEL_KEYS[tool])}
              aria-pressed={isActive(tool)}
              onClick={() => run(tool)}
            >
              {TOOL_ICONS[tool] ?? (tool === 'heading2' ? 'H2'
                : tool === 'heading3' ? 'H3' : <CommentOutlined />)}
            </Button>
          </Tooltip>
        ))}
      </Space>
      {linkOpen && tools.has('link') ? (
        <Space.Compact className="p0e-rich-linkrow">
          <Input
            value={linkUrl} disabled={props.disabled}
            placeholder={tr('element.linkUrl')} aria-label={tr('element.linkUrl')}
            onChange={(e) => setLinkUrl(e.target.value)}
            onPressEnter={() => {
              const href = safeRichTextHref(linkUrl);
              if (href) {
                editor.chain().focus().extendMarkRange('link')
                  .setLink({ href }).run();
              }
              setLinkOpen(false);
            }}
          />
          <Button
            disabled={props.disabled || !safeRichTextHref(linkUrl)}
            onClick={() => {
              const href = safeRichTextHref(linkUrl);
              if (href) {
                editor.chain().focus().extendMarkRange('link')
                  .setLink({ href }).run();
              }
              setLinkOpen(false);
            }}
          >
            {tr('element.applyLink')}
          </Button>
          <Button
            disabled={props.disabled || !editor.isActive('link')}
            onClick={() => {
              editor.chain().focus().unsetLink().run();
              setLinkOpen(false);
            }}
          >
            {tr('element.removeLink')}
          </Button>
        </Space.Compact>
      ) : null}
      <div className="p0e-rich-body">
        {empty && props.placeholder ? (
          <span className="p0e-rich-placeholder" aria-hidden>
            {props.placeholder}
          </span>
        ) : null}
        <EditorContent editor={editor} />
      </div>
      {cfg.maxLength ? (
        <div className={plainLength > cfg.maxLength
          ? 'p0e-rich-count p0e-rich-count-over' : 'p0e-rich-count'}>
          {tr('element.characters', [plainLength, cfg.maxLength])}
        </div>
      ) : null}
    </div>
  );
}
