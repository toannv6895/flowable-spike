#!/usr/bin/env node
/**
 * Cổng axe cứng trên Chromium thật (desktop 1440x900).
 *
 * Vì sao không chạy axe trong jsdom/vitest: jsdom không có layout
 * thật nên color-contrast, focus visible và panel-fill đo không đáng
 * tin (jest-axe phải tắt color-contrast). Cổng này phục vụ bản
 * Storybook tĩnh, mở từng story trong Chromium, tiêm axe-core
 * (MPL-2.0, dev-only) và fail khi có violation không miễn trừ hợp lệ.
 * Axe xanh không đồng nghĩa đạt WCAG: tương phản token vẫn do
 * uiGateA11y.ts đo, bố cục/focus do UI Gate trên Chromium thật chấm.
 *
 * Dùng:
 *   npm run build-storybook
 *   node scripts/axe-gate.mjs [--screenshots <dir>] [--golden <dir>]
 *                             [--only <substring>] [--json <file>]
 * CHROMIUM_PATH: đường dẫn Chromium có sẵn (mặc định Playwright tự tìm;
 * CI chạy `npx playwright install chromium` một lần).
 */
import { createHash } from 'node:crypto';
import { createServer } from 'node:http';
import {
  existsSync, mkdirSync, readFileSync, writeFileSync,
} from 'node:fs';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';
import {
  applyExemptions, unusedExemptions, validateExemptions,
} from './axeGateCore.mjs';

const root = fileURLToPath(new URL('..', import.meta.url));
const staticDir = join(root, 'storybook-static');
const args = process.argv.slice(2);
const opt = (name) => {
  const i = args.indexOf(name);
  return i >= 0 ? args[i + 1] : undefined;
};
const screenshotsDir = opt('--screenshots');
const goldenDir = opt('--golden');
const only = opt('--only');
const jsonOut = opt('--json');

if (!existsSync(join(staticDir, 'index.json'))) {
  console.error('Thiếu storybook-static/index.json — chạy npm run build-storybook trước.');
  process.exit(2);
}

const exemptions = JSON.parse(readFileSync(
  join(root, 'src/stories/axe-exemptions.json'), 'utf8'));
const exemptionProblems = validateExemptions(exemptions);
if (exemptionProblems.length > 0) {
  console.error('Miễn trừ axe không hợp lệ (S14):');
  exemptionProblems.forEach((p) => console.error(`  - ${p}`));
  process.exit(1);
}

const index = JSON.parse(readFileSync(join(staticDir, 'index.json'), 'utf8'));
const stories = Object.values(index.entries ?? index.stories ?? {})
  .filter((e) => e.type === 'story')
  .filter((e) => !only || e.id.includes(only))
  .sort((a, b) => a.id.localeCompare(b.id));
if (stories.length === 0) {
  console.error('Không có story nào khớp.');
  process.exit(2);
}

const MIME = {
  '.html': 'text/html', '.js': 'text/javascript', '.mjs': 'text/javascript',
  '.css': 'text/css', '.json': 'application/json', '.svg': 'image/svg+xml',
  '.png': 'image/png', '.woff2': 'font/woff2', '.ico': 'image/x-icon',
};
const server = createServer((req, res) => {
  const path = normalize(decodeURIComponent(req.url.split('?')[0]));
  const file = join(staticDir, path === '/' ? 'index.html' : path);
  if (!file.startsWith(staticDir) || !existsSync(file)) {
    res.writeHead(404).end();
    return;
  }
  res.writeHead(200, { 'content-type': MIME[extname(file)] ?? 'application/octet-stream' });
  res.end(readFileSync(file));
});
await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
const base = `http://127.0.0.1:${server.address().port}`;

const axeSource = readFileSync(
  join(root, 'node_modules/axe-core/axe.min.js'), 'utf8');
const browser = await chromium.launch({
  executablePath: process.env.CHROMIUM_PATH || undefined,
  args: ['--no-sandbox'],
});
const page = await browser.newPage({ viewport: { width: 1440, height: 900 } });

const used = new Set();
const report = [];
let failures = 0;
const manifest = {};

for (const story of stories) {
  const url = `${base}/iframe.html?id=${story.id}&viewMode=story`;
  const entry = { id: story.id, title: story.title, name: story.name };
  try {
    await page.goto(url, { waitUntil: 'networkidle', timeout: 30000 });
    await page.waitForTimeout(350);

    if ((story.tags ?? []).includes('overlay-open')) {
      const trigger = page.getByRole('button', { name: /Mở|Open/ }).first();
      await trigger.click();
      await page.waitForTimeout(450);
      entry.overlayOpened = await page
        .locator('[role="dialog"], .ant-modal-wrap').first()
        .isVisible().catch(() => false);
      if (!entry.overlayOpened) {
        entry.error = 'overlay không mở được bằng trigger';
        failures += 1;
      }
    }

    if ((story.tags ?? []).includes('keyboard-check')) {
      // Play function của story có thể đã Tab qua các control và
      // Chromium giữ điểm bắt đầu Tab tuần tự sau blur; cổng Tab
      // tiếp tối đa 10 lần tới control đầu tiên để đo độc lập.
      for (let i = 0; i < 10; i += 1) {
        await page.keyboard.press('Tab');
        await page.waitForTimeout(120);
        const landed = await page.evaluate(
          () => document.activeElement
            && document.activeElement !== document.body);
        if (landed) break;
      }
      entry.keyboard = await page.evaluate(() => {
        const el = document.activeElement;
        if (!el || el === document.body) return { focused: false };
        const style = getComputedStyle(el);
        return {
          focused: true,
          tag: el.tagName.toLowerCase(),
          label: el.getAttribute('aria-label')
            ?? el.textContent?.trim().slice(0, 60) ?? '',
          outline: `${style.outlineStyle} ${style.outlineWidth}`,
          boxShadow: style.boxShadow !== 'none',
        };
      });
      const visible = entry.keyboard.focused
        && (entry.keyboard.boxShadow
          || !entry.keyboard.outline.startsWith('none'));
      if (!visible) {
        entry.error = `focus không nhìn thấy: ${JSON.stringify(entry.keyboard)}`;
        failures += 1;
      }
    }

    await page.addScriptTag({ content: axeSource });
    const results = await page.evaluate(async () => window.axe.run(document, {
      runOnly: {
        type: 'tag',
        values: ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'],
      },
    }));
    const { blocking, exempted } = applyExemptions(
      story.id, results.violations, exemptions, used);
    entry.violations = blocking.map((v) => ({
      rule: v.id, impact: v.impact, help: v.help,
      nodes: v.nodes.map((n) => n.target.join(' ')).slice(0, 5),
    }));
    entry.exempted = exempted.map((v) => ({
      rule: v.id, issue: v.exemption.issue, expires: v.exemption.expires,
    }));
    entry.incomplete = results.incomplete.map((v) => v.id);
    if (blocking.length > 0) failures += 1;

    if (screenshotsDir) {
      mkdirSync(screenshotsDir, { recursive: true });
      const file = join(screenshotsDir, `${story.id}.png`);
      const shot = await page.screenshot({ path: file, fullPage: false });
      manifest[story.id] = createHash('sha256').update(shot).digest('hex');
    }
  } catch (error) {
    entry.error = String(error).slice(0, 500);
    failures += 1;
  }
  report.push(entry);
  const status = entry.error ? 'ERROR'
    : entry.violations?.length ? `FAIL ${entry.violations.map((v) => v.rule).join(',')}`
      : 'PASS';
  console.log(`${status.padEnd(40)} ${story.id}`);
}

await browser.close();
server.close();

// Chạy lọc --only không kết luận được miễn trừ thừa.
const unused = only ? [] : unusedExemptions(exemptions, used);
if (unused.length > 0) {
  failures += 1;
  console.error('Miễn trừ thừa (không còn violation tương ứng, phải xoá):');
  unused.forEach((e) => console.error(`  - ${e.storyId} ${e.rule} (${e.issue})`));
}

if (screenshotsDir) {
  writeFileSync(join(screenshotsDir, 'manifest.json'),
    `${JSON.stringify(manifest, null, 2)}\n`);
}
if (goldenDir) {
  const golden = JSON.parse(readFileSync(join(goldenDir, 'manifest.json'), 'utf8'));
  const diffs = Object.keys({ ...golden, ...manifest })
    .filter((id) => golden[id] !== manifest[id]);
  if (diffs.length > 0) {
    failures += 1;
    console.error(`Golden screenshot lệch ${diffs.length} story:`);
    diffs.forEach((id) => console.error(`  - ${id}`));
  }
}
if (jsonOut) writeFileSync(jsonOut, `${JSON.stringify(report, null, 2)}\n`);

console.log(`\nAxe gate: ${stories.length} story, `
  + `${report.filter((r) => !r.error && !r.violations?.length).length} pass, `
  + `${failures} nhóm fail.`);
process.exit(failures > 0 ? 1 : 0);
