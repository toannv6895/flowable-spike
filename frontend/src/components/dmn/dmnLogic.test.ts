import { describe, expect, it } from 'vitest';
import {
  defaultDmnContent, dmnContentToXml, dmnLocalProblems, dmnXmlToContent,
  normalizeDmnContent,
} from './dmnLogic';

describe('dmnContentToXml', () => {
  it('sinh DMN XML với decision id = key, hit policy và rule mặc định', () => {
    const xml = dmnContentToXml(defaultDmnContent(), 'loanDecision', 'Loan decision');
    expect(xml).toContain('xmlns="https://www.omg.org/spec/DMN/20191111/MODEL/"');
    expect(xml).toContain('<decision id="loanDecision" name="Loan decision">');
    expect(xml).toContain('hitPolicy="FIRST"');
    expect(xml).toContain('<text>salary</text>');
    expect(xml).toContain('<text>&gt;= 5000</text>');
    expect(xml).toContain('name="approved"');
    expect(xml).toContain('<text>"approved"</text>');
  });

  it('COLLECT kèm aggregation, policy khác thì không', () => {
    const collect = {
      ...defaultDmnContent(), hitPolicy: 'COLLECT' as const,
      aggregation: 'SUM' as const,
    };
    expect(dmnContentToXml(collect, 'k', 'K')).toContain(
      'hitPolicy="COLLECT" aggregation="SUM"',
    );
    const first = { ...collect, hitPolicy: 'FIRST' as const };
    expect(dmnContentToXml(first, 'k', 'K')).not.toContain('aggregation=');
  });

  it('escape ký tự XML trong label/entry', () => {
    const content = defaultDmnContent();
    content.rules[0].inputEntries[0] = '< 100 & > 50';
    const xml = dmnContentToXml(content, 'k', 'A & B');
    expect(xml).toContain('name="A &amp; B"');
    expect(xml).toContain('<text>&lt; 100 &amp; &gt; 50</text>');
  });
});

describe('dmnXmlToContent', () => {
  it('roundtrip content -> xml -> content giữ nguyên bảng', () => {
    const content = defaultDmnContent();
    const parsed = dmnXmlToContent(dmnContentToXml(content, 'loanDecision', 'Loan'));
    expect(parsed).toEqual(content);
  });

  it('trả null khi XML không có decisionTable', () => {
    expect(dmnXmlToContent('<definitions/>')).toBeNull();
  });
});

describe('normalizeDmnContent / dmnLocalProblems', () => {
  it('pad ô thiếu của rule và sửa hit policy lạ', () => {
    const normalized = normalizeDmnContent({
      hitPolicy: 'WRONG',
      inputs: [{ id: 'i1', label: 'A', expression: 'a', typeRef: 'number' }],
      outputs: [{ id: 'o1', label: 'B', name: 'b', typeRef: 'string' }],
      rules: [{ id: 'r1', inputEntries: [], outputEntries: ['"x"', 'extra'] }],
    });
    expect(normalized?.hitPolicy).toBe('FIRST');
    expect(normalized?.rules[0].inputEntries).toEqual(['']);
    expect(normalized?.rules[0].outputEntries).toEqual(['"x"']);
  });

  it('báo thiếu expression/tên biến', () => {
    const content = defaultDmnContent();
    content.inputs[0].expression = '';
    content.outputs[0].name = '';
    const problems = dmnLocalProblems(content);
    expect(problems.some((p) => p.includes('expression'))).toBe(true);
    expect(problems.some((p) => p.includes('tên biến'))).toBe(true);
    expect(dmnLocalProblems(defaultDmnContent())).toEqual([]);
  });
});
