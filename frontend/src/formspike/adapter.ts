import { conditionToAmis } from './condition';
import { FormComponent, FormOutcome, FormSchema, PageSchema } from './schema';

// Adapter schema của mình -> amis schema.

type AmisSchema = Record<string, unknown>;

function datasourceOptions(c: FormComponent): AmisSchema {
  if (c.datasource?.kind === 'static') {
    return { options: c.datasource.options };
  }
  if (c.datasource?.kind === 'masterData') {
    // Master data: fetcher của panel chuyển response thành options.
    return {
      source: `/api/master-data/collections/${c.datasource.collectionKey}/autocomplete?q=&limit=20`,
    };
  }
  return {};
}

function componentToAmis(c: FormComponent): AmisSchema {
  const base: AmisSchema = {
    name: c.variable,
    label: c.label,
    required: c.required ?? false,
    visibleOn: conditionToAmis(c.visibleWhen),
    requiredOn: conditionToAmis(c.requiredWhen),
    placeholder: c.placeholder,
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
      return { ...base, type: 'select', ...datasourceOptions(c) };
    case 'radio':
      return { ...base, type: 'radios', ...datasourceOptions(c) };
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
        items: (c.components ?? []).map(componentToAmis),
      };
  }
}

/** Mọi biến của form (kể cả subform là một biến mảng) cho payload outcome. */
export function formVariables(form: FormSchema): string[] {
  return form.components.map((c) => c.variable);
}

function outcomeToAmis(form: FormSchema, outcome: FormOutcome): AmisSchema {
  const base: AmisSchema = {
    type: 'button',
    label: outcome.label,
    level: outcome.primary ? 'primary' : 'default',
  };
  if (outcome.ignoreValidation) {
    // Bỏ qua validation: không submit form amis (submit luôn validate),
    // mà gọi ajax trực tiếp với payload outcome + variables hiện tại.
    const data: Record<string, string> = { outcome: outcome.value };
    for (const variable of formVariables(form)) {
      if (variable !== 'outcome') {
        data[variable] = `\${${variable}}`;
      }
    }
    return {
      ...base,
      onEvent: {
        click: {
          actions: [
            {
              actionType: 'ajax',
              args: {
                api: { method: 'post', url: '/spike/outcome', data },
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

export function formToAmis(form: FormSchema): AmisSchema {
  return {
    type: 'page',
    title: form.name,
    body: {
      type: 'form',
      title: '',
      api: 'post:/spike/outcome',
      data: { outcome: form.outcomes.find((o) => o.primary)?.value ?? form.outcomes[0]?.value },
      body: form.components.map(componentToAmis),
      actions: form.outcomes.map((o) => outcomeToAmis(form, o)),
    },
  };
}

export function pageToAmis(page: PageSchema): AmisSchema {
  return {
    type: 'page',
    title: page.name,
    body: {
      type: 'crud',
      api: `get:${page.datasource.url}?page=\${page}&perPage=\${perPage}&orderBy=\${orderBy}&orderDir=\${orderDir}&keyword=\${keyword}`,
      syncLocation: false,
      perPage: 5,
      filterTogglable: true,
      filter: {
        title: '',
        body: [{ type: 'input-text', name: page.filterField ?? 'keyword', label: 'Keyword', clearable: true }],
      },
      columns: page.columns.map((c) => ({
        name: c.name,
        label: c.label,
        sortable: c.sortable ?? false,
      })),
    },
  };
}
