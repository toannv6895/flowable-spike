import { describe, expect, it } from 'vitest';
import {
  QueryField,
  QueryNode,
  deserializeQuery,
  evaluateQuery,
  queryToSummary,
  serializeQuery,
  validateQuery,
} from './queryBuilder';

const FIELDS: QueryField[] = [
  { key: 'trangThai', type: 'select', label: 'Trạng thái' },
  { key: 'soTien', type: 'number', label: 'Số tiền' },
  { key: 'ngayTao', type: 'date', label: 'Ngày tạo' },
  { key: 'nguoiTao', type: 'text', label: 'Người tạo' },
  { key: 'phongBan', type: 'text', label: 'Phòng ban' },
  { key: 'tieuDe', type: 'text', label: 'Tiêu đề' },
  { key: 'daDuyet', type: 'boolean', label: 'Đã duyệt' },
];

// (Trạng thái = Duyệt VÀ Số tiền > 1000) HOẶC Người tạo = @me
const NESTED: QueryNode = {
  kind: 'group',
  op: 'or',
  children: [
    {
      kind: 'group',
      op: 'and',
      children: [
        { kind: 'cond', field: 'trangThai', operator: 'eq', value: 'Duyệt' },
        { kind: 'cond', field: 'soTien', operator: 'gt', value: 1000 },
      ],
    },
    { kind: 'cond', field: 'nguoiTao', operator: 'eq', value: '@me' },
  ],
};

describe('validateQuery', () => {
  it('cây hợp lệ không lỗi', () => {
    expect(validateQuery(NESTED, FIELDS)).toEqual([]);
  });

  it('trường lạ, toán tử sai loại, thiếu giá trị', () => {
    expect(
      validateQuery({ kind: 'cond', field: 'khongCo', operator: 'eq', value: 1 }, FIELDS)[0],
    ).toContain('không tồn tại');
    // contains không dùng cho số
    expect(
      validateQuery({ kind: 'cond', field: 'soTien', operator: 'contains', value: '1' }, FIELDS)[0],
    ).toContain('không dùng được');
    // gt không dùng cho text
    expect(
      validateQuery({ kind: 'cond', field: 'tieuDe', operator: 'gt', value: 'a' }, FIELDS)[0],
    ).toContain('không dùng được');
    expect(
      validateQuery({ kind: 'cond', field: 'soTien', operator: 'eq' }, FIELDS)[0],
    ).toContain('chưa có giá trị');
    expect(
      validateQuery({ kind: 'cond', field: 'soTien', operator: 'between', value: [1] }, FIELDS)[0],
    ).toContain('từ–đến');
    expect(
      validateQuery({ kind: 'cond', field: 'trangThai', operator: 'in', value: [] }, FIELDS)[0],
    ).toContain('ít nhất một');
    expect(validateQuery({ kind: 'group', op: 'and', children: [] }, FIELDS)[0]).toContain(
      'chưa có điều kiện',
    );
    // isEmpty không cần giá trị
    expect(validateQuery({ kind: 'cond', field: 'tieuDe', operator: 'isEmpty' }, FIELDS)).toEqual([]);
  });
});

describe('evaluateQuery', () => {
  const vars = { currentUser: 'toan', myDepartment: 'Kế toán' };

  it('AND/OR lồng + @me', () => {
    expect(
      evaluateQuery(NESTED, { trangThai: 'Duyệt', soTien: 2000, nguoiTao: 'khac' }, vars),
    ).toBe(true);
    expect(
      evaluateQuery(NESTED, { trangThai: 'Duyệt', soTien: 500, nguoiTao: 'toan' }, vars),
    ).toBe(true);
    expect(
      evaluateQuery(NESTED, { trangThai: 'Duyệt', soTien: 500, nguoiTao: 'khac' }, vars),
    ).toBe(false);
    expect(
      evaluateQuery(NESTED, { trangThai: 'Chờ', soTien: 2000, nguoiTao: 'khac' }, vars),
    ).toBe(false);
  });

  it('@myDepartment, in chứa biến động, between số và ngày', () => {
    expect(
      evaluateQuery(
        { kind: 'cond', field: 'phongBan', operator: 'eq', value: '@myDepartment' },
        { phongBan: 'Kế toán' },
        vars,
      ),
    ).toBe(true);
    expect(
      evaluateQuery(
        { kind: 'cond', field: 'nguoiTao', operator: 'in', value: ['@me', 'lan'] },
        { nguoiTao: 'toan' },
        vars,
      ),
    ).toBe(true);
    const between: QueryNode = { kind: 'cond', field: 'soTien', operator: 'between', value: [100, 200] };
    expect(evaluateQuery(between, { soTien: 100 })).toBe(true);
    expect(evaluateQuery(between, { soTien: 200 })).toBe(true);
    expect(evaluateQuery(between, { soTien: 201 })).toBe(false);
    const dateBetween: QueryNode = {
      kind: 'cond',
      field: 'ngayTao',
      operator: 'between',
      value: ['2026-12-01', '2026-12-31'],
    };
    expect(evaluateQuery(dateBetween, { ngayTao: '2026-12-24' })).toBe(true);
    expect(evaluateQuery(dateBetween, { ngayTao: '2027-01-01' })).toBe(false);
  });

  it('contains/eq không phân biệt dấu và hoa thường, neq, isEmpty, boolean', () => {
    expect(
      evaluateQuery(
        { kind: 'cond', field: 'tieuDe', operator: 'contains', value: 'thanh toan' },
        { tieuDe: 'Đề nghị Thanh Toán tháng 12' },
      ),
    ).toBe(true);
    expect(
      evaluateQuery(
        { kind: 'cond', field: 'trangThai', operator: 'eq', value: 'duyet' },
        { trangThai: 'Duyệt' },
      ),
    ).toBe(true);
    expect(
      evaluateQuery({ kind: 'cond', field: 'trangThai', operator: 'neq', value: 'Duyệt' }, {}),
    ).toBe(true);
    expect(evaluateQuery({ kind: 'cond', field: 'tieuDe', operator: 'isEmpty' }, { tieuDe: '' })).toBe(true);
    expect(evaluateQuery({ kind: 'cond', field: 'tieuDe', operator: 'isNotEmpty' }, { tieuDe: 'x' })).toBe(true);
    expect(
      evaluateQuery({ kind: 'cond', field: 'daDuyet', operator: 'eq', value: true }, { daDuyet: true }),
    ).toBe(true);
    expect(evaluateQuery({ kind: 'group', op: 'and', children: [] }, {})).toBe(true);
  });

  it('so sánh số dạng chuỗi và gte/lte', () => {
    expect(
      evaluateQuery({ kind: 'cond', field: 'soTien', operator: 'gte', value: 1000 }, { soTien: '1000' }),
    ).toBe(true);
    expect(
      evaluateQuery({ kind: 'cond', field: 'soTien', operator: 'lte', value: 1000 }, { soTien: 1001 }),
    ).toBe(false);
  });
});

describe('queryToSummary', () => {
  const labels = Object.fromEntries(FIELDS.map((f) => [f.key, f.label as string]));

  it('tóm tắt lồng có ngoặc, @me đọc là tôi', () => {
    expect(queryToSummary(NESTED, labels)).toBe(
      '(Trạng thái bằng Duyệt và Số tiền lớn hơn 1000) hoặc Người tạo bằng tôi',
    );
  });

  it('between/in/isEmpty/@myDepartment', () => {
    expect(
      queryToSummary({ kind: 'cond', field: 'soTien', operator: 'between', value: [100, 200] }, labels),
    ).toBe('Số tiền từ 100 đến 200');
    expect(
      queryToSummary(
        { kind: 'cond', field: 'trangThai', operator: 'in', value: ['Duyệt', 'Chờ'] },
        labels,
      ),
    ).toBe('Trạng thái thuộc [Duyệt, Chờ]');
    expect(queryToSummary({ kind: 'cond', field: 'tieuDe', operator: 'isEmpty' }, labels)).toBe(
      'Tiêu đề trống',
    );
    expect(
      queryToSummary(
        { kind: 'cond', field: 'phongBan', operator: 'eq', value: '@myDepartment' },
        labels,
      ),
    ).toBe('Phòng ban bằng phòng ban của tôi');
  });
});

describe('saved filter serialize/deserialize', () => {
  it('vòng tròn giữ nguyên cây + tên', () => {
    const json = serializeQuery(NESTED, 'Của tôi');
    const back = deserializeQuery(json);
    expect(back?.version).toBe(1);
    expect(back?.name).toBe('Của tôi');
    expect(back?.node).toEqual(NESTED);
  });

  it('JSON hỏng/sai version/sai cấu trúc -> null', () => {
    expect(deserializeQuery('khong phai json')).toBeNull();
    expect(deserializeQuery(JSON.stringify({ version: 99, node: NESTED }))).toBeNull();
    expect(deserializeQuery(JSON.stringify({ version: 1, node: { kind: 'la' } }))).toBeNull();
    expect(
      deserializeQuery(
        JSON.stringify({ version: 1, node: { kind: 'cond', field: 'x', operator: 'hack' } }),
      ),
    ).toBeNull();
    expect(deserializeQuery('null')).toBeNull();
  });
});
