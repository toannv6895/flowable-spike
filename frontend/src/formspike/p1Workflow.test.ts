import { describe, expect, it } from 'vitest';
import { collectPayload } from './antdAdapter';
import { createComponent, PALETTE, PALETTE_GROUPS } from './builder';
import { normalizeFormDefinition } from './normalize';
import {
  approvalProgress, auditQualityScore, defaultImportMapping,
  normalizeApprovalValue, normalizeImportValue, normalizeSavedViewValue,
  parseCsv, previewImport, unreadCount, validateP1WorkflowValue,
  visibleAuditEntries,
} from './p1Workflow';
import { FormComponent } from './schema';
import { validateValue } from './validation';

const savedView: FormComponent = {
  id: 'sv', type: 'savedView', label: 'Góc nhìn', variable: 'filter',
  savedView: {
    fields: [{ name: 'status', label: 'Trạng thái' }],
    views: [{ id: 'open', label: 'Đang mở',
      filters: [{ field: 'status', operator: 'eq', value: 'open' }] }],
  },
};
const approval: FormComponent = {
  id: 'ap', type: 'approvalChecklist', label: 'Phê duyệt',
  variable: 'approval',
  approvalChecklist: { steps: [
    { id: 'docs', label: 'Chứng từ', required: true },
    { id: 'note', label: 'Thông báo' },
  ] },
};
const importWizard: FormComponent = {
  id: 'iw', type: 'importWizard', label: 'Nhập', variable: 'importResult',
  importWizard: { fields: [
    { name: 'code', label: 'Mã', required: true },
    { name: 'name', label: 'Tên', required: true },
  ] },
};

describe('P1 A savedView', () => {
  it('chuẩn hoá filter object, chặn field/operator/view lạ', () => {
    expect(normalizeSavedViewValue(
      { viewId: 'open', filters: [
        { field: 'status', operator: 'eq', value: ' open ' }] },
      savedView.savedView)).toEqual({ viewId: 'open', filters: [
        { field: 'status', operator: 'eq', value: 'open' }] });
    expect(normalizeSavedViewValue(
      { filters: [{ field: 'secret', operator: 'eq', value: 'x' }] },
      savedView.savedView)).toBeNull();
    expect(normalizeSavedViewValue(
      { filters: [{ field: 'status', operator: 'hack', value: 'x' }] },
      savedView.savedView)).toBeNull();
    expect(normalizeSavedViewValue(
      { viewId: 'nope', filters: [] }, savedView.savedView)).toBeNull();
    expect(normalizeSavedViewValue(
      { filters: [{ field: 'status', operator: 'empty' }] },
      savedView.savedView)).toEqual(
      { filters: [{ field: 'status', operator: 'empty' }] });
  });
});

describe('P1 A approvalChecklist', () => {
  it('bước required chưa tích là không hợp lệ, progress đúng', () => {
    expect(normalizeApprovalValue(
      [{ stepId: 'docs', checked: true }], approval.approvalChecklist))
      .toHaveLength(1);
    expect(normalizeApprovalValue(
      [{ stepId: 'docs', checked: false }], approval.approvalChecklist))
      .toBeNull();
    expect(normalizeApprovalValue(
      [{ stepId: 'ghost', checked: true }], approval.approvalChecklist))
      .toBeNull();
    expect(approvalProgress(
      [{ stepId: 'docs', checked: true }], approval.approvalChecklist))
      .toEqual({ done: 1, total: 2, percent: 50 });
  });
});

describe('P1 A importWizard', () => {
  it('parse CSV ngoặc kép + preview lỗi dòng + mapping mặc định', () => {
    expect(parseCsv('code,name\nA1,"Nguyễn, Văn"\nA2,'))
      .toEqual([['code', 'name'], ['A1', 'Nguyễn, Văn'], ['A2', '']]);
    const preview = previewImport(
      'code,name\nA1,An\nA2,\n', importWizard.importWizard,
      defaultImportMapping(['code', 'name'], importWizard.importWizard),
      'data.csv');
    expect(preview.errors).toEqual([{ row: 3, field: 'name' }]);
    expect(preview.result).toMatchObject({
      fileName: 'data.csv', totalRows: 2, validRows: 1, errorRows: 1,
      status: 'partial',
    });
  });
  it('kết quả tính lại từ rows, counts tự khai bị bỏ qua', () => {
    const partial = { totalRows: 99, validRows: 99, errorRows: 0,
      mapping: { code: 'code', name: 'name' }, status: 'ready',
      rows: [{ code: 'A1', name: 'An' }, { code: 'A2', name: '' }] };
    expect(normalizeImportValue(partial, importWizard.importWizard))
      .toBeNull();
    expect(normalizeImportValue(partial,
      { ...importWizard.importWizard, allowErrors: true }))
      .toMatchObject({ totalRows: 2, validRows: 1, errorRows: 1,
        status: 'partial' });
    // Thiếu rows: không tin counts tự khai.
    expect(normalizeImportValue(
      { totalRows: 1, validRows: 1, errorRows: 0,
        mapping: { code: 'code', name: 'name' }, status: 'ready' },
      importWizard.importWizard)).toBeNull();
    expect(normalizeImportValue(
      { mapping: { code: 'code' }, rows: [{ code: 'A1' }] },
      importWizard.importWizard)).toBeNull();
  });
});

describe('P1 A display helpers', () => {
  it('auditDiff ẩn dòng không đổi, điểm chất lượng trung bình', () => {
    const config = { mode: 'data-quality' as const, entries: [
      { id: 'a', label: 'A', before: '1', after: '1', score: 80 },
      { id: 'b', label: 'B', before: '1', after: '2', score: 100 },
    ] };
    expect(visibleAuditEntries(config).map((entry) => entry.id))
      .toEqual(['a', 'b']);
    expect(auditQualityScore(config)).toBe(90);
    expect(visibleAuditEntries({ entries: [
      { id: 'x', label: 'X', before: '1', after: '1' }] })).toEqual([]);
  });
  it('notificationCenter đếm chưa đọc sau mark read', () => {
    const items = [
      { id: 'n1', title: 'Một' }, { id: 'n2', title: 'Hai', read: true },
    ];
    expect(unreadCount(items, new Set())).toBe(1);
    expect(unreadCount(items, new Set(['n1']))).toBe(0);
  });
});

describe('P1 A palette/payload/normalize/validation', () => {
  it('6 type vào palette đúng một nhóm, createComponent có config mẫu', () => {
    const types = ['savedView', 'activityTimeline', 'approvalChecklist',
      'importWizard', 'auditDiff', 'notificationCenter'] as const;
    for (const type of types) {
      expect(PALETTE.some((item) => item.type === type)).toBe(true);
      expect(PALETTE_GROUPS.filter(
        (group) => group.types.includes(type))).toHaveLength(1);
      const created = createComponent(type, []);
      expect(created[type as keyof FormComponent]).toBeDefined();
    }
    expect(createComponent('savedView', []).variable).toBeTruthy();
    expect(createComponent('activityTimeline', []).variable).toBeUndefined();
  });
  it('display không vào payload, input vào payload typed', () => {
    const schema = { key: 'f', name: 'F', outcomes: [], components: [
      savedView,
      { id: 'tl', type: 'activityTimeline' as const, label: 'TL',
        variable: 'timeline' },
      { id: 'nc', type: 'notificationCenter' as const, label: 'NC',
        variable: 'notifications' },
    ] };
    expect(collectPayload(schema, {
      filter: { filters: [] }, timeline: 'x', notifications: 'y',
    })).toEqual({ filter: { filters: [] } });
  });
  it('normalize round-trip giữ nguyên config 6 type', () => {
    const components = ['savedView', 'activityTimeline',
      'approvalChecklist', 'importWizard', 'auditDiff',
      'notificationCenter'].map(
      (type) => createComponent(type as never, []));
    const normalized = normalizeFormDefinition(
      { key: 'f', name: 'F', components, outcomes: [] });
    expect(normalized?.components).toEqual(components);
    expect(JSON.parse(JSON.stringify(normalized?.components)))
      .toEqual(components);
  });
  it('validateValue bắt required + giá trị sai shape', () => {
    expect(validateValue({ ...savedView, required: true }, undefined))
      .toHaveLength(1);
    expect(validateValue(savedView,
      { filters: [{ field: 'ghost', operator: 'eq', value: 'x' }] }))
      .toHaveLength(1);
    expect(validateP1WorkflowValue(approval,
      [{ stepId: 'docs', checked: true }])).toBeNull();
  });
  it('tiêu đề CSV trùng tên được hậu tố để ánh xạ không mơ hồ', () => {
    const preview = previewImport('code,code\nA,1\nB,2', {
      fields: [{ name: 'code', label: 'Mã', required: true }],
    }, { code: 'code' });
    expect(preview.headers).toEqual(['code', 'code (2)']);
    expect(preview.result.validRows).toBe(2);
  });
});
