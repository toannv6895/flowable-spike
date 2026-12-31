import { chromium } from "playwright";
const BASE="http://127.0.0.1:15371", OUT="/home/ec2-user/work/robert-t3-evidence";
const log=[];const step=(n,ok,x="")=>{log.push(`${ok?"PASS":"FAIL"} ${n} ${x}`.trim());console.log(log[log.length-1]);};
const browser=await chromium.launch({args:["--no-sandbox"]});
const ctx=await browser.newContext({viewport:{width:1600,height:1000},acceptDownloads:true});
const page=await ctx.newPage();page.setDefaultTimeout(30000);
const errors=[];page.on("pageerror",e=>errors.push(String(e)));
await page.addInitScript(()=>{localStorage.setItem("service-registry-identity",JSON.stringify({tenant:"default",user:"admin",groups:"admin,access-design,access-hub,access-inspect,access-forms,access-modeling-write"}));});
const shot=async n=>{await page.screenshot({path:`${OUT}/${n}.png`});console.log("SHOT",n);};
async function clickTile(t){await page.locator(".rd-rail button").filter({hasText:"Phần tử"}).first().click().catch(()=>null);await page.waitForTimeout(500);
 const tile=page.locator(".rd-tile").filter({has:page.locator(".rd-tile-label",{hasText:new RegExp(`^${t}$`)})}).first();
 if(!(await tile.count()))return false; await tile.scrollIntoViewIfNeeded();await tile.click();await page.waitForTimeout(1200);return true;}
try{
 await page.goto(`${BASE}/#/design/report/t3report3112`,{waitUntil:"domcontentloaded"});
 await page.locator(".rd-rail").first().waitFor({state:"visible",timeout:30000});await page.waitForTimeout(2000);
 step("reopen designer after reload",true,page.url());
 for(const t of ["Xu hướng","Mức đo"]){const ok=await clickTile(t);const modal=await page.locator(".ant-modal:visible").count();
  step(`L30 blank creation ${t}`,ok&&!modal,`modal=${modal}`);await shot(`l30-${t.replace(/\s+/g,"-")}`);}
 // column panel: click table then column header/chip
 console.log("TABLES",await page.locator(".rd-table").count(),"CHIPCLASS",await page.evaluate(()=>[...document.querySelectorAll("[class*=column]")].slice(0,10).map(e=>e.className)));
 await page.evaluate(()=>{const el=document.querySelector(".rd-table"); el?.scrollIntoView({block:"center"}); el?.dispatchEvent(new MouseEvent("click",{bubbles:true}));});
 await page.waitForTimeout(1200);
 const chip=page.locator(".rd-column-chip").first(); console.log("CHIPS",await page.locator(".rd-column-chip").count());
 if(await chip.count()){await chip.click();await page.waitForTimeout(1000);}
 const adv=page.locator("button").filter({hasText:/^Nâng cao$/}).first(); if(await adv.count()){await adv.click().catch(()=>null);await page.waitForTimeout(800);}
 const search=page.locator("input[placeholder*='Tìm'],input[placeholder*='tìm']").first();
 console.log("SEARCH INPUTS",await page.locator("input").count());
 if(await search.count()){await search.fill("Nền ô");await page.waitForTimeout(900);}
 const txt=await page.evaluate(()=>document.body.innerText);
 const hits=["Nền ô","Tiêu đề cột đậm","Chân cột đậm","Nội dung ô"].filter(k=>txt.includes(k));
 console.log("L29 NEW ROW HITS",JSON.stringify(hits));await shot("l29-new-rows");
 step("L29 new panel rows visible/searchable",hits.length>0,`hits=${JSON.stringify(hits)}`);
 if(await search.count()){await search.fill("");await page.waitForTimeout(600);}
 const save=page.locator("button").filter({hasText:/^Lưu/}).first(); if(await save.count()){await save.click();await page.waitForTimeout(3000);step("save via UI",true);}
 // export PDF via UI
 const exp=page.locator("button").filter({hasText:/^Xuất$/}).first();
 if(await exp.count()){await exp.click();await page.waitForTimeout(1200);
  const dialog=page.locator(".ant-modal:visible").last();
  console.log("EXPORT DIALOG",JSON.stringify((await dialog.innerText().catch(()=>"")).slice(0,200)));
  const dl=page.waitForEvent("download",{timeout:60000}).catch(()=>null);
  await dialog.locator("button").filter({hasText:/^Xuất$/}).last().click().catch(()=>null);
  const download=await dl;
  if(download){await download.saveAs(`${OUT}/downloads-t3.pdf`);step("export PDF via UI",true,download.suggestedFilename());}
  else step("export PDF via UI",false,"no download (grant/source gate?)");
  await shot("t3-export");}
}catch(e){step("live2 exception",false,String(e).slice(0,400));await shot("t3-live2-fail").catch(()=>{});}
console.log("PAGEERRORS",JSON.stringify(errors));
console.log("SUMMARY\n"+log.join("\n"));
await browser.close();
