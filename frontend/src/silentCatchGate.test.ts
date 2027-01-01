import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join, relative, sep } from 'node:path';
import { describe, expect, it } from 'vitest';
import baseline from './silentCatchBaseline.json';

/**
 * Robert L06 silent-catch ratchet: a catch that swallows an error
 * into []/null/undefined/false hides failures (an ACL/permission
 * fetch failure once silently deleted the deny/guard). Existing
 * sites are frozen per file in silentCatchBaseline.json and may
 * only shrink; a new file must start at zero. Surface the error
 * (toast/state) or fail closed instead.
 */
const SILENT =
  /catch\s*(\([^)]*\))?\s*\{\s*\}|\.catch\(\(\)\s*=>\s*(\[\]|\{\}|null|undefined|false)/;

function scan(dir: string, root: string, out: Map<string, number>) {
  for (const entry of readdirSync(dir)) {
    const path = join(dir, entry);
    if (statSync(path).isDirectory()) {
      scan(path, root, out);
      continue;
    }
    if (!/\.tsx?$/.test(entry) || entry.includes('.test.')) continue;
    let count = 0;
    for (const line of readFileSync(path, 'utf8').split('\n')) {
      if (SILENT.test(line)) count += 1;
    }
    if (count > 0) {
      out.set(relative(root, path).split(sep).join('/'), count);
    }
  }
}

describe('silent-catch ratchet (Robert L06)', () => {
  it('no file gains silent catches beyond baseline', () => {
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

  it('role-version fetches never swallow errors into []', () => {
    const api = readFileSync(
      join(process.cwd(), 'src/components/hub/api.ts'), 'utf8');
    const panel = readFileSync(
      join(process.cwd(), 'src/components/hub/RolesPanel.tsx'),
      'utf8');
    expect(api).not.toMatch(/versions`\)\s*\n?\s*\.catch\(\(\) => \[\]/);
    expect(panel).not.toMatch(/roleVersions\([\s\S]{0,80}?\.catch/);
  });
});
