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
    let count = 0;
    const text = stripBlockComments(readFileSync(path, 'utf8'));
    for (const line of text.split('\n')) {
      const trimmed = line.trim();
      if (trimmed.startsWith('//')) continue;
      if (VI_DIACRITIC.test(line)) count += 1;
    }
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
});

