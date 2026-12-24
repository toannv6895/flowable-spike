import { describe, expect, it } from 'vitest';
import {
  BPMN_FIT_MIN_SCALE, bpmnContextPadLabels,
  computeFitView, contextPadPlacement, taskLabelBox, wrapLabelLines,
} from './diagram';
import { setLocale } from '../../i18n';
import { nodeSize, starterBpmnGraph } from './model';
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

describe('marker/icon không đè nhãn task (baseline round2)', () => {
  it('hộp nhãn gần trọn bề rộng node, marker đáy tối đa 2 dòng', () => {
    // UI9C: bỏ gutter icon 30px (icon chỉ ở góc trên-trái, khối nhãn
    // căn giữa dọc) — hộp 130px chứa nhãn 106px thay vì 96px.
    const box = taskLabelBox(130, 80, false);
    expect(box.maxWidth).toBe(106);
    expect(box.maxLines).toBe(3);
    expect(taskLabelBox(170, 88, false).maxLines).toBe(4);
    const marked = taskLabelBox(130, 80, true);
    expect(marked.maxLines).toBe(2);
    expect(marked.cy).toBeLessThan(40);
    // Đáy nhãn 2 dòng (cy+7 baseline + descender) trên hàng marker h-20.
    expect(marked.cy + 7 + 4).toBeLessThan(80 - 20);
  });
});

describe('fit-to-view trọn sơ đồ (UI Gate mobile 2026-12-24)', () => {
  it('mobile graph many: fit trọn bounds, không clipped, căn giữa', () => {
    const view = computeFitView({
      width: 320, height: 524, minX: 80, minY: 160, maxX: 816, maxY: 276,
    });
    expect(view.clipped).toBe(false);
    expect(view.scale).toBeLessThan(0.75);
    expect(view.scale).toBeGreaterThan(BPMN_FIT_MIN_SCALE);
    // Toàn bộ bounds nằm trong viewbox.
    expect(view.x).toBeLessThanOrEqual(80);
    expect(view.x + view.width).toBeGreaterThanOrEqual(816);
    expect(view.y).toBeLessThanOrEqual(160);
    expect(view.y + view.height).toBeGreaterThanOrEqual(276);
  });

  it('graph cực rộng: sàn tuyệt đối, clipped, neo đầu graph', () => {
    const view = computeFitView({
      width: 320, height: 400, minX: 0, minY: 0, maxX: 4000, maxY: 180,
    });
    expect(view.scale).toBe(BPMN_FIT_MIN_SCALE);
    expect(view.clipped).toBe(true);
    expect(view.x).toBeCloseTo(-24 / BPMN_FIT_MIN_SCALE);
  });

  it('desktop graph vừa: không clipped, căn giữa', () => {
    const view = computeFitView({
      width: 900, height: 520, minX: 0, minY: 0, maxX: 820, maxY: 180,
    });
    expect(view.clipped).toBe(false);
    expect(view.scale).toBeGreaterThan(0.75);
    expect(view.x + view.width / 2).toBeCloseTo(410);
  });
});

describe('context pad không che node + nhãn VI', () => {
  it('pad trên node, kẹp mép trái canvas', () => {
    const placed = contextPadPlacement({
      anchorLeft: 300, anchorTop: 200, padWidth: 330, padHeight: 56,
      nodeHeightPx: 80, containerWidth: 800, containerHeight: 500,
    });
    expect(placed.below).toBe(false);
    expect(placed.top + 56).toBe(200 - 8);
    expect(placed.left).toBe(4);
  });

  it('thiếu chỗ phía trên thì xuống dưới node + nhãn dưới', () => {
    const placed = contextPadPlacement({
      anchorLeft: 400, anchorTop: 40, padWidth: 330, padHeight: 56,
      nodeHeightPx: 38, labelBelowPx: 35,
      containerWidth: 800, containerHeight: 500,
    });
    expect(placed.below).toBe(true);
    expect(placed.top).toBe(40 + 38 + 35 + 8);
  });

  it('VI: Việc / Cổng rẽ nhánh; EN giữ Task / Gateway', () => {
    try {
      setLocale('vi');
      expect(bpmnContextPadLabels()).toEqual({
        task: 'Việc', gateway: 'Cổng rẽ nhánh',
        taskTitle: 'Thêm việc nối tiếp',
        gatewayTitle: 'Thêm cổng rẽ nhánh nối tiếp',
      });
      setLocale('en');
      const en = bpmnContextPadLabels();
      expect(en.task).toBe('Task');
      expect(en.gateway).toBe('Gateway');
    } finally {
      setLocale('vi');
    }
  });
});

describe('mobile panel/minimap trong viewport (BpmnEditor local CSS)', () => {
  it('mobile ẩn minimap che canvas, panel chọn node là bottom sheet', async () => {
    const { readFileSync } = await import('node:fs');
    const editor = readFileSync(
      new URL('./BpmnEditor.tsx', import.meta.url), 'utf8');
    expect(editor).toContain('.bpmn-editor .bpmn-canvas-wrap .bpmn-minimap{display:none}');
    expect(editor).toContain(
      '.bpmn-editor .bpmn-properties-selected{position:fixed');
    expect(editor).toContain('max-height:42dvh');
    // Tab ẩn (active=false) không được hiện sheet đè tab khác.
    expect(editor).toContain('active && selection');
    // Pad frame đầu đã trên node, không transform -36px đè node.
    expect(editor).toContain(
      'transform:translate(calc(-100% - 4px),calc(-100% - 8px))');
    const diagram = readFileSync(
      new URL('./diagram.ts', import.meta.url), 'utf8');
    expect(diagram).not.toContain("tr('bpmn.contextTask')");
    expect(diagram).toContain('contextPadPlacement({');
    expect(diagram).toContain("container.dataset.fitClipped");
  });
});

describe('nodeSize theo nhãn dài (UI9C)', () => {
  const task = (label: string, w?: number, h?: number) => ({
    id: 't', type: 'userTask' as const, label, x: 0, y: 0, w, h,
    props: {},
  });
  it('nhãn ngắn giữ kích thước mặc định', () => {
    expect(nodeSize(task('Phê duyệt'))).toEqual({ w: 130, h: 80 });
  });
  it('nhãn dài tự rộng/cao để wrap trọn, không cắt ellipsis', () => {
    const label = 'Bước 1: Thẩm định, đối chiếu ngân sách & phê duyệt '
      + 'cấp 1 — phòng ban liên quan xác nhận trong 8 giờ làm việc';
    const size = nodeSize(task(label));
    expect(size.w).toBeGreaterThan(130);
    expect(size.h).toBeGreaterThanOrEqual(88);
    const box = taskLabelBox(size.w, size.h, false);
    const lines = wrapLabelLines(label, box.maxWidth, 12, box.maxLines);
    expect(lines.join(' ')).toBe(label);
  });
  it('kích thước khai tường minh là sàn, loại khác không giãn', () => {
    expect(nodeSize(task('Ngắn', 170, 88))).toEqual({ w: 170, h: 88 });
    expect(nodeSize({
      id: 'g', type: 'exclusiveGateway' as const,
      label: 'Cổng rẽ nhánh với nhãn rất dài không giãn hộp',
      x: 0, y: 0, props: {},
    })).toEqual({ w: 50, h: 50 });
  });
});
