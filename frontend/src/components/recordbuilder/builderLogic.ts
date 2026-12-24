import type {
  PolicyGrant,
  RecordActionDraft,
  RecordFieldDef,
  RecordTypeDefinition,
  StateTransitionDef,
} from '../../api/recordBuilder';

/**
 * Logic thuần của builder GĐ6 (đội A): sinh JSON định nghĩa/hành
 * động/predicate từ form chọn trường + toán tử + giá trị. Người
 * thiết kế không gõ biểu thức/JSON; biểu thức và AST predicate là
 * dạng lưu trữ sinh tại đây, hiện lại dạng câu đọc được.
 */

export type ConditionOperator =
  | 'eq' | 'ne' | 'lt' | 'le' | 'gt' | 'ge' | 'in' | 'isNull' | 'isNotNull';

export interface Condition {
  field: string;
  operator: ConditionOperator;
  valueSource: 'constant' | 'subjectAttr';
  value: string;
}

/** Thuộc tính chủ thể trong allowlist GĐ5 (đóng băng). */
export const SUBJECT_ATTRS = [
  'userId', 'groups', 'region', 'employeeId', 'managerId', 'orgUnit',
] as const;

export const POLICY_OPERATIONS = [
  'read', 'create', 'update', 'delete', 'transition', 'export',
  'aggregate', 'search',
] as const;

export const MAX_GRANTS = 512;

/** Mã tự sinh từ nhãn (bỏ dấu tiếng Việt), sửa được trước publish đầu. */
export function slugifyCode(label: string): string {
  const ascii = label
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/đ/g, 'd')
    .replace(/Đ/g, 'D')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '_')
    .replace(/^_+|_+$/g, '');
  if (!ascii) return '';
  return /^[a-z]/.test(ascii) ? ascii : `x_${ascii}`;
}

export function emptyField(name: string, order: number): RecordFieldDef {
  return {
    name,
    typeRef: 'string',
    kind: 'SCALAR',
    required: false,
    unique: false,
    indexed: false,
    searchable: false,
    aggregatable: false,
    defaultExpression: null,
    computedExpression: null,
    pattern: null,
    minValue: null,
    maxValue: null,
    requiredWhen: null,
    reference: null,
    child: null,
    labels: {},
    order,
    projectable: false,
    sensitive: false,
    movement: null,
    rollup: null,
  };
}

export type StarterTemplate = 'blank' | 'catalog' | 'document' | 'movement';

/** Mẫu khởi đầu §4.1: chỉ là định nghĩa nháp, publish qua validator như thường. */
export function starterDefinition(
  template: StarterTemplate,
  typeKey: string,
  labels: Record<string, string>,
): RecordTypeDefinition {
  const base: RecordTypeDefinition = {
    tenantId: null,
    typeKey,
    version: 0,
    status: 'DRAFT',
    dictionaryKey: null,
    fields: [],
    allowedGroups: [],
    initialStatus: 'active',
    contentHash: null,
    labels,
    transitions: [],
    constraints: [],
    lockedStatuses: [],
  };
  if (template === 'catalog') {
    base.fields = [
      { ...emptyField('code', 0), required: true, unique: true, indexed: true,
        labels: { vi: 'Mã', en: 'Code' } },
      { ...emptyField('name', 1), required: true, searchable: true,
        labels: { vi: 'Tên', en: 'Name' } },
    ];
  } else if (template === 'document') {
    base.initialStatus = 'draft';
    base.fields = [
      { ...emptyField('code', 0), required: true, unique: true, indexed: true,
        labels: { vi: 'Số chứng từ', en: 'Document number' } },
      { ...emptyField('lines', 1), kind: 'CHILD_COLLECTION', typeRef: null,
        child: { childTypeKey: `${typeKey}_line`, orderBy: null },
        labels: { vi: 'Dòng chi tiết', en: 'Lines' } },
      { ...emptyField('total', 2), typeRef: 'decimal', aggregatable: true,
        computedExpression: { source: 'sum(lines.amount)', version: 2 },
        labels: { vi: 'Tổng tiền', en: 'Total' } },
    ];
    base.transitions = [{
      name: 'approve', fromStatuses: ['draft'], toStatus: 'approved',
      guardExpression: 'sum(lines.amount) > 0',
      labels: { vi: 'Duyệt', en: 'Approve' }, callerGroups: [],
      actionOnly: false,
    }];
  } else if (template === 'movement') {
    base.fields = [
      { ...emptyField('code', 0), required: true, unique: true, indexed: true,
        labels: { vi: 'Mã', en: 'Code' } },
      { ...emptyField('name', 1), required: true, searchable: true,
        labels: { vi: 'Tên', en: 'Name' } },
      { ...emptyField('balance', 2), typeRef: 'decimal', aggregatable: true,
        movement: {
          scale: 2, minBalance: '0', maxBalance: null, guard: null,
          guardMessage: null, allowGuardOverride: null,
          reversalGuard: 'enforce',
        },
        labels: { vi: 'Số dư', en: 'Balance' } },
    ];
  }
  return base;
}

/** Kiểu trường chọn từ danh mục đóng băng §4.2 → kind/typeRef lưu trữ. */
export type FieldChoice =
  | 'text' | 'decimal' | 'integer' | 'date' | 'boolean' | 'enum'
  | 'reference' | 'child' | 'relation';

export function fieldChoiceOf(field: RecordFieldDef): FieldChoice {
  if (field.kind === 'REFERENCE') return 'reference';
  if (field.kind === 'CHILD_COLLECTION') return 'child';
  if (field.kind === 'RELATION') return 'relation';
  switch (field.typeRef) {
    case 'decimal': case 'double': case 'float': return 'decimal';
    case 'integer': case 'long': return 'integer';
    case 'date': return 'date';
    case 'boolean': return 'boolean';
    case 'string': case null: case undefined: return 'text';
    default: return 'enum';
  }
}

export function applyFieldChoice(
  field: RecordFieldDef, choice: FieldChoice, enumTypeRef?: string,
): RecordFieldDef {
  const next = { ...field, reference: null, child: null };
  switch (choice) {
    case 'text': return { ...next, kind: 'SCALAR', typeRef: 'string' };
    case 'decimal': return { ...next, kind: 'SCALAR', typeRef: 'decimal' };
    case 'integer': return { ...next, kind: 'SCALAR', typeRef: 'integer' };
    case 'date': return { ...next, kind: 'SCALAR', typeRef: 'date' };
    case 'boolean': return { ...next, kind: 'SCALAR', typeRef: 'boolean' };
    case 'enum':
      return { ...next, kind: 'SCALAR', typeRef: enumTypeRef || field.typeRef || '' };
    case 'reference':
      return { ...next, kind: 'REFERENCE', typeRef: null,
        reference: field.reference ?? { targetTypeKey: '', onDelete: 'BLOCK' } };
    case 'relation':
      return { ...next, kind: 'RELATION', typeRef: null,
        reference: field.reference ?? { targetTypeKey: '', onDelete: 'BLOCK' } };
    case 'child':
      return { ...next, kind: 'CHILD_COLLECTION', typeRef: null,
        child: field.child ?? { childTypeKey: '', orderBy: null } };
  }
}

/**
 * Biểu thức tính tự động từ chọn trường nguồn + phép (§4.2).
 * Dòng con: sum(lines.amount); trường cùng bản ghi: a + b / a * b.
 */
export function computedExpression(
  fn: 'sum' | 'count' | 'avg' | 'min' | 'max' | 'add' | 'multiply',
  source: string,
  second?: string,
): string {
  if (fn === 'add') return second ? `${source} + ${second}` : source;
  if (fn === 'multiply') return second ? `${source} * ${second}` : source;
  return `${fn}(${source})`;
}

const EXPR_OP: Partial<Record<ConditionOperator, string>> = {
  eq: '==', ne: '!=', lt: '<', le: '<=', gt: '>', ge: '>=',
};

function literal(value: string, field?: RecordFieldDef): string {
  if (field && (field.typeRef === 'decimal' || field.typeRef === 'integer'
      || field.typeRef === 'long' || field.typeRef === 'double')) {
    return /^-?\d+(\.\d+)?$/.test(value.trim()) ? value.trim() : '0';
  }
  if (field?.typeRef === 'boolean') return value === 'true' ? 'true' : 'false';
  return `'${value.replace(/\\/g, '\\\\').replace(/'/g, "\\'")}'`;
}

/**
 * Điều kiện chọn trường+toán tử+giá trị → biểu thức guard/when.
 * `recordPrefix`: '$record.' cho guard vòng đời/hành động,
 * '' cho biểu thức trên chính bản ghi. Thuộc tính người dùng chỉ
 * userId/groups có biến biểu thức ($currentUser); thuộc tính khác
 * thuộc predicate chính sách, không sinh biểu thức giả.
 */
export function conditionToExpression(
  condition: Condition,
  fields: RecordFieldDef[],
  recordPrefix = '$record.',
): string | null {
  if (!condition.field) return null;
  const field = fields.find((f) => f.name === condition.field);
  const lhs = `${recordPrefix}${condition.field}`;
  if (condition.operator === 'isNull') return `${lhs} == null`;
  if (condition.operator === 'isNotNull') return `${lhs} != null`;
  const op = EXPR_OP[condition.operator];
  if (!op) return null;
  if (condition.valueSource === 'subjectAttr') {
    if (condition.value === 'userId') return `${lhs} ${op} $currentUser`;
    return null;
  }
  if (condition.value === '') return null;
  return `${lhs} ${op} ${literal(condition.value, field)}`;
}

export interface PredicateNode {
  op: 'true' | 'and' | 'or' | 'not' | 'cmp';
  args?: PredicateNode[];
  field?: string;
  cmp?: ConditionOperator;
  value?: unknown;
  subjectAttr?: string;
}

function predicateValue(condition: Condition, field?: RecordFieldDef): unknown {
  const raw = condition.value.trim();
  if (condition.operator === 'in') {
    return raw.split(',').map((part) => part.trim()).filter(Boolean)
      .map((part) => coerceValue(part, field));
  }
  return coerceValue(raw, field);
}

function coerceValue(raw: string, field?: RecordFieldDef): unknown {
  if (field?.typeRef === 'boolean') return raw === 'true';
  // Số thập phân giữ dạng chuỗi chính xác (GĐ5 §3), không float.
  return raw;
}

/** Điều kiện → nút AST predicate hàng GĐ5 (§3, hình dạng đóng băng). */
export function conditionToPredicate(
  condition: Condition, fields: RecordFieldDef[],
): PredicateNode | null {
  if (!condition.field) return null;
  const field = fields.find((f) => f.name === condition.field);
  if (condition.operator === 'isNull' || condition.operator === 'isNotNull') {
    return { op: 'cmp', field: condition.field, cmp: condition.operator };
  }
  if (condition.valueSource === 'subjectAttr') {
    if (!(SUBJECT_ATTRS as readonly string[]).includes(condition.value)) {
      return null;
    }
    return {
      op: 'cmp', field: condition.field, cmp: condition.operator,
      subjectAttr: condition.value,
    };
  }
  if (condition.value.trim() === '') return null;
  return {
    op: 'cmp', field: condition.field, cmp: condition.operator,
    value: predicateValue(condition, field),
  };
}

/** Ghép nhiều điều kiện bằng VÀ/HOẶC, phủ định từng điều kiện nếu chọn. */
export function conditionsToPredicate(
  rows: { condition: Condition; negate: boolean }[],
  joiner: 'and' | 'or',
  fields: RecordFieldDef[],
): string | null {
  const nodes: PredicateNode[] = [];
  for (const row of rows) {
    const node = conditionToPredicate(row.condition, fields);
    if (!node) continue;
    nodes.push(row.negate ? { op: 'not', args: [node] } : node);
  }
  if (nodes.length === 0) return null;
  if (nodes.length === 1) return JSON.stringify(nodes[0]);
  return JSON.stringify({ op: joiner, args: nodes });
}

/** Đọc predicate đã lưu về dạng điều kiện để sửa lại bằng form. */
export function predicateToConditions(
  json: string | null | undefined,
): { rows: { condition: Condition; negate: boolean }[]; joiner: 'and' | 'or' } {
  const empty = { rows: [], joiner: 'and' as const };
  if (!json || !json.trim()) return empty;
  let root: PredicateNode;
  try {
    root = JSON.parse(json) as PredicateNode;
  } catch {
    return empty;
  }
  const toRow = (node: PredicateNode, negate: boolean) => {
    if (node.op === 'not' && node.args?.length === 1) {
      return toRow(node.args[0], !negate);
    }
    if (node.op !== 'cmp' || !node.field || !node.cmp) return null;
    const value = node.subjectAttr
      ?? (Array.isArray(node.value)
        ? node.value.map(String).join(', ')
        : node.value === undefined || node.value === null
          ? '' : String(node.value));
    return {
      negate,
      condition: {
        field: node.field,
        operator: node.cmp,
        valueSource: node.subjectAttr ? 'subjectAttr' as const : 'constant' as const,
        value,
      },
    };
  };
  if (root.op === 'and' || root.op === 'or') {
    const rows = (root.args ?? [])
      .map((node) => toRow(node, false))
      .filter((row): row is NonNullable<typeof row> => row !== null);
    return { rows, joiner: root.op };
  }
  const row = toRow(root, false);
  return row ? { rows: [row], joiner: 'and' } : empty;
}

export function isAlwaysTruePredicate(json: string | null | undefined): boolean {
  if (!json || !json.trim()) return true;
  try {
    return (JSON.parse(json) as PredicateNode).op === 'true';
  } catch {
    return false;
  }
}

/** Cảnh báo §4.5: predicate luôn đúng + export trên loại có sensitive. */
export function grantWarnings(
  grant: PolicyGrant,
  definition: RecordTypeDefinition | undefined,
  knownSubjectKeys: Set<string> | null,
): ('alwaysTrueExport' | 'orphanGrant')[] {
  const warnings: ('alwaysTrueExport' | 'orphanGrant')[] = [];
  const hasSensitive = definition?.fields.some((f) => f.sensitive) ?? false;
  if (isAlwaysTruePredicate(grant.rowPredicate)
      && grant.operations.includes('export') && hasSensitive) {
    warnings.push('alwaysTrueExport');
  }
  if (knownSubjectKeys && grant.subject.key
      && !knownSubjectKeys.has(grant.subject.key)) {
    warnings.push('orphanGrant');
  }
  return warnings;
}

/** Grant sinh sẵn từ allowedGroups của loại (§4.5, chỉ để rà soát). */
export function legacyGrants(
  definitions: RecordTypeDefinition[],
): PolicyGrant[] {
  const grants: PolicyGrant[] = [];
  for (const definition of definitions) {
    for (const group of definition.allowedGroups ?? []) {
      grants.push({
        subject: { kind: 'group', key: group },
        typeKey: definition.typeKey,
        operations: ['read', 'create', 'update', 'delete', 'transition'],
        rowPredicate: null,
        fields: { default: 'write', overrides: {} },
        actions: [],
      });
    }
  }
  return grants;
}

/** Hash nội dung nháp để khoá publish theo mô phỏng (§3.1). */
export function draftHash(value: unknown): string {
  const text = JSON.stringify(value) ?? '';
  let hash = 5381;
  for (let i = 0; i < text.length; i += 1) {
    hash = ((hash << 5) + hash + text.charCodeAt(i)) >>> 0;
  }
  return `draft-${hash.toString(16)}-${text.length}`;
}

/** Phạm vi dữ liệu hành động tự suy (§4.4): loại × thao tác × trường. */
export interface ActionScopeRow {
  typeKey: string;
  operation: string;
  fields: string[];
}

export function actionScope(action: RecordActionDraft): ActionScopeRow[] {
  const rows = new Map<string, ActionScopeRow>();
  const add = (typeKey: string | null | undefined, operation: string,
    fields: string[] = []) => {
    const key = `${typeKey ?? action.targetTypeKey ?? ''}|${operation}`;
    const row = rows.get(key) ?? {
      typeKey: typeKey ?? action.targetTypeKey ?? '', operation, fields: [],
    };
    for (const field of fields) {
      if (!row.fields.includes(field)) row.fields.push(field);
    }
    rows.set(key, row);
  };
  const valueFields = (values: unknown): string[] =>
    values && typeof values === 'object'
      ? Object.keys(values as Record<string, unknown>) : [];
  const visit = (step: Record<string, unknown>) => {
    switch (step.kind) {
      case 'create':
        add(step.typeKey as string, 'create', valueFields(step.fieldValues));
        break;
      case 'update':
        add(step.typeKey as string, 'update', valueFields(step.fieldValues));
        break;
      case 'delete': add(step.typeKey as string, 'delete'); break;
      case 'transition':
        add(step.typeKey as string, 'transition',
          step.transitionName ? [String(step.transitionName)] : []);
        break;
      case 'appendMovement':
        add(step.typeKey as string, 'update', valueFields(step.deltas));
        break;
      case 'reverseMovementsOf': add(action.targetTypeKey, 'update'); break;
      case 'forEach':
        if (step.inner && typeof step.inner === 'object') {
          visit(step.inner as Record<string, unknown>);
        }
        break;
      default: break;
    }
  };
  action.steps.forEach((step) => visit(step));
  return [...rows.values()];
}

/** Diff hai phiên bản định nghĩa dạng bảng trường thay đổi (§4.6). */
export interface DefinitionDiffRow {
  name: string;
  change: 'added' | 'removed' | 'changed';
  detail: string;
}

export function definitionDiff(
  before: RecordTypeDefinition, after: RecordTypeDefinition,
): DefinitionDiffRow[] {
  const rows: DefinitionDiffRow[] = [];
  const beforeFields = new Map(before.fields.map((f) => [f.name, f]));
  const afterFields = new Map(after.fields.map((f) => [f.name, f]));
  for (const [name, field] of afterFields) {
    const old = beforeFields.get(name);
    if (!old) {
      rows.push({ name, change: 'added', detail: field.kind });
    } else if (JSON.stringify(old) !== JSON.stringify(field)) {
      const parts: string[] = [];
      if (old.typeRef !== field.typeRef || old.kind !== field.kind) {
        parts.push(`${old.kind}/${old.typeRef ?? ''} → ${field.kind}/${field.typeRef ?? ''}`);
      }
      if (old.required !== field.required) {
        parts.push(field.required ? 'required' : 'optional');
      }
      if (old.sensitive !== field.sensitive) {
        parts.push(field.sensitive ? 'sensitive' : 'not sensitive');
      }
      rows.push({ name, change: 'changed', detail: parts.join(', ') || 'changed' });
    }
  }
  for (const name of beforeFields.keys()) {
    if (!afterFields.has(name)) {
      rows.push({ name, change: 'removed', detail: '' });
    }
  }
  const beforeTransitions = new Set(
    (before.transitions ?? []).map((t) => t.name));
  for (const transition of after.transitions ?? []) {
    if (!beforeTransitions.has(transition.name)) {
      rows.push({
        name: transition.name, change: 'added',
        detail: `${transition.fromStatuses.join(',')} → ${transition.toStatus}`,
      });
    }
  }
  return rows;
}

/** Trạng thái vòng đời suy từ chuyển đổi; cuối = đích không có cạnh ra. */
export function lifecycleStatuses(
  definition: RecordTypeDefinition,
): { status: string; locked: boolean; initial: boolean }[] {
  const initial = definition.initialStatus || 'active';
  const all = new Set<string>([initial]);
  const sources = new Set<string>();
  const targets = new Set<string>();
  for (const transition of definition.transitions ?? []) {
    transition.fromStatuses.forEach((s) => { all.add(s); sources.add(s); });
    all.add(transition.toStatus);
    targets.add(transition.toStatus);
  }
  return [...all].map((status) => ({
    status,
    initial: status === initial,
    locked: targets.has(status) && !sources.has(status)
      && (definition.transitions ?? []).length > 0,
  }));
}

export function emptyTransition(): StateTransitionDef {
  return {
    name: '', fromStatuses: [], toStatus: '', guardExpression: null,
    labels: {}, callerGroups: [], actionOnly: false,
  };
}

/** Người thiết kế: admin/designer; thành viên allowedGroups không publish. */
export function designerAccess(groups: string): {
  isAdmin: boolean; isDesigner: boolean; groupSet: Set<string>;
} {
  const groupSet = new Set(
    groups.split(',').map((g) => g.trim()).filter(Boolean));
  const isAdmin = groupSet.has('admin');
  return { isAdmin, isDesigner: isAdmin || groupSet.has('designer'), groupSet };
}
