import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import {
  highlightXml, ModelingPalette, ProblemsList,
} from './modelingShared';
import { setLocale } from '../i18n';

describe('highlightXml', () => {
  it('tô tag/attr/value và escape HTML', () => {
    const html = highlightXml('<userTask id="a" name="x &amp; y"/>');
    expect(html).toContain('xml-tag');
    expect(html).toContain('xml-attr');
    expect(html).toContain('xml-value');
    expect(html).not.toContain('<userTask');
  });
  it('comment giữ nguyên dạng span', () => {
    expect(highlightXml('<!-- hi -->')).toContain('xml-comment');
  });
});

describe('filterPaletteGroups', () => {
  const groups = [
    {
      name: 'Events',
      items: [
        { type: 'startEvent', label: 'Start', glyph: '○' },
        { type: 'timerStart', label: 'Timer start', glyph: '◷' },
      ],
    },
    {
      name: 'Tasks',
      items: [{ type: 'userTask', label: 'User task', glyph: '▭' }],
    },
  ];
  it('query rỗng giữ nguyên, lọc theo label/type và bỏ nhóm rỗng', async () => {
    const { filterPaletteGroups } = await import('./modelingShared');
    expect(filterPaletteGroups(groups, '  ')).toEqual(groups);
    expect(filterPaletteGroups(groups, 'timer')).toEqual([{
      name: 'Events',
      items: [{ type: 'timerStart', label: 'Timer start', glyph: '◷' }],
    }]);
    expect(filterPaletteGroups(groups, 'usertask')[0].name).toBe('Tasks');
    expect(filterPaletteGroups(groups, 'không có')).toEqual([]);
    // Alias VI/EN: label "Milestone" trả lời cho "Mốc" và ngược lại.
    const cmmn = [{ name: 'Milestones', items: [
      { type: 'milestone', label: 'Milestone', glyph: '⚑',
        aliases: ['mốc', 'milestone'] },
    ] }];
    expect(filterPaletteGroups(cmmn, 'Mốc')[0].items[0].type)
      .toBe('milestone');
    expect(filterPaletteGroups(cmmn, 'milestone')[0].items[0].type)
      .toBe('milestone');
  });
});

describe('REG-RAWCODE: ProblemsList không lộ raw error code', () => {
  it('server problem render tiếng người theo locale, không mã/message thô', () => {
    setLocale('vi');
    const html = renderToStaticMarkup(createElement(ProblemsList, {
      local: [],
      problems: [{
        id: 'BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND',
        severity: 'error',
        message: "DMN task 'dmn1' decision service 'ghostService' "
          + 'does not exist in this tenant (HTTP 422) '
          + '550e8400-e29b-41d4-a716-446655440000',
      }],
    }));
    expect(html).not.toContain('BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND');
    expect(html).not.toContain('does not exist in this tenant');
    expect(html).not.toContain('HTTP 422');
    expect(html).not.toContain('550e8400');
    expect(html).not.toContain('<code>');
    expect(html).not.toContain('>error<');
    expect(html).toContain('Lỗi');
    expect(html).toContain('Dịch vụ quyết định');
  });

  it('unknown problem + local row: fallback tiếng người, badge locale', () => {
    setLocale('en');
    const html = renderToStaticMarkup(createElement(ProblemsList, {
      local: ['Local check line'],
      problems: [{
        id: 'SOME_NEW_ENGINE_CODE', severity: 'warning',
        message: 'Engine wording with PostgreSQL detail',
      }],
    }));
    expect(html).not.toContain('SOME_NEW_ENGINE_CODE');
    expect(html).not.toContain('PostgreSQL');
    expect(html).not.toContain('>client<');
    expect(html).not.toContain('>warning<');
    expect(html).toContain('Warning');
    setLocale('vi');
  });
});

describe('UI-army round3 editor chrome/icon', () => {
  it('menu tràn render nút ⋯ có nhãn, menu đóng mặc định', async () => {
    const { ToolbarOverflowMenu } = await import('./modelingShared');
    const html = renderToStaticMarkup(createElement(ToolbarOverflowMenu, {
      label: 'Thao tác khác',
      items: [{ key: 'minimap', label: 'Minimap', active: true,
        onClick: () => undefined }],
    }));
    expect(html).toContain('aria-label="Thao tác khác"');
    expect(html).not.toContain('role="menu"');
  });

  it('icon một nghĩa + palette không glyph Unicode/emoji', () => {
    const read = (p: string) => readFileSync(p, 'utf8');
    const bpmn = read('src/components/bpmn/BpmnEditor.tsx');
    const cmmn = read('src/components/cmmn/CmmnEditor.tsx');
    for (const src of [bpmn, cmmn]) {
      // Zoom-fit giữ ExpandOutlined; minimap/diff icon riêng.
      expect(src).toContain("label: tr('common.minimap')");
      expect(src).toContain('CompassOutlined');
      expect(src).toContain('DiffOutlined');
      expect(src).not.toMatch(/:\s*'[✉⚡✋◷△≣⬠☰▭▦]/);
    }
    // ColumnWidth chỉ còn nghĩa distribute, không còn diff.
    expect(bpmn).not.toMatch(/diffSavedVersion[\s\S]{0,200}ColumnWidth/);
    const paletteIcons = read('src/components/PaletteIcons.tsx');
    const typeIcons = paletteIcons.slice(
      paletteIcons.indexOf('TYPE_ICONS'),
      paletteIcons.indexOf('export function PaletteTypeIcon'));
    const icons = [...typeIcons.matchAll(/: (\w+Outlined),/g)]
      .map((m) => m[1]);
    expect(new Set(icons).size).toBe(icons.length);
  });

  it('FP-01 nhãn palette Form đầy đủ, title không lộ type', () => {
    const form = readFileSync('src/components/FormBuilder.tsx', 'utf8');
    expect(form).toContain(
      'title={resolveLabel(item.label, locale)}');
    expect(form).not.toContain(
      "tr('formBuilder.dragOrClickToAdd', [resolveLabel(item.label, locale), item.type])");
    const css = readFileSync('src/styles.css', 'utf8');
    const block = css.slice(css.indexOf('UI-army round3 editor'),
      css.indexOf('UI-army round4 editor'));
    expect(block).toContain(
      '.builder-palette-grid{grid-template-columns:repeat(2');
    expect(block).toContain('-webkit-line-clamp:2');
    // Chi rule nhan tile: block CSS song song chen giua round3/round4
    // co nowrap hop le o noi khac.
    const tileLabel = block.slice(
      block.indexOf('.builder-palette-tile-label'));
    expect(tileLabel.slice(0, tileLabel.indexOf('}')))
      .not.toContain('white-space:nowrap');
  });
});

describe('UI-army round4 editor shell/discoverability/glyph/panel', () => {
  const read = (p: string) => readFileSync(p, 'utf8');

  it('canvas BPMN/CMMN khong glyph Unicode, dung icon SVG chung', async () => {
    const glyphs = /[✉⚙≡☰▦▤▭▢▣⧉✋↻‖↩⚑≋⚡▷◇∥▶○✓✕⛔⚠⇄◷◎]/;
    for (const file of [
      'src/components/bpmn/diagram.ts',
      'src/components/cmmn/diagram.ts',
      'src/components/bpmn/BpmnEditor.tsx',
      'src/components/cmmn/CmmnEditor.tsx',
    ]) {
      expect(read(file), file).not.toMatch(glyphs);
    }
    expect(read('src/components/bpmn/diagram.ts'))
      .toContain("from '../canvasIcons'");
    expect(read('src/components/cmmn/diagram.ts'))
      .toContain("from '../canvasIcons'");
    const { CANVAS_ICON_PATHS } = await import('./canvasIcons');
    const kinds = Object.entries(CANVAS_ICON_PATHS);
    expect(kinds.length).toBeGreaterThanOrEqual(25);
    // Moi icon co path, khong hai icon trung toan bo path (mot nghia).
    const signatures = kinds.map(([, paths]) => paths.join('|'));
    expect(new Set(signatures).size).toBe(signatures.length);
    for (const [, paths] of kinds) {
      expect(paths.length).toBeGreaterThan(0);
      for (const d of paths) expect(d).toMatch(/^M/);
    }
    // Send khac receive, script khac multi-instance.
    expect(CANVAS_ICON_PATHS.send).not.toEqual(CANVAS_ICON_PATHS.receive);
    expect(CANVAS_ICON_PATHS.code)
      .not.toEqual(CANVAS_ICON_PATHS.multiSequential);
  });

  it('Mo phong/Chay thu co nhan ngoai menu tran BPMN+CMMN, DMN Danh gia co nhan', () => {
    const bpmn = read('src/components/bpmn/BpmnEditor.tsx');
    const cmmn = read('src/components/cmmn/CmmnEditor.tsx');
    const dmn = read('src/components/dmn/DmnEditor.tsx');
    for (const src of [bpmn, cmmn]) {
      const runBtn = src.indexOf('toolbar-run-btn');
      const overflow = src.indexOf(
        "<ToolbarOverflowMenu label={tr('work.moreActions')}");
      expect(runBtn).toBeGreaterThan(-1);
      expect(runBtn).toBeLessThan(overflow);
      // Desktop: simulate/start ngoai menu tran. BPMN mobile
      // (UI Gate 2026-12-24) co ban sao mobile-only trong menu
      // khi nut goc an o <=640px; CMMN khong co ban sao.
      if (src === bpmn) {
        expect(src).toContain("key: 'simulate'");
        expect(src).toContain('toolbar-mobile-only-item');
        expect(src).toContain('toolbar-mobile-overflow');
      } else {
        expect(src).not.toMatch(/key: '(simulate|start)', label:/);
      }
      expect(src).toContain('aria-pressed={showSim}');
      expect(src).toContain('aria-pressed={showStart}');
    }
    // F4B: nút Mô phỏng di trú raw <button> -> Btn src/ui, nhãn giữ nguyên.
    expect(bpmn).toContain("{tr('bpmn.simulate')}</Btn>");
    expect(cmmn).toContain("{tr('cmmn.simulateShort')}");
    expect(cmmn).toContain("{tr('cmmn.startShort')}");
    expect(dmn).toContain("{tr('dmn.evaluateService')}");
    expect(dmn).toContain('aria-pressed={showEvaluate}');
  });

  it('shell editor toi da 3 dai: chrome mot hang + CSS nen 3 dai', () => {
    const shell = read('src/components/DesignShell.tsx');
    // Breadcrumb inline + tablist + meta trong cung .design-model-tabs.
    const chrome = shell.slice(
      shell.indexOf('design-editor-chrome'),
      shell.indexOf('design-editor-chrome') + 4000);
    expect(chrome).toContain('design-breadcrumb-inline');
    expect(chrome).toContain('design-model-tablist');
    expect(chrome).toContain('EditorShellHeader');
    const css = read('src/styles.css');
    const block = css.slice(css.indexOf('UI-army round4 editor'));
    expect(block).toContain('.app:has(.design-editor-chrome) .topbar');
    expect(block).toContain('min-height:44px');
    expect(block).toContain('.modeling-toolbar{margin-bottom:8px}');
    expect(block).toContain('.builder-topbar');
    expect(block).toContain('.toolbar-run-btn.active');
  });

  it('panel phai BPMN khong chet: an where-used rong, tong quan quy trinh thay empty', () => {
    const bpmn = read('src/components/bpmn/BpmnEditor.tsx');
    expect(bpmn).toContain('{whereUsed.length > 0 && (');
    expect(bpmn).toContain('<BpmnOverview');
    // UI9: Mo phong/Chay thu chi o toolbar, panel trong khong lap lai.
    expect(bpmn).not.toContain('bpmn-properties-actions');
    const css = read('src/styles.css');
    const block = css.slice(css.indexOf('UI-army round4 editor'));
    expect(block).toContain('.bpmn-properties{display:flex');
    expect(block).toContain('.bpmn-properties>*{flex:none}');
  });
});

describe('ModelingPalette hook đo lường (integrator F4)', () => {
  it('data-region theo nơi gọi + data-align-item trên item', () => {
    const html = renderToStaticMarkup(createElement(ModelingPalette, {
      ariaLabel: 'Palette',
      region: 'bpmn.palette',
      dragMime: 'application/x-bpmn-node',
      groups: [{
        name: 'Tasks',
        items: [{ type: 'userTask', label: 'User task', glyph: null }],
      }],
      onAdd: () => undefined,
    }));
    expect(html).toContain('data-region="bpmn.palette"');
    expect(html).toContain('data-align-item="true"');
  });
});
