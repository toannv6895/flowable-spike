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
};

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
