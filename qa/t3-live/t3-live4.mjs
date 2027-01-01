import { chromium } from "playwright";
const BASE="http://127.0.0.1:15371", OUT="/home/ec2-user/work/robert-t3-evidence";
const browser=await chromium.launch({args:["--no-sandbox"]});
const ctx=await browser.newContext({viewport:{width:1600,height:1000}});
const page=await ctx.newPage();page.setDefaultTimeout(30000);
const errors=[];page.on("pageerror",e=>errors.push(String(e)));
await page.addInitScript(()=>{localStorage.setItem("service-registry-identity",JSON.stringify({tenant:"default",user:"admin",groups:"admin,access-design,access-hub,access-inspect,access-forms,access-modeling-write"}));});
await page.goto(`${BASE}/#/design/report/t3cell3112`,{waitUntil:"domcontentloaded"});
await page.locator(".rd-rail").first().waitFor({state:"visible",timeout:30000});await page.waitForTimeout(2000);
await page.locator(".rd-table").first().click();await page.waitForTimeout(800);
await page.locator(".rd-table-head > span[data-col-key]").first().click();await page.waitForTimeout(1000);
console.log("INPUTS",JSON.stringify(await page.evaluate(()=>[...document.querySelectorAll("input")].map(i=>i.placeholder||i.getAttribute("aria-label")||"").filter(Boolean).slice(0,30))));
console.log("PANEL TEXT",JSON.stringify((await page.evaluate(()=>document.body.innerText)).slice(0,3000)));
const adv=page.locator(".ant-segmented-item").filter({hasText:"Nâng cao"}).first(); if(await adv.count()){await adv.click();await page.waitForTimeout(900);}
console.log("AFTER ADV HITS",JSON.stringify(["Nền ô","Tiêu đề cột đậm","Chân cột đậm","Màu chữ ô","Nội dung ô"].filter(async k=>true)));
const txtAdv=await page.evaluate(()=>document.body.innerText);
console.log("ADV HITS",JSON.stringify(["Nền ô","Tiêu đề cột đậm","Chân cột đậm","Màu chữ ô","Nội dung ô"].filter(k=>txtAdv.includes(k))));
await page.screenshot({path:`${OUT}/l29-advanced.png`});
console.log("ARIA",JSON.stringify(await page.evaluate(()=>[...document.querySelectorAll("[aria-label]")].map(e=>e.getAttribute("aria-label")).filter(Boolean))));
console.log("SECTION DOM",JSON.stringify(await page.evaluate(()=>[...document.querySelectorAll("*")].filter(e=>e.children.length===0&&/CỘT \(3\)|ĐẦU · CHÂN/.test(e.textContent||"")).map(e=>{let a=e;const chain=[];for(let i=0;i<4&&a;i++){chain.push(a.tagName+"."+(a.className||"")+"["+(a.getAttribute&&a.getAttribute("aria-expanded"))+"]");a=a.parentElement;}return chain.join(" < ");}))));
await page.evaluate(()=>{for(const e of document.querySelectorAll("*")){if(e.children.length===0&&/CỘT \(3\)/.test(e.textContent||"")){let a=e;for(let i=0;i<4&&a;i++){if(a.tagName==="BUTTON"||a.getAttribute?.("role")==="button"){a.click();return;}a=a.parentElement;}e.click();return;}}});
await page.waitForTimeout(1000);
const txtSec=await page.evaluate(()=>document.body.innerText);
console.log("SECTION HITS",JSON.stringify(["Nền ô","Tiêu đề cột đậm","Chân cột đậm","Màu chữ ô","Nội dung ô","Đệm ngang ô"].filter(k=>txtSec.includes(k))));
console.log("SECTION TEXT TAIL",JSON.stringify(txtSec.slice(-2500)));
await page.screenshot({path:`${OUT}/l29-sections-open.png`});
for(const q of ["Nền ô","Nội dung ô","Đậm","Màu chữ ô"]){
 const search=page.locator("input[placeholder*='Tìm'],input[placeholder*='tìm'],input[placeholder*='Search']").first();
 if(await search.count()){await search.fill(q);await page.waitForTimeout(900);}
 const txt=await page.evaluate(()=>document.body.innerText);
 console.log(`SEARCH ${q} hit=${txt.includes(q)}`);
 await page.screenshot({path:`${OUT}/l29-search-${q.replace(/\s+/g,"-")}.png`});
}
console.log("PAGEERRORS",JSON.stringify(errors));
await browser.close();
