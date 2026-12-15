import { describe, expect, it } from 'vitest';
import {
  componentsToAmis,
  datasourceToAmis,
  formToAmis,
  normalizeDatasource,
  parseFormDefinition,
} from './adapter';
import { conditionNodeToExpression, conditionToAmis } from './condition';
import { FormSchema, loanForm, resolveLabel } from './schema';

/** Mở phẳng hàng grid layout thành danh sách component để tra theo name. */
function flattenBody(body: Record<string, unknown>[]): Record<string, unknown>[] {
  return body.flatMap((c) => c.type === 'grid'
    ? (c.columns as { body: Record<string, unknown>[] }[]).flatMap((col) => col.body)
    : [c]);
}


describe('condition translator', () => {
  it('keeps raw string conditions', () => {
    expect(conditionToAmis('amount > 100000')).toBe('${amount > 100000}');
    expect(conditionToAmis(undefined)).toBeUndefined();
    expect(conditionToAmis('')).toBeUndefined();
  });

  it('translates comparison and empty checks', () => {
    expect(conditionNodeToExpression({ op: 'gt', variable: 'amount', value: 100000 }))
      .toBe('amount > 100000');
    expect(conditionNodeToExpression({ op: 'eq', variable: 'channel', value: 'online' }))
      .toBe("channel === 'online'");
    expect(conditionNodeToExpression({ op: 'empty', variable: 'applicant' }))
      .toBe("(applicant == null || applicant === '' || (Array.isArray(applicant) && applicant.length === 0))");
    expect(conditionNodeToExpression({ op: 'notEmpty', variable: 'applicant' }))
      .toBe("(applicant != null && applicant !== '' && !(Array.isArray(applicant) && applicant.length === 0))");
  });

  it('translates nested and/or/not trees', () => {
    const expression = conditionNodeToExpression({
      op: 'and',
      conditions: [
        { op: 'eq', variable: 'hasDebt', value: true },
        {
          op: 'or',
          conditions: [
            { op: 'gt', variable: 'amount', value: 50000 },
            { op: 'not', condition: { op: 'empty', variable: 'collateral' } },
          ],
        },
      ],
    });
    expect(expression).toBe(
      "(hasDebt === true && (amount > 50000 || !(collateral == null || collateral === '' || (Array.isArray(collateral) && collateral.length === 0))))",
    );
  });

  it('translates in and escapes string literals', () => {
    expect(conditionNodeToExpression({ op: 'in', variable: 'channel', values: ['branch', 'online'] }))
      .toBe("['branch', 'online'].includes(channel)");
    expect(conditionNodeToExpression({ op: 'eq', variable: 'name', value: "O'Brien" }))
      .toBe("name === 'O\\'Brien'");
  });

  it('rejects invalid variable names', () => {
    expect(() => conditionNodeToExpression({ op: 'eq', variable: 'a;evil()', value: 1 }))
      .toThrow(/Invalid variable name/);
  });
});

describe('form adapter', () => {
  const amis = formToAmis(loanForm, 'en') as {
    body: {
      api: { method: string; url: string; data: Record<string, unknown> };
      body: Record<string, unknown>[];
      actions: Record<string, unknown>[];
    };
  };

  it('maps core components and condition trees', () => {
    const byName = Object.fromEntries(flattenBody(amis.body.body).map((c) => [c.name, c]));
    expect(byName.applicant.type).toBe('input-text');
    expect(byName.disbursementDate.type).toBe('input-date');
    expect(byName.channel.type).toBe('radios');
    expect(byName.hasDebt.type).toBe('switch');
    expect(byName.confirmed.type).toBe('checkbox');
    expect(byName.document.type).toBe('input-file');
    expect(byName.approver.type).toBe('flw-user-picker');
    expect(byName.collateral.visibleOn).toBe('${amount > 100000}');
    expect(byName.debtDetails.visibleOn)
      .toBe('${(hasDebt === true && (applicant != null && applicant !== \'\' && !(Array.isArray(applicant) && applicant.length === 0)))}');
  });

  it('maps subform repeat to combo', () => {
    const guarantors = amis.body.body.find((c) => c.name === 'guarantors');
    expect(guarantors?.type).toBe('combo');
    expect(guarantors?.multiple).toBe(true);
    expect((guarantors?.items as unknown[]).length).toBe(2);
  });

  it('approve submits with validation, reject bypasses via ajax', () => {
    const [approve, reject] = amis.body.actions as {
      label: string;
      onEvent: { click: { actions: Record<string, unknown>[] } };
    }[];
    expect(approve.label).toBe('Approve');
    expect(approve.onEvent.click.actions.map((a) => a.actionType))
      .toEqual(['setValue', 'submit']);

    expect(reject.label).toBe('Reject');
    const rejectActions = reject.onEvent.click.actions;
    expect(rejectActions).toHaveLength(1);
    expect(rejectActions[0].actionType).toBe('ajax');
    const api = (rejectActions[0].args as {
      api: { method: string; url: string; data: { outcome: string; variables: Record<string, string> } };
    }).api;
    expect(api.method).toBe('post');
    expect(api.url).toBe('/api/forms/loanApplication/submit');
    expect(api.data.outcome).toBe('reject');
    expect(api.data.variables.applicant).toBe('${applicant}');
    expect(api.data.variables.amount).toBe('${amount}');
    expect(api.data.variables).not.toHaveProperty('outcome');
  });

  it('form submit posts {outcome, variables} to the real submit endpoint', () => {
    expect(amis.body.api.method).toBe('post');
    expect(amis.body.api.url).toBe('/api/forms/loanApplication/submit');
    expect(amis.body.api.data.outcome).toBe('${outcome}');
    const variables = amis.body.api.data.variables as Record<string, string>;
    expect(variables.applicant).toBe('${applicant}');
    expect(variables.guarantors).toBe('${guarantors}');
    expect(variables).not.toHaveProperty('outcome');
  });
});

describe('datasource adapter', () => {
  it('masterData resolves via the form datasource endpoint', () => {
    expect(datasourceToAmis(
      { type: 'masterData', collectionKey: 'businessTypes' }, 'vi',
    )).toEqual({
      source: { method: 'get', url: '/api/forms/datasources/master-data/businessTypes' },
    });
    expect(datasourceToAmis(
      { type: 'masterData', collectionKey: 'a/b', labelField: 'name', valueField: 'code' },
      'vi',
    )).toEqual({
      source: {
        method: 'get',
        url: '/api/forms/datasources/master-data/a%2Fb?labelField=name&valueField=code',
      },
    });
  });

  it('serviceRegistry resolves via POST with service/operation/parameters', () => {
    expect(datasourceToAmis({
      type: 'serviceRegistry',
      serviceKey: 'crm',
      operationKey: 'listCustomers',
      parameters: { region: 'HN' },
      labelField: 'name',
      valueField: 'id',
    }, 'vi')).toEqual({
      source: {
        method: 'post',
        url: '/api/forms/datasources/service-registry',
        data: {
          serviceKey: 'crm',
          operationKey: 'listCustomers',
          parameters: { region: 'HN' },
          labelField: 'name',
          valueField: 'id',
        },
      },
    });
    // parameters mặc định {} và label/valueField chỉ gửi khi có.
    expect(datasourceToAmis(
      { type: 'serviceRegistry', serviceKey: 'crm', operationKey: 'ping' }, 'en',
    )).toEqual({
      source: {
        method: 'post',
        url: '/api/forms/datasources/service-registry',
        data: { serviceKey: 'crm', operationKey: 'ping', parameters: {} },
      },
    });
  });

  it('static options keep values and localize labels', () => {
    const ds = {
      type: 'static' as const,
      options: [{ label: { vi: 'Chi nhánh', en: 'Branch' }, value: 'branch' }],
    };
    expect(datasourceToAmis(ds, 'vi')).toEqual({
      options: [{ label: 'Chi nhánh', value: 'branch' }],
    });
    expect(datasourceToAmis(ds, 'en')).toEqual({
      options: [{ label: 'Branch', value: 'branch' }],
    });
  });

  it('legacy {kind} datasource is normalized', () => {
    expect(normalizeDatasource({ kind: 'masterData', collectionKey: 'businessTypes' }))
      .toEqual({ type: 'masterData', collectionKey: 'businessTypes' });
    expect(datasourceToAmis({ kind: 'masterData', collectionKey: 'businessTypes' }, 'vi'))
      .toEqual({
        source: { method: 'get', url: '/api/forms/datasources/master-data/businessTypes' },
      });
    expect(datasourceToAmis(undefined, 'vi')).toEqual({});
  });

  it('loan form select uses normalized masterData datasource', () => {
    const amis = formToAmis(loanForm, 'vi') as {
      body: { body: Record<string, unknown>[] };
    };
    const loanType = flattenBody(amis.body.body).find((c) => c.name === 'loanType');
    expect(loanType?.source).toEqual({
      method: 'get',
      url: '/api/forms/datasources/master-data/businessTypes',
    });
  });
});

describe('i18n labels', () => {
  it('resolveLabel picks locale, falls back, passes strings through', () => {
    expect(resolveLabel({ vi: 'Người vay', en: 'Applicant' }, 'vi')).toBe('Người vay');
    expect(resolveLabel({ vi: 'Người vay', en: 'Applicant' }, 'en')).toBe('Applicant');
    expect(resolveLabel({ en: 'Only EN' }, 'vi')).toBe('Only EN');
    expect(resolveLabel({ vi: 'Chỉ VI' }, 'en')).toBe('Chỉ VI');
    expect(resolveLabel('Plain', 'vi')).toBe('Plain');
    expect(resolveLabel(undefined, 'vi')).toBe('');
    expect(resolveLabel({}, 'en')).toBe('');
  });

  it('loan form renders bilingual labels, placeholders, outcomes, subform', () => {
    const vi = formToAmis(loanForm, 'vi') as {
      title: string;
      body: { body: Record<string, unknown>[]; actions: Record<string, unknown>[] };
    };
    const en = formToAmis(loanForm, 'en') as typeof vi;
    expect(vi.title).toBe('Đơn vay');
    expect(en.title).toBe('Loan application');
    const viByName = Object.fromEntries(flattenBody(vi.body.body).map((c) => [c.name, c]));
    const enByName = Object.fromEntries(flattenBody(en.body.body).map((c) => [c.name, c]));
    expect(viByName.applicant.label).toBe('Người vay');
    expect(viByName.applicant.placeholder).toBe('Họ và tên');
    expect(enByName.applicant.label).toBe('Applicant');
    expect(vi.body.actions.map((a) => a.label)).toEqual(['Phê duyệt', 'Từ chối']);
    expect(en.body.actions.map((a) => a.label)).toEqual(['Approve', 'Reject']);
    const guarantors = viByName.guarantors.items as Record<string, unknown>[];
    expect(guarantors[0].label).toBe('Tên người bảo lãnh');
    expect(viByName.channel.options).toEqual([
      { label: 'Chi nhánh', value: 'branch' },
      { label: 'Trực tuyến', value: 'online' },
    ]);
  });

  it('plain-string definition (backend seed cũ) renders in both locales', () => {
    const legacy: FormSchema = {
      key: 'legacy',
      name: 'Legacy form',
      components: [{ id: 'a', type: 'text', label: 'Name', variable: 'name' }],
      outcomes: [{ value: 'ok', label: 'OK', primary: true }],
    };
    for (const locale of ['vi', 'en'] as const) {
      const amis = formToAmis(legacy, locale) as {
        title: string;
        body: { body: Record<string, unknown>[]; actions: Record<string, unknown>[] };
      };
      expect(amis.title).toBe('Legacy form');
      expect(amis.body.body[0].label).toBe('Name');
      expect(amis.body.actions[0].label).toBe('OK');
    }
  });
});

describe('builder JSON parse', () => {
  it('accepts a valid definition', () => {
    const result = parseFormDefinition(JSON.stringify(loanForm));
    expect(result.error).toBeNull();
    expect(result.schema?.key).toBe('loanApplication');
  });

  it('invalid JSON returns error instead of throwing', () => {
    const result = parseFormDefinition('{ "key": ');
    expect(result.schema).toBeNull();
    expect(result.error).toMatch(/JSON sai cú pháp/);
  });

  it('missing components/outcomes returns error', () => {
    expect(parseFormDefinition('{"key":"x"}').error).toMatch(/components/);
    expect(parseFormDefinition('null').schema).toBeNull();
  });
});

describe('adapter: richText/signature/image/badge/progress/panel/tabs', () => {
  const form: FormSchema = {
    key: 'demo2', name: 'Demo 2',
    components: [
      { id: 'r', type: 'richText', label: 'Mô tả', variable: 'description', required: true },
      { id: 's', type: 'signature', label: 'Chữ ký', variable: 'signature' },
      { id: 'i', type: 'image', label: 'Ảnh bìa', src: 'https://example.com/a.png' },
      {
        id: 'b', type: 'badge', label: 'Trạng thái',
        text: { vi: 'Đã duyệt', en: 'Approved' }, level: 'success',
      },
      { id: 'p1', type: 'progress', label: 'Tiến độ', value: 140 },
      { id: 'p2', type: 'progress', label: 'Hoàn thành', variable: 'percent' },
      {
        id: 'pan', type: 'panel', label: { vi: 'Thông tin', en: 'Info' },
        components: [{ id: 'pan1', type: 'text', label: 'Tên', variable: 'fullName' }],
      },
      {
        id: 'tab', type: 'tabs', label: 'Tabs',
        tabs: [
          {
            label: { vi: 'Một', en: 'One' },
            components: [{ id: 't1', type: 'number', label: 'Tuổi', variable: 'age' }],
          },
          { label: 'Two', components: [] },
        ],
      },
    ],
    outcomes: [{ value: 'ok', label: 'OK', primary: true }],
  };
  const amis = formToAmis(form, 'vi') as {
    body: {
      body: Record<string, unknown>[];
      api: { data: { variables: Record<string, string> } };
    };
  };

  it('maps custom and amis renderers', () => {
    const [rich, signature, image, badge, progressStatic, progressBound, panel, tabs] =
      amis.body.body;
    expect(rich).toMatchObject({ type: 'flw-rich-text', name: 'description', required: true });
    expect(signature).toMatchObject({ type: 'flw-signature', name: 'signature' });
    expect(image).toMatchObject({
      type: 'image', src: 'https://example.com/a.png', alt: 'Ảnh bìa',
    });
    expect(badge).toMatchObject({ type: 'tag', label: 'Đã duyệt', color: '#16a34a' });
    expect(progressStatic.type).toBe('wrapper');
    const staticBar = (progressStatic.body as Record<string, unknown>[])[1];
    expect(staticBar).toMatchObject({ type: 'progress', value: 100 });
    expect(staticBar.name).toBeUndefined();
    const boundBar = (progressBound.body as Record<string, unknown>[])[1];
    expect(boundBar).toMatchObject({ type: 'progress', name: 'percent' });
    expect(panel).toMatchObject({ type: 'panel', title: 'Thông tin' });
    expect((panel.body as Record<string, unknown>[])[0])
      .toMatchObject({ type: 'input-text', name: 'fullName' });
    expect(tabs.type).toBe('tabs');
    const tabList = tabs.tabs as { title: string; body: Record<string, unknown>[] }[];
    expect(tabList[0].title).toBe('Một');
    expect(tabList[0].body[0]).toMatchObject({ type: 'input-number', name: 'age' });
  });

  it('submit variables are flat through panel/tabs, display excluded', () => {
    expect(Object.keys(amis.body.api.data.variables).sort())
      .toEqual(['age', 'description', 'fullName', 'signature']);
  });

  it('loan seed shows badge/progress/image display components', () => {
    const loan = formToAmis(loanForm, 'vi') as {
      body: { body: Record<string, unknown>[] };
    };
    const types = loan.body.body.map((c) => c.type);
    expect(types).toContain('tag');
    expect(types).toContain('wrapper');
    expect(types).toContain('image');
  });
});

describe('layout grid 12 cột (span/offset)', () => {
  const text = (id: string, span?: number, offset?: number) => ({
    id, type: 'text' as const, label: id, variable: id, span, offset,
  });

  it('definition cũ không layout render trực tiếp như cũ', () => {
    const body = componentsToAmis([text('a'), text('b')], 'vi');
    expect(body.map((c) => c.type)).toEqual(['input-text', 'input-text']);
  });

  it('hai span 6 đóng thành một hàng grid, span 12 xuống hàng riêng', () => {
    const body = componentsToAmis(
      [text('a', 6), text('b', 6), text('c'), text('d', 4), text('e', 4), text('f', 4)], 'vi');
    expect(body).toHaveLength(3);
    const first = body[0] as { type: string; columns: { md: number }[] };
    expect(first.type).toBe('grid');
    expect(first.columns.map((c) => c.md)).toEqual([6, 6]);
    expect(body[1].type).toBe('input-text');
    const third = body[2] as { columns: { md: number }[] };
    expect(third.columns.map((c) => c.md)).toEqual([4, 4, 4]);
  });

  it('tràn 12 cột thì xuống hàng; offset dịch margin-left và tính vào hàng', () => {
    const body = componentsToAmis([text('a', 8), text('b', 8), text('c', 6, 3)], 'vi');
    expect(body).toHaveLength(3);
    const last = body[2] as {
      columns: { md: number; style?: { marginLeft: string } }[];
    };
    expect(last.columns[0].md).toBe(6);
    expect(last.columns[0].style?.marginLeft).toBe('25%');
  });

  it('visibleOn gắn lên cột để ẩn không để khoảng trống', () => {
    const body = componentsToAmis([{
      ...text('a', 6),
      visibleWhen: { op: 'gt' as const, variable: 'amount', value: 5 },
    }], 'vi');
    const grid = body[0] as { columns: { visibleOn?: string }[] };
    expect(grid.columns[0].visibleOn).toBe('${amount > 5}');
  });

  it('panel/tabs con đóng hàng; subform con nhận columnClassName', () => {
    const form: FormSchema = {
      key: 'layoutForm', name: 'Layout',
      components: [
        { id: 'p', type: 'panel', label: 'Panel', components: [text('a', 6), text('b', 6)] },
        {
          id: 's', type: 'subform', label: 'Sub', variable: 'items', repeat: true,
          components: [text('name', 6), text('amt', 6)],
        },
      ],
      outcomes: [{ value: 'submit', label: 'Submit', primary: true }],
    };
    const amis = formToAmis(form, 'vi') as {
      body: { body: Record<string, unknown>[] };
    };
    const panel = amis.body.body[0];
    expect((panel.body as { type: string }[])[0].type).toBe('grid');
    const combo = amis.body.body[1];
    const items = combo.items as { columnClassName?: string }[];
    expect(items.map((i) => i.columnClassName)).toEqual(['flw-col-6', 'flw-col-6']);
  });

  it('seed Loan có hàng 2 cột', () => {
    const loan = formToAmis(loanForm, 'vi') as {
      body: { body: Record<string, unknown>[] };
    };
    const grids = loan.body.body.filter((c) => c.type === 'grid');
    expect(grids.length).toBeGreaterThanOrEqual(3);
  });
});
