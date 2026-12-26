import { existsSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { describe, expect, it } from 'vitest';
import {
  applyExemptions, unusedExemptions, validateExemptions,
} from '../../scripts/axeGateCore.mjs';
import { PALETTE } from '../formspike/builder';
import exemptions from './axe-exemptions.json';
import { REGISTRY_PALETTE } from '../element-registry';
import {
  ELEMENT_STORY_COVERAGE, REGISTRY_PALETTE_TOTAL,
  registryStatesOf, UI_PRIMITIVE_STORIES, UNCOVERED_ELEMENT_TYPES,
} from './coverage';
import { STORY_STATES } from './storyStates';

const srcDir = join(process.cwd(), 'src');
const read = (rel: string) => readFileSync(join(srcDir, rel), 'utf8');

describe('cổng axe: miễn trừ (seeded defect S14)', () => {
  const valid = {
    storyId: 'primitive-btn--primary',
    rule: 'color-contrast',
    reason: 'nợ tương phản token đã ghi',
    issue: 'UI-123',
    expires: '2999-01-01',
  };

  it('miễn trừ đúng dạng theo story thì hợp lệ', () => {
    expect(validateExemptions([valid])).toEqual([]);
    expect(validateExemptions(exemptions)).toEqual([]);
  });

  it('dương: toàn cục, thiếu issue/hạn, hết hạn đều bị bắt', () => {
    const problems = validateExemptions([
      { ...valid, storyId: '*' },
      { ...valid, rule: '*' },
      { ...valid, issue: '' },
      { ...valid, expires: '' },
      { ...valid, expires: '2020-01-01' },
      { ...valid, reason: '  ' },
    ]);
    expect(problems.length).toBeGreaterThanOrEqual(6);
  });

  it('violation không miễn trừ là blocking; có miễn trừ thì ghi nhận', () => {
    const used = new Set<string>();
    const violations = [
      { id: 'color-contrast' },
      { id: 'label' },
    ];
    const { blocking, exempted } = applyExemptions(
      'primitive-btn--primary', violations, [valid], used);
    expect(blocking.map((v) => v.id)).toEqual(['label']);
    expect(exempted.map((v) => v.id)).toEqual(['color-contrast']);
    expect(unusedExemptions([valid], used)).toEqual([]);
    expect(unusedExemptions([valid], new Set())).toEqual([valid]);
  });
});

describe('phủ sóng story', () => {
  it('element có story nằm trong PALETTE 99, không trùng', () => {
    const paletteTypes = new Set(PALETTE.map((item) => item.type));
    expect(PALETTE).toHaveLength(99);
    expect(new Set(ELEMENT_STORY_COVERAGE).size)
      .toBe(ELEMENT_STORY_COVERAGE.length);
    for (const type of ELEMENT_STORY_COVERAGE) {
      expect(paletteTypes.has(type), type).toBe(true);
    }
  });

  it('mỗi element khai phủ sóng thật sự xuất hiện trong story element', () => {
    const story = read('components/ElementStates.stories.tsx');
    for (const type of ELEMENT_STORY_COVERAGE) {
      expect(story, type).toContain(`comp('${type}'`);
    }
  });

  it('mỗi primitive src/ui có story cạnh component', () => {
    for (const name of UI_PRIMITIVE_STORIES) {
      expect(existsSync(join(srcDir, 'ui', `${name}.stories.tsx`)), name)
        .toBe(true);
      expect(existsSync(join(srcDir, 'ui', `${name}.tsx`)), name)
        .toBe(true);
    }
  });

  it('ma trận state suy ra từ registry khớp hợp đồng mục 4.1', () => {
    // ugly-data/filled là tên canonical của registry (trước là
    // 'ugly' khai riêng ở story); loading là state cấp story.
    expect([...STORY_STATES]).toEqual([
      'empty', 'one', 'many', 'ugly-data', 'filled', 'readonly',
      'disabled', 'no-permission', 'error', 'loading', 'vi', 'en',
      'keyboard',
    ]);
  });

  it('phủ sóng đo theo registry: mẫu số, chưa phủ, state từng element', () => {
    // Mẫu số = REGISTRY_PALETTE (97 + allocationPanel + ledgerHistory).
    // Hai element mới render qua panel gọi API nên chưa vào story
    // không-network này; phủ sóng thật của chúng là đợt nối tiếp.
    expect(REGISTRY_PALETTE_TOTAL).toBe(99);
    expect(REGISTRY_PALETTE.map((item) => item.type).sort())
      .toEqual(PALETTE.map((item) => item.type).sort());
    expect(ELEMENT_STORY_COVERAGE).toHaveLength(18);
    expect(UNCOVERED_ELEMENT_TYPES).toHaveLength(99 - 18);
    for (const type of ELEMENT_STORY_COVERAGE) {
      const states = registryStatesOf(type);
      expect(states.length, type).toBeGreaterThan(0);
      for (const state of states) {
        expect(STORY_STATES, `${type}:${state}`).toContain(state);
      }
    }
  });

  it('preview bật axe test=error, không tắt rule toàn cục', () => {
    const preview = readFileSync(
      join(process.cwd(), '.storybook/preview.tsx'), 'utf8');
    expect(preview).toContain("a11y: { test: 'error' }");
    expect(preview).not.toMatch(/a11y:\s*\{[^}]*disable/);
  });
});
