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
