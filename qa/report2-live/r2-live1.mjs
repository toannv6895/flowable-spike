import { chromium } from "playwright";
import { mkdirSync } from "node:fs";
const BASE="http://127.0.0.1:15210", API="http://127.0.0.1:18110";
const OUT="/home/ec2-user/work/robert-report2-evidence";
mkdirSync(`${OUT}/downloads`,{recursive:true});
const headers={"Content-Type":"application/json","X-Tenant":"default","X-User":"admin","X-Groups":"admin,access-design,access-hub,access-inspect,access-forms,access-modeling-write"};
const log=[]; const step=(n,ok,x="")=>{log.push(`${ok?"PASS":"FAIL"} ${n} ${x}`.trim());console.log(log[log.length-1]);};
const blocked=(n,w)=>{log.push(`BLOCKED ${n} ${w}`);console.log(log[log.length-1]);};
const api=async(m,p,b)=>{const r=await fetch(API+p,{method:m,headers,body:b?JSON.stringify(b):undefined});const t=await r.text();let j=null;try{j=JSON.parse(t)}catch{} console.log("API",m,p,r.status,t.slice(0,120).replace(/\s+/g," "));return{status:r.status,json:j,headers:r.headers};};
// SEED labelled data only
const field=(name,typeRef,label,order)=>({name,typeRef,kind:"SCALAR",required:false,unique:false,indexed:true,searchable:false,aggregatable:typeRef==="decimal",defaultExpression:null,computedExpression:null,pattern:null,minValue:null,maxValue:null,requiredWhen:null,reference:null,child:null,labels:{vi:label,en:label},order,projectable:true,sensitive:false,movement:null,rollup:null});
const TYPE="r2liveData3112", LABEL="Dữ liệu R2 live 3112";
const rows=[["Khách C","Hàng 3","300000"],["Khách A","Hàng 1","100000"],["Khách B","Hàng 2","200000"],["Khách E","Hàng 5","500000"],["Khách D","Hàng 4","400000"],["Khách F","Hàng 6",null]];
{
 const def={tenantId:null,typeKey:TYPE,version:1,status:"DRAFT",dictionaryKey:null,fields:[field("customer","string","Khách hàng",1),field("item","string","Tên hàng",2),field("amount","decimal","Thành tiền",3)],allowedGroups:["access-design"],initialStatus:"NEW",contentHash:null,labels:{vi:LABEL,en:LABEL},transitions:[],constraints:[],lockedStatuses:[]};
 let r=await api("POST","/api/records/definitions",def);
 if(![200,201].includes(r.status)) r=await api("PUT",`/api/records/definitions/${TYPE}`,def);
 await api("POST",`/api/records/definitions/${TYPE}/publish`,{});
 let ok=0;
 for(let i=0;i<rows.length;i++){const d={customer:rows[i][0],item:rows[i][1]}; if(rows[i][2])d.amount=rows[i][2];
   const res=await api("POST",`/api/records/${TYPE}/instances`,{data:d,businessKey:`${TYPE}-${i+1}`}); if([200,201].includes(res.status))ok++;}
 step("seed rows labelled",ok===rows.length,`${ok}/${rows.length}`);
 const pol=await api("GET","/api/records/data-access-policies/record-data");
 const existing=pol.json?.grants??[]; const mine=[];
 for(const subject of[{kind:"group",key:"access-design"},{kind:"user",key:"admin"}])
   mine.push({subject,typeKey:TYPE,operations:["READ","EXPORT","SEARCH","AGGREGATE"],rowPredicate:null,fields:{default:"read",overrides:{}},actions:[]});
 const kept=existing.filter(g=>g.typeKey!==TYPE);
 await api("PUT","/api/records/data-access-policies/record-data/draft",{grants:[...kept,...mine]});
 await api("POST","/api/records/data-access-policies/record-data/publish",{});
}
const browser=await chromium.launch({args:["--no-sandbox"]});
const ctx=await browser.newContext({viewport:{width:1600,height:1000},acceptDownloads:true});
const page=await ctx.newPage(); page.setDefaultTimeout(30000);
const errors=[]; page.on("pageerror",e=>errors.push(String(e)));
await page.addInitScript(()=>{localStorage.setItem("service-registry-identity",JSON.stringify({tenant:"default",user:"admin",groups:"admin,access-design,access-hub,access-inspect,access-forms,access-modeling-write"}));});
const shot=async n=>{await page.screenshot({path:`${OUT}/${n}.png`});console.log("SHOT",n);};
const waitDesigner=async()=>{await page.locator(".rd-rail").first().waitFor({state:"visible",timeout:30000});await page.waitForTimeout(1500);};
const addTile=async label=>{const tile=page.locator(".rd-tile").filter({has:page.locator(".rd-tile-label",{hasText:new RegExp(`^${label}$`)})}).first();
 if(!(await tile.count()))return false; await tile.scrollIntoViewIfNeeded(); await tile.click(); await page.waitForTimeout(1200); return true;};
async function saveUi(){const b=page.locator("button").filter({hasText:/^Lưu$/}).first();
 if(await b.count()){await b.click();await page.waitForTimeout(2800);return "Lưu";}
 const d=page.locator("button").filter({hasText:/Lưu nháp/}).first();
 if(await d.count()){await d.click();await page.waitForTimeout(2800);return "Lưu nháp";} return null;}
async function exportUi(formatLabel,file){await page.locator("button").filter({hasText:/^Xuất$/}).first().click();await page.waitForTimeout(1100);
 const dialog=page.locator(".ant-modal").last();
 const sel=dialog.getByLabel("Định dạng xuất").first(); await sel.click(); await page.waitForTimeout(700);
 const opts=await page.locator(".ant-select-item-option:visible").allTextContents();
 console.log("EXPORT OPTIONS",JSON.stringify(opts));
 await page.locator(".ant-select-item-option:visible").filter({hasText:new RegExp(`^${formatLabel}$`)}).first().click();await page.waitForTimeout(500);
 await shot(`export-${formatLabel.toLowerCase()}-dialog`);
 const dl=page.waitForEvent("download",{timeout:90000}).catch(()=>null);
 await dialog.locator("button").filter({hasText:/^Xuất$/}).last().click();
 const download=await dl; if(!download)return null;
 const path=`${OUT}/downloads/${file}`; await download.saveAs(path); return path;}
// ---- R14: open existing report, add label, save, reload, export
try{
 await page.goto(`${BASE}/#/design/report/r2live3112`,{waitUntil:"domcontentloaded"}); await waitDesigner();
 step("R14 open designer r2live3112",true,page.url());
 const added=await addTile("Nhãn chữ"); step("R14 add Nhãn chữ tile",added);
 const area=page.getByLabel("Nội dung").first();
 if(await area.count()){await area.fill("R2-LIVE-MARKER-3112");await page.waitForTimeout(700);step("R14 set Nội dung marker",true);}
 else blocked("R14 set Nội dung","no Nội dung field");
 await shot("r14-01-marker-before-save");
 const how=await saveUi(); step("R14 save via UI",!!how,how||"no save button");
 await page.reload({waitUntil:"domcontentloaded"}); await waitDesigner(); await page.waitForTimeout(1500);
 const body=await page.locator("body").innerText();
 step("R14 reload keeps marker",body.includes("R2-LIVE-MARKER-3112"));
 await shot("r14-02-after-reload");
 const pdf=await exportUi("PDF","r14.pdf"); step("R14 export PDF via UI",!!pdf,pdf||"no download");
}catch(e){step("R14 exception",false,String(e).slice(0,200));await shot("r14-fail").catch(()=>{});}
// ---- L30 blank table without source (same report, no source selected)
try{
 await page.locator(".rd-rail button").filter({hasText:"Phần tử"}).first().click();await page.waitForTimeout(800);
 const before=await page.locator(".rd-table").count();
 const added=await addTile("Bảng"); await page.waitForTimeout(1500);
 const modal=page.locator(".ant-modal").last();
 const modalText=(await modal.count())?(await modal.innerText()).slice(0,600).replace(/\n+/g," | "):"";
 console.log("L30 MODAL",modalText);
 await shot("l30-01-blank-table-attempt");
 const after=await page.locator(".rd-table").count();
 step("L30 blank-table creation without source",added&&(after>before||modalText.length>0),`tables ${before}->${after} modal=${modalText.slice(0,120)}`);
 if(await modal.count()){await page.keyboard.press("Escape");await page.waitForTimeout(600);}
}catch(e){step("L30 exception",false,String(e).slice(0,200));}
// ---- Create table report via UI + source + wizard
try{
 await page.goto(BASE+"/",{waitUntil:"domcontentloaded"});await page.waitForTimeout(2000);
 const ws=page.getByText("Default Workspace").first(); if(await ws.count())await ws.click().catch(()=>null);
 await page.waitForTimeout(900); await page.getByText("Loan Application").first().click();await page.waitForTimeout(1800);
 await page.locator("button").filter({hasText:/Mô hình/}).filter({hasNotText:/Phiên bản/}).last().click();await page.waitForTimeout(900);
 await page.locator("#new-model-name").fill("R2 Table 3112");
 await page.locator("#new-model-key").fill("r2table3112");
 await page.locator(".create-type-tile").filter({hasText:"Báo cáo"}).first().click().catch(async()=>{await page.getByRole("radio",{name:/Báo cáo/}).first().click();});
 await page.waitForTimeout(400);
 await page.locator("button").filter({hasText:/^Tạo$/}).first().click();await waitDesigner();
 step("create r2table3112 via UI",true,page.url());
 // source
 await page.locator(".rd-rail button").filter({hasText:"Dữ liệu"}).first().click();await page.waitForTimeout(900);
 const sel=page.getByLabel("Nguồn dữ liệu").first();
 if(await sel.count()){await page.waitForTimeout(2500);await sel.click();await page.waitForTimeout(1500);
   await page.keyboard.type("3112");await page.waitForTimeout(1800);
   const opts=await page.locator(".ant-select-item-option").allTextContents();console.log("SOURCE OPTIONS",JSON.stringify(opts));
   await page.locator(".ant-select-item-option:visible").filter({hasText:new RegExp(`^${LABEL}$`)}).first().click();await page.waitForTimeout(2200);
   step("select source via UI",(await page.locator("body").innerText()).includes("Khách hàng"),LABEL);
 } else blocked("select source","no Nguồn dữ liệu select");
 await shot("table-01-source");
 // wizard
 await page.locator(".rd-rail button").filter({hasText:"Phần tử"}).first().click();await page.waitForTimeout(800);
 const tileOk=await addTile("Bảng");
 const modal=page.locator(".ant-modal").last();
 if(tileOk&&await modal.locator(".rd-wizard-check").count()){
   const cols=["Khách hàng","Tên hàng","Thành tiền"];const checks=modal.locator(".rd-wizard-check");const n=await checks.count();const seen=[];
   for(let i=0;i<n;i++){const row=checks.nth(i);const label=(await row.locator(".rd-field-name").innerText()).trim();
     const checked=await row.locator("input[type=checkbox]").isChecked();seen.push(`${label}:${checked?1:0}`);
     if(cols.includes(label)!==checked){await row.click();await page.waitForTimeout(250);}}
   console.log("WIZARD COLUMNS",JSON.stringify(seen));
   await modal.locator("button").filter({hasText:/^Tiếp tục$/}).first().click();await page.waitForTimeout(800);
   await modal.locator("button").filter({hasText:/^Tiếp tục$/}).first().click();await page.waitForTimeout(800);
   const tsel=modal.getByLabel("Tổng cuối Thành tiền").first();
   if(await tsel.count()){await tsel.click();await page.waitForTimeout(600);
     await page.locator(".ant-select-item-option:visible").filter({hasText:/^Tổng$/}).first().click();await page.waitForTimeout(500);}
   await modal.locator("button").filter({hasText:/^Tiếp tục$/}).first().click();await page.waitForTimeout(800);
   const preset=modal.locator(".rd-wizard-preset").filter({hasText:/Lưới/}).first();
   if(await preset.count())await preset.click();await page.waitForTimeout(400);
   await modal.locator("button").filter({hasText:/^Tạo bảng$/}).first().click();await page.waitForTimeout(2000);
   const heads=await page.evaluate(()=>[...document.querySelectorAll(".rd-table-head > span[data-col-key]")].map(h=>h.textContent.trim()));
   console.log("CANVAS HEADS",JSON.stringify(heads));
   step("wizard table canvas heads",heads.length===3,heads.join("|"));
 } else blocked("table wizard","did not open");
 await shot("table-02-canvas");
 const how=await saveUi();step("table save via UI",!!how,how||"");
 // L29: select table, dump panel labels
 await page.locator(".rd-table").first().click().catch(()=>null);await page.waitForTimeout(1200);
 const panelText=await page.evaluate(()=>{const els=[...document.querySelectorAll("label,.ant-form-item-label")];return els.map(e=>e.textContent.trim()).filter(Boolean);});
 console.log("L29 PANEL LABELS",JSON.stringify(panelText.slice(0,90)));
 await shot("l29-01-table-panel");
 step("L29 table panel labels dumped",panelText.length>0,`${panelText.length} labels`);
 // publish then pageless sort L26/L32
 const pub=page.locator("button").filter({hasText:/Phát hành/}).first();
 if(await pub.count()){await pub.click();await page.waitForTimeout(2800);step("publish via UI",errors.length===0);}
 await page.locator(".ant-segmented-item").filter({hasText:"Cuộn dài"}).first().click();await page.waitForTimeout(3500);
 await shot("l26-01-pageless-before-sort");
 const readRows=async()=>page.evaluate(()=>[...document.querySelectorAll(".rd-pl-table tbody tr")].map(tr=>[...tr.querySelectorAll("td")].map(td=>td.textContent.trim()).join(" / ")));
 const before=await readRows();console.log("PAGELESS ROWS BEFORE",JSON.stringify(before));
 const th=page.locator(".rd-pl-table thead th").filter({hasText:"Thành tiền"}).first();
 if(await th.count()){await th.click();await page.waitForTimeout(1800);
   const after1=await readRows();console.log("PAGELESS ROWS AFTER SORT1",JSON.stringify(after1));
   await shot("l26-02-pageless-after-sort");
   step("L26 pageless sort changes order",JSON.stringify(before)!==JSON.stringify(after1),`before0=${before[0]||""} after0=${after1[0]||""}`);
   const bodyTxt=await page.locator("body").innerText();
   step("L32 pageless total present",/1[.,]500[.,]000|1500000/.test(bodyTxt.replace(/\s/g,"")),"sum=1500000 expected");
   console.log("PAGELESS BODY TAIL",bodyTxt.slice(-800).replace(/\n+/g," | "));
 } else blocked("L26 sort","no Thành tiền th in pageless");
 // back to design, export PDF + JRXML (L31/L33)
 await page.locator(".ant-segmented-item").filter({hasText:"Thiết kế"}).first().click();await page.waitForTimeout(1500);
 const pdf=await exportUi("PDF","table.pdf");step("table export PDF via UI",!!pdf,pdf||"");
 const jr=await exportUi("JRXML","table.jrxml").catch(e=>{console.log("JRXML export err",String(e).slice(0,150));return null;});
 step("L33 export JRXML via UI",!!jr,jr||"no download");
}catch(e){step("table flow exception",false,String(e).slice(0,300));await shot("table-fail").catch(()=>{});}
console.log("PAGEERRORS",JSON.stringify(errors));
console.log("SUMMARY\n"+log.join("\n"));
await browser.close();
