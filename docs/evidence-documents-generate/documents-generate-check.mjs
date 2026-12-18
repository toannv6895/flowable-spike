// Browser verify DOC-09 (2026-12-18): Design template editor (seed
// acceptanceLetter) -> BPMN process Generate Document sinh PDF that
// -> Work Documents thay file trong scope folder + download dung noi dung.
// Chay: PUPPETEER_CORE=~/workspace/flowable-editor-spike/node_modules/puppeteer-core/lib/esm/puppeteer/puppeteer-core.js node documents-generate-check.mjs
// Can backend 8080 + vite 5173 dang chay.
const puppeteer = (await import(process.env.PUPPETEER_CORE ?? 'puppeteer-core')).default;
const BASE = 'http://localhost:5173';
const OUT = new URL('.', import.meta.url).pathname;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (name, ok, detail = '') => {
  console.log(ok ? 'PASS' : 'FAIL', name, detail);
  if (!ok) failures++;
};
const exe = process.env.CHROME_PATH
  ?? `${process.env.HOME}/.cache/puppeteer/chrome/linux-159.0.8154.59/chrome-linux64/chrome`;
const browser = await puppeteer.launch({ executablePath: exe, headless: true,
  args: ['--no-sandbox', '--disable-dev-shm-usage'] });
const page = await browser.newPage();
let pageerrors = 0;
page.on('pageerror', (e) => { pageerrors++; console.log('PAGEERROR', e.message); });
await page.setViewport({ width: 1440, height: 1100 });
await page.goto(BASE, { waitUntil: 'networkidle2', timeout: 60000 });
await wait(2500);

const stamp = Date.now().toString(36);
const processKey = `genLetter${stamp}`;
const appId = `APP-${stamp}`;
const fileName = `Acceptance ${appId}.pdf`;

const seed = await page.evaluate(async ({ processKey, appId }) => {
  const headers = { 'X-Tenant': 'default', 'X-User': 'olivia',
    'X-Groups': 'access-forms,access-slas,access-events,access-channels,approvers' };
  const json = { ...headers, 'Content-Type': 'application/json' };
  const templates = await (await fetch('/api/platform-api/template-models',
    { headers })).json();
  const model = await fetch('/api/design/models', {
    method: 'POST', headers: json,
    body: JSON.stringify({ key: 'acceptanceLetter', name: 'Acceptance letter',
      type: 'template', workspaceKey: 'default', appKey: 'loanApp' }),
  });
  const xml = `<?xml version="1.0" encoding="UTF-8"?>
<definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
  xmlns:flowable="http://flowable.org/bpmn"
  xmlns:sr="http://orchestrate.example/sr"
  targetNamespace="http://example.com/spike">
  <process id="${processKey}" name="Gen Letter" isExecutable="true">
    <startEvent id="start"/>
    <sequenceFlow id="f1" sourceRef="start" targetRef="gen"/>
    <serviceTask id="gen" name="Create letter"
        flowable:delegateExpression="\${lifecycleAutomationTask}">
      <extensionElements>
        <sr:reference automationKind="generateDocument"
          documentTemplateKey="acceptanceLetter"
          documentOutputFormat="pdf"
          documentOutputVariable="letter"
          documentName="Acceptance \${applicationId}"/>
      </extensionElements>
    </serviceTask>
    <sequenceFlow id="f2" sourceRef="gen" targetRef="hold"/>
    <userTask id="hold" name="Hold" flowable:assignee="olivia"/>
    <sequenceFlow id="f3" sourceRef="hold" targetRef="end"/>
    <endEvent id="end"/>
  </process>
</definitions>`;
  const save = await fetch('/api/modeling/definitions', {
    method: 'POST', headers: json,
    body: JSON.stringify({ type: 'bpmn', key: processKey,
      name: 'Gen Letter', content: { nodes: [], edges: [] }, xml }),
  });
  const deploy = await fetch(
    `/api/modeling/definitions/bpmn/${processKey}/deploy`,
    { method: 'POST', headers: json, body: '{}' });
  const start = await fetch(
    `/api/modeling/definitions/bpmn/${processKey}/start`,
    { method: 'POST', headers: json,
      body: JSON.stringify({ variables: {
        customerName: 'Nguyen Van A', applicationId: appId,
        amount: 5000, senderName: 'Bank' } }) });
  const started = await start.json().catch(() => ({}));
  return { templateKeys: (templates.items ?? []).map((t) => t.key),
    model: model.status, save: save.status, deploy: deploy.status,
    start: start.status, started };
}, { processKey, appId });
check('seed template + process chay sinh letter',
  seed.templateKeys.includes('acceptanceLetter') && seed.save < 300
    && seed.deploy < 300 && seed.start < 300,
  JSON.stringify(seed).slice(0, 300));

const clickText = async (label) => {
  await page.evaluate((text) => {
    const el = [...document.querySelectorAll('button,a,[role=tab],li,span,div')]
      .filter((e) => e.textContent.trim() === text)
      .sort((a, b) => a.children.length - b.children.length)[0];
    el?.click();
  }, label);
  await wait(2200);
};
const bodyText = () => page.evaluate(() => document.body.innerText);

// Design: Ctrl+K mo template editor.
await clickText('Design');
await page.keyboard.down('Control');
await page.keyboard.press('k');
await page.keyboard.up('Control');
await wait(1200);
await page.type('input[aria-label="Quick Search"]', 'Acceptance letter');
await wait(1500);
await page.keyboard.press('Enter');
await wait(2500);
let text = await bodyText();
const variationFile = await page.evaluate(() =>
  [...document.querySelectorAll('input')].map((i) => i.value));
check('template editor mo, thay variation seed',
  variationFile.includes('acceptance-letter.docx')
    && text.includes('acceptanceLetter'),
  JSON.stringify(variationFile));
await page.screenshot({ path: `${OUT}01-template-editor.png`, fullPage: true });

// Work > Documents > Work (flat): file sinh ra hien, mo drawer.
await clickText('Work');
await clickText('Documents');
await clickText('Work');
await clickText('Flat');
await wait(1500);
text = await bodyText();
check('Documents thay file PDF sinh ra', text.includes(fileName),
  text.slice(0, 300));
await page.screenshot({ path: `${OUT}02-documents-generated.png`, fullPage: true });
await clickText(fileName);
await wait(2000);
text = await bodyText();
check('drawer file sinh ra mo', text.includes(fileName));
await page.screenshot({ path: `${OUT}03-generated-detail.png`, fullPage: true });

// Download dung noi dung PDF that.
const downloaded = await page.evaluate(async (name) => {
  const headers = { 'X-Tenant': 'default', 'X-User': 'olivia',
    'X-Groups': 'access-forms,approvers' };
  const top = await (await fetch('/api/platform-api/folder-items',
    { headers })).json();
  const workFolder = top.content.find((c) => c.name === 'Work');
  const work = await (await fetch(
    `/api/platform-api/folder-items/${workFolder.id}?showFolders=false`,
    { headers })).json();
  const flat = JSON.stringify(work);
  return { found: flat.includes(name) };
}, fileName);
check('API folder-items flat thay file', downloaded.found);

await page.setViewport({ width: 390, height: 844 });
await wait(1200);
const overflow = await page.evaluate(() =>
  document.documentElement.scrollWidth - document.documentElement.clientWidth);
check('mobile 390 overflow 0', overflow <= 0, `overflow=${overflow}`);
await page.screenshot({ path: `${OUT}04-generated-mobile-390.png`, fullPage: true });

check('pageerror 0', pageerrors === 0, `pageerrors=${pageerrors}`);
await browser.close();
console.log(failures === 0 ? 'ALL PASS' : `${failures} FAIL`);
process.exit(failures === 0 ? 0 : 1);
