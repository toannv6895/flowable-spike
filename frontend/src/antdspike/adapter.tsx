import React, { useEffect, useRef, useState } from 'react';
import { Alert, Button, Checkbox, Divider, Image, Input, Progress, Select, Slider, Tabs, Tag, Typography, Upload } from 'antd';
import type { ProFormColumnsType } from '@ant-design/pro-components';
import {
  Condition, ConditionNode, Datasource, FormComponent, FormSchema, LegacyDatasource,
  Locale, layoutOffset, layoutSpan, resolveLabel,
} from '../formspike/schema';
import { identityHeaders, requestJson } from '../formspike/api';
import type { Identity } from '../api/types';

// Adapter schema riêng -> Ant Design ProComponents BetaSchemaForm columns.
// Schema vẫn là nguồn sự thật; file này là toàn bộ chi phí chuyển renderer
// (trừ panel demo). Điều kiện cây được evaluate trực tiếp bằng JS thay vì
// dịch sang DSL biểu thức như amis.

export interface AdapterContext {
  identity: Identity;
  locale: Locale;
}

type Values = Record<string, unknown>;
type Column = ProFormColumnsType<Values>;

function isEmptyValue(value: unknown): boolean {
  return value === null || value === undefined || value === ''
    || (Array.isArray(value) && value.length === 0);
}

/** Evaluate cây điều kiện; chuỗi trần flw.* hỗ trợ isEmpty/isNotEmpty/currentUser. */
export function evaluateCondition(
  condition: Condition | undefined, values: Values, currentUser = '',
): boolean {
  if (condition === undefined || condition === null || condition === '') return true;
  if (typeof condition === 'string') {
    const text = condition.trim().replace(/^\$\{|\}$/g, '');
    const call = /^flw\.(isEmpty|isNotEmpty)\(([A-Za-z_$][\w$]*)\)$/.exec(text);
    if (call) {
      const empty = isEmptyValue(values[call[2]]);
      return call[1] === 'isEmpty' ? empty : !empty;
    }
    if (text === 'flw.currentUser') return Boolean(currentUser);
    return true; // chuỗi trần khác: backend validator đã chặn raw condition
  }
  const node: ConditionNode = condition;
  switch (node.op) {
    case 'and': return node.conditions.every((c) => evaluateCondition(c, values, currentUser));
    case 'or': return node.conditions.some((c) => evaluateCondition(c, values, currentUser));
    case 'not': return !evaluateCondition(node.condition, values, currentUser);
    case 'empty': return isEmptyValue(values[node.variable]);
    case 'notEmpty': return !isEmptyValue(values[node.variable]);
    case 'in': return node.values.includes(values[node.variable] as string);
    case 'eq': return values[node.variable] === node.value;
    case 'ne': return values[node.variable] !== node.value;
    case 'gt': return Number(values[node.variable]) > Number(node.value);
    case 'gte': return Number(values[node.variable]) >= Number(node.value);
    case 'lt': return Number(values[node.variable]) < Number(node.value);
    case 'lte': return Number(values[node.variable]) <= Number(node.value);
    default: return true;
  }
}

/** Biến mà điều kiện phụ thuộc, cho dependency column + rules động. */
export function conditionVariables(condition?: Condition): string[] {
  if (!condition || typeof condition === 'string') return [];
  if (condition.op === 'and' || condition.op === 'or') {
    return [...new Set(condition.conditions.flatMap(conditionVariables))];
  }
  if (condition.op === 'not') return conditionVariables(condition.condition);
  return [condition.variable];
}

function normalizeDatasource(ds?: Datasource | LegacyDatasource): Datasource | undefined {
  if (!ds) return undefined;
  if ('type' in ds) return ds;
  return ds.kind === 'static'
    ? { type: 'static', options: ds.options }
    : { type: 'masterData', collectionKey: ds.collectionKey, labelField: ds.labelField, valueField: ds.valueField };
}

/** request của ProForm select/radio/checkbox: static tại chỗ, còn lại backend resolve. */
export function datasourceRequest(ds: Datasource | undefined, ctx: AdapterContext) {
  return async (): Promise<{ label: string; value: string }[]> => {
    if (!ds) return [];
    if (ds.type === 'static') {
      return ds.options.map((o) => ({ label: resolveLabel(o.label, ctx.locale), value: o.value }));
    }
    if (ds.type === 'masterData') {
      const body = await requestJson<{ items: { label: string; value: string }[] }>(
        ctx.identity,
        `/api/forms/datasources/master-data/${encodeURIComponent(ds.collectionKey)}`,
      );
      return body.items;
    }
    if (ds.type === 'serviceRegistry') {
      const body = await requestJson<{ items: { label: string; value: string }[] }>(
        ctx.identity, '/api/forms/datasources/service-registry',
        { method: 'POST', body: JSON.stringify(ds) },
      );
      return body.items;
    }
    const body = await requestJson<{ items: { label: string; value: string }[] }>(
      ctx.identity, '/api/forms/datasources/data-object',
      { method: 'POST', body: JSON.stringify(ds) },
    );
    return body.items;
  };
}

/** User/group picker: antd Select + /api/identity (stand-in chờ OIDC như amis). */
function PickerField(props: {
  value?: string; onChange?: (v: string) => void; ctx: AdapterContext; kind: string;
}) {
  const [options, setOptions] = useState<{ label: string; value: string }[]>([]);
  useEffect(() => {
    let alive = true;
    const load = async () => {
      const urls = props.kind === 'group' ? ['/api/identity/groups']
        : props.kind === 'user' ? ['/api/identity/users']
          : ['/api/identity/users', '/api/identity/groups'];
      const all: { label: string; value: string }[] = [];
      for (const url of urls) {
        const body = await requestJson<unknown>(props.ctx.identity, url).catch(() => null);
        const items = Array.isArray(body) ? body
          : (body as { items?: unknown[] } | null)?.items ?? [];
        for (const item of items as Record<string, unknown>[]) {
          const id = String(item.id ?? item.userId ?? item.groupId ?? item.name ?? '');
          if (id) all.push({ label: String(item.name ?? item.displayName ?? id), value: id });
        }
      }
      if (alive) setOptions(all);
    };
    void load();
    return () => { alive = false; };
  }, [props.ctx.identity, props.kind]);
  return (
    <Select
      showSearch allowClear options={options} value={props.value}
      onChange={props.onChange} placeholder={props.ctx.locale === 'vi' ? 'Chọn người dùng/nhóm' : 'Select user/group'}
      data-testid="antd-user-picker"
    />
  );
}

/** Rich text tối thiểu: contentEditable + toolbar bold/italic (như bản amis tự xây). */
function RichTextField(props: { value?: string; onChange?: (v: string) => void }) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (ref.current && ref.current.innerHTML !== (props.value ?? '')) {
      ref.current.innerHTML = props.value ?? '';
    }
  }, [props.value]);
  const exec = (command: string) => {
    document.execCommand(command);
    props.onChange?.(ref.current?.innerHTML ?? '');
  };
  return (
    <div>
      <Button size="small" onClick={() => exec('bold')}>B</Button>{' '}
      <Button size="small" onClick={() => exec('italic')}><i>I</i></Button>
      <div
        ref={ref} contentEditable suppressContentEditableWarning data-testid="antd-rich-text"
        style={{ border: '1px solid #d9d9d9', borderRadius: 6, minHeight: 72, padding: 8, marginTop: 6 }}
        onInput={() => props.onChange?.(ref.current?.innerHTML ?? '')}
      />
    </div>
  );
}

/** Signature tối thiểu: canvas vẽ tay -> data URL PNG (như bản amis tự xây). */
function SignatureField(props: { value?: string; onChange?: (v: string) => void }) {
  const ref = useRef<HTMLCanvasElement>(null);
  const drawing = useRef(false);
  const pos = (e: React.PointerEvent) => {
    const rect = ref.current!.getBoundingClientRect();
    return { x: e.clientX - rect.left, y: e.clientY - rect.top };
  };
  return (
    <div>
      <canvas
        ref={ref} width={360} height={120} data-testid="antd-signature"
        style={{ border: '1px solid #d9d9d9', borderRadius: 6, touchAction: 'none', background: '#fff' }}
        onPointerDown={(e) => {
          drawing.current = true;
          const ctx = ref.current!.getContext('2d')!;
          const p = pos(e); ctx.beginPath(); ctx.moveTo(p.x, p.y);
        }}
        onPointerMove={(e) => {
          if (!drawing.current) return;
          const ctx = ref.current!.getContext('2d')!;
          const p = pos(e); ctx.lineTo(p.x, p.y); ctx.stroke();
        }}
        onPointerUp={() => {
          drawing.current = false;
          props.onChange?.(ref.current!.toDataURL('image/png'));
        }}
      />
      <div>
        <Button size="small" onClick={() => {
          const canvas = ref.current!;
          canvas.getContext('2d')!.clearRect(0, 0, canvas.width, canvas.height);
          props.onChange?.('');
        }}>Clear</Button>
      </div>
    </div>
  );
}

const VALUE_TYPES: Record<string, string> = {
  text: 'text', textarea: 'textarea', password: 'password', number: 'digit',
  select: 'select', multiSelect: 'select', radio: 'radio', checkboxGroup: 'checkbox',
  switch: 'switch', slider: 'slider', date: 'date', hidden: 'text',
};

function baseColumn(comp: FormComponent, ctx: AdapterContext): Column {
  const label = resolveLabel(comp.label, ctx.locale);
  const column: Column = {
    title: label,
    dataIndex: comp.variable ?? comp.id,
    name: comp.variable ?? comp.id,
    key: comp.id,
    colProps: { span: layoutSpan(comp), offset: layoutOffset(comp) },
    width: '100%',
    tooltip: comp.tooltip ? resolveLabel(comp.tooltip, ctx.locale) : undefined,
    formItemProps: {
      ...(comp.description ? { extra: resolveLabel(comp.description, ctx.locale) } : {}),
      ...(comp.labelPosition === 'left' ? { labelCol: { span: 8 }, wrapperCol: { span: 16 } } : {}),
      rules: [
        ...(comp.required ? [{ required: true, message: `${label} *` }] : []),
        ...(comp.requiredWhen ? [({ getFieldValue }: { getFieldValue: (n: string) => unknown }) => ({
          validator: (_: unknown, value: unknown) => {
            const values: Values = {};
            for (const v of conditionVariables(comp.requiredWhen)) values[v] = getFieldValue(v);
            const required = evaluateCondition(comp.requiredWhen, values, ctx.identity.user);
            return required && isEmptyValue(value)
              ? Promise.reject(new Error(`${label} *`)) : Promise.resolve();
          },
        })] : []),
      ],
    },
    fieldProps: {
      placeholder: comp.placeholder ? resolveLabel(comp.placeholder, ctx.locale) : undefined,
      disabled: comp.disabled || undefined,
      ...(comp.type === 'multiSelect' ? { mode: 'multiple' } : {}),
      ...(comp.type === 'slider' ? { min: comp.min ?? 0, max: comp.max ?? 100, step: comp.step ?? 1 } : {}),
      ...(comp.type === 'date' ? { format: 'YYYY-MM-DD' } : {}),
    },
  };
  return column;
}

/** Một component schema -> một (hoặc dependency-wrapped) SchemaForm column. */
export function componentToColumn(comp: FormComponent, ctx: AdapterContext): Column {
  const label = resolveLabel(comp.label, ctx.locale);
  let column: Column;
  const ds = normalizeDatasource(comp.datasource);

  switch (comp.type) {
    case 'heading':
      column = { ...baseColumn(comp, ctx), formItemRender: (_text: unknown, props: { value?: never; onChange?: (v: never) => void }) => <Typography.Title level={4}>{label}</Typography.Title> };
      break;
    case 'label':
    case 'textDisplay':
      column = { ...baseColumn(comp, ctx), formItemRender: (_text: unknown, props: { value?: never; onChange?: (v: never) => void }) => <Typography.Text>{resolveLabel(comp.text ?? comp.label, ctx.locale)}</Typography.Text> };
      break;
    case 'divider':
      column = { ...baseColumn(comp, ctx), valueType: 'divider' };
      break;
    case 'blankSpace':
      column = { ...baseColumn(comp, ctx), formItemRender: (_text: unknown, props: { value?: never; onChange?: (v: never) => void }) => <div style={{ height: comp.height ?? 24 }} /> };
      break;
    case 'alert':
      column = {
        ...baseColumn(comp, ctx),
        formItemRender: (_text: unknown, props: { value?: never; onChange?: (v: never) => void }) => (
          <Alert type={comp.level === 'danger' ? 'error' : comp.level ?? 'info'}
            message={resolveLabel(comp.text ?? comp.label, ctx.locale)} showIcon />
        ),
      };
      break;
    case 'badge':
      column = {
        ...baseColumn(comp, ctx),
        formItemRender: (_text: unknown, props: { value?: never; onChange?: (v: never) => void }) => <Tag color={comp.level === 'danger' ? 'red' : comp.level === 'success' ? 'green' : comp.level === 'warning' ? 'orange' : 'blue'}>{resolveLabel(comp.text ?? comp.label, ctx.locale)}</Tag>,
      };
      break;
    case 'progress':
      column = { ...baseColumn(comp, ctx), formItemRender: (_text: unknown, props: { value?: never; onChange?: (v: never) => void }) => <Progress percent={comp.value ?? 0} /> };
      break;
    case 'image':
      column = { ...baseColumn(comp, ctx), formItemRender: (_text: unknown, props: { value?: never; onChange?: (v: never) => void }) => <Image src={comp.src} alt={label} width={320} /> };
      break;
    case 'checkbox':
      column = {
        ...baseColumn(comp, ctx),
        formItemProps: { ...(baseColumn(comp, ctx).formItemProps as object), valuePropName: 'checked' },
        formItemRender: (_text: unknown, props: { value?: never; onChange?: (v: never) => void }) => <Checkbox>{label}</Checkbox>,
      };
      column.title = undefined;
      break;
    case 'userPicker':
    case 'groupOfPeople':
      column = {
        ...baseColumn(comp, ctx),
        formItemRender: (_text: unknown, props: { value?: never; onChange?: (v: never) => void }) => (
          <PickerField value={props.value} onChange={props.onChange} ctx={ctx} kind={comp.type === 'groupOfPeople' ? 'group' : comp.pickerKind ?? 'userGroup'} />
        ),
      };
      break;
    case 'richText':
      column = { ...baseColumn(comp, ctx), formItemRender: (_text: unknown, props: { value?: never; onChange?: (v: never) => void }) => <RichTextField value={props.value} onChange={props.onChange} /> };
      break;
    case 'signature':
      column = { ...baseColumn(comp, ctx), formItemRender: (_text: unknown, props: { value?: never; onChange?: (v: never) => void }) => <SignatureField value={props.value} onChange={props.onChange} /> };
      break;
    case 'file':
      column = {
        ...baseColumn(comp, ctx),
        formItemProps: { ...(baseColumn(comp, ctx).formItemProps as object), valuePropName: 'fileList', getValueFromEvent: (e: { fileList: unknown[] }) => e.fileList },
        formItemRender: (_text: unknown, props: { value?: never; onChange?: (v: never) => void }) => (
          <Upload
            maxCount={1} accept={comp.accept}
            customRequest={async (options) => {
              const formData = new FormData();
              formData.append('file', options.file as File);
              try {
                const response = await fetch('/api/forms/files', {
                  method: 'POST', body: formData, headers: identityHeaders(ctx.identity),
                });
                const body = await response.json();
                if (!response.ok) throw new Error(body.message ?? `HTTP ${response.status}`);
                options.onSuccess?.(body);
              } catch (error) {
                options.onError?.(error as Error);
              }
            }}
          >
            <Button>{ctx.locale === 'vi' ? 'Tải tệp lên' : 'Upload'}</Button>
          </Upload>
        ),
      };
      break;
    case 'subform':
      column = {
        ...baseColumn(comp, ctx),
        valueType: 'formList',
        columns: (comp.components ?? []).map((child) => componentToColumn(child, ctx)),
      };
      break;
    case 'panel':
    case 'accordion':
      column = {
        ...baseColumn(comp, ctx),
        valueType: 'group',
        columns: (comp.components ?? comp.sections?.flatMap((s) => s.components) ?? [])
          .map((child) => componentToColumn(child, ctx)),
      };
      break;
    case 'tabs':
      // SchemaForm không có tabs: custom render, biến con vẫn phẳng vì
      // mỗi tab render field thật qua form instance bên ngoài không khả thi
      // trong renderFormItem — ghi nhận là giới hạn spike.
      column = {
        ...baseColumn(comp, ctx),
        formItemRender: (_text: unknown, props: { value?: never; onChange?: (v: never) => void }) => (
          <Tabs items={(comp.tabs ?? []).map((tab, i) => ({
            key: String(i), label: resolveLabel(tab.label, ctx.locale),
            children: <Typography.Text type="secondary">tabs: custom (xem báo cáo)</Typography.Text>,
          }))} />
        ),
      };
      break;
    case 'select':
    case 'multiSelect':
    case 'radio':
    case 'checkboxGroup':
      column = {
        ...baseColumn(comp, ctx),
        valueType: VALUE_TYPES[comp.type] as Column['valueType'],
        request: datasourceRequest(ds, ctx),
      };
      break;
    case 'hidden':
      column = { ...baseColumn(comp, ctx), hidden: true, valueType: 'text' };
      break;
    default:
      column = {
        ...baseColumn(comp, ctx),
        valueType: (VALUE_TYPES[comp.type] ?? 'text') as Column['valueType'],
      };
  }

  // visibleWhen/enabledWhen: dependency column evaluate lại khi biến đổi.
  const deps = [...new Set([
    ...conditionVariables(comp.visibleWhen),
    ...conditionVariables(comp.enabledWhen),
  ])];
  if (deps.length === 0) return column;
  return {
    valueType: 'dependency',
    name: deps,
    columns: (values: Values) => {
      if (!evaluateCondition(comp.visibleWhen, values, ctx.identity.user)) return [];
      const enabled = evaluateCondition(comp.enabledWhen, values, ctx.identity.user);
      return [{
        ...column,
        fieldProps: {
          ...(column.fieldProps as Record<string, unknown> | undefined),
          disabled: comp.disabled || !enabled || undefined,
        },
      }];
    },
  } as Column;
}

export function schemaToColumns(schema: FormSchema, ctx: AdapterContext): Column[] {
  return schema.components.map((comp) => componentToColumn(comp, ctx));
}

/** Chuẩn hóa values trước submit: date dayjs -> YYYY-MM-DD, file -> metadata,
 *  loại ignored/display/hidden outcome. */
export function normalizeSubmitValues(schema: FormSchema, values: Values): Values {
  const ignored = new Set<string>();
  const walk = (components: FormComponent[]) => {
    for (const comp of components) {
      if (comp.variable && comp.ignored) ignored.add(comp.variable);
      if (comp.components) walk(comp.components);
      comp.tabs?.forEach((t) => walk(t.components));
      comp.steps?.forEach((s) => walk(s.components));
      comp.sections?.forEach((s) => walk(s.components));
    }
  };
  walk(schema.components);
  const result: Values = {};
  for (const [key, value] of Object.entries(values)) {
    if (ignored.has(key) || value === undefined) continue;
    if (value && typeof value === 'object' && 'format' in (value as Record<string, unknown>)
      && typeof (value as { format: unknown }).format === 'function') {
      result[key] = (value as { format: (f: string) => string }).format('YYYY-MM-DD');
    } else if (Array.isArray(value) && value.length > 0
      && typeof value[0] === 'object' && value[0] !== null && 'response' in (value[0] as object)) {
      result[key] = (value[0] as { response: unknown }).response;
    } else {
      result[key] = value;
    }
  }
  return result;
}
