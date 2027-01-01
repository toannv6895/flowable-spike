import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join, relative, sep } from 'node:path';
import { describe, expect, it } from 'vitest';
import baseline from './literalBaseline.json';

/**
 * i18n literal gate, whole frontend/src (Robert L48).
 *
 * The report designer already had a zero-literal gate; the rest
 * of the app had 121+ ungated Vietnamese literals (measured
 * baseline: see literalBaseline.json). This ratchet freezes the
 * per-file count of lines carrying Vietnamese diacritics outside
 * the dictionaries (i18n/, any messages/ dir) and tests: a file
 * may only shrink, a new file must start at zero. Visible text
 * belongs in the dictionary via t(). Comments are not counted.
 * Limitation (same as the designer gate): Vietnamese without
 * diacritics is not detectable reliably.
 */

const VI_DIACRITIC =
  /[àáâãèéêìíĩòóôõùúũýăđơưạảấầẩẫậắằẳẵặẹẻẽếềểễệỉịọỏốồổỗộớờởỡợụủứừửữựỳỵỷỹ]/i;

/** Remove block comments so Vietnamese comment text does not
 *  count as a UI literal; newlines are preserved. Line comments
 *  are excluded per line in scan() as before. */
function stripBlockComments(src: string): string {
  return src.replace(/\/\*[\s\S]*?\*\//g, (m) =>
    m.replace(/[^\n]/g, ''),
  );
}

/** Lines carrying a paired vi/en dictionary entry are already
 *  translated (decentralised dictionary), not untranslated UI
 *  literals: `vi: '...'` entries, inline { vi: ..., en: ... }
 *  pairs, and the đ-normalize regex. Unpaired Vietnamese still
 *  counts. Exported for the seeded scanner test. */
export function isPairedDictionaryLine(line: string): boolean {
  return /^\s*vi\s*:/.test(line)
    || (/\bvi\s*:/.test(line) && /\ben\s*:/.test(line))
    || line.includes("/đ/g");
}

export function countLiteralLines(text: string): number {
  let count = 0;
  for (const line of stripBlockComments(text).split('\n')) {
    const trimmed = line.trim();
    if (trimmed.startsWith('//')) continue;
    if (isPairedDictionaryLine(line)) continue;
    if (VI_DIACRITIC.test(line)) count += 1;
  }
  return count;
}

function scan(dir: string, root: string, out: Map<string, number>) {
  for (const entry of readdirSync(dir)) {
    const path = join(dir, entry);
    const rel = relative(root, path);
    if (statSync(path).isDirectory()) {
      if (entry === 'messages' || rel === join('src', 'i18n')) {
        continue;
      }
      scan(path, root, out);
      continue;
    }
    if (!/\.tsx?$/.test(entry) || entry.includes('.test.')) continue;
    if (entry === 'i18n.ts') continue; // dictionary module
    const count = countLiteralLines(readFileSync(path, 'utf8'));
    if (count > 0) out.set(rel.split(sep).join('/'), count);
  }
}

describe('i18n literal ratchet (Robert L48)', () => {
  it('no file gains Vietnamese literals beyond baseline', () => {
    const root = join(process.cwd());
    const current = new Map<string, number>();
    scan(join(root, 'src'), root, current);
    const grown: string[] = [];
    for (const [file, count] of current) {
      const allowed =
        (baseline as Record<string, number>)[file] ?? 0;
      if (count > allowed) {
        grown.push(`${file}: ${count} > baseline ${allowed}`);
      }
    }
    expect(grown).toEqual([]);
  });

  it('scanner: paired vi/en exempt, unpaired still counts', () => {
    expect(countLiteralLines(
      "const a = { vi: 'Tổng cộng', en: 'Total' };")).toBe(0);
    expect(countLiteralLines("  vi: 'Tổng cộng',")).toBe(0);
    expect(countLiteralLines(
      "const a = 'Tổng cộng';")).toBe(1);
    expect(countLiteralLines(
      "const a = { vi: 'Tổng cộng' };")).toBe(1);
    expect(countLiteralLines(
      "x.replace(/đ/g, 'd')")).toBe(0);
  });
});

