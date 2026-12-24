import { t as tr } from '../i18n';
import { Condition, ConditionNode } from './schema';
import {
  ExpressionSemanticsVersion, SchemaViewV2, checkExpressionV2,
  evaluateExpressionV2, expressionValueToFormValue,
  expressionVariablesV2, isValidExpressionV2,
} from './expressionV2';

export {
  Decimal, ExprDate, ExprTimestamp, ExpressionErrorV2,
  checkExpressionV2, decimalFromFormValue, evaluateExpressionV2,
  expressionValueToFormValue,
} from './expressionV2';
export type {
  ExprTypeV2, ExpressionSemanticsVersion, SchemaViewV2,
} from './expressionV2';

/**
 * Cờ phiên bản ngữ nghĩa biểu thức (core generic GĐ1): form/định
 * nghĩa cũ không có cờ giữ evaluator v1 nguyên trạng; form mới mang
 * expressionSemanticsVersion: 2 dùng evaluator decimal BigInt +
 * null lan truyền + kiểu chặt + tổng hợp dòng con (expressionV2.ts,
 * hợp đồng contracts/expression/corpus.json). Mặc định ở đây là v1
 * để mọi caller cũ không đổi hành vi im lặng.
 */
export interface ExpressionOptions {
  semanticsVersion?: ExpressionSemanticsVersion;
  /** Đồng hồ tiêm cho $now ở v2. */
  now?: Date | string;
}

function isV2(options?: ExpressionOptions): boolean {
  return options?.semanticsVersion === 2;
}

// Biểu thức an toàn dùng chung (computed/defaultValue/assign/custom
// validation/script nút): parser + evaluator tự viết, KHÔNG eval/Function.
// File này là evaluator v1 (form cũ) + điểm dispatch theo cờ phiên
// bản sang evaluator v2 (expressionV2.ts) cho form mới.
// Chỉ: literal số/'chuỗi'/true/false/null, biến trần, $temp.x,
// $currentUser.id, $route.x, + - * / % (nối chuỗi +), == != > >= < <=,
// && || !, ternary ?:, ngoặc, hàm len/upper/lower/coalesce/round/abs/
// min/max. Chặn constructor/__proto__/prototype, ';', gán, hàm lạ,
// truy cập thuộc tính của literal/giá trị tính toán.

export type ExprScope = Record<string, unknown>;

export const MAX_EXPRESSION_LENGTH = 1000;
const MAX_DEPTH = 32;
const MAX_NODES = 256;

const FORBIDDEN_SEGMENTS = new Set([
  'constructor', '__proto__', 'prototype',
]);

const RESERVED_IDENTS = new Set([
  'this', 'new', 'function', 'return', 'var', 'let', 'const', 'typeof',
  'instanceof', 'in', 'of', 'delete', 'void', 'yield', 'await', 'class',
]);

const FUNCTIONS = new Set([
  'len', 'upper', 'lower', 'coalesce', 'round', 'abs', 'min', 'max',
]);

export class ExpressionError extends Error {}

type Token =
  | { kind: 'number'; value: number }
  | { kind: 'string'; value: string }
  | { kind: 'ident'; value: string }
  | { kind: 'op'; value: string }
  | { kind: 'end' };

function tokenize(text: string): Token[] {
  const tokens: Token[] = [];
  let i = 0;
  while (i < text.length) {
    const ch = text[i];
    if (ch === ' ' || ch === '\t' || ch === '\n' || ch === '\r') { i += 1; continue; }
    if (/[0-9]/.test(ch) || (ch === '.' && /[0-9]/.test(text[i + 1] ?? ''))) {
      const match = /^(?:\d+(?:\.\d+)?|\.\d+)(?:[eE][+-]?\d+)?/.exec(text.slice(i));
      if (!match) throw new ExpressionError(tr('form.invalidNumberAt', [i]));
      tokens.push({ kind: 'number', value: Number(match[0]) });
      i += match[0].length;
      continue;
    }
    if (ch === "'" || ch === '"') {
      let value = '';
      i += 1;
      let closed = false;
      while (i < text.length) {
        const c = text[i];
        if (c === '\\') {
          const next = text[i + 1];
          if (next === undefined) break;
          value += next === 'n' ? '\n' : next === 't' ? '\t' : next;
          i += 2;
        } else if (c === ch) {
          closed = true;
          i += 1;
          break;
        } else {
          value += c;
          i += 1;
        }
      }
      if (!closed) throw new ExpressionError(tr('form.unclosedStringQuote'));
      tokens.push({ kind: 'string', value });
      continue;
    }
    if (/[A-Za-z_$]/.test(ch)) {
      const match = /^[A-Za-z_$][A-Za-z0-9_$]*/.exec(text.slice(i))!;
      tokens.push({ kind: 'ident', value: match[0] });
      i += match[0].length;
      continue;
    }
    const three = text.slice(i, i + 3);
    if (three === '===' || three === '!==') {
      tokens.push({ kind: 'op', value: three === '===' ? '==' : '!=' });
      i += 3;
      continue;
    }
    const two = text.slice(i, i + 2);
    if (['==', '!=', '>=', '<=', '&&', '||'].includes(two)) {
      tokens.push({ kind: 'op', value: two });
      i += 2;
      continue;
    }
    if ('+-*/%()<>!?:.,'.includes(ch)) {
      tokens.push({ kind: 'op', value: ch });
      i += 1;
      continue;
    }
    // ';', '=', '[', ']', '{', '}', '`', '&', '|', ... đều bị chặn.
    throw new ExpressionError(tr('form.characterNotAllowed', [ch]));
  }
  tokens.push({ kind: 'end' });
  return tokens;
}

type Node =
  | { kind: 'literal'; value: unknown }
  | { kind: 'path'; parts: string[] }
  | { kind: 'unary'; op: string; arg: Node }
  | { kind: 'binary'; op: string; left: Node; right: Node }
  | { kind: 'ternary'; cond: Node; then: Node; otherwise: Node }
  | { kind: 'call'; name: string; args: Node[] };

class Parser {
  private pos = 0;
  private nodes = 0;

  constructor(private tokens: Token[]) {}

  private peek(): Token { return this.tokens[this.pos]; }

  private next(): Token { return this.tokens[this.pos++]; }

  private expectOp(op: string): void {
    const token = this.next();
    if (token.kind !== 'op' || token.value !== op) {
      throw new ExpressionError(tr('form.missing', [op]));
    }
  }

  private count(): void {
    this.nodes += 1;
    if (this.nodes > MAX_NODES) {
      throw new ExpressionError(tr('form.expressionTooComplex'));
    }
  }

  parse(): Node {
    const node = this.parseTernary(0);
    if (this.peek().kind !== 'end') {
      throw new ExpressionError(tr('form.trailingCharactersInExpression'));
    }
    return node;
  }

  private parseTernary(depth: number): Node {
    if (depth > MAX_DEPTH) throw new ExpressionError(tr('form.expressionNestedTooDeeply'));
    const cond = this.parseOr(depth);
    const token = this.peek();
    if (token.kind === 'op' && token.value === '?') {
      this.next();
      const then = this.parseTernary(depth + 1);
      this.expectOp(':');
      const otherwise = this.parseTernary(depth + 1);
      this.count();
      return { kind: 'ternary', cond, then, otherwise };
    }
    return cond;
  }

  private parseBinary(
    depth: number, ops: string[], nextLevel: (d: number) => Node,
  ): Node {
    let left = nextLevel(depth);
    for (;;) {
      const token = this.peek();
      if (token.kind !== 'op' || !ops.includes(token.value)) return left;
      this.next();
      const right = nextLevel(depth + 1);
      this.count();
      left = { kind: 'binary', op: token.value, left, right };
    }
  }

  private parseOr(depth: number): Node {
    return this.parseBinary(depth, ['||'], (d) => this.parseAnd(d));
  }

  private parseAnd(depth: number): Node {
    return this.parseBinary(depth, ['&&'], (d) => this.parseEquality(d));
  }

  private parseEquality(depth: number): Node {
    return this.parseBinary(depth, ['==', '!='], (d) => this.parseCompare(d));
  }

  private parseCompare(depth: number): Node {
    return this.parseBinary(depth, ['>', '>=', '<', '<='],
      (d) => this.parseAdditive(d));
  }

  private parseAdditive(depth: number): Node {
    return this.parseBinary(depth, ['+', '-'], (d) => this.parseMultiplicative(d));
  }

  private parseMultiplicative(depth: number): Node {
    return this.parseBinary(depth, ['*', '/', '%'], (d) => this.parseUnary(d));
  }

  private parseUnary(depth: number): Node {
    if (depth > MAX_DEPTH) throw new ExpressionError(tr('form.expressionNestedTooDeeply'));
    const token = this.peek();
    if (token.kind === 'op' && (token.value === '!' || token.value === '-'
      || token.value === '+')) {
      this.next();
      this.count();
      return { kind: 'unary', op: token.value, arg: this.parseUnary(depth + 1) };
    }
    return this.parsePrimary(depth);
  }

  private parsePrimary(depth: number): Node {
    this.count();
    const token = this.next();
    if (token.kind === 'number' || token.kind === 'string') {
      return { kind: 'literal', value: token.value };
    }
    if (token.kind === 'op' && token.value === '(') {
      const node = this.parseTernary(depth + 1);
      this.expectOp(')');
      return node;
    }
    if (token.kind === 'ident') {
      const name = token.value;
      if (RESERVED_IDENTS.has(name)) {
        throw new ExpressionError(tr('form.blockedKeyword', [name]));
      }
      if (name === 'true') return { kind: 'literal', value: true };
      if (name === 'false') return { kind: 'literal', value: false };
      if (name === 'null') return { kind: 'literal', value: null };
      const after = this.peek();
      if (after.kind === 'op' && after.value === '(') {
        if (!FUNCTIONS.has(name)) {
          throw new ExpressionError(tr('form.functionNotAllowed', [name]));
        }
        this.next();
        const args: Node[] = [];
        const first = this.peek();
        if (!(first.kind === 'op' && first.value === ')')) {
          for (;;) {
            args.push(this.parseTernary(depth + 1));
            const sep = this.peek();
            if (sep.kind === 'op' && sep.value === ',') {
              this.next();
              continue;
            }
            break;
          }
        }
        this.expectOp(')');
        return { kind: 'call', name, args };
      }
      const parts = [name];
      for (;;) {
        const dot = this.peek();
        if (dot.kind !== 'op' || dot.value !== '.') break;
        this.next();
        const segment = this.next();
        if (segment.kind !== 'ident') {
          throw new ExpressionError(tr('form.invalidVariablePath'));
        }
        parts.push(segment.value);
      }
      for (const part of parts) {
        if (FORBIDDEN_SEGMENTS.has(part)) {
          throw new ExpressionError(tr('form.blockedProperty', [part]));
        }
      }
      return { kind: 'path', parts };
    }
    throw new ExpressionError(tr('form.invalidExpression'));
  }
}

function lookupPath(parts: string[], scope: ExprScope): unknown {
  let current: unknown;
  let rest = parts;
  if (parts[0] === '$temp') {
    // $temp là state page/form; thiếu thì đọc phẳng từ scope.
    current = '$temp' in scope ? scope.$temp : scope;
    rest = parts.slice(1);
  } else {
    current = scope;
  }
  for (const part of rest) {
    if (current === null || current === undefined) return undefined;
    if (Array.isArray(current)) {
      if (part === 'length') { current = current.length; continue; }
      return undefined;
    }
    if (typeof current !== 'object') return undefined;
    if (!Object.prototype.hasOwnProperty.call(current, part)) return undefined;
    current = (current as Record<string, unknown>)[part];
  }
  return current;
}

function toNumber(value: unknown): number {
  if (typeof value === 'number') return value;
  if (typeof value === 'boolean') return value ? 1 : 0;
  if (value === null || value === undefined || value === '') return 0;
  return Number(value);
}

function truthy(value: unknown): boolean {
  return Boolean(value);
}

function looseEqual(left: unknown, right: unknown): boolean {
  if (left === right) return true;
  const empty = (v: unknown) => v === null || v === undefined;
  if (empty(left) || empty(right)) return empty(left) && empty(right);
  if (typeof left === 'object' || typeof right === 'object') return false;
  return String(left) === String(right);
}

function evalNode(node: Node, scope: ExprScope): unknown {
  switch (node.kind) {
    case 'literal': return node.value;
    case 'path': return lookupPath(node.parts, scope);
    case 'unary': {
      const value = evalNode(node.arg, scope);
      if (node.op === '!') return !truthy(value);
      if (node.op === '-') return -toNumber(value);
      return toNumber(value);
    }
    case 'ternary':
      return truthy(evalNode(node.cond, scope))
        ? evalNode(node.then, scope) : evalNode(node.otherwise, scope);
    case 'call': {
      const args = node.args.map((arg) => evalNode(arg, scope));
      switch (node.name) {
        case 'len': {
          const value = args[0];
          if (typeof value === 'string' || Array.isArray(value)) return value.length;
          return value === null || value === undefined ? 0 : String(value).length;
        }
        case 'upper': return String(args[0] ?? '').toUpperCase();
        case 'lower': return String(args[0] ?? '').toLowerCase();
        case 'coalesce':
          return args.find((a) => a !== null && a !== undefined && a !== '') ?? null;
        case 'round': {
          const digits = Math.max(0, Math.min(10, Math.trunc(toNumber(args[1] ?? 0))));
          const factor = 10 ** digits;
          return Math.round(toNumber(args[0]) * factor) / factor;
        }
        case 'abs': return Math.abs(toNumber(args[0]));
        case 'min': return Math.min(...args.map(toNumber));
        case 'max': return Math.max(...args.map(toNumber));
        default: throw new ExpressionError(tr('form.functionNotAllowed', [node.name]));
      }
    }
    case 'binary': {
      if (node.op === '&&') {
        return truthy(evalNode(node.left, scope))
          ? truthy(evalNode(node.right, scope)) : false;
      }
      if (node.op === '||') {
        return truthy(evalNode(node.left, scope))
          ? true : truthy(evalNode(node.right, scope));
      }
      const left = evalNode(node.left, scope);
      const right = evalNode(node.right, scope);
      switch (node.op) {
        case '+':
          if (typeof left === 'string' || typeof right === 'string') {
            return `${left ?? ''}${right ?? ''}`;
          }
          return toNumber(left) + toNumber(right);
        case '-': return toNumber(left) - toNumber(right);
        case '*': return toNumber(left) * toNumber(right);
        case '/': return toNumber(right) === 0 ? null : toNumber(left) / toNumber(right);
        case '%': return toNumber(right) === 0 ? null : toNumber(left) % toNumber(right);
        case '==': return looseEqual(left, right);
        case '!=': return !looseEqual(left, right);
        case '>': case '>=': case '<': case '<=': {
          const bothText = typeof left === 'string' && typeof right === 'string'
            && (Number.isNaN(Number(left)) || Number.isNaN(Number(right)));
          const a = bothText ? left : toNumber(left);
          const b = bothText ? right : toNumber(right);
          if (node.op === '>') return a > b;
          if (node.op === '>=') return a >= b;
          if (node.op === '<') return a < b;
          return a <= b;
        }
        default: throw new ExpressionError(tr('form.unsupportedOperator', [node.op]));
      }
    }
    default: throw new ExpressionError(tr('form.invalidExpression'));
  }
}

const astCache = new Map<string, Node>();

function parseExpression(text: string): Node {
  if (typeof text !== 'string' || text.trim() === '') {
    throw new ExpressionError(tr('form.emptyExpression'));
  }
  if (text.length > MAX_EXPRESSION_LENGTH) {
    throw new ExpressionError(tr('form.expressionTooLong'));
  }
  const cached = astCache.get(text);
  if (cached) return cached;
  const node = new Parser(tokenize(text)).parse();
  if (astCache.size > 200) astCache.clear();
  astCache.set(text, node);
  return node;
}

/**
 * Đánh giá biểu thức an toàn; ném lỗi khi không hợp lệ. v1 trả
 * number/string/boolean/null/undefined như cũ. v2 trả Decimal/
 * ExprDate/ExprTimestamp cho số/ngày/thời điểm (chính xác, không
 * float) — lớp form chuyển về giá trị form bằng
 * expressionValueToFormValue trước khi ghi vào values/payload.
 */
export function evaluateExpression(
  text: string, scope: ExprScope = {}, options?: ExpressionOptions,
): unknown {
  if (isV2(options)) {
    return evaluateExpressionV2(text, scope, {
      context: 'form', now: options?.now,
    });
  }
  return evalNode(parseExpression(text), scope);
}

/** Như evaluateExpression nhưng lỗi -> fallback (mặc định undefined). */
export function tryEvaluateExpression(
  text: string, scope: ExprScope = {}, fallback: unknown = undefined,
  options?: ExpressionOptions,
): unknown {
  try {
    return evaluateExpression(text, scope, options);
  } catch {
    return fallback;
  }
}

export function isValidExpression(
  text: string, options?: ExpressionOptions,
): boolean {
  if (isV2(options)) {
    if (!isValidExpressionV2(text)) return false;
    // Parse qua chưa đủ: hàm lạ/sai arity phải bị chặn khi soạn form.
    // Schema dung thứ UNKNOWN (form chưa có schema kiểu đầy đủ ở
    // đây) vẫn bắt được hàm lạ, arity, lồng tổng hợp, tham chiếu sâu.
    const permissive: SchemaViewV2 = {
      fieldType: () => 'UNKNOWN',
      childFieldType: () => 'UNKNOWN',
      referenceFieldType: () => 'UNKNOWN',
    };
    try {
      checkExpressionV2(text, permissive, { context: 'form' });
      return true;
    } catch {
      return false;
    }
  }
  try {
    parseExpression(text);
    return true;
  } catch {
    return false;
  }
}

/** Tên biến trần mà biểu thức đọc (để biết computed phụ thuộc gì). */
export function expressionVariables(
  text: string, options?: ExpressionOptions,
): string[] {
  if (isV2(options)) return expressionVariablesV2(text);
  const found = new Set<string>();
  const visit = (node: Node): void => {
    switch (node.kind) {
      case 'path': found.add(node.parts[0].replace(/^\$/, '')); break;
      case 'unary': visit(node.arg); break;
      case 'binary': visit(node.left); visit(node.right); break;
      case 'ternary': visit(node.cond); visit(node.then); visit(node.otherwise); break;
      case 'call': node.args.forEach(visit); break;
      default: break;
    }
  };
  try {
    visit(parseExpression(text));
  } catch {
    return [];
  }
  return [...found];
}

/**
 * Resolve giá trị cấu hình chứa {{expr}}: chuỗi là đúng một {{expr}} giữ
 * kiểu kết quả (số/boolean/null); chuỗi trộn text thì nối chuỗi; giá trị
 * không phải chuỗi giữ nguyên.
 */
export function resolveTemplateValue(
  value: unknown, scope: ExprScope, options?: ExpressionOptions,
): unknown {
  if (typeof value !== 'string' || !value.includes('{{')) return value;
  const single = /^\s*\{\{([\s\S]+?)\}\}\s*$/.exec(value);
  if (single && !single[1].includes('{{') && !single[1].includes('}}')) {
    return tryEvaluateExpression(single[1].trim(), scope, undefined, options);
  }
  return value.replace(/\{\{([\s\S]+?)\}\}/g, (_match, expr: string) => {
    const resolved = tryEvaluateExpression(expr.trim(), scope, '', options);
    return resolved === null || resolved === undefined ? '' : String(resolved);
  });
}

/**
 * Script gán: các câu `biến = biểu thức` cách nhau ';' hoặc xuống dòng
 * (nâng cấp từ gán literal cũ: vế phải đọc được biến khác). Trả null khi
 * bất kỳ câu nào không hợp lệ/bị chặn. $temp.x gán vào biến x.
 */
export function parseAssignments(
  script: string | undefined,
  scope: ExprScope,
  options?: ExpressionOptions,
): Record<string, unknown> | null {
  if (!script || !script.trim()) return null;
  if (script.length > MAX_EXPRESSION_LENGTH * 4) return null;
  const assignments: Record<string, unknown> = {};
  const working: ExprScope = { ...scope };
  for (const part of script.split(/[;\n]/)) {
    if (!part.trim()) continue;
    const match = /^\s*(\$temp\.)?([A-Za-z_$][A-Za-z0-9_$]*)\s*=(?!=)\s*([\s\S]+)$/
      .exec(part);
    if (!match) return null;
    const variable = match[2];
    if (FORBIDDEN_SEGMENTS.has(variable) || variable.startsWith('$')) return null;
    let value: unknown;
    try {
      value = evaluateExpression(match[3].trim(), working, options);
      // Gán vào biến form: Decimal/ngày v2 về giá trị form ngay.
      if (isV2(options)) value = expressionValueToFormValue(value);
    } catch {
      return null;
    }
    assignments[variable] = value;
    working[variable] = value;
    if (working.$temp && typeof working.$temp === 'object') {
      working.$temp = { ...(working.$temp as ExprScope), [variable]: value };
    }
  }
  return Object.keys(assignments).length > 0 ? assignments : null;
}

/** Đường dẫn response an toàn: "id", "data.items[0].name". */
export function readResponsePath(response: unknown, path: string): unknown {
  if (typeof path !== 'string' || path.trim() === '' || path.length > 200) {
    return undefined;
  }
  const parts: (string | number)[] = [];
  for (const segment of path.trim().split('.')) {
    const match = /^([A-Za-z_$][A-Za-z0-9_$]*)((?:\[\d+\])*)$/.exec(segment);
    if (!match || FORBIDDEN_SEGMENTS.has(match[1])) return undefined;
    parts.push(match[1]);
    for (const index of match[2].matchAll(/\[(\d+)\]/g)) {
      parts.push(Number(index[1]));
    }
  }
  let current: unknown = response;
  for (const part of parts) {
    if (current === null || current === undefined) return undefined;
    if (typeof part === 'number') {
      if (!Array.isArray(current)) return undefined;
      current = current[part];
    } else {
      if (typeof current !== 'object' || Array.isArray(current)) return undefined;
      if (!Object.prototype.hasOwnProperty.call(current, part)) return undefined;
      current = (current as Record<string, unknown>)[part];
    }
  }
  return current;
}

/** Áp responseMapping (biến -> đường dẫn) lên response; bỏ biến đích
 *  không hợp lệ và đường dẫn không đọc được. */
export function applyResponseMapping(
  mapping: Record<string, string> | undefined,
  response: unknown,
): Record<string, unknown> {
  const out: Record<string, unknown> = {};
  for (const [rawVariable, path] of Object.entries(mapping ?? {})) {
    const variable = rawVariable.replace(/^\$temp\./, '');
    if (!/^[A-Za-z_$][A-Za-z0-9_$]*$/.test(variable)
      || FORBIDDEN_SEGMENTS.has(variable) || variable.startsWith('$')) {
      continue;
    }
    const value = readResponsePath(response, path);
    if (value !== undefined) out[variable] = value;
  }
  return out;
}

// --- Điều kiện (condition tree / chuỗi) — chuyển từ wizard.ts để
// validation dùng chung không vòng import; wizard re-export. ---

export function isEmptyValue(value: unknown): boolean {
  return value === null || value === undefined || value === ''
    || (Array.isArray(value) && value.length === 0);
}

function compareCondition(op: string, left: unknown, right: unknown): boolean {
  switch (op) {
    case 'eq': return looseEqual(left, right)
      && !(left === null || left === undefined
        || right === null || right === undefined)
      || left === right;
    case 'ne': return !compareCondition('eq', left, right);
    case 'gt': return Number(left) > Number(right);
    case 'gte': return Number(left) >= Number(right);
    case 'lt': return Number(left) < Number(right);
    case 'lte': return Number(left) <= Number(right);
    default: return false;
  }
}

function evaluateConditionNode(
  node: ConditionNode, values: Record<string, unknown>,
): boolean {
  switch (node.op) {
    case 'and': return node.conditions.every(
      (c) => evaluateConditionNode(c, values));
    case 'or': return node.conditions.some(
      (c) => evaluateConditionNode(c, values));
    case 'not': return !evaluateConditionNode(node.condition, values);
    case 'empty': return isEmptyValue(lookupPath(node.variable.split('.'), values));
    case 'notEmpty':
      return !isEmptyValue(lookupPath(node.variable.split('.'), values));
    case 'in': return node.values.some((v) => compareCondition(
      'eq', lookupPath(node.variable.split('.'), values), v));
    default: return compareCondition(
      node.op, lookupPath(node.variable.split('.'), values), node.value);
  }
}

/**
 * Đánh giá điều kiện theo giá trị hiện tại. Cây ConditionNode đánh giá đầy
 * đủ; chuỗi trần: dạng đơn giản cũ (flw.isEmpty(var), var === 'x', var
 * trần) và biểu thức an toàn đầy đủ (amount > 100 && channel == 'web').
 * Chuỗi không parse được trả `fallback` thay vì đoán.
 */
/** Biến mà một điều kiện đọc (cây hoặc chuỗi biểu thức), cho dependencies
 *  revalidate chéo: sửa biến nguồn thì lỗi trường phụ thuộc cập nhật. */
export function conditionVariables(
  condition: Condition | undefined,
  options?: ExpressionOptions,
): string[] {
  if (condition === undefined || condition === null || condition === '') {
    return [];
  }
  if (typeof condition !== 'string') {
    const found = new Set<string>();
    const visit = (node: ConditionNode): void => {
      if (node.op === 'and' || node.op === 'or') {
        node.conditions.forEach(visit);
      } else if (node.op === 'not') {
        visit(node.condition);
      } else if ('variable' in node) {
        found.add(node.variable.split('.')[0]);
      }
    };
    visit(condition);
    return [...found];
  }
  let text = condition.trim();
  if (text.startsWith('${') && text.endsWith('}')) {
    text = text.slice(2, -1).trim();
  }
  const flw = /^flw\.(?:isEmpty|isNotEmpty)\s*\(\s*([A-Za-z_$][A-Za-z0-9_$]*)/.exec(text);
  if (flw) return [flw[1]];
  return expressionVariables(text, options);
}

export function evaluateCondition(
  condition: Condition | undefined,
  values: Record<string, unknown>,
  fallback = true,
  options?: ExpressionOptions,
): boolean {
  if (condition === undefined || condition === null || condition === '') {
    return fallback;
  }
  if (typeof condition !== 'string') {
    return evaluateConditionNode(condition, values);
  }
  let text = condition.trim();
  if (text.startsWith('${') && text.endsWith('}')) {
    text = text.slice(2, -1).trim();
  }
  const flw = /^flw\.(isEmpty|isNotEmpty)\s*\(\s*([A-Za-z_$][A-Za-z0-9_$.]*)\s*\)$/
    .exec(text);
  if (flw) {
    const empty = isEmptyValue(lookupPath(flw[2].split('.'), values));
    return flw[1] === 'isEmpty' ? empty : !empty;
  }
  try {
    const result = evaluateExpression(text, values, options);
    if (isV2(options)) {
      // Điều kiện v2 phải boolean; null = không đúng (Kleene), kiểu
      // khác là lỗi soạn thảo -> fallback thay vì đoán truthy.
      if (typeof result === 'boolean') return result;
      if (result === null) return false;
      return fallback;
    }
    return truthy(result);
  } catch {
    return fallback;
  }
}
