import { describe, expect, it } from 'vitest';
import {
  evaluatePropertiesPanel,
  type PropertiesPanelCandidate,
} from './uiGateProperties';

const cleanPanel = (): PropertiesPanelCandidate => ({
  selector: '.rd-properties',
  visible: true,
  hasObjectIdentity: true,
  hasBreadcrumb: true,
  hasSearch: true,
  hasFormatPreview: true,
  declaredFill: true,
  sections: [
    { id: 'data', title: 'Dữ liệu', visible: true, visibleRows: 2 },
    {
      id: 'value-format', title: 'Định dạng', visible: true,
      visibleRows: 1, hasSectionReset: true,
    },
    { id: 'layout', title: 'Bố cục', visible: true, visibleRows: 2 },
  ],
  properties: [
    {
      id: 'data.field', sectionId: 'data', visible: true,
      expression: true, hasFxMarker: true,
      label: { x: 12, width: 88 }, control: { x: 108, height: 28 },
    },
    {
      id: 'value-format.kind', sectionId: 'value-format', visible: true,
      fieldType: 'currency', formatKind: 'currency',
      changed: true, hasChangedMarker: true, hasReset: true,
      label: { x: 12, width: 88 }, control: { x: 108, height: 28 },
    },
    {
      id: 'layout.width', sectionId: 'layout', visible: true,
      label: { x: 12, width: 88 }, control: { x: 108, height: 28 },
    },
  ],
  iconButtons: [
    { selector: '.fx-btn', ariaLabel: 'Biểu thức', tooltip: 'Biểu thức' },
  ],
});

const rules = (panel: PropertiesPanelCandidate) =>
  evaluatePropertiesPanel(panel).map((f) => f.rule);

describe('UI Gate properties panel rules', () => {
  it('clean fixture: không finding (FP 0)', () => {
    expect(evaluatePropertiesPanel(cleanPanel())).toEqual([]);
  });

  it('thiếu định danh đối tượng', () => {
    const panel = cleanPanel();
    panel.hasObjectIdentity = false;
    expect(rules(panel)).toContain('properties-object-identity');
  });

  it('section ngoài taxonomy / sai thứ tự / trùng', () => {
    const panel = cleanPanel();
    panel.sections = [
      { id: 'layout', title: 'Bố cục', visible: true, visibleRows: 1 },
      { id: 'data', title: 'Dữ liệu', visible: true, visibleRows: 1 },
      { id: 'data', title: 'Dữ liệu', visible: true, visibleRows: 1 },
      { id: 'summary', title: 'Tóm tắt', visible: true, visibleRows: 1 },
    ];
    const found = rules(panel)
      .filter((r) => r === 'properties-section-taxonomy');
    expect(found.length).toBeGreaterThanOrEqual(3);
  });

  it('panel dài không search', () => {
    const panel = cleanPanel();
    panel.hasSearch = false;
    panel.properties = Array.from({ length: 30 }, (_, i) => ({
      id: `layout.p${i}`, sectionId: 'layout', visible: true,
    }));
    expect(rules(panel)).toContain('properties-search-when-long');
  });

  it('đã đổi thiếu marker/reset; section thiếu reset', () => {
    const panel = cleanPanel();
    panel.properties[1].hasChangedMarker = false;
    panel.properties[1].hasReset = false;
    panel.sections[1].hasSectionReset = false;
    const found = rules(panel)
      .filter((r) => r === 'properties-changed-marker-reset');
    expect(found).toHaveLength(2);
  });

  it('biểu thức thiếu marker fx', () => {
    const panel = cleanPanel();
    panel.properties[0].hasFxMarker = false;
    expect(rules(panel)).toContain('properties-expression-marker');
  });

  it('định dạng không theo kiểu dữ liệu', () => {
    const panel = cleanPanel();
    panel.properties[1].formatKind = 'date';
    expect(rules(panel)).toContain('properties-type-driven-format');
  });

  it('lưới label/control lệch', () => {
    const panel = cleanPanel();
    panel.properties[2].label = { x: 20, width: 70 };
    panel.properties[2].control = { x: 96, height: 32 };
    expect(rules(panel)).toContain('properties-label-control-grid');
  });

  it('heading mồ côi đáy vùng cuộn', () => {
    const panel = cleanPanel();
    panel.sections.push({
      id: 'advanced', title: 'Nâng cao', visible: true,
      visibleRows: 0, headingVisible: true, spaceBelowHeadingPx: 20,
    });
    expect(rules(panel)).toContain('properties-orphan-heading');
  });

  it('trùng control cùng thuộc tính; khai báo sync thì miễn', () => {
    const panel = cleanPanel();
    panel.properties.push({ ...panel.properties[2] });
    expect(rules(panel)).toContain('properties-duplicate-control');
    panel.properties = panel.properties.map((p) => (
      p.id === 'layout.width' ? { ...p, declaredSyncDuplicate: true } : p
    ));
    expect(rules(panel)).not.toContain('properties-duplicate-control');
  });

  it('trống đáy panel không khai báo fill', () => {
    const panel = cleanPanel();
    panel.declaredFill = false;
    panel.lastRowBottom = 400;
    panel.panelContentBottom = 860;
    expect(rules(panel)).toContain('properties-bottom-void');
  });

  it('nút icon thiếu aria-label/tooltip', () => {
    const panel = cleanPanel();
    panel.iconButtons = [{ selector: '.reset-btn' }];
    expect(rules(panel)).toContain('properties-icon-affordance');
  });

  it('định dạng thiếu xem trước mẫu', () => {
    const panel = cleanPanel();
    panel.hasFormatPreview = false;
    expect(rules(panel)).toContain('properties-format-preview');
  });

  it('panel ẩn: không xét', () => {
    const panel = cleanPanel();
    panel.visible = false;
    panel.hasObjectIdentity = false;
    expect(evaluatePropertiesPanel(panel)).toEqual([]);
  });
});
