import { useEffect, useRef, useState } from 'react';
import { observer } from 'mobx-react-lite';
import { registerFormItem, registerRenderer } from './amis-selective';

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

// --- Wizard -----------------------------------------------------------------
// Không dùng amis wizard (mỗi bước một FormStore riêng, biến không phẳng
// trong form ngoài). Renderer này vẽ thanh bước bằng amis Steps, chỉ mount
// body bước hiện tại qua props.render nên field đăng ký vào form ngoài.
// Giá trị bước đã qua vẫn nằm trong form data khi chuyển bước.

interface WizardStep {
  title: string;
  body: unknown;
}

interface WizardProps {
  title?: string;
  steps?: WizardStep[];
  prevLabel?: string;
  nextLabel?: string;
  disabled?: boolean;
  render?: (
    region: string, node: unknown, props?: Record<string, unknown>,
  ) => React.ReactNode;
  // Props form cha truyền xuống (amis Form.renderChild): phải forward
  // xuống body bước như panel/tabs làm, field mới đăng ký vào form ngoài.
  formStore?: unknown;
  onChange?: unknown;
  onBulkChange?: unknown;
  addHook?: unknown;
  removeHook?: unknown;
  renderFormItems?: unknown;
  formMode?: unknown;
  formHorizontal?: unknown;
  formLabelAlign?: unknown;
  formLabelWidth?: unknown;
  controlWidth?: unknown;
}

function Wizard(props: WizardProps) {
  const steps = props.steps ?? [];
  const [current, setCurrent] = useState(0);
  const index = Math.max(0, Math.min(current, steps.length - 1));
  if (steps.length === 0) {
    return null;
  }
  return (
    <div>
      {props.title && <h4 style={{ margin: '8px 0' }}>{props.title}</h4>}
      {props.render?.('steps', {
        type: 'steps',
        steps: steps.map((step) => ({ title: step.title })),
        value: index,
      })}
      <div style={{ marginTop: 12 }}>
        {props.render?.(`step-${index}`, steps[index].body, {
          formStore: props.formStore,
          onChange: props.onChange,
          onBulkChange: props.onBulkChange,
          addHook: props.addHook,
          removeHook: props.removeHook,
          renderFormItems: props.renderFormItems,
          formMode: props.formMode,
          formHorizontal: props.formHorizontal,
          formLabelAlign: props.formLabelAlign,
          formLabelWidth: props.formLabelWidth,
          controlWidth: props.controlWidth,
        })}
      </div>
      <div style={{ display: 'flex', gap: 8, marginTop: 12 }}>
        <button type="button" className="btn secondary"
          disabled={props.disabled || index === 0}
          onClick={() => setCurrent(index - 1)}>
          {props.prevLabel ?? 'Previous'}
        </button>
        <button type="button" className="btn secondary"
          disabled={props.disabled || index >= steps.length - 1}
          onClick={() => setCurrent(index + 1)}>
          {props.nextLabel ?? 'Next'}
        </button>
        <span className="muted" style={{ alignSelf: 'center', fontSize: 12 }}>
          {index + 1}/{steps.length}
        </span>
      </div>
    </div>
  );
}

// --- Chart SVG nhẹ ------------------------------------------------------------
// Thay amis chart (kéo echarts ~1 MB) bằng SVG tự vẽ bar/line cho dữ liệu
// tĩnh {label, value}. Không tooltip/zoom/legend tương tác.

interface ChartProps {
  title?: string;
  chartType?: 'bar' | 'line';
  points?: { label: string; value: number }[];
}

const CHART_WIDTH = 560;
const CHART_HEIGHT = 240;
const CHART_PAD = { top: 24, right: 16, bottom: 36, left: 44 };

function Chart(props: ChartProps) {
  const data = (Array.isArray(props.points) ? props.points : []).filter((point) => Number.isFinite(point.value));
  const chartType = props.chartType ?? 'bar';
  const max = Math.max(0, ...data.map((point) => point.value));
  const min = Math.min(0, ...data.map((point) => point.value));
  const range = max - min || 1;
  const plotW = CHART_WIDTH - CHART_PAD.left - CHART_PAD.right;
  const plotH = CHART_HEIGHT - CHART_PAD.top - CHART_PAD.bottom;
  const y = (value: number) => CHART_PAD.top + ((max - value) / range) * plotH;
  const slot = data.length > 0 ? plotW / data.length : plotW;
  const summary = data.map((point) => `${point.label}: ${point.value}`).join(', ');
  return (
    <figure style={{ margin: 0 }}>
      {props.title && <figcaption style={{ fontWeight: 600 }}>{props.title}</figcaption>}
      <svg viewBox={`0 0 ${CHART_WIDTH} ${CHART_HEIGHT}`} role="img"
        aria-label={`${props.title ?? 'Chart'} (${chartType}): ${summary}`}
        style={{ width: '100%', maxWidth: CHART_WIDTH, height: 'auto' }}>
        <line x1={CHART_PAD.left} y1={y(0)} x2={CHART_WIDTH - CHART_PAD.right}
          y2={y(0)} stroke="#a1a1aa" strokeWidth={1} />
        <text x={CHART_PAD.left - 6} y={y(max) + 4} textAnchor="end"
          fontSize={11} fill="#71717a">{max}</text>
        <text x={CHART_PAD.left - 6} y={y(min) + 4} textAnchor="end"
          fontSize={11} fill="#71717a">{min}</text>
        {chartType === 'bar' && data.map((point, i) => {
          const barW = Math.min(56, slot * 0.6);
          const x = CHART_PAD.left + slot * i + (slot - barW) / 2;
          const top = y(Math.max(0, point.value));
          const height = Math.max(1, Math.abs(y(point.value) - y(0)));
          return (
            <g key={i}>
              <rect x={x} y={top} width={barW} height={height} fill="#2563eb" rx={3} />
              <text x={x + barW / 2} y={top - 4} textAnchor="middle"
                fontSize={11} fill="currentColor">{point.value}</text>
            </g>
          );
        })}
        {chartType === 'line' && data.length > 0 && (
          <>
            <polyline fill="none" stroke="#2563eb" strokeWidth={2}
              points={data.map((point, i) =>
                `${CHART_PAD.left + slot * i + slot / 2},${y(point.value)}`).join(' ')} />
            {data.map((point, i) => (
              <g key={i}>
                <circle cx={CHART_PAD.left + slot * i + slot / 2}
                  cy={y(point.value)} r={3.5} fill="#2563eb" />
                <text x={CHART_PAD.left + slot * i + slot / 2}
                  y={y(point.value) - 8} textAnchor="middle"
                  fontSize={11} fill="currentColor">{point.value}</text>
              </g>
            ))}
          </>
        )}
        {data.map((point, i) => (
          <text key={`label-${i}`}
            x={CHART_PAD.left + slot * i + slot / 2}
            y={CHART_HEIGHT - 12} textAnchor="middle"
            fontSize={11} fill="#71717a">
            {point.label}
          </text>
        ))}
      </svg>
    </figure>
  );
}

// --- Validation panel ---------------------------------------------------------
// Đọc lỗi trực tiếp từ formStore của amis (form renderer truyền formStore
// xuống component con); observer để cập nhật khi validation chạy.

interface FormItemLike {
  name?: string;
  label?: string;
  errors?: string[];
}

interface ValidationPanelProps {
  title?: string;
  emptyText?: string;
  formStore?: { items?: FormItemLike[] };
}

const ValidationPanel = observer(function ValidationPanel(
  props: ValidationPanelProps,
) {
  const items = props.formStore?.items ?? [];
  const failures = items.filter((item) => item.errors && item.errors.length > 0);
  return (
    <div className={`alert ${failures.length > 0 ? 'error' : 'info'}`}
      role={failures.length > 0 ? 'alert' : undefined}
      // Màu chữ tường minh: class alert của app theo theme tối khiến chữ
      // hồng nhạt trên nền hồng nhạt trong vùng amis nền trắng.
      style={{ margin: '8px 0', color: failures.length > 0 ? '#7f1d1d' : '#1e3a8a' }}>
      {props.title && <div style={{ fontWeight: 600 }}>{props.title}</div>}
      {failures.length === 0 ? (
        <div>{props.emptyText ?? 'No validation errors.'}</div>
      ) : (
        <ul style={{ margin: '4px 0 0', paddingLeft: 18 }}>
          {failures.map((item, i) => (
            <li key={`${item.name ?? i}`}>
              <strong>{item.label || item.name}</strong>
              {': '}
              {item.errors!.join('; ')}
            </li>
          ))}
        </ul>
      )}
    </div>
  );
});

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
  registerRenderer({
    type: 'flw-wizard',
    component: Wizard as never,
  });
  registerRenderer({
    type: 'flw-chart',
    component: Chart as never,
  });
  registerRenderer({
    type: 'flw-validation-panel',
    component: ValidationPanel as never,
  });
}
