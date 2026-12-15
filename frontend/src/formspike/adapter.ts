import { FormComponent, FormSchema, PageSchema } from './schema';

// Adapter schema của mình -> amis schema.
// Điều kiện của mình là biểu thức trần ("amount > 100000");
// amis dùng cú pháp "${...}" cho visibleOn/requiredOn.

type AmisSchema = Record<string, unknown>;

function condition(expr?: string): string | undefined {
  return expr ? `\${${expr}}` : undefined;
}

function componentToAmis(c: FormComponent): AmisSchema {
  const base: AmisSchema = {
    name: c.variable,
    label: c.label,
    required: c.required ?? false,
    visibleOn: condition(c.visibleWhen),
    requiredOn: condition(c.requiredWhen),
    placeholder: c.placeholder,
  };
  switch (c.type) {
    case 'text':
      return { ...base, type: 'input-text' };
    case 'number':
      return { ...base, type: 'input-number' };
    case 'textarea':
      return { ...base, type: 'textarea' };
    case 'hidden':
      return { type: 'hidden', name: c.variable, value: 'approve' };
    case 'select': {
      if (c.datasource?.kind === 'static') {
        return { ...base, type: 'select', options: c.datasource.options };
      }
      // Master data: fetcher của panel chuyển response thành options.
      return {
        ...base,
        type: 'select',
        source: `/api/master-data/collections/${c.datasource?.collectionKey}/autocomplete?q=&limit=20`,
      };
    }
  }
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
      actions: form.outcomes.map((o) => ({
        type: 'button',
        label: o.label,
        level: o.primary ? 'primary' : 'default',
        actionType: 'submit',
        // Outcome không phải primary: set biến outcome trước khi submit.
        ...(o.primary
          ? {}
          : {
              onEvent: {
                click: {
                  actions: [
                    { actionType: 'setValue', args: { value: { outcome: o.value } } },
                    { actionType: 'submit' },
                  ],
                },
              },
            }),
      })),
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
