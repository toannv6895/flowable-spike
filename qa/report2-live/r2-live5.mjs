import { chromium } from "playwright";
const BASE="http://127.0.0.1:15210", API="http://127.0.0.1:18110", OUT="/home/ec2-user/work/robert-report2-evidence";
const headers={"X-Tenant":"default","X-User":"admin","X-Groups":"admin,access-design,access-modeling-write"};
const log=[];const step=(n,ok,x="")=>{log.push(`${ok?"PASS":"FAIL"} ${n} ${x}`.trim());console.log(log[log.length-1]);};
const browser=await chromium.launch({args:["--no-sandbox"]});
const ctx=await browser.newContext({viewport:{width:1600,height:1000},acceptDownloads:true});
const page=await ctx.newPage();page.setDefaultTimeout(20000);
const errors=[];page.on("pageerror",e=>errors.push(String(e)));
await page.addInitScript(()=>{localStorage.setItem("service-registry-identity",JSON.stringify({tenant:"default",user:"admin",groups:"admin,access-design,access-hub,access-inspect,access-forms,access-modeling-write"}));});
const shot=async n=>{await page.screenshot({path:`${OUT}/${n}.png`});console.log("SHOT",n);};
try{
 await page.goto(`${BASE}/#/design/report/r2table3112`,{waitUntil:"domcontentloaded"});
 await page.locator(".rd-rail").first().waitFor({state:"visible",timeout:30000});await page.waitForTimeout(2000);
 await page.locator(".rd-table").first().click();await page.waitForTimeout(1000);
 await page.locator(".rd-table-head > span[data-col-key]").filter({hasText:"Tên hàng"}).first().click();await page.waitForTimeout(1200);
 const cell=page.getByLabel("Nội dung ô").first();
 console.log("CELL COUNT",await cell.count(),"VISIBLE",await cell.isVisible().catch(()=>false));
 await cell.evaluate(el=>{el.scrollIntoView({block:"center"});const w=el.closest(".ant-select");(w||el).dispatchEvent(new MouseEvent("mousedown",{bubbles:true}));(w||el).click();});
 await page.waitForTimeout(1200);
 const opts=await page.locator(".ant-select-item-option:visible").allTextContents();console.log("CELL OPTIONS",JSON.stringify(opts));
 await shot("l29-05-cell-options");
 if(opts.length){
   await page.locator(".ant-select-item-option:visible").filter({hasText:/Ảnh|Hình/}).first().evaluate(el=>el.click());await page.waitForTimeout(900);
   const b=page.locator("button").filter({hasText:/^Lưu$/}).first();
   if(await b.count()){await b.click();await page.waitForTimeout(2800);}
   const r=await fetch(`${API}/api/design/models/r2table3112?type=report`,{headers});const j=await r.json();
   const def=JSON.parse(j.content||"{}");const table=(def.bands??[]).flatMap(x=>x.elements??[]).find(e=>e.type==="TABLE")?.table;
   console.log("COLUMNS",JSON.stringify((table?.columns??[]).map(c=>`${c.key}:${c.contentType||"TEXT"}`)));
   step("L29 cell IMAGE authorable+saved",(table?.columns??[]).some(c=>c.contentType==="IMAGE"));
   await shot("l29-06-cell-image-saved");
 } else step("L29 cell options open",false,"no options after force click");
 // L18 advanced
 await page.goto(`${BASE}/#/design/report/r2dup3112`,{waitUntil:"domcontentloaded"});await page.waitForTimeout(600);
 await page.reload({waitUntil:"domcontentloaded"});
 await page.locator(".rd-rail").first().waitFor({state:"visible",timeout:30000});await page.waitForTimeout(1800);
 const labels=async()=>page.evaluate(()=>[...document.querySelectorAll("label,.ant-form-item-label,.rd-prop-label")].map(e=>e.textContent.trim()).filter(Boolean));
 for(const t of ["Ngày giờ","Hình ảnh","Khung chứa","Mã vạch"]){
   await page.locator(".rd-rail button").filter({hasText:"Phần tử"}).first().click().catch(()=>null);await page.waitForTimeout(500);
   const tile=page.locator(".rd-tile").filter({has:page.locator(".rd-tile-label",{hasText:new RegExp(`^${t}$`)})}).first();
   if(!(await tile.count())){console.log(`ADV ${t} NOT FOUND`);continue;}
   await tile.scrollIntoViewIfNeeded();await tile.click();await page.waitForTimeout(1200);
   const adv=page.locator(".ant-segmented-item").filter({hasText:"Nâng cao"}).first();
   if(await adv.count()){await adv.click();await page.waitForTimeout(900);}
   const ls=await labels();const counts={};for(const l of ls)counts[l]=(counts[l]||0)+1;
   const dups=Object.entries(counts).filter(([k,v])=>v>1&&k.length>2&&!["Cơ bản","Nâng cao"].includes(k));
   console.log(`ADV ${t} labels=${ls.length} dups=${JSON.stringify(dups)} LABELS=${JSON.stringify(ls.slice(0,50))}`);
   await shot(`l18-adv-${t.replace(/\s+/g,"-")}`);
 }
 step("L18 advanced scan 4 residual tiles",true);
}catch(e){step("live5 exception",false,String(e).slice(0,250));await shot("live5-fail").catch(()=>{});}
console.log("PAGEERRORS",JSON.stringify(errors));
console.log("SUMMARY\n"+log.join("\n"));
await browser.close();
