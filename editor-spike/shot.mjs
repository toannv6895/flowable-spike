import puppeteer from 'puppeteer-core'; import fs from 'fs';
const browser = await puppeteer.launch({executablePath: process.env.HOME+'/.cache/puppeteer/chrome/linux-159.0.8154.59/chrome-linux64/chrome', args:['--no-sandbox']});
for (const kind of ['bpmn','cmmn','dmn']) {
  const page = await browser.newPage(); await page.setViewport({width:1400,height:900});
  const errors=[]; page.on('pageerror',e=>errors.push(String(e)));
  await page.goto('http://localhost:5199/?kind='+kind,{waitUntil:'networkidle0'});
  await new Promise(r=>setTimeout(r,2500));
  if(kind==='dmn'){ // open decision table via double click shape if present
    const el = await page.$('.dmn-shape, .djs-element'); if(el){ await el.click({count:2}); await new Promise(r=>setTimeout(r,1500)); }
  }
  await page.click('[data-testid=save]'); await new Promise(r=>setTimeout(r,800));
  const xml = await page.evaluate(()=>window.__savedXml||'');
  const wm = await page.evaluate(()=>{const a=document.querySelector('.bjs-powered-by, a[href*="bpmn.io"], a[href*="dmn.io"], a[href*="cmmn.io"]'); return a? a.outerHTML.slice(0,200):'none';});
  fs.writeFileSync(`evidence/${kind}-export.xml`, xml);
  await page.screenshot({path:`evidence/${kind}-spike.png`});
  console.log(kind, 'xmlLen', xml.length, 'watermark', wm, 'errors', errors);
  await page.close();
}
await browser.close();
