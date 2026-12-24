import { describe, expect, it } from 'vitest';
import { collectPayload } from './antdAdapter';
import { createComponent, PALETTE } from './builder';
import { normalizeFormDefinition } from './normalize';
import {
  a11yDocumentAttrs, appendChatMessage, filterGalleryItems, funnelRows,
  galleryKindOf, galleryKindsPresent, gaugeFraction, heatmapCells,
  initialsOf, lightboxStep, miniChartPoints, normalizeA11yPrefs,
  normalizeChatMessages, orgTree, parseMentions, sparklinePolyline,
  stepFontScale, validateChatValue,
} from './p1Viz';
import { FormComponent } from './schema';

describe('p1Viz miniChart', () => {
  const component: FormComponent = {
    id: 'c1', type: 'miniChart', label: 'SLA',
    miniChart: {
      kind: 'gauge', min: 0, max: 100,
      points: [{ label: { vi: 'Đạt', en: 'Met' }, value: 72 }],
    },
  };
  it('điểm tĩnh + biến tham chiếu thắng, dữ liệu xấu bị loại', () => {
    expect(miniChartPoints(component, undefined, 'vi'))
      .toEqual([{ label: 'Đạt', value: 72 }]);
    expect(miniChartPoints(component, [3, 'x', 5], 'vi'))
      .toEqual([{ label: '1', value: 3 }, { label: '3', value: 5 }]);
    expect(miniChartPoints(component, 40, 'en'))
      .toEqual([{ label: '', value: 40 }]);
  });
  it('gauge kẹp, sparkline/heatmap/funnel đúng thang', () => {
    expect(gaugeFraction(150, 0, 100)).toBe(1);
    expect(gaugeFraction(-5, 0, 100)).toBe(0);
    expect(gaugeFraction(25, 0, 100)).toBe(0.25);
    const points = [
      { label: 'A', value: 100 }, { label: 'B', value: 50 },
      { label: 'C', value: 0 },
    ];
    expect(sparklinePolyline(points, 106, 56).split(' ')).toHaveLength(3);
    expect(heatmapCells(points).map((cell) => cell.intensity))
      .toEqual([1, 0.5, 0]);
    const funnel = funnelRows(points);
    expect(funnel.map((row) => row.widthPercent)).toEqual([100, 50, 4]);
    expect(funnel.map((row) => row.conversionPercent))
      .toEqual([100, 50, 0]);
  });
});

describe('p1Viz orgChart', () => {
  it('cây từ nodes phẳng: mồ côi lên gốc, vòng bị cắt, trùng id bỏ', () => {
    const tree = orgTree([
      { id: 'ceo', name: 'Giám đốc' },
      { id: 'a', name: 'A', parentId: 'ceo' },
      { id: 'b', name: 'B', parentId: 'a' },
      { id: 'orphan', name: 'O', parentId: 'missing' },
      { id: 'a', name: 'A trùng', parentId: 'ceo' },
      { id: 'x', name: 'X', parentId: 'y' },
      { id: 'y', name: 'Y', parentId: 'x' },
    ]);
    const flat: string[] = [];
    const walk = (nodes: typeof tree) => nodes.forEach((entry) => {
      flat.push(`${entry.node.id}@${entry.depth}`);
      walk(entry.children);
    });
    walk(tree);
    expect(flat).toContain('ceo@0');
    expect(flat).toContain('b@2');
    expect(flat).toContain('orphan@0');
    expect(new Set(flat.map((item) => item.split('@')[0])).size)
      .toBe(flat.length);
    expect(flat).toHaveLength(6);
  });
  it('initials avatar', () => {
    expect(initialsOf('Nguyễn Văn An')).toBe('NA');
    expect(initialsOf('An')).toBe('A');
    expect(initialsOf('  ')).toBe('?');
  });
});

describe('p1Viz chatThread', () => {
  const participants = [
    { id: 'u1', name: { vi: 'An', en: 'An' } },
    { id: 'u2', name: { vi: 'Bình', en: 'Binh' } },
  ];
  const message = {
    id: 'm1', authorId: 'u1', text: 'Chào @Bình',
    at: '2026-12-24T10:00:00.000Z', mentions: ['u2'],
  };
  it('normalize loại mục xấu/trùng, validate fail-closed', () => {
    expect(normalizeChatMessages([message, message, { id: 'x' }, 'no']))
      .toHaveLength(1);
    expect(validateChatValue([message], { participants })).toBeNull();
    expect(validateChatValue('text', {})).toBe('shape');
    expect(validateChatValue([{ ...message, mentions: ['ghost'] }],
      { participants })).toBe('mention');
    expect(validateChatValue([message], { maxLength: 3 })).toBe('tooLong');
    expect(validateChatValue([message], { maxMessages: 0 })).toBeNull();
  });
  it('mention theo tên hiển thị + append cắt trần', () => {
    expect(parseMentions('Chào @Bình và @An', participants, 'vi'))
      .toEqual(expect.arrayContaining(['u1', 'u2']));
    const next = appendChatMessage([message], {
      ...message, id: 'm2', text: 'Tiếp',
    }, { maxMessages: 1 });
    expect(next.map((item) => item.id)).toEqual(['m2']);
  });
});

describe('p1Viz a11y + gallery', () => {
  it('prefs chuẩn hoá, bước cỡ chữ, attrs document', () => {
    expect(normalizeA11yPrefs({ fontScale: 999, contrast: true }))
      .toEqual({
        fontScale: 100, contrast: true, reducedMotion: false,
        focusHighlight: false,
      });
    expect(stepFontScale(100, 1)).toBe(110);
    expect(stepFontScale(125, 1)).toBe(125);
    expect(stepFontScale(90, -1)).toBe(90);
    expect(a11yDocumentAttrs({
      fontScale: 110, contrast: true, reducedMotion: false,
      focusHighlight: true,
    })).toEqual({
      'data-a11y-font-scale': '110', 'data-a11y-contrast': 'high',
      'data-a11y-motion': null, 'data-a11y-focus': 'strong',
    });
  });
  it('lọc gallery theo loại + từ khoá, lightbox vòng', () => {
    const items = [
      { name: 'hop-dong.pdf', contentType: 'application/pdf' },
      { name: 'anh.png', contentType: 'image/png' },
      { name: 'ghi-chu.txt', contentType: 'text/plain' },
    ];
    expect(galleryKindOf('x.JPG', undefined)).toBe('image');
    expect(galleryKindsPresent(items)).toEqual(['image', 'pdf', 'file']);
    expect(filterGalleryItems(items, 'hop', 'all', (item) => item.name))
      .toHaveLength(1);
    expect(filterGalleryItems(items, '', 'pdf', (item) => item.name))
      .toHaveLength(1);
    expect(lightboxStep(2, 3, 1)).toBe(0);
    expect(lightboxStep(0, 3, -1)).toBe(2);
    expect(lightboxStep(0, 0, 1)).toBe(-1);
  });
});

describe('p1Viz palette/payload/normalize', () => {
  it('4 type mới trong palette, mặc định tạo được, display không payload', () => {
    for (const type of ['miniChart', 'orgChart', 'chatThread',
      'a11yToolbar'] as const) {
      expect(PALETTE.some((item) => item.type === type)).toBe(true);
    }
    const mini = createComponent('miniChart', []);
    const org = createComponent('orgChart', []);
    const chat = createComponent('chatThread', []);
    const a11y = createComponent('a11yToolbar', []);
    expect(mini.variable).toBeUndefined();
    expect(org.orgChart?.nodes?.length).toBeGreaterThan(1);
    expect(chat.variable).toBe('messages');
    expect(a11y.variable).toBeUndefined();
    const payload = collectPayload({
      key: 'f', name: 'F', outcomes: [],
      components: [mini, org, chat, a11y],
    }, { messages: [], miniChart: 1 });
    expect(payload).toEqual({ messages: [] });
  });
  it('normalize round-trip giữ cấu hình cụm C + documentGallery', () => {
    const components = [
      createComponent('miniChart', []),
      createComponent('orgChart', []),
      createComponent('chatThread', []),
      createComponent('a11yToolbar', []),
      {
        ...createComponent('documentGallery', []),
        documentGallery: {
          layout: 'grid' as const, filterByType: true, search: true,
          lightbox: true, pageSize: 12,
        },
      },
    ];
    const roundTripped = normalizeFormDefinition(JSON.parse(JSON.stringify({
      key: 'p1c', name: 'P1C', components, outcomes: [],
    })));
    expect(roundTripped?.components).toEqual(components);
  });
});
