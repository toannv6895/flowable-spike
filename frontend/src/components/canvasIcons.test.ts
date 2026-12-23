import { describe, expect, it } from 'vitest';
import {
  CONTEXT_PAD_ICON_PATHS, buildSceneSnapshot, contextPadIconSvg,
} from './canvasIcons';

describe('context pad icon (F4B, thay glyph ::before)', () => {
  it('mọi hành động có svg inline 14px, không glyph text', () => {
    for (const kind of Object.keys(CONTEXT_PAD_ICON_PATHS) as
      (keyof typeof CONTEXT_PAD_ICON_PATHS)[]) {
      const svg = contextPadIconSvg(kind);
      expect(svg).toContain('<svg');
      expect(svg).toContain('width="14"');
      expect(svg).toContain(`data-icon="context-pad:${kind}"`);
      expect(svg).not.toMatch(/[→✕▭◇◉⧉]/);
    }
  });

  it('nghĩa phân biệt: connect mũi tên, delete dấu x, end vòng tâm đặc', () => {
    expect(contextPadIconSvg('connect')).toContain('M4 12 H18');
    expect(contextPadIconSvg('delete')).toContain('M6 5 L18 19');
    expect(contextPadIconSvg('appendEnd')).toContain('<circle');
    expect(contextPadIconSvg('appendGateway'))
      .not.toBe(contextPadIconSvg('appendMilestone'));
  });
});

describe('buildSceneSnapshot (LINTER-DOM-TRANSFER mục 5)', () => {
  it('nodes/edges/bounds/viewport, miễn diffGhost, giữ parent/host', () => {
    const snap = buildSceneSnapshot([
      { id: 'stage1', type: 'stage', name: 'Giai đoạn', x: 0, y: 0,
        width: 400, height: 300 },
      { id: 'task1', type: 'humanTask', name: 'Duyệt', x: 40, y: 60,
        width: 160, height: 80, parent: { id: 'stage1' } },
      { id: 'ghost', type: 'humanTask', x: 900, y: 900, width: 10,
        height: 10, diffGhost: true },
      { id: 'e1', type: 'sentry', name: '', waypoints: [{ x: 1, y: 2 }],
        source: { id: 'task1' }, target: { id: 'stage1' } },
    ], { x: -10, y: -10, width: 800, height: 600, scale: 0.5 },
    { w: 400, h: 300 }, () => 42);
    expect(snap.nodes.map((n) => n.id)).toEqual(['stage1', 'task1']);
    expect(snap.nodes[1].parentId).toBe('stage1');
    expect(snap.nodes[1].labelScrollW).toBe(42);
    expect(snap.nodes[1].labelClientW).toBe(144);
    expect(snap.edges[0].sourceId).toBe('task1');
    expect(snap.bounds).toEqual({ x: 0, y: 0, w: 400, h: 300 });
    expect(snap.viewport.scale).toBe(0.5);
    expect(snap.container).toEqual({ w: 400, h: 300 });
  });
});
