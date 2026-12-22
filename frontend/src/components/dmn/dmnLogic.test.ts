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

import {
  addDecision, addDrdNode, addRequirement, decisionEvaluationOrder,
  defaultDmnModel, dmnModelLocalProblems, dmnModelToStoredContent,
  dmnModelToXml, dmnXmlToModel, evaluateDecisionService, matchUnaryTest,
  normalizeDmnModel, removeDecision, removeDrdNode,
} from './dmnLogic';

/** Model 2 decision: riskTier decision -> loan (chính), mapping + DRD. */
function twoDecisionModel() {
  const model = defaultDmnModel('loanDecision', 'Loan decision');
  const added = addDecision(model, 'Risk check');
  const risk = added.model.decisions.find((d) => d.id === added.decisionId)!;
  risk.inputs = [{
    id: 'in_score', label: 'Score', expression: 'creditScore', typeRef: 'number',
  }];
  risk.outputs = [{
    id: 'out_tier', label: 'Tier', name: 'computedTier', typeRef: 'string',
  }];
  risk.rules = [
    { id: 'risk_1', inputEntries: ['>= 700'], outputEntries: ['"low"'] },
    { id: 'risk_2', inputEntries: [''], outputEntries: ['"high"'] },
  ];
  let next = addRequirement(
    added.model, 'information', added.decisionId, 'loanDecision',
  );
  const knowledge = addDrdNode(next, 'knowledgeSource');
  next = addRequirement(
    knowledge.model, 'knowledge', knowledge.nodeId, 'loanDecision',
  );
  next.decisionService.inputMappings = [{
    id: 'map_1', targetDecisionId: 'loanDecision',
    targetVariable: 'riskTier', sourceVariable: 'computedTier',
  }];
  next.decisionService.outputDecisionIds = ['loanDecision'];
  return { model: next, riskId: added.decisionId, knowledgeId: knowledge.nodeId };
}

describe('normalizeDmnModel tương thích ngược', () => {
  it('content cũ 1 bảng -> 1 decision id=key + DRD node', () => {
    const model = normalizeDmnModel(
      defaultDmnContent(), 'loanDecision', 'Loan',
    );
    expect(model?.decisions).toHaveLength(1);
    expect(model?.decisions[0].id).toBe('loanDecision');
    expect(model?.drd.nodes.some((n) => n.kind === 'decision')).toBe(true);
  });

  it('stored content mirror bảng chính + decisions[] đọc lại nguyên vẹn', () => {
    const { model } = twoDecisionModel();
    const stored = dmnModelToStoredContent(model, 'loanDecision');
    expect(stored.hitPolicy).toBe('FIRST');
    expect((stored.decisions as unknown[]).length).toBe(2);
    const reread = normalizeDmnModel(stored, 'loanDecision', 'Loan');
    expect(reread?.decisions.map((d) => d.id)).toEqual(
      model.decisions.map((d) => d.id),
    );
    expect(reread?.decisionService.inputMappings).toHaveLength(1);
    expect(reread?.drd.requirements.length).toBe(model.drd.requirements.length);
  });
});

describe('DRD thao tác node/requirement', () => {
  it('thêm/xóa node và requirement đúng luật kind', () => {
    const { model, riskId, knowledgeId } = twoDecisionModel();
    // knowledge chỉ từ knowledgeSource; information không vào inputData.
    const inputNode = model.drd.nodes.find((n) => n.kind === 'inputData')!;
    expect(addRequirement(model, 'knowledge', riskId, 'loanDecision'))
      .toBe(model);
    expect(addRequirement(model, 'information', 'loanDecision', inputNode.id))
      .toBe(model);
    // authority từ knowledgeSource vào inputData được phép, trùng thì bỏ.
    const withAuthority = addRequirement(
      model, 'authority', knowledgeId, inputNode.id,
    );
    expect(withAuthority.drd.requirements.length)
      .toBe(model.drd.requirements.length + 1);
    expect(addRequirement(withAuthority, 'authority', knowledgeId, inputNode.id))
      .toBe(withAuthority);
    // Xóa decision kéo theo node/edge/mapping/output ref.
    const removed = removeDecision(withAuthority, riskId);
    expect(removed.decisions).toHaveLength(1);
    expect(removed.drd.nodes.some((n) => n.id === riskId)).toBe(false);
    expect(removed.drd.requirements.some(
      (r) => r.sourceId === riskId || r.targetId === riskId,
    )).toBe(false);
    expect(removeDrdNode(model, knowledgeId).drd.nodes
      .some((n) => n.id === knowledgeId)).toBe(false);
    // Không xóa decision cuối cùng.
    expect(removeDecision(removed, 'loanDecision')).toBe(removed);
  });
});

describe('XML nhiều decision + DRD DI', () => {
  it('export đủ decision/inputData/knowledgeSource/service/DI, import lại', () => {
    const { model, riskId } = twoDecisionModel();
    const xml = dmnModelToXml(model, 'loanDecision', 'Loan decision');
    expect(xml).toContain('<decision id="loanDecision"');
    expect(xml).toContain(`<decision id="${riskId}"`);
    expect(xml).toContain('<inputData id="inputData_salary"');
    expect(xml).toContain('<knowledgeSource id=');
    expect(xml).toContain('<decisionService id="loanDecision_service"');
    expect(xml).toContain('<outputDecision href="#loanDecision"/>');
    expect(xml).toContain(`<encapsulatedDecision href="#${riskId}"/>`);
    expect(xml).toContain('<informationRequirement');
    expect(xml).toContain(`<requiredDecision href="#${riskId}"/>`);
    expect(xml).toContain('<knowledgeRequirement');
    expect(xml).toContain('<dmndi:DMNDI>');
    expect(xml).toContain('dmnElementRef="loanDecision"');
    expect(xml).toContain('<dc:Bounds');

    const parsed = dmnXmlToModel(xml, 'loanDecision', 'Loan decision');
    expect(parsed?.decisions.map((d) => d.id).sort())
      .toEqual(['loanDecision', riskId].sort());
    expect(parsed?.drd.nodes.filter((n) => n.kind === 'inputData').length)
      .toBe(2);
    expect(parsed?.drd.nodes.some((n) => n.kind === 'knowledgeSource'))
      .toBe(true);
    expect(parsed?.drd.requirements.some(
      (r) => r.kind === 'information' && r.sourceId === riskId,
    )).toBe(true);
    expect(parsed?.drd.requirements.some((r) => r.kind === 'knowledge'))
      .toBe(true);
    expect(parsed?.decisionService.outputDecisionIds).toEqual(['loanDecision']);
    // Vị trí DI giữ nguyên.
    const before = model.drd.nodes.find((n) => n.id === 'loanDecision')!;
    const after = parsed?.drd.nodes.find((n) => n.id === 'loanDecision')!;
    expect([after.x, after.y]).toEqual([before.x, before.y]);
    // Bảng từng decision roundtrip.
    const risk = parsed?.decisions.find((d) => d.id === riskId)!;
    expect(risk.rules[0].inputEntries).toEqual(['>= 700']);
    expect(risk.outputs[0].name).toBe('computedTier');
  });

  it('XML cũ 1 decision vẫn import được', () => {
    const xml = dmnContentToXml(defaultDmnContent(), 'loanDecision', 'Loan');
    const parsed = dmnXmlToModel(xml, 'loanDecision', 'Loan');
    expect(parsed?.decisions).toHaveLength(1);
    expect(parsed?.decisions[0].rules).toHaveLength(3);
  });
});

describe('evaluate decision service', () => {
  it('thứ tự dependency, input mapping, output gộp, kết quả từng decision', () => {
    const { model, riskId } = twoDecisionModel();
    expect(decisionEvaluationOrder(model)).toEqual([riskId, 'loanDecision']);
    const result = evaluateDecisionService(model, {
      salary: 6000, creditScore: 750,
    });
    expect(result.steps.map((s) => s.decisionId))
      .toEqual([riskId, 'loanDecision']);
    expect(result.steps[0].outputs).toEqual({ computedTier: 'low' });
    expect(result.steps[1].matchedRuleIds).toEqual(['rule_1']);
    expect(result.outputs).toEqual({ approved: true, decision: 'approved' });
    expect(result.variables.riskTier).toBe('low');
    // Điểm thấp -> tier high -> rule_2 manualReview.
    const low = evaluateDecisionService(model, {
      salary: 6000, creditScore: 500,
    });
    expect(low.outputs.decision).toBe('manualReview');
  });

  it('dependency ngầm qua tên output + vòng dependency báo lỗi', () => {
    const { model, riskId } = twoDecisionModel();
    model.decisionService.inputMappings = [];
    model.drd.requirements = model.drd.requirements.filter(
      (r) => !(r.kind === 'information' && r.sourceId === riskId),
    );
    // loan input riskTier != computedTier nên chưa có dependency ngầm.
    const loan = model.decisions.find((d) => d.id === 'loanDecision')!;
    loan.inputs[1].expression = 'computedTier';
    expect(decisionEvaluationOrder(model)).toEqual([riskId, 'loanDecision']);
    const cyclic = addRequirement(model, 'information', 'loanDecision', riskId);
    expect(() => decisionEvaluationOrder(cyclic)).toThrow(/Vòng dependency/);
    expect(dmnModelLocalProblems(cyclic).some(
      (p) => p.includes('Vòng dependency'),
    )).toBe(true);
  });

  it('unary test: khoảng, danh sách, not, rỗng', () => {
    expect(matchUnaryTest('', 'x', {})).toBe(true);
    expect(matchUnaryTest('[3000..5000)', 3000, {})).toBe(true);
    expect(matchUnaryTest('[3000..5000)', 5000, {})).toBe(false);
    expect(matchUnaryTest('"low", "medium"', 'medium', {})).toBe(true);
    expect(matchUnaryTest('not("low")', 'high', {})).toBe(true);
    expect(matchUnaryTest('>= 5000', 4999, {})).toBe(false);
  });

  it('COLLECT SUM gộp output list thành số', () => {
    const model = defaultDmnModel('fee', 'Fee');
    const decision = model.decisions[0];
    decision.hitPolicy = 'COLLECT';
    decision.aggregation = 'SUM';
    decision.inputs = [{
      id: 'i1', label: 'Amount', expression: 'amount', typeRef: 'number',
    }];
    decision.outputs = [{
      id: 'o1', label: 'Fee', name: 'fee', typeRef: 'number',
    }];
    decision.rules = [
      { id: 'r1', inputEntries: ['> 100'], outputEntries: ['10'] },
      { id: 'r2', inputEntries: ['> 1000'], outputEntries: ['5'] },
    ];
    const result = evaluateDecisionService(model, { amount: 2000 });
    expect(result.outputs).toEqual({ fee: 15 });
  });
});

import { evaluateDecisionTable } from './dmnLogic';

describe('hit policy wave2 round1 (dmn-qa-adversarial-3/4, ui-2)', () => {
  function table(hitPolicy: string, outputValues?: string[]) {
    const model = defaultDmnModel('t', 'T');
    const decision = model.decisions[0];
    decision.hitPolicy = hitPolicy as never;
    decision.inputs = [{
      id: 'i1', label: 'Salary', expression: 'salary', typeRef: 'number',
    }];
    decision.outputs = [{
      id: 'o1', label: 'Level', name: 'level', typeRef: 'string',
      ...(outputValues ? { outputValues } : {}),
    }];
    decision.rules = [
      { id: 'r1', inputEntries: ['>= 1000'], outputEntries: ['"LOW"'] },
      { id: 'r2', inputEntries: ['>= 1000'], outputEntries: ['"HIGH"'] },
      { id: 'r3', inputEntries: ['-'], outputEntries: ['"MANUAL"'] },
    ];
    return decision;
  }

  it('UNIQUE chồng rule và ANY khác output là lỗi, không lấy rule đầu', () => {
    const unique = evaluateDecisionTable(table('UNIQUE'), { salary: 5000 });
    expect(unique.outputs).toEqual({});
    expect(unique.warnings).toContain('hitPolicyViolation:UNIQUE');
    const any = evaluateDecisionTable(table('ANY'), { salary: 5000 });
    expect(any.outputs).toEqual({});
    expect(any.warnings).toContain('hitPolicyViolation:ANY');
  });

  it('PRIORITY/OUTPUT ORDER theo outputValues, thiếu thì cảnh báo', () => {
    const priority = evaluateDecisionTable(
      table('PRIORITY', ['"HIGH"', '"LOW"', '"MANUAL"']), { salary: 5000 },
    );
    expect(priority.outputs).toEqual({ level: 'HIGH' });
    const order = evaluateDecisionTable(
      table('OUTPUT ORDER', ['"HIGH"', '"LOW"', '"MANUAL"']),
      { salary: 5000 },
    );
    expect(order.outputs).toEqual([
      { level: 'HIGH' }, { level: 'LOW' }, { level: 'MANUAL' },
    ]);
    const missing = evaluateDecisionTable(table('PRIORITY'), { salary: 5000 });
    expect(missing.outputs).toEqual({});
    expect(missing.warnings).toContain('outputValuesMissing:PRIORITY');
  });

  it('thiếu biến đầu vào: không khớp catch-all, có missingInput', () => {
    const result = evaluateDecisionTable(table('FIRST'), {});
    expect(result.outputs).toEqual({});
    expect(result.warnings).toContain('missingInput:salary');
    expect(result.warnings).toContain('noResult:t');
    const invalid = evaluateDecisionTable(table('FIRST'), { salary: 'abc' });
    expect(invalid.warnings).toContain('invalidInput:salary');
  });

  it('chuỗi rỗng/padding ở cột bắt buộc: invalidInput, không APPROVE', () => {
    const model = defaultDmnModel('t', 'T');
    const decision = model.decisions[0];
    decision.hitPolicy = 'FIRST' as never;
    decision.inputs = [
      { id: 'i1', label: 'Salary', expression: 'salary', typeRef: 'number' },
      { id: 'i2', label: 'Risk', expression: 'riskTier', typeRef: 'string' },
    ];
    decision.outputs = [{
      id: 'o1', label: 'Decision', name: 'decision', typeRef: 'string',
    }];
    decision.rules = [
      {
        id: 'r1', inputEntries: ['>= 1000', '!= "HIGH"'],
        outputEntries: ['"APPROVE"'],
      },
      { id: 'r2', inputEntries: ['-', '-'], outputEntries: ['"MANUAL"'] },
    ];
    expect(evaluateDecisionTable(decision, { salary: 5000, riskTier: 'LOW' })
      .outputs).toEqual({ decision: 'APPROVE' });
    for (const riskTier of ['', '   ', ' HIGH ', '\u00a0HIGH\u00a0',
      '\u2003HIGH\u2003', '\u00a0\u00a0', '\u200b', '\u200bHIGH',
      '\ufeffHIGH', 'HIGH\u202f', '\u3000LOW']) {
      const result = evaluateDecisionTable(
        decision, { salary: 5000, riskTier });
      expect(result.outputs).toEqual({});
      expect(result.warnings).toContain('invalidInput:riskTier');
    }
    expect(evaluateDecisionTable(
      decision, { salary: 5000, riskTier: 'LOW RISK' }).outputs)
      .toEqual({ decision: 'APPROVE' });
    for (const salary of [' 5000 ', '\u00a05000']) {
      const padded = evaluateDecisionTable(
        decision, { salary, riskTier: 'LOW' });
      expect(padded.outputs).toEqual({});
      expect(padded.warnings).toContain('invalidInput:salary');
    }
  });

  it('outputValues roundtrip qua XML', () => {
    const decision = table('PRIORITY', ['"HIGH"', '"LOW"', '"MANUAL"']);
    const xml = dmnContentToXml(decision, 't', 'T');
    expect(xml).toContain('<outputValues>');
    const parsed = dmnXmlToContent(xml);
    expect(parsed?.outputs[0].outputValues)
      .toEqual(['"HIGH"', '"LOW"', '"MANUAL"']);
  });
});

describe('fresh-vote round1: chuỗi số được ép kiểu (adversarial-1)', () => {
  it('"150" khớp >= 100, "75" không khớp vì so số không so chữ', () => {
    const model = defaultDmnModel('t', 'T');
    const decision = model.decisions[0];
    decision.hitPolicy = 'FIRST' as never;
    decision.inputs = [{
      id: 'i1', label: 'Amount', expression: 'amount', typeRef: 'number',
    }];
    decision.outputs = [{
      id: 'o1', label: 'Level', name: 'level', typeRef: 'string',
    }];
    decision.rules = [
      { id: 'r1', inputEntries: ['>= 100'], outputEntries: ['"BIG"'] },
      { id: 'r2', inputEntries: ['>= 50'], outputEntries: ['"MED"'] },
      { id: 'r3', inputEntries: ['< 50'], outputEntries: ['"SMALL"'] },
    ];
    expect(evaluateDecisionTable(decision, { amount: '150' }).outputs)
      .toEqual({ level: 'BIG' });
    expect(evaluateDecisionTable(decision, { amount: '75' }).outputs)
      .toEqual({ level: 'MED' });
    const invalid = evaluateDecisionTable(decision, { amount: 'abc' });
    expect(invalid.outputs).toEqual({});
    expect(invalid.warnings).toContain('invalidInput:amount');
  });
});
