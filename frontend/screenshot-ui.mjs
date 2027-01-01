// QA screenshot L04 mount menu + L25 pie/scopeDetail on real stack
import { chromium } from "playwright";
import fs from "node:fs";
const FE="http://127.0.0.1:15188", BE="http://127.0.0.1:18088";
const OUT="/home/ec2-user/work/qa-evidence"; fs.mkdirSync(OUT,{recursive:true});
const H={"Content-Type":"application/json","X-Tenant":"qa-fixall-a","X-User":"admin",
 "X-Groups":"admin,access-design,access-modeling-write,access-hub,access-inspect,access-forms"};
const results=[]; const step=(n,ok,x="")=>{results.push({n,ok});console.log(`${ok?"PASS":"FAIL"} ${n} ${x}`);};
const browser=await chromium.launch({args:["--no-sandbox"]});
const ctx=await browser.newContext({viewport:{width:1600,height:1000}});
const page=await ctx.newPage(); page.setDefaultTimeout(30000);
const errors=[]; page.on("pageerror",e=>errors.push(String(e)));
await page.addInitScript(()=>{localStorage.setItem("service-registry-identity",
 JSON.stringify({tenant:"qa-fixall-a",user:"admin",groups:"admin,access-design,access-modeling-write,access-hub,access-inspect,access-forms"}));});
await page.goto(FE+"/#/design/page/qaMountPage",{waitUntil:"domcontentloaded"});
await page.waitForTimeout(6000);
await page.screenshot({path:`${OUT}/01-page-overview-mountmenu.jpg`,type:"jpeg",quality:62});
let txt=await page.evaluate(()=>document.body.innerText);
console.log("OVERVIEW TEXT:",txt.slice(0,900).replace(/\n+/g," | "));
step("ui-page-loads",/Trang tổng quan QA|Tỷ trọng|Gắn vào menu/.test(txt));
step("l04-mountmenu-visible",/Gắn vào menu/.test(txt));
step("l04-fresh-app-listed",!/Chưa có ứng dụng/.test(txt),
  /Chưa có ứng dụng/.test(txt)?"DEFECT: enabled app qaApp exists but menu says no app (runtime list hides 0-page apps)":"app listed");
// click chart component -> pie panel
const chart=page.locator(".builder-item").filter({hasText:/Tỷ trọng/}).first();
if(await chart.count()){await chart.click().catch(()=>null);await page.waitForTimeout(1500);}
await page.screenshot({path:`${OUT}/02-chart-pie-panel.jpg`,type:"jpeg",quality:62});
txt=await page.evaluate(()=>document.body.innerText);
console.log("CHART PANEL:",txt.slice(0,900).replace(/\n+/g," | "));
const chartType=await page.locator("#prop-chart-type").inputValue().catch(()=>"");
step("l25-pie-panel",chartType==="pie",`chartType select=${chartType}`);
// click scopeDetail -> panel
const scope=page.locator(".builder-item").filter({hasText:/Chi tiết phạm vi/}).first();
if(await scope.count()){await scope.click().catch(()=>null);await page.waitForTimeout(1500);}
await page.screenshot({path:`${OUT}/03-scopedetail-panel.jpg`,type:"jpeg",quality:62});
txt=await page.evaluate(()=>document.body.innerText);
console.log("SCOPE PANEL:",txt.slice(0,900).replace(/\n+/g," | "));
const scopeVal=await page.locator("input[value=\"loanForm\"]").count();
step("l25-scopedetail-panel",scopeVal>0||/loanForm/.test(txt),`loanForm inputs=${scopeVal} tail=${txt.slice(-600).replace(/\n+/g," | ")}`);
// positive path: mount page via config API, reload, menu should show app+already
let cfg=await (await fetch(`${BE}/api/design/apps/qaApp/workspace-app`,{headers:H})).json();
cfg.pages=[{pageKey:"qaMountPage",urlSegment:"qa-mount-page",label:{vi:"Trang tổng quan QA",en:"QA overview"},
  icon:"appstore",order:1,hidden:false,access:{mode:"inherit",subjects:[],scopes:[],rowAccess:[]}}];
cfg.expectedVersion=cfg.version;
let put=await fetch(`${BE}/api/design/apps/qaApp/workspace-app`,{method:"PUT",headers:H,body:JSON.stringify(cfg)});
console.log("mount-via-api",put.status,(await put.text()).slice(0,200));
await page.reload({waitUntil:"domcontentloaded"}); await page.waitForTimeout(6000);
// back to overview: click empty canvas / deselect via Escape
await page.keyboard.press("Escape"); await page.waitForTimeout(800);
await page.screenshot({path:`${OUT}/04-after-mount-overview.jpg`,type:"jpeg",quality:62});
txt=await page.evaluate(()=>document.body.innerText);
console.log("AFTER MOUNT:",txt.slice(0,700).replace(/\n+/g," | "));
step("l04-after-mount-app-visible",/Ứng dụng QA|Đã có trong menu|Mở trang/.test(txt));
step("ui-no-pageerror",errors.length===0,errors.slice(0,2).join(";"));
step("ui-no-raw-uuid",!/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/.test(txt));
console.log(`DENOMINATOR ${results.filter(r=>r.ok).length}/${results.length}`);
await browser.close();
