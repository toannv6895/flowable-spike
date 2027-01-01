import { chromium } from "playwright";
const BASE="http://127.0.0.1:15371", OUT="/home/ec2-user/work/robert-t3-evidence";
const log=[];const step=(n,ok,x="")=>{log.push(`${ok?"PASS":"FAIL"} ${n} ${x}`.trim());console.log(log[log.length-1]);};
const browser=await chromium.launch({args:["--no-sandbox"]});
const ctx=await browser.newContext({viewport:{width:1600,height:1000},acceptDownloads:true});
const page=await ctx.newPage();page.setDefaultTimeout(30000);
const errors=[];page.on("pageerror",e=>errors.push(String(e)));
await page.addInitScript(()=>{localStorage.setItem("service-registry-identity",JSON.stringify({tenant:"default",user:"admin",groups:"admin,access-design,access-hub,access-inspect,access-forms,access-modeling-write"}));});
const shot=async n=>{await page.screenshot({path:`${OUT}/${n}.png`});console.log("SHOT",n);};
try{
 await page.goto(`${BASE}/#/design/report/t3cell3112`,{waitUntil:"domcontentloaded"});
 await page.locator(".rd-rail").first().waitFor({state:"visible",timeout:30000});await page.waitForTimeout(2000);
 step("reopen t3cell3112",true,page.url());
 console.log("TABLES BEFORE",await page.locator(".rd-table").count());
 if(!(await page.locator(".rd-table").count())){const tile=page.locator(".rd-tile").filter({has:page.locator(".rd-tile-label",{hasText:/^Bảng$/})}).first();await tile.click();await page.waitForTimeout(1500);}
 console.log("TABLES",await page.locator(".rd-table").count());
 await shot("l29-blank-table");
 // click first column header cell
 await page.locator(".rd-table").first().click();await page.waitForTimeout(800);
 const head=page.locator(".rd-table-head > span[data-col-key]").first(); console.log("HEADS",await page.locator(".rd-table-head > span[data-col-key]").count());
 const clicked=await head.count()?await head.innerText():null; if(await head.count())await head.click();
 console.log("CLICKED CELL",clicked);await page.waitForTimeout(1200);
 console.log("CHIPS",await page.locator(".rd-column-chip").count(),await page.evaluate(()=>[...document.querySelectorAll(".rd-column-chip")].map(e=>e.textContent.trim())));
 const chip=page.locator(".rd-column-chip").first(); if(await chip.count()){await chip.click();await page.waitForTimeout(1000);}
 const adv=page.locator("button").filter({hasText:/^Nâng cao$/}).first(); if(await adv.count()){await adv.click().catch(()=>null);await page.waitForTimeout(800);}
 const labels=await page.evaluate(()=>[...document.querySelectorAll("label,.ant-form-item-label,.rd-prop-label")].map(e=>e.textContent.trim()).filter(Boolean));
 console.log("LABELS",JSON.stringify(labels.slice(0,120)));
 const txt=await page.evaluate(()=>document.body.innerText);
 const hits=["Nền ô","Tiêu đề cột đậm","Chân cột đậm","Nội dung ô","Màu chữ ô"].filter(k=>txt.includes(k));
 console.log("L29 HITS",JSON.stringify(hits));await shot("l29-cell-panel");
 step("L29 cell panel rows",hits.length>=3,`hits=${JSON.stringify(hits)}`);
 const save=page.locator("button").filter({hasText:/^Lưu/}).first(); if(await save.count()){await save.click();await page.waitForTimeout(3000);step("save via UI",true);}
}catch(e){step("live3 exception",false,String(e).slice(0,400));await shot("t3-live3-fail").catch(()=>{});}
console.log("PAGEERRORS",JSON.stringify(errors));console.log("SUMMARY\n"+log.join("\n"));
await browser.close();
