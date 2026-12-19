// Logic thuần Inspect: quyền, parse giá trị biến, layout diagram
// khi model không có DI. Test ở logic.test.ts.

import type { InspectDiagramElement } from './api';

export function canAccessInspect(groups: string): boolean {
  const set = new Set(groups.split(',').map((g) => g.trim()).filter(Boolean));
  return set.has('access-inspect') || set.has('access-design')
    || set.has('admin');
}

/** Parse text người dùng nhập thành JSON nếu được, không thì string. */
export function parseVariableValue(text: string): unknown {
  const trimmed = text.trim();
  if (trimmed === '') return '';
  try {
    return JSON.parse(trimmed) as unknown;
  } catch {
    return text;
  }
}

export function formatValue(value: unknown): string {
  if (value === null || value === undefined) return '—';
  if (typeof value === 'string') return value;
  return JSON.stringify(value);
}

export interface PlacedElement extends InspectDiagramElement {
  px: number;
  py: number;
  pw: number;
  ph: number;
}

/**
 * Dùng DI thật khi có; thiếu DI thì xếp lưới theo thứ tự model.
 * Toạ độ chuẩn hoá về gốc 0 để SVG vừa khung.
 */
export function layoutDiagram(
  elements: InspectDiagramElement[],
): { placed: PlacedElement[]; width: number; height: number } {
  const withDi = elements.filter((e) => e.x != null && e.y != null);
  if (withDi.length >= Math.max(1, elements.length / 2)) {
    const minX = Math.min(...withDi.map((e) => e.x ?? 0));
    const minY = Math.min(...withDi.map((e) => e.y ?? 0));
    const placed = elements.map((e, index) => ({
      ...e,
      px: (e.x ?? minX + index * 170) - minX + 8,
      py: (e.y ?? minY) - minY + 8,
      pw: e.width ?? 150,
      ph: e.height ?? 56,
    }));
    return {
      placed,
      width: Math.max(...placed.map((e) => e.px + e.pw), 320) + 8,
      height: Math.max(...placed.map((e) => e.py + e.ph), 120) + 8,
    };
  }
  const columns = 4;
  const placed = elements.map((e, index) => ({
    ...e,
    px: 8 + (index % columns) * 170,
    py: 8 + Math.floor(index / columns) * 76,
    pw: 150,
    ph: 56,
  }));
  return {
    placed,
    width: 8 + columns * 170,
    height: 16 + Math.ceil(elements.length / columns) * 76,
  };
}
