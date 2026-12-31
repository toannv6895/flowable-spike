import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { DS_TOKENS, dsCssVars } from '../designSystem';
import {
  DTCG_CONTRAST_PAIRS, SEMANTIC_TOKEN_ROLES, dtcgColor,
  dtcgContrastRatio, exportDtcgTokens, resolveDtcgValue,
  serializeDtcg, validateDtcg, type DtcgDocument,
} from './dtcg';

// Lát dtcg (Sailwind learnings 2026-12-25): DS_TOKENS là nguồn duy
// nhất, tokens.dtcg.json là bản xuất một chiều. Cổng: sinh lại diff
// rỗng, round-trip về đúng giá trị đang render (computed diff = 0),
// alias/type/contrast fail-closed (seeded S10/S15 của architect/QA).
const committed = readFileSync(
  new URL('./tokens.dtcg.json', import.meta.url), 'utf8');
const readme = readFileSync(
  new URL('./README.md', import.meta.url), 'utf8');
const doc = exportDtcgTokens();

describe('DTCG export một nguồn từ DS_TOKENS', () => {
  it('sinh lại diff rỗng: file đã commit bằng bản sinh từ DS_TOKENS', () => {
    expect(serializeDtcg(doc)).toBe(committed);
    // Sinh hai lần ra cùng byte stream (tất định).
    expect(serializeDtcg(exportDtcgTokens())).toBe(committed);
  });

  it('round-trip: parse bản xuất, validate sạch, giá trị khớp nguồn', () => {
    const parsed = JSON.parse(committed) as DtcgDocument;
    expect(validateDtcg(parsed, DTCG_CONTRAST_PAIRS)).toEqual([]);
    // Mọi màu nguồn xuất đủ, resolve về đúng hex/rgba đang render.
    for (const [name, css] of Object.entries(DS_TOKENS.color)) {
      expect(resolveDtcgValue(parsed, `color.${name}`), name)
        .toEqual(dtcgColor(css));
    }
    DS_TOKENS.chart.forEach((css, i) => {
      expect(resolveDtcgValue(parsed, `chart.${i + 1}`))
        .toEqual(dtcgColor(css));
    });
    for (const group of ['radius', 'control', 'font', 'space', 'focus', 'target'] as const) {
      for (const [name, px] of Object.entries(DS_TOKENS[group])) {
        expect(resolveDtcgValue(parsed, `${group}.${name}`))
          .toEqual({ value: px, unit: 'px' });
      }
    }
  });

  it('computed diff = 0: token xuất khớp biến CSS đang bơm vào DOM', () => {
    const vars = dsCssVars();
    expect(vars['--ds-primary']).toBe(DS_TOKENS.color.primary);
    const primary = resolveDtcgValue(doc, 'color.primary') as {
      hex?: string;
    };
    expect(primary.hex).toBe(vars['--ds-primary']);
    expect(vars['--ds-control-h']).toBe('32px');
    expect(resolveDtcgValue(doc, 'control.md'))
      .toEqual({ value: 32, unit: 'px' });
  });

  it('semantic role một bảng mapping, alias trỏ token thật', () => {
    for (const [role, target] of Object.entries(SEMANTIC_TOKEN_ROLES)) {
      const node = (doc.semantic as Record<string, unknown>)[role] as {
        $value: string;
      };
      expect(node.$value, role).toBe(`{${target}}`);
      // Đích tồn tại và resolve được về màu thật.
      expect(resolveDtcgValue(doc, `semantic.${role}`))
        .toEqual(resolveDtcgValue(doc, target));
      // Docs sinh/đối chiếu từ cùng bảng: README nhắc mọi role.
      expect(readme, role).toContain(`semantic.${role}`);
    }
    // Tone enum của registry có đủ role tương ứng.
    for (const tone of ['standard', 'accent', 'positive', 'negative',
      'warning', 'secondary']) {
      expect(SEMANTIC_TOKEN_ROLES).toHaveProperty(tone);
    }
  });

  it('contrast AA cho mọi cặp chữ/nền đã khai', () => {
    for (const pair of DTCG_CONTRAST_PAIRS) {
      const ratio = dtcgContrastRatio(
        resolveDtcgValue(doc, pair.foreground),
        resolveDtcgValue(doc, pair.background));
      expect(ratio, `${pair.foreground}/${pair.background}`)
        .toBeGreaterThanOrEqual(pair.min);
    }
  });
});

describe('DTCG validation fail-closed (seeded defects)', () => {
  const clone = () => JSON.parse(committed) as DtcgDocument;
  const codes = (d: unknown, pairs = DTCG_CONTRAST_PAIRS) =>
    validateDtcg(d, pairs).map((i) => i.code);

  it('S15: alias trỏ token không tồn tại / file sửa tay lệch nguồn', () => {
    const d = clone();
    (d.semantic as Record<string, unknown>).accent = {
      $value: '{color.khongTonTai}',
    };
    expect(codes(d)).toContain('dangling-alias');
    const edited = clone();
    ((edited.color as Record<string, unknown>).primary as {
      $value: { hex: string };
    }).$value.hex = '#000000';
    expect(serializeDtcg(edited)).not.toBe(committed);
  });

  it('S10: contrast dưới AA bị chặn', () => {
    const d = clone();
    (d.color as Record<string, unknown>).text = {
      $value: dtcgColor('#cbd5e1'),
    };
    expect(codes(d)).toContain('contrast');
  });

  it('type lạ, thiếu type, giá trị sai hình, alias lệch type/vòng lặp', () => {
    expect(codes({ x: { $type: 'mau', $value: '#fff' } }))
      .toContain('unknown-type');
    expect(codes({ x: { $value: '#ffffff' } })).toContain('missing-type');
    expect(codes({
      x: { $type: 'dimension', $value: '32px' },
    })).toContain('bad-value');
    expect(codes({
      c: { $type: 'color', a: { $value: '#ffffff' } },
      d: { $type: 'dimension', b: { $value: '{c.a}' } },
    })).toContain('alias-type-mismatch');
    expect(codes({
      c: {
        $type: 'color',
        a: { $value: '{c.b}' },
        b: { $value: '{c.a}' },
      },
    })).toContain('alias-cycle');
    expect(codes({
      'a.b': { $type: 'color', $value: '#ffffff' },
    })).toContain('bad-name');
  });

  it('kế thừa $type từ nhóm và alias chuỗi resolve đúng', () => {
    const d: DtcgDocument = {
      color: {
        $type: 'color',
        base: { $value: dtcgColor('#0e7490') },
        alias: { $value: '{color.base}' },
      },
    };
    expect(validateDtcg(d)).toEqual([]);
    expect(resolveDtcgValue(d, 'color.alias'))
      .toEqual(dtcgColor('#0e7490'));
  });
});
