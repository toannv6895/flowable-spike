import { describe, expect, it } from 'vitest';
import {
  fillFromRow, gridQueryBody, hasElementPermission,
  defaultGridViewState, gridViewStateKey, isUpgradedMasterDetail,
  nextRowIndex, normalizeSplitterSizes, parseGridViewState, rowsToTsv,
  sanitizePropertyValue,
  selectionFromRows, splitterLayout, validatePropertyGrid,
  visiblePropertyFields,
} from './p0Grid';
import { FormComponent } from './schema';

const grid: FormComponent = {
  id: 'g1', type: 'gridData', label: 'Khách hàng', variable: 'customerId',
  query: {
    source: 'dataObject', definitionKey: 'customer',
    filters: [{ field: 'status', operator: 'eq', value: 'active' }],
  },
  columns: [{ name: 'code', label: 'Mã', sortable: true }],
  gridData: {
    rowKeyField: 'code', searchFields: ['code', 'name'],
    fill: { customerName: 'name' },
  },
};

const props: FormComponent = {
  id: 'p1', type: 'propertyGrid', label: 'Thuộc tính', variable: 'attrs',
  propertyGrid: {
    fields: [
      { name: 'name', label: { vi: 'Tên', en: 'Name' }, required: true },
      { name: 'qty', type: 'number', min: 0, max: 10 },
      {
        name: 'cost', type: 'number', sensitive: true,
        permissionGroups: ['accounting'],
      },
      {
        name: 'level', type: 'select',
        options: [{ label: 'A', value: 'a' }],
      },
    ],
  },
};

describe('p0Grid: splitter', () => {
  it('chuẩn hoá tỉ lệ theo min, tổng 100', () => {
    expect(normalizeSplitterSizes([90, 10], [20, 30])).toEqual([70, 30]);
    expect(normalizeSplitterSizes(undefined, undefined)).toEqual([50, 50]);
    expect(splitterLayout({ orientation: 'vertical', sizes: [40, 60] }))
      .toMatchObject({ orientation: 'vertical', sizes: [40, 60] });
  });
});

describe('p0Grid: gridData server-side', () => {
  it('body truy vấn mang keyword/searchFields/sort/phân trang server', () => {
    expect(gridQueryBody(grid, {
      page: 2, perPage: 500, keyword: ' an ',
      sortField: 'code', sortDirection: 'desc',
    })).toEqual({
      source: 'dataObject', definitionKey: 'customer',
      filters: [{ field: 'status', operator: 'eq', value: 'active' }],
      page: 2, perPage: 200, keyword: 'an',
      searchFields: ['code', 'name'], sorts: ['code:desc'],
    });
  });
  it('chọn dòng ghi khoá + fill biến anh em', () => {
    const row = { code: 'KH01', name: 'An' };
    expect(selectionFromRows([row], 'code', false)).toBe('KH01');
    expect(selectionFromRows([row], 'code', true)).toEqual(['KH01']);
    expect(fillFromRow(grid, row)).toEqual({ customerName: 'An' });
  });
  it('masterDetail cũ không config giữ renderer cũ', () => {
    expect(isUpgradedMasterDetail({
      id: 'm', type: 'masterDetail', label: 'x',
      datasource: { type: 'static', options: [] },
    })).toBe(false);
    expect(isUpgradedMasterDetail({
      id: 'm', type: 'masterDetail', label: 'x',
      masterDetail: { layout: 'splitter' },
    })).toBe(true);
  });
});

describe('p0Grid: propertyGrid + permission', () => {
  it('ẩn field trái quyền, validate required/min/select', () => {
    expect(visiblePropertyFields(props, []).map((f) => f.name))
      .toEqual(['name', 'qty', 'level']);
    expect(hasElementPermission(['accounting'], ['sales'])).toBe(false);
    expect(validatePropertyGrid(props, { qty: 99, level: 'z' }, 'vi'))
      .toHaveLength(3);
    expect(validatePropertyGrid(props, { name: 'A', qty: 2 }, 'vi'))
      .toEqual([]);
  });
  it('sanitize bỏ field lạ/trái quyền, số chuỗi thành số', () => {
    expect(sanitizePropertyValue(
      props, { name: 'A', qty: '3', cost: 5, junk: 1 }, []))
      .toEqual({ name: 'A', qty: 3 });
  });
});

describe('p0Grid: keyboard + clipboard (OSS grid pattern)', () => {
  it('Arrow/Home/End/Page di chuyển đúng biên', () => {
    expect(nextRowIndex(0, 'ArrowDown', 5)).toBe(1);
    expect(nextRowIndex(4, 'ArrowDown', 5)).toBe(4);
    expect(nextRowIndex(0, 'ArrowUp', 5)).toBe(0);
    expect(nextRowIndex(2, 'End', 5)).toBe(4);
    expect(nextRowIndex(2, 'Home', 5)).toBe(0);
    expect(nextRowIndex(0, 'PageDown', 30)).toBe(10);
    expect(nextRowIndex(-1, 'ArrowDown', 0)).toBe(-1);
  });
  it('TSV header + dòng, tab/newline trong ô bị làm phẳng', () => {
    expect(rowsToTsv(['Mã', 'Tên'], ['code', 'name'], [
      { code: 'KH01', name: 'An\tPhát' },
      { code: 'KH02', name: 'Bình\nMinh' },
    ])).toBe('Mã\tTên\nKH01\tAn Phát\nKH02\tBình Minh');
  });
  it('TSV chống formula injection: =, +, -, @ bị tiền tố nháy đơn', () => {
    const tsv = rowsToTsv(['=Tên'], ['name', 'qty'], [
      { name: '=HYPERLINK("http://x")', qty: -5 },
      { name: '  +2+2', qty: '-5' },
      { name: '@SUM(A1:A9)', qty: '-abc' },
      { name: 'Bình thường', qty: 3 },
    ]);
    const lines = tsv.split('\n');
    expect(lines[0]).toBe("'=Tên");
    expect(lines[1]).toBe(`'=HYPERLINK("http://x")\t-5`);
    expect(lines[2]).toBe("'  +2+2\t-5");
    expect(lines[3]).toBe("'@SUM(A1:A9)\t'-abc");
    expect(lines[4]).toBe('Bình thường\t3');
  });
});

describe('p0Grid: GridViewState + multi-sort/filter contract', () => {
  it('gridQueryBody sắp nhiều cột + lọc cột phía server', () => {
    const body = gridQueryBody(grid, {
      page: 2, perPage: 5,
      sort: [{ key: 'debt', direction: 'desc' },
        { key: 'name', direction: 'asc' }],
      filters: { city: 'Hà Nội', name: '  ' },
    });
    expect(body.sorts).toEqual(['debt:desc', 'name:asc']);
    expect(body.filters).toContainEqual(
      { field: 'city', operator: 'contains', value: 'Hà Nội' });
  });
  it('view state hỏng/sai version về mặc định, key đủ tenant/user', () => {
    expect(parseGridViewState('{bad', 5)).toEqual(defaultGridViewState(5));
    expect(parseGridViewState('{"version":2}', 5).pageSize).toBe(5);
    expect(parseGridViewState(
      '{"version":1,"hiddenColumns":["debt"]}', 5).hiddenColumns)
      .toEqual(['debt']);
    expect(gridViewStateKey('t', 'u', 'form1', 'g1'))
      .toBe('grid-view:t:u:form1:g1');
  });
});

describe('p0Grid: computed columns', () => {
  it('gridQueryBody gửi computedColumns + params cho server tính', () => {
    const withComputed: FormComponent = {
      ...grid,
      columns: [
        { name: 'qty', label: 'SL' },
        { name: 'amount', label: 'Tiền', computed: '[@qty] * [@price]' },
        { name: 'total', label: 'Tổng', computed: 'SUM([amount])' },
      ],
      gridParams: { businessDate: '2027-01-31' },
    };
    const body = gridQueryBody(withComputed, { page: 1, perPage: 20 });
    expect(body.computedColumns).toEqual([
      { name: 'amount', computed: '[@qty] * [@price]' },
      { name: 'total', computed: 'SUM([amount])' },
    ]);
    expect(body.params).toEqual({ businessDate: '2027-01-31' });
  });
});
