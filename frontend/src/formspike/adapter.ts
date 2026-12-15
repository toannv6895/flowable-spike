import {
  conditionToAmis, FLW_CURRENT_USER_VARIABLE, negatedConditionToAmis,
} from './condition';
import { boundComponents } from './builder';
import {
  FILE_UPLOAD_URL,
  formSubmitUrl,
  pageDataUrl,
  pageExportCsvUrl,
  QUERY_TABLE_URL,
  WORK_CASE_INSTANCES_URL,
  WORK_PROCESS_INSTANCES_URL,
  workTasksUrl,
} from './constants';
import {
  Datasource,
  FormComponent,
  FormOutcome,
  FormSchema,
  layoutOffset,
  layoutSpan,
  LegacyDatasource,
  Locale,
  PageColumn,
  PageSchema,
  PageSort,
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
    case 'dataObject': {
      const query = new URLSearchParams();
      if (ds.labelField) query.set('labelField', ds.labelField);
      if (ds.valueField) query.set('valueField', ds.valueField);
      const suffix = query.toString() ? `?${query.toString()}` : '';
      return {
        source: {
          method: 'get',
          url: `/api/forms/datasources/data-object/${encodeURIComponent(ds.definitionKey)}${suffix}`,
        },
      };
    }
  }
}

function escapeHtml(text: string): string {
  return text
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

/** Ngữ cảnh render: id form amis để action setValue/submit nhắm đúng form. */
export interface AdapterContext {
  formId?: string;
}

/**
 * Base props dùng chung -> amis:
 * - disabled / enabledWhen (phủ định thành disabledOn)
 * - tooltip -> labelRemark, description (escape, amis render HTML)
 * - labelPosition top -> labelAlign top; left -> mode horizontal +
 *   labelAlign left (labelAlign chỉ có tác dụng ở mode horizontal)
 * - tabIndex truyền qua schema: amis Action (button) hỗ trợ thật; form
 *   item của amis không khai tabIndex nên phần lớn control bỏ qua.
 */
export function basePropsToAmis(c: FormComponent, locale: Locale): AmisSchema {
  const tooltip = c.tooltip === undefined ? '' : resolveLabel(c.tooltip, locale);
  const description = c.description === undefined
    ? '' : resolveLabel(c.description, locale);
  return {
    ...(c.disabled ? { disabled: true } : {}),
    ...(c.enabledWhen ? { disabledOn: negatedConditionToAmis(c.enabledWhen) } : {}),
    ...(tooltip ? { labelRemark: { content: tooltip } } : {}),
    ...(description ? { description: escapeHtml(description) } : {}),
    ...(c.labelPosition === 'left'
      ? { mode: 'horizontal', labelAlign: 'left' }
      : c.labelPosition === 'top' ? { labelAlign: 'top' } : {}),
    ...(c.tabIndex !== undefined ? { tabIndex: c.tabIndex } : {}),
  };
}

/**
 * Script actionButton giới hạn an toàn: chỉ các phép gán literal
 * `variable = 'text' | 123 | true | false | null` cách nhau bởi `;`
 * hoặc xuống dòng. Không eval, không gọi hàm/biểu thức; ngoài dạng này
 * trả null để adapter render nút disabled kèm tooltip giải thích.
 */
export function parseScriptAction(
  script: string | undefined,
): Record<string, string | number | boolean | null> | null {
  if (!script || !script.trim()) {
    return null;
  }
  const assignments: Record<string, string | number | boolean | null> = {};
  const pattern = /^\s*([A-Za-z_$][A-Za-z0-9_$]*)\s*=\s*(?:'((?:\\.|[^'\\])*)'|"((?:\\.|[^"\\])*)"|(-?\d+(?:\.\d+)?)|(true|false|null))\s*$/;
  for (const part of script.split(/[;\n]/)) {
    if (!part.trim()) continue;
    const match = pattern.exec(part);
    if (!match) {
      return null;
    }
    const [, variable, single, double, number, keyword] = match;
    assignments[variable] = single !== undefined
      ? single.replace(/\\(.)/g, '$1')
      : double !== undefined
        ? double.replace(/\\(.)/g, '$1')
        : number !== undefined
          ? Number(number)
          : keyword === 'null' ? null : keyword === 'true';
  }
  return Object.keys(assignments).length > 0 ? assignments : null;
}

function componentToAmis(
  c: FormComponent,
  locale: Locale,
  context: AdapterContext = {},
): AmisSchema {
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
      body: componentsToAmis(c.components ?? [], locale, context),
      visibleOn: conditionToAmis(c.visibleWhen),
    };
  }
  if (c.type === 'tabs') {
    return {
      type: 'tabs',
      tabs: (c.tabs ?? []).map((tab) => ({
        title: resolveLabel(tab.label, locale),
        body: componentsToAmis(tab.components, locale, context),
      })),
      visibleOn: conditionToAmis(c.visibleWhen),
    };
  }
  if (c.type === 'wizard') {
    // KHÔNG dùng amis wizard: mỗi bước của amis wizard là một FormStore
    // riêng, giá trị không nằm phẳng trong form ngoài nên submitData
    // ${var} sẽ rỗng. Custom renderer flw-wizard (CustomRenderers.tsx)
    // vẽ thanh bước bằng amis Steps + nút Trước/Tiếp, component con vẫn
    // đăng ký vào form ngoài như panel/tabs. Đánh đổi: không validate
    // từng bước khi bấm Tiếp bằng logic thuần wizard.ts trên giá trị form
    // hiện tại (chặn + hiện lỗi tại bước); submit vẫn validate toàn form.
    return {
      type: 'flw-wizard',
      title: resolveLabel(c.label, locale),
      steps: (c.steps ?? []).map((step) => ({
        title: resolveLabel(step.label, locale),
        body: componentsToAmis(step.components, locale, context),
      })),
      prevLabel: locale === 'vi' ? 'Trước' : 'Previous',
      nextLabel: locale === 'vi' ? 'Tiếp' : 'Next',
      // Schema gốc của từng bước để renderer validate required/type/
      // requiredWhen khi bấm Next (wizard.ts); Back không validate.
      validationSteps: (c.steps ?? []).map((step) => step.components),
      flwLocale: locale,
      visibleOn: conditionToAmis(c.visibleWhen),
      ...basePropsToAmis(c, locale),
    };
  }
  if (c.type === 'accordion') {
    return {
      type: 'collapse-group',
      accordion: true,
      activeKey: [0],
      body: (c.sections ?? []).map((section, index) => ({
        type: 'collapse',
        key: index,
        header: resolveLabel(section.label, locale),
        body: componentsToAmis(section.components, locale, context),
      })),
      visibleOn: conditionToAmis(c.visibleWhen),
    };
  }
  if (c.type === 'modal') {
    // Nút mở amis dialog chứa form con (không api): xác nhận dialog thì
    // mergeData gộp giá trị form con vào data scope cha, biến phẳng cấp
    // form như panel/tabs. Chưa kiểm chứng bằng browser thật trong đợt
    // này — cần test tay xác nhận merge vào submit payload.
    return {
      type: 'button',
      className: 'flw-action-btn',
      label: resolveLabel(c.triggerLabel ?? c.label, locale),
      actionType: 'dialog',
      mergeData: true,
      dialog: {
        title: resolveLabel(c.label, locale),
        body: {
          type: 'form',
          title: '',
          body: componentsToAmis(c.components ?? [], locale, context),
        },
      },
      visibleOn: conditionToAmis(c.visibleWhen),
      ...basePropsToAmis(c, locale),
    };
  }
  if (c.type === 'alert') {
    const text = resolveLabel(c.text ?? c.label, locale);
    const title = c.text ? resolveLabel(c.label, locale) : '';
    return {
      type: 'alert',
      level: c.level ?? 'info',
      showIcon: true,
      ...(title && title !== text ? { title } : {}),
      body: text,
      visibleOn: conditionToAmis(c.visibleWhen),
    };
  }
  if (c.type === 'actionButton') {
    const action = c.action ?? { kind: 'script' as const };
    const button: AmisSchema = {
      type: 'button',
      className: 'flw-action-btn',
      label: resolveLabel(c.label, locale),
      visibleOn: conditionToAmis(c.visibleWhen),
      ...basePropsToAmis(c, locale),
    };
    if (action.kind === 'service') {
      return {
        ...button,
        onEvent: {
          click: {
            actions: [{
              actionType: 'ajax',
              args: {
                api: {
                  method: 'post',
                  url: '/api/forms/datasources/service-registry',
                  data: {
                    serviceKey: action.serviceKey ?? '',
                    operationKey: action.operationKey ?? '',
                    parameters: action.parameters ?? {},
                  },
                },
              },
            }],
          },
        },
      };
    }
    const assignments = parseScriptAction(action.script);
    if (!assignments) {
      // Script ngoài dạng gán literal an toàn: không eval, nút disabled
      // và tooltip nói rõ giới hạn thay vì chạy lặng lẽ sai.
      return {
        ...button,
        disabled: true,
        tooltip: locale === 'vi'
          ? 'Script không hỗ trợ: chỉ gán literal dạng biến = giá trị '
            + "(vd status = 'done'; amount = 100)."
          : 'Unsupported script: only literal assignments like '
            + "status = 'done'; amount = 100.",
      };
    }
    return {
      ...button,
      onEvent: {
        click: {
          actions: [{
            actionType: 'setValue',
            ...(context.formId ? { componentId: context.formId } : {}),
            args: { value: assignments },
          }],
        },
      },
    };
  }
  if (c.type === 'chart') {
    // Custom SVG nhẹ (flw-chart) thay amis chart: renderer chart của amis
    // kéo echarts (~1 MB minified) vào bundle form vốn đã ~2.5 MB.
    return {
      type: 'flw-chart',
      title: resolveLabel(c.label, locale),
      chartType: c.chartType ?? 'bar',
      // KHÔNG đặt tên prop là `data`: amis ghi đè bằng data scope của form
      // (object) khiến renderer crash .filter (test browser 2026-12-15).
      points: (c.data ?? []).map((point) => ({
        label: resolveLabel(point.label, locale),
        value: point.value,
      })),
      visibleOn: conditionToAmis(c.visibleWhen),
    };
  }
  if (c.type === 'validationPanel') {
    // Custom renderer đọc lỗi từ formStore của amis (items[].errors) và
    // tự cập nhật qua mobx observer; không có lỗi thì hiện emptyText.
    return {
      type: 'flw-validation-panel',
      title: resolveLabel(c.label, locale),
      emptyText: locale === 'vi'
        ? 'Chưa có lỗi validation.'
        : 'No validation errors.',
      visibleOn: conditionToAmis(c.visibleWhen),
    };
  }

/** Cột bảng cho list/queryTable/masterDetail: label đã resolve locale. */
function columnsToAmis(columns: PageColumn[] | undefined, locale: Locale) {
  return (columns ?? []).map((column) => ({
    name: column.name,
    label: resolveLabel(column.label, locale),
    ...(column.cellType ? { cellType: column.cellType } : {}),
    ...(column.linkTemplate ? { linkTemplate: column.linkTemplate } : {}),
  }));
}

function listTexts(locale: Locale) {
  return locale === 'vi'
    ? {
        emptyText: 'Không có dữ liệu.',
        loadingText: 'Đang tải…',
        errorPrefix: 'Tải dữ liệu thất bại',
        openLabel: 'Mở',
        prevLabel: 'Trước',
        nextLabel: 'Tiếp',
      }
    : {
        emptyText: 'No data.',
        loadingText: 'Loading…',
        errorPrefix: 'Failed to load data',
        openLabel: 'Open',
        prevLabel: 'Previous',
        nextLabel: 'Next',
      };
}


  if (c.type === 'taskList' || c.type === 'processList' || c.type === 'caseList') {
    // Custom renderer flw-work-list: GET work endpoint qua env.fetcher
    // (identity header), bảng cột cấu hình, nút Mở gọi
    // env.flwOpenWorkItem (WorkPanel mở form task/instance); không có
    // handler thì nút là link tới API form tương ứng.
    const kind = c.type === 'taskList' ? 'task'
      : c.type === 'processList' ? 'process' : 'case';
    return {
      type: 'flw-work-list',
      title: resolveLabel(c.label, locale),
      kind,
      url: kind === 'task'
        ? workTasksUrl(Boolean(c.mineOnly))
        : kind === 'process'
          ? WORK_PROCESS_INSTANCES_URL
          : WORK_CASE_INSTANCES_URL,
      columns: columnsToAmis(c.columns, locale),
      maxRows: c.maxRows,
      flwLocale: locale,
      ...listTexts(locale),
      visibleOn: conditionToAmis(c.visibleWhen),
    };
  }
  if (c.type === 'queryTable') {
    // POST /api/forms/query-table {source,definitionKey,filters,page,
    // perPage} -> {items,total}; maxRows làm perPage, có phân trang.
    return {
      type: 'flw-query-table',
      title: resolveLabel(c.label, locale),
      url: QUERY_TABLE_URL,
      query: {
        source: c.query?.source ?? 'dataObject',
        ...(c.query?.definitionKey
          ? { definitionKey: c.query.definitionKey } : {}),
        filters: c.query?.filters ?? [],
      },
      columns: columnsToAmis(c.columns, locale),
      maxRows: c.maxRows,
      flwLocale: locale,
      ...listTexts(locale),
      visibleOn: conditionToAmis(c.visibleWhen),
    };
  }
  if (c.type === 'documentGallery') {
    // Thumbnail ảnh + link tải từ fileIds tĩnh hoặc biến file (đọc data
    // scope); renderer tải blob qua env.fetchBlob để gắn identity header.
    return {
      type: 'flw-document-gallery',
      title: resolveLabel(c.label, locale),
      fileIds: c.fileIds ?? [],
      variableName: c.variable,
      height: c.height,
      flwLocale: locale,
      emptyText: locale === 'vi' ? 'Chưa có tài liệu.' : 'No documents.',
      downloadLabel: locale === 'vi' ? 'Tải xuống' : 'Download',
      visibleOn: conditionToAmis(c.visibleWhen),
    };
  }
  if (c.type === 'pdfViewer') {
    return {
      type: 'flw-pdf-viewer',
      title: resolveLabel(c.label, locale),
      src: c.src ?? '',
      fileId: c.fileIds?.[0],
      variableName: c.variable,
      height: c.height ?? 480,
      flwLocale: locale,
      emptyText: locale === 'vi'
        ? 'Chưa cấu hình PDF (src hoặc file).'
        : 'No PDF configured (src or file).',
      downloadLabel: locale === 'vi' ? 'Mở / tải PDF' : 'Open / download PDF',
      visibleOn: conditionToAmis(c.visibleWhen),
    };
  }
  if (c.type === 'blankSpace') {
    const height = Math.max(0, Math.min(2000, Math.round(c.height ?? 24)));
    return {
      type: 'tpl',
      tpl: `<div aria-hidden="true" style="height:${height}px"></div>`,
      visibleOn: conditionToAmis(c.visibleWhen),
    };
  }
  if (c.type === 'textDisplay') {
    // Custom renderer render text thuần (React escape), đọc biến nếu có.
    return {
      type: 'flw-text-display',
      title: resolveLabel(c.label, locale),
      text: c.text === undefined ? '' : resolveLabel(c.text, locale),
      variableName: c.variable,
      visibleOn: conditionToAmis(c.visibleWhen),
    };
  }
  if (c.type === 'textList') {
    const items = (c.items ?? [])
      .map((item) => `<li>${escapeHtml(resolveLabel(item, locale))}</li>`)
      .join('');
    const title = resolveLabel(c.label, locale);
    return {
      type: 'tpl',
      tpl: `${title ? `<div><strong>${escapeHtml(title)}</strong></div>` : ''}`
        + `<ul>${items}</ul>`,
      visibleOn: conditionToAmis(c.visibleWhen),
    };
  }
  if (c.type === 'iframe') {
    // Custom renderer ép sandbox="allow-scripts" (không allow-same-origin)
    // + referrerPolicy="no-referrer"; chỉ nhận http/https.
    return {
      type: 'flw-iframe',
      title: resolveLabel(c.label, locale),
      src: c.src ?? '',
      height: c.height ?? 400,
      emptyText: locale === 'vi'
        ? 'Chưa cấu hình URL iframe hợp lệ (http/https).'
        : 'No valid iframe URL configured (http/https).',
      visibleOn: conditionToAmis(c.visibleWhen),
    };
  }
  if (c.type === 'masterDetail') {
    // Master list từ datasource static/masterData/dataObject (options
    // {label,value,...} qua endpoint resolve), chọn dòng hiện detail
    // fields (variable của detailComponents = tên field trong dòng).
    const ds = normalizeDatasource(c.datasource);
    const fetchSpec = ds && ds.type !== 'static'
      ? datasourceToAmis(c.datasource, locale).source
      : undefined;
    return {
      type: 'flw-master-detail',
      title: resolveLabel(c.label, locale),
      columns: columnsToAmis(c.columns, locale),
      detailFields: (c.detailComponents ?? []).map((detail) => ({
        name: detail.variable ?? '',
        label: resolveLabel(detail.label, locale),
        ...(detail.text !== undefined
          ? { text: resolveLabel(detail.text, locale) } : {}),
      })),
      ...(ds?.type === 'static'
        ? {
            rows: ds.options.map((option) => ({
              label: resolveLabel(option.label, locale),
              value: option.value,
            })),
          }
        : {}),
      ...(fetchSpec ? { fetchSpec } : {}),
      maxRows: c.maxRows,
      flwLocale: locale,
      ...listTexts(locale),
      detailEmptyText: locale === 'vi'
        ? 'Chọn một dòng để xem chi tiết.'
        : 'Select a row to see details.',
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
    ...basePropsToAmis(c, locale),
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
    case 'multiSelect':
      // joinValues/extractValue để biến giữ mảng giá trị, không phải
      // chuỗi nối dấu phẩy mặc định của amis select multiple.
      return {
        ...base, type: 'select', multiple: true,
        joinValues: false, extractValue: true,
        ...datasourceToAmis(c.datasource, locale),
      };
    case 'checkboxGroup':
      return {
        ...base, type: 'checkboxes',
        joinValues: false, extractValue: true,
        ...datasourceToAmis(c.datasource, locale),
      };
    case 'slider':
      return {
        ...base, type: 'input-range',
        min: c.min ?? 0, max: c.max ?? 100, step: c.step ?? 1,
        tooltipVisible: true,
      };
    case 'password':
      return { ...base, type: 'input-password' };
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
    case 'groupOfPeople':
      // Multi-select group từ /api/identity/groups; biến giữ mảng group id
      // (không tiền tố group: như userPicker).
      return { ...base, type: 'flw-group-picker', flwLocale: locale };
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
          ...componentToAmis(child, locale, context),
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
  context: AdapterContext = {},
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
      out.push(componentToAmis(component, locale, context));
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
      body: [componentToAmis(component, locale, context)],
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
  // Biến phẳng cấp form: gồm con của container phẳng (panel/tabs/wizard/
  // accordion/modal); display và component ignored không vào payload.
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
    // amis Button không forward aria-label từ schema; AmisFormView gắn
    // aria-label theo text + focus field lỗi đầu tiên qua class này.
    className: 'flw-outcome-btn',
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
      body: componentsToAmis(form.components, locale, { formId }),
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

/** linkTemplate {field} -> ${field} của amis; ${field} giữ nguyên. */
export function linkTemplateToAmis(template: string): string {
  return template.replace(/(?<!\$)\{([A-Za-z_$][A-Za-z0-9_$]*)\}/g, '${$1}');
}

/** sorts=field:asc,field2:desc cho multi-sort; field lạ bị loại. */
export function pageSortsParam(sorts: PageSort[] | undefined): string {
  return (sorts ?? [])
    .filter((sort) => /^[A-Za-z_$][A-Za-z0-9_$.-]*$/.test(sort.field))
    .map((sort) => `${sort.field}:${sort.direction === 'desc' ? 'desc' : 'asc'}`)
    .join(',');
}

export function pageToAmis(page: PageSchema, locale: Locale = 'vi'): AmisSchema {
  const dataUrl = page.datasource.url ?? pageDataUrl(page.key);
  const separator = dataUrl.includes('?') ? '&' : '?';
  const sorts = pageSortsParam(page.sorts);
  const pollingMs = page.pollingSeconds && page.pollingSeconds > 0
    ? Math.round(page.pollingSeconds * 1000)
    : undefined;
  return {
    type: 'page',
    title: resolveLabel(page.name, locale),
    body: {
      type: 'crud',
      // Data từ /api/pages/{key}/data trả {items,total}; query params
      // để backend filter/sort/paginate. Multi-sort: orderBy/orderDir là
      // cột chính khi bấm tiêu đề cột (amis CRUD chỉ có một cột sort),
      // sorts=field:asc,... là các cột phụ cấu hình trong page schema.
      api: `get:${dataUrl}${separator}page=\${page}&perPage=\${perPage}&orderBy=\${orderBy}&orderDir=\${orderDir}&keyword=\${keyword}`
        + (sorts ? `&sorts=${sorts}` : ''),
      syncLocation: false,
      perPage: 5,
      filterTogglable: true,
      ...(pollingMs
        ? {
            interval: pollingMs,
            silentPolling: true,
            stopAutoRefreshWhenModalIsOpen: true,
          }
        : {}),
      ...(page.exportCsv
        ? {
            // Export toàn bộ từ backend GET /api/pages/{key}/data/
            // export.csv (kèm sorts phụ nếu cấu hình), tải blob qua
            // env.fetchBlob để gắn identity header — không dùng
            // export-csv của amis CRUD (chỉ xuất trang đang tải).
            headerToolbar: [
              'bulkActions',
              {
                type: 'flw-export-csv',
                label: locale === 'vi' ? 'Xuất CSV' : 'Export CSV',
                url: pageExportCsvUrl(page.key)
                  + (sorts ? `?sorts=${sorts}` : ''),
                filename: `${page.key}.csv`,
                align: 'right',
              },
            ],
          }
        : {}),
      filter: {
        title: '',
        body: [{
          type: 'input-text',
          name: page.filterField ?? 'keyword',
          label: locale === 'vi' ? 'Từ khóa' : 'Keyword',
          clearable: true,
        }],
      },
      columns: page.columns.map((c) => {
        const column: AmisSchema = {
          name: c.name,
          label: resolveLabel(c.label, locale),
          sortable: c.sortable ?? false,
        };
        if (c.cellType === 'badge') {
          // tpl span thay renderer tag: label của tag sẽ đè tiêu đề cột.
          return {
            ...column,
            type: 'tpl',
            tpl: '<span style="display:inline-block;padding:1px 8px;'
              + 'border-radius:999px;background:#2563eb;color:#fff;'
              + `font-size:12px">\${${c.name}}</span>`,
          };
        }
        if (c.cellType === 'link') {
          const href = linkTemplateToAmis(c.linkTemplate ?? '#')
            .replace(/"/g, '&quot;');
          return {
            ...column,
            type: 'tpl',
            tpl: `<a href="${href}">\${${c.name}}</a>`,
          };
        }
        return column;
      }),
    },
  };
}
