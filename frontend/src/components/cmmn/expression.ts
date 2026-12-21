/**
 * Syntax check for EL/JUEL condition expressions (${approved && ...}),
 * mirroring the backend ExpressionSyntaxChecker so the editor flags a
 * malformed sentry condition locally instead of only failing at case
 * start. Grammar only — never evaluates.
 */

const WORD_OPERATORS = new Set([
  'and', 'or', 'not', 'empty', 'div', 'mod',
  'eq', 'ne', 'lt', 'gt', 'le', 'ge', 'instanceof',
]);
const LITERALS = new Set(['true', 'false', 'null']);

/** True when the text inside ${...} is a valid expression. */
export function isValidExpression(inner: string): boolean {
  if (!inner.trim()) return false;
  const p = new Parser(inner);
  try {
    p.expression();
    p.ws();
    return p.atEnd();
  } catch {
    return false;
  }
}

/**
 * True when a condition field value is usable: a bare variable name,
 * or exactly one ${...}/#{...} wrapper spanning the whole text whose
 * inside parses. Text outside the wrapper (${approved} xyz) is
 * invalid, and a '}' inside a string literal does not close the
 * wrapper early.
 */
export function isValidCondition(value: string): boolean {
  const text = value.trim();
  if (!text) return true;
  // Bare shorthand is a plain variable name only; an operator
  // expression without ${...} never reaches the engine as EL.
  if (/^[A-Za-z_][\w.]*$/.test(text)) return true;
  const close = wrapperClose(text);
  if (close !== text.length - 1) return false;
  return isValidExpression(text.slice(2, close));
}

/** Index of the '}' closing a leading ${/#{ wrapper, or -1. */
function wrapperClose(text: string): number {
  if (text.length < 3 || (text[0] !== '$' && text[0] !== '#')
    || text[1] !== '{') return -1;
  let depth = 1;
  let quote = '';
  for (let i = 2; i < text.length; i++) {
    const c = text[i];
    if (quote) {
      if (c === '\\') i++;
      else if (c === quote) quote = '';
    } else if (c === "'" || c === '"') quote = c;
    else if (c === '{') depth++;
    else if (c === '}' && --depth === 0) return i;
  }
  return -1;
}

class Parser {
  private pos = 0;
  constructor(private readonly text: string) {}

  atEnd(): boolean { return this.pos >= this.text.length; }
  private peek(): string { return this.text[this.pos] ?? ''; }
  ws(): void {
    while (!this.atEnd() && /\s/.test(this.peek())) this.pos++;
  }
  private fail(): never { throw new Error('syntax'); }

  expression(): void {
    this.or();
    this.ws();
    if (this.peek() === '?') {
      this.pos++;
      this.expression();
      this.ws();
      if (this.peek() !== ':') this.fail();
      this.pos++;
      this.expression();
    }
  }
  private or(): void {
    this.and();
    while (this.symbol('||') || this.word('or')) this.and();
  }
  private and(): void {
    this.equality();
    while (this.symbol('&&') || this.word('and')) this.equality();
  }
  private equality(): void {
    this.relational();
    while (this.symbol('==') || this.symbol('!=')
      || this.word('eq') || this.word('ne')) this.relational();
  }
  private relational(): void {
    this.additive();
    while (this.symbol('<=') || this.symbol('>=')
      || this.symbol('<') || this.symbol('>')
      || this.word('lt') || this.word('gt') || this.word('le')
      || this.word('ge') || this.word('instanceof')) this.additive();
  }
  private additive(): void {
    this.multiplicative();
    for (;;) {
      this.ws();
      if (this.peek() === '+' || this.peek() === '-') {
        this.pos++;
        this.multiplicative();
      } else return;
    }
  }
  private multiplicative(): void {
    this.unary();
    for (;;) {
      this.ws();
      if (['*', '/', '%'].includes(this.peek())) {
        this.pos++;
        this.unary();
      } else if (this.word('div') || this.word('mod')) {
        this.unary();
      } else return;
    }
  }
  private unary(): void {
    this.ws();
    if (['!', '-', '+'].includes(this.peek())) {
      this.pos++;
      this.unary();
      return;
    }
    if (this.word('not') || this.word('empty')) {
      this.unary();
      return;
    }
    this.postfix();
  }
  private postfix(): void {
    this.primary();
    for (;;) {
      this.ws();
      if (this.peek() === '.') {
        this.pos++;
        this.identifier();
        this.ws();
        if (this.peek() === '(') this.args();
      } else if (this.peek() === '[') {
        this.pos++;
        this.expression();
        this.ws();
        if (this.peek() !== ']') this.fail();
        this.pos++;
      } else return;
    }
  }
  private args(): void {
    this.pos++;
    this.ws();
    if (this.peek() === ')') { this.pos++; return; }
    this.expression();
    for (;;) {
      this.ws();
      if (this.peek() === ',') {
        this.pos++;
        this.expression();
      } else if (this.peek() === ')') {
        this.pos++;
        return;
      } else this.fail();
    }
  }
  private primary(): void {
    this.ws();
    if (this.atEnd()) this.fail();
    const c = this.peek();
    if (c === '(') {
      this.pos++;
      this.expression();
      this.ws();
      if (this.peek() !== ')') this.fail();
      this.pos++;
      return;
    }
    if (c === "'" || c === '"') { this.string(c); return; }
    if (/\d/.test(c)) { this.number(); return; }
    if (/[A-Za-z_$]/.test(c)) {
      const word = this.identifier();
      if (WORD_OPERATORS.has(word)) this.fail();
      // Namespaced function (cmmn:isStageCompletable()): ':' must
      // touch the prefix and a call must follow, otherwise ':' is
      // the ternary separator (a ? b : c).
      if (this.peek() === ':' && !LITERALS.has(word)
        && this.namespacedCallAhead()) {
        this.pos++;
        this.identifier();
        this.ws();
        this.args();
      } else {
        this.ws();
        if (this.peek() === '(' && !LITERALS.has(word)) this.args();
      }
      return;
    }
    this.fail();
  }
  /** At a ':' — true for `:name(` (namespaced call). */
  private namespacedCallAhead(): boolean {
    let i = this.pos + 1;
    if (!/[A-Za-z_$]/.test(this.text[i] ?? '')) return false;
    while (/[\w$]/.test(this.text[i] ?? '')) i++;
    while (/\s/.test(this.text[i] ?? '')) i++;
    return this.text[i] === '(';
  }
  private identifier(): string {
    this.ws();
    const start = this.pos;
    if (!/[A-Za-z_$]/.test(this.peek())) this.fail();
    this.pos++;
    while (/[\w$]/.test(this.peek())) this.pos++;
    return this.text.slice(start, this.pos);
  }
  private string(quote: string): void {
    this.pos++;
    while (!this.atEnd()) {
      const c = this.text[this.pos++];
      if (c === '\\') this.pos++;
      else if (c === quote) return;
    }
    this.fail();
  }
  private number(): void {
    while (/\d/.test(this.peek())) this.pos++;
    if (this.peek() === '.' && /\d/.test(this.text[this.pos + 1] ?? '')) {
      this.pos++;
      while (/\d/.test(this.peek())) this.pos++;
    }
  }
  private symbol(symbol: string): boolean {
    this.ws();
    if (this.text.startsWith(symbol, this.pos)) {
      this.pos += symbol.length;
      return true;
    }
    return false;
  }
  private word(word: string): boolean {
    this.ws();
    if (!this.text.startsWith(word, this.pos)) return false;
    const after = this.text[this.pos + word.length] ?? '';
    if (/[\w]/.test(after)) return false;
    this.pos += word.length;
    return true;
  }
}
