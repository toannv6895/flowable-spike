import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

// P1-C seeded regression: canvas keyboard/toolbar, một matcher search,
// responsive rail/overlay, token layout một nguồn. Source-level như
// canvasOverflow.test.ts; DOM thật đo ở live evidence pageform-p1-canvas.
const builder = readFileSync(new URL('./FormBuilder.tsx', import.meta.url), 'utf8');
const styles = readFileSync(new URL('../styles.css', import.meta.url), 'utf8');
const designSystem = readFileSync(new URL('../designSystem.ts', import.meta.url), 'utf8');
const palette = readFileSync(new URL('../formspike/builder.ts', import.meta.url), 'utf8');

describe('P1-C canvas keyboard + toolbar', () => {
  it('roving tabIndex + data-canvas-item + mũi tên chọn/di chuyển/resize', () => {
    expect(builder).toContain('data-canvas-item={component.id}');
    expect(builder).toContain('tabIndex={isSelected || (selectedId === null');
    expect(builder).toContain("event.key === 'ArrowDown'");
    expect(builder).toContain('event.altKey');
    expect(builder).toContain('event.shiftKey');
    expect(builder).toContain('aria-keyshortcuts');
  });

  it('hover toolbar tối đa 3 nút, xoá nằm trong menu có chữ', () => {
    expect(builder).toContain('aria-haspopup="menu"');
    expect(builder).toContain('role="menu"');
    expect(builder).toContain('builder-item-menu');
    expect(builder).toContain("tr('common.delete')");
    // Không còn nút xoá icon-only trực tiếp trên toolbar nổi.
    expect(builder).not.toContain('label={tr(\'form.clear\')} icon={<DeleteIcon />}');
  });

  it('handle hit >= 24 qua token target, focus ring token trên item', () => {
    expect(styles).toContain('width: var(--ds-target-icon-min)');
    expect(styles).toContain('.builder-item:focus-visible');
    expect(styles).toContain('var(--ds-focus-ring)');
  });
});

describe('P1-C một matcher search khắp nơi', () => {
  it('palette/tree matchesSearch; property search qua section P1-B + empty-state', () => {
    expect(palette).toContain("from '../searchText'");
    expect(builder).toContain("from '../searchText'");
    expect(builder).toContain('matchesSearch(');
    // Integrator P1: property search do inspector section (P1-B) so huu,
    // khong loc DOM hai lop; empty-state insp-empty trong PropertyPanel.
    expect(builder).toContain('query={propQuery}');
    expect(builder).toContain('data-insp-empty');
    expect(builder).not.toContain('propVisibleCount');
  });
});

describe('P1-C responsive + token layout', () => {
  it('>=1280 panel token không nhảy, <1280 rail/overlay, không --pf-', () => {
    expect(designSystem).toContain('layout:');
    expect(designSystem).toContain("'--ds-builder-palette-w'");
    expect(designSystem).toContain("'--ds-builder-inspector-w'");
    // >=1280 shell P1-A so huu luoi 252/320 + resize; token inspector 320.
    expect(builder).toContain('var(--ds-builder-palette-w)');
    expect(builder).toContain('var(--ds-builder-inspector-w)');
    expect(designSystem).toContain('builderInspector: 320');
    expect(styles).toContain('@media (min-width:900px) and (max-width:1279px)');
    expect(styles).toContain('var(--ds-builder-palette-w)');
    expect(styles).not.toContain('--pf-');
    expect(builder).not.toContain('--pf-');
  });

  it('cascade builder-layout không còn định nghĩa grid chết 200/240/216', () => {
    expect(styles).not.toContain('grid-template-columns: 200px minmax(0, 1fr) 320px');
    expect(styles).not.toContain('grid-template-columns: 240px minmax(0, 1fr) 340px');
    expect(styles).not.toContain('grid-template-columns: 216px minmax(0, 1fr) 300px');
  });
});
