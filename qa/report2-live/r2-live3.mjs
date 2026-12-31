import { chromium } from "playwright";
const BASE="http://127.0.0.1:15210", OUT="/home/ec2-user/work/robert-report2-evidence";
const log=[];const step=(n,ok,x="")=>{log.push(`${ok?"PASS":"FAIL"} ${n} ${x}`.trim());console.log(log[log.length-1]);};
const browser=await chromium.launch({args:["--no-sandbox"]});
const ctx=await browser.newContext({viewport:{width:1600,height:1000},acceptDownloads:true});
const page=await ctx.newPage();page.setDefaultTimeout(30000);
const errors=[];page.on("pageerror",e=>errors.push(String(e)));
await page.addInitScript(()=>{localStorage.setItem("service-registry-identity",JSON.stringify({tenant:"default",user:"admin",groups:"admin,access-design,access-hub,access-inspect,access-forms,access-modeling-write"}));});
const shot=async n=>{await page.screenshot({path:`${OUT}/${n}.png`});console.log("SHOT",n);};
const panelLabels=async()=>page.evaluate(()=>{
 const panel=document.querySelector(".rd-props,.rd-panel,[class*=prop]")||document.body;
 const els=[...document.querySelectorAll("label,.ant-form-item-label,.rd-prop-label")];
 return els.map(e=>e.textContent.trim()).filter(Boolean);});
try{
 await page.goto(BASE+"/",{waitUntil:"domcontentloaded"});await page.waitForTimeout(2000);
 const ws=page.getByText("Default Workspace").first();if(await ws.count())await ws.click().catch(()=>null);
 await page.waitForTimeout(900);await page.getByText("Loan Application").first().click();await page.waitForTimeout(1800);
 await page.locator("button").filter({hasText:/Mô hình/}).filter({hasNotText:/Phiên bản/}).last().click();await page.waitForTimeout(900);
 await page.locator("#new-model-name").fill("R2 Dup 3112");
 await page.locator("#new-model-key").fill("r2dup3112");
 await page.locator(".create-type-tile").filter({hasText:"Báo cáo"}).first().click().catch(async()=>{await page.getByRole("radio",{name:/Báo cáo/}).first().click();});
 await page.waitForTimeout(400);
 await page.locator("button").filter({hasText:/^Tạo$/}).first().click();
 await page.locator(".rd-rail").first().waitFor({state:"visible",timeout:30000});await page.waitForTimeout(1800);
 step("create r2dup3112",true,page.url());
 const tiles=["Nhãn chữ","Đoạn văn","Liên kết","Ngày giờ","Mã vạch","Mã QR","Hình ảnh","Khung chứa","Khung","Đường kẻ","Số trang","Ô chọn","Chữ ký","Số tiền bằng chữ"];
 let checked=0, dupFound=[];
 for(const t of tiles){
   await page.locator(".rd-rail button").filter({hasText:"Phần tử"}).first().click().catch(()=>null);await page.waitForTimeout(500);
   const tile=page.locator(".rd-tile").filter({has:page.locator(".rd-tile-label",{hasText:new RegExp(`^${t}$`)})}).first();
   if(!(await tile.count())){console.log(`TILE ${t} NOT FOUND`);continue;}
   await tile.scrollIntoViewIfNeeded();await tile.click();await page.waitForTimeout(1300);
   const labels=await panelLabels();
   const counts={};for(const l of labels)counts[l]=(counts[l]||0)+1;
   const dups=Object.entries(counts).filter(([k,v])=>v>1&&!["Cơ bản","Nâng cao","Thiết kế","Cuộn dài","Xem trước"].includes(k));
   checked++;
   console.log(`TILE ${t} labels=${labels.length} dups=${JSON.stringify(dups)}`);
   console.log(`TILE ${t} LABELS ${JSON.stringify(labels.slice(0,60))}`);
   if(dups.length)dupFound.push(`${t}:${dups.map(d=>d[0]).join(",")}`);
   await shot(`l18-${t.replace(/\s+/g,"-")}`);
 }
 step("L18 duplicate panel scan",checked>0,`checked ${checked}/${tiles.length} dupTiles=${JSON.stringify(dupFound)}`);
 // L29 deeper: table report column level
 await page.goto(`${BASE}/#/design/report/r2table3112`,{waitUntil:"domcontentloaded"});
 await page.locator(".rd-rail").first().waitFor({state:"visible",timeout:30000});await page.waitForTimeout(1800);
 await page.locator(".rd-table").first().click();await page.waitForTimeout(1100);
 const panelTxt=await page.evaluate(()=>document.body.innerText);
 const cellHits=["Nội dung ô","Ảnh trong ô","Hình ảnh","Đệm ô","padding","Căn ô","Kiểu ô","Loại nội dung"].filter(k=>panelTxt.includes(k));
 console.log("L29 CELL KEYWORD HITS",JSON.stringify(cellHits));
 const chip=page.locator(".rd-column-chip").filter({hasText:"Thành tiền"}).first();
 if(await chip.count()){await chip.click();await page.waitForTimeout(1300);
   const labels2=await panelLabels();console.log("L29 AFTER CHIP LABELS",JSON.stringify(labels2.slice(0,100)));
   const txt2=await page.evaluate(()=>document.body.innerText);
   console.log("L29 CHIP CELL HITS",JSON.stringify(["Nội dung ô","Ảnh","Hình ảnh","Đệm","Căn","Đậm","Màu nền ô"].filter(k=>txt2.includes(k))));
   await shot("l29-03-chip-panel");}
 step("L29 cell-content panel probe",true,`hits=${JSON.stringify(cellHits)}`);
}catch(e){step("live3 exception",false,String(e).slice(0,300));await shot("live3-fail").catch(()=>{});}
console.log("PAGEERRORS",JSON.stringify(errors));
console.log("SUMMARY\n"+log.join("\n"));
await browser.close();
