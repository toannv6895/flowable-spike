import puppeteer from 'puppeteer-core';
import fs from 'fs';
import { execSync } from 'child_process';

const chrome = execSync('ls -d ~/.cache/puppeteer/chrome/*/chrome-linux64/chrome').toString().trim().split('\n')[0]
  .replace('~', process.env.HOME);
const browser = await puppeteer.launch({ executablePath: chrome, args: ['--no-sandbox'] });
let failures = 0;
const check = (name, cond, extra = '') => {
  console.log((cond ? 'PASS' : 'FAIL'), name, extra);
  if (!cond) failures++;
};
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

async function centerOf(page, selector) {
  return page.evaluate((sel) => {
    const el = document.querySelector(sel);
    if (!el) return null;
    const r = el.getBoundingClientRect();
    return { x: r.x + r.width / 2, y: r.y + r.height / 2 };
  }, selector);
}

for (const kind of ['bpmn', 'cmmn']) {
  const page = await browser.newPage();
  await page.setViewport({ width: 1440, height: 950 });
  const errors = [];
  page.on('pageerror', e => errors.push(String(e)));
  page.on('console', m => { if (m.type() === 'error') errors.push('console: ' + m.text()); });
  await page.goto(`http://localhost:5211/?kind=${kind}`, { waitUntil: 'networkidle0' });
  await sleep(1200);

  const counts = () => page.evaluate(() => {
    const g = window.__spike.getGraph();
    return { shapes: g.shapes.length, connections: g.connections.length };
  });
  const before = await counts();
  check(`${kind} initial graph`, kind === 'bpmn'
    ? before.shapes === 7 && before.connections === 6
    : before.shapes === 4 && before.connections === 2, JSON.stringify(before));

  // palette click adds a shape, undo removes it, redo restores, delete removes
  const palType = kind === 'bpmn' ? 'endEvent' : 'humanTask';
  await page.click(`.djs-palette .pal-${palType}`);
  await sleep(400);
  check(`${kind} palette click add`, (await counts()).shapes === before.shapes + 1);
  await page.click('[data-testid=undo]'); await sleep(300);
  check(`${kind} undo`, (await counts()).shapes === before.shapes);
  await page.click('[data-testid=redo]'); await sleep(300);
  check(`${kind} redo`, (await counts()).shapes === before.shapes + 1);

  if (kind === 'bpmn') {
    // drag-connect gateway -> the newly added end event via context pad
    const newEnd = await page.evaluate(() => {
      const g = window.__spike.getGraph();
      return g.shapes.find(s => s.type === 'endEvent' && s.id !== 'end' && s.id !== 'escalated').id;
    });
    await page.evaluate(() => window.__spike.editor.selectById('gateway'));
    await sleep(400);
    const pad = await centerOf(page, '.djs-context-pad .pal-connect');
    const target = await centerOf(page, `[data-element-id="${newEnd}"]`);
    check('bpmn context pad + target found', !!pad && !!target, JSON.stringify({ pad, target }));
    await page.mouse.move(pad.x, pad.y);
    await page.mouse.down();
    await page.mouse.move((pad.x + target.x) / 2, (pad.y + target.y) / 2, { steps: 10 });
    await page.mouse.move(target.x, target.y, { steps: 10 });
    await sleep(300);
    await page.mouse.up();
    await sleep(500);
    check('bpmn drag-connect created flow', (await counts()).connections === before.connections + 1,
      JSON.stringify(await counts()));
    await page.click('[data-testid=undo]'); await sleep(300); // undo connection
    await page.click('[data-testid=undo]'); await sleep(300); // undo added end event
    check('bpmn back to initial', JSON.stringify(await counts()) === JSON.stringify(before));

    // palette drag-and-drop onto canvas, then undo
    const pal = await centerOf(page, '.djs-palette .pal-serviceTask');
    await page.mouse.move(pal.x, pal.y); await page.mouse.down();
    await page.mouse.move(700, 420, { steps: 15 }); await sleep(300);
    await page.mouse.up(); await sleep(500);
    check('bpmn palette drag-drop add', (await counts()).shapes === before.shapes + 1,
      JSON.stringify(await counts()));
    await page.click('[data-testid=undo]'); await sleep(300);

    // drag-move a shape, then undo
    const startPos = await page.evaluate(() =>
      window.__spike.getGraph().shapes.find(s => s.id === 'start').x);
    const sc = await centerOf(page, '[data-element-id="start"]');
    await page.mouse.move(sc.x, sc.y); await page.mouse.down();
    await page.mouse.move(sc.x + 40, sc.y + 30, { steps: 10 }); await sleep(200);
    await page.mouse.up(); await sleep(400);
    const movedPos = await page.evaluate(() =>
      window.__spike.getGraph().shapes.find(s => s.id === 'start').x);
    check('bpmn drag-move shape', movedPos !== startPos, `${startPos} -> ${movedPos}`);
    await page.click('[data-testid=undo]'); await sleep(300);

    // properties panel: edit formKey, export reflects it, then restore
    await page.evaluate(() => window.__spike.editor.selectById('formTask'));
    await sleep(400);
    const fk = await page.$eval('[data-testid=prop-formKey]', el => el.value);
    check('bpmn properties formKey shown', fk === 'loanApplication', fk);
    await page.click('[data-testid=prop-formKey]', { clickCount: 3 });
    await page.type('[data-testid=prop-formKey]', 'loanApplicationV2');
    await page.click('[data-testid=export]'); await sleep(500);
    let xml = await page.evaluate(() => window.__savedXml || '');
    check('bpmn export after prop edit', xml.includes('loanApplicationV2') && xml.includes('sr:reference'));
    await page.click('[data-testid=prop-formKey]', { clickCount: 3 });
    await page.type('[data-testid=prop-formKey]', 'loanApplication');
  } else {
    await page.click('[data-testid=undo]'); await sleep(300); // undo added humanTask
    await page.evaluate(() => window.__spike.editor.selectById('humanTask'));
    await sleep(400);
    const asg = await page.$eval('[data-testid=prop-assignee]', el => el.value);
    check('cmmn properties assignee shown', asg === 'olivia', asg);
  }

  await page.click('[data-testid=export]'); await sleep(600);
  const xml = await page.evaluate(() => window.__savedXml || '');
  fs.writeFileSync(`evidence/${kind}-browser-export.xml`, xml);
  check(`${kind} export xml`, kind === 'bpmn'
    ? xml.includes('loanApplicationSLA') && xml.includes('customerService') && xml.includes('attachedToRef="formTask"')
    : xml.includes('entryCriterion') && xml.includes('planItemOnPart') && xml.includes('CMMNShape'),
    `len=${xml.length}`);

  // import round-trip in browser
  await page.click('[data-testid=import]'); await sleep(800);
  check(`${kind} import round-trip counts`, JSON.stringify(await counts()) === JSON.stringify(before),
    JSON.stringify(await counts()));

  const watermark = await page.evaluate(() =>
    document.querySelector('.bjs-powered-by, a[href*="bpmn.io"], a[href*="cmmn.io"]')?.outerHTML || 'none');
  check(`${kind} no watermark element`, watermark === 'none', watermark);

  await page.screenshot({ path: `evidence/${kind}.png` });
  check(`${kind} 0 pageerror`, errors.length === 0, errors.join(' | '));
  await page.close();
}
await browser.close();
console.log(failures ? `SHOT FAIL=${failures}` : 'SHOT ALL PASS');
process.exit(failures ? 1 : 0);
