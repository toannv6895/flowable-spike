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
}

export interface DmnOutput {
  id: string;
  label: string;
  /** Tên biến kết quả, vd `approved`. */
  name: string;
  typeRef: string;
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
      { id: 'input_salary', label: 'Salary', expression: 'salary', typeRef: 'number' },
      { id: 'input_riskTier', label: 'Risk tier', expression: 'riskTier', typeRef: 'string' },
    ],
    outputs: [
      { id: 'output_approved', label: 'Approved', name: 'approved', typeRef: 'boolean' },
      { id: 'output_decision', label: 'Decision', name: 'decision', typeRef: 'string' },
    ],
    rules: [
      {
        id: 'rule_1',
        inputEntries: ['>= 5000', '"low"'],
        outputEntries: ['true', '"approved"'],
      },
      {
        id: 'rule_2',
        inputEntries: ['>= 3000', ''],
        outputEntries: ['true', '"manualReview"'],
      },
      {
        id: 'rule_3',
        inputEntries: ['', ''],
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
  }));
  const outputs = (record.outputs as Record<string, unknown>[]).map((output, i) => ({
    id: String(output.id ?? `output_${i + 1}`),
    label: String(output.label ?? ''),
    name: String(output.name ?? ''),
    typeRef: String(output.typeRef ?? 'string'),
  }));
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
      + ` id="definitions_${escapeXml(key)}" name="${escapeXml(name || key)}"`
      + ' namespace="http://flowable.org/dmn">',
    `  <decision id="${escapeXml(key)}" name="${escapeXml(name || key)}">`,
    `    <decisionTable id="decisionTable_${escapeXml(key)}"`
      + ` hitPolicy="${content.hitPolicy}"${aggregation}>`,
  ];
  for (const input of content.inputs) {
    lines.push(
      `      <input id="${escapeXml(input.id)}" label="${escapeXml(input.label)}">`,
      `        <inputExpression id="${escapeXml(input.id)}_expression"`
        + ` typeRef="${escapeXml(input.typeRef || 'string')}">`,
      `          <text>${escapeXmlText(input.expression)}</text>`,
      '        </inputExpression>',
      '      </input>',
    );
  }
  for (const output of content.outputs) {
    lines.push(
      `      <output id="${escapeXml(output.id)}" label="${escapeXml(output.label)}"`
        + ` name="${escapeXml(output.name)}"`
        + ` typeRef="${escapeXml(output.typeRef || 'string')}"/>`,
    );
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
 * Đọc DMN XML (import file / definition chỉ có xml) về content.
 * Parser regex đủ cho decision table một decision như editor sinh ra
 * và file export từ Flowable; không phải XML parser tổng quát.
 */
export function dmnXmlToContent(xml: string): DmnContent | null {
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
    inputs.push({
      id: attr(match[1], 'id') || nextDmnId('input'),
      label: attr(match[1], 'label'),
      expression: textOf(match[2]),
      typeRef: attr(expressionTag, 'typeRef') || 'string',
    });
  }
  const outputs: DmnOutput[] = [];
  for (const match of xml.matchAll(/<output\b([^>]*?)\/>/g)) {
    outputs.push({
      id: attr(match[1], 'id') || nextDmnId('output'),
      label: attr(match[1], 'label'),
      name: attr(match[1], 'name'),
      typeRef: attr(match[1], 'typeRef') || 'string',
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

/** Kiểm tra nhanh phía client trước khi gọi validate backend. */
export function dmnLocalProblems(content: DmnContent): string[] {
  const problems: string[] = [];
  if (content.inputs.length === 0) problems.push('Chưa có input nào.');
  if (content.outputs.length === 0) problems.push('Chưa có output nào.');
  if (content.rules.length === 0) problems.push('Chưa có rule nào.');
  content.inputs.forEach((input, i) => {
    if (!input.expression.trim()) {
      problems.push(`Input ${i + 1} (${input.label || input.id}) thiếu expression.`);
    }
  });
  content.outputs.forEach((output, i) => {
    if (!output.name.trim()) {
      problems.push(`Output ${i + 1} (${output.label || output.id}) thiếu tên biến.`);
    }
  });
  return problems;
}
