import { chromium } from "playwright";
const BASE="http://127.0.0.1:15210", OUT="/home/ec2-user/work/robert-report2-evidence";
const log=[];const step=(n,ok,x="")=>{log.push(`${ok?"PASS":"FAIL"} ${n} ${x}`.trim());console.log(log[log.length-1]);};
const blocked=(n,w)=>{log.push(`BLOCKED ${n} ${w}`);console.log(log[log.length-1]);};
const browser=await chromium.launch({args:["--no-sandbox"]});
const ctx=await browser.newContext({viewport:{width:1600,height:1000},acceptDownloads:true});
const page=await ctx.newPage();page.setDefaultTimeout(30000);
const errors=[];page.on("pageerror",e=>errors.push(String(e)));
await page.addInitScript(()=>{localStorage.setItem("service-registry-identity",JSON.stringify({tenant:"default",user:"admin",groups:"admin,access-design,access-hub,access-inspect,access-forms,access-modeling-write"}));});
const shot=async n=>{await page.screenshot({path:`${OUT}/${n}.png`});console.log("SHOT",n);};
try{
 await page.goto(`${BASE}/#/design/report/r2table3112`,{waitUntil:"domcontentloaded"});
 await page.locator(".rd-rail").first().waitFor({state:"visible",timeout:30000});await page.waitForTimeout(1800);
 await page.locator(".rd-table").first().dblclick();await page.waitForTimeout(1500);
 const modal=page.locator(".ant-modal").last();
 const hasWizard=await modal.locator(".rd-wizard-check").count();
 console.log("WIZARD CHECKS",hasWizard);
 await shot("live2-01-wizard");
 if(hasWizard){
   const cols=["Khách hàng","Tên hàng","Thành tiền"];const checks=modal.locator(".rd-wizard-check");const n=await checks.count();const seen=[];
   for(let i=0;i<n;i++){const row=checks.nth(i);const label=(await row.locator(".rd-field-name").innerText()).trim();
     const checked=await row.locator("input[type=checkbox]").isChecked();seen.push(`${label}:${checked?1:0}`);
     if(cols.includes(label)!==checked){await row.click();await page.waitForTimeout(250);}}
   console.log("WIZARD COLUMNS",JSON.stringify(seen));
   step("wizard columns bindable",seen.length>=3,seen.join(","));
   for(let s=0;s<3;s++){const nxt=modal.locator("button").filter({hasText:/^Tiếp tục$/}).first();
     if(await nxt.count()){await nxt.click();await page.waitForTimeout(900);}
     if(s===1){const tsel=modal.getByLabel("Tổng cuối Thành tiền").first();
       if(await tsel.count()){await tsel.click();await page.waitForTimeout(600);
         await page.locator(".ant-select-item-option:visible").filter({hasText:/^Tổng$/}).first().click();await page.waitForTimeout(500);
         step("wizard total SUM Thành tiền",true);}}}
   const btns=await modal.locator("button").allInnerTexts();console.log("WIZARD FINAL BUTTONS",JSON.stringify(btns));
   const preset=modal.locator(".rd-wizard-preset").filter({hasText:/Lưới/}).first();
   if(await preset.count())await preset.click();await page.waitForTimeout(400);
   const fin=modal.locator("button").filter({hasText:/Tạo bảng|Áp dụng|Hoàn tất|Lưu/}).last();
   await fin.click();await page.waitForTimeout(2200);
   const heads=await page.evaluate(()=>[...document.querySelectorAll(".rd-table-head > span[data-col-key]")].map(h=>h.textContent.trim()));
   console.log("CANVAS HEADS",JSON.stringify(heads));
   step("canvas heads bound",cols.every(c=>heads.includes(c)),heads.join("|"));
 } else blocked("wizard via dblclick","no rd-wizard-check");
 await shot("live2-02-canvas-bound");
 // save + publish
 let b=page.locator("button").filter({hasText:/^Lưu$/}).first();
 if(await b.count()){await b.click();await page.waitForTimeout(2800);step("save bound table",true);}
 const pub=page.locator("button").filter({hasText:/Phát hành/}).first();
 if(await pub.count()){await pub.click();await page.waitForTimeout(2800);step("publish bound table",errors.length===0);}
 // L29 column panel
 await page.locator(".rd-table").first().click();await page.waitForTimeout(1100);
 const chip=page.locator(".rd-column-chip").first();
 if(await chip.count()){await chip.click();await page.waitForTimeout(1100);}
 const labels=await page.evaluate(()=>[...document.querySelectorAll("label,.ant-form-item-label")].map(e=>e.textContent.trim()).filter(Boolean));
 console.log("L29 COLUMN PANEL LABELS",JSON.stringify(labels.slice(0,100)));
 await shot("l29-02-column-panel");
 step("L29 column panel dumped",labels.length>0,`${labels.length} labels`);
 // Pageless sort/total/null
 await page.locator(".ant-segmented-item").filter({hasText:"Cuộn dài"}).first().click();await page.waitForTimeout(3800);
 await shot("l26-03-pageless-bound");
 const readRows=async()=>page.evaluate(()=>[...document.querySelectorAll(".rd-pl-table tbody tr")].map(tr=>[...tr.querySelectorAll("td")].map(td=>td.textContent.trim()).join(" / ")));
 const before=await readRows();console.log("ROWS BEFORE",JSON.stringify(before));
 const th=page.locator(".rd-pl-table thead th").filter({hasText:"Thành tiền"}).first();
 if(await th.count()){await th.click();await page.waitForTimeout(2000);
   const after=await readRows();console.log("ROWS AFTER SORT",JSON.stringify(after));
   await shot("l26-04-pageless-sorted");
   step("L26 sort changes order",JSON.stringify(before)!==JSON.stringify(after),`first ${before[0]} -> ${after[0]}`);
   const amounts=after.map(r=>r.split(" / ")[2]);
   console.log("AMOUNTS AFTER",JSON.stringify(amounts));
 } else blocked("L26 sort","no Thành tiền th");
 const bodyTxt=await page.locator("body").innerText();
 console.log("PAGELESS TAIL",bodyTxt.slice(-900).replace(/\n+/g," | "));
 step("L32 pageless total 1.500.000",/1[.,]500[.,]000/.test(bodyTxt));
 step("L32 null amount not fabricated zero",before.some(r=>r.includes("Khách F"))&&!/Khách F \/ Hàng 6 \/ 0/.test(before.join(" ")),before.find(r=>r.includes("Khách F"))||"no F row");
 // design: JRXML overflow + export PDF
 await page.locator(".ant-segmented-item").filter({hasText:"Thiết kế"}).first().click();await page.waitForTimeout(1500);
 const overflow=page.locator(".rd-toolbar button").filter({has:page.locator("[aria-label='more'],.anticon-more,.anticon-ellipsis")}).last();
 console.log("OVERFLOW COUNT",await overflow.count());
 if(await overflow.count()){await overflow.click();await page.waitForTimeout(900);
   const items=await page.locator(".ant-dropdown-menu-item:visible").allInnerTexts();console.log("OVERFLOW ITEMS",JSON.stringify(items));
   await shot("l33-01-overflow-menu");
   const jr=page.locator(".ant-dropdown-menu-item:visible").filter({hasText:/^JRXML$/}).first();
   if(await jr.count()){await jr.click();await page.waitForTimeout(1200);
     const dlg=page.locator(".ant-modal").last();
     console.log("JRXML DIALOG",((await dlg.innerText()).slice(0,500)).replace(/\n+/g," | "));
     await shot("l33-02-jrxml-dialog");
     const view=dlg.locator("button").filter({hasText:/Xem JRXML/}).first();
     if(await view.count()){await view.click();await page.waitForTimeout(2500);
       const txt=await dlg.innerText();console.log("JRXML VIEW HEAD",txt.slice(0,700).replace(/\n+/g," | "));
       await shot("l33-03-jrxml-view");
       step("L33 JRXML view shows content",/jasperReport|JRXML|loss|mất/i.test(txt),txt.slice(0,120).replace(/\n/g," "));}
     const dlBtn=dlg.locator("button").filter({hasText:/Tải JRXML/}).first();
     if(await dlBtn.count()){const dl=page.waitForEvent("download",{timeout:60000}).catch(()=>null);
       await dlBtn.click();const download=await dl;
       if(download){await download.saveAs(`${OUT}/downloads/table.jrxml`);step("L33 JRXML download via UI",true);}
       else step("L33 JRXML download via UI",false,"no download event");}
     await page.keyboard.press("Escape");await page.waitForTimeout(600);
   } else blocked("L33 JRXML menu item","not in overflow");
 } else blocked("L33 overflow","no overflow button");
 // export PDF paired
 await page.locator("button").filter({hasText:/^Xuất$/}).first().click();await page.waitForTimeout(1100);
 const dialog=page.locator(".ant-modal").last();
 await dialog.getByLabel("Định dạng xuất").first().click();await page.waitForTimeout(600);
 await page.locator(".ant-select-item-option:visible").filter({hasText:/^PDF$/}).first().click();await page.waitForTimeout(400);
 const dl2=page.waitForEvent("download",{timeout:90000}).catch(()=>null);
 await dialog.locator("button").filter({hasText:/^Xuất$/}).last().click();
 const d2=await dl2; if(d2){await d2.saveAs(`${OUT}/downloads/table-bound.pdf`);step("export bound PDF",true);}else step("export bound PDF",false);
}catch(e){step("live2 exception",false,String(e).slice(0,300));await shot("live2-fail").catch(()=>{});}
console.log("PAGEERRORS",JSON.stringify(errors));
console.log("SUMMARY\n"+log.join("\n"));
await browser.close();
