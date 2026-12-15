import { useEffect, useRef, useState } from 'react';
import { observer } from 'mobx-react-lite';
import { registerFormItem, registerRenderer } from './amis-selective';
import {
  caseInstanceFormUrl,
  fileDownloadUrl,
  FILES_URL,
  IDENTITY_GROUPS_URL,
  processInstanceFormUrl,
  taskFormUrl,
} from './constants';
import {
  extractFileRefs,
  FileRef,
  identityItemsToOptions,
  normalizeFileList,
  toFileRef,
} from './normalize';
import { FormComponent, Locale } from './schema';
import { StepValidationError, validateWizardStep } from './wizard';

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
  /** Schema gốc từng bước (adapter truyền) để validate khi bấm Next. */
  validationSteps?: FormComponent[][];
  flwLocale?: Locale;
  /** Data scope amis + formStore: nguồn giá trị form hiện tại. */
  data?: Record<string, unknown>;
  render?: (
    region: string, node: unknown, props?: Record<string, unknown>,
  ) => React.ReactNode;
  // Props form cha truyền xuống (amis Form.renderChild): phải forward
  // xuống body bước như panel/tabs làm, field mới đăng ký vào form ngoài.
  formStore?: { data?: Record<string, unknown> } & Record<string, unknown>;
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
  const [stepErrors, setStepErrors] = useState<StepValidationError[]>([]);
  const index = Math.max(0, Math.min(current, steps.length - 1));
  if (steps.length === 0) {
    return null;
  }
  // Next: validate required/type/requiredWhen của bước hiện tại theo giá
  // trị form hiện tại; lỗi thì chặn và hiện tại bước. Back không validate.
  const goNext = () => {
    const values = props.formStore?.data ?? props.data ?? {};
    const errors = validateWizardStep(
      props.validationSteps?.[index] ?? [], values, props.flwLocale ?? 'vi');
    setStepErrors(errors);
    if (errors.length === 0) {
      setCurrent(index + 1);
    }
  };
  const goPrev = () => {
    setStepErrors([]);
    setCurrent(index - 1);
  };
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
      {stepErrors.length > 0 && (
        <div className="alert error" role="alert"
          style={{ marginTop: 12, color: '#7f1d1d' }}>
          <ul style={{ margin: 0, paddingLeft: 18 }}>
            {stepErrors.map((error, i) => (
              <li key={`${error.variable ?? i}`}>
                <strong>{error.label}</strong>{': '}{error.message}
              </li>
            ))}
          </ul>
        </div>
      )}
      <div style={{ display: 'flex', gap: 8, marginTop: 12 }}>
        <button type="button" className="btn secondary"
          disabled={props.disabled || index === 0}
          onClick={goPrev}>
          {props.prevLabel ?? 'Previous'}
        </button>
        <button type="button" className="btn secondary"
          disabled={props.disabled || index >= steps.length - 1}
          onClick={goNext}>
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


// --- Parity components (+12) ------------------------------------------------
// taskList/processList/caseList/queryTable/masterDetail: bảng dữ liệu lấy
// qua env.fetcher (identity header). documentGallery/pdfViewer tải blob
// qua env.fetchBlob. iframe ép sandbox. groupOfPeople là form item.

interface FetcherResult {
  status?: number;
  data?: {
    status?: number;
    msg?: string;
    data?: unknown;
    items?: unknown;
    options?: unknown;
    total?: unknown;
  };
}

interface EnvLike {
  fetcher?: (config: {
    url: string; method?: string; data?: unknown;
  }) => Promise<FetcherResult>;
  fetchBlob?: (url: string) => Promise<Blob>;
  flwOpenWorkItem?: (item: {
    kind: 'task' | 'process' | 'case';
    id: string;
    row?: Record<string, unknown>;
  }) => void;
}

interface TableColumn {
  name: string;
  label: string;
  cellType?: 'badge' | 'link';
  linkTemplate?: string;
}

type Row = Record<string, unknown>;

function unwrapPayload(result: FetcherResult): unknown {
  const envelope = result.data as Record<string, unknown> | undefined;
  if (envelope && typeof envelope === 'object' && 'data' in envelope
    && envelope.data !== undefined) {
    return envelope.data;
  }
  return envelope ?? result;
}

function extractRows(payload: unknown): Row[] {
  const list = Array.isArray(payload)
    ? payload
    : payload && typeof payload === 'object'
      ? ((payload as Row).items ?? (payload as Row).options)
      : undefined;
  return Array.isArray(list)
    ? list.filter((row): row is Row =>
        typeof row === 'object' && row !== null && !Array.isArray(row))
    : [];
}

function extractTotal(payload: unknown, fallback: number): number {
  const total = payload && typeof payload === 'object'
    ? (payload as Row).total
    : undefined;
  return typeof total === 'number' ? total : fallback;
}

async function fetchPayload(
  env: EnvLike | undefined,
  config: { url: string; method?: string; data?: unknown },
): Promise<unknown> {
  if (!env?.fetcher) {
    throw new Error('Không có fetcher (env) để tải dữ liệu.');
  }
  const result = await env.fetcher(config);
  if ((result.data?.status ?? 0) !== 0) {
    throw new Error(result.data?.msg ?? `HTTP ${result.status ?? '?'}`);
  }
  return unwrapPayload(result);
}

function formatCell(value: unknown): string {
  if (value === null || value === undefined) return '';
  if (typeof value === 'boolean') return value ? 'true' : 'false';
  if (typeof value === 'object') return JSON.stringify(value);
  return String(value);
}

function linkFromTemplate(template: string, row: Row): string {
  return template.replace(
    /\$?\{([A-Za-z_$][A-Za-z0-9_$]*)\}/g,
    (_match, field: string) => encodeURIComponent(formatCell(row[field])),
  );
}

interface ListTexts {
  title?: string;
  emptyText?: string;
  loadingText?: string;
  errorPrefix?: string;
  openLabel?: string;
  prevLabel?: string;
  nextLabel?: string;
  flwLocale?: Locale;
  env?: EnvLike;
  data?: Record<string, unknown>;
}

function DataTable(props: {
  columns: TableColumn[];
  rows: Row[];
  emptyText?: string;
  selectedIndex?: number | null;
  onRowClick?: (row: Row, index: number) => void;
  renderAction?: (row: Row, index: number) => React.ReactNode;
  actionLabel?: string;
}) {
  const columns = props.columns.length > 0
    ? props.columns
    : [{ name: 'label', label: 'Label' }, { name: 'value', label: 'Value' }];
  if (props.rows.length === 0) {
    return <p className="muted" style={{ margin: '6px 0' }}>{props.emptyText}</p>;
  }
  return (
    <div style={{ overflowX: 'auto' }}>
      <table style={{ width: '100%', borderCollapse: 'collapse', fontSize: 13 }}>
        <thead>
          <tr>
            {columns.map((column) => (
              <th key={column.name} style={{
                textAlign: 'left', padding: '6px 8px',
                borderBottom: '1px solid var(--border, #d4d4d8)',
              }}>{column.label}</th>
            ))}
            {props.renderAction && (
              <th style={{
                textAlign: 'left', padding: '6px 8px',
                borderBottom: '1px solid var(--border, #d4d4d8)',
              }}>{props.actionLabel ?? ''}</th>
            )}
          </tr>
        </thead>
        <tbody>
          {props.rows.map((row, index) => (
            <tr key={index}
              onClick={props.onRowClick
                ? () => props.onRowClick?.(row, index) : undefined}
              style={{
                cursor: props.onRowClick ? 'pointer' : undefined,
                background: props.selectedIndex === index
                  ? 'rgba(37, 99, 235, 0.08)' : undefined,
              }}>
              {columns.map((column) => {
                const text = formatCell(row[column.name]);
                return (
                  <td key={column.name} style={{
                    padding: '6px 8px',
                    borderBottom: '1px solid var(--border, #e4e4e7)',
                  }}>
                    {column.cellType === 'badge' && text ? (
                      <span style={{
                        display: 'inline-block', padding: '1px 8px',
                        borderRadius: 999, background: '#2563eb',
                        color: '#fff', fontSize: 12,
                      }}>{text}</span>
                    ) : column.cellType === 'link' && column.linkTemplate ? (
                      <a href={linkFromTemplate(column.linkTemplate, row)}
                        onClick={(event) => event.stopPropagation()}>
                        {text}
                      </a>
                    ) : text}
                  </td>
                );
              })}
              {props.renderAction && (
                <td style={{
                  padding: '6px 8px',
                  borderBottom: '1px solid var(--border, #e4e4e7)',
                }}>{props.renderAction(row, index)}</td>
              )}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function ListShell(props: ListTexts & {
  loading: boolean;
  error: string | null;
  children: React.ReactNode;
}) {
  return (
    <div>
      {props.title && <h4 style={{ margin: '8px 0' }}>{props.title}</h4>}
      {props.loading && <p className="muted">{props.loadingText ?? '…'}</p>}
      {props.error && (
        <div className="alert error" role="alert" style={{ color: '#7f1d1d' }}>
          {props.errorPrefix ?? 'Error'}: {props.error}
        </div>
      )}
      {!props.loading && !props.error && props.children}
    </div>
  );
}

function useFetched(
  env: EnvLike | undefined,
  config: { url: string; method?: string; data?: unknown } | null,
  depsKey: string,
): { rows: Row[]; total: number; loading: boolean; error: string | null } {
  const [state, setState] = useState<{
    rows: Row[]; total: number; loading: boolean; error: string | null;
  }>({ rows: [], total: 0, loading: Boolean(config), error: null });
  useEffect(() => {
    if (!config) {
      setState({ rows: [], total: 0, loading: false, error: null });
      return undefined;
    }
    let cancelled = false;
    setState((current) => ({ ...current, loading: true, error: null }));
    fetchPayload(env, config)
      .then((payload) => {
        if (cancelled) return;
        const rows = extractRows(payload);
        setState({
          rows, total: extractTotal(payload, rows.length),
          loading: false, error: null,
        });
      })
      .catch((loadError: unknown) => {
        if (cancelled) return;
        setState({
          rows: [], total: 0, loading: false,
          error: loadError instanceof Error
            ? loadError.message : String(loadError),
        });
      });
    return () => { cancelled = true; };
    // depsKey gói url/method/data; env ổn định theo identity ở panel.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [depsKey]);
  return state;
}

interface WorkListProps extends ListTexts {
  kind: 'task' | 'process' | 'case';
  url: string;
  columns?: TableColumn[];
  maxRows?: number;
}

function WorkList(props: WorkListProps) {
  const { rows, loading, error } = useFetched(
    props.env, { url: props.url, method: 'get' }, props.url);
  const shown = props.maxRows && props.maxRows > 0
    ? rows.slice(0, props.maxRows) : rows;
  const rowId = (row: Row): string => String(
    props.kind === 'task' ? (row.taskId ?? row.id ?? '') : (row.id ?? ''));
  const fallbackHref = (id: string): string => props.kind === 'task'
    ? taskFormUrl(id)
    : props.kind === 'process'
      ? processInstanceFormUrl(id)
      : caseInstanceFormUrl(id);
  const open = (row: Row) => {
    const id = rowId(row);
    if (id) {
      props.env?.flwOpenWorkItem?.({ kind: props.kind, id, row });
    }
  };
  const hasHandler = Boolean(props.env?.flwOpenWorkItem);
  return (
    <ListShell {...props} loading={loading} error={error}>
      <DataTable
        columns={props.columns ?? []}
        rows={shown}
        emptyText={props.emptyText}
        onRowClick={hasHandler ? open : undefined}
        actionLabel={props.openLabel}
        renderAction={(row) => {
          const id = rowId(row);
          if (!id) return null;
          return hasHandler ? (
            <button type="button" className="btn secondary builder-mini"
              onClick={(event) => { event.stopPropagation(); open(row); }}>
              {props.openLabel ?? 'Open'}
            </button>
          ) : (
            // Không có handler mở form (vd builder preview): link API form.
            <a href={fallbackHref(id)} target="_blank" rel="noreferrer"
              onClick={(event) => event.stopPropagation()}>
              {props.openLabel ?? 'Open'}
            </a>
          );
        }}
      />
    </ListShell>
  );
}

interface QueryTableProps extends ListTexts {
  url: string;
  query?: {
    source: 'dataObject' | 'processVariables';
    definitionKey?: string;
    filters: { field: string; operator: string; value: unknown }[];
  };
  columns?: TableColumn[];
  maxRows?: number;
}

function QueryTable(props: QueryTableProps) {
  const perPage = Math.max(1, Math.min(100, props.maxRows ?? 10));
  const [page, setPage] = useState(1);
  const body = {
    source: props.query?.source ?? 'dataObject',
    ...(props.query?.definitionKey
      ? { definitionKey: props.query.definitionKey } : {}),
    filters: props.query?.filters ?? [],
    page,
    perPage,
  };
  const { rows, total, loading, error } = useFetched(
    props.env,
    { url: props.url, method: 'post', data: body },
    JSON.stringify(body),
  );
  const lastPage = Math.max(1, Math.ceil(total / perPage));
  return (
    <ListShell {...props} loading={loading} error={error}>
      <DataTable columns={props.columns ?? []} rows={rows}
        emptyText={props.emptyText} />
      <div style={{ display: 'flex', gap: 8, marginTop: 8, alignItems: 'center' }}>
        <button type="button" className="btn secondary builder-mini"
          disabled={page <= 1} onClick={() => setPage(page - 1)}>
          {props.prevLabel ?? 'Previous'}
        </button>
        <span className="muted" style={{ fontSize: 12 }}>
          {page}/{lastPage} · {total}
        </span>
        <button type="button" className="btn secondary builder-mini"
          disabled={page >= lastPage} onClick={() => setPage(page + 1)}>
          {props.nextLabel ?? 'Next'}
        </button>
      </div>
    </ListShell>
  );
}

interface MasterDetailProps extends ListTexts {
  columns?: TableColumn[];
  detailFields?: { name: string; label: string; text?: string }[];
  rows?: Row[];
  fetchSpec?: { method?: string; url: string; data?: unknown };
  maxRows?: number;
  detailEmptyText?: string;
}

function MasterDetail(props: MasterDetailProps) {
  const fetched = useFetched(
    props.env,
    props.fetchSpec
      ? {
          url: props.fetchSpec.url,
          method: props.fetchSpec.method ?? 'get',
          data: props.fetchSpec.data,
        }
      : null,
    JSON.stringify(props.fetchSpec ?? null),
  );
  const allRows = props.rows ?? fetched.rows;
  const rows = props.maxRows && props.maxRows > 0
    ? allRows.slice(0, props.maxRows) : allRows;
  const [selected, setSelected] = useState<number | null>(null);
  const selectedRow = selected !== null ? rows[selected] : undefined;
  const detailFields: { name: string; label: string; text?: string }[] =
    props.detailFields && props.detailFields.length > 0
    ? props.detailFields
    : selectedRow
      ? Object.keys(selectedRow).map((name) => ({ name, label: name }))
      : [];
  return (
    <ListShell {...props} loading={fetched.loading} error={fetched.error}>
      <DataTable
        columns={props.columns ?? []}
        rows={rows}
        emptyText={props.emptyText}
        selectedIndex={selected}
        onRowClick={(_row, index) => setSelected(index)}
      />
      <div style={{
        marginTop: 10, padding: 10,
        border: '1px solid var(--border, #d4d4d8)', borderRadius: 6,
      }}>
        {!selectedRow ? (
          <span className="muted">{props.detailEmptyText}</span>
        ) : (
          <dl style={{ margin: 0, display: 'grid', gap: 4 }}>
            {detailFields.map((field, index) => (
              <div key={`${field.name}-${index}`}
                style={{ display: 'flex', gap: 8 }}>
                <dt style={{ fontWeight: 600, minWidth: 140 }}>{field.label}</dt>
                <dd style={{ margin: 0 }}>
                  {field.name
                    ? formatCell(selectedRow[field.name])
                    : (field.text ?? '')}
                </dd>
              </div>
            ))}
          </dl>
        )}
      </div>
    </ListShell>
  );
}

/** Blob URL kèm identity header; không có fetchBlob thì dùng URL trần. */
function useBlobUrl(
  env: EnvLike | undefined,
  url: string | null,
): { blobUrl: string | null; error: string | null } {
  const [state, setState] = useState<{
    blobUrl: string | null; error: string | null;
  }>({ blobUrl: null, error: null });
  useEffect(() => {
    if (!url) {
      setState({ blobUrl: null, error: null });
      return undefined;
    }
    if (!env?.fetchBlob) {
      setState({ blobUrl: url, error: null });
      return undefined;
    }
    let cancelled = false;
    let objectUrl: string | null = null;
    env.fetchBlob(url)
      .then((blob) => {
        if (cancelled) return;
        objectUrl = URL.createObjectURL(blob);
        setState({ blobUrl: objectUrl, error: null });
      })
      .catch((loadError: unknown) => {
        if (!cancelled) {
          setState({
            blobUrl: null,
            error: loadError instanceof Error
              ? loadError.message : String(loadError),
          });
        }
      });
    return () => {
      cancelled = true;
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
    // env ổn định theo identity ở panel.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [url]);
  return state;
}

async function downloadViaEnv(
  env: EnvLike | undefined,
  url: string,
  filename: string,
): Promise<void> {
  if (!env?.fetchBlob) {
    window.open(url, '_blank', 'noreferrer');
    return;
  }
  const blob = await env.fetchBlob(url);
  const objectUrl = URL.createObjectURL(blob);
  const anchor = document.createElement('a');
  anchor.href = objectUrl;
  anchor.download = filename;
  document.body.appendChild(anchor);
  anchor.click();
  anchor.remove();
  URL.revokeObjectURL(objectUrl);
}

const IMAGE_EXT = /\.(png|jpe?g|gif|webp|svg|bmp|avif)$/i;

function isImageFile(file: FileRef): boolean {
  return Boolean(file.contentType?.startsWith('image/')
    || (file.name && IMAGE_EXT.test(file.name)));
}

function GalleryItem(props: {
  file: FileRef;
  env?: EnvLike;
  height?: number;
  downloadLabel?: string;
}) {
  const { file } = props;
  const image = isImageFile(file);
  const { blobUrl, error } = useBlobUrl(
    props.env, image ? fileDownloadUrl(file.fileId) : null);
  const [downloadError, setDownloadError] = useState<string | null>(null);
  const size = props.height && props.height > 0 ? props.height : 120;
  return (
    <figure style={{ margin: 0, width: size }}>
      {image && blobUrl ? (
        <img src={blobUrl} alt={file.name ?? file.fileId}
          style={{
            width: size, height: size, objectFit: 'cover',
            borderRadius: 6, border: '1px solid var(--border, #d4d4d8)',
          }} />
      ) : (
        <div style={{
          width: size, height: size, display: 'flex', alignItems: 'center',
          justifyContent: 'center', borderRadius: 6, fontSize: 12,
          border: '1px solid var(--border, #d4d4d8)', color: '#71717a',
          padding: 6, textAlign: 'center', boxSizing: 'border-box',
        }}>
          {error ?? (file.contentType ?? 'file')}
        </div>
      )}
      <figcaption style={{ fontSize: 12, marginTop: 4, wordBreak: 'break-all' }}>
        {file.name ?? file.fileId}
        <br />
        <button type="button" className="btn secondary builder-mini"
          onClick={() => {
            setDownloadError(null);
            downloadViaEnv(
              props.env, fileDownloadUrl(file.fileId),
              file.name ?? file.fileId,
            ).catch((loadError: unknown) => setDownloadError(
              loadError instanceof Error ? loadError.message : String(loadError)));
          }}>
          {props.downloadLabel ?? 'Download'}
        </button>
        {downloadError && (
          <span role="alert" style={{ color: '#b91c1c' }}> {downloadError}</span>
        )}
      </figcaption>
    </figure>
  );
}

interface DocumentGalleryProps extends ListTexts {
  fileIds?: string[];
  variableName?: string;
  height?: number;
  downloadLabel?: string;
}

function DocumentGallery(props: DocumentGalleryProps) {
  const [metadata, setMetadata] = useState<Map<string, FileRef>>(new Map());
  const fileIds = props.fileIds ?? [];
  const variableValue = props.variableName
    ? props.data?.[props.variableName] : undefined;
  const variableRefs = extractFileRefs(variableValue);
  const singleRef = toFileRef(variableValue);
  const refsById = new Map<string, FileRef>();
  for (const ref of [...variableRefs, ...(singleRef ? [singleRef] : [])]) {
    refsById.set(ref.fileId, ref);
  }
  for (const fileId of fileIds) {
    if (!refsById.has(fileId)) refsById.set(fileId, { fileId });
  }
  const refs = [...refsById.values()].map((ref) => ({
    ...metadata.get(ref.fileId), ...ref,
    name: ref.name ?? metadata.get(ref.fileId)?.name,
    contentType: ref.contentType ?? metadata.get(ref.fileId)?.contentType,
  }));
  const idsKey = refs.map((ref) => ref.fileId).join(',');
  useEffect(() => {
    // Metadata (name/contentType) từ GET /api/forms/files để biết file
    // nào là ảnh mà hiện thumbnail; lỗi thì vẫn hiện link theo fileId.
    if (!idsKey || refs.every((ref) => ref.name && ref.contentType)) {
      return undefined;
    }
    let cancelled = false;
    fetchPayload(props.env, { url: FILES_URL, method: 'get' })
      .then((payload) => {
        if (cancelled) return;
        setMetadata(new Map(
          normalizeFileList(payload).map((file) => [file.fileId, file])));
      })
      .catch(() => undefined);
    return () => { cancelled = true; };
    // Chỉ tải metadata khi tập fileId đổi.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [idsKey]);
  return (
    <div>
      {props.title && <h4 style={{ margin: '8px 0' }}>{props.title}</h4>}
      {refs.length === 0 ? (
        <p className="muted">{props.emptyText}</p>
      ) : (
        <div style={{ display: 'flex', gap: 12, flexWrap: 'wrap' }}>
          {refs.map((file) => (
            <GalleryItem key={file.fileId} file={file} env={props.env}
              height={props.height} downloadLabel={props.downloadLabel} />
          ))}
        </div>
      )}
    </div>
  );
}

interface PdfViewerProps extends ListTexts {
  src?: string;
  fileId?: string;
  variableName?: string;
  height?: number;
  downloadLabel?: string;
}

function PdfViewer(props: PdfViewerProps) {
  const variableValue = props.variableName
    ? props.data?.[props.variableName] : undefined;
  const variableRef = toFileRef(variableValue)
    ?? extractFileRefs(variableValue)[0];
  const fileId = props.fileId ?? variableRef?.fileId;
  const fileUrl = fileId ? fileDownloadUrl(fileId) : null;
  const { blobUrl, error } = useBlobUrl(props.env, fileUrl);
  const url = fileId ? blobUrl : (props.src || null);
  const height = props.height && props.height > 0 ? props.height : 480;
  return (
    <div>
      {props.title && <h4 style={{ margin: '8px 0' }}>{props.title}</h4>}
      {!fileId && !props.src ? (
        <p className="muted">{props.emptyText}</p>
      ) : error ? (
        <div className="alert error" role="alert" style={{ color: '#7f1d1d' }}>
          {props.errorPrefix ?? 'Error'}: {error}
        </div>
      ) : url ? (
        <>
          <object data={url} type="application/pdf" width="100%"
            height={height} aria-label={props.title ?? 'PDF'}
            style={{ border: '1px solid var(--border, #d4d4d8)', borderRadius: 6 }}>
            <a href={url} target="_blank" rel="noreferrer">
              {props.downloadLabel ?? 'PDF'}
            </a>
          </object>
          <div style={{ marginTop: 6 }}>
            <a href={url} target="_blank" rel="noreferrer">
              {props.downloadLabel ?? 'PDF'}
            </a>
          </div>
        </>
      ) : (
        <p className="muted">{props.loadingText ?? '…'}</p>
      )}
    </div>
  );
}

function TextDisplay(props: ListTexts & {
  text?: string;
  variableName?: string;
}) {
  const value = props.variableName
    ? formatCell(props.data?.[props.variableName])
    : (props.text ?? '');
  return (
    <div>
      {props.title && (
        <div style={{ fontWeight: 600, marginBottom: 2 }}>{props.title}</div>
      )}
      <p style={{ margin: 0, whiteSpace: 'pre-wrap' }}>{value}</p>
    </div>
  );
}

function IframeView(props: ListTexts & { src?: string; height?: number }) {
  let valid = false;
  try {
    const parsed = new URL(props.src ?? '');
    valid = parsed.protocol === 'http:' || parsed.protocol === 'https:';
  } catch {
    valid = false;
  }
  const height = props.height && props.height > 0 ? props.height : 400;
  return (
    <div>
      {props.title && <h4 style={{ margin: '8px 0' }}>{props.title}</h4>}
      {valid ? (
        <iframe
          title={props.title ?? 'iframe'}
          src={props.src}
          sandbox="allow-scripts"
          referrerPolicy="no-referrer"
          loading="lazy"
          style={{
            width: '100%', height,
            border: '1px solid var(--border, #d4d4d8)', borderRadius: 6,
          }}
        />
      ) : (
        <p className="muted">{props.emptyText}</p>
      )}
    </div>
  );
}

interface GroupPickerProps {
  value?: string[];
  onChange?: (value: string[]) => void;
  disabled?: boolean;
  flwLocale?: Locale;
  env?: EnvLike;
}

function GroupPicker(props: GroupPickerProps) {
  const [options, setOptions] = useState<{ label: string; value: string }[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    let cancelled = false;
    fetchPayload(props.env, { url: IDENTITY_GROUPS_URL, method: 'get' })
      .then((payload) => {
        if (cancelled) return;
        // env.fetcher đã chuyển identity thành options (group: prefix);
        // payload trần {items} cũng nhận. Giá trị lưu không tiền tố.
        const rows = extractRows(payload);
        const opts = rows.length > 0 && 'value' in rows[0]
          ? rows.map((row) => ({
              label: formatCell(row.label ?? row.value),
              value: formatCell(row.value).replace(/^group:/, ''),
            }))
          : identityItemsToOptions(payload, 'group').map((option) => ({
              label: option.label.replace(/ \(group\)$/, ''),
              value: option.value.replace(/^group:/, ''),
            }));
        setOptions(opts);
        setError(null);
      })
      .catch((loadError: unknown) => {
        if (!cancelled) {
          setError(loadError instanceof Error
            ? loadError.message : String(loadError));
        }
      })
      .finally(() => { if (!cancelled) setLoading(false); });
    return () => { cancelled = true; };
    // env ổn định theo identity ở panel.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  const en = props.flwLocale === 'en';
  const selected = Array.isArray(props.value) ? props.value : [];
  const known = new Set(options.map((option) => option.value));
  const toggle = (value: string, checked: boolean) => {
    props.onChange?.(checked
      ? [...selected, value]
      : selected.filter((item) => item !== value));
  };
  if (loading) {
    return <p className="muted">{en ? 'Loading groups…' : 'Đang tải nhóm…'}</p>;
  }
  if (error) {
    return (
      <p role="alert" style={{ color: '#b91c1c' }}>
        {en ? `Failed to load groups: ${error}` : `Lỗi tải nhóm: ${error}`}
      </p>
    );
  }
  return (
    <div style={{ display: 'grid', gap: 4 }}>
      {options.map((option) => (
        <label key={option.value}
          style={{ display: 'flex', gap: 6, alignItems: 'center' }}>
          <input type="checkbox" disabled={props.disabled}
            checked={selected.includes(option.value)}
            onChange={(event) => toggle(option.value, event.target.checked)} />
          {option.label}
        </label>
      ))}
      {selected.filter((value) => !known.has(value)).map((value) => (
        <label key={value} style={{ display: 'flex', gap: 6, alignItems: 'center' }}>
          <input type="checkbox" disabled={props.disabled} checked
            onChange={(event) => toggle(value, event.target.checked)} />
          {value}
        </label>
      ))}
      {options.length === 0 && selected.length === 0 && (
        <span className="muted">{en ? 'No groups.' : 'Chưa có nhóm nào.'}</span>
      )}
    </div>
  );
}

function ExportCsvButton(props: {
  label?: string;
  url: string;
  filename?: string;
  env?: EnvLike;
}) {
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  return (
    <span>
      <button type="button" className="btn secondary" disabled={busy}
        onClick={() => {
          setBusy(true);
          setError(null);
          downloadViaEnv(props.env, props.url, props.filename ?? 'export.csv')
            .catch((loadError: unknown) => setError(
              loadError instanceof Error ? loadError.message : String(loadError)))
            .finally(() => setBusy(false));
        }}>
        {props.label ?? 'Export CSV'}
      </button>
      {error && (
        <span role="alert" style={{ color: '#b91c1c', marginLeft: 6 }}>
          {error}
        </span>
      )}
    </span>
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
  registerRenderer({ type: 'flw-work-list', component: WorkList as never });
  registerRenderer({ type: 'flw-query-table', component: QueryTable as never });
  registerRenderer({
    type: 'flw-master-detail', component: MasterDetail as never,
  });
  registerRenderer({
    type: 'flw-document-gallery', component: DocumentGallery as never,
  });
  registerRenderer({ type: 'flw-pdf-viewer', component: PdfViewer as never });
  registerRenderer({
    type: 'flw-text-display', component: TextDisplay as never,
  });
  registerRenderer({ type: 'flw-iframe', component: IframeView as never });
  registerRenderer({
    type: 'flw-export-csv', component: ExportCsvButton as never,
  });
  registerFormItem({
    type: 'flw-group-picker',
    isFormItem: true,
    component: GroupPicker as never,
  });
}
