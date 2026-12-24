import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { evaluatePanelFill } from './uiGatePanelFill';

const css = readFileSync('src/styles.css', 'utf8');
const block = css.slice(css.indexOf('Panel/listview fill viewport 2026-12-24'));
const hubShell = readFileSync('src/components/hub/HubShell.tsx', 'utf8');

/** Regression: panel/listview desktop kéo hết chiều cao, không trắng đáy lệch một bên. */
describe('panel/listview fill gate', () => {
  it('seeded dương: list Vai trò dừng ở 790/900 khi nội dung phải còn dài thì bị bắt', () => {
    const findings = evaluatePanelFill([
      { selector: '.hub-rbac-list', kind: 'listview', top: 382, bottom: 790, height: 408, visible: true, contentBottom: 1500, scrollable: true },
      { selector: '.hub-sidebar', kind: 'panel', top: 72, bottom: 700, height: 628, visible: true, contentBottom: 1500, scrollable: true },
    ], 900);
    expect(findings.map((f) => f.rule)).toContain('panel-fill-viewport');
    expect(findings).toHaveLength(2);
  });

  it('seeded âm: panel/listview chạm gần đáy viewport thì qua', () => {
    const findings = evaluatePanelFill([
      { selector: '.hub-rbac-list', kind: 'listview', top: 382, bottom: 1186, height: 804, visible: true, contentBottom: 1500, scrollable: true },
      { selector: '.hub-sidebar', kind: 'panel', top: 72, bottom: 884, height: 812, visible: true, contentBottom: 1500, scrollable: true },
    ], 900);
    expect(findings).toHaveLength(0);
  });

  it('seeded âm: trang ngắn, nội dung không kéo dài thì panel ngắn không bị bắt oan', () => {
    const findings = evaluatePanelFill([
      { selector: '.hub-list', kind: 'listview', top: 160, bottom: 420, height: 260, visible: true, contentBottom: 440, scrollable: false },
    ], 900);
    expect(findings).toHaveLength(0);
  });

  it('seeded dương: đáy hai cột cùng hàng lệch nhau khi cột cao chạm đáy', () => {
    const findings = evaluatePanelFill([
      { selector: '.inspect-side', kind: 'panel', top: 72, bottom: 700, height: 628, visible: true, contentBottom: 884, scrollable: true },
      { selector: '.work-listcol', kind: 'listview', top: 72, bottom: 884, height: 812, visible: true, contentBottom: 884, scrollable: true },
    ], 900);
    expect(findings.map((f) => f.rule)).toContain('panel-bottom-asymmetry');
  });

  it('CSS shell desktop: sidebar/listview cao theo viewport, cuộn nội bộ', () => {
    expect(block).toContain('.hub-sidebar{position:sticky;top:72px;height:calc(100dvh - 88px)');
    expect(block).toContain('.hub-rbac-list{height:calc(100dvh - 96px);max-height:calc(100dvh - 96px)');
    expect(block).toContain('.hub-panel:has(.hub-rbac-pending) .hub-rbac-list{height:calc(100dvh - 96px)');
    expect(block).toContain('.work-listcol{position:sticky;top:72px;height:calc(100dvh - 88px)');
    expect(block).toContain('.inspect-side{position:sticky;top:72px;height:calc(100dvh - 88px)');
    expect(block).toContain('.design-model-scroll{height:calc(100dvh - 220px)');
  });

  it('HubShell không còn alignSelf start chặn kéo hết chiều cao', () => {
    expect(hubShell).not.toContain("alignSelf: 'start'");
  });
});
