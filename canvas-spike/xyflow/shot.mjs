import puppeteer from 'puppeteer-core';
import fs from 'node:fs';
const chrome = fs.readdirSync(process.env.HOME + '/.cache/puppeteer/chrome')[0];
const browser = await puppeteer.launch({
  executablePath: `${process.env.HOME}/.cache/puppeteer/chrome/${chrome}/chrome-linux64/chrome`,
  args: ['--no-sandbox'] });
const results = {};
for (const kind of ['bpmn', 'cmmn']) {
  const page = await browser.newPage();
  await page.setViewport({ width: 1440, height: 900 });
  const errors = [];
  page.on('pageerror', e => errors.push(String(e)));
  page.on('console', m => { if (m.type() === 'error') errors.push('console: ' + m.text()); });
  await page.goto(`http://127.0.0.1:5211/?kind=${kind}`, { waitUntil: 'networkidle0' });
  await new Promise(r => setTimeout(r, 1800));
  // chọn node chính để properties panel có nội dung trong ảnh
  const target = kind === 'bpmn' ? '[data-kind="userTask"]' : '[data-kind="humanTask"]';
  await page.click(target);
  await new Promise(r => setTimeout(r, 400));
  await page.click('[data-testid="roundtrip"]');
  await new Promise(r => setTimeout(r, 900));
  const rt = await page.evaluate(() => window.__roundTrip || null);
  const attribution = await page.evaluate(() => {
    const a = document.querySelector('.react-flow__attribution');
    return a ? a.outerHTML.slice(0, 160) : 'none';
  });
  const counts = await page.evaluate(() => ({
    nodes: document.querySelectorAll('.react-flow__node').length,
    edges: document.querySelectorAll('.react-flow__edge').length }));
  await page.screenshot({ path: `evidence/${kind}.png` });
  results[kind] = { errors, roundTrip: rt, attribution, counts };
  console.log(kind, JSON.stringify(results[kind]));
  await page.close();
}
fs.writeFileSync('evidence/browser-check.json', JSON.stringify(results, null, 2));
await browser.close();
const bad = Object.values(results).some(r => r.errors.length || !r.roundTrip?.ok);
process.exit(bad ? 1 : 0);
