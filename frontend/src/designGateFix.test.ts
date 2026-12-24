import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

const read = (path: string) => readFileSync(path, 'utf8');
const css = read('src/styles.css');
const block = css.slice(css.indexOf('UI Gate desktop Design 2026-12-24'));
const messages = read('src/i18n/messages.ts');
// Block VI nam truoc block EN trong messages.ts.
const vi = messages.slice(0, messages.indexOf("'cmmn.diagram': \"Diagram\""));

/** UI Gate desktop Design/editor/builder 2026-12-24. */
describe('UI Gate desktop Design fix', () => {
  it('the scope/home khong cat icon khi ten dai', () => {
    expect(block).toContain('.design-home-tile{height:auto;min-height:88px');
    expect(block).toContain('-webkit-line-clamp:2');
  });

  it('tile palette Form/Page mot chieu cao', () => {
    // UI9B palette desktop: tile gon 52px luoi 3 cot thay 76px/2 cot.
    expect(block).toContain(
      '.builder-palette-tile{height:52px;min-height:52px}');
  });

  it('toolbar editor/builder mot thang control', () => {
    expect(block).toContain(
      '.modeling-toolbar .ant-btn-sm,.builder-topbar .ant-btn-sm'
      + '{height:var(--ds-control-h)');
    expect(block).toContain('.modeling-toolbar .ant-segmented');
  });

  it('thuat ngu VI CMMN/DMN/Data/Event/Channel khong con grey-zone', () => {
    for (const s of [
      "'cmmn.lifecycle': \"Vòng đời\"",
      "'cmmn.diagram': \"Sơ đồ\"",
      "'cmmn.addFirstStage': \"Thêm giai đoạn đầu tiên\"",
      "'dmn.addDecision': \"Thêm quyết định\"",
      "'dmn.hitPolicy': \"Chính sách khớp\"",
      "'common.addRule': \"Thêm dòng luật\"",
      "'dataObject.dataObjects': \"Đối tượng dữ liệu\"",
      "'dataDictionary.dictionaries': \"Từ điển dữ liệu\"",
      "'eventRegistry.eventAmpChannel': \"Sự kiện & Kênh\"",
      "'eventRegistry.channels': \"Kênh\"",
      "'eventRegistry.runtime': \"Vận hành\"",
    ]) expect(vi).toContain(s);
  });
});
