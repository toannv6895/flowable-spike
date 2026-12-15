import { conditionToAmis, FLW_CURRENT_USER_VARIABLE } from './condition';
import { boundComponents } from './builder';
import { FILE_UPLOAD_URL, formSubmitUrl, pageDataUrl } from './constants';
import {
  Datasource,
  FormComponent,
  FormOutcome,
  FormSchema,
  layoutOffset,
  layoutSpan,
  LegacyDatasource,
  Locale,
  PageSchema,
  resolveLabel,
} from './schema';

// Adapter schema của mình -> amis schema.

type AmisSchema = Record<string, unknown>;

/** Chuẩn hóa datasource cũ ({kind}) sang dạng mới ({type}). */
export function normalizeDatasource(
  datasource: Datasource | LegacyDatasource | undefined,
): Datasource | undefined {
  if (!datasource) {
    return undefined;
  }
  if ('type' in datasource) {
    return datasource;
  }
  const { kind, ...rest } = datasource;
  return { ...rest, type: kind } as Datasource;
}

/**
 * Datasource -> amis source/options.
 * masterData/serviceRegistry gọi endpoint resolve của backend form
 * (trả {items: [{label, value}]}; fetcher của panel chuyển thành options).
 */
export function datasourceToAmis(
  datasource: Datasource | LegacyDatasource | undefined,
  locale: Locale,
): AmisSchema {
  const ds = normalizeDatasource(datasource);
  if (!ds) {
    return {};
  }
  switch (ds.type) {
    case 'static':
      return {
        options: ds.options.map((o) => ({
          label: resolveLabel(o.label, locale),
          value: o.value,
        })),
      };
    case 'masterData': {
      const query = new URLSearchParams();
      if (ds.labelField) query.set('labelField', ds.labelField);
      if (ds.valueField) query.set('valueField', ds.valueField);
      const suffix = query.toString() ? `?${query.toString()}` : '';
      return {
        source: {
          method: 'get',
          url: `/api/forms/datasources/master-data/${encodeURIComponent(ds.collectionKey)}${suffix}`,
        },
      };
    }
    case 'serviceRegistry':
      return {
        source: {
          method: 'post',
          url: '/api/forms/datasources/service-registry',
          data: {
            serviceKey: ds.serviceKey,
            operationKey: ds.operationKey,
            parameters: ds.parameters ?? {},
            ...(ds.labelField ? { labelField: ds.labelField } : {}),
            ...(ds.valueField ? { valueField: ds.valueField } : {}),
          },
        },
      };
  }
}

function escapeHtml(text: string): string {
  return text
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

function componentToAmis(c: FormComponent, locale: Locale): AmisSchema {
  // Display-only: tpl/divider của amis, không name/variable/required,
  // chỉ giữ visibleOn. Label được escape vì tpl render HTML.
  if (c.type === 'heading' || c.type === 'label') {
    const tag = c.type === 'heading' ? 'h3' : 'p';
    return {
      type: 'tpl',
      tpl: `<${tag}>${escapeHtml(resolveLabel(c.label, locale))}</${tag}>`,
      visibleOn: conditionToAmis(c.visibleWhen),
    };
  }
  if (c.type === 'divider') {
    const title = resolveLabel(c.label, locale);
    return {
      type: 'divider',
      ...(title ? { title } : {}),
      visibleOn: conditionToAmis(c.visibleWhen),
    };
  }
  if (c.type === 'image') {
    // Renderer image của amis; label là alt text theo contract.
    return {
      type: 'image',
      src: c.src ?? '',
      alt: resolveLabel(c.label, locale),
      enlargeAble: false,
      visibleOn: conditionToAmis(c.visibleWhen),
    };
  }
  if (c.type === 'badge') {
    // amis không có renderer badge độc lập; tag là renderer gần nhất.
    const colors = {
      info: '#2563eb', success: '#16a34a', warning: '#d97706', danger: '#dc2626',
    } as const;
    return {
      type: 'tag',
      label: resolveLabel(c.text ?? c.label, locale),
      color: colors[c.level ?? 'info'],
      displayMode: 'normal',
      visibleOn: conditionToAmis(c.visibleWhen),
    };
  }
  if (c.type === 'progress') {
    // Bind variable (đọc 0-100 từ dữ liệu form) hoặc value tĩnh.
    // Renderer progress của amis không hiện label nên bọc wrapper + tpl.
    const label = resolveLabel(c.label, locale);
    const progress: AmisSchema = {
      type: 'progress',
      ...(c.variable ? { name: c.variable } : {}),
      value: Math.max(0, Math.min(100, c.value ?? 0)),
      showLabel: true,
    };
    return {
      type: 'wrapper',
      body: [
        ...(label ? [{ type: 'tpl', tpl: `<div>${escapeHtml(label)}</div>` }] : []),
        progress,
      ],
      visibleOn: conditionToAmis(c.visibleWhen),
    };
  }
  if (c.type === 'panel') {
    return {
      type: 'panel',
      title: resolveLabel(c.label, locale),
      body: componentsToAmis(c.components ?? [], locale),
      visibleOn: conditionToAmis(c.visibleWhen),
    };
  }
  if (c.type === 'tabs') {
    return {
      type: 'tabs',
      tabs: (c.tabs ?? []).map((tab) => ({
        title: resolveLabel(tab.label, locale),
        body: componentsToAmis(tab.components, locale),
      })),
      visibleOn: conditionToAmis(c.visibleWhen),
    };
  }
  const base: AmisSchema = {
    name: c.variable,
    label: resolveLabel(c.label, locale),
    required: c.required ?? false,
    visibleOn: conditionToAmis(c.visibleWhen),
    requiredOn: conditionToAmis(c.requiredWhen),
    placeholder: c.placeholder === undefined
      ? undefined
      : resolveLabel(c.placeholder, locale),
  };
  switch (c.type) {
    case 'text':
      return { ...base, type: 'input-text' };
    case 'number':
      return { ...base, type: 'input-number' };
    case 'textarea':
      return { ...base, type: 'textarea' };
    case 'date':
      return { ...base, type: 'input-date', format: 'YYYY-MM-DD', valueFormat: 'YYYY-MM-DD' };
    case 'checkbox':
      return { ...base, type: 'checkbox' };
    case 'switch':
      return { ...base, type: 'switch' };
    case 'hidden':
      return { type: 'hidden', name: c.variable };
    case 'select':
      return { ...base, type: 'select', ...datasourceToAmis(c.datasource, locale) };
    case 'radio':
      return { ...base, type: 'radios', ...datasourceToAmis(c.datasource, locale) };
    case 'file':
      // Upload thật POST /api/forms/files (multipart); fetcher chuyển
      // {fileId,name,size,contentType} thành value=fileId + metadata,
      // biến form giữ cả object nên submit lưu fileId/metadata.
      return {
        ...base,
        type: 'input-file',
        receiver: `post:${FILE_UPLOAD_URL}`,
        accept: c.accept,
        maxSize: c.maxSize,
        asBase64: false,
        extractValue: false,
        joinValues: false,
      };
    case 'richText':
      // Custom renderer nhẹ contentEditable (CustomRenderers.tsx), giá trị
      // là chuỗi HTML; tránh input-rich-text của amis kéo tinymce nặng.
      return { ...base, type: 'flw-rich-text' };
    case 'signature':
      // Custom renderer canvas, giá trị là data URL PNG.
      return { ...base, type: 'flw-signature' };
    case 'userPicker':
      // Custom renderer đăng ký trong UserPicker.tsx, datasource
      // /api/identity/users|groups theo pickerKind.
      return { ...base, type: 'flw-user-picker', pickerKind: c.pickerKind ?? 'userGroup' };
    case 'subform':
      return {
        ...base,
        type: 'combo',
        multiple: c.repeat ?? false,
        multiLine: true,
        addable: c.repeat ?? false,
        removable: c.repeat ?? false,
        items: (c.components ?? []).map((child) => ({
          ...componentToAmis(child, locale),
          // Combo không nhận grid lồng; bề rộng con qua className
          // flw-col-* + CSS trong styles.css (columnClassName bị combo
          // bỏ qua ở mode normal — kiểm chứng browser 2026-12-15).
          ...(layoutSpan(child) < 12
            ? {
                className: `flw-col-${layoutSpan(child)}`,
                columnClassName: `flw-col-${layoutSpan(child)}`,
              }
            : {}),
        })),
      };
  }
}


/**
 * Đóng danh sách component thành hàng theo layout lưới 12 cột.
 * Component span 12 (mặc định, definition cũ) giữ nguyên render trực tiếp
 * một hàng như trước; các component span < 12 liên tiếp được gom vào một
 * amis `grid` (columns md=span) cho tới khi đầy 12 cột thì xuống hàng.
 * offset dịch bằng margin-left theo % vì grid amis không có offset class.
 * visibleOn gắn cả lên cột để component ẩn không để lại khoảng trống.
 */
export function componentsToAmis(
  components: FormComponent[],
  locale: Locale,
): AmisSchema[] {
  const out: AmisSchema[] = [];
  let columns: AmisSchema[] = [];
  let used = 0;
  const flush = () => {
    if (columns.length > 0) {
      out.push({ type: 'grid', columns });
      columns = [];
      used = 0;
    }
  };
  for (const component of components) {
    const span = layoutSpan(component);
    const offset = layoutOffset(component);
    if (component.type === 'hidden' || (span >= 12 && offset === 0)) {
      flush();
      out.push(componentToAmis(component, locale));
      continue;
    }
    if (used + offset + span > 12) {
      flush();
    }
    columns.push({
      md: span,
      ...(offset > 0
        ? { style: { marginLeft: `${(offset / 12) * 100}%` } }
        : {}),
      visibleOn: conditionToAmis(component.visibleWhen),
      body: [componentToAmis(component, locale)],
    });
    used += offset + span;
    if (used >= 12) {
      flush();
    }
  }
  flush();
  return out;
}

/** Mọi biến của form (kể cả subform là một biến mảng) cho payload outcome. */
export function formVariables(form: FormSchema): string[] {
  // Biến phẳng cấp form: gồm con của panel/tabs, richText/signature;
  // display (kể cả progress đọc variable) không vào payload submit.
  return boundComponents(form.components).map((ref) => ref.variable);
}

/** Body submit chuẩn: {outcome, variables: {...}} dạng data-mapping amis
 *  (dataMapping của amis-core đệ quy object lồng nhau). */
export function submitData(form: FormSchema, outcomeValue: string): AmisSchema {
  const variables: Record<string, string> = {};
  for (const variable of formVariables(form)) {
    if (variable !== 'outcome') {
      variables[variable] = `\${${variable}}`;
    }
  }
  return { outcome: outcomeValue, variables };
}

export function submitUrl(form: FormSchema): string {
  return formSubmitUrl(form.key);
}

/** Tùy chọn render theo ngữ cảnh: form thường / task form / start form
 *  chỉ khác endpoint submit, dữ liệu đầu và currentUser cho flw.*. */
export interface FormToAmisOptions {
  submitUrl?: string;
  initialData?: Record<string, unknown>;
  currentUser?: string;
  /** Nhận dữ liệu form mỗi lần thay đổi (amis form onChange) — builder
   *  dùng để giữ dữ liệu nhập thử của preview khi sửa thuộc tính. */
  onDataChange?: (values: Record<string, unknown>) => void;
}

function outcomeToAmis(
  form: FormSchema,
  outcome: FormOutcome,
  locale: Locale,
  targetSubmitUrl: string,
  formId: string,
): AmisSchema {
  const base: AmisSchema = {
    type: 'button',
    label: resolveLabel(outcome.label, locale),
    level: outcome.primary ? 'primary' : 'default',
  };
  if (outcome.ignoreValidation) {
    // Bỏ qua validation: không submit form amis (submit luôn validate),
    // mà gọi ajax trực tiếp tới endpoint submit thật.
    return {
      ...base,
      onEvent: {
        click: {
          actions: [
            {
              actionType: 'ajax',
              args: {
                api: {
                  method: 'post',
                  url: targetSubmitUrl,
                  data: submitData(form, outcome.value),
                },
              },
            },
          ],
        },
      },
    };
  }
  return {
    ...base,
    onEvent: {
      click: {
        actions: [
          // componentId bắt buộc: action submit/setValue không target
          // thì amis không tìm thấy form, bấm outcome không phát request
          // (phát hiện khi test browser thật 2026-12-15).
          { actionType: 'setValue', componentId: formId, args: { value: { outcome: outcome.value } } },
          { actionType: 'submit', componentId: formId },
        ],
      },
    },
  };
}

export function formToAmis(
  form: FormSchema,
  locale: Locale = 'vi',
  options: FormToAmisOptions = {},
): AmisSchema {
  const primaryOutcome = form.outcomes.find((o) => o.primary)?.value
    ?? form.outcomes[0]?.value;
  const targetSubmitUrl = options.submitUrl ?? submitUrl(form);
  const formId = `flw-form-${form.key.replace(/[^A-Za-z0-9_-]/g, '-')}`;
  return {
    type: 'page',
    title: resolveLabel(form.name, locale),
    body: {
      type: 'form',
      id: formId,
      name: formId,
      title: '',
      // Submit thật {outcome, variables} tới endpoint theo ngữ cảnh:
      // /api/forms/{key}/submit | /api/forms/tasks/{taskId}/submit |
      // /api/forms/start/{processKey}/submit |
      // /api/forms/process-instances/{id}/submit |
      // /api/forms/case-instances/{id}/submit. Outcome thường đi qua form
      // submit (validate đầy đủ) với data-mapping lấy outcome từ biến
      // hidden; outcome ignoreValidation gọi ajax trực tiếp.
      api: {
        method: 'post',
        url: targetSubmitUrl,
        data: { ...submitData(form, primaryOutcome ?? ''), outcome: '${outcome}' },
      },
      ...(options.onDataChange
        ? { onChange: (values: Record<string, unknown>) => options.onDataChange?.(values) }
        : {}),
      data: {
        ...options.initialData,
        outcome: primaryOutcome,
        // flw.currentUser dịch sang biến này (không nằm trong submitData
        // nên không bị gửi thành process variable).
        [FLW_CURRENT_USER_VARIABLE]: options.currentUser ?? '',
      },
      body: componentsToAmis(form.components, locale),
      actions: form.outcomes.map((o) => outcomeToAmis(form, o, locale, targetSubmitUrl, formId)),
    },
  };
}

/** Parse definition JSON trong builder; sai cú pháp/thiếu mảng thì trả error
 *  thay vì throw để preview giữ bản hợp lệ gần nhất. */
export function parseFormDefinition(
  text: string,
): { schema: FormSchema | null; error: string | null } {
  try {
    const parsed = JSON.parse(text) as FormSchema;
    if (!parsed || !Array.isArray(parsed.components) || !Array.isArray(parsed.outcomes)) {
      return { schema: null, error: 'Definition phải có components[] và outcomes[].' };
    }
    return { schema: parsed, error: null };
  } catch (error) {
    return {
      schema: null,
      error: `JSON sai cú pháp: ${error instanceof Error ? error.message : String(error)}`,
    };
  }
}

export function pageToAmis(page: PageSchema, locale: Locale = 'vi'): AmisSchema {
  const dataUrl = page.datasource.url ?? pageDataUrl(page.key);
  const separator = dataUrl.includes('?') ? '&' : '?';
  return {
    type: 'page',
    title: resolveLabel(page.name, locale),
    body: {
      type: 'crud',
      // Data từ /api/pages/{key}/data trả {items,total}; query params
      // để backend filter/sort/paginate.
      api: `get:${dataUrl}${separator}page=\${page}&perPage=\${perPage}&orderBy=\${orderBy}&orderDir=\${orderDir}&keyword=\${keyword}`,
      syncLocation: false,
      perPage: 5,
      filterTogglable: true,
      filter: {
        title: '',
        body: [{
          type: 'input-text',
          name: page.filterField ?? 'keyword',
          label: locale === 'vi' ? 'Từ khóa' : 'Keyword',
          clearable: true,
        }],
      },
      columns: page.columns.map((c) => ({
        name: c.name,
        label: resolveLabel(c.label, locale),
        sortable: c.sortable ?? false,
      })),
    },
  };
}
