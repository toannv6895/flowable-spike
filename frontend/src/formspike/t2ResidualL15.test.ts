import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { PALETTE, PALETTE_GROUPS, paletteFor } from './builder';
import { ELEMENT_REGISTRY, REGISTRY_PALETTE } from '../element-registry';

// L15: một nguồn sự thật — palette/nhóm suy từ registry.
describe('L15 registry source-of-truth', () => {
  it('PALETTE = REGISTRY_PALETTE (99), registry = palette + hidden (100)', () => {
    expect(PALETTE.map((p) => p.type))
      .toEqual(REGISTRY_PALETTE.map((p) => p.type));
    expect(PALETTE).toHaveLength(99);
    expect(ELEMENT_REGISTRY).toHaveLength(100);
  });
  it('mọi type palette thuộc đúng một nhóm, nhóm phủ hết palette', () => {
    const grouped = PALETTE_GROUPS.flatMap((g) => g.types);
    expect([...grouped].sort()).toEqual(PALETTE.map((p) => p.type).sort());
    expect(new Set(grouped).size).toBe(grouped.length);
  });
  it('paletteFor form/page suy từ pageOnly registry', () => {
    const form = paletteFor('form').map((p) => p.type);
    const page = paletteFor('page').map((p) => p.type);
    expect(form).not.toContain('datatable');
    expect(page).toContain('datatable');
    expect(page).not.toContain('userEventListenerButton');
  });
  it('builder không còn danh sách palette tay', () => {
    const source = readFileSync('src/formspike/builder.ts', 'utf8');
    expect(source).toContain('REGISTRY_PALETTE.map');
    expect(source).not.toMatch(/export const PALETTE: PaletteItem\[\] = \[\s*\{ type:/);
  });
});
