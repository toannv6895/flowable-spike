import { describe, expect, it } from 'vitest';
import { paletteFor } from './builder';
import { ELEMENT_REGISTRY } from '../element-registry';
import baseline from './pageformGateBaseline.json';

// P2 gate G1/G2/G3 (2026-12-31): denominator suy từ palette/registry thật.
// Số thật tại base 5f24f7c1: Form 96, Page 98 (PALETTE 99 = 96 form +
// 3 pageOnly datatable/kpi/scopeDetail; Page trừ userEventListenerButton).
// Graph ghi ngược 98/96 — test này chốt số thật, không chế số theo graph.
// G3 freeze: type mới vào palette mà chưa qua insert->save->preview gate
// (chưa cập nhật baseline kèm ledger PASS) thì test đỏ.
describe('pageform P2 gate denominator + freeze', () => {
  it('form denominator = paletteFor(form), khớp baseline đã gate', () => {
    const form = paletteFor('form').map((i) => i.type);
    expect(form).toEqual(baseline.form);
    expect(form).toHaveLength(96);
  });
  it('page denominator = paletteFor(page), khớp baseline đã gate', () => {
    const page = paletteFor('page').map((i) => i.type);
    expect(page).toEqual(baseline.page);
    expect(page).toHaveLength(98);
  });
  it('registry scope khớp palette hai phía (không drift)', () => {
    const regForm = ELEMENT_REGISTRY
      .filter((m) => m.paletteOrder !== undefined && m.scope !== 'page')
      .map((m) => m.type).sort();
    const regPage = ELEMENT_REGISTRY
      .filter((m) => m.paletteOrder !== undefined && m.scope !== 'form')
      .map((m) => m.type).sort();
    expect(regForm).toEqual([...baseline.form].sort());
    expect(regPage).toEqual([...baseline.page].sort());
  });
  it('freeze: type ngoài baseline bị chặn (seeded)', () => {
    const frozen = new Set([...baseline.form, ...baseline.page]);
    const seeded = [...paletteFor('form').map((i) => i.type), 'brandNewType'];
    expect(seeded.filter((t) => !frozen.has(t))).toEqual(['brandNewType']);
  });
});
