import { describe, expect, it } from 'vitest';
import { formToAmis, pageSortsParam, pageToAmis } from './adapter';
import {
  boundComponents,
  createComponent,
  PALETTE,
} from './builder';
import { normalizePageDefinition, normalizePageSorts } from './normalize';
import { pageDefinitionPayload } from './pageBuilder';
import { FormComponent, FormSchema } from './schema';
import { evaluateCondition, validateWizardStep } from './wizard';

// Parity +12 component (tổng 44), wizard validate từng bước, multi-sort.

const NEW_TYPES = [
  'taskList', 'processList', 'caseList', 'documentGallery', 'pdfViewer',
  'queryTable', 'blankSpace', 'textDisplay', 'textList', 'groupOfPeople',
  'iframe', 'masterDetail',
] as const;

function formWith(components: FormComponent[]): FormSchema {
  return {
    key: 'parityForm',
    name: 'Parity',
    components,
    outcomes: [{ value: 'submit', label: 'Gửi', primary: true }],
  };
}

function amisBody(form: FormSchema): Record<string, unknown>[] {
  const amis = formToAmis(form, 'vi') as {
    body: { body: Record<string, unknown>[] };
  };
  return amis.body.body;
}

describe('parity components: palette + defaults', () => {
  it('palette has 44 types including the 12 new ones', () => {
    expect(PALETTE).toHaveLength(44);
    for (const type of NEW_TYPES) {
      expect(PALETTE.map((item) => item.type)).toContain(type);
    }
  });

  it('createComponent defaults: only groupOfPeople binds a variable', () => {
    for (const type of NEW_TYPES) {
      const created = createComponent(type, []);
      if (type === 'groupOfPeople') {
        expect(created.variable).toBe('groups');
      } else {
        expect(created.variable).toBeUndefined();
      }
    }
    expect(createComponent('taskList', []).columns?.map((c) => c.name))
      .toEqual(['name', 'assignee', 'dueDate']);
    expect(createComponent('queryTable', []).query)
      .toMatchObject({ source: 'dataObject', filters: [] });
    const master = createComponent('masterDetail', []);
    expect(master.detailComponents?.map((c) => c.variable))
      .toEqual(['label', 'value']);
    // Detail field không vào payload submit (masterDetail là display).
    expect(boundComponents([master])).toEqual([]);
    expect(boundComponents([createComponent('groupOfPeople', [])]))
      .toEqual([{ id: expect.any(String), variable: 'groups', type: 'groupOfPeople' }]);
  });
});

describe('parity components: adapter', () => {
  const components: FormComponent[] = [
    {
      id: 't1', type: 'taskList', label: 'Task của tôi', mineOnly: true,
      maxRows: 5,
      columns: [{ name: 'name', label: 'Task' },
        { name: 'assignee', label: 'Người thực hiện' }],
    },
    { id: 'p1', type: 'processList', label: 'Process',
      columns: [{ name: 'id', label: 'ID' }] },
    { id: 'c1', type: 'caseList', label: 'Case',
      columns: [{ name: 'id', label: 'ID' }] },
    {
      id: 'q1', type: 'queryTable', label: 'Truy vấn', maxRows: 20,
      query: {
        source: 'processVariables', definitionKey: 'loanApproval',
        filters: [{ field: 'status', operator: 'eq', value: 'open' }],
      },
      columns: [{ name: 'amount', label: 'Số tiền' }],
    },
    {
      id: 'g1', type: 'documentGallery', label: 'Tài liệu',
      fileIds: ['file-1', 'file-2'], variable: 'document', height: 96,
    },
    {
      id: 'pdf1', type: 'pdfViewer', label: 'PDF',
      fileIds: ['file-9'], height: 600,
    },
    { id: 'b1', type: 'blankSpace', label: '', height: 40 },
    {
      id: 'td1', type: 'textDisplay', label: 'Ghi chú',
      text: { vi: 'Xin chào', en: 'Hello' },
    },
    {
      id: 'tl1', type: 'textList', label: 'Danh sách',
      items: [{ vi: 'Một', en: 'One' }, '<script>x</script>'],
    },
    {
      id: 'grp1', type: 'groupOfPeople', label: 'Nhóm phê duyệt',
      variable: 'approverGroups', required: true,
    },
    {
      id: 'if1', type: 'iframe', label: 'Nhúng',
      src: 'https://example.com/embed', height: 320,
    },
    {
      id: 'md1', type: 'masterDetail', label: 'Khách hàng',
      datasource: { type: 'masterData', collectionKey: 'customers' },
      columns: [{ name: 'label', label: 'Tên' }],
      detailComponents: [
        { id: 'md1a', type: 'text', label: 'Mã', variable: 'value' },
        { id: 'md1b', type: 'text', label: 'Tên', variable: 'label' },
      ],
    },
  ];
  const body = amisBody(formWith(components));
  const byType = (type: string) => body.find((c) => c.type === type);

  it('work lists map to flw-work-list with contract URLs and columns', () => {
    const lists = body.filter((c) => c.type === 'flw-work-list');
    expect(lists).toHaveLength(3);
    expect(lists[0]).toMatchObject({
      kind: 'task', url: '/api/work/tasks?mine=true', maxRows: 5,
      columns: [{ name: 'name', label: 'Task' },
        { name: 'assignee', label: 'Người thực hiện' }],
    });
    expect(lists[1]).toMatchObject({
      kind: 'process', url: '/api/work/process-instances',
    });
    expect(lists[2]).toMatchObject({
      kind: 'case', url: '/api/work/case-instances',
    });
  });

  it('taskList without mineOnly hits plain tasks endpoint', () => {
    const [list] = amisBody(formWith([
      { id: 't', type: 'taskList', label: 'Task', columns: [] },
    ]));
    expect(list.url).toBe('/api/work/tasks');
  });

  it('queryTable posts query contract to /api/forms/query-table', () => {
    expect(byType('flw-query-table')).toMatchObject({
      url: '/api/forms/query-table',
      maxRows: 20,
      query: {
        source: 'processVariables', definitionKey: 'loanApproval',
        filters: [{ field: 'status', operator: 'eq', value: 'open' }],
      },
    });
  });

  it('gallery/pdf/text/iframe/masterDetail/group map to custom renderers', () => {
    expect(byType('flw-document-gallery')).toMatchObject({
      fileIds: ['file-1', 'file-2'], variableName: 'document', height: 96,
    });
    expect(byType('flw-pdf-viewer')).toMatchObject({
      fileId: 'file-9', height: 600,
    });
    expect(byType('flw-text-display')).toMatchObject({ text: 'Xin chào' });
    expect(byType('flw-iframe')).toMatchObject({
      src: 'https://example.com/embed', height: 320,
    });
    expect(byType('flw-group-picker')).toMatchObject({
      name: 'approverGroups', required: true,
    });
    const master = byType('flw-master-detail');
    expect(master).toMatchObject({
      fetchSpec: {
        method: 'get',
        url: '/api/forms/datasources/master-data/customers',
      },
      detailFields: [
        { name: 'value', label: 'Mã' },
        { name: 'label', label: 'Tên' },
      ],
    });
  });

  it('blankSpace and textList render as escaped tpl', () => {
    const tpls = body.filter((c) => c.type === 'tpl')
      .map((c) => String(c.tpl));
    expect(tpls.some((tpl) => tpl.includes('height:40px'))).toBe(true);
    const list = tpls.find((tpl) => tpl.includes('<ul>'));
    expect(list).toContain('<li>Một</li>');
    expect(list).toContain('&lt;script&gt;');
    expect(list).not.toContain('<script>x</script>');
  });

  it('masterDetail static datasource becomes rows, no fetchSpec', () => {
    const [master] = amisBody(formWith([{
      id: 'md', type: 'masterDetail', label: 'MD',
      datasource: {
        type: 'static',
        options: [{ label: { vi: 'Một', en: 'One' }, value: 'one' }],
      },
      columns: [{ name: 'label', label: 'Tên' }],
      detailComponents: [
        { id: 'd', type: 'text', label: 'Giá trị', variable: 'value' },
      ],
    }]));
    expect(master.rows).toEqual([{ label: 'Một', value: 'one' }]);
    expect(master.fetchSpec).toBeUndefined();
  });

  it('display parity types do not enter submit variables', () => {
    const amis = formToAmis(formWith(components), 'vi') as {
      body: { api: { data: { variables: Record<string, string> } } };
    };
    expect(Object.keys(amis.body.api.data.variables))
      .toEqual(['approverGroups']);
  });
});

describe('wizard step validation', () => {
  const step: FormComponent[] = [
    { id: 'a', type: 'text', label: 'Tên', variable: 'name', required: true },
    { id: 'b', type: 'number', label: 'Số tiền', variable: 'amount' },
    {
      id: 'c', type: 'textarea', label: 'Chi tiết nợ', variable: 'debt',
      requiredWhen: { op: 'eq', variable: 'hasDebt', value: true },
    },
    {
      id: 'd', type: 'text', label: 'Ẩn', variable: 'hiddenField',
      required: true,
      visibleWhen: { op: 'eq', variable: 'show', value: true },
    },
    {
      id: 'e', type: 'select', label: 'Loại', variable: 'kind',
      datasource: {
        type: 'static',
        options: [{ label: 'A', value: 'a' }, { label: 'B', value: 'b' }],
      },
    },
    {
      id: 'f', type: 'groupOfPeople', label: 'Nhóm', variable: 'groups',
      required: true,
    },
    {
      id: 'g', type: 'checkbox', label: 'Xác nhận', variable: 'confirmed',
      required: true,
    },
  ];

  it('blocks Next on missing required + requiredWhen, skips hidden', () => {
    const errors = validateWizardStep(step, { hasDebt: true }, 'vi');
    expect(errors.map((e) => e.variable))
      .toEqual(['name', 'debt', 'groups', 'confirmed']);
    expect(errors[0].message).toContain('bắt buộc');
  });

  it('passes when values are valid; requiredWhen off means optional', () => {
    expect(validateWizardStep(step, {
      name: 'An', amount: 100, hasDebt: false, kind: 'a',
      groups: ['managers'], confirmed: true,
    }, 'vi')).toEqual([]);
  });

  it('checks types: number, static option, array, date, slider range', () => {
    const errors = validateWizardStep([
      { id: 'n', type: 'number', label: 'Số', variable: 'n' },
      {
        id: 's', type: 'select', label: 'Chọn', variable: 's',
        datasource: { type: 'static', options: [{ label: 'A', value: 'a' }] },
      },
      { id: 'm', type: 'multiSelect', label: 'Nhiều', variable: 'm' },
      { id: 'd', type: 'date', label: 'Ngày', variable: 'd' },
      {
        id: 'r', type: 'slider', label: 'Trượt', variable: 'r',
        min: 0, max: 10,
      },
    ], { n: 'abc', s: 'zzz', m: 'not-array', d: '15/12/2026', r: 99 }, 'en');
    expect(errors.map((e) => e.variable)).toEqual(['n', 's', 'm', 'd', 'r']);
  });

  it('validates subform rows and flat containers recursively', () => {
    const errors = validateWizardStep([
      {
        id: 'panel', type: 'panel', label: 'Panel',
        components: [
          { id: 'x', type: 'text', label: 'Trong panel', variable: 'x', required: true },
        ],
      },
      {
        id: 'sub', type: 'subform', label: 'Dòng', variable: 'rows',
        repeat: true,
        components: [
          { id: 'y', type: 'text', label: 'Tên dòng', variable: 'name', required: true },
        ],
      },
    ], { rows: [{ name: 'ok' }, {}] }, 'vi');
    expect(errors.map((e) => e.variable)).toEqual(['x', 'name']);
    expect(errors[1].label).toContain('Dòng 2');
  });

  it('evaluateCondition handles node tree and simple strings', () => {
    const values = { amount: 200, status: 'open', note: '' };
    expect(evaluateCondition(
      { op: 'and', conditions: [
        { op: 'gt', variable: 'amount', value: 100 },
        { op: 'eq', variable: 'status', value: 'open' },
      ] }, values)).toBe(true);
    expect(evaluateCondition('flw.isEmpty(note)', values)).toBe(true);
    expect(evaluateCondition("status === 'open'", values)).toBe(true);
    expect(evaluateCondition('amount > 500', values)).toBe(false);
    // Chuỗi phức tạp không đoán: trả fallback.
    expect(evaluateCondition('foo(amount) && bar', values, false)).toBe(false);
    expect(evaluateCondition(undefined, values, false)).toBe(false);
  });

  it('adapter passes validationSteps + locale to wizard renderer', () => {
    const [wizard] = amisBody(formWith([{
      id: 'w', type: 'wizard', label: 'Wizard',
      steps: [
        { label: 'Bước 1', components: step },
        { label: 'Bước 2', components: [] },
      ],
    }]));
    expect(wizard.type).toBe('flw-wizard');
    expect(wizard.flwLocale).toBe('vi');
    expect(wizard.validationSteps).toHaveLength(2);
    expect((wizard.validationSteps as FormComponent[][])[0])
      .toHaveLength(step.length);
  });
});

describe('page multi-sort + backend export', () => {
  it('pageSortsParam builds field:dir list and drops bad fields', () => {
    expect(pageSortsParam([
      { field: 'name', direction: 'asc' },
      { field: 'version', direction: 'desc' },
      { field: 'bad field!', direction: 'asc' },
    ])).toBe('name:asc,version:desc');
    expect(pageSortsParam(undefined)).toBe('');
  });

  it('pageToAmis sends sorts in data URL and export URL', () => {
    const amis = pageToAmis({
      key: 'customersPage', name: 'Khách hàng',
      datasource: { type: 'masterData', collectionKey: 'customers' },
      exportCsv: true,
      sorts: [
        { field: 'name', direction: 'asc' },
        { field: 'version', direction: 'desc' },
      ],
      columns: [
        { name: 'name', label: 'Tên', sortable: true },
        { name: 'version', label: 'Phiên bản', sortable: true },
      ],
    }, 'vi') as { body: Record<string, unknown> };
    expect(String(amis.body.api)).toContain(
      '&sorts=name:asc,version:desc');
    const toolbar = amis.body.headerToolbar as Record<string, unknown>[];
    expect(toolbar[1]).toMatchObject({
      type: 'flw-export-csv',
      url: '/api/pages/customersPage/data/export.csv'
        + '?sorts=name:asc,version:desc',
    });
  });

  it('normalize + payload round-trip sorts', () => {
    expect(normalizePageSorts(['name:asc', { field: 'version', direction: 'desc' }]))
      .toEqual([
        { field: 'name', direction: 'asc' },
        { field: 'version', direction: 'desc' },
      ]);
    const page = normalizePageDefinition({
      key: 'p1', name: 'P1',
      datasource: { type: 'slaDefinitions' },
      columns: [{ name: 'name', label: 'Tên' }],
      exportCsv: true,
      sorts: [{ field: 'name', direction: 'desc' }],
    }, 'p1');
    expect(page?.sorts).toEqual([{ field: 'name', direction: 'desc' }]);
    const payload = pageDefinitionPayload(page!);
    expect(payload.sorts).toEqual([{ field: 'name', direction: 'desc' }]);
    const components = payload.components as Record<string, unknown>[];
    expect(components[0].sorts).toEqual([{ field: 'name', direction: 'desc' }]);
  });
});
