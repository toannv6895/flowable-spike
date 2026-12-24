import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

const read = (path: string) => readFileSync(path, 'utf8');
const css = read('src/styles.css');
const block = css.slice(css.indexOf('UI9 Design/Editor/Builder'));
const shell = read('src/components/DesignShell.tsx');
const messages = read('src/i18n/messages.ts');
const vi = messages.slice(0, messages.indexOf("'design.noDefinitionYet': \"No service"));

/** UI9 Design/Editor/Builder desktop 2026-12-24. */
describe('UI9 Design gate fix', () => {
  it('service trong la empty state co CTA, khong banner loi/key tho', () => {
    expect(shell).toContain("e instanceof ApiError && e.status === 404");
    expect(shell).toContain("tr('design.createDefinition')");
    expect(shell).not.toContain('<code>{model.refKey}');
  });

  it('permission: khong quyen thi khong CTA tao workspace', () => {
    expect(shell).toContain('const canDesign');
    expect(shell).toContain("tr('design.noDesignPermission')");
  });

  it('trang thai mo hinh kem chu, CtrlK mot dong', () => {
    expect(read('src/components/ModelExplorer.tsx'))
      .toContain('status-with-label');
    expect(block).toContain('.quick-search-item{display:grid');
    expect(block).toContain('text-overflow:ellipsis');
  });

  it('mac dinh mau khong lo ra san pham', () => {
    const logic = read('src/components/eventregistry/logic.ts');
    expect(logic).not.toContain("eventKey: 'loanApproved'");
    expect(logic).not.toContain("key: 'newEvent'");
    expect(read('src/components/MasterDataPanel.tsx'))
      .not.toContain('loanTerms');
  });

  it('thuat ngu VI con lai', () => {
    for (const s of [
      "'design.importOpenAPI': \"Nhập OpenAPI\"",
      "'design.notDeployed': \"Chưa triển khai\"",
      "'common.decision': \"Quyết định\"",
      "'eventRegistry.events': \"Sự kiện\"",
      "'dataObject.createInstance': \"Tạo bản ghi\"",
    ]) expect(vi).toContain(s);
  });
});
