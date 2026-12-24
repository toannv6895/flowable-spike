import { t as tr } from '../../i18n';
// DMN decision table: model thuần + sinh/đọc DMN XML (không dmn-js).
// Content lưu versioned ở /api/modeling; XML sinh từ content để deploy
// xuống Flowable DMN engine, decision id = key của model.

export const HIT_POLICIES = [
  'UNIQUE', 'FIRST', 'PRIORITY', 'ANY', 'COLLECT', 'RULE ORDER', 'OUTPUT ORDER',
] as const;
export type HitPolicy = (typeof HIT_POLICIES)[number];

export const AGGREGATIONS = ['SUM', 'MIN', 'MAX', 'COUNT'] as const;
export type Aggregation = (typeof AGGREGATIONS)[number];

export const DMN_TYPE_REFS = ['string', 'number', 'boolean', 'date'] as const;

export interface DmnInput {
  id: string;
  label: string;
  /** Biểu thức JUEL/tên biến, vd `salary` hoặc `${salary}`. */
  expression: string;
  typeRef: string;
  /** Lát B2 field-first: nạp field bản ghi generic lúc evaluate
   *  (loại bản ghi + biến chứa recordId + field); đủ cả ba hoặc
   *  không khai. */
  recordType?: string;
  recordIdVariable?: string;
  recordField?: string;
}

export interface DmnOutput {
  id: string;
  label: string;
  /** Tên biến kết quả, vd `approved`. */
  name: string;
  typeRef: string;
  /** Giá trị theo thứ tự ưu tiên giảm dần (PRIORITY/OUTPUT ORDER). */
  outputValues?: string[];
}

export interface DmnRule {
  id: string;
  /** Ô điều kiện theo thứ tự inputs; rỗng = khớp mọi giá trị. */
  inputEntries: string[];
  /** Ô kết quả theo thứ tự outputs. */
  outputEntries: string[];
}

export interface DmnContent {
  hitPolicy: HitPolicy;
  aggregation?: Aggregation;
  inputs: DmnInput[];
  outputs: DmnOutput[];
  rules: DmnRule[];
}

let uid = 0;
export function nextDmnId(prefix: string): string {
  uid += 1;
  return `${prefix}_${Date.now().toString(36)}${uid}`;
}

/** Bảng mặc định khi model chưa có definition (404): duyệt vay. */
export function defaultDmnContent(): DmnContent {
  return {
    hitPolicy: 'FIRST',
    inputs: [
      { id: 'input_salary', label: tr('dmn.salary'), expression: 'salary', typeRef: 'number' },
      { id: 'input_riskTier', label: tr('dmn.riskTier'), expression: 'riskTier', typeRef: 'string' },
    ],
    outputs: [
      { id: 'output_approved', label: tr('dmn.approved'), name: 'approved', typeRef: 'boolean' },
      { id: 'output_decision', label: tr('common.decision'), name: 'decision', typeRef: 'string' },
    ],
    rules: [
      {
        id: 'rule_1',
        inputEntries: ['>= 5000', '"low"'],
        outputEntries: ['true', '"approved"'],
      },
      {
        id: 'rule_2',
        inputEntries: ['>= 3000', '-'],
        outputEntries: ['true', '"manualReview"'],
      },
      {
        id: 'rule_3',
        inputEntries: ['-', '-'],
        outputEntries: ['false', '"rejected"'],
      },
    ],
  };
}

/** Chuẩn hoá content đọc từ backend/import: đủ ô cho mọi rule. */
export function normalizeDmnContent(raw: unknown): DmnContent | null {
  if (!raw || typeof raw !== 'object') return null;
  const record = raw as Record<string, unknown>;
  if (!Array.isArray(record.inputs) || !Array.isArray(record.outputs)
    || !Array.isArray(record.rules)) {
    return null;
  }
  const inputs = (record.inputs as Record<string, unknown>[]).map((input, i) => ({
    id: String(input.id ?? `input_${i + 1}`),
    label: String(input.label ?? ''),
    expression: String(input.expression ?? ''),
    typeRef: String(input.typeRef ?? 'string'),
    ...(input.recordType ? { recordType: String(input.recordType) } : {}),
    ...(input.recordIdVariable
      ? { recordIdVariable: String(input.recordIdVariable) } : {}),
    ...(input.recordField
      ? { recordField: String(input.recordField) } : {}),
  }));
  const outputs = (record.outputs as Record<string, unknown>[]).map((output, i) => {
    const values = Array.isArray(output.outputValues)
      ? (output.outputValues as unknown[]).map(String)
        .map((v) => v.trim()).filter(Boolean)
      : [];
    return {
      id: String(output.id ?? `output_${i + 1}`),
      label: String(output.label ?? ''),
      name: String(output.name ?? ''),
      typeRef: String(output.typeRef ?? 'string'),
      ...(values.length > 0 ? { outputValues: values } : {}),
    };
  });
  const rules = (record.rules as Record<string, unknown>[]).map((rule, i) => ({
    id: String(rule.id ?? `rule_${i + 1}`),
    inputEntries: padEntries(rule.inputEntries, inputs.length),
    outputEntries: padEntries(rule.outputEntries, outputs.length),
  }));
  const hitPolicy = HIT_POLICIES.includes(record.hitPolicy as HitPolicy)
    ? record.hitPolicy as HitPolicy : 'FIRST';
  const aggregation = AGGREGATIONS.includes(record.aggregation as Aggregation)
    ? record.aggregation as Aggregation : undefined;
  return { hitPolicy, aggregation, inputs, outputs, rules };
}

function padEntries(entries: unknown, length: number): string[] {
  const list = Array.isArray(entries) ? entries.map((e) => String(e ?? '')) : [];
  while (list.length < length) list.push('');
  return list.slice(0, length);
}

function escapeXml(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

/** Text node không cần escape ngoặc kép (giữ "approved" dễ đọc). */
function escapeXmlText(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;');
}

/** Sinh DMN 1.3 XML; decision id = key để engine tra theo key. */
export function dmnContentToXml(
  content: DmnContent, key: string, name: string,
): string {
  const aggregation = content.hitPolicy === 'COLLECT' && content.aggregation
    ? ` aggregation="${content.aggregation}"` : '';
  const lines: string[] = [
    '<?xml version="1.0" encoding="UTF-8"?>',
    '<definitions xmlns="https://www.omg.org/spec/DMN/20191111/MODEL/"'
      + ' xmlns:flowable="http://flowable.org/dmn"'
      + ' xmlns:sr="http://orchestrate.example/sr"'
      + ` id="definitions_${escapeXml(key)}" name="${escapeXml(name || key)}"`
      + ' namespace="http://flowable.org/dmn">',
    `  <decision id="${escapeXml(key)}" name="${escapeXml(name || key)}">`,
    `    <decisionTable id="decisionTable_${escapeXml(key)}"`
      + ` hitPolicy="${content.hitPolicy}"${aggregation}>`,
  ];
  for (const input of content.inputs) {
    lines.push(...inputXmlLines(input, '      '));
  }
  for (const output of content.outputs) {
    lines.push(...outputXmlLines(output, '      '));
  }
  for (const rule of content.rules) {
    lines.push(`      <rule id="${escapeXml(rule.id)}">`);
    rule.inputEntries.forEach((entry, i) => {
      lines.push(
        `        <inputEntry id="${escapeXml(rule.id)}_input_${i + 1}">`,
        `          <text>${escapeXmlText(entry)}</text>`,
        '        </inputEntry>',
      );
    });
    rule.outputEntries.forEach((entry, i) => {
      lines.push(
        `        <outputEntry id="${escapeXml(rule.id)}_output_${i + 1}">`,
        `          <text>${escapeXmlText(entry)}</text>`,
        '        </outputEntry>',
      );
    });
    lines.push('      </rule>');
  }
  lines.push('    </decisionTable>', '  </decision>', '</definitions>', '');
  return lines.join('\n');
}

/** Dòng <input> kèm sr:recordField khi khai binding bản ghi. */
function inputXmlLines(input: DmnInput, indent: string): string[] {
  const lines = [
    `${indent}<input id="${escapeXml(input.id)}" label="${escapeXml(input.label)}">`,
  ];
  if (input.recordType || input.recordIdVariable
    || input.recordField) {
    lines.push(
      `${indent}  <extensionElements>`,
      `${indent}    <sr:recordField typeKey="${escapeXml(input.recordType ?? '')}"`
        + ` recordIdVariable="${escapeXml(input.recordIdVariable ?? '')}"`
        + ` field="${escapeXml(input.recordField ?? '')}"/>`,
      `${indent}  </extensionElements>`,
    );
  }
  lines.push(
    `${indent}  <inputExpression id="${escapeXml(input.id)}_expression"`
      + ` typeRef="${escapeXml(input.typeRef || 'string')}">`,
    `${indent}    <text>${escapeXmlText(input.expression)}</text>`,
    `${indent}  </inputExpression>`,
    `${indent}</input>`,
  );
  return lines;
}

/** Dòng <output> kèm <outputValues> khi có thứ tự ưu tiên. */
function outputXmlLines(output: DmnOutput, indent: string): string[] {
  const head = `${indent}<output id="${escapeXml(output.id)}"`
    + ` label="${escapeXml(output.label)}" name="${escapeXml(output.name)}"`
    + ` typeRef="${escapeXml(output.typeRef || 'string')}"`;
  const values = (output.outputValues ?? []).filter((v) => v.trim());
  if (values.length === 0) return [`${head}/>`];
  return [
    `${head}>`,
    `${indent}  <outputValues>`,
    `${indent}    <text>${escapeXmlText(values.join(', '))}</text>`,
    `${indent}  </outputValues>`,
    `${indent}</output>`,
  ];
}

function unescapeXml(value: string): string {
  return value
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    .replace(/&apos;/g, "'")
    .replace(/&#(\d+);/g, (_, code: string) => String.fromCodePoint(Number(code)))
    .replace(/&amp;/g, '&');
}

function attr(tag: string, name: string): string {
  const match = new RegExp(`\\b${name}="([^"]*)"`).exec(tag);
  return match ? unescapeXml(match[1]) : '';
}

function textOf(block: string): string {
  const match = /<text>([\s\S]*?)<\/text>/.exec(block);
  return match ? unescapeXml(match[1].trim()) : '';
}

/**
 * Đọc một decisionTable trong block XML (một decision) về content bảng.
 * Parser regex đủ cho XML editor sinh ra và file export từ Flowable;
 * không phải XML parser tổng quát.
 */
function parseDecisionTableBlock(xml: string): DmnContent | null {
  const tableTag = /<decisionTable\b[^>]*>/.exec(xml)?.[0];
  if (!tableTag) return null;
  const hitPolicyRaw = attr(tableTag, 'hitPolicy') || 'FIRST';
  const hitPolicy = HIT_POLICIES.includes(hitPolicyRaw as HitPolicy)
    ? hitPolicyRaw as HitPolicy : 'FIRST';
  const aggregationRaw = attr(tableTag, 'aggregation');
  const aggregation = AGGREGATIONS.includes(aggregationRaw as Aggregation)
    ? aggregationRaw as Aggregation : undefined;

  const inputs: DmnInput[] = [];
  for (const match of xml.matchAll(/<input\b([^>]*)>([\s\S]*?)<\/input>/g)) {
    const expressionTag = /<inputExpression\b[^>]*>/.exec(match[2])?.[0] ?? '';
    const recordTag = /<sr:recordField\b[^>]*>/.exec(match[2])?.[0] ?? '';
    inputs.push({
      id: attr(match[1], 'id') || nextDmnId('input'),
      label: attr(match[1], 'label'),
      expression: textOf(match[2]),
      typeRef: attr(expressionTag, 'typeRef') || 'string',
      ...(attr(recordTag, 'typeKey')
        ? { recordType: attr(recordTag, 'typeKey') } : {}),
      ...(attr(recordTag, 'recordIdVariable')
        ? { recordIdVariable: attr(recordTag, 'recordIdVariable') }
        : {}),
      ...(attr(recordTag, 'field')
        ? { recordField: attr(recordTag, 'field') } : {}),
    });
  }
  const outputs: DmnOutput[] = [];
  for (const match of xml.matchAll(/<output\b([^>]*?)(?:\/>|>([\s\S]*?)<\/output>)/g)) {
    const valuesBlock = /<outputValues\b[^>]*>([\s\S]*?)<\/outputValues>/
      .exec(match[2] ?? '')?.[1] ?? '';
    const values = splitTopLevel(textOf(valuesBlock))
      .map((v) => v.trim()).filter(Boolean);
    outputs.push({
      id: attr(match[1], 'id') || nextDmnId('output'),
      label: attr(match[1], 'label'),
      name: attr(match[1], 'name'),
      typeRef: attr(match[1], 'typeRef') || 'string',
      ...(values.length > 0 ? { outputValues: values } : {}),
    });
  }
  const rules: DmnRule[] = [];
  for (const match of xml.matchAll(/<rule\b([^>]*)>([\s\S]*?)<\/rule>/g)) {
    const inputEntries = [...match[2].matchAll(
      /<inputEntry\b[^>]*>([\s\S]*?)<\/inputEntry>/g,
    )].map((entry) => textOf(entry[1]));
    const outputEntries = [...match[2].matchAll(
      /<outputEntry\b[^>]*>([\s\S]*?)<\/outputEntry>/g,
    )].map((entry) => textOf(entry[1]));
    rules.push({
      id: attr(match[1], 'id') || nextDmnId('rule'),
      inputEntries: padEntries(inputEntries, inputs.length),
      outputEntries: padEntries(outputEntries, outputs.length),
    });
  }
  if (inputs.length === 0 && outputs.length === 0) return null;
  return { hitPolicy, aggregation, inputs, outputs, rules };
}

/** Đọc bảng của decision đầu tiên trong XML (tương thích ngược 1 bảng). */
export function dmnXmlToContent(xml: string): DmnContent | null {
  const first = /<decision\b[^>]*>[\s\S]*?<\/decision>/.exec(xml)?.[0];
  return parseDecisionTableBlock(first ?? xml);
}

/** Kiểm tra nhanh phía client trước khi gọi validate backend. */
export function dmnLocalProblems(content: DmnContent): string[] {
  const problems: string[] = [];
  if (content.inputs.length === 0) problems.push(tr('dmn.noInputsYet'));
  if (content.outputs.length === 0) problems.push(tr('dmn.noOutputsYet'));
  if (content.rules.length === 0) problems.push(tr('dmn.noRulesYet'));
  content.inputs.forEach((input, i) => {
    if (!input.expression.trim()) {
      problems.push(tr('dmn.inputIsMissingAnExpression', [i + 1, input.label || input.id]));
    }
    const bindingParts = [input.recordType, input.recordIdVariable,
      input.recordField].filter((part) => part?.trim()).length;
    if (bindingParts > 0 && bindingParts < 3) {
      problems.push(tr('dmn.recordBindingIncomplete',
        [i + 1, input.label || input.id]));
    }
  });
  content.rules.forEach((rule, i) => {
    if (rule.inputEntries.some((entry) => !entry.trim())) {
      problems.push(tr('dmn.emptyInputEntry', [i + 1]));
    }
  });
  content.outputs.forEach((output, i) => {
    if (!output.name.trim()) {
      problems.push(tr('dmn.outputIsMissingAVariableName', [i + 1, output.label || output.id]));
    }
  });
  if ((content.hitPolicy === 'PRIORITY'
      || content.hitPolicy === 'OUTPUT ORDER')
    && content.outputs.length > 0
    && !(content.outputs[0].outputValues?.length)) {
    problems.push(tr('dmn.outputValuesMissing', [content.hitPolicy]));
  }
  return problems;
}

// ---------------------------------------------------------------------------
// Nhiều decision trong một model + DRD + decision service (phần C).
//
// Content lưu backend: { ...bảng decision chính (tương thích ngược content
// cũ 1 bảng), decisions[], drd{nodes,requirements}, decisionService }.
// Decision chính có id = key của model để backend deploy/evaluate theo key
// vẫn chạy; XML export chứa đủ mọi decision + inputData/knowledgeSource/
// decisionService + DMNDI. PARTIAL backend: /evaluate chỉ nhận key của
// model nên chỉ chạy decision chính trên engine; decision service được
// orchestrate ở frontend (evaluateDecisionService, thứ tự dependency,
// input mapping, gộp output) bằng evaluator unary-test cục bộ bên dưới.
// ---------------------------------------------------------------------------

/** Một decision = một decision table có id/name riêng. */
export interface DmnDecision extends DmnContent {
  id: string;
  name: string;
}

export const DRD_NODE_KINDS = ['decision', 'inputData', 'knowledgeSource'] as const;
export type DrdNodeKind = (typeof DRD_NODE_KINDS)[number];

export const REQUIREMENT_KINDS = ['information', 'knowledge', 'authority'] as const;
export type RequirementKind = (typeof REQUIREMENT_KINDS)[number];

export interface DrdNode {
  id: string;
  kind: DrdNodeKind;
  name: string;
  x: number;
  y: number;
  /** kind=decision: id của DmnDecision tương ứng (thường = id node). */
  decisionId?: string;
  /** kind=inputData: kiểu dữ liệu. */
  typeRef?: string;
}

export interface DrdRequirement {
  id: string;
  kind: RequirementKind;
  sourceId: string;
  targetId: string;
}

/** Gán biến nguồn (pool) vào biến đích trước khi evaluate một decision. */
export interface DmnInputMapping {
  id: string;
  targetDecisionId: string;
  targetVariable: string;
  sourceVariable: string;
}

export interface DmnDecisionService {
  id: string;
  name: string;
  /** Decision xuất output của service; rỗng = mọi decision. */
  outputDecisionIds: string[];
  inputMappings: DmnInputMapping[];
}

export interface DmnModelContent {
  decisions: DmnDecision[];
  drd: { nodes: DrdNode[]; requirements: DrdRequirement[] };
  decisionService: DmnDecisionService;
}

export const DRD_NODE_SIZE: Record<DrdNodeKind, { width: number; height: number }> = {
  decision: { width: 170, height: 64 },
  inputData: { width: 150, height: 52 },
  knowledgeSource: { width: 160, height: 56 },
};

export function slugDmnId(name: string, taken: Set<string>): string {
  const base = name.normalize('NFD').replace(/[\u0300-\u036f]/g, '')
    .replace(/[^A-Za-z0-9]+/g, '_').replace(/^_+|_+$/g, '') || 'decision';
  let id = /^[A-Za-z_]/.test(base) ? base : `d_${base}`;
  let n = 2;
  while (taken.has(id)) { id = `${base}_${n}`; n += 1; }
  return id;
}

function decisionNode(decision: DmnDecision, index: number): DrdNode {
  return {
    id: decision.id, kind: 'decision', name: decision.name,
    decisionId: decision.id, x: 360, y: 60 + index * 120,
  };
}

/** Đồng bộ node decision với decisions[]; bỏ edge trỏ tới node không còn. */
export function ensureDrd(model: DmnModelContent): DmnModelContent {
  const nodes = model.drd.nodes.filter(
    (node) => node.kind !== 'decision'
      || model.decisions.some((d) => d.id === (node.decisionId ?? node.id)),
  );
  model.decisions.forEach((decision, i) => {
    const node = nodes.find(
      (n) => n.kind === 'decision' && (n.decisionId ?? n.id) === decision.id,
    );
    if (node) { node.name = decision.name; node.decisionId = decision.id; }
    else nodes.push(decisionNode(decision, i));
  });
  const ids = new Set(nodes.map((n) => n.id));
  const requirements = model.drd.requirements.filter(
    (r) => ids.has(r.sourceId) && ids.has(r.targetId) && r.sourceId !== r.targetId,
  );
  return { ...model, drd: { nodes, requirements } };
}

/** Model mặc định: decision chính (id=key) + input data từ cột input. */
export function defaultDmnModel(key: string, name: string): DmnModelContent {
  const table = defaultDmnContent();
  const decision: DmnDecision = {
    id: key || 'decision', name: name || key || 'Decision', ...table,
  };
  const nodes: DrdNode[] = table.inputs.map((input, i) => ({
    id: `inputData_${input.expression || input.id}`,
    kind: 'inputData' as const,
    name: input.label || input.expression,
    typeRef: input.typeRef, x: 60, y: 60 + i * 110,
  }));
  nodes.push(decisionNode(decision, 0));
  nodes[nodes.length - 1].y = 110;
  return ensureDrd({
    decisions: [decision],
    drd: {
      nodes,
      requirements: nodes.slice(0, -1).map((node) => ({
        id: nextDmnId('req'), kind: 'information' as const,
        sourceId: node.id, targetId: decision.id,
      })),
    },
    decisionService: {
      id: `${decision.id}_service`, name: `${decision.name} service`,
      outputDecisionIds: [decision.id], inputMappings: [],
    },
  });
}

/**
 * Đọc content lưu trữ: decisions[] (mới) hoặc bảng đơn ở top-level (cũ).
 * Trả null nếu không có bảng nào đọc được.
 */
export function normalizeDmnModel(
  raw: unknown, key: string, name: string,
): DmnModelContent | null {
  if (!raw || typeof raw !== 'object') return null;
  const record = raw as Record<string, unknown>;
  let decisions: DmnDecision[] = [];
  if (Array.isArray(record.decisions)) {
    decisions = (record.decisions as Record<string, unknown>[])
      .map((entry, i) => {
        const table = normalizeDmnContent(entry);
        if (!table) return null;
        return {
          ...table,
          id: String(entry.id ?? `decision_${i + 1}`),
          name: String(entry.name ?? entry.id ?? `Decision ${i + 1}`),
        };
      })
      .filter((d): d is DmnDecision => d !== null);
  }
  if (decisions.length === 0) {
    const table = normalizeDmnContent(record);
    if (!table) return null;
    decisions = [{ ...table, id: key || 'decision', name: name || key || 'Decision' }];
  }
  // Id trùng (import hỏng) -> đổi id sau, giữ decision chính = key nếu có.
  const seen = new Set<string>();
  decisions = decisions.map((d) => {
    if (!seen.has(d.id)) { seen.add(d.id); return d; }
    const id = slugDmnId(d.id, seen); seen.add(id);
    return { ...d, id };
  });

  const drdRaw = (record.drd ?? {}) as Record<string, unknown>;
  const nodes: DrdNode[] = Array.isArray(drdRaw.nodes)
    ? (drdRaw.nodes as Record<string, unknown>[])
      .filter((n) => DRD_NODE_KINDS.includes(n.kind as DrdNodeKind))
      .map((n, i) => ({
        id: String(n.id ?? `node_${i + 1}`),
        kind: n.kind as DrdNodeKind,
        name: String(n.name ?? n.id ?? ''),
        x: Number(n.x) || 60, y: Number(n.y) || 60,
        decisionId: n.decisionId ? String(n.decisionId) : undefined,
        typeRef: n.typeRef ? String(n.typeRef) : undefined,
      }))
    : [];
  const requirements: DrdRequirement[] = Array.isArray(drdRaw.requirements)
    ? (drdRaw.requirements as Record<string, unknown>[])
      .filter((r) => REQUIREMENT_KINDS.includes(r.kind as RequirementKind)
        && r.sourceId && r.targetId)
      .map((r, i) => ({
        id: String(r.id ?? `req_${i + 1}`),
        kind: r.kind as RequirementKind,
        sourceId: String(r.sourceId), targetId: String(r.targetId),
      }))
    : [];
  const serviceRaw = (record.decisionService ?? {}) as Record<string, unknown>;
  const decisionIds = new Set(decisions.map((d) => d.id));
  const decisionService: DmnDecisionService = {
    id: String(serviceRaw.id ?? `${key || decisions[0].id}_service`),
    name: String(serviceRaw.name ?? `${name || decisions[0].name} service`),
    outputDecisionIds: Array.isArray(serviceRaw.outputDecisionIds)
      ? (serviceRaw.outputDecisionIds as unknown[]).map(String)
        .filter((id) => decisionIds.has(id))
      : [decisions[0].id],
    inputMappings: Array.isArray(serviceRaw.inputMappings)
      ? (serviceRaw.inputMappings as Record<string, unknown>[])
        .filter((m) => decisionIds.has(String(m.targetDecisionId))
          && m.targetVariable && m.sourceVariable)
        .map((m, i) => ({
          id: String(m.id ?? `map_${i + 1}`),
          targetDecisionId: String(m.targetDecisionId),
          targetVariable: String(m.targetVariable),
          sourceVariable: String(m.sourceVariable),
        }))
      : [],
  };
  return ensureDrd({ decisions, drd: { nodes, requirements }, decisionService });
}

/** Decision chính: id = key của model, không có thì decision đầu tiên. */
export function primaryDecision(
  model: DmnModelContent, key: string,
): DmnDecision {
  return model.decisions.find((d) => d.id === key) ?? model.decisions[0];
}

/** Content gửi backend: mirror bảng chính ở top-level + decisions/drd/service. */
export function dmnModelToStoredContent(
  model: DmnModelContent, key: string,
): Record<string, unknown> {
  const primary = primaryDecision(model, key);
  const { id: _id, name: _name, ...table } = primary;
  return {
    ...table,
    decisions: model.decisions,
    drd: model.drd,
    decisionService: model.decisionService,
  };
}

// --- thao tác DRD/model thuần (editor + test dùng chung) -------------------

export function addDecision(
  model: DmnModelContent, name = 'Decision',
): { model: DmnModelContent; decisionId: string } {
  const taken = new Set([
    ...model.decisions.map((d) => d.id),
    ...model.drd.nodes.map((n) => n.id),
  ]);
  const id = slugDmnId(name, taken);
  const decision: DmnDecision = {
    id, name,
    hitPolicy: 'FIRST',
    inputs: [{ id: nextDmnId('input'), label: tr('common.input'), expression: '', typeRef: 'string' }],
    outputs: [{ id: nextDmnId('output'), label: tr('common.output'), name: '', typeRef: 'string' }],
    rules: [{
      id: nextDmnId('rule'), inputEntries: ['-'], outputEntries: [''],
    }],
  };
  const next = ensureDrd({
    ...model, decisions: [...model.decisions, decision],
  });
  return { model: next, decisionId: id };
}

export function removeDecision(
  model: DmnModelContent, decisionId: string,
): DmnModelContent {
  if (model.decisions.length <= 1) return model;
  return ensureDrd({
    decisions: model.decisions.filter((d) => d.id !== decisionId),
    drd: {
      nodes: model.drd.nodes.filter(
        (n) => !(n.kind === 'decision' && (n.decisionId ?? n.id) === decisionId),
      ),
      requirements: model.drd.requirements,
    },
    decisionService: {
      ...model.decisionService,
      outputDecisionIds: model.decisionService.outputDecisionIds
        .filter((id) => id !== decisionId),
      inputMappings: model.decisionService.inputMappings
        .filter((m) => m.targetDecisionId !== decisionId),
    },
  });
}

export function addDrdNode(
  model: DmnModelContent, kind: Exclude<DrdNodeKind, 'decision'>,
): { model: DmnModelContent; nodeId: string } {
  const taken = new Set(model.drd.nodes.map((n) => n.id));
  const label = kind === 'inputData' ? 'Input data' : 'Knowledge source';
  const id = slugDmnId(`${kind}_${model.drd.nodes.length + 1}`, taken);
  const node: DrdNode = {
    id, kind, name: label,
    x: 60 + (model.drd.nodes.length % 3) * 40,
    y: 320 + (model.drd.nodes.length % 4) * 30,
    typeRef: kind === 'inputData' ? 'string' : undefined,
  };
  return {
    model: { ...model, drd: { ...model.drd, nodes: [...model.drd.nodes, node] } },
    nodeId: id,
  };
}

export function removeDrdNode(
  model: DmnModelContent, nodeId: string,
): DmnModelContent {
  const node = model.drd.nodes.find((n) => n.id === nodeId);
  if (!node) return model;
  if (node.kind === 'decision') {
    return removeDecision(model, node.decisionId ?? node.id);
  }
  return {
    ...model,
    drd: {
      nodes: model.drd.nodes.filter((n) => n.id !== nodeId),
      requirements: model.drd.requirements.filter(
        (r) => r.sourceId !== nodeId && r.targetId !== nodeId,
      ),
    },
  };
}

/** Requirement hợp lệ theo DMN: information/knowledge vào decision. */
export function requirementAllowed(
  kind: RequirementKind, source: DrdNode, target: DrdNode,
): boolean {
  if (source.id === target.id) return false;
  if (kind === 'information') {
    return target.kind === 'decision'
      && (source.kind === 'inputData' || source.kind === 'decision');
  }
  if (kind === 'knowledge') {
    return target.kind === 'decision' && source.kind === 'knowledgeSource';
  }
  return true; // authority: nguồn bất kỳ -> decision/inputData/knowledgeSource
}

export function addRequirement(
  model: DmnModelContent, kind: RequirementKind,
  sourceId: string, targetId: string,
): DmnModelContent {
  const source = model.drd.nodes.find((n) => n.id === sourceId);
  const target = model.drd.nodes.find((n) => n.id === targetId);
  if (!source || !target || !requirementAllowed(kind, source, target)) {
    return model;
  }
  const duplicate = model.drd.requirements.some(
    (r) => r.kind === kind && r.sourceId === sourceId && r.targetId === targetId,
  );
  if (duplicate) return model;
  return {
    ...model,
    drd: {
      ...model.drd,
      requirements: [...model.drd.requirements, {
        id: nextDmnId('req'), kind, sourceId, targetId,
      }],
    },
  };
}

// --- XML nhiều decision + DRD DI -------------------------------------------

function decisionTableXml(decision: DmnDecision, indent: string): string[] {
  const aggregation = decision.hitPolicy === 'COLLECT' && decision.aggregation
    ? ` aggregation="${decision.aggregation}"` : '';
  const lines = [
    `${indent}<decisionTable id="decisionTable_${escapeXml(decision.id)}"`
      + ` hitPolicy="${decision.hitPolicy}"${aggregation}>`,
  ];
  for (const input of decision.inputs) {
    lines.push(...inputXmlLines(input, `${indent}  `));
  }
  for (const output of decision.outputs) {
    lines.push(...outputXmlLines(output, `${indent}  `));
  }
  for (const rule of decision.rules) {
    lines.push(`${indent}  <rule id="${escapeXml(rule.id)}">`);
    rule.inputEntries.forEach((entry, i) => {
      lines.push(
        `${indent}    <inputEntry id="${escapeXml(rule.id)}_input_${i + 1}">`,
        `${indent}      <text>${escapeXmlText(entry)}</text>`,
        `${indent}    </inputEntry>`,
      );
    });
    rule.outputEntries.forEach((entry, i) => {
      lines.push(
        `${indent}    <outputEntry id="${escapeXml(rule.id)}_output_${i + 1}">`,
        `${indent}      <text>${escapeXmlText(entry)}</text>`,
        `${indent}    </outputEntry>`,
      );
    });
    lines.push(`${indent}  </rule>`);
  }
  lines.push(`${indent}</decisionTable>`);
  return lines;
}

function requirementXml(
  model: DmnModelContent, targetId: string, indent: string,
): string[] {
  const nodeById = new Map(model.drd.nodes.map((n) => [n.id, n]));
  const lines: string[] = [];
  for (const req of model.drd.requirements.filter((r) => r.targetId === targetId)) {
    const source = nodeById.get(req.sourceId);
    if (!source) continue;
    const href = `#${escapeXml(req.sourceId)}`;
    if (req.kind === 'information') {
      const child = source.kind === 'decision' ? 'requiredDecision' : 'requiredInput';
      lines.push(
        `${indent}<informationRequirement id="${escapeXml(req.id)}">`,
        `${indent}  <${child} href="${href}"/>`,
        `${indent}</informationRequirement>`,
      );
    } else if (req.kind === 'knowledge') {
      lines.push(
        `${indent}<knowledgeRequirement id="${escapeXml(req.id)}">`,
        `${indent}  <requiredKnowledge href="${href}"/>`,
        `${indent}</knowledgeRequirement>`,
      );
    } else {
      const child = source.kind === 'decision'
        ? 'requiredDecision'
        : source.kind === 'inputData' ? 'requiredInput' : 'requiredAuthority';
      lines.push(
        `${indent}<authorityRequirement id="${escapeXml(req.id)}">`,
        `${indent}  <${child} href="${href}"/>`,
        `${indent}</authorityRequirement>`,
      );
    }
  }
  return lines;
}

/**
 * XML đầy đủ: mọi decision + inputData + knowledgeSource + decisionService
 * + DMNDI (vị trí node/edge). Backend deploy nguyên XML này; evaluate theo
 * key chỉ chạy decision chính (partial, xem đầu mục).
 */
export function dmnModelToXml(
  model: DmnModelContent, key: string, name: string,
): string {
  const lines: string[] = [
    '<?xml version="1.0" encoding="UTF-8"?>',
    '<definitions xmlns="https://www.omg.org/spec/DMN/20191111/MODEL/"'
      + ' xmlns:flowable="http://flowable.org/dmn"'
      + ' xmlns:sr="http://orchestrate.example/sr"'
      + ' xmlns:dmndi="https://www.omg.org/spec/DMN/20191111/DMNDI/"'
      + ' xmlns:dc="http://www.omg.org/spec/DMN/20180521/DC/"'
      + ' xmlns:di="http://www.omg.org/spec/DMN/20180521/DI/"'
      + ` id="definitions_${escapeXml(key)}" name="${escapeXml(name || key)}"`
      + ' namespace="http://flowable.org/dmn">',
  ];
  for (const node of model.drd.nodes.filter((n) => n.kind === 'inputData')) {
    lines.push(
      `  <inputData id="${escapeXml(node.id)}" name="${escapeXml(node.name)}">`,
      `    <variable id="${escapeXml(node.id)}_var" name="${escapeXml(node.name)}"`
        + ` typeRef="${escapeXml(node.typeRef || 'string')}"/>`,
      ...requirementXml(model, node.id, '    '),
      '  </inputData>',
    );
  }
  for (const node of model.drd.nodes.filter((n) => n.kind === 'knowledgeSource')) {
    lines.push(
      `  <knowledgeSource id="${escapeXml(node.id)}" name="${escapeXml(node.name)}">`,
      ...requirementXml(model, node.id, '    '),
      '  </knowledgeSource>',
    );
  }
  const service = model.decisionService;
  const outputIds = service.outputDecisionIds.length > 0
    ? service.outputDecisionIds : model.decisions.map((d) => d.id);
  const encapsulated = model.decisions
    .filter((d) => !outputIds.includes(d.id)).map((d) => d.id);
  lines.push(
    `  <decisionService id="${escapeXml(service.id)}"`
      + ` name="${escapeXml(service.name)}">`,
    ...outputIds.map((id) => `    <outputDecision href="#${escapeXml(id)}"/>`),
    ...encapsulated.map(
      (id) => `    <encapsulatedDecision href="#${escapeXml(id)}"/>`,
    ),
    ...model.drd.nodes.filter((n) => n.kind === 'inputData')
      .map((n) => `    <inputData href="#${escapeXml(n.id)}"/>`),
    '  </decisionService>',
  );
  for (const decision of model.decisions) {
    lines.push(
      `  <decision id="${escapeXml(decision.id)}"`
        + ` name="${escapeXml(decision.name)}">`,
      ...requirementXml(model, decision.id, '    '),
      ...decisionTableXml(decision, '    '),
      '  </decision>',
    );
  }
  // DMNDI: shape cho từng node, edge waypoint tâm-tâm.
  const nodeById = new Map(model.drd.nodes.map((n) => [n.id, n]));
  lines.push(
    '  <dmndi:DMNDI>',
    `    <dmndi:DMNDiagram id="drd_${escapeXml(key)}" name="DRD">`,
  );
  for (const node of model.drd.nodes) {
    const size = DRD_NODE_SIZE[node.kind];
    lines.push(
      `      <dmndi:DMNShape id="shape_${escapeXml(node.id)}"`
        + ` dmnElementRef="${escapeXml(node.id)}">`,
      `        <dc:Bounds x="${Math.round(node.x)}" y="${Math.round(node.y)}"`
        + ` width="${size.width}" height="${size.height}"/>`,
      '      </dmndi:DMNShape>',
    );
  }
  for (const req of model.drd.requirements) {
    const source = nodeById.get(req.sourceId);
    const target = nodeById.get(req.targetId);
    if (!source || !target) continue;
    const s = DRD_NODE_SIZE[source.kind];
    const t = DRD_NODE_SIZE[target.kind];
    lines.push(
      `      <dmndi:DMNEdge id="edge_${escapeXml(req.id)}"`
        + ` dmnElementRef="${escapeXml(req.id)}">`,
      `        <di:waypoint x="${Math.round(source.x + s.width / 2)}"`
        + ` y="${Math.round(source.y + s.height / 2)}"/>`,
      `        <di:waypoint x="${Math.round(target.x + t.width / 2)}"`
        + ` y="${Math.round(target.y + t.height / 2)}"/>`,
      '      </dmndi:DMNEdge>',
    );
  }
  lines.push('    </dmndi:DMNDiagram>', '  </dmndi:DMNDI>', '</definitions>', '');
  return lines.join('\n');
}

function hrefId(tag: string): string {
  return attr(tag, 'href').replace(/^#/, '');
}

/** Đọc XML nhiều decision + DRD/DI về model; null nếu không có decision. */
export function dmnXmlToModel(
  xml: string, key: string, name: string,
): DmnModelContent | null {
  const decisions: DmnDecision[] = [];
  const requirements: DrdRequirement[] = [];
  const readRequirements = (block: string, targetId: string) => {
    const kinds: [RequirementKind, string][] = [
      ['information', 'informationRequirement'],
      ['knowledge', 'knowledgeRequirement'],
      ['authority', 'authorityRequirement'],
    ];
    for (const [kind, tag] of kinds) {
      for (const match of block.matchAll(
        new RegExp(`<${tag}\\b([^>]*)>([\\s\\S]*?)</${tag}>`, 'g'),
      )) {
        const child = /<(?:requiredDecision|requiredInput|requiredKnowledge|requiredAuthority)\b[^>]*>/
          .exec(match[2])?.[0];
        if (!child) continue;
        requirements.push({
          id: attr(match[1], 'id') || nextDmnId('req'), kind,
          sourceId: hrefId(child), targetId,
        });
      }
    }
  };
  for (const match of xml.matchAll(/<decision\b([^>]*)>([\s\S]*?)<\/decision>/g)) {
    const table = parseDecisionTableBlock(match[2]);
    const id = attr(match[1], 'id') || nextDmnId('decision');
    decisions.push({
      ...(table ?? {
        hitPolicy: 'FIRST' as HitPolicy, inputs: [], outputs: [], rules: [],
      }),
      id, name: attr(match[1], 'name') || id,
    });
    readRequirements(match[2], id);
  }
  if (decisions.length === 0) {
    const table = parseDecisionTableBlock(xml);
    if (!table) return null;
    decisions.push({ ...table, id: key || 'decision', name: name || key });
  }
  // Vị trí từ DMNDI nếu có.
  const bounds = new Map<string, { x: number; y: number }>();
  for (const match of xml.matchAll(
    /<dmndi:DMNShape\b([^>]*)>([\s\S]*?)<\/dmndi:DMNShape>/g,
  )) {
    const ref = attr(match[1], 'dmnElementRef');
    const boundsTag = /<dc:Bounds\b[^>]*>/.exec(match[2])?.[0] ?? '';
    if (ref) {
      bounds.set(ref, {
        x: Number(attr(boundsTag, 'x')) || 60,
        y: Number(attr(boundsTag, 'y')) || 60,
      });
    }
  }
  const nodes: DrdNode[] = [];
  let inputIndex = 0;
  for (const match of xml.matchAll(/<inputData\b([^>]*?)(?:\/>|>([\s\S]*?)<\/inputData>)/g)) {
    // Bỏ <inputData href=.../> trong decisionService (không có id).
    const id = attr(match[1], 'id');
    if (!id) continue;
    const variableTag = /<variable\b[^>]*>/.exec(match[2] ?? '')?.[0] ?? '';
    nodes.push({
      id, kind: 'inputData', name: attr(match[1], 'name') || id,
      typeRef: attr(variableTag, 'typeRef') || 'string',
      ...(bounds.get(id) ?? { x: 60, y: 60 + inputIndex * 110 }),
    });
    inputIndex += 1;
    if (match[2]) readRequirements(match[2], id);
  }
  let knowledgeIndex = 0;
  for (const match of xml.matchAll(
    /<knowledgeSource\b([^>]*?)(?:\/>|>([\s\S]*?)<\/knowledgeSource>)/g,
  )) {
    const id = attr(match[1], 'id');
    if (!id) continue;
    nodes.push({
      id, kind: 'knowledgeSource', name: attr(match[1], 'name') || id,
      ...(bounds.get(id) ?? { x: 60, y: 340 + knowledgeIndex * 100 }),
    });
    knowledgeIndex += 1;
    if (match[2]) readRequirements(match[2], id);
  }
  decisions.forEach((decision, i) => {
    nodes.push({
      id: decision.id, kind: 'decision', name: decision.name,
      decisionId: decision.id,
      ...(bounds.get(decision.id) ?? { x: 360, y: 60 + i * 120 }),
    });
  });
  // decisionService: outputDecision -> outputDecisionIds.
  let decisionService: DmnDecisionService = {
    id: `${key || decisions[0].id}_service`,
    name: `${name || decisions[0].name} service`,
    outputDecisionIds: [primaryDecision({ decisions } as DmnModelContent, key).id],
    inputMappings: [],
  };
  const serviceMatch = /<decisionService\b([^>]*)>([\s\S]*?)<\/decisionService>/
    .exec(xml);
  if (serviceMatch) {
    const outputs = [...serviceMatch[2].matchAll(/<outputDecision\b[^>]*>/g)]
      .map((m) => hrefId(m[0]))
      .filter((id) => decisions.some((d) => d.id === id));
    decisionService = {
      ...decisionService,
      id: attr(serviceMatch[1], 'id') || decisionService.id,
      name: attr(serviceMatch[1], 'name') || decisionService.name,
      outputDecisionIds: outputs.length > 0 ? outputs : decisionService.outputDecisionIds,
    };
  }
  return ensureDrd({
    decisions, drd: { nodes, requirements }, decisionService,
  });
}

// --- dependency + evaluate decision service (frontend) ----------------------

/**
 * Dependency decision->decision: information requirement, input mapping
 * (biến nguồn là output của decision khác) và ngầm (expression input trùng
 * tên output của decision khác).
 */
export function decisionDependencies(
  model: DmnModelContent,
): Map<string, Set<string>> {
  const deps = new Map(model.decisions.map((d) => [d.id, new Set<string>()]));
  const nodeDecision = new Map(
    model.drd.nodes.filter((n) => n.kind === 'decision')
      .map((n) => [n.id, n.decisionId ?? n.id]),
  );
  for (const req of model.drd.requirements) {
    if (req.kind !== 'information') continue;
    const source = nodeDecision.get(req.sourceId);
    const target = nodeDecision.get(req.targetId);
    if (source && target && source !== target) deps.get(target)?.add(source);
  }
  const outputOwner = new Map<string, string>();
  for (const decision of model.decisions) {
    for (const output of decision.outputs) {
      if (output.name) outputOwner.set(output.name, decision.id);
    }
  }
  for (const mapping of model.decisionService.inputMappings) {
    const owner = outputOwner.get(mapping.sourceVariable);
    if (owner && owner !== mapping.targetDecisionId) {
      deps.get(mapping.targetDecisionId)?.add(owner);
    }
  }
  for (const decision of model.decisions) {
    for (const input of decision.inputs) {
      const owner = outputOwner.get(input.expression.trim().replace(/^\$\{|\}$/g, ''));
      if (owner && owner !== decision.id) deps.get(decision.id)?.add(owner);
    }
  }
  return deps;
}

/** Thứ tự evaluate (dependency trước); ném lỗi nếu vòng dependency. */
export function decisionEvaluationOrder(
  model: DmnModelContent,
): string[] {
  const deps = decisionDependencies(model);
  const outputs = model.decisionService.outputDecisionIds;
  const wanted = new Set<string>();
  const collect = (id: string) => {
    if (wanted.has(id)) return;
    wanted.add(id);
    deps.get(id)?.forEach(collect);
  };
  (outputs.length > 0 ? outputs : model.decisions.map((d) => d.id))
    .forEach(collect);
  const order: string[] = [];
  const state = new Map<string, 'visiting' | 'done'>();
  const visit = (id: string, path: string[]) => {
    if (state.get(id) === 'done') return;
    if (state.get(id) === 'visiting') {
      throw new Error(
        tr('dmn.decisionDependencyCycle', [[...path, id].join(' → ')]),
      );
    }
    state.set(id, 'visiting');
    deps.get(id)?.forEach((dep) => {
      if (wanted.has(dep)) visit(dep, [...path, id]);
    });
    state.set(id, 'done');
    order.push(id);
  };
  model.decisions.forEach((d) => {
    if (wanted.has(d.id)) visit(d.id, []);
  });
  return order;
}

function lookupVariable(
  variables: Record<string, unknown>, expression: string,
): unknown {
  const path = expression.trim().replace(/^\$\{([\s\S]*)\}$/, '$1').trim();
  if (!/^[A-Za-z_$][\w$]*(\.[A-Za-z_$][\w$]*)*$/.test(path)) return undefined;
  return path.split('.').reduce<unknown>(
    (value, part) => (value && typeof value === 'object'
      ? (value as Record<string, unknown>)[part] : undefined),
    variables,
  );
}

function parseLiteral(raw: string, variables: Record<string, unknown>): unknown {
  const text = raw.trim();
  if (text === '' || text === 'null') return null;
  if (/^".*"$/.test(text) || /^'.*'$/.test(text)) {
    return text.slice(1, -1).replace(/\\"/g, '"').replace(/\\'/g, "'");
  }
  if (text === 'true') return true;
  if (text === 'false') return false;
  if (/^-?\d+(\.\d+)?$/.test(text)) return Number(text);
  const fromVariable = lookupVariable(variables, text);
  return fromVariable !== undefined ? fromVariable : text;
}

function compareValues(actual: unknown, op: string, expected: unknown): boolean {
  if (typeof actual === 'number' && typeof expected === 'number') {
    switch (op) {
      case '>': return actual > expected;
      case '>=': return actual >= expected;
      case '<': return actual < expected;
      case '<=': return actual <= expected;
      case '!=': return actual !== expected;
      default: return actual === expected;
    }
  }
  const a = String(actual ?? '');
  const b = String(expected ?? '');
  switch (op) {
    case '>': return a > b;
    case '>=': return a >= b;
    case '<': return a < b;
    case '<=': return a <= b;
    case '!=': return actual !== expected;
    default: return actual === expected || a === b;
  }
}

function splitTopLevel(text: string): string[] {
  const parts: string[] = [];
  let depth = 0;
  let quote = '';
  let current = '';
  for (const char of text) {
    if (quote) {
      current += char;
      if (char === quote) quote = '';
    } else if (char === '"' || char === "'") {
      quote = char; current += char;
    } else if ('[('.includes(char)) { depth += 1; current += char; } else if ('])'.includes(char)) { depth -= 1; current += char; } else if (char === ',' && depth === 0) {
      parts.push(current); current = '';
    } else current += char;
  }
  if (current.trim()) parts.push(current);
  return parts;
}

/**
 * Unary test DMN rút gọn: rỗng/'-' khớp mọi, so sánh, khoảng [a..b],
 * danh sách a,b,c, not(...), literal. Đủ cho evaluate service ở frontend;
 * biểu thức JUEL phức tạp vẫn cần engine (decision chính qua backend).
 */
export function matchUnaryTest(
  entry: string, actual: unknown, variables: Record<string, unknown>,
): boolean {
  const text = entry.trim();
  if (text === '' || text === '-') return true;
  if (/^not\s*\(/i.test(text) && text.endsWith(')')) {
    return !matchUnaryTest(
      text.slice(text.indexOf('(') + 1, -1), actual, variables,
    );
  }
  const parts = splitTopLevel(text);
  if (parts.length > 1) {
    return parts.some((part) => matchUnaryTest(part, actual, variables));
  }
  const range = /^([[(])\s*(.+?)\s*\.\.\s*(.+?)\s*([\])])$/.exec(text);
  if (range) {
    const low = parseLiteral(range[2], variables);
    const high = parseLiteral(range[3], variables);
    const aboveLow = compareValues(actual, range[1] === '[' ? '>=' : '>', low);
    const belowHigh = compareValues(actual, range[4] === ']' ? '<=' : '<', high);
    return aboveLow && belowHigh;
  }
  const comparison = /^(>=|<=|!=|>|<|=)\s*(.+)$/.exec(text);
  if (comparison) {
    return compareValues(
      actual, comparison[1], parseLiteral(comparison[2], variables),
    );
  }
  if (text.includes('?')) {
    return matchUnaryTest(
      text.replace(/\?/g, JSON.stringify(actual ?? null)), true, variables,
    ) || compareValues(actual, '=', parseLiteral(text.replace('?', ''), variables));
  }
  return compareValues(actual, '=', parseLiteral(text, variables));
}

export interface DecisionEvaluation {
  decisionId: string;
  name: string;
  inputsUsed: Record<string, unknown>;
  matchedRuleIds: string[];
  /** Output của decision (object, hoặc list với COLLECT/RULE ORDER...). */
  outputs: Record<string, unknown> | Record<string, unknown>[];
  /** missingInput:/invalidInput:/noResult:/hitPolicyViolation: markers. */
  warnings: string[];
}

/**
 * One explicit blank/padding definition shared with the backend
 * (DmnRuntimeService.isBlankOrPadded): empty, or a leading/trailing
 * character that looks blank when pasting real data -- control/space
 * chars, every Unicode White_Space character (NBSP, em-space, narrow
 * NBSP, ideographic space, NEL, line/paragraph separators) and the
 * invisible format chars ZWSP/word-joiner/BOM. JS trim covers only
 * part of this set (it misses ZWSP/BOM), which let padded "HIGH"
 * slip past a != rule into APPROVE (wave-2 retest-2 reopen).
 * Internal characters are untouched ("LOW RISK" stays valid);
 * ZWNJ/ZWJ are meaningful joiners, deliberately not padding.
 */
const INVISIBLE_EDGE_PADDING =
  /^[\u0000-\u0020\u0085\u00a0\u1680\u2000-\u200b\u2028\u2029\u202f\u205f\u3000\u2060\ufeff]|[\u0000-\u0020\u0085\u00a0\u1680\u2000-\u200b\u2028\u2029\u202f\u205f\u3000\u2060\ufeff]$/;

function isBlankOrPaddedValue(value: string): boolean {
  return value === '' || INVISIBLE_EDGE_PADDING.test(value);
}

function normalizeEntry(entry: string): string {
  return entry.trim().replace(/\s+/g, ' ');
}

/**
 * Evaluate một bảng theo đúng hit policy DMN (docs Flowable): UNIQUE
 * chồng rule và ANY khác output là lỗi (kết quả rỗng + warning),
 * PRIORITY/OUTPUT ORDER xếp theo outputValues, thiếu biến đầu vào
 * thì không rule nào khớp (như engine) kèm warning missingInput.
 */
export function evaluateDecisionTable(
  decision: DmnDecision, variables: Record<string, unknown>,
): DecisionEvaluation {
  const warnings: string[] = [];
  const inputsUsed: Record<string, unknown> = {};
  const actuals = decision.inputs.map((input) => {
    const raw = lookupVariable(variables, input.expression);
    // String form of the declared type ("150", "true") is coerced
    // before matching, like the engine path; comparing text against
    // a numeric rule silently matched nothing (adversarial-1).
    const value = input.typeRef === 'number' && typeof raw === 'string'
      && /^-?\d+(\.\d+)?$/.test(raw) ? Number(raw)
      : input.typeRef === 'boolean' && (raw === 'true' || raw === 'false')
        ? raw === 'true' : raw;
    inputsUsed[input.expression || input.id] = value ?? null;
    const variable = input.expression.trim()
      .replace(/^\$\{([\s\S]*)\}$/, '$1').trim();
    // Blank/padded strings fail closed like the engine path: ""
    // is not a value and " HIGH " must not slip past != "HIGH".
    const blankOrPadded = typeof value === 'string'
      && isBlankOrPaddedValue(value);
    if (value === undefined) {
      warnings.push(`missingInput:${variable || input.id}`);
    } else if (value === null) {
      warnings.push(`missingInput:${variable || input.id}`);
    } else if (blankOrPadded
      || (input.typeRef === 'number'
        && typeof value !== 'number'
        && !(typeof value === 'string'
          && /^-?\d+(\.\d+)?$/.test(value)))
      || (input.typeRef === 'string' && typeof value !== 'string')
      || (input.typeRef === 'boolean' && typeof value !== 'boolean'
        && value !== 'true' && value !== 'false')) {
      warnings.push(`invalidInput:${variable || input.id}`);
    }
    return value;
  });
  // Fail closed like the engine path: missing/null/wrong-typed
  // required input never falls through a catch-all.
  const hasBadInput = warnings.some((w) => w.startsWith('missingInput:')
    || w.startsWith('invalidInput:'));
  const matched = hasBadInput ? [] : decision.rules.filter(
    (rule) => rule.inputEntries.every(
      (entry, i) => matchUnaryTest(entry, actuals[i], variables),
    ),
  );
  const toOutput = (rule: DmnRule): Record<string, unknown> => {
    const output: Record<string, unknown> = {};
    decision.outputs.forEach((column, i) => {
      if (column.name) {
        output[column.name] = parseLiteral(rule.outputEntries[i] ?? '', variables);
      }
    });
    return output;
  };
  const outputValues = decision.outputs[0]?.outputValues ?? [];
  const rank = (rule: DmnRule): number => {
    const entry = normalizeEntry(rule.outputEntries[0] ?? '');
    const index = outputValues
      .findIndex((value) => normalizeEntry(value) === entry);
    return index < 0 ? Number.MAX_SAFE_INTEGER : index;
  };
  let outputs: DecisionEvaluation['outputs'];
  let effective = matched;
  if (matched.length === 0) {
    warnings.push(`noResult:${decision.id}`);
    outputs = ['COLLECT', 'RULE ORDER', 'OUTPUT ORDER']
      .includes(decision.hitPolicy) ? [] : {};
    effective = [];
  } else if (decision.hitPolicy === 'UNIQUE' && matched.length > 1) {
    warnings.push('hitPolicyViolation:UNIQUE');
    outputs = {};
  } else if (decision.hitPolicy === 'ANY' && matched.length > 1
    && matched.some((rule) => JSON.stringify(toOutput(rule))
      !== JSON.stringify(toOutput(matched[0])))) {
    warnings.push('hitPolicyViolation:ANY');
    outputs = {};
  } else if (decision.hitPolicy === 'PRIORITY') {
    if (outputValues.length === 0) {
      warnings.push('outputValuesMissing:PRIORITY');
      outputs = {};
      effective = [];
    } else {
      const chosen = [...matched].sort((a, b) => rank(a) - rank(b))[0];
      outputs = toOutput(chosen);
      effective = [chosen];
    }
  } else if (decision.hitPolicy === 'OUTPUT ORDER') {
    if (outputValues.length === 0) {
      warnings.push('outputValuesMissing:OUTPUT ORDER');
      outputs = [];
      effective = [];
    } else {
      effective = [...matched].sort((a, b) => rank(a) - rank(b));
      outputs = effective.map(toOutput);
    }
  } else if (decision.hitPolicy === 'COLLECT' && decision.aggregation
    && decision.outputs.length > 0) {
    const name = decision.outputs[0].name;
    const values = matched.map((rule) => toOutput(rule)[name]);
    const numbers = values.filter((v): v is number => typeof v === 'number');
    if (decision.aggregation !== 'COUNT'
      && numbers.length !== values.length) {
      warnings.push(`aggregationTypeMismatch:${decision.aggregation}`);
    }
    const aggregated = decision.aggregation === 'COUNT' ? matched.length
      : numbers.length === 0 ? null
        : decision.aggregation === 'SUM' ? numbers.reduce((a, b) => a + b, 0)
          : decision.aggregation === 'MIN' ? Math.min(...numbers)
            : Math.max(...numbers);
    outputs = { [name]: aggregated };
  } else if (['COLLECT', 'RULE ORDER'].includes(decision.hitPolicy)) {
    outputs = matched.map(toOutput);
  } else {
    outputs = toOutput(matched[0]);
    if (decision.hitPolicy === 'FIRST') effective = matched.slice(0, 1);
  }
  return {
    decisionId: decision.id, name: decision.name, inputsUsed,
    matchedRuleIds: effective.map((r) => r.id), outputs, warnings,
  };
}

export interface DecisionServiceEvaluation {
  order: string[];
  steps: DecisionEvaluation[];
  warnings: string[];
  /** Output gộp của các output decision (list thì giữ list theo tên biến). */
  outputs: Record<string, unknown>;
  variables: Record<string, unknown>;
}

/**
 * Evaluate decision service ở frontend: dependency trước, input mapping
 * gán vào pool biến, output từng decision gộp vào pool cho decision sau.
 */
export function evaluateDecisionService(
  model: DmnModelContent, variables: Record<string, unknown>,
): DecisionServiceEvaluation {
  const order = decisionEvaluationOrder(model);
  const pool: Record<string, unknown> = { ...variables };
  const steps: DecisionEvaluation[] = [];
  const byId = new Map(model.decisions.map((d) => [d.id, d]));
  for (const decisionId of order) {
    const decision = byId.get(decisionId);
    if (!decision) continue;
    for (const mapping of model.decisionService.inputMappings
      .filter((m) => m.targetDecisionId === decisionId)) {
      if (mapping.sourceVariable in pool) {
        pool[mapping.targetVariable] = pool[mapping.sourceVariable];
      }
    }
    const step = evaluateDecisionTable(decision, pool);
    steps.push(step);
    const rows = Array.isArray(step.outputs) ? step.outputs : [step.outputs];
    for (const row of rows) {
      for (const [name, value] of Object.entries(row)) {
        if (Array.isArray(step.outputs) && rows.length > 1) {
          const existing = Array.isArray(pool[name]) ? pool[name] as unknown[] : [];
          pool[name] = [...existing, value];
        } else {
          pool[name] = value;
        }
      }
    }
  }
  const outputIds = model.decisionService.outputDecisionIds.length > 0
    ? model.decisionService.outputDecisionIds : order;
  const outputs: Record<string, unknown> = {};
  for (const step of steps.filter((s) => outputIds.includes(s.decisionId))) {
    if (Array.isArray(step.outputs)) {
      for (const row of step.outputs) {
        for (const [name, value] of Object.entries(row)) {
          const existing = Array.isArray(outputs[name])
            ? outputs[name] as unknown[] : [];
          outputs[name] = [...existing, value];
        }
      }
    } else {
      Object.assign(outputs, step.outputs);
    }
  }
  const warnings = [...new Set(steps.flatMap((step) => step.warnings))];
  return { order, steps, outputs, variables: pool, warnings };
}

/** Problem cục bộ cho cả model (mọi bảng + DRD + service). */
export function dmnModelLocalProblems(model: DmnModelContent): string[] {
  const problems: string[] = [];
  for (const decision of model.decisions) {
    for (const problem of dmnLocalProblems(decision)) {
      problems.push(`${decision.name}: ${problem}`);
    }
  }
  const nodeById = new Map(model.drd.nodes.map((n) => [n.id, n]));
  for (const req of model.drd.requirements) {
    const source = nodeById.get(req.sourceId);
    const target = nodeById.get(req.targetId);
    if (!source || !target) {
      problems.push(tr('dmn.requirementPointsToANodeThatDoes', [req.id]));
    } else if (!requirementAllowed(req.kind, source, target)) {
      problems.push(
        tr('dmn.requirementIsInvalid', [req.kind, source.name, target.name]),
      );
    }
  }
  try {
    decisionEvaluationOrder(model);
  } catch (e) {
    problems.push(e instanceof Error ? e.message : String(e));
  }
  return problems;
}
