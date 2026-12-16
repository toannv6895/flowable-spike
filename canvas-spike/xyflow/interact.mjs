// Kiểm tra tương tác thật: palette bấm thêm, undo, kéo nối edge hợp lệ + không hợp lệ.
import puppeteer from 'puppeteer-core';
import fs from 'node:fs';
const chrome = fs.readdirSync(process.env.HOME + '/.cache/puppeteer/chrome')[0];
const browser = await puppeteer.launch({
  executablePath: `${process.env.HOME}/.cache/puppeteer/chrome/${chrome}/chrome-linux64/chrome`,
  args: ['--no-sandbox'] });
const page = await browser.newPage();
await page.setViewport({ width: 1440, height: 900 });
const errors = []; page.on('pageerror', e => errors.push(String(e)));
await page.goto('http://127.0.0.1:5211/?kind=bpmn', { waitUntil: 'networkidle0' });
await new Promise(r => setTimeout(r, 1500));
const count = () => page.evaluate(() => ({
  nodes: document.querySelectorAll('.react-flow__node').length,
  edges: document.querySelectorAll('.react-flow__edge').length }));
const log = {};
log.before = await count();
await page.click('[data-palette="serviceTask"]');
await new Promise(r => setTimeout(r, 400));
log.afterPaletteAdd = await count();
await page.click('[data-testid="undo"]');
await new Promise(r => setTimeout(r, 400));
log.afterUndo = await count();

// kéo từ handle source của gateway sang handle target của endEscalated (hợp lệ)
async function dragHandle(fromSel, toSel) {
  const a = await page.$(fromSel), b = await page.$(toSel);
  const ab = await a.boundingBox(), bb = await b.boundingBox();
  await page.mouse.move(ab.x + ab.width / 2, ab.y + ab.height / 2);
  await page.mouse.down();
  await page.mouse.move((ab.x + bb.x) / 2, (ab.y + bb.y) / 2, { steps: 12 });
  await page.mouse.move(bb.x + bb.width / 2, bb.y + bb.height / 2, { steps: 12 });
  await page.mouse.up();
  await new Promise(r => setTimeout(r, 500));
}
await dragHandle('[data-id="gateway"] .react-flow__handle.source',
                 '[data-id="endEscalated"] .react-flow__handle.target');
log.afterValidConnect = await count();
// kéo từ end (source) sang start (target): phải bị isValidConnection chặn
await dragHandle('[data-id="end"] .react-flow__handle.source',
                 '[data-id="start"] .react-flow__handle.target');
log.afterInvalidConnect = await count();
log.errors = errors;
console.log(JSON.stringify(log, null, 2));
fs.writeFileSync('evidence/interact-check.json', JSON.stringify(log, null, 2));
await browser.close();
const ok = log.before.nodes === 7 && log.afterPaletteAdd.nodes === 8 && log.afterUndo.nodes === 7
  && log.afterValidConnect.edges === log.before.edges + 1
  && log.afterInvalidConnect.edges === log.afterValidConnect.edges && !errors.length;
console.log(ok ? 'INTERACT PASS' : 'INTERACT FAIL');
process.exit(ok ? 0 : 1);
