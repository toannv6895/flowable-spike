import { t as tr } from '../i18n';

// Evaluator biểu thức ngữ nghĩa v2 (core generic GĐ1, lát B).
// Hợp đồng: docs/expression-spec.md + contracts/expression/corpus.json
// (test TS và Java cùng đọc corpus, không copy hai bản).
//
// Khác v1 (expression.ts, giữ nguyên cho form cũ qua cờ
// expressionSemanticsVersion): decimal chính xác BigInt coef+scale
// (không float), null lan truyền (không ép 0), so sánh kiểu chặt
// ('1' == 1 là false, '10' > '2' là false), round HALF_UP xa 0,
// len/bằng nhau chuỗi sau NFC, tổng hợp dòng con
// sum/count/avg/min/max có lọc/chiếu, kiểu date/timestamp riêng,
// biến/trường/hàm lạ là lỗi (không undefined im lặng).
// KHÔNG eval/Function; parser + evaluator tự viết như v1.

export type ExpressionSemanticsVersion = 1 | 2;

export interface ExpressionV2Options {
  /** 'form': $temp/$route đọc được. 'record' (mặc định): $temp là lỗi,
   *  tham chiếu sâu hơn một cấp bị từ chối. */
  context?: 'form' | 'record';
  /** Đồng hồ tiêm cho $now (test biên múi giờ, khớp phía server). */
  now?: Date | string;
}

export const MAX_EXPRESSION_LENGTH_V2 = 1000;
const MAX_DEPTH = 32;
const MAX_NODES = 256;
const MAX_AGGREGATE_ELEMENTS = 10_000;
const DIVISION_SCALE = 10;

const FORBIDDEN_SEGMENTS = new Set([
  'constructor', '__proto__', 'prototype',
]);

const RESERVED_IDENTS = new Set([
  'this', 'new', 'function', 'return', 'var', 'let', 'const', 'typeof',
  'instanceof', 'in', 'of', 'delete', 'void', 'yield', 'await', 'class',
]);

const SCALAR_FUNCTIONS = new Set([
  'len', 'upper', 'lower', 'trim', 'contains', 'startsWith', 'endsWith',
  'coalesce', 'round', 'abs', 'min', 'max', 'date',
  'daysBetween', 'workingDays', 'addDays', 'year', 'month', 'day', 'hourIn', 'dateOf',
]);

const AGGREGATE_FUNCTIONS = new Set(['sum', 'count', 'avg', 'min', 'max']);

/** Lỗi biểu thức v2: mã ổn định (so được ở fuzz differential) +
 *  thông điệp tiếng Việt cho người thiết kế. */
export class ExpressionErrorV2 extends Error {
  constructor(public code: string, message: string) {
    super(message);
    this.name = 'ExpressionErrorV2';
  }
}

function fail(code: string, message: string): never {
  throw new ExpressionErrorV2(code, message);
}

// --- Decimal chính xác: coef BigInt + scale, chuẩn hoá bỏ 0 thừa. ---

export class Decimal {
  private constructor(
    readonly coef: bigint,
    readonly scale: number,
  ) {}

  static of(coef: bigint, scale: number): Decimal {
    if (coef === 0n) return new Decimal(0n, 0);
    let c = coef;
    let s = scale;
    while (s > 0 && c % 10n === 0n) {
      c /= 10n;
      s -= 1;
    }
    if (s < 0) {
      c *= 10n ** BigInt(-s);
      s = 0;
    }
    return new Decimal(c, s);
  }

  static parse(text: string): Decimal {
    const match = /^([+-]?)(?:(\d+)(?:\.(\d*))?|\.(\d+))(?:[eE]([+-]?\d+))?$/
      .exec(text.trim());
    if (!match) {
      fail('EXPRESSION_EVAL_ERROR', tr('form.exprInvalidDecimal', [text]));
    }
    const intPart = match[2] ?? '';
    const fracPart = match[3] ?? match[4] ?? '';
    const exponent = match[5] ? Number(match[5]) : 0;
    if (!Number.isSafeInteger(exponent) || Math.abs(exponent) > 1000) {
      fail('EXPRESSION_EVAL_ERROR', tr('form.exprInvalidDecimal', [text]));
    }
    let coef = BigInt((intPart + fracPart).replace(/^0+(?=\d)/, '') || '0');
    if (match[1] === '-') coef = -coef;
    return Decimal.of(coef, fracPart.length - exponent);
  }

  /** Số JS vào decimal qua dạng chuỗi ngắn nhất của nó; giá trị đã mất
   *  chính xác ở phía JS (>2^53) không khôi phục được — đường chính
   *  xác là chuỗi decimal (API mới) hoặc literal trong biểu thức. */
  static fromNumber(value: number): Decimal {
    if (!Number.isFinite(value)) {
      fail('EXPRESSION_EVAL_ERROR', tr('form.exprInvalidDecimal', [String(value)]));
    }
    return Decimal.parse(String(value));
  }

  static readonly ZERO = Decimal.of(0n, 0);

  get isZero(): boolean { return this.coef === 0n; }

  neg(): Decimal { return Decimal.of(-this.coef, this.scale); }

  abs(): Decimal {
    return this.coef < 0n ? Decimal.of(-this.coef, this.scale) : this;
  }

  private aligned(other: Decimal): [bigint, bigint, number] {
    const scale = Math.max(this.scale, other.scale);
    return [
      this.coef * 10n ** BigInt(scale - this.scale),
      other.coef * 10n ** BigInt(scale - other.scale),
      scale,
    ];
  }

  add(other: Decimal): Decimal {
    const [a, b, scale] = this.aligned(other);
    return Decimal.of(a + b, scale);
  }

  sub(other: Decimal): Decimal {
    const [a, b, scale] = this.aligned(other);
    return Decimal.of(a - b, scale);
  }

  mul(other: Decimal): Decimal {
    return Decimal.of(this.coef * other.coef, this.scale + other.scale);
  }

  /** Chia làm tròn HALF_UP (xa 0) tới 10 chữ số thập phân rồi rút gọn. */
  div(other: Decimal): Decimal {
    const numerator = this.coef * 10n ** BigInt(other.scale + DIVISION_SCALE);
    const denominator = other.coef * 10n ** BigInt(this.scale);
    return Decimal.of(
      divideHalfUpAwayFromZero(numerator, denominator), DIVISION_SCALE);
  }

  /** Dư dấu theo số bị chia (khớp BigDecimal.remainder). */
  mod(other: Decimal): Decimal {
    const [a, b, scale] = this.aligned(other);
    return Decimal.of(a % b, scale);
  }

  /** HALF_UP xa 0 tới `digits` chữ số thập phân (âm = làm tròn hàng chục…). */
  round(digits: number): Decimal {
    if (this.scale <= digits) return this;
    const drop = this.scale - digits;
    const divisor = 10n ** BigInt(drop);
    return Decimal.of(
      divideHalfUpAwayFromZero(this.coef, divisor), digits);
  }

  compare(other: Decimal): number {
    const [a, b] = this.aligned(other);
    return a < b ? -1 : a > b ? 1 : 0;
  }

  equals(other: Decimal): boolean {
    return this.coef === other.coef && this.scale === other.scale;
  }

  isInteger(): boolean { return this.scale === 0; }

  toString(): string {
    if (this.coef === 0n) return '0';
    const sign = this.coef < 0n ? '-' : '';
    const digits = (this.coef < 0n ? -this.coef : this.coef).toString();
    if (this.scale === 0) return sign + digits;
    const padded = digits.padStart(this.scale + 1, '0');
    return `${sign}${padded.slice(0, -this.scale)}.${padded.slice(-this.scale)}`;
  }

  /** JSON: chuỗi decimal chính xác (quy ước API mới), không number. */
  toJSON(): string { return this.toString(); }
}

function divideHalfUpAwayFromZero(numerator: bigint, denominator: bigint): bigint {
  const negative = (numerator < 0n) !== (denominator < 0n);
  const n = numerator < 0n ? -numerator : numerator;
  const d = denominator < 0n ? -denominator : denominator;
  let quotient = n / d;
  if ((n % d) * 2n >= d) quotient += 1n;
  return negative ? -quotient : quotient;
}

// --- Kiểu ngày / thời điểm riêng (không lẫn chuỗi). ---

export class ExprDate {
  private constructor(readonly iso: string) {}

  static parse(text: string): ExprDate {
    const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(text);
    if (!match) {
      fail('EXPRESSION_EVAL_ERROR', tr('form.exprInvalidDate', [text]));
    }
    const [, y, m, d] = match;
    const utc = Date.UTC(Number(y), Number(m) - 1, Number(d));
    const back = new Date(utc);
    if (back.getUTCFullYear() !== Number(y)
      || back.getUTCMonth() !== Number(m) - 1
      || back.getUTCDate() !== Number(d)) {
      fail('EXPRESSION_EVAL_ERROR', tr('form.exprInvalidDate', [text]));
    }
    return new ExprDate(text);
  }

  private utcMs(): number {
    const [y, m, d] = this.iso.split('-').map(Number);
    return Date.UTC(y, m - 1, d);
  }

  addDays(days: number): ExprDate {
    const shifted = new Date(this.utcMs() + days * 86_400_000);
    return new ExprDate(shifted.toISOString().slice(0, 10));
  }

  daysUntil(other: ExprDate): number {
    return Math.round((other.utcMs() - this.utcMs()) / 86_400_000);
  }

  get year(): number { return Number(this.iso.slice(0, 4)); }
  get month(): number { return Number(this.iso.slice(5, 7)); }
  get day(): number { return Number(this.iso.slice(8, 10)); }

  toString(): string { return this.iso; }
  toJSON(): string { return this.iso; }
}

export class ExprTimestamp {
  private constructor(readonly epochMs: number) {}

  static parse(text: string): ExprTimestamp {
    const ms = Date.parse(text);
    if (Number.isNaN(ms) || !/T\d{2}:\d{2}/.test(text)) {
      fail('EXPRESSION_EVAL_ERROR', tr('form.exprInvalidTimestamp', [text]));
    }
    return new ExprTimestamp(ms);
  }

  static fromDate(date: Date): ExprTimestamp {
    return new ExprTimestamp(date.getTime());
  }

  /** Giờ/ngày theo múi giờ IANA chỉ định (Intl, không tự tính offset). */
  partsIn(timeZone: string): { year: number; month: number; day: number; hour: number } {
    let parts: Intl.DateTimeFormatPart[];
    try {
      parts = new Intl.DateTimeFormat('en-US', {
        timeZone, hourCycle: 'h23',
        year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit',
      }).formatToParts(new Date(this.epochMs));
    } catch {
      fail('EXPRESSION_EVAL_ERROR', tr('form.exprInvalidTimezone', [timeZone]));
    }
    const get = (type: string) => Number(
      parts.find((p) => p.type === type)?.value ?? '0');
    return {
      year: get('year'), month: get('month'), day: get('day'),
      hour: get('hour') % 24,
    };
  }

  toString(): string {
    const iso = new Date(this.epochMs).toISOString();
    return iso.endsWith('.000Z') ? `${iso.slice(0, -5)}Z` : iso;
  }
  toJSON(): string { return this.toString(); }
}

// --- Tokenizer / parser (bề mặt cú pháp tương thích v1 + tổng hợp). ---

type Token =
  | { kind: 'number'; value: Decimal }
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
      if (!match) {
        fail('EXPRESSION_PARSE_ERROR', tr('form.invalidNumberAt', [i]));
      }
      const exponent = /[eE][+-]?(\d+)$/.exec(match[0]);
      if (exponent && (exponent[1].length > 3 || Number(exponent[1]) > 100)) {
        fail('EXPRESSION_COST_LIMIT_EXCEEDED', tr('form.expressionTooComplex'));
      }
      if (/[A-Za-z_$]/.test(text[i + match[0].length] ?? '')) {
        fail('EXPRESSION_PARSE_ERROR', tr('form.invalidNumberAt', [i]));
      }
      tokens.push({ kind: 'number', value: Decimal.parse(match[0]) });
      i += match[0].length;
      continue;
    }
    if (ch === "'" || ch === '"') {
      let value = '';
      i += 1;
      let closed = false;
      while (i < text.length) {
        const c = text[i];
        if (c === '\n' || c === '\r') break;
        if (c === '\\') {
          const next = text[i + 1];
          if (next === undefined) break;
          if (next === 'u') {
            const hex = text.slice(i + 2, i + 6);
            if (!/^[0-9A-Fa-f]{4}$/.test(hex)) {
              fail('EXPRESSION_PARSE_ERROR', tr('form.unclosedStringQuote'));
            }
            value += String.fromCharCode(parseInt(hex, 16));
            i += 6;
            continue;
          }
          const escapes: Record<string, string> = {
            n: '\n', t: '\t', r: '\r', '\\': '\\', "'": "'", '"': '"',
          };
          if (!(next in escapes)) {
            fail('EXPRESSION_PARSE_ERROR',
              tr('form.characterNotAllowed', [`\\${next}`]));
          }
          value += escapes[next];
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
      if (!closed) {
        fail('EXPRESSION_PARSE_ERROR', tr('form.unclosedStringQuote'));
      }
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
    fail('EXPRESSION_PARSE_ERROR', tr('form.characterNotAllowed', [ch]));
  }
  tokens.push({ kind: 'end' });
  return tokens;
}

export type ExprNodeV2 =
  | { kind: 'literal'; value: Decimal | string | boolean | null }
  | { kind: 'path'; parts: string[] }
  | { kind: 'unary'; op: string; arg: ExprNodeV2 }
  | { kind: 'binary'; op: string; left: ExprNodeV2; right: ExprNodeV2 }
  | { kind: 'ternary'; cond: ExprNodeV2; then: ExprNodeV2; otherwise: ExprNodeV2 }
  | { kind: 'call'; name: string; args: ExprNodeV2[] }
  | {
      kind: 'aggregate'; name: string; collection: string;
      projection?: ExprNodeV2; filter?: ExprNodeV2;
    };

class Parser {
  private pos = 0;
  private nodes = 0;

  constructor(private tokens: Token[]) {}

  private peek(): Token { return this.tokens[this.pos]; }

  private next(): Token { return this.tokens[this.pos++]; }

  private expectOp(op: string): void {
    const token = this.next();
    if (token.kind !== 'op' || token.value !== op) {
      fail('EXPRESSION_PARSE_ERROR', tr('form.missing', [op]));
    }
  }

  private count(): void {
    this.nodes += 1;
    if (this.nodes > MAX_NODES) {
      fail('EXPRESSION_COST_LIMIT_EXCEEDED', tr('form.expressionTooComplex'));
    }
  }

  parse(): ExprNodeV2 {
    const node = this.parseTernary(0);
    if (this.peek().kind !== 'end') {
      fail('EXPRESSION_PARSE_ERROR', tr('form.trailingCharactersInExpression'));
    }
    return node;
  }

  private parseTernary(depth: number): ExprNodeV2 {
    if (depth > MAX_DEPTH) {
      fail('EXPRESSION_COST_LIMIT_EXCEEDED', tr('form.expressionNestedTooDeeply'));
    }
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
    depth: number, ops: string[], nextLevel: (d: number) => ExprNodeV2,
  ): ExprNodeV2 {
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

  private parseOr(depth: number): ExprNodeV2 {
    return this.parseBinary(depth, ['||'], (d) => this.parseAnd(d));
  }

  private parseAnd(depth: number): ExprNodeV2 {
    return this.parseBinary(depth, ['&&'], (d) => this.parseEquality(d));
  }

  private parseEquality(depth: number): ExprNodeV2 {
    return this.parseBinary(depth, ['==', '!='], (d) => this.parseCompare(d));
  }

  private parseCompare(depth: number): ExprNodeV2 {
    return this.parseBinary(depth, ['>', '>=', '<', '<='],
      (d) => this.parseAdditive(d));
  }

  private parseAdditive(depth: number): ExprNodeV2 {
    return this.parseBinary(depth, ['+', '-'], (d) => this.parseMultiplicative(d));
  }

  private parseMultiplicative(depth: number): ExprNodeV2 {
    return this.parseBinary(depth, ['*', '/', '%'], (d) => this.parseUnary(d));
  }

  private parseUnary(depth: number): ExprNodeV2 {
    if (depth > MAX_DEPTH) {
      fail('EXPRESSION_COST_LIMIT_EXCEEDED', tr('form.expressionNestedTooDeeply'));
    }
    const token = this.peek();
    if (token.kind === 'op' && (token.value === '!' || token.value === '-')) {
      this.next();
      this.count();
      return { kind: 'unary', op: token.value, arg: this.parseUnary(depth + 1) };
    }
    return this.parsePrimary(depth);
  }

  private parsePrimary(depth: number): ExprNodeV2 {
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
        fail('EXPRESSION_PARSE_ERROR', tr('form.blockedKeyword', [name]));
      }
      if (name === 'true') return { kind: 'literal', value: true };
      if (name === 'false') return { kind: 'literal', value: false };
      if (name === 'null') return { kind: 'literal', value: null };
      const after = this.peek();
      if (after.kind === 'op' && after.value === '(') {
        if (name.startsWith('$')) {
          fail('EXPRESSION_PARSE_ERROR', tr('form.invalidExpression'));
        }
        this.next();
        const args: ExprNodeV2[] = [];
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
        if (AGGREGATE_FUNCTIONS.has(name)) {
          const aggregate = this.aggregateForm(name, args);
          if (aggregate) return aggregate;
        }
        return { kind: 'call', name, args };
      }
      const parts = [name];
      for (;;) {
        const dot = this.peek();
        if (dot.kind !== 'op' || dot.value !== '.') break;
        this.next();
        const segment = this.next();
        if (segment.kind !== 'ident') {
          fail('EXPRESSION_PARSE_ERROR', tr('form.invalidVariablePath'));
        }
        parts.push(segment.value);
      }
      for (const part of parts) {
        if (FORBIDDEN_SEGMENTS.has(part)) {
          fail('EXPRESSION_PARSE_ERROR', tr('form.blockedProperty', [part]));
        }
      }
      return { kind: 'path', parts };
    }
    fail('EXPRESSION_PARSE_ERROR', tr('form.invalidExpression'));
  }

  /** Dạng tổng hợp khớp parser Java: sum/count/avg/min/max trên đường
   *  trần 1-2 đoạn; min/max chỉ tổng hợp khi đường 2 đoạn
   *  (min(lines.amount)), còn lại là hàm vô hướng. Sai dạng trả null
   *  để checker/evaluator báo lỗi hàm/kiểu tường minh. */
  private aggregateForm(name: string, args: ExprNodeV2[]): ExprNodeV2 | null {
    const first = args[0];
    if (!first || first.kind !== 'path' || first.parts[0].startsWith('$')) {
      return null;
    }
    const parts = first.parts;
    if (parts.length > 2) {
      fail('EXPRESSION_REFERENCE_TOO_DEEP',
        tr('form.exprReferenceTooDeep', [parts.join('.')]));
    }
    const twoSegment = parts.length === 2;
    if ((name === 'min' || name === 'max') && !twoSegment) return null;
    const collection = parts[0];
    if (twoSegment) {
      if (args.length > 2) {
        fail('EXPRESSION_PARSE_ERROR', tr('form.invalidExpression'));
      }
      return {
        kind: 'aggregate', name, collection,
        projection: { kind: 'path', parts: [parts[1]] },
        filter: args[1],
      };
    }
    if (name === 'count') {
      if (args.length > 2) {
        fail('EXPRESSION_PARSE_ERROR', tr('form.invalidExpression'));
      }
      return { kind: 'aggregate', name, collection, filter: args[1] };
    }
    if (args.length === 1) {
      // sum(lines) thiếu chiếu: giữ node để báo lỗi kiểu tường minh.
      return { kind: 'aggregate', name, collection };
    }
    if (args.length > 3) {
      fail('EXPRESSION_PARSE_ERROR', tr('form.invalidExpression'));
    }
    return {
      kind: 'aggregate', name, collection,
      projection: args[1], filter: args[2],
    };
  }
}

const astCache = new Map<string, ExprNodeV2>();

export function parseExpressionV2(text: string): ExprNodeV2 {
  if (typeof text !== 'string' || text.trim() === '') {
    fail('EXPRESSION_PARSE_ERROR', tr('form.emptyExpression'));
  }
  if (text.length > MAX_EXPRESSION_LENGTH_V2) {
    fail('EXPRESSION_COST_LIMIT_EXCEEDED', tr('form.expressionTooLong'));
  }
  const cached = astCache.get(text);
  if (cached) return cached;
  const node = new Parser(tokenize(text)).parse();
  if (astCache.size > 200) astCache.clear();
  astCache.set(text, node);
  return node;
}

export function isValidExpressionV2(text: string): boolean {
  try {
    parseExpressionV2(text);
    return true;
  } catch {
    return false;
  }
}

/** Tên biến gốc biểu thức đọc (kể cả tập con tổng hợp và biến trong
 *  lọc/chiếu — trường dòng con cũng liệt kê, vô hại cho dependency). */
export function expressionVariablesV2(text: string): string[] {
  const found = new Set<string>();
  const visit = (node: ExprNodeV2): void => {
    switch (node.kind) {
      case 'path': found.add(node.parts[0].replace(/^\$/, '')); break;
      case 'unary': visit(node.arg); break;
      case 'binary': visit(node.left); visit(node.right); break;
      case 'ternary':
        visit(node.cond); visit(node.then); visit(node.otherwise); break;
      case 'call': node.args.forEach(visit); break;
      case 'aggregate':
        found.add(node.collection);
        if (node.projection) visit(node.projection);
        if (node.filter) visit(node.filter);
        break;
      default: break;
    }
  };
  try {
    visit(parseExpressionV2(text));
  } catch {
    return [];
  }
  return [...found];
}

// --- Evaluator kiểu chặt + null lan truyền. ---

export type ExprScopeV2 = Record<string, unknown>;

type Value = Decimal | string | boolean | null | ExprDate | ExprTimestamp
  | unknown[] | Record<string, unknown>;

interface EvalEnv {
  scope: ExprScopeV2;
  context: 'form' | 'record';
  now?: Date | string;
  /** Phần tử tổng hợp đã dùng, cộng dồn mọi tổng hợp (trần 10.000). */
  aggregateElements: number;
  /** Dòng con đang chiếu/lọc; tên trần tra duy nhất ở đây (ngữ cảnh
   *  record), giá trị ngoài lấy qua $record. Ngữ cảnh form cho phép
   *  lùi về biến form ngoài khi dòng không có trường đó. */
  child?: Record<string, unknown>;
}

function typeName(value: Value): string {
  if (value === null) return tr('form.exprTypeNull');
  if (value instanceof Decimal) return tr('form.exprTypeNumber');
  if (typeof value === 'string') return tr('form.exprTypeString');
  if (typeof value === 'boolean') return tr('form.exprTypeBoolean');
  if (value instanceof ExprDate) return tr('form.exprTypeDate');
  if (value instanceof ExprTimestamp) return tr('form.exprTypeTimestamp');
  if (Array.isArray(value)) return tr('form.exprTypeCollection');
  return tr('form.exprTypeObject');
}

function typeError(what: string, expected: string, actual: Value): never {
  fail('EXPRESSION_EVAL_ERROR', tr('form.exprTypeError', [what, expected, typeName(actual)]));
}

/** Chuẩn hoá giá trị scope về kiểu v2: number -> Decimal (qua chuỗi),
 *  undefined -> null; chuỗi giữ nguyên chuỗi (kiểu chặt), ngày/thời
 *  điểm phải là ExprDate/ExprTimestamp (lớp form chuyển đổi theo kiểu
 *  trường trước khi gọi — xem actions.ts). */
function normalizeValue(value: unknown): Value {
  if (value === undefined || value === null) return null;
  if (value instanceof Decimal || value instanceof ExprDate
    || value instanceof ExprTimestamp) return value;
  if (typeof value === 'number') return Decimal.fromNumber(value);
  if (typeof value === 'string' || typeof value === 'boolean') return value;
  if (Array.isArray(value)) return value;
  if (typeof value === 'object') return value as Record<string, unknown>;
  return fail('EXPRESSION_EVAL_ERROR',
    tr('form.exprTypeError', ['?', tr('form.exprTypeNumber'), typeof value]));
}

const CONTEXT_ROOTS = new Set(['$temp', '$route', '$response']);

function hasOwn(object: object, key: string): boolean {
  return Object.prototype.hasOwnProperty.call(object, key);
}

function lookupPath(parts: string[], env: EvalEnv): Value {
  const [root, ...rest] = parts;
  if (root === '$now') {
    if (rest.length > 0) {
      fail('EXPRESSION_UNKNOWN_FIELD', tr('form.exprUnknownField', [parts.join('.')]));
    }
    if (env.now !== undefined) {
      return env.now instanceof Date
        ? ExprTimestamp.fromDate(env.now) : ExprTimestamp.parse(env.now);
    }
    const scoped = env.scope.$now;
    if (scoped !== undefined) return normalizeValue(scoped);
    return ExprTimestamp.fromDate(new Date());
  }
  if ((root === '$temp' || root === '$route') && env.context !== 'form') {
    fail('EXPRESSION_UNKNOWN_FIELD', tr('form.exprTempOutsideForm'));
  }
  // $currentUser là userId chuỗi (đặc tả); scope form truyền object
  // {id, groups} thì chỉ đọc được id như phía server.
  if (root === '$currentUser') {
    const raw = env.scope.$currentUser;
    const id = typeof raw === 'string' ? raw
      : raw && typeof raw === 'object'
        && typeof (raw as Record<string, unknown>).id === 'string'
        ? (raw as Record<string, unknown>).id as string : null;
    if (rest.length === 0 || (rest.length === 1 && rest[0] === 'id')) {
      return id;
    }
    fail('EXPRESSION_UNKNOWN_FIELD', tr('form.exprUnknownField', [parts.join('.')]));
  }
  // Gốc ngữ cảnh form ($temp/$route/$response): object động, thiếu
  // trường = null, đi sâu được. $temp thiếu object thì đọc phẳng từ
  // scope (tương thích runtime form hiện tại).
  if (CONTEXT_ROOTS.has(root)) {
    let current: unknown = hasOwn(env.scope, root)
      ? env.scope[root]
      : root === '$temp' ? env.scope : undefined;
    for (const part of rest) {
      if (current === null || current === undefined) return null;
      if (typeof current !== 'object' || Array.isArray(current)
        || !hasOwn(current, part)) return null;
      current = (current as Record<string, unknown>)[part];
    }
    return normalizeValue(current);
  }
  // $record/$input: object ngữ cảnh nếu có, không thì biến phẳng.
  // Tham chiếu một cấp: $record.customer.name bị từ chối như
  // customer.address.city (đặc tả §kiểu chặt).
  if (root === '$record' || root === '$input') {
    if (rest.length === 0) {
      fail('EXPRESSION_EVAL_ERROR', tr('form.invalidVariablePath'));
    }
    if (rest.length > 2) {
      fail('EXPRESSION_REFERENCE_TOO_DEEP',
        tr('form.exprReferenceTooDeep', [parts.join('.')]));
    }
    const holder = hasOwn(env.scope, root) && env.scope[root]
      && typeof env.scope[root] === 'object'
      ? env.scope[root] as Record<string, unknown>
      : env.scope;
    return lookupRecordPath(rest, holder, parts.join('.'), env);
  }
  if (rest.length > 1) {
    fail('EXPRESSION_REFERENCE_TOO_DEEP',
      tr('form.exprReferenceTooDeep', [parts.join('.')]));
  }
  if (env.child) {
    if (rest.length === 1) {
      fail('EXPRESSION_REFERENCE_TOO_DEEP',
        tr('form.exprReferenceTooDeep', [parts.join('.')]));
    }
    if (hasOwn(env.child, root)) {
      return normalizeValue(env.child[root]);
    }
    if (env.context !== 'form') {
      fail('EXPRESSION_UNKNOWN_FIELD', tr('form.exprUnknownVariable', [root]));
    }
    // Ngữ cảnh form: biến ngoài (vd thuế suất) đọc trần được.
  }
  return lookupRecordPath(parts, env.scope, parts.join('.'), env);
}

function lookupRecordPath(
  parts: string[], holder: Record<string, unknown>, display: string,
  _env: EvalEnv,
): Value {
  const [head, field] = parts;
  if (!hasOwn(holder, head)) {
    fail('EXPRESSION_UNKNOWN_FIELD', tr('form.exprUnknownVariable', [head]));
  }
  const base = holder[head];
  if (field === undefined) {
    if (Array.isArray(base)) {
      fail('EXPRESSION_EVAL_ERROR',
        tr('form.exprCollectionNeedsAggregate', [display]));
    }
    if (base && typeof base === 'object'
      && !(base instanceof Decimal) && !(base instanceof ExprDate)
      && !(base instanceof ExprTimestamp)) {
      fail('EXPRESSION_EVAL_ERROR',
        tr('form.exprUnknownField', [display]));
    }
    return normalizeValue(base);
  }
  if (base === null || base === undefined) return null;
  if (Array.isArray(base)) {
    fail('EXPRESSION_EVAL_ERROR',
      tr('form.exprCollectionNeedsAggregate', [display]));
  }
  if (typeof base !== 'object'
    || base instanceof Decimal || base instanceof ExprDate
    || base instanceof ExprTimestamp) {
    fail('EXPRESSION_EVAL_ERROR', tr('form.exprTypeError',
      [display, tr('form.exprTypeObject'), typeName(normalizeValue(base))]));
  }
  if (!hasOwn(base, field)) {
    fail('EXPRESSION_UNKNOWN_FIELD', tr('form.exprUnknownField', [display]));
  }
  return normalizeValue((base as Record<string, unknown>)[field]);
}

function requireDecimal(value: Value, what: string): Decimal | null {
  if (value === null) return null;
  if (value instanceof Decimal) return value;
  return typeError(what, tr('form.exprTypeNumber'), value);
}

function requireString(value: Value, what: string): string | null {
  if (value === null) return null;
  if (typeof value === 'string') return value;
  return typeError(what, tr('form.exprTypeString'), value);
}

function requireBoolean(value: Value, what: string): boolean | null {
  if (value === null) return null;
  if (typeof value === 'boolean') return value;
  return typeError(what, tr('form.exprTypeBoolean'), value);
}

function requireDate(value: Value, what: string): ExprDate | null {
  if (value === null) return null;
  if (value instanceof ExprDate) return value;
  return typeError(what, tr('form.exprTypeDate'), value);
}

function requireTimestamp(value: Value, what: string): ExprTimestamp | null {
  if (value === null) return null;
  if (value instanceof ExprTimestamp) return value;
  return typeError(what, tr('form.exprTypeTimestamp'), value);
}

function compareCodePoints(a: string, b: string): number {
  const left = [...a.normalize('NFC')];
  const right = [...b.normalize('NFC')];
  const length = Math.min(left.length, right.length);
  for (let i = 0; i < length; i += 1) {
    const diff = (left[i].codePointAt(0) ?? 0) - (right[i].codePointAt(0) ?? 0);
    if (diff !== 0) return diff < 0 ? -1 : 1;
  }
  return left.length === right.length ? 0 : left.length < right.length ? -1 : 1;
}

function strictEqual(left: Value, right: Value): boolean {
  if (left === null || right === null) return left === null && right === null;
  if (left instanceof Decimal && right instanceof Decimal) {
    return left.equals(right);
  }
  if (typeof left === 'string' && typeof right === 'string') {
    return left.normalize('NFC') === right.normalize('NFC');
  }
  if (typeof left === 'boolean' && typeof right === 'boolean') {
    return left === right;
  }
  if (left instanceof ExprDate && right instanceof ExprDate) {
    return left.iso === right.iso;
  }
  if (left instanceof ExprTimestamp && right instanceof ExprTimestamp) {
    return left.epochMs === right.epochMs;
  }
  const isPlainObject = (v: Value) => typeof v === 'object'
    && !(v instanceof Decimal) && !(v instanceof ExprDate)
    && !(v instanceof ExprTimestamp);
  if (Array.isArray(left) || Array.isArray(right)
    || isPlainObject(left) || isPlainObject(right)) {
    fail('EXPRESSION_EVAL_ERROR', tr('form.exprTypeError',
      ['==', tr('form.exprTypeNumber'), typeName(left)]));
  }
  // Khác kiểu vô hướng: false, không ép kiểu ('1' == 1, true == 1).
  return false;
}

function orderingCompare(op: string, left: Value, right: Value): Value {
  if (left === null || right === null) return null;
  let cmp: number;
  if (left instanceof Decimal && right instanceof Decimal) {
    cmp = left.compare(right);
  } else if (typeof left === 'string' && typeof right === 'string') {
    cmp = compareCodePoints(left, right);
  } else if (left instanceof ExprDate && right instanceof ExprDate) {
    cmp = left.iso < right.iso ? -1 : left.iso > right.iso ? 1 : 0;
  } else if (left instanceof ExprTimestamp && right instanceof ExprTimestamp) {
    cmp = left.epochMs === right.epochMs ? 0
      : left.epochMs < right.epochMs ? -1 : 1;
  } else {
    return typeError(op, typeName(left), right);
  }
  switch (op) {
    case '>': return cmp > 0;
    case '>=': return cmp >= 0;
    case '<': return cmp < 0;
    default: return cmp <= 0;
  }
}

function evalBinary(node: Extract<ExprNodeV2, { kind: 'binary' }>, env: EvalEnv): Value {
  const { op } = node;
  if (op === '&&' || op === '||') {
    const left = requireBoolean(evalNode(node.left, env), op);
    if (op === '&&' && left === false) return false;
    if (op === '||' && left === true) return true;
    const right = requireBoolean(evalNode(node.right, env), op);
    if (op === '&&') {
      if (right === false) return false;
      if (left === null || right === null) return null;
      return true;
    }
    if (right === true) return true;
    if (left === null || right === null) return null;
    return false;
  }
  const left = evalNode(node.left, env);
  const right = evalNode(node.right, env);
  switch (op) {
    case '==': return strictEqual(left, right);
    case '!=': return !strictEqual(left, right);
    case '>': case '>=': case '<': case '<=':
      return orderingCompare(op, left, right);
    case '+': {
      if (typeof left === 'string' || typeof right === 'string'
        || (left === null && typeof right === 'string')
        || (right === null && typeof left === 'string')) {
        const a = requireString(left, op);
        const b = requireString(right, op);
        if (a === null || b === null) return null;
        return a + b;
      }
      const a = requireDecimal(left, op);
      const b = requireDecimal(right, op);
      if (a === null || b === null) return null;
      return a.add(b);
    }
    case '-': case '*': case '/': case '%': {
      const a = requireDecimal(left, op);
      const b = requireDecimal(right, op);
      if (a === null || b === null) return null;
      if (op === '-') return a.sub(b);
      if (op === '*') return a.mul(b);
      if (b.isZero) return null;
      return op === '/' ? a.div(b) : a.mod(b);
    }
    default:
      return fail('EXPRESSION_PARSE_ERROR',
        tr('form.unsupportedOperator', [op]));
  }
}

function checkArity(name: string, args: ExprNodeV2[], min: number, max: number): void {
  if (args.length < min || args.length > max) {
    fail('EXPRESSION_TYPE_ERROR', tr('form.exprArity', [name, min, max]));
  }
}

function evalScalarCall(
  node: Extract<ExprNodeV2, { kind: 'call' }>, env: EvalEnv,
): Value {
  const { name, args } = node;
  if (!SCALAR_FUNCTIONS.has(name)) {
    fail('EXPRESSION_UNKNOWN_FUNCTION', tr('form.functionNotAllowed', [name]));
  }
  const evalArg = (index: number) => evalNode(args[index], env);
  switch (name) {
    case 'coalesce': {
      checkArity(name, args, 1, MAX_NODES);
      for (const arg of args) {
        const value = evalNode(arg, env);
        if (value !== null) return value;
      }
      return null;
    }
    case 'len': {
      checkArity(name, args, 1, 1);
      const value = requireString(evalArg(0), name);
      return value === null ? null
        : Decimal.of(BigInt([...value.normalize('NFC')].length), 0);
    }
    case 'upper': case 'lower': case 'trim': {
      checkArity(name, args, 1, 1);
      const value = requireString(evalArg(0), name);
      if (value === null) return null;
      return name === 'upper' ? value.toUpperCase()
        : name === 'lower' ? value.toLowerCase() : value.trim();
    }
    case 'contains': case 'startsWith': case 'endsWith': {
      checkArity(name, args, 2, 2);
      const haystack = requireString(evalArg(0), name);
      const needle = requireString(evalArg(1), name);
      if (haystack === null || needle === null) return null;
      const a = haystack.normalize('NFC');
      const b = needle.normalize('NFC');
      return name === 'contains' ? a.includes(b)
        : name === 'startsWith' ? a.startsWith(b) : a.endsWith(b);
    }
    case 'round': {
      checkArity(name, args, 2, 2);
      const value = requireDecimal(evalArg(0), name);
      const digits = requireDecimal(evalArg(1), name);
      if (value === null || digits === null) return null;
      if (!digits.isInteger() || digits.compare(Decimal.of(-10n, 0)) < 0
        || digits.compare(Decimal.of(30n, 0)) > 0) {
        fail('EXPRESSION_EVAL_ERROR', tr('form.exprRoundDigits'));
      }
      return value.round(Number(digits.coef));
    }
    case 'date': {
      checkArity(name, args, 1, 1);
      const value = requireString(evalArg(0), name);
      return value === null ? null : ExprDate.parse(value);
    }
    case 'abs': {
      checkArity(name, args, 1, 1);
      const value = requireDecimal(evalArg(0), name);
      return value === null ? null : value.abs();
    }
    case 'min': case 'max': {
      checkArity(name, args, 1, MAX_NODES);
      let best: Value = null;
      for (const arg of args) {
        const value = evalNode(arg, env);
        if (value === null) continue;
        if (!(value instanceof Decimal) && !(value instanceof ExprDate)
          && !(value instanceof ExprTimestamp)) {
          typeError(name, tr('form.exprTypeNumber'), value);
        }
        if (best === null) {
          best = value;
        } else {
          const cmp = orderingCompare('<', value, best);
          if (name === 'min' ? cmp === true : cmp === false
            && orderingCompare('>', value, best) === true) best = value;
        }
      }
      return best;
    }
    case 'daysBetween': {
      checkArity(name, args, 2, 2);
      const from = requireDate(evalArg(0), name);
      const to = requireDate(evalArg(1), name);
      if (from === null || to === null) return null;
      return Decimal.of(BigInt(from.daysUntil(to)), 0);
    }
    case 'workingDays': {
      checkArity(name, args, 2, 3);
      const from = requireDate(evalArg(0), name);
      const to = requireDate(evalArg(1), name);
      const holidayText = args.length > 2
        ? requireString(evalArg(2), name) : '';
      if (from === null || to === null || holidayText === null) {
        return null;
      }
      const holidays = new Set(holidayText.split(',')
        .map((part) => part.trim()).filter(Boolean)
        .map((part) => ExprDate.parse(part).iso));
      const span = from.daysUntil(to);
      if (Math.abs(span) > 3660) {
        fail('EXPRESSION_EVAL_ERROR', tr('form.exprTypeError',
          [name, tr('form.exprTypeNumber'), tr('form.exprTypeNumber')]));
      }
      const sign = span < 0 ? -1 : 1;
      let count = 0;
      let day = sign < 0 ? to : from;
      const end = sign < 0 ? from : to;
      for (;;) {
        const dow = new Date(`${day.iso}T00:00:00Z`).getUTCDay();
        if (dow >= 1 && dow <= 5 && !holidays.has(day.iso)) count += 1;
        if (day.iso === end.iso) break;
        day = day.addDays(1);
      }
      return Decimal.of(BigInt(sign * count), 0);
    }
    case 'addDays': {
      checkArity(name, args, 2, 2);
      const date = requireDate(evalArg(0), name);
      const days = requireDecimal(evalArg(1), name);
      if (date === null || days === null) return null;
      if (!days.isInteger()
        || days.compare(Decimal.of(-365000n, 0)) < 0
        || days.compare(Decimal.of(365000n, 0)) > 0) {
        fail('EXPRESSION_EVAL_ERROR', tr('form.exprTypeError',
          [name, tr('form.exprTypeNumber'), tr('form.exprTypeNumber')]));
      }
      return date.addDays(Number(days.coef));
    }
    case 'year': case 'month': case 'day': {
      checkArity(name, args, 1, 1);
      const date = requireDate(evalArg(0), name);
      if (date === null) return null;
      return Decimal.of(BigInt(date[name]), 0);
    }
    case 'hourIn': case 'dateOf': {
      checkArity(name, args, 2, 2);
      const timestamp = requireTimestamp(evalArg(0), name);
      const timeZone = requireString(evalArg(1), name);
      if (timestamp === null || timeZone === null) return null;
      const parts = timestamp.partsIn(timeZone);
      if (name === 'hourIn') return Decimal.of(BigInt(parts.hour), 0);
      const pad = (n: number) => String(n).padStart(2, '0');
      return ExprDate.parse(
        `${parts.year}-${pad(parts.month)}-${pad(parts.day)}`);
    }
    default:
      return fail('EXPRESSION_UNKNOWN_FUNCTION',
        tr('form.functionNotAllowed', [name]));
  }
}

// --- Tổng hợp dòng con: sum/count/avg/min/max. ---
// Dạng: f(lines) · f(lines.amount) · f(lines.amount, lọc) ·
//       f(lines, chiếu) · f(lines, chiếu, lọc) · count(lines, lọc).
// Bỏ qua null; dòng chiếu ra null thì bỏ dòng; sum rỗng/toàn null = 0;
// count = số phần tử không null; avg/min/max rỗng/toàn null = null.

function evalAggregateCall(
  node: Extract<ExprNodeV2, { kind: 'aggregate' }>, env: EvalEnv,
): Value {
  const { name, collection: collectionName, projection, filter } = node;
  if (env.child) {
    fail('EXPRESSION_EVAL_ERROR', tr('form.exprAggregateTarget', [name]));
  }
  const collection = env.scope[collectionName];
  if (!Array.isArray(collection)) {
    // Tập con vắng mặt/không phải tập con: UNKNOWN_FIELD như phía
    // server (childCollections không có tên này). Lớp form vật chất
    // hoá subform rỗng thành [] trước khi tính computed.
    fail('EXPRESSION_UNKNOWN_FIELD',
      tr('form.exprUnknownVariable', [collectionName]));
  }
  env.aggregateElements += collection.length;
  if (env.aggregateElements > MAX_AGGREGATE_ELEMENTS) {
    fail('EXPRESSION_COST_LIMIT_EXCEEDED',
      tr('form.exprAggregateTooLarge', [MAX_AGGREGATE_ELEMENTS]));
  }
  if (!projection && name !== 'count') {
    fail('EXPRESSION_TYPE_ERROR', tr('form.exprAggregateTarget', [name]));
  }
  const decimals: Decimal[] = [];
  let counted = 0;
  let extreme: Value = null;
  for (const row of collection as unknown[]) {
    const child: Record<string, unknown> = row && typeof row === 'object'
      && !Array.isArray(row) ? row as Record<string, unknown> : {};
    const rowEnv: EvalEnv = { ...env, child };
    if (filter) {
      const keep = requireBoolean(evalNode(filter, rowEnv), name);
      env.aggregateElements = rowEnv.aggregateElements;
      if (keep !== true) continue;
    }
    if (!projection) {
      counted += 1;
      continue;
    }
    const raw = evalNode(projection, rowEnv);
    env.aggregateElements = rowEnv.aggregateElements;
    if (raw === null) continue;
    counted += 1;
    if (name === 'count') continue;
    if (name === 'sum' || name === 'avg') {
      decimals.push(requireDecimal(raw, name) as Decimal);
    } else {
      if (!(raw instanceof Decimal) && !(raw instanceof ExprDate)
        && !(raw instanceof ExprTimestamp)) {
        typeError(name, tr('form.exprTypeNumber'), raw);
      }
      if (extreme === null) {
        extreme = raw;
      } else if (name === 'min'
        ? orderingCompare('<', raw, extreme) === true
        : orderingCompare('>', raw, extreme) === true) {
        extreme = raw;
      }
    }
  }
  switch (name) {
    case 'count':
      return Decimal.of(BigInt(counted), 0);
    case 'sum':
      return decimals.reduce((total, value) => total.add(value), Decimal.ZERO);
    case 'avg': {
      if (counted === 0) return null;
      const total = decimals.reduce(
        (sum, value) => sum.add(value), Decimal.ZERO);
      return total.div(Decimal.of(BigInt(counted), 0));
    }
    case 'min': case 'max':
      return extreme;
    default:
      return fail('EXPRESSION_UNKNOWN_FUNCTION',
        tr('form.functionNotAllowed', [name]));
  }
}

function evalNode(node: ExprNodeV2, env: EvalEnv): Value {
  switch (node.kind) {
    case 'literal': return node.value;
    case 'path': return lookupPath(node.parts, env);
    case 'unary': {
      if (node.op === '!') {
        const value = requireBoolean(evalNode(node.arg, env), node.op);
        return value === null ? null : !value;
      }
      const value = requireDecimal(evalNode(node.arg, env), node.op);
      if (value === null) return null;
      return value.neg();
    }
    case 'ternary': {
      const cond = requireBoolean(evalNode(node.cond, env), '?:');
      if (cond === null) return null;
      return evalNode(cond ? node.then : node.otherwise, env);
    }
    case 'binary': return evalBinary(node, env);
    case 'call': return evalScalarCall(node, env);
    case 'aggregate': return evalAggregateCall(node, env);
    default:
      return fail('EXPRESSION_PARSE_ERROR', tr('form.invalidExpression'));
  }
}

/**
 * Đánh giá biểu thức ngữ nghĩa v2. Kết quả số là Decimal (chính xác),
 * ngày là ExprDate, thời điểm là ExprTimestamp; lớp form chuyển về
 * giá trị form bằng expressionValueToFormValue. Ném ExpressionErrorV2
 * (mã ổn định + thông điệp tiếng Việt) khi không hợp lệ.
 */
export function evaluateExpressionV2(
  text: string,
  scope: ExprScopeV2 = {},
  options: ExpressionV2Options = {},
): Value {
  const env: EvalEnv = {
    scope,
    context: options.context ?? 'record',
    now: options.now,
    aggregateElements: 0,
  };
  return evalNode(parseExpressionV2(text), env);
}

/** Decimal từ giá trị form (number hoặc chuỗi decimal của API mới);
 *  không phải số hợp lệ -> null. Lớp form dùng theo kiểu trường để
 *  không ép chuỗi text thành số. */
export function decimalFromFormValue(value: unknown): Decimal | null {
  if (value instanceof Decimal) return value;
  if (typeof value === 'number') {
    return Number.isFinite(value) ? Decimal.fromNumber(value) : null;
  }
  if (typeof value === 'string' && value.trim() !== '') {
    try {
      return Decimal.parse(value);
    } catch {
      return null;
    }
  }
  return null;
}

/**
 * Kết quả v2 -> giá trị form: Decimal thành number khi biểu diễn
 * chính xác được bằng number (payload cũ không đổi), ngoài khoảng đó
 * giữ chuỗi decimal chính xác; ExprDate/ExprTimestamp thành chuỗi ISO.
 */
export function expressionValueToFormValue(value: unknown): unknown {
  if (value instanceof Decimal) {
    const text = value.toString();
    const asNumber = Number(text);
    if (Number.isFinite(asNumber)
      && Decimal.parse(String(asNumber)).equals(value)) {
      return asNumber;
    }
    return text;
  }
  if (value instanceof ExprDate || value instanceof ExprTimestamp) {
    return value.toString();
  }
  return value;
}

// --- Type-check theo SchemaView (gương DefaultTypeChecker Java). ---
// Mọi kiểu đều nullable (null lan truyền lúc chạy) nên checker kiểm
// họ kiểu, không kiểm nullability: null hợp mọi vị trí, UNKNOWN
// (trường legacy không kiểu) được dung thứ — evaluator vẫn nghiêm
// ngặt lúc chạy. Trong chiếu/lọc tổng hợp, tên trần là trường phần
// tử tập con; giá trị ngoài lấy qua $record.<trường>. Không lồng
// tổng hợp trong tổng hợp.

export type ExprTypeV2 = 'DECIMAL' | 'STRING' | 'BOOLEAN' | 'DATE'
  | 'DATETIME' | 'ENUM' | 'REFERENCE' | 'CHILD_COLLECTION' | 'NULL'
  | 'UNKNOWN';

export interface SchemaViewV2 {
  /** Kiểu trường cấp một; undefined nếu trường không tồn tại. */
  fieldType(field: string): ExprTypeV2 | undefined;
  /** Kiểu trường phần tử tập con, vd lines.amount. */
  childFieldType(collection: string, field: string): ExprTypeV2 | undefined;
  /** Kiểu trường qua reference một cấp, vd customer.name. */
  referenceFieldType(field: string, targetField: string): ExprTypeV2 | undefined;
}

export interface TypeCheckOptionsV2 {
  /** 'form': $temp/$route đọc được (kiểu UNKNOWN); mặc định 'record'
   *  như phía server — biến ngữ cảnh lạ là UNKNOWN_FIELD. */
  context?: 'form' | 'record';
}

const SCALAR_ARITY: Record<string, [number, number]> = {
  len: [1, 1], upper: [1, 1], lower: [1, 1], trim: [1, 1],
  contains: [2, 2], startsWith: [2, 2], endsWith: [2, 2],
  round: [2, 2], abs: [1, 1], min: [1, -1], max: [1, -1],
  coalesce: [1, -1], date: [1, 1], daysBetween: [2, 2], workingDays: [2, 3],
  addDays: [2, 2], year: [1, 1], month: [1, 1], day: [1, 1],
  hourIn: [2, 2], dateOf: [2, 2],
};

function typeFail(message: string): never {
  return fail('EXPRESSION_TYPE_ERROR', message);
}

class TypeChecker {
  constructor(
    private schema: SchemaViewV2,
    private context: 'form' | 'record',
    private collection: string | null = null,
  ) {}

  check(node: ExprNodeV2): ExprTypeV2 {
    switch (node.kind) {
      case 'literal':
        return node.value === null ? 'NULL'
          : node.value instanceof Decimal ? 'DECIMAL'
            : typeof node.value === 'string' ? 'STRING' : 'BOOLEAN';
      case 'path': return this.path(node.parts);
      case 'unary': {
        const operand = this.check(node.arg);
        if (node.op === '-') {
          this.require(operand, '-', ['DECIMAL']);
          return operand === 'NULL' ? 'NULL' : 'DECIMAL';
        }
        this.require(operand, '!', ['BOOLEAN']);
        return 'BOOLEAN';
      }
      case 'binary': return this.binary(node);
      case 'ternary': {
        this.require(this.check(node.cond), '?:', ['BOOLEAN']);
        return this.unify(this.check(node.then), this.check(node.otherwise), '?:');
      }
      case 'call': return this.call(node);
      case 'aggregate': return this.aggregate(node);
      default: return typeFail(tr('form.invalidExpression'));
    }
  }

  private require(actual: ExprTypeV2, where: string, allowed: ExprTypeV2[]): void {
    if (actual === 'NULL' || actual === 'UNKNOWN') return;
    if (!allowed.includes(actual)) {
      typeFail(tr('form.exprTypeError', [where, allowed.join('/'), actual]));
    }
  }

  private isStringLike(type: ExprTypeV2): boolean {
    return type === 'STRING' || type === 'ENUM';
  }

  private unify(left: ExprTypeV2, right: ExprTypeV2, where: string): ExprTypeV2 {
    if (left === right) return left;
    if (left === 'NULL') return right;
    if (right === 'NULL') return left;
    if (left === 'UNKNOWN' || right === 'UNKNOWN') return 'UNKNOWN';
    if (this.isStringLike(left) && this.isStringLike(right)) return 'STRING';
    return typeFail(tr('form.exprTypeError', [where, left, right]));
  }

  private path(parts: string[]): ExprTypeV2 {
    const [root, ...rest] = parts;
    if (root.startsWith('$')) return this.contextPath(root, rest);
    if (parts.length > 2) {
      fail('EXPRESSION_REFERENCE_TOO_DEEP',
        tr('form.exprReferenceTooDeep', [parts.join('.')]));
    }
    if (this.collection !== null) {
      if (parts.length === 2) {
        fail('EXPRESSION_REFERENCE_TOO_DEEP',
          tr('form.exprReferenceTooDeep', [parts.join('.')]));
      }
      const childType = this.schema.childFieldType(this.collection, root);
      if (childType === undefined) {
        // Ngữ cảnh form: biến form ngoài đọc trần trong chiếu/lọc.
        if (this.context === 'form') return this.recordField(parts);
        fail('EXPRESSION_UNKNOWN_FIELD', tr('form.exprUnknownVariable', [root]));
      }
      return childType;
    }
    return this.recordField(parts);
  }

  private recordField(parts: string[]): ExprTypeV2 {
    const [head, field] = parts;
    const headType = this.schema.fieldType(head);
    if (headType === undefined) {
      fail('EXPRESSION_UNKNOWN_FIELD', tr('form.exprUnknownVariable', [head]));
    }
    if (field === undefined) {
      if (headType === 'CHILD_COLLECTION' || headType === 'REFERENCE') {
        typeFail(tr('form.exprUnknownField', [head]));
      }
      return headType;
    }
    if (headType === 'CHILD_COLLECTION') {
      typeFail(tr('form.exprCollectionNeedsAggregate', [parts.join('.')]));
    }
    if (headType !== 'REFERENCE' && headType !== 'UNKNOWN') {
      typeFail(tr('form.exprTypeError', [head, 'REFERENCE', headType]));
    }
    const targetType = this.schema.referenceFieldType(head, field);
    if (targetType === undefined) {
      fail('EXPRESSION_UNKNOWN_FIELD',
        tr('form.exprUnknownField', [parts.join('.')]));
    }
    return targetType;
  }

  private contextPath(root: string, rest: string[]): ExprTypeV2 {
    if (root === '$record' || root === '$input') {
      if (rest.length === 0) typeFail(tr('form.invalidVariablePath'));
      if (rest.length > 2) {
        fail('EXPRESSION_REFERENCE_TOO_DEEP',
          tr('form.exprReferenceTooDeep', [[root, ...rest].join('.')]));
      }
      return this.recordField(rest);
    }
    if (root === '$currentUser') {
      if (rest.length === 0 || (rest.length === 1 && rest[0] === 'id')) {
        return 'STRING';
      }
      fail('EXPRESSION_UNKNOWN_FIELD',
        tr('form.exprUnknownField', [[root, ...rest].join('.')]));
    }
    if (root === '$now') {
      if (rest.length > 0) {
        fail('EXPRESSION_UNKNOWN_FIELD',
          tr('form.exprUnknownField', [[root, ...rest].join('.')]));
      }
      return 'DATETIME';
    }
    if ((root === '$temp' || root === '$route' || root === '$response')
      && this.context === 'form') {
      return 'UNKNOWN';
    }
    return fail('EXPRESSION_UNKNOWN_FIELD', tr('form.exprUnknownVariable', [root]));
  }

  private binary(node: Extract<ExprNodeV2, { kind: 'binary' }>): ExprTypeV2 {
    const left = this.check(node.left);
    const right = this.check(node.right);
    const numeric = (): ExprTypeV2 => (
      left === 'UNKNOWN' || right === 'UNKNOWN' ? 'UNKNOWN' : 'DECIMAL');
    switch (node.op) {
      case '+': {
        const stringy = (a: ExprTypeV2, b: ExprTypeV2) => (
          this.isStringLike(a) && a !== 'ENUM'
          && (this.isStringLike(b) && b !== 'ENUM' || b === 'NULL'));
        if (stringy(left, right) || stringy(right, left)) return 'STRING';
        this.require(left, '+', ['DECIMAL']);
        this.require(right, '+', ['DECIMAL']);
        return numeric();
      }
      case '-': case '*': case '/': case '%':
        this.require(left, node.op, ['DECIMAL']);
        this.require(right, node.op, ['DECIMAL']);
        return numeric();
      case '==': case '!=':
        return 'BOOLEAN';
      case '<': case '<=': case '>': case '>=': {
        if (left !== 'NULL' && right !== 'NULL'
          && left !== 'UNKNOWN' && right !== 'UNKNOWN') {
          const orderable = left === right
            && ['DECIMAL', 'STRING', 'DATE', 'DATETIME'].includes(left);
          if (!orderable) {
            typeFail(tr('form.exprTypeError', [node.op, left, right]));
          }
        }
        return 'BOOLEAN';
      }
      case '&&': case '||':
        this.require(left, node.op, ['BOOLEAN']);
        this.require(right, node.op, ['BOOLEAN']);
        return 'BOOLEAN';
      default:
        return typeFail(tr('form.unsupportedOperator', [node.op]));
    }
  }

  private aggregate(
    node: Extract<ExprNodeV2, { kind: 'aggregate' }>,
  ): ExprTypeV2 {
    if (this.collection !== null) {
      typeFail(tr('form.exprAggregateTarget', [node.name]));
    }
    const collectionType = this.schema.fieldType(node.collection);
    if (collectionType === undefined) {
      fail('EXPRESSION_UNKNOWN_FIELD',
        tr('form.exprUnknownVariable', [node.collection]));
    }
    if (collectionType !== 'CHILD_COLLECTION' && collectionType !== 'UNKNOWN') {
      typeFail(tr('form.exprAggregateNotCollection', [node.collection]));
    }
    const inner = new TypeChecker(this.schema, this.context, node.collection);
    const projectionType = node.projection
      ? inner.check(node.projection) : null;
    if (node.filter) {
      inner.require(inner.check(node.filter), node.name, ['BOOLEAN']);
    }
    switch (node.name) {
      case 'count':
        return 'DECIMAL';
      case 'sum': case 'avg': {
        if (projectionType === null) {
          typeFail(tr('form.exprAggregateTarget', [node.name]));
        }
        this.require(projectionType, node.name, ['DECIMAL']);
        return 'DECIMAL';
      }
      case 'min': case 'max': {
        if (projectionType === null) {
          typeFail(tr('form.exprAggregateTarget', [node.name]));
        }
        this.require(projectionType, node.name,
          ['DECIMAL', 'DATE', 'DATETIME']);
        return projectionType;
      }
      default:
        return fail('EXPRESSION_UNKNOWN_FUNCTION',
          tr('form.functionNotAllowed', [node.name]));
    }
  }

  private call(node: Extract<ExprNodeV2, { kind: 'call' }>): ExprTypeV2 {
    const arity = SCALAR_ARITY[node.name];
    if (!arity) {
      fail('EXPRESSION_UNKNOWN_FUNCTION',
        tr('form.functionNotAllowed', [node.name]));
    }
    if (node.args.length < arity[0]
      || (arity[1] >= 0 && node.args.length > arity[1])) {
      typeFail(tr('form.exprArity', [node.name, arity[0], arity[1]]));
    }
    const types = node.args.map((arg) => this.check(arg));
    const req = (index: number, allowed: ExprTypeV2[]) => (
      this.require(types[index], node.name, allowed));
    switch (node.name) {
      case 'len':
        req(0, ['STRING', 'ENUM']); return 'DECIMAL';
      case 'upper': case 'lower': case 'trim':
        req(0, ['STRING', 'ENUM']); return 'STRING';
      case 'contains': case 'startsWith': case 'endsWith':
        req(0, ['STRING', 'ENUM']); req(1, ['STRING', 'ENUM']);
        return 'BOOLEAN';
      case 'round':
        req(0, ['DECIMAL']); req(1, ['DECIMAL']); return 'DECIMAL';
      case 'abs':
        req(0, ['DECIMAL']); return 'DECIMAL';
      case 'min': case 'max': {
        let result = types[0];
        for (const type of types) {
          this.require(type, node.name, ['DECIMAL', 'DATE', 'DATETIME']);
          result = this.unify(result, type, node.name);
        }
        return result;
      }
      case 'coalesce': {
        let result: ExprTypeV2 = 'NULL';
        for (const type of types) result = this.unify(result, type, node.name);
        return result;
      }
      case 'date':
        req(0, ['STRING']); return 'DATE';
      case 'daysBetween':
        req(0, ['DATE']); req(1, ['DATE']); return 'DECIMAL';
      case 'workingDays':
        req(0, ['DATE']); req(1, ['DATE']);
        if (types.length > 2) req(2, ['STRING']);
        return 'DECIMAL';
      case 'addDays':
        req(0, ['DATE']); req(1, ['DECIMAL']); return 'DATE';
      case 'year': case 'month': case 'day':
        req(0, ['DATE']); return 'DECIMAL';
      case 'hourIn':
        req(0, ['DATETIME']); req(1, ['STRING']);
        this.requireZoneLiteral(node.args[1]); return 'DECIMAL';
      case 'dateOf':
        req(0, ['DATETIME']); req(1, ['STRING']);
        this.requireZoneLiteral(node.args[1]); return 'DATE';
      default:
        return fail('EXPRESSION_UNKNOWN_FUNCTION',
          tr('form.functionNotAllowed', [node.name]));
    }
  }

  private requireZoneLiteral(arg: ExprNodeV2): void {
    if (arg.kind === 'literal' && typeof arg.value === 'string') {
      try {
        new Intl.DateTimeFormat('en-US', { timeZone: arg.value });
      } catch {
        typeFail(tr('form.exprInvalidTimezone', [arg.value]));
      }
    }
  }
}

/** Kiểm kiểu biểu thức v2 theo schema; ném ExpressionErrorV2 với mã
 *  EXPRESSION_TYPE_ERROR / UNKNOWN_FIELD / UNKNOWN_FUNCTION /
 *  REFERENCE_TOO_DEEP khi không hợp lệ. */
export function checkExpressionV2(
  text: string,
  schema: SchemaViewV2,
  options: TypeCheckOptionsV2 = {},
): ExprTypeV2 {
  return new TypeChecker(schema, options.context ?? 'record')
    .check(parseExpressionV2(text));
}
