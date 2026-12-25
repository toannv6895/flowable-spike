/**
 * UI Gate element convention spec (desktop, P0 2026-12-24).
 *
 * Spec là oracle, screenshot không phải oracle: mỗi kind khai slot,
 * neo part (inline-start/value/inline-end), icon theo trạng thái.
 * Mock canvas và runtime cùng gắn hook data-ds-kind/data-ds-part/
 * data-ds-slot; mock gắn thêm data-ds-mock-of="<kind>" để ghép cặp
 * mock-runtime-parity. Linter DOM ở tools/ui-gate/
 * element-convention-rule.js đo cùng contract này trên trang thật;
 * evaluateElementConvention là logic thuần cho seeded vitest.
 */
export type DsAnchor = 'start' | 'value' | 'end';

export interface DsSlotSpec {
  part: string;
  anchor: DsAnchor;
  /** Icon chuẩn theo trạng thái, vd select đóng chevronDown. */
  iconByState?: Record<string, string>;
  /** Gap tối đa tới mép end; clear nằm trái suffix nên rộng hơn. */
  maxGap?: number;
}

export interface DsKindSpec {
  kind: string;
  slots: DsSlotSpec[];
}

const selectSlots: DsSlotSpec[] = [
  { part: 'prefix', anchor: 'start' },
  { part: 'value', anchor: 'value' },
  { part: 'clear', anchor: 'end', maxGap: 48 },
  { part: 'suffix', anchor: 'end',
    iconByState: { closed: 'chevronDown', open: 'chevronUp' } },
];

export const ELEMENT_SPEC: Record<string, DsKindSpec> = {
  'navigation-bar': { kind: 'navigation-bar', slots: [
    { part: 'value', anchor: 'value' }, { part: 'suffix', anchor: 'end' }] },
  'record-summary': { kind: 'record-summary', slots: [
    { part: 'prefix', anchor: 'start' }, { part: 'value', anchor: 'value' }] },
  'media-viewer': { kind: 'media-viewer', slots: [
    { part: 'prefix', anchor: 'start' }, { part: 'value', anchor: 'value' }] },
  'operations-panel': { kind: 'operations-panel', slots: [
    { part: 'handle', anchor: 'start' }, { part: 'value', anchor: 'value' }] },
  select: { kind: 'select', slots: selectSlots },
  'date-picker': {
    kind: 'date-picker',
    slots: [
      { part: 'value', anchor: 'value' },
      { part: 'clear', anchor: 'end', maxGap: 48 },
      { part: 'suffix', anchor: 'end', iconByState: { closed: 'calendar' } },
    ],
  },
  number: {
    kind: 'number',
    slots: [
      { part: 'value', anchor: 'value' },
      { part: 'stepper', anchor: 'end' },
    ],
  },
  password: {
    kind: 'password',
    slots: [
      { part: 'value', anchor: 'value' },
      { part: 'suffix', anchor: 'end', iconByState: { closed: 'eye' } },
    ],
  },
  text: {
    kind: 'text',
    slots: [
      { part: 'prefix', anchor: 'start' },
      { part: 'value', anchor: 'value' },
      { part: 'clear', anchor: 'end', maxGap: 48 },
      { part: 'suffix', anchor: 'end' },
    ],
  },
  checkbox: {
    kind: 'checkbox',
    slots: [
      { part: 'handle', anchor: 'start' },
      { part: 'value', anchor: 'value' },
    ],
  },
  switch: {
    kind: 'switch',
    slots: [
      { part: 'handle', anchor: 'start' },
      { part: 'value', anchor: 'value' },
    ],
  },
  radio: {
    kind: 'radio',
    slots: [
      { part: 'handle', anchor: 'start' },
      { part: 'value', anchor: 'value' },
    ],
  },
  slider: {
    kind: 'slider',
    slots: [
      { part: 'track', anchor: 'value' },
      { part: 'handle', anchor: 'value' },
    ],
  },
  file: {
    kind: 'file',
    slots: [
      { part: 'prefix', anchor: 'start', iconByState: { closed: 'upload' } },
      { part: 'value', anchor: 'value' },
    ],
  },
  link: {
    kind: 'link',
    slots: [
      { part: 'value', anchor: 'value' },
      { part: 'suffix', anchor: 'end', iconByState: { closed: 'external' } },
    ],
  },
  alert: {
    kind: 'alert',
    slots: [
      { part: 'prefix', anchor: 'start' },
      { part: 'value', anchor: 'value' },
      { part: 'close', anchor: 'end' },
    ],
  },
  progress: {
    kind: 'progress',
    slots: [
      { part: 'track', anchor: 'value' },
      { part: 'value', anchor: 'end' },
    ],
  },
  tree: {
    kind: 'tree',
    slots: [
      { part: 'caret', anchor: 'start',
        iconByState: { closed: 'chevronRight', open: 'chevronDown' } },
      { part: 'value', anchor: 'value' },
    ],
  },
  // P1 (cụm D spec trước cho A/B/C): kind = tên type, slot theo
  // cùng quy ước neo start/value/end; mock + runtime gắn
  // data-ds-kind="<type>" data-ds-part theo đúng dãy này.
  savedView: {
    kind: 'savedView',
    slots: [
      { part: 'prefix', anchor: 'start', iconByState: { closed: 'filter' } },
      { part: 'value', anchor: 'value' },
      { part: 'clear', anchor: 'end', maxGap: 48 },
      { part: 'suffix', anchor: 'end',
        iconByState: { closed: 'chevronDown', open: 'chevronUp' } },
    ],
  },
  activityTimeline: {
    kind: 'activityTimeline',
    slots: [
      { part: 'prefix', anchor: 'start' },
      { part: 'value', anchor: 'value' },
    ],
  },
  approvalChecklist: {
    kind: 'approvalChecklist',
    slots: [
      { part: 'handle', anchor: 'start' },
      { part: 'value', anchor: 'value' },
      { part: 'suffix', anchor: 'end' },
    ],
  },
  importWizard: {
    kind: 'importWizard',
    slots: [
      { part: 'prefix', anchor: 'start', iconByState: { closed: 'upload' } },
      { part: 'value', anchor: 'value' },
      { part: 'suffix', anchor: 'end',
        iconByState: { closed: 'chevronRight' } },
    ],
  },
  auditDiff: {
    kind: 'auditDiff',
    slots: [
      { part: 'prefix', anchor: 'start' },
      { part: 'value', anchor: 'value' },
      { part: 'suffix', anchor: 'end' },
    ],
  },
  notificationCenter: {
    kind: 'notificationCenter',
    slots: [
      { part: 'prefix', anchor: 'start', iconByState: { closed: 'bell' } },
      { part: 'value', anchor: 'value' },
      { part: 'suffix', anchor: 'end' },
    ],
  },
  cardList: {
    kind: 'cardList',
    slots: [
      { part: 'prefix', anchor: 'start' },
      { part: 'value', anchor: 'value' },
      { part: 'suffix', anchor: 'end' },
    ],
  },
  smartInput: {
    kind: 'smartInput',
    slots: [
      { part: 'prefix', anchor: 'start' },
      { part: 'value', anchor: 'value' },
      { part: 'clear', anchor: 'end', maxGap: 48 },
      { part: 'suffix', anchor: 'end' },
    ],
  },
  barcode: {
    kind: 'barcode',
    slots: [
      { part: 'value', anchor: 'value' },
      { part: 'suffix', anchor: 'end' },
    ],
  },
  mapPicker: {
    kind: 'mapPicker',
    slots: [
      { part: 'value', anchor: 'value' },
      { part: 'suffix', anchor: 'end', iconByState: { closed: 'pin' } },
    ],
  },
  unitDuration: {
    kind: 'unitDuration',
    slots: [
      { part: 'value', anchor: 'value' },
      { part: 'suffix', anchor: 'end' },
    ],
  },
  codeEditor: {
    kind: 'codeEditor',
    slots: [
      { part: 'prefix', anchor: 'start' },
      { part: 'value', anchor: 'value' },
      { part: 'suffix', anchor: 'end' },
    ],
  },
  miniChart: {
    kind: 'miniChart',
    slots: [
      { part: 'value', anchor: 'value' },
      { part: 'suffix', anchor: 'end' },
    ],
  },
  orgChart: {
    kind: 'orgChart',
    slots: [
      { part: 'caret', anchor: 'start',
        iconByState: { closed: 'chevronRight', open: 'chevronDown' } },
      { part: 'value', anchor: 'value' },
    ],
  },
  chatThread: {
    kind: 'chatThread',
    slots: [
      { part: 'value', anchor: 'value' },
      { part: 'suffix', anchor: 'end', iconByState: { closed: 'send' } },
    ],
  },
  a11yToolbar: {
    kind: 'a11yToolbar',
    slots: [
      { part: 'prefix', anchor: 'start', iconByState: { closed: 'gear' } },
      { part: 'value', anchor: 'value' },
      { part: 'suffix', anchor: 'end' },
    ],
  },
};

export interface P1ElementConvention {
  type: string;
  category: 'display' | 'input';
  /** Hình giá trị bind; display = 'none', không vào payload. */
  value: string;
  emptyState: string;
  aria: string;
}

/**
 * Convention spec P1 (cụm D): A/B/C triển khai type theo đúng
 * category/value/empty/aria này; catalog gate bắt thiếu mặt,
 * element convention gate bắt slot/icon lệch spec trên.
 */
export const P1_ELEMENT_CONVENTIONS: P1ElementConvention[] = [
  { type: 'savedView', category: 'input', value: 'filter object',
    emptyState: 'chưa có góc nhìn: empty căn giữa + nút tạo',
    aria: 'chip lọc có nút xoá aria-label, dropdown aria-expanded' },
  { type: 'activityTimeline', category: 'display', value: 'none',
    emptyState: 'chưa có hoạt động: empty căn giữa khung',
    aria: 'danh sách thời gian role=list, mốc thời gian đọc được' },
  { type: 'approvalChecklist', category: 'input', value: 'array trạng thái bước',
    emptyState: 'chưa có bước duyệt: empty căn giữa khung',
    aria: 'mỗi bước checkbox có nhãn bước + người duyệt' },
  { type: 'importWizard', category: 'input', value: 'result object',
    emptyState: 'chưa chọn tệp: vùng kéo-thả căn giữa, icon upload',
    aria: 'bước wizard aria-current, lỗi dòng gắn aria-describedby' },
  { type: 'auditDiff', category: 'display', value: 'none',
    emptyState: 'không khác biệt: empty trung tính căn giữa',
    aria: 'giá trị cũ/mới phân biệt bằng nhãn, không chỉ màu' },
  { type: 'notificationCenter', category: 'display', value: 'none',
    emptyState: 'không thông báo: empty căn giữa khung',
    aria: 'nút đánh dấu đã đọc có aria-label, badge số đọc được' },
  { type: 'cardList', category: 'input', value: 'selected id (tuỳ chọn)',
    emptyState: 'không thẻ: empty căn giữa lưới',
    aria: 'thẻ chọn được role=option/radio, trạng thái aria-checked' },
  { type: 'smartInput', category: 'input', value: 'string',
    emptyState: 'không áp dụng: placeholder theo kind',
    aria: 'inputmode/autocomplete theo kind, lỗi aria-describedby' },
  { type: 'barcode', category: 'input', value: 'string',
    emptyState: 'chưa có mã: khung mã trống căn giữa',
    aria: 'mã hiển thị có text thay thế, ô quét có nhãn' },
  { type: 'mapPicker', category: 'input', value: '{lat,lng,address}',
    emptyState: 'chưa chọn điểm: lưới toạ độ + gợi ý căn giữa',
    aria: 'toạ độ nhập được bằng phím, không chỉ bấm lưới' },
  { type: 'unitDuration', category: 'input', value: 'object đơn vị/thời lượng',
    emptyState: 'không áp dụng: placeholder số + đơn vị',
    aria: 'số và đơn vị cùng một nhãn field' },
  { type: 'codeEditor', category: 'input', value: 'string',
    emptyState: 'trống: placeholder theo kind, không số giả',
    aria: 'textarea có nhãn, lỗi cú pháp aria-describedby' },
  { type: 'miniChart', category: 'display', value: 'none',
    emptyState: 'không dữ liệu: empty căn giữa, không cột giả',
    aria: 'số liệu tóm tắt text thay thế cho hình' },
  { type: 'orgChart', category: 'display', value: 'none',
    emptyState: 'chưa có người: empty căn giữa khung',
    aria: 'cây role=tree, nút gập/mở aria-expanded' },
  { type: 'chatThread', category: 'input', value: 'messages array (append)',
    emptyState: 'chưa có tin: empty căn giữa, ô soạn vẫn dùng được',
    aria: 'danh sách tin role=log, nút gửi aria-label' },
  { type: 'a11yToolbar', category: 'display', value: 'none',
    emptyState: 'không áp dụng: thanh công cụ luôn hiện',
    aria: 'nút bật/tắt aria-pressed, phím tắt liệt kê đọc được' },
];

export interface DsPartBox {
  part: string;
  /** Tâm ngang part trong toạ độ host (0 = mép inline-start host). */
  centerX: number;
  centerY: number;
  width: number;
  icon?: string;
  rotation?: number;
}

export interface DsElementBox {
  id: string;
  kind: string;
  /** Mock của kind nào (data-ds-mock-of); runtime để trống. */
  mockOf?: string;
  state: string;
  width: number;
  height: number;
  parts: DsPartBox[];
  exempt?: string;
}

export interface DsFinding {
  rule: 'control-part-inline-anchor' | 'slot-order-visual-dom'
    | 'icon-direction-state' | 'state-geometry-stability'
    | 'mock-runtime-parity';
  id: string;
  measured: string;
  expected: string;
}

/** Part neo end phải nằm nửa end và cách mép end <= 24px (token inset). */
export const ANCHOR_END_MAX_GAP = 24;

export function evaluateElementConvention(
  elements: DsElementBox[],
): DsFinding[] {
  const findings: DsFinding[] = [];
  for (const el of elements) {
    const spec = ELEMENT_SPEC[el.mockOf ?? el.kind];
    if (!spec || el.exempt) continue;
    const slotIndex = new Map(spec.slots.map((s, i) => [s.part, i]));
    for (const part of el.parts) {
      const slot = spec.slots.find((s) => s.part === part.part);
      if (!slot) continue;
      if (slot.anchor === 'end') {
        const gap = el.width - (part.centerX + part.width / 2);
        if (part.centerX < el.width / 2 || gap > (slot.maxGap ?? ANCHOR_END_MAX_GAP)) {
          findings.push({
            rule: 'control-part-inline-anchor', id: el.id,
            measured: `${part.part} centerX=${Math.round(part.centerX)}`
              + ` gapEnd=${Math.round(gap)}px hostW=${Math.round(el.width)}`,
            expected: `${part.part} neo inline-end, gap <= ${slot.maxGap ?? ANCHOR_END_MAX_GAP}px`,
          });
        }
      }
      if (slot.anchor === 'start' && part.centerX > el.width / 2
        && el.width > 120) {
        findings.push({
          rule: 'control-part-inline-anchor', id: el.id,
          measured: `${part.part} centerX=${Math.round(part.centerX)}`
            + ` hostW=${Math.round(el.width)}`,
          expected: `${part.part} neo inline-start`,
        });
      }
      const wantIcon = slot.iconByState?.[el.state]
        ?? slot.iconByState?.closed;
      if (wantIcon && part.icon && part.icon !== wantIcon) {
        findings.push({
          rule: 'icon-direction-state', id: el.id,
          measured: `${part.part} icon=${part.icon} state=${el.state}`,
          expected: `icon=${wantIcon}`,
        });
      }
      if (part.rotation !== undefined && Math.abs(part.rotation) > 5
        && el.state !== 'open') {
        findings.push({
          rule: 'icon-direction-state', id: el.id,
          measured: `${part.part} rotation=${part.rotation}deg state=${el.state}`,
          expected: 'rotation 0 khi đóng',
        });
      }
    }
    const ordered = [...el.parts]
      .filter((p) => slotIndex.has(p.part))
      .sort((a, b) => a.centerX - b.centerX)
      .map((p) => p.part);
    const expectedOrder = [...ordered]
      .sort((a, b) => (slotIndex.get(a) ?? 0) - (slotIndex.get(b) ?? 0));
    if (ordered.join(',') !== expectedOrder.join(',')) {
      findings.push({
        rule: 'slot-order-visual-dom', id: el.id,
        measured: `visual=${ordered.join('>')}`,
        expected: `slot=${expectedOrder.join('>')}`,
      });
    }
  }
  // state-geometry-stability: cùng id gốc, khác state, hình không nhảy.
  const byBase = new Map<string, DsElementBox[]>();
  for (const el of elements) {
    const base = el.id.split(':')[0];
    byBase.set(base, [...(byBase.get(base) ?? []), el]);
  }
  for (const [base, group] of byBase) {
    if (group.length < 2) continue;
    const [first, ...rest] = group;
    for (const other of rest) {
      if (Math.abs(other.height - first.height) > 1) {
        findings.push({
          rule: 'state-geometry-stability', id: base,
          measured: `height ${first.state}=${first.height}`
            + ` ${other.state}=${other.height}`,
          expected: 'chiều cao không đổi >1px qua trạng thái',
        });
      }
      for (const part of other.parts) {
        const ref = first.parts.find((p) => p.part === part.part);
        if (ref && Math.abs(part.centerY - ref.centerY) > 1) {
          findings.push({
            rule: 'state-geometry-stability', id: base,
            measured: `${part.part} centerY ${first.state}=${ref.centerY}`
              + ` ${other.state}=${part.centerY}`,
            expected: 'tâm part không nhảy >1px qua trạng thái',
          });
        }
      }
    }
  }
  // mock-runtime-parity: dãy slot mock phải khớp runtime cùng kind/state.
  for (const mock of elements.filter((e) => e.mockOf)) {
    const runtime = elements.find((e) => !e.mockOf
      && e.kind === mock.mockOf && e.state === mock.state);
    if (!runtime) continue;
    const seq = (e: DsElementBox) => [...e.parts]
      .sort((a, b) => a.centerX - b.centerX).map((p) => p.part).join(',');
    if (seq(mock) !== seq(runtime)) {
      findings.push({
        rule: 'mock-runtime-parity', id: mock.id,
        measured: `mock=${seq(mock)} runtime=${seq(runtime)}`,
        expected: 'dãy slot mock khớp runtime cùng kind/state',
      });
    }
    if (Math.abs(mock.height - runtime.height) > 2) {
      findings.push({
        rule: 'mock-runtime-parity', id: mock.id,
        measured: `height mock=${mock.height} runtime=${runtime.height}`,
        expected: 'chiều cao mock khớp runtime ±2px',
      });
    }
  }
  return findings;
}
