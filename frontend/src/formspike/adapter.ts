import { conditionToAmis } from './condition';
import {
  Datasource,
  FormComponent,
  FormOutcome,
  FormSchema,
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

function componentToAmis(c: FormComponent, locale: Locale): AmisSchema {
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
      // Chưa có backend upload: fetcher chặn receiver, trả metadata file.
      return {
        ...base,
        type: 'input-file',
        receiver: 'post:/spike/upload',
        accept: c.accept,
        maxSize: c.maxSize,
        asBase64: false,
      };
    case 'userPicker':
      // Custom renderer đăng ký trong UserPicker.tsx.
      return { ...base, type: 'flw-user-picker' };
    case 'subform':
      return {
        ...base,
        type: 'combo',
        multiple: c.repeat ?? false,
        multiLine: true,
        addable: c.repeat ?? false,
        removable: c.repeat ?? false,
        items: (c.components ?? []).map((child) => componentToAmis(child, locale)),
      };
  }
}

/** Mọi biến của form (kể cả subform là một biến mảng) cho payload outcome. */
export function formVariables(form: FormSchema): string[] {
  return form.components.map((c) => c.variable);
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
  return `/api/forms/${encodeURIComponent(form.key)}/submit`;
}

function outcomeToAmis(form: FormSchema, outcome: FormOutcome, locale: Locale): AmisSchema {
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
                  url: submitUrl(form),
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
          { actionType: 'setValue', args: { value: { outcome: outcome.value } } },
          { actionType: 'submit' },
        ],
      },
    },
  };
}

export function formToAmis(form: FormSchema, locale: Locale = 'vi'): AmisSchema {
  const primaryOutcome = form.outcomes.find((o) => o.primary)?.value
    ?? form.outcomes[0]?.value;
  return {
    type: 'page',
    title: resolveLabel(form.name, locale),
    body: {
      type: 'form',
      title: '',
      // Submit thật: POST /api/forms/{key}/submit {outcome, variables}.
      // Outcome thường đi qua form submit (validate đầy đủ) với data-mapping
      // lấy outcome từ biến hidden; fetcher hiển thị submissionId/problems.
      api: {
        method: 'post',
        url: submitUrl(form),
        data: { ...submitData(form, primaryOutcome ?? ''), outcome: '${outcome}' },
      },
      data: { outcome: primaryOutcome },
      body: form.components.map((c) => componentToAmis(c, locale)),
      actions: form.outcomes.map((o) => outcomeToAmis(form, o, locale)),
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
  return {
    type: 'page',
    title: resolveLabel(page.name, locale),
    body: {
      type: 'crud',
      api: `get:${page.datasource.url}?page=\${page}&perPage=\${perPage}&orderBy=\${orderBy}&orderDir=\${orderDir}&keyword=\${keyword}`,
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
