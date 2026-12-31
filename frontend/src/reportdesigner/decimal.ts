/** Exact decimal arithmetic for Pageless totals (S10).
 *
 * Server totals arrive as decimal strings (BigDecimal); a
 * float round-trip silently rounded 987.653.461.680.111,61
 * to ...,6 (QA4). Everything here is scaled-BigInt: parse,
 * sum/min/max/average and pattern formatting never touch
 * Number for the value itself. */

export type DecimalParts = { scaled: bigint; scale: number };

export function parseDecimalParts(
  text: string,
): DecimalParts | null {
  const match = /^(-?)(\d+)(?:\.(\d+))?(?:[eE]([+-]?\d+))?$/
    .exec(text.trim());
  if (!match) return null;
  const frac = match[3] ?? "";
  let scaled = BigInt(match[2] + frac);
  let scale = frac.length;
  const exp = Number(match[4] ?? 0);
  if (exp > 0) {
    if (exp >= scale) {
      scaled *= 10n ** BigInt(exp - scale);
      scale = 0;
    } else scale -= exp;
  } else if (exp < 0) scale += -exp;
  return { scaled: match[1] ? -scaled : scaled, scale };
}

export function decimalText(parts: DecimalParts): string {
  const { scaled, scale } = parts;
  const sign = scaled < 0n ? "-" : "";
  const digits = (scaled < 0n ? -scaled : scaled).toString()
    .padStart(scale + 1, "0");
  if (scale === 0) return sign + digits;
  const intPart = digits.slice(0, -scale);
  const frac = digits.slice(-scale).replace(/0+$/, "");
  return sign + intPart + (frac ? `.${frac}` : "");
}

/** Canonical decimal string for a raw value, or null. Numbers
 *  already lost precision upstream; strings stay exact. */
export function canonicalDecimal(
  value: unknown,
): string | null {
  if (typeof value === "number") {
    return Number.isFinite(value) ? String(value) : null;
  }
  if (typeof value !== "string") return null;
  const parts = parseDecimalParts(value);
  return parts ? decimalText(parts) : null;
}

/** Parse an authored numeric literal without the L36 x100
 *  corruption: a single dot is a canonical decimal point
 *  ("1.5" = 1.5, "125500000.50" unscaled), a comma is the
 *  vi-VN decimal separator with dot grouping ("1.234,56"),
 *  and multiple dots with no comma are vi grouping
 *  ("1.234.567"). Anything else is null, never guessed. */
export function parseAuthoredNumber(raw: string): number | null {
  const text = raw.trim();
  if (!/^-?[\d.,]+$/.test(text)) return null;
  let normalized: string;
  if (text.includes(",")) {
    if (!/^-?\d{1,3}(\.\d{3})*,\d+$/.test(text)
        && !/^-?\d+,\d+$/.test(text)) return null;
    normalized = text.replace(/\./g, "").replace(",", ".");
  } else if ((text.match(/\./g) ?? []).length > 1) {
    if (!/^-?\d{1,3}(\.\d{3})+$/.test(text)) return null;
    normalized = text.replace(/\./g, "");
  } else {
    normalized = text;
  }
  const value = Number(normalized);
  return Number.isFinite(value) ? value : null;
}

export type DecimalAggregate =
  "SUM" | "COUNT" | "AVERAGE" | "MIN" | "MAX"
  | "DISTINCT_COUNT" | "STDDEV" | "VARIANCE";

/** Aggregate canonical decimal strings exactly. COUNT counts
 *  present values; an all-null set yields null (dash, never a
 *  fabricated 0). AVERAGE/VARIANCE/STDDEV keep 10 fractional
 *  digits, trimmed. VARIANCE/STDDEV are the population forms
 *  (divide by n) the Jasper PDF variable computes, so Pageless
 *  equals PDF: [2,4,4,4,5,5,7,9] -> variance 4, stddev 2. */
/** numerator/denominator as decimal text, 10 frac digits. */
function roundedQuotientText(
  numerator: bigint, denominator: bigint,
): string {
  const scaled = numerator * 10n ** 10n;
  let quotient = scaled / denominator;
  const remainder = scaled % denominator;
  if (remainder * 2n >= denominator) quotient += 1n;
  return decimalText({ scaled: quotient, scale: 10 });
}

/** Floor integer square root (Newton) for BigInt. */
function integerSqrt(value: bigint): bigint {
  if (value < 2n) return value;
  let x = value;
  let y = (x + 1n) / 2n;
  while (y < x) {
    x = y;
    y = (x + value / x) / 2n;
  }
  return x;
}

/** Fraction scale a numeric pattern displays, or null for
 *  date/text patterns. Percent displays value x 100, so the
 *  raw scale is frac + 2. Mirror of BE ReportMath.patternScale:
 *  detail lines round HALF_UP at this scale and a SUM footer
 *  adds the rounded lines (accounting contract). */
export function patternScale(
  pattern: string | undefined | null,
): number | null {
  if (!pattern) return null;
  const p = pattern.trim();
  if (!p.startsWith("#") && !p.startsWith("0")) return null;
  const unquoted = p.replace(/'[^']*'/g, "")
    .replace(/"[^"]*"/g, "");
  const dot = unquoted.indexOf(".");
  let frac = 0;
  if (dot >= 0) {
    for (const c of unquoted.slice(dot + 1)) {
      if (c === "#" || c === "0") frac++;
      else break;
    }
  }
  return frac + (unquoted.includes("%") ? 2
    : unquoted.includes("\u2030") ? 3 : 0);
}

/** Round a canonical decimal HALF_UP (away from zero) at scale. */
export function roundDecimalText(
  value: string | number | null | undefined, scale: number,
): string | null {
  const canonical = canonicalDecimal(value);
  if (canonical === null) return null;
  const parts = parseDecimalParts(canonical)!;
  if (parts.scale <= scale) return canonical;
  const drop = 10n ** BigInt(parts.scale - scale);
  let quotient = parts.scaled / drop;
  const remainder = parts.scaled % drop;
  const absRem = remainder < 0n ? -remainder : remainder;
  if (absRem * 2n >= drop) {
    quotient += parts.scaled < 0n ? -1n : 1n;
  }
  return decimalText({ scaled: quotient, scale });
}

export function aggregateDecimal(
  values: readonly (string | number | null | undefined)[],
  kind: DecimalAggregate,
  displayScale?: number | null,
): string | null {
  const texts = values
    .map((v) => canonicalDecimal(v))
    .filter((v): v is string => v !== null)
    .map((v) => kind === "SUM" && displayScale != null
      ? roundDecimalText(v, displayScale)! : v);
  if (kind === "COUNT") {
    return values.some((v) => v !== null && v !== undefined)
      ? String(texts.length) : null;
  }
  if (kind === "DISTINCT_COUNT") {
    // Canonical texts: 1.0 and 1.00 are one value.
    return values.some((v) => v !== null && v !== undefined)
      ? String(new Set(texts).size) : null;
  }
  if (texts.length === 0) return null;
  const parts = texts.map((t) => parseDecimalParts(t)!);
  const scale = Math.max(...parts.map((p) => p.scale));
  const scaled = parts.map((p) =>
    p.scaled * 10n ** BigInt(scale - p.scale));
  const sum = scaled.reduce((a, b) => a + b, 0n);
  switch (kind) {
    case "SUM":
      return decimalText({ scaled: sum, scale });
    case "MIN":
      return decimalText({
        scaled: scaled.reduce((a, b) => (b < a ? b : a)), scale,
      });
    case "MAX":
      return decimalText({
        scaled: scaled.reduce((a, b) => (b > a ? b : a)), scale,
      });
    case "VARIANCE":
    case "STDDEV": {
      // Population variance as an exact rational:
      // (n*sum(x^2) - sum(x)^2) / n^2 / 10^(2*scale).
      const n = BigInt(scaled.length);
      const sumSq = scaled.reduce((a, b) => a + b * b, 0n);
      const numerator = n * sumSq - sum * sum;
      const denominator = n * n * 10n ** BigInt(2 * scale);
      if (kind === "VARIANCE") {
        return roundedQuotientText(numerator, denominator);
      }
      // stddev = sqrt(numerator/denominator), 10 frac digits:
      // integer sqrt of variance * 10^20, rounded half-up.
      const scaled20 = numerator * 10n ** 20n;
      let root = integerSqrt(scaled20 / denominator);
      // Round up when (root + 0.5)^2 <= variance * 10^20.
      const twice = 2n * root + 1n;
      if (twice * twice * denominator <= 4n * scaled20) {
        root += 1n;
      }
      return decimalText({ scaled: root, scale: 10 });
    }
    case "AVERAGE": {
      const count = BigInt(texts.length);
      const avgScale = scale + 10;
      const numerator = sum * 10n ** 10n;
      let quotient = numerator / count;
      const remainder = numerator % count;
      const absRem = remainder < 0n ? -remainder : remainder;
      if (absRem * 2n >= count) {
        quotient += numerator < 0n ? -1n : 1n;
      }
      return decimalText({ scaled: quotient, scale: avgScale });
    }
  }
}

/** Format a canonical decimal with a Jasper-style pattern
 *  (#,##0 / #,##0.00 / #,##0.## / percent) in vi-VN grouping,
 *  rounding half-up at the pattern digits, exactly. */
export function formatDecimalPattern(
  value: unknown, pattern: string,
): string | null {
  const canonical = canonicalDecimal(value);
  if (canonical === null) return null;
  // Negative section "#,##0;[Red](#,##0)": parentheses instead of
  // the minus sign (the [Red] colour is applied by the cell
  // renderer / Jasper pattern, not by this text formatter).
  const sections = pattern.split(";");
  const negativeParen = sections.length > 1
    && canonical.startsWith("-")
    && sections[1].includes("(");
  if (sections.length > 1) {
    pattern = canonical.startsWith("-")
      ? sections[1].replace(/\[[A-Za-z]+\]/g, "")
          .replace(/[()]/g, "")
      : sections[0];
  }
  let parts = parseDecimalParts(canonical)!;
  const percent = pattern.includes("%");
  if (percent) {
    parts = { scaled: parts.scaled * 100n, scale: parts.scale };
  }
  const dot = pattern.indexOf(".");
  const fracPattern = dot >= 0
    ? pattern.slice(dot + 1).replace(/[^0#]/g, "") : "";
  const maxDigits = fracPattern.length;
  const minDigits = (fracPattern.match(/0/g) ?? []).length;
  let { scaled, scale } = parts;
  if (scale > maxDigits) {
    const drop = 10n ** BigInt(scale - maxDigits);
    let quotient = scaled / drop;
    const remainder = scaled % drop;
    const absRem = remainder < 0n ? -remainder : remainder;
    if (absRem * 2n >= drop) {
      quotient += scaled < 0n ? -1n : 1n;
    }
    scaled = quotient;
    scale = maxDigits;
  } else if (scale < minDigits) {
    scaled *= 10n ** BigInt(minDigits - scale);
    scale = minDigits;
  }
  const sign = scaled < 0n && !negativeParen ? "-" : "";
  const digits = (scaled < 0n ? -scaled : scaled).toString()
    .padStart(scale + 1, "0");
  const intPart = scale === 0 ? digits : digits.slice(0, -scale);
  let frac = scale === 0 ? "" : digits.slice(-scale);
  while (frac.length > minDigits && frac.endsWith("0")) {
    frac = frac.slice(0, -1);
  }
  const grouped = intPart.replace(/^0+(?=\d)/, "")
    .replace(/\B(?=(\d{3})+(?!\d))/g, ".");
  const body = sign + grouped + (frac ? `,${frac}` : "")
    + (percent ? "%" : "");
  return negativeParen && scaled < 0n ? `(${body})` : body;
}
