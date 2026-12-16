import puppeteer from 'puppeteer-core';
import fs from 'fs';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const browser = await puppeteer.launch({
  executablePath: process.env.HOME + '/.cache/puppeteer/chrome/linux-159.0.8154.59/chrome-linux64/chrome',
  args: ['--no-sandbox'] });
const results = {};
for (const kind of ['bpmn', 'cmmn']) {
  const page = await browser.newPage();
  await page.setViewport({ width: 1500, height: 980 });
  const errors = [];
  page.on('pageerror', (e) => errors.push(String(e)));
  page.on('console', (m) => { if (m.type() === 'error') errors.push('console: ' + m.text()); });
  await page.goto('http://127.0.0.1:5201/?kind=' + kind, { waitUntil: 'networkidle0' });
  await page.waitForFunction(() => window.__spike);
  await sleep(800);
  const count = () => page.evaluate(() => window.__spike.graph.getNodes().length);
  const r = { nodesSeed: await count(), edgesSeed: await page.evaluate(() => window.__spike.graph.getEdges().length) };

  // 1) palette click-add
  await page.click(kind === 'bpmn' ? '[data-testid=palette-serviceTask]' : '[data-testid=palette-humanTask]');
  await sleep(500); r.nodesAfterPaletteClick = await count();
  // 2) undo removes it
  await page.click('[data-testid=undo]'); await sleep(400); r.nodesAfterUndo = await count();
  // 3) palette drag (Dnd) onto canvas
  const btn = await page.$(kind === 'bpmn' ? '[data-testid=palette-userTask]' : '[data-testid=palette-sentry]');
  const bb = await btn.boundingBox(); const cv = await (await page.$('[data-testid=canvas]')).boundingBox();
  await page.mouse.move(bb.x + bb.width / 2, bb.y + bb.height / 2);
  await page.mouse.down();
  await page.mouse.move(cv.x + 260, cv.y + 420, { steps: 20 });
  await sleep(300); await page.mouse.up(); await sleep(600);
  r.nodesAfterPaletteDrag = await count();
  await page.click('[data-testid=undo]'); await sleep(400); r.nodesAfterDragUndo = await count();

  if (kind === 'bpmn') {
    // 4) select user task, edit formKey in antd panel
    await page.evaluate(() => window.__spike.graph.select('formTask'));
    await sleep(400);
    const inp = await page.$('[data-testid=prop-formKey]');
    r.formKeyInputFound = !!inp;
    if (inp) { await inp.click({ clickCount: 3 }); await page.keyboard.type('loanApplicationV2'); await sleep(400); }
    // 5) drag-connect serviceTask out-port -> end in-port (new edge)
    const pts = await page.evaluate(() => {
      const g = window.__spike.graph, rect = document.querySelector('[data-testid=canvas]').getBoundingClientRect();
      const t = g.transform.getMatrix();
      const pt = (id, side) => { const b = g.getCellById(id).getBBox();
        return { x: rect.x + (side === 'out' ? b.x + b.width : b.x) * t.a + t.e,
                 y: rect.y + (b.y + b.height / 2) * t.d + t.f }; };
      return { from: pt('svcTask', 'out'), to: pt('gw', 'in') };
    });
    const edgesBefore = await page.evaluate(() => window.__spike.graph.getEdges().length);
    await page.mouse.move(pts.from.x, pts.from.y); await page.mouse.down();
    await page.mouse.move(pts.to.x, pts.to.y, { steps: 25 }); await sleep(300);
    await page.mouse.up(); await sleep(500);
    r.edgesBeforeConnect = edgesBefore;
    r.edgesAfterConnect = await page.evaluate(() => window.__spike.graph.getEdges().length);
    await page.click('[data-testid=undo]'); await sleep(400);
    r.edgesAfterConnectUndo = await page.evaluate(() => window.__spike.graph.getEdges().length);
    await page.evaluate(() => window.__spike.graph.select('formTask')); await sleep(300);
  } else {
    await page.evaluate(() => window.__spike.graph.select('humanTask')); await sleep(400);
    r.humanTaskPropsShown = !!(await page.$('[data-testid=prop-formKey]'));
  }
  // 6) export + round-trip
  await page.click('[data-testid=export]'); await sleep(600);
  r.xmlHasEditedFormKey = kind === 'bpmn'
    ? await page.evaluate(() => (window.__xml || '').includes('loanApplicationV2')) : null;
  await page.click('[data-testid=roundtrip]'); await sleep(900);
  r.status = await page.$eval('[data-testid=status]', (e) => e.textContent);
  r.nodesAfterRoundTrip = await count();
  r.watermarkLinks = await page.evaluate(() =>
    document.querySelectorAll('a[href*="bpmn.io"],a[href*="antv"],.bjs-powered-by').length);
  r.pageErrors = errors;
  await page.evaluate((id) => window.__spike.graph.select(id), kind === 'bpmn' ? 'formTask' : 'humanTask');
  await sleep(500);
  await page.screenshot({ path: `evidence/${kind}.png` });
  results[kind] = r;
  await page.close();
}
await browser.close();
fs.writeFileSync('evidence/browser-results.json', JSON.stringify(results, null, 2));
console.log(JSON.stringify(results, null, 2));
