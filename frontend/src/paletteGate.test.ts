import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { computeFitView } from './components/bpmn/diagram';

const read = (p: string) => readFileSync(p, 'utf8');

/** UI9B palette desktop Form/Page/BPMN 2026-12-24. */
describe('UI9B palette desktop', () => {
  it('Form/Page: bo pill cuon, nhan ngan, mo san 2 nhom', () => {
    const form = read('src/components/FormBuilder.tsx');
    expect(form).toContain('<ScrollCue chip={false} className="builder-palette"');
    expect(form).toContain('<ScrollCue chip={false} className="builder-properties"');
    expect(form).toContain('{shortPaletteLabel(item, locale)}');
    expect(form).toContain("['input', 'choice']");
    expect(form).toContain("['data']");
    const css = read('src/styles.css');
    const block = css.slice(css.indexOf('UI9B palette desktop'));
    expect(block).toContain(
      '.builder-palette-grid{grid-template-columns:repeat(3,minmax(0,1fr))');
    expect(block).toContain('.builder-palette-tile{height:52px;min-height:52px}');
  });

  it('BPMN: su kien tach 3 nhom thu gon, mo san Cong viec', () => {
    const bpmn = read('src/components/bpmn/BpmnEditor.tsx');
    expect(bpmn).toContain('defaultOpen={[0]}');
    expect(bpmn).toContain("tr('bpmn.paletteStartEvents')");
    expect(bpmn).toContain("tr('bpmn.paletteEndEvents')");
    expect(bpmn).toContain("tr('bpmn.paletteWaitEvents')");
    const shared = read('src/components/modelingShared.tsx');
    expect(shared).toContain('defaultOpen = [0, 1]');
    const css = read('src/styles.css');
    const block = css.slice(css.indexOf('UI9B palette desktop'));
    expect(block).toContain('.bpmn-palette-item{min-height:32px;height:32px');
    expect(block).toContain(
      '.bpmn-layout{grid-template-columns:204px minmax(0,1fr) 248px');
  });

  it('fit ban dau desktop giu san scale 0,75 cho nhan doc duoc', () => {
    const view = computeFitView({
      width: 880, height: 720, minX: 0, minY: 0,
      maxX: 1600, maxY: 300, minScale: 0.75,
    });
    expect(view.scale).toBe(0.75);
    expect(view.clipped).toBe(true);
    expect(view.x).toBeLessThanOrEqual(0);
    const fitAll = computeFitView({
      width: 880, height: 720, minX: 0, minY: 0, maxX: 1600, maxY: 300,
    });
    expect(fitAll.clipped).toBe(false);
    expect(fitAll.scale).toBeLessThan(0.75);
  });
});
