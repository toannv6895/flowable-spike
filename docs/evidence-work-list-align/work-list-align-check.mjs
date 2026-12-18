const puppeteer = (await import(process.env.PUPPETEER_CORE ?? '/home/hatch/workspace/flowable-editor-spike/node_modules/puppeteer-core/lib/esm/puppeteer/puppeteer-core.js')).default;
const OUT = new URL('.', import.meta.url).pathname;
const wait = ms => new Promise(r => setTimeout(r, ms));
let fail = 0;
const check = (n, ok, d='') => { console.log(ok?'PASS':'FAIL', n, d); if(!ok) fail++; };
for (let i=0;i<60;i++){ try{ const r=await fetch('http://127.0.0.1:8080/actuator/health'); if(r.ok) break; }catch{} await wait(2000); }
const browser = await puppeteer.launch({ executablePath: process.env.CHROME_PATH ?? `${process.env.HOME}/.cache/puppeteer/chrome/linux-159.0.8154.59/chrome-linux64/chrome`, headless:true, args:['--no-sandbox','--disable-dev-shm-usage'] });
const page = await browser.newPage();
let pe=0; page.on('pageerror', e=>{pe++; console.log('PAGEERROR',e.message);});
await page.setViewport({width:1440,height:1000});
await page.goto('http://127.0.0.1:5173/',{waitUntil:'networkidle2',timeout:60000});
await wait(1500);
await page.evaluate(async()=>{ for(let i=0;i<2;i++) await fetch('/api/work/sample-case/start',{method:'POST',headers:{'Content-Type':'application/json'},body:'{}'}); });
await page.evaluate(()=>[...document.querySelectorAll('button')].find(e=>e.textContent.trim()==='Work')?.click());
await wait(3500);

async function measure(label){
  return page.evaluate(()=>{
    const r=s=>{const e=document.querySelector(s); if(!e) return null; const b=e.getBoundingClientRect(); return {x:Math.round(b.x),y:Math.round(b.y),w:Math.round(b.width),h:Math.round(b.height),right:Math.round(b.right)};};
    const chips=[...document.querySelectorAll('.work-list-filters .work-chip')].map(e=>{const b=e.getBoundingClientRect();return {t:e.textContent.trim(),x:Math.round(b.x),y:Math.round(b.y),right:Math.round(b.right)};});
    const cards=[...document.querySelectorAll('.work-listcard')].slice(0,3).map(e=>{const b=e.getBoundingClientRect();const t=e.querySelector('strong')?.getBoundingClientRect();const m=e.querySelector('span')?.getBoundingClientRect();return {x:Math.round(b.x),right:Math.round(b.right),w:Math.round(b.width),titleX:t?Math.round(t.x):null,metaX:m?Math.round(m.x):null,active:e.classList.contains('active')};});
    return {search:r('.work-list-search .ant-input-affix-wrapper'),refresh:r('.work-list-search .icon-btn'),
      filters:r('.work-list-filters'),chips,sort:r('.work-list-sort'),cards,
      listcol:r('.work-listcol'),scrollW:document.documentElement.scrollWidth};
  });
}
let m=await measure('work'); console.log('WORK',JSON.stringify(m));
check('work search+refresh cung hang', m.search && m.refresh && Math.abs(m.search.y-m.refresh.y)<=4, JSON.stringify([m.search,m.refresh]));
check('work chips 1 hang', new Set(m.chips.map(c=>c.y)).size===1, JSON.stringify(m.chips));
check('work card thang trai voi search', m.cards.length>0 && Math.abs(m.cards[0].x-m.search.x)<=1, JSON.stringify(m.cards[0]));
check('work title/meta thang cot', m.cards.every(c=>c.titleX===c.metaX), JSON.stringify(m.cards));
check('work khong tran ngang', m.scrollW<=1440, String(m.scrollW));
await page.screenshot({path:OUT+'01-work-list-align.png'});

await page.evaluate(()=>[...document.querySelectorAll('.work-nav')].find(e=>e.textContent.includes('Tasks'))?.click());
await wait(2500);
m=await measure('tasks'); console.log('TASKS',JSON.stringify(m));
check('tasks search+refresh cung hang', m.search && m.refresh && Math.abs(m.search.y-m.refresh.y)<=4);
check('tasks chips 1 hang', new Set(m.chips.map(c=>c.y)).size===1, JSON.stringify(m.chips));
check('tasks card thang trai', m.cards.length>0 && Math.abs(m.cards[0].x-m.search.x)<=1);
check('tasks co card active vien ro', m.cards.some(c=>c.active));
// dropdown Unassigned
await page.evaluate(()=>document.querySelector('.work-chip-more')?.click());
await wait(800);
const dd=await page.evaluate(()=>{const e=[...document.querySelectorAll('.ant-dropdown-menu-item')].find(x=>x.textContent.includes('Unassigned')); e?.click(); return !!e;});
await wait(1500);
const after=await page.evaluate(()=>document.querySelector('.work-chip-more')?.textContent.trim());
check('dropdown Unassigned chon duoc', dd && after.includes('Unassigned'), after);
await page.evaluate(()=>[...document.querySelectorAll('.work-chip')].find(e=>e.textContent.startsWith('Open'))?.click());
await wait(1500);
await page.screenshot({path:OUT+'02-tasks-list-align.png'});
await page.setViewport({width:390,height:844}); await wait(1200);
const sw=await page.evaluate(()=>document.documentElement.scrollWidth);
check('mobile 390 khong tran', sw<=390, String(sw));
await page.screenshot({path:OUT+'03-tasks-mobile-390.png'});
check('pageerror 0', pe===0, String(pe));
await browser.close();
process.exit(fail?1:0);
