import { describe, expect, it } from 'vitest';
import {
  collectValidationSummary,
  createDraftSnapshot,
  createMemoryStorage,
  createUserStateStore,
  deepEqualValues,
  diffValues,
  formatShortcut,
  importValidators,
  isFormulaCell,
  isTextInputTarget,
  mapImportRows,
  maskValue,
  matchShortcut,
  parseCsv,
  parseDraft,
  parseShortcut,
  resolveFieldAccess,
  restoreDraft,
  serializeDraft,
  toCsv,
} from './enterpriseCore';

describe('field permission', () => {
  it('không khai gì = editable; permissionGroups rỗng = mọi người', () => {
    expect(resolveFieldAccess({}, [])).toBe('editable');
    expect(resolveFieldAccess({ permissionGroups: [] }, [])).toBe('editable');
    expect(resolveFieldAccess({ permissionGroups: ['hr'] }, ['hr'])).toBe('editable');
  });

  it('ngoài permissionGroups hoặc visibleWhen sai = hidden, thắng mọi thứ', () => {
    expect(resolveFieldAccess(
      { permissionGroups: ['hr'], maskGroups: ['sales'] }, ['sales'],
    )).toBe('hidden');
    expect(resolveFieldAccess(
      { visibleWhenResult: false, readonlyGroups: ['sales'] }, ['sales'],
    )).toBe('hidden');
  });

  it('masked thắng readonly/disabled; maskUnlessGroups chỉ trừ nhóm được xem thật', () => {
    expect(resolveFieldAccess(
      { maskGroups: ['sales'], readonlyGroups: ['sales'], disabled: true },
      ['sales'],
    )).toBe('masked');
    expect(resolveFieldAccess({ maskUnlessGroups: ['hr'] }, ['sales'])).toBe('masked');
    expect(resolveFieldAccess({ maskUnlessGroups: ['hr'] }, ['hr'])).toBe('editable');
    expect(resolveFieldAccess({ maskGroups: ['sales'] }, ['hr'])).toBe('editable');
  });

  it('readonly thắng disabled; editableGroups khóa người ngoài nhóm', () => {
    expect(resolveFieldAccess(
      { readonlyGroups: ['sales'], enabledWhenResult: false }, ['sales'],
    )).toBe('readonly');
    expect(resolveFieldAccess({ editableGroups: ['manager'] }, ['sales']))
      .toBe('readonly');
    expect(resolveFieldAccess({ editableGroups: ['manager'] }, ['manager']))
      .toBe('editable');
    expect(resolveFieldAccess({ readonly: true }, [])).toBe('readonly');
  });

  it('disabled tĩnh/enabledWhen sai = disabled', () => {
    expect(resolveFieldAccess({ disabled: true }, [])).toBe('disabled');
    expect(resolveFieldAccess({ enabledWhenResult: false }, [])).toBe('disabled');
    expect(resolveFieldAccess({ enabledWhenResult: true }, [])).toBe('editable');
  });
});

describe('maskValue', () => {
  it('lương/CCCD/SĐT giữ ký tự cuối, bỏ định dạng', () => {
    expect(maskValue(25000000, 'salary')).toBe('•••••000');
    expect(maskValue('25.000.000 ₫', 'salary')).toBe('•••••000');
    expect(maskValue('001234567890', 'cccd')).toBe('••••••••7890');
    expect(maskValue('0901234567', 'phone')).toBe('•••••••567');
    expect(maskValue('+84 901 234 567', 'phone').endsWith('567')).toBe(true);
  });

  it('email giữ ký tự đầu + domain; generic giữ 2 ký tự cuối', () => {
    expect(maskValue('nguyen.van.a@example.com', 'email'))
      .toBe('n•••@example.com');
    expect(maskValue('khong-phai-email', 'email').endsWith('il')).toBe(true);
    expect(maskValue('abcdef')).toBe('••••ef');
  });

  it('rỗng/null = rỗng; giá trị ngắn che toàn bộ, không lộ nguyên', () => {
    expect(maskValue(null, 'salary')).toBe('');
    expect(maskValue(undefined, 'cccd')).toBe('');
    expect(maskValue('  ', 'phone')).toBe('');
    expect(maskValue('123', 'cccd')).not.toContain('123');
    expect(maskValue('ab')).not.toContain('ab');
  });
});

describe('collectValidationSummary', () => {
  const errors = [
    {
      variable: 'note', label: 'Ghi chú', message: 'Nên bổ sung',
      tabKey: 'detail', severity: 'warning' as const,
    },
    {
      variable: 'amount', label: 'Số tiền', message: 'Bắt buộc',
      tabKey: 'detail',
    },
    {
      variable: 'name', label: 'Họ tên', message: 'Bắt buộc', tabKey: 'info',
    },
    {
      variable: 'amount', label: 'Số tiền', message: 'Phải > 0',
      tabKey: 'detail',
    },
    { variable: 'orphan', label: 'Khác', message: 'Lỗi chung' },
  ];

  it('nhóm theo tab/trường, đếm lỗi cứng/cảnh báo mềm', () => {
    const summary = collectValidationSummary(errors, {
      tabOrder: ['info', 'detail'],
    });
    expect(summary.total).toBe(5);
    expect(summary.errorCount).toBe(4);
    expect(summary.warningCount).toBe(1);
    expect(summary.hasErrors).toBe(true);
    expect(summary.canSubmit).toBe(false);
    expect(summary.byTab.map((g) => g.tabKey)).toEqual(['info', 'detail', null]);
    expect(summary.byTab[1]).toMatchObject({ errorCount: 2, warningCount: 1 });
    const amount = summary.byField.find((g) => g.variable === 'amount');
    expect(amount?.issues).toHaveLength(2);
    expect(amount?.label).toBe('Số tiền');
  });

  it('jumpOrder: lỗi cứng trước, theo tabOrder, cảnh báo mềm sau', () => {
    const summary = collectValidationSummary(errors, {
      tabOrder: ['info', 'detail'],
    });
    expect(summary.jumpOrder.map((e) => e.variable))
      .toEqual(['name', 'amount', 'amount', 'orphan', 'note']);
    expect(summary.firstIssue?.variable).toBe('name');
  });

  it('chỉ cảnh báo mềm thì canSubmit; trùng hệt bị dedupe', () => {
    const warning = {
      variable: 'note', label: 'Ghi chú', message: 'Nên bổ sung',
      severity: 'warning' as const,
    };
    const summary = collectValidationSummary([warning, { ...warning }]);
    expect(summary.total).toBe(1);
    expect(summary.canSubmit).toBe(true);
    expect(collectValidationSummary([warning, { ...warning }], { dedupe: false })
      .total).toBe(2);
    expect(collectValidationSummary([])).toMatchObject({
      total: 0, canSubmit: true, firstIssue: null, byTab: [],
    });
  });
});

describe('dirty-state', () => {
  it('diff cơ bản + nhóm theo tab + ignoreVariables', () => {
    const result = diffValues(
      { name: 'A', amount: 100, activeTab: 'info' },
      { name: 'B', amount: 100, activeTab: 'detail', extra: 1 },
      {
        variableTabMap: { name: 'info', amount: 'detail' },
        ignoreVariables: ['activeTab'],
      },
    );
    expect(result.isDirty).toBe(true);
    expect(result.dirtyVariables).toEqual(['name', 'extra']);
    expect(result.dirtyByTab).toEqual({ info: ['name'] });
    expect(result.dirtyWithoutTab).toEqual(['extra']);
  });

  it('object/mảng lồng nhau so sâu; thứ tự khóa object không tính dirty', () => {
    expect(diffValues(
      { lines: [{ qty: 1, price: 10 }], meta: { a: 1, b: 2 } },
      { lines: [{ price: 10, qty: 1 }], meta: { b: 2, a: 1 } },
    ).isDirty).toBe(false);
    expect(diffValues(
      { lines: [{ qty: 1 }] },
      { lines: [{ qty: 2 }] },
    ).dirtyVariables).toEqual(['lines']);
    expect(diffValues({ lines: [1, 2] }, { lines: [2, 1] }).isDirty).toBe(true);
  });

  it('giá trị rỗng tương đương ở cấp biến; xóa giá trị thật là dirty', () => {
    expect(diffValues({}, { note: '', tags: [], x: null }).isDirty).toBe(false);
    expect(diffValues({ note: 'abc' }, { note: '' }).dirtyVariables)
      .toEqual(['note']);
    expect(diffValues({ note: 'abc' }, {}).dirtyVariables).toEqual(['note']);
  });

  it('deepEqualValues: NaN, Date, khóa undefined', () => {
    expect(deepEqualValues(Number.NaN, Number.NaN)).toBe(true);
    expect(deepEqualValues(new Date(1000), new Date(1000))).toBe(true);
    expect(deepEqualValues(new Date(1000), new Date(2000))).toBe(false);
    expect(deepEqualValues({ a: undefined }, {})).toBe(true);
    expect(deepEqualValues({ a: '' }, { a: null })).toBe(false);
  });
});

describe('draft snapshot', () => {
  it('tạo/serialize/restore kèm version + timestamp, clone sâu', () => {
    const values = { name: 'A', lines: [{ qty: 1 }] };
    const snapshot = createDraftSnapshot(values, {
      now: 1_700_000_000_000, ttlMs: 60_000, formKey: 'loan', userId: 'u1',
    });
    expect(snapshot.version).toBe(1);
    expect(snapshot.savedAt).toBe(new Date(1_700_000_000_000).toISOString());
    expect(snapshot.expiresAt).toBe(new Date(1_700_000_060_000).toISOString());
    values.lines[0].qty = 99;
    const restored = restoreDraft(serializeDraft(snapshot), {
      now: 1_700_000_030_000, expectedFormKey: 'loan', expectedUserId: 'u1',
    });
    expect(restored).toEqual({ name: 'A', lines: [{ qty: 1 }] });
  });

  it('hết hạn đúng mốc, sai form/user, version lạ, JSON hỏng', () => {
    const snapshot = createDraftSnapshot({ a: 1 }, {
      now: 1000, ttlMs: 500, formKey: 'loan', userId: 'u1',
    });
    const raw = serializeDraft(snapshot);
    expect(parseDraft(raw, { now: 1499 }).status).toBe('ok');
    expect(parseDraft(raw, { now: 1500 }).status).toBe('expired');
    expect(parseDraft(raw, { now: 1200, expectedFormKey: 'other' }).status)
      .toBe('identity-mismatch');
    expect(parseDraft(raw, { now: 1200, expectedUserId: 'u2' }).status)
      .toBe('identity-mismatch');
    expect(parseDraft(JSON.stringify({ ...snapshot, version: 99 })).status)
      .toBe('version-mismatch');
    expect(parseDraft('{hong').status).toBe('invalid');
    expect(parseDraft('').status).toBe('invalid');
    expect(parseDraft(JSON.stringify({ version: 1, savedAt: 'x', values: {} }))
      .status).toBe('invalid');
    expect(restoreDraft(raw, { now: 9999 })).toBeNull();
  });

  it('không ttl = không hết hạn', () => {
    const raw = serializeDraft(createDraftSnapshot({ a: 1 }, { now: 1000 }));
    expect(parseDraft(raw, { now: Number.MAX_SAFE_INTEGER }).status).toBe('ok');
  });
});

describe('user state store', () => {
  it('get/set/reset theo user + screen, không lẫn nhau', () => {
    const store = createUserStateStore(createMemoryStorage(), 'ent');
    expect(store.get('u1', 'tasks', { density: 'normal' }))
      .toEqual({ density: 'normal' });
    expect(store.set('u1', 'tasks', { density: 'compact' })).toBe(true);
    expect(store.get('u1', 'tasks', { density: 'normal' }))
      .toEqual({ density: 'compact' });
    expect(store.get('u2', 'tasks', { density: 'normal' }))
      .toEqual({ density: 'normal' });
    expect(store.get('u1', 'cases', { density: 'normal' }))
      .toEqual({ density: 'normal' });
    store.reset('u1', 'tasks');
    expect(store.get('u1', 'tasks', { density: 'normal' }))
      .toEqual({ density: 'normal' });
  });

  it('key encode tránh va chạm dấu hai chấm', () => {
    const store = createUserStateStore(createMemoryStorage(), 'ent');
    expect(store.keyFor('a:b', 'c')).not.toBe(store.keyFor('a', 'b:c'));
  });

  it('JSON hỏng/storage ném lỗi -> mặc định, set trả false, không ném', () => {
    const storage = createMemoryStorage({ 'ent:u1:tasks': '{hong' });
    const store = createUserStateStore(storage, 'ent');
    expect(store.get('u1', 'tasks', [1, 2])).toEqual([1, 2]);

    const broken = createUserStateStore({
      getItem: () => { throw new Error('denied'); },
      setItem: () => { throw new Error('quota'); },
      removeItem: () => { throw new Error('denied'); },
    }, 'ent');
    expect(broken.get('u1', 'tasks', 'mac-dinh')).toBe('mac-dinh');
    expect(broken.set('u1', 'tasks', 'x')).toBe(false);
    expect(() => broken.reset('u1', 'tasks')).not.toThrow();
  });

  it('đọc được JSON trần bản cũ; fallback không bị sửa qua tham chiếu', () => {
    const storage = createMemoryStorage({
      'ent:u1:tasks': JSON.stringify({ pageSize: 50 }),
    });
    const store = createUserStateStore(storage, 'ent');
    expect(store.get('u1', 'tasks', { pageSize: 20 })).toEqual({ pageSize: 50 });
    const fallback = { cols: ['name'] };
    const got = store.get('u9', 'tasks', fallback);
    got.cols.push('amount');
    expect(fallback.cols).toEqual(['name']);
  });
});

describe('keyboard shortcut', () => {
  it('ctrl nhận cả Cmd macOS; meta/control thì chặt', () => {
    expect(matchShortcut({ key: 's', ctrlKey: true }, 'ctrl+s')).toBe(true);
    expect(matchShortcut({ key: 'S', metaKey: true }, 'ctrl+s')).toBe(true);
    expect(matchShortcut({ key: 's', metaKey: true }, 'mod+s')).toBe(true);
    expect(matchShortcut({ key: 's', metaKey: true }, 'control+s')).toBe(false);
    expect(matchShortcut({ key: 's', ctrlKey: true }, 'cmd+s')).toBe(false);
    expect(matchShortcut({ key: 's', metaKey: true }, 'cmd+s')).toBe(true);
  });

  it('ctrl+enter, esc/escape, phím thường không modifier', () => {
    expect(matchShortcut({ key: 'Enter', ctrlKey: true }, 'ctrl+enter'))
      .toBe(true);
    expect(matchShortcut({ key: 'Escape' }, 'esc')).toBe(true);
    expect(matchShortcut({ key: 'Escape', shiftKey: true }, 'esc')).toBe(false);
    expect(matchShortcut({ key: 'a' }, 'a')).toBe(true);
    expect(matchShortcut({ key: 'a', ctrlKey: true }, 'a')).toBe(false);
  });

  it('modifier thừa không khớp: ctrl+s không nuốt ctrl+shift+s', () => {
    expect(matchShortcut(
      { key: 'S', ctrlKey: true, shiftKey: true }, 'ctrl+s',
    )).toBe(false);
    expect(matchShortcut(
      { key: 'P', ctrlKey: true, shiftKey: true }, 'ctrl+shift+p',
    )).toBe(true);
    expect(matchShortcut(
      { key: 'ArrowDown', altKey: true }, 'alt+down',
    )).toBe(true);
    expect(matchShortcut({ key: ' ', ctrlKey: true }, 'ctrl+space')).toBe(true);
  });

  it('parse/format nhãn mac/win; nhận diện ô nhập liệu', () => {
    expect(parseShortcut('ctrl+shift+p')).toMatchObject({
      key: 'p', primary: true, shift: true, alt: false,
    });
    expect(formatShortcut('ctrl+s', 'mac')).toBe('⌘S');
    expect(formatShortcut('ctrl+shift+p', 'win')).toBe('Ctrl+Shift+P');
    expect(formatShortcut('esc', 'win')).toBe('Escape');
    expect(isTextInputTarget({ tagName: 'INPUT' })).toBe(true);
    expect(isTextInputTarget({ tagName: 'DIV', isContentEditable: true }))
      .toBe(true);
    expect(isTextInputTarget({ tagName: 'DIV' })).toBe(false);
    expect(isTextInputTarget(null)).toBe(false);
  });
});

describe('parseCsv', () => {
  it('cơ bản CRLF + BOM + dòng cuối không newline', () => {
    const result = parseCsv('\uFEFFname,amount\r\nAn,100\r\nBình,200');
    expect(result.headers).toEqual(['name', 'amount']);
    expect(result.rows).toEqual([
      { name: 'An', amount: '100' },
      { name: 'Bình', amount: '200' },
    ]);
    expect(result.rowLines).toEqual([2, 3]);
    expect(result.errors).toEqual([]);
    expect(result.delimiter).toBe(',');
  });

  it('quote chứa delimiter, escape "", xuống dòng trong quote', () => {
    const text = 'name,note\n"Nguyễn, Văn A","nói ""xin chào"""\n'
      + '"Trần B","dòng 1\ndòng 2"\n"C",cuối';
    const result = parseCsv(text);
    expect(result.rows[0]).toEqual({
      name: 'Nguyễn, Văn A', note: 'nói "xin chào"',
    });
    expect(result.rows[1].note).toBe('dòng 1\ndòng 2');
    expect(result.rowLines).toEqual([2, 3, 5]);
    expect(result.errors).toEqual([]);
  });

  it('tự nhận delimiter ; của Excel tiếng Việt; khai tường minh thắng', () => {
    const result = parseCsv('name;amount\nAn;1.000');
    expect(result.delimiter).toBe(';');
    expect(result.rows).toEqual([{ name: 'An', amount: '1.000' }]);
    expect(parseCsv('a;b\n1;2', ',').headers).toEqual(['a;b']);
    expect(() => parseCsv('a,b', ';;')).toThrow(TypeError);
  });

  it('lỗi theo dòng: thiếu cột, header trùng, thiếu đóng quote, tệp trống', () => {
    const ragged = parseCsv('a,b,c\n1,2\n3,4,5,6');
    expect(ragged.rows).toEqual([
      { a: '1', b: '2', c: '' },
      { a: '3', b: '4', c: '5' },
    ]);
    expect(ragged.errors.map((e) => e.line)).toEqual([2, 3]);

    const dup = parseCsv('name,name\nAn,Bình');
    expect(dup.headers).toEqual(['name', 'name_2']);
    expect(dup.errors).toHaveLength(1);

    expect(parseCsv('a\n"chưa đóng').errors[0].message)
      .toContain('quote');
    expect(parseCsv('  \n').errors[0].message).toContain('trống');
    expect(parseCsv('a,b\n\n1,2\n').rows).toEqual([{ a: '1', b: '2' }]);
  });
});

describe('toCsv + chống formula injection', () => {
  it('escape quote/delimiter/xuống dòng, CRLF, BOM tùy chọn', () => {
    const csv = toCsv(['name', 'note'], [
      { name: 'Nguyễn, A', note: 'nói "hi"\ndòng 2' },
      ['Bình', null],
    ]);
    expect(csv).toBe(
      'name,note\r\n"Nguyễn, A","nói ""hi""\ndòng 2"\r\nBình,\r\n',
    );
    expect(toCsv(['a'], [{ a: 1 }], { bom: true }).startsWith('\uFEFF'))
      .toBe(true);
    expect(toCsv(['a'], [{ a: true }], { lineEnding: '\n' })).toBe('a\ntrue\n');
  });

  it('ô = + - @ bị prefix nháy đơn; số âm/dương thuần túy thì không', () => {
    const csv = toCsv(['v'], [
      { v: '=SUM(A1:A2)' },
      { v: '+cmd' },
      { v: '-cmd' },
      { v: '@cmd' },
      { v: '  =cmd' },
      { v: '-5' },
      { v: -5 },
      { v: '+3.14' },
    ]);
    const lines = csv.trimEnd().split('\r\n').slice(1);
    expect(lines).toEqual([
      "'=SUM(A1:A2)", "'+cmd", "'-cmd", "'@cmd", "'  =cmd",
      '-5', '-5', '+3.14',
    ]);
    expect(isFormulaCell('=1+1')).toBe(true);
    expect(isFormulaCell('-1,5')).toBe(false);
    expect(isFormulaCell('bình thường')).toBe(false);
  });

  it('round-trip parseCsv(toCsv(...)) giữ nguyên dữ liệu', () => {
    const headers = ['name', 'note'];
    const rows = [
      { name: 'A, B', note: 'x "y" z' },
      { name: 'C', note: 'dòng 1\ndòng 2' },
    ];
    expect(parseCsv(toCsv(headers, rows)).rows).toEqual(rows);
  });
});

describe('mapImportRows', () => {
  const parsed = parseCsv([
    'Họ tên,Email,Số tiền,Ngày',
    'Nguyễn Văn A,a@example.com,1.500.000,2026-12-24',
    ',sai-email,abc,2026-02-30',
    'Trần B,b@example.com,2000,2026-12-25',
  ].join('\n'));
  const mapping = {
    'Họ tên': 'fullName', Email: 'email',
    'Số tiền': 'amount', Ngày: 'date',
  };
  const validators = {
    fullName: importValidators.required('Họ tên'),
    email: [importValidators.required('Email'), importValidators.email('Email')],
    amount: importValidators.number('Số tiền'),
    date: importValidators.dateISO('Ngày'),
  };

  it('dòng hợp lệ/không hợp lệ kèm số dòng + lý do từng trường', () => {
    const result = mapImportRows(parsed.rows, mapping, validators, {
      rowLines: parsed.rowLines, headers: parsed.headers,
    });
    expect(result.valid.map((r) => r.line)).toEqual([2, 4]);
    expect(result.valid[0].values.fullName).toBe('Nguyễn Văn A');
    expect(result.invalid).toHaveLength(1);
    expect(result.invalid[0].line).toBe(3);
    expect(result.invalid[0].reasons.map((r) => r.field))
      .toEqual(['fullName', 'email', 'amount', 'date']);
  });

  it('thiếu cột mapping trong header: mọi dòng invalid, lý do rõ cột', () => {
    const result = mapImportRows(parsed.rows, mapping, {}, {
      headers: ['Họ tên', 'Email'],
    });
    expect(result.valid).toEqual([]);
    expect(result.invalid[0].reasons.map((r) => r.column))
      .toEqual(['Số tiền', 'Ngày']);
  });

  it('trim giá trị; validator tự viết trả false dùng message mặc định', () => {
    const result = mapImportRows(
      [{ Name: '  An  ', Code: 'x' }],
      { Name: 'name', Code: 'code' },
      { code: (value) => value.startsWith('KH-') },
    );
    expect(result.invalid[0].values.name).toBe('An');
    expect(result.invalid[0].line).toBe(2);
    expect(result.invalid[0].reasons[0].message).toContain('code');
  });

  it('validator dựng sẵn: phoneVN/integer/number kiểu Việt Nam', () => {
    expect(importValidators.phoneVN('SĐT')('0901 234 567', {})).toBeNull();
    expect(importValidators.phoneVN('SĐT')('+84901234567', {})).toBeNull();
    expect(importValidators.phoneVN('SĐT')('123', {})).toContain('SĐT');
    expect(importValidators.integer('SL')('12', {})).toBeNull();
    expect(importValidators.integer('SL')('1.5', {})).toContain('nguyên');
    expect(importValidators.number('Tiền')('1.500.000', {})).toBeNull();
    expect(importValidators.number('Tiền')('-2,5', {})).toBeNull();
    expect(importValidators.email('Email')('', {})).toBeNull();
  });
});
