import { useEffect, useRef, useState } from 'react';
import { registerFormItem } from './amis-selective';

// Custom renderer nhẹ cho richText/signature:
// - richText: contentEditable + toolbar execCommand (bold/italic/underline/
//   danh sách/link), giá trị là chuỗi HTML. Không dùng input-rich-text của
//   amis vì nó kéo tinymce rất nặng vào bundle. Mức hỗ trợ: định dạng cơ
//   bản, paste bị ép về plain text để tránh HTML rác/script từ clipboard.
//   HTML lưu trữ vẫn cần backend sanitize khi hiển thị lại ở nơi khác.
// - signature: canvas vẽ bằng chuột/cảm ứng, giá trị là data URL PNG,
//   có nút xoá; giá trị có sẵn (data URL) được vẽ lại lên canvas.

interface RichTextProps {
  value?: string;
  onChange?: (value: string) => void;
  disabled?: boolean;
  placeholder?: string;
}

const TOOLBAR: { command: string; label: string; title: string }[] = [
  { command: 'bold', label: 'B', title: 'Đậm' },
  { command: 'italic', label: 'I', title: 'Nghiêng' },
  { command: 'underline', label: 'U', title: 'Gạch chân' },
  { command: 'insertUnorderedList', label: '• List', title: 'Danh sách' },
  { command: 'insertOrderedList', label: '1. List', title: 'Danh sách số' },
];

function normalizeHtml(html: string): string {
  const trimmed = html.trim();
  return trimmed === '<br>' || trimmed === '<div><br></div>' ? '' : html;
}

function RichText(props: RichTextProps) {
  const editorRef = useRef<HTMLDivElement>(null);
  const focusedRef = useRef(false);

  // Đồng bộ giá trị từ ngoài (initialData/preview giữ dữ liệu) khi không
  // đang gõ, tránh nhảy con trỏ.
  useEffect(() => {
    const editor = editorRef.current;
    if (editor && !focusedRef.current && editor.innerHTML !== (props.value ?? '')) {
      editor.innerHTML = props.value ?? '';
    }
  }, [props.value]);

  const emit = () => {
    if (editorRef.current) {
      props.onChange?.(normalizeHtml(editorRef.current.innerHTML));
    }
  };

  const runCommand = (command: string) => {
    editorRef.current?.focus();
    document.execCommand(command, false);
    emit();
  };

  const addLink = () => {
    const url = window.prompt('URL liên kết (https://…)');
    if (url && /^https?:\/\//i.test(url)) {
      editorRef.current?.focus();
      document.execCommand('createLink', false, url);
      emit();
    }
  };

  return (
    <div style={{
      border: '1px solid var(--border, #d4d4d8)', borderRadius: 6, overflow: 'hidden',
    }}>
      <div style={{
        display: 'flex', gap: 4, padding: 4, flexWrap: 'wrap',
        borderBottom: '1px solid var(--border, #d4d4d8)',
      }}>
        {TOOLBAR.map((item) => (
          <button key={item.command} type="button" title={item.title}
            disabled={props.disabled}
            style={{ padding: '2px 8px', cursor: 'pointer' }}
            onMouseDown={(event) => event.preventDefault()}
            onClick={() => runCommand(item.command)}>
            {item.label}
          </button>
        ))}
        <button type="button" title="Chèn liên kết" disabled={props.disabled}
          style={{ padding: '2px 8px', cursor: 'pointer' }}
          onMouseDown={(event) => event.preventDefault()}
          onClick={addLink}>
          Link
        </button>
      </div>
      <div
        ref={editorRef}
        contentEditable={!props.disabled}
        suppressContentEditableWarning
        role="textbox"
        aria-multiline="true"
        data-placeholder={props.placeholder ?? ''}
        style={{ minHeight: 90, padding: '8px 10px', outline: 'none' }}
        onFocus={() => { focusedRef.current = true; }}
        onBlur={() => { focusedRef.current = false; emit(); }}
        onInput={emit}
        onPaste={(event) => {
          // Ép paste về plain text: không nhận HTML/script từ clipboard.
          event.preventDefault();
          const text = event.clipboardData.getData('text/plain');
          document.execCommand('insertText', false, text);
          emit();
        }}
      />
    </div>
  );
}

interface SignatureProps {
  value?: string;
  onChange?: (value: string) => void;
  disabled?: boolean;
}

const SIGNATURE_WIDTH = 420;
const SIGNATURE_HEIGHT = 160;

function Signature(props: SignatureProps) {
  const canvasRef = useRef<HTMLCanvasElement>(null);
  const drawingRef = useRef(false);
  const dirtyRef = useRef(false);
  const [hasInk, setHasInk] = useState(Boolean(props.value));

  // Vẽ lại chữ ký có sẵn (initialData) khi giá trị đổi từ ngoài và người
  // dùng chưa vẽ đè trong phiên này.
  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas || dirtyRef.current) return;
    const context = canvas.getContext('2d');
    if (!context) return;
    context.clearRect(0, 0, canvas.width, canvas.height);
    setHasInk(Boolean(props.value));
    if (props.value && props.value.startsWith('data:image/')) {
      const image = new Image();
      image.onload = () => context.drawImage(image, 0, 0, canvas.width, canvas.height);
      image.src = props.value;
    }
  }, [props.value]);

  const position = (event: React.PointerEvent<HTMLCanvasElement>) => {
    const rect = event.currentTarget.getBoundingClientRect();
    return {
      x: (event.clientX - rect.left) * (SIGNATURE_WIDTH / rect.width),
      y: (event.clientY - rect.top) * (SIGNATURE_HEIGHT / rect.height),
    };
  };

  const start = (event: React.PointerEvent<HTMLCanvasElement>) => {
    if (props.disabled) return;
    const context = canvasRef.current?.getContext('2d');
    if (!context) return;
    drawingRef.current = true;
    dirtyRef.current = true;
    event.currentTarget.setPointerCapture(event.pointerId);
    const { x, y } = position(event);
    context.beginPath();
    context.moveTo(x, y);
  };

  const move = (event: React.PointerEvent<HTMLCanvasElement>) => {
    if (!drawingRef.current || props.disabled) return;
    const context = canvasRef.current?.getContext('2d');
    if (!context) return;
    const { x, y } = position(event);
    context.lineWidth = 2;
    context.lineCap = 'round';
    context.strokeStyle = '#111827';
    context.lineTo(x, y);
    context.stroke();
    setHasInk(true);
  };

  const finish = () => {
    if (!drawingRef.current) return;
    drawingRef.current = false;
    const canvas = canvasRef.current;
    if (canvas) {
      props.onChange?.(canvas.toDataURL('image/png'));
    }
  };

  const clear = () => {
    const canvas = canvasRef.current;
    const context = canvas?.getContext('2d');
    if (canvas && context) {
      context.clearRect(0, 0, canvas.width, canvas.height);
    }
    dirtyRef.current = true;
    setHasInk(false);
    props.onChange?.('');
  };

  return (
    <div>
      <canvas
        ref={canvasRef}
        width={SIGNATURE_WIDTH}
        height={SIGNATURE_HEIGHT}
        style={{
          width: '100%', maxWidth: SIGNATURE_WIDTH, height: SIGNATURE_HEIGHT,
          border: '1px solid var(--border, #d4d4d8)', borderRadius: 6,
          background: '#fff', touchAction: 'none',
          cursor: props.disabled ? 'default' : 'crosshair',
        }}
        onPointerDown={start}
        onPointerMove={move}
        onPointerUp={finish}
        onPointerLeave={finish}
      />
      <div style={{ marginTop: 6 }}>
        <button type="button" disabled={props.disabled || !hasInk}
          style={{ padding: '4px 12px', cursor: 'pointer' }} onClick={clear}>
          Xoá chữ ký
        </button>
        {!hasInk && (
          <span style={{ marginLeft: 8, color: '#71717a', fontSize: 12 }}>
            Vẽ chữ ký vào khung trên.
          </span>
        )}
      </div>
    </div>
  );
}

let registered = false;

export function registerCustomRenderers(): void {
  if (registered) {
    return;
  }
  registered = true;
  registerFormItem({
    type: 'flw-rich-text',
    isFormItem: true,
    component: RichText as never,
  });
  registerFormItem({
    type: 'flw-signature',
    isFormItem: true,
    component: Signature as never,
  });
}
