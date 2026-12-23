import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import {
  CanonicalIcon, DOMAIN_ICON_CROSSWALK, ICON_ALIASES,
  ICON_REGISTRY_DATA, dataIconFor, iconFor,
  type CanonicalAction,
} from './index';

// F3 icon registry: khoá (action × context), phân biệt nghĩa bắt buộc
// của design §5.1, dữ liệu thuần cho linter khớp bảng render.
describe('F3 icon registry (action × context)', () => {
  it('phân biệt import/export với upload/download', () => {
    const names = (['import', 'export', 'upload', 'download'] as const)
      .map((a) => iconFor(a).antd);
    expect(names).toEqual([
      'ImportOutlined', 'ExportOutlined',
      'UploadOutlined', 'DownloadOutlined',
    ]);
    expect(new Set(names).size).toBe(4);
  });

  it('sync khác refresh, close khác x, check status khác phê duyệt', () => {
    expect(iconFor('refresh').antd).toBe('ReloadOutlined');
    expect(iconFor('sync').antd).toBe('SyncOutlined');
    expect(iconFor('close').antd).toBe('CloseOutlined');
    expect(iconFor('x', 'primary').antd).toBe('CloseCircleOutlined');
    expect(iconFor('check', 'primary').antd).toBe('CheckOutlined');
    expect(iconFor('check', 'status').antd).toBe('CheckCircleOutlined');
    expect(iconFor('x', 'status').antd).toBe('CloseCircleOutlined');
  });

  it('cùng hành động cùng icon xuyên context utility/primary/inline', () => {
    for (const action of ['upload', 'download', 'trash', 'edit',
      'filter', 'search', 'gear', 'plus'] as CanonicalAction[]) {
      expect(iconFor(action, 'primary').antd)
        .toBe(iconFor(action, 'utility').antd);
    }
  });

  it('filled/outline là trạng thái toggle, không phải hai hành động', () => {
    expect(iconFor('star', 'selected').antd).toBe('StarFilled');
    expect(iconFor('star', 'unselected').antd).toBe('StarOutlined');
    expect(iconFor('pin', 'selected').antd).toBe('PushpinFilled');
    expect(iconFor('pin', 'unselected').antd).toBe('PushpinOutlined');
  });

  it('cây dùng caret, pager/breadcrumb dùng chevron — không trộn', () => {
    expect(iconFor('expand', 'navigation').antd).toBe('CaretRightOutlined');
    expect(iconFor('compress', 'navigation').antd).toBe('CaretDownOutlined');
    expect(iconFor('chevronLeft', 'navigation').antd).toBe('LeftOutlined');
    expect(iconFor('chevronRight', 'navigation').antd).toBe('RightOutlined');
  });

  it('data-icon chuẩn: utility trần, context khác có hậu tố', () => {
    expect(dataIconFor('refresh')).toBe('refresh');
    expect(dataIconFor('check', 'status')).toBe('check:status');
    const html = renderToStaticMarkup(createElement(CanonicalIcon, {
      action: 'upload',
    }));
    expect(html).toContain('data-icon="upload"');
    expect(html).toContain('aria-hidden="true"');
    expect(html).toContain('<svg');
    expect(html).not.toContain('‹');
  });

  it('dữ liệu thuần cho linter khớp iconFor từng khoá', () => {
    for (const [key, antd] of Object.entries(ICON_REGISTRY_DATA)) {
      const [action, context] = key.split(':') as [
        CanonicalAction, Parameters<typeof iconFor>[1]];
      expect(iconFor(action, context).antd).toBe(antd);
    }
    expect(ICON_REGISTRY_DATA['import']).toBe('ImportOutlined');
    expect(ICON_REGISTRY_DATA['check:status']).toBe('CheckCircleOutlined');
  });

  it('alias cấm ghi rõ sai nghĩa đã chốt (Plus upload, Form import…)', () => {
    const forbidden = ICON_ALIASES.filter((a) => a.kind === 'forbidden')
      .map((a) => a.from).join(' ');
    expect(forbidden).toContain('PlusOutlined');
    expect(forbidden).toContain('FormOutlined');
    expect(forbidden).toContain('SyncOutlined');
    expect(forbidden).toContain('glyph');
    for (const alias of ICON_ALIASES) {
      expect(alias.reason.length).toBeGreaterThan(10);
    }
  });

  it('đối chiếu miền: cặp thiếu ghi null + lý do, không ép alias', () => {
    expect(DOMAIN_ICON_CROSSWALK.length).toBeGreaterThan(25);
    for (const pair of DOMAIN_ICON_CROSSWALK) {
      expect(pair.note.length).toBeGreaterThan(5);
    }
    const decision = DOMAIN_ICON_CROSSWALK
      .find((p) => p.domain === 'cmmn.decisionTask');
    expect(decision?.palette).toBe('FormOutlined');
    expect(decision?.canvas).toBe('table');
  });
});
