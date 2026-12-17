// @ts-expect-error @types/node chưa cài; vitest chạy bằng Node thật.
import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

// Regression: container lồng (tabs/subform/panel/modal/masterDetail) từng
// tràn rìa phải canvas vì wrapper dùng flexBasis 100% trong flex-column +
// flex-wrap (thành cột thứ hai). Khóa pattern đúng ở mức source; kiểm chứng
// DOM thật nằm ở docs/evidence-canvas-overflow/canvas-overflow-check.mjs.
const builder = readFileSync(new URL('./FormBuilder.tsx', import.meta.url), 'utf8');
const styles = readFileSync(new URL('../styles.css', import.meta.url), 'utf8');

describe('canvas overflow regression', () => {
  it('nested container wrapper uses width class, not flexBasis 100%', () => {
    expect(builder).not.toContain("flexBasis: '100%'");
    expect(builder.match(/builder-nested-wrap/g)?.length).toBe(3);
  });

  it('builder item does not wrap into a second column and can shrink', () => {
    expect(styles).toContain('.builder-item { flex-wrap: nowrap; min-width: 0;');
    expect(styles).toContain('.builder-nested-wrap { width: 100%; min-width: 0; }');
    expect(styles).toContain('.builder-nested { width: 100%; overflow-x: hidden; }');
  });

  it('long labels without spaces wrap inside the item', () => {
    expect(styles).toContain('overflow-wrap: anywhere');
    expect(styles).toContain('.builder-item .mock-input, .builder-item .mock-textarea { min-width: 0; }');
  });
});
