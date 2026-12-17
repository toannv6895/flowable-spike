const puppeteer = (await import(process.env.PUPPETEER_CORE ?? '/home/hatch/workspace/flowable-editor-spike/node_modules/puppeteer-core/lib/esm/puppeteer/puppeteer-core.js')).default;
const OUT = new URL('.', import.meta.url).pathname;
const wait = ms => new Promise(r=>setTimeout(r,ms));
let fail=0; const check=(n,ok,d='')=>{console.log(ok?'PASS':'FAIL',n,d); if(!ok)fail++;};
const browser = await puppeteer.launch({executablePath: process.env.CHROME_PATH ?? `${process.env.HOME}/.cache/puppeteer/chrome/linux-159.0.8154.59/chrome-linux64/chrome`, headless:true, args:['--no-sandbox','--disable-dev-shm-usage']});
const page = await browser.newPage(); let pe=0; page.on('pageerror',e=>{pe++;console.log('PAGEERROR',e.message);});
await page.setViewport({width:1440,height:1000});
await page.goto('http://127.0.0.1:5173/',{waitUntil:'networkidle2',timeout:60000}); await wait(3000);
const api = await page.evaluate(async () => {
  const j = async (u,o) => { const r = await fetch(u,o); return {s:r.status, b: await r.json().catch(()=>null)}; };
  const out = {};
  out.approval = await j('/api/org/approval/check',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({approverId:'manager1',initiatorId:'officer1',amount:300000000})});
  out.resolve = {};
  for (const [rule,q] of [['assigneeManager','userId=officer1'],['orgUnitManager','userId=officer1'],['position','userId=officer1&positionCode=manager'],['authority','userId=officer1&amount=300000000']])
    out.resolve[rule] = await j(`/api/org/resolve?rule=${rule}&${q}`);
  out.defs = {};
  for (const [t,k] of [['bpmn','customerOnboarding'],['cmmn','customerCase'],['dmn','riskDecision']])
    out.defs[k] = (await j(`/api/modeling/definitions/${t}/${k}`)).s;
  out.positions = await j('/api/org/positions');
  out.dashFilterMiss = await j('/api/pages/operationsDashboard/data?componentId=slaTable&f_key=xyznotfound');
  out.dashFilterHit = await j('/api/pages/operationsDashboard/data?componentId=slaTable&f_name=Loan');
  return out;
});
check('approval allowed', api.approval.s===200 && api.approval.b?.allowed===true, JSON.stringify(api.approval.b).slice(0,160));
for (const r of Object.keys(api.resolve)) check('resolve '+r, api.resolve[r].s===200, JSON.stringify(api.resolve[r].b).slice(0,120));
for (const k of Object.keys(api.defs)) check('definition '+k, api.defs[k]===200, String(api.defs[k]));
check('positions authorityLimit', Array.isArray(api.positions.b) && api.positions.b.some(p=>p.authorityLimit!=null), JSON.stringify(api.positions.b).slice(0,160));
check('dashboard column filter miss total 0', api.dashFilterMiss.b?.total===0, JSON.stringify(api.dashFilterMiss.b).slice(0,120));
check('dashboard column filter hit', (api.dashFilterHit.b?.total??0)>=1, JSON.stringify(api.dashFilterHit.b).slice(0,120));
// Organization UI
await page.evaluate(()=>{ [...document.querySelectorAll('.design-home-tile')].find(e=>e.textContent.includes('Organization'))?.click(); });
await wait(2500);
await page.screenshot({path:`${OUT}01-organization.png`});
check('org screen', await page.evaluate(()=>document.body.textContent.includes('Positions')||document.body.textContent.includes('Vị trí')));
// mobile 390
await page.setViewport({width:390,height:844});
await page.goto('http://127.0.0.1:5173/',{waitUntil:'networkidle2'}); await wait(3000);
const m1 = await page.evaluate(()=>({sw:document.documentElement.scrollWidth, iw:innerWidth}));
check('mobile home no h-overflow', m1.sw<=m1.iw+1, JSON.stringify(m1));
await page.screenshot({path:`${OUT}02-mobile-home-390.png`});
await page.evaluate(()=>{ [...document.querySelectorAll('button')].find(e=>e.textContent.trim()==='Work')?.click(); });
await wait(3000);
const m2 = await page.evaluate(()=>({sw:document.documentElement.scrollWidth, iw:innerWidth}));
check('mobile work no h-overflow', m2.sw<=m2.iw+1, JSON.stringify(m2));
await page.screenshot({path:`${OUT}03-mobile-work-390.png`});
check('pageerror 0', pe===0, String(pe));
await browser.close();
console.log('FAILURES', fail); process.exit(fail?1:0);
