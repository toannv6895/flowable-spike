const puppeteer = (await import(process.env.PUPPETEER_CORE ?? '/home/hatch/workspace/flowable-editor-spike/node_modules/puppeteer-core/lib/esm/puppeteer/puppeteer-core.js')).default;
const OUT = new URL('.', import.meta.url).pathname;
const wait = ms => new Promise(r=>setTimeout(r,ms));
let fail=0; const check=(n,ok,d='')=>{console.log(ok?'PASS':'FAIL',n,d); if(!ok)fail++;};
const browser = await puppeteer.launch({executablePath: process.env.CHROME_PATH ?? `${process.env.HOME}/.cache/puppeteer/chrome/linux-159.0.8154.59/chrome-linux64/chrome`, headless:true, args:['--no-sandbox','--disable-dev-shm-usage']});
const page = await browser.newPage(); let pe=0; page.on('pageerror',e=>{pe++;console.log('PAGEERROR',e.message);});
await page.setViewport({width:1440,height:1000});
await page.goto('http://127.0.0.1:5173/',{waitUntil:'networkidle2',timeout:60000}); await wait(2000);
await page.evaluate(async()=>{ await fetch('/api/work/sample-case/start',{method:'POST',headers:{'Content-Type':'application/json'},body:'{}'}); });
await page.evaluate(()=>{ [...document.querySelectorAll('button')].find(e=>e.textContent.trim()==='Work')?.click(); });
await wait(3500);
check('sidebar', await page.evaluate(()=>['Create New','Home','GENERAL','Work','Tasks','Reports','Dashboards','Documents'].every(t=>document.body.textContent.includes(t))));
check('list filter sort', await page.evaluate(()=>['For me','Created by me','Open','Unassigned','Sort:'].every(t=>document.body.textContent.includes(t))));
await page.screenshot({path:`${OUT}01-work-shell.png`});
await page.evaluate(()=>{ document.querySelector('.work-listcard')?.click(); }); await wait(2500);
check('detail case', await page.evaluate(()=>document.body.textContent.includes('Variables')));
await page.screenshot({path:`${OUT}02-work-detail.png`});
for (const sec of ['Tasks','Reports','Dashboards','Documents','Home']) {
  await page.evaluate((s)=>{ [...document.querySelectorAll('.work-nav')].find(e=>e.textContent.trim()===s)?.click(); }, sec);
  await wait(1800);
  check('section '+sec, await page.evaluate((s)=>document.body.textContent.includes(s), sec));
}
await page.screenshot({path:`${OUT}03-work-home.png`});
await page.setViewport({width:390,height:844}); await wait(1200);
const m = await page.evaluate(()=>({sw:document.documentElement.scrollWidth,iw:innerWidth}));
check('mobile 390', m.sw<=m.iw+1, JSON.stringify(m));
await page.screenshot({path:`${OUT}04-work-mobile-390.png`});
check('pageerror 0', pe===0, String(pe));
await browser.close(); console.log('FAILURES',fail); process.exit(fail?1:0);
