/**
 * UI Gate properties-panel rules (desktop), 2026-12-25.
 *
 * Research hãng lớn (Microsoft Power BI/SSRS, SAP Crystal,
 * Oracle BI Publisher, IBM Cognos, DevExpress, Telerik,
 * Stimulsoft, BoldReports, ActiveReports) — chi tiết và nguồn ở
 * docs/ui-gate-properties-rules-2026-12-25.md. Pattern chung:
 * header định danh đối tượng, section theo taxonomy cố định,
 * search khi panel dài, marker + reset cho giá trị đã đổi,
 * marker fx cho binding biểu thức, định dạng theo kiểu dữ liệu
 * kèm xem trước mẫu, một lưới label/control duy nhất, không
 * trùng control cho cùng một thuộc tính.
 *
 * Lõi thuần deterministic; adapter DOM ở
 * tools/ui-gate/properties-rule.js thu thập candidate qua
 * data attribute `data-ui-gate-prop*`.
 */

export type PropertiesRuleId =
  | 'properties-object-identity'
  | 'properties-section-taxonomy'
  | 'properties-search-when-long'
  | 'properties-changed-marker-reset'
  | 'properties-expression-marker'
  | 'properties-type-driven-format'
  | 'properties-label-control-grid'
  | 'properties-orphan-heading'
  | 'properties-duplicate-control'
  | 'properties-bottom-void'
  | 'properties-icon-affordance'
  | 'properties-format-preview';

export interface PropertiesFinding {
  rule: PropertiesRuleId;
  severity: 'error' | 'warning';
  selector: string;
  measured: string;
  expected: string;
}

export interface PropertyRowCandidate {
  /** Id thuộc tính ổn định, vd `field.format`, `layout.width`. */
  id: string;
  sectionId: string;
  visible: boolean;
  /** Giá trị khác mặc định/kế thừa từ style/theme. */
  changed?: boolean;
  hasChangedMarker?: boolean;
  hasReset?: boolean;
  /** Giá trị đến từ biểu thức/binding, không phải hằng. */
  expression?: boolean;
  hasFxMarker?: boolean;
  /** Kiểu dữ liệu của field: text|number|currency|date|datetime|boolean. */
  fieldType?: string;
  /** Nhóm định dạng control đang hiện, nếu là control định dạng. */
  formatKind?: string;
  label?: { x: number; width: number };
  control?: { x: number; height: number };
  /** Trùng control có chủ đích và đồng bộ hai chiều (quick + panel). */
  declaredSyncDuplicate?: boolean;
}

export interface PropertySectionCandidate {
  id: string;
  title: string;
  visible: boolean;
  /** Số hàng thuộc tính đang nhìn thấy dưới heading. */
  visibleRows: number;
  /** Heading nằm trong vùng cuộn nhìn thấy. */
  headingVisible?: boolean;
  /** Khoảng trống từ đáy heading tới đáy vùng cuộn (px). */
  spaceBelowHeadingPx?: number;
  hasSectionReset?: boolean;
}

export interface PropertiesPanelCandidate {
  selector: string;
  visible: boolean;
  /** Header panel: tên + loại đối tượng đang chọn. */
  hasObjectIdentity: boolean;
  /** Breadcrumb cấp đối tượng (Báo cáo › Bảng › Cột). */
  hasBreadcrumb?: boolean;
  /** Chọn nhiều đối tượng: chỉ thuộc tính chung được hiện. */
  multiSelect?: boolean;
  hasSearch: boolean;
  sections: PropertySectionCandidate[];
  properties: PropertyRowCandidate[];
  /** Đáy hàng cuối và đỉnh footer/status của panel (px, cùng hệ). */
  lastRowBottom?: number;
  panelContentBottom?: number;
  /** Panel khai báo fill có chủ đích (miễn bottom-void). */
  declaredFill?: boolean;
  iconButtons?: Array<{
    selector: string;
    ariaLabel?: string;
    tooltip?: string;
  }>;
  /** Section định dạng giá trị có xem trước mẫu. */
  hasFormatPreview?: boolean;
}

/**
 * Taxonomy section chuẩn cho field/element, theo thứ tự đọc:
 * nội dung/dữ liệu trước, trình bày sau, nâng cao cuối.
 * Section ngoài danh sách này là finding (trừ khai báo riêng
 * qua options.extraSectionIds cho element đặc thù).
 */
export const PROPERTIES_SECTION_TAXONOMY = [
  'content', 'data', 'value-format', 'text', 'appearance',
  'border-fill', 'layout', 'visibility', 'conditional',
  'action', 'advanced',
] as const;

export const PROPERTIES_THRESHOLDS = {
  /** Panel dài hơn ngưỡng này bắt buộc có search. */
  searchRequiredProperties: 24,
  searchRequiredSections: 5,
  /** Lệch lưới label/control tối đa (px). */
  gridTolerancePx: 2,
  /** Heading cần tối thiểu khoảng này để hiện ít nhất một hàng. */
  orphanHeadingMinSpacePx: 44,
  /** Trống đáy panel tối đa khi không khai báo fill (px). */
  bottomVoidMaxPx: 96,
} as const;

/** Nhóm định dạng hợp lệ theo kiểu dữ liệu field. */
export const FORMAT_KINDS_BY_FIELD_TYPE: Record<string, string[]> = {
  text: ['text'],
  number: ['number', 'percent', 'scientific', 'custom'],
  currency: ['currency', 'number', 'custom'],
  date: ['date', 'custom'],
  datetime: ['datetime', 'date', 'time', 'custom'],
  boolean: ['boolean', 'custom'],
};

export interface PropertiesGateOptions {
  extraSectionIds?: string[];
  thresholds?: Partial<typeof PROPERTIES_THRESHOLDS>;
}

function finding(
  rule: PropertiesRuleId,
  severity: 'error' | 'warning',
  selector: string,
  measured: string,
  expected: string,
): PropertiesFinding {
  return { rule, severity, selector, measured, expected };
}

export function evaluatePropertiesPanel(
  candidate: PropertiesPanelCandidate,
  options: PropertiesGateOptions = {},
): PropertiesFinding[] {
  const findings: PropertiesFinding[] = [];
  if (!candidate.visible) return findings;
  const t = { ...PROPERTIES_THRESHOLDS, ...options.thresholds };
  const sel = candidate.selector;
  const visibleSections = candidate.sections.filter((s) => s.visible);
  const visibleProps = candidate.properties.filter((p) => p.visible);

  // 1. Định danh đối tượng: người dùng phải biết đang sửa cái gì.
  if (!candidate.hasObjectIdentity) {
    findings.push(finding(
      'properties-object-identity', 'error', sel,
      'header panel thiếu tên/loại đối tượng đang chọn',
      'header hiện tên + loại đối tượng (breadcrumb khi lồng cấp)',
    ));
  }

  // 2. Taxonomy: section thuộc danh sách chuẩn, đúng thứ tự, không trùng.
  const allowed = new Set<string>([
    ...PROPERTIES_SECTION_TAXONOMY,
    ...(options.extraSectionIds ?? []),
  ]);
  const order = new Map<string, number>(
    PROPERTIES_SECTION_TAXONOMY.map((id, i) => [id, i]),
  );
  const seenSections = new Set<string>();
  let lastOrder = -1;
  for (const section of visibleSections) {
    if (seenSections.has(section.id)) {
      findings.push(finding(
        'properties-section-taxonomy', 'error', sel,
        `section "${section.id}" xuất hiện hai lần`,
        'mỗi section một lần duy nhất trong panel',
      ));
      continue;
    }
    seenSections.add(section.id);
    if (!allowed.has(section.id)) {
      findings.push(finding(
        'properties-section-taxonomy', 'warning', sel,
        `section "${section.id}" ngoài taxonomy chuẩn`,
        'section thuộc taxonomy chuẩn hoặc khai báo extraSectionIds',
      ));
      continue;
    }
    const idx = order.get(section.id);
    if (idx !== undefined) {
      if (idx < lastOrder) {
        findings.push(finding(
          'properties-section-taxonomy', 'warning', sel,
          `section "${section.id}" sai thứ tự taxonomy`,
          'thứ tự: nội dung/dữ liệu → định dạng → trình bày'
            + ' → bố cục → điều kiện → hành động → nâng cao',
        ));
      }
      lastOrder = Math.max(lastOrder, idx);
    }
  }

  // 3. Panel dài phải có search xuyên section.
  if (!candidate.hasSearch
    && (visibleProps.length > t.searchRequiredProperties
      || visibleSections.length >= t.searchRequiredSections)) {
    findings.push(finding(
      'properties-search-when-long', 'error', sel,
      `${visibleProps.length} thuộc tính / ${visibleSections.length}`
        + ' section mà không có ô tìm kiếm',
      `search bắt buộc khi > ${t.searchRequiredProperties} thuộc tính`
        + ` hoặc >= ${t.searchRequiredSections} section`,
    ));
  }

  // 4/5/6. Marker/reset, fx, định dạng theo kiểu — từng hàng.
  for (const prop of visibleProps) {
    if (prop.changed && (!prop.hasChangedMarker || !prop.hasReset)) {
      findings.push(finding(
        'properties-changed-marker-reset', 'error', sel,
        `"${prop.id}" đã đổi khỏi mặc định nhưng thiếu`
          + `${prop.hasChangedMarker ? '' : ' marker'}`
          + `${prop.hasReset ? '' : ' reset'}`,
        'thuộc tính đã đổi có marker nhìn thấy + reset về mặc định',
      ));
    }
    if (prop.expression && !prop.hasFxMarker) {
      findings.push(finding(
        'properties-expression-marker', 'error', sel,
        `"${prop.id}" gắn biểu thức nhưng không có marker fx`,
        'binding biểu thức có marker fx phân biệt với giá trị hằng',
      ));
    }
    if (prop.fieldType && prop.formatKind) {
      const kinds = FORMAT_KINDS_BY_FIELD_TYPE[prop.fieldType];
      if (kinds && !kinds.includes(prop.formatKind)) {
        findings.push(finding(
          'properties-type-driven-format', 'error', sel,
          `field kiểu ${prop.fieldType} hiện định dạng`
            + ` "${prop.formatKind}"`,
          `định dạng theo kiểu dữ liệu: ${kinds.join('/')}`,
        ));
      }
    }
  }

  // Section có thuộc tính đã đổi phải reset được cả section.
  for (const section of visibleSections) {
    const changedInSection = visibleProps.some(
      (p) => p.sectionId === section.id && p.changed,
    );
    if (changedInSection && !section.hasSectionReset) {
      findings.push(finding(
        'properties-changed-marker-reset', 'warning', sel,
        `section "${section.id}" có thuộc tính đã đổi`
          + ' nhưng không reset được cả section',
        'reset theo cấp: thuộc tính / section / toàn panel',
      ));
    }
  }

  // 7. Một lưới label/control: x label, rộng label, x control,
  // cao control không lệch quá dung sai giữa các hàng.
  const gridRows = visibleProps.filter((p) => p.label && p.control);
  if (gridRows.length > 1) {
    const spread = (values: number[]) =>
      Math.max(...values) - Math.min(...values);
    const checks: Array<[string, number]> = [
      ['x label', spread(gridRows.map((p) => p.label!.x))],
      ['rộng label', spread(gridRows.map((p) => p.label!.width))],
      ['x control', spread(gridRows.map((p) => p.control!.x))],
      ['cao control', spread(gridRows.map((p) => p.control!.height))],
    ];
    for (const [name, value] of checks) {
      if (value > t.gridTolerancePx) {
        findings.push(finding(
          'properties-label-control-grid', 'warning', sel,
          `${name} lệch ${Math.round(value)}px giữa các hàng`,
          `một lưới label/control duy nhất, lệch <= ${t.gridTolerancePx}px`,
        ));
      }
    }
  }

  // 8. Heading mồ côi ở đáy vùng cuộn.
  for (const section of visibleSections) {
    if (section.headingVisible && section.visibleRows === 0
      && section.spaceBelowHeadingPx !== undefined
      && section.spaceBelowHeadingPx < t.orphanHeadingMinSpacePx) {
      findings.push(finding(
        'properties-orphan-heading', 'warning', sel,
        `heading "${section.id}" ở đáy, dưới còn`
          + ` ${Math.round(section.spaceBelowHeadingPx)}px, 0 hàng`,
        'heading không đứng một mình cuối vùng cuộn'
          + ' (sticky heading hoặc cuộn kèm hàng đầu)',
      ));
    }
  }

  // 9. Cùng một thuộc tính không hiện hai control cùng lúc,
  // trừ trùng có khai báo đồng bộ (quick action + panel).
  const byId = new Map<string, PropertyRowCandidate[]>();
  for (const prop of visibleProps) {
    byId.set(prop.id, [...(byId.get(prop.id) ?? []), prop]);
  }
  for (const [id, rows] of byId) {
    if (rows.length > 1 && !rows.every((r) => r.declaredSyncDuplicate)) {
      findings.push(finding(
        'properties-duplicate-control', 'error', sel,
        `"${id}" có ${rows.length} control cùng hiện`,
        'một thuộc tính một control; trùng quick/panel phải khai báo'
          + ' đồng bộ hai chiều',
      ));
    }
  }

  // 10. Trống đáy panel: nội dung kết thúc sớm mà không fill.
  if (!candidate.declaredFill
    && candidate.lastRowBottom !== undefined
    && candidate.panelContentBottom !== undefined) {
    const voidPx = candidate.panelContentBottom - candidate.lastRowBottom;
    if (voidPx > t.bottomVoidMaxPx) {
      findings.push(finding(
        'properties-bottom-void', 'warning', sel,
        `trống đáy panel ${Math.round(voidPx)}px sau hàng cuối`,
        `trống đáy <= ${t.bottomVoidMaxPx}px hoặc khai báo fill`
          + ' (section gập, footer neo, nội dung giãn có chủ đích)',
      ));
    }
  }

  // 11. Nút icon trong panel phải đoán được: aria-label + tooltip.
  for (const button of candidate.iconButtons ?? []) {
    if (!button.ariaLabel || !button.tooltip) {
      findings.push(finding(
        'properties-icon-affordance', 'error', button.selector,
        `nút icon thiếu${button.ariaLabel ? '' : ' aria-label'}`
          + `${button.tooltip ? '' : ' tooltip'}`,
        'nút icon-only có aria-label + tooltip, nghĩa đoán được'
          + ' không cần hover',
      ));
    }
  }

  // 12. Định dạng giá trị phải có xem trước mẫu.
  const hasFormatSection = visibleSections.some(
    (s) => s.id === 'value-format',
  ) || visibleProps.some((p) => p.formatKind);
  if (hasFormatSection && !candidate.hasFormatPreview) {
    findings.push(finding(
      'properties-format-preview', 'warning', sel,
      'có định dạng giá trị nhưng không xem trước mẫu',
      'định dạng số/tiền/ngày kèm mẫu hiển thị cập nhật theo lựa chọn',
    ));
  }

  return findings;
}

/** Data attribute adapter DOM dùng để thu thập candidate. */
export const PROPERTIES_DECLARATION_ATTRIBUTES = [
  'data-ui-gate-properties',
  'data-ui-gate-prop-identity',
  'data-ui-gate-prop-search',
  'data-ui-gate-prop-section',
  'data-ui-gate-prop',
  'data-ui-gate-prop-changed',
  'data-ui-gate-prop-marker',
  'data-ui-gate-prop-reset',
  'data-ui-gate-prop-expression',
  'data-ui-gate-prop-fx',
  'data-ui-gate-prop-field-type',
  'data-ui-gate-prop-format-kind',
  'data-ui-gate-prop-sync-duplicate',
  'data-ui-gate-prop-format-preview',
  'data-ui-gate-prop-fill',
] as const;
