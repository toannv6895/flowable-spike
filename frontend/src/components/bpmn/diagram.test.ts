import { describe, expect, it } from 'vitest';
import { wrapLabelLines } from './diagram';
import { starterBpmnGraph } from './model';
import { bpmnGraphToXml } from './xml';

describe('wrapLabelLines (runtime-1)', () => {
  it('nhãn dài wrap trong bề rộng node, không một dòng tràn', () => {
    const label = 'Kiểm tra hồ sơ vay và đối chiếu chứng từ thu nhập '
      + 'của khách hàng trước khi chuyển phê duyệt cấp hai';
    const lines = wrapLabelLines(label, 114, 12, 3);
    expect(lines.length).toBeLessThanOrEqual(3);
    for (const line of lines) {
      expect(line.length).toBeLessThanOrEqual(18);
    }
  });

  it('nhãn rất dài ellipsis dòng cuối, từ đơn dài bị cắt', () => {
    const lines = wrapLabelLines('x'.repeat(2123), 114, 12, 3);
    expect(lines).toHaveLength(3);
    expect(lines[2].endsWith('…')).toBe(true);
  });

  it('nhãn ngắn giữ nguyên một dòng', () => {
    expect(wrapLabelLines('Kết thúc', 120, 11, 2)).toEqual(['Kết thúc']);
  });
});

describe('starterBpmnGraph (ui-4)', () => {
  it('model mới chỉ Bắt đầu → Kết thúc, sinh XML được ở locale VI', async () => {
    const graph = starterBpmnGraph();
    expect(graph.nodes.map((n) => n.type))
      .toEqual(['startEvent', 'endEvent']);
    const xml = await bpmnGraphToXml(graph, 'armyBpmnDevNew', 'New');
    expect(xml).toContain('id="armyBpmnDevNew"');
    expect(xml).not.toContain('loanDetails');
  });
});

describe('text-anchor nhãn canvas (score9 design critic)', () => {
  it('setAttribute trực tiếp, không qua svgAttr (tiny-svg nuốt text-anchor)', async () => {
    const { readFileSync } = await import('node:fs');
    for (const file of ['components/bpmn/diagram.ts', 'components/cmmn/diagram.ts']) {
      const src = readFileSync(new URL(`../../${file}`, import.meta.url), 'utf8');
      expect(src).toContain("setAttribute('text-anchor'");
      expect(src).not.toMatch(/svgAttr\(el, \{[^}]*'text-anchor'/);
    }
  });
});
