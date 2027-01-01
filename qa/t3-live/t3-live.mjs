import { chromium } from "playwright";
const BASE="http://127.0.0.1:15371", OUT="/home/ec2-user/work/robert-t3-evidence";
const log=[];const step=(n,ok,x="")=>{log.push(`${ok?"PASS":"FAIL"} ${n} ${x}`.trim());console.log(log[log.length-1]);};
const browser=await chromium.launch({args:["--no-sandbox"]});
const ctx=await browser.newContext({viewport:{width:1600,height:1000},acceptDownloads:true});
const page=await ctx.newPage();page.setDefaultTimeout(30000);
const errors=[];page.on("pageerror",e=>errors.push(String(e)));
await page.addInitScript(()=>{localStorage.setItem("service-registry-identity",JSON.stringify({tenant:"default",user:"admin",groups:"admin,access-design,access-hub,access-inspect,access-forms,access-modeling-write"}));});
const shot=async n=>{await page.screenshot({path:`${OUT}/${n}.png`});console.log("SHOT",n);};
const panelLabels=async()=>page.evaluate(()=>[...document.querySelectorAll("label,.ant-form-item-label,.rd-prop-label")].map(e=>e.textContent.trim()).filter(Boolean));
const tileLabels=async()=>page.evaluate(()=>[...document.querySelectorAll(".rd-tile-label")].map(e=>e.textContent.trim()).filter(Boolean));
async function clickTile(t){await page.locator(".rd-rail button").filter({hasText:"Phần tử"}).first().click().catch(()=>null);await page.waitForTimeout(500);
 const tile=page.locator(".rd-tile").filter({has:page.locator(".rd-tile-label",{hasText:new RegExp(`^${t}$`)})}).first();
 if(!(await tile.count()))return false; await tile.scrollIntoViewIfNeeded();await tile.click();await page.waitForTimeout(1200);return true;}
try{
 await page.goto(BASE+"/",{waitUntil:"domcontentloaded"});await page.waitForTimeout(2500);
 const ws=page.getByText("Default Workspace").first();if(await ws.count())await ws.click().catch(()=>null);
 await page.waitForTimeout(900);
 const loan=page.getByText("Loan Application").first(); if(await loan.count())await loan.click().catch(()=>null);
 await page.waitForTimeout(1800);
 await page.locator("button").filter({hasText:/Mô hình/}).filter({hasNotText:/Phiên bản/}).last().click();await page.waitForTimeout(900);
 await page.locator("#new-model-name").fill("T3 Report 3112");
 await page.locator("#new-model-key").fill("t3report3112");
 await page.locator(".create-type-tile").filter({hasText:"Báo cáo"}).first().click().catch(async()=>{await page.getByRole("radio",{name:/Báo cáo/}).first().click();});
 await page.waitForTimeout(400);
 await page.locator("button").filter({hasText:/^Tạo$/}).first().click();
 await page.locator(".rd-rail").first().waitFor({state:"visible",timeout:30000});await page.waitForTimeout(1800);
 step("create t3report3112 designer",true,page.url());
 console.log("TILES",JSON.stringify(await tileLabels()));
 await shot("t3-01-designer");
 // L30 blank creation data tiles (no source chosen)
 const dataTiles=["Bảng","Biểu đồ","Ma trận","Bảng chéo","Đồng hồ đo","Bản đồ","Đường xu hướng","Danh sách"];
 let created=[];
 for(const t of dataTiles){const before=await page.evaluate(()=>document.querySelectorAll(".rd-element,.rd-table,[data-element-key]").length);
  const ok=await clickTile(t); const modal=await page.locator(".ant-modal:visible").count();
  const modalTxt=modal?await page.locator(".ant-modal:visible").last().innerText().catch(()=>""):"";
  console.log(`L30 TILE ${t} clicked=${ok} modal=${modal} modalTxt=${JSON.stringify(modalTxt.slice(0,160))}`);
  if(ok&&!modal)created.push(t);
  if(modal){await page.keyboard.press("Escape");await page.waitForTimeout(600);}
  await shot(`l30-${t.replace(/\s+/g,"-")}`);}
 step("L30 blank creation no-source",created.length>0,`created=${JSON.stringify(created)} of ${dataTiles.length} probed`);
 // L18 duplicate scan
 const tiles=["Nhãn chữ","Đoạn văn","Liên kết","Ngày giờ","Mã vạch","Mã QR","Hình ảnh","Khung chứa","Khung","Đường kẻ","Số trang","Ô chọn","Chữ ký","Số tiền bằng chữ"];
 let checked=0,dupFound=[];
 for(const t of tiles){if(!(await clickTile(t))){console.log(`TILE ${t} NOT FOUND`);continue;}
  // advanced mode if present
  const adv=page.locator("button").filter({hasText:/^Nâng cao$/}).first(); if(await adv.count()){await adv.click().catch(()=>null);await page.waitForTimeout(700);}
  const labels=await panelLabels();const counts={};for(const l of labels)counts[l]=(counts[l]||0)+1;
  const dups=Object.entries(counts).filter(([k,v])=>v>1&&!["Cơ bản","Nâng cao","Thiết kế","Cuộn dài","Xem trước"].includes(k));
  checked++;console.log(`L18 TILE ${t} labels=${labels.length} dups=${JSON.stringify(dups)}`);
  if(dups.length)dupFound.push(`${t}:${dups.map(d=>d[0]).join(",")}`);}
 step("L18 duplicate panel scan advanced",checked>0&&dupFound.length===0,`checked ${checked}/${tiles.length} dupTiles=${JSON.stringify(dupFound)}`);
 // L29 table column panel
 const tbl=page.locator(".rd-table").first();
 if(await tbl.count()){await tbl.click();await page.waitForTimeout(1100);
  const chip=page.locator(".rd-column-chip").first(); if(await chip.count()){await chip.click();await page.waitForTimeout(1100);}
  const adv=page.locator("button").filter({hasText:/^Nâng cao$/}).first(); if(await adv.count()){await adv.click().catch(()=>null);await page.waitForTimeout(700);}
  const labels=await panelLabels();console.log("L29 COLUMN LABELS",JSON.stringify(labels.slice(0,120)));
  const txt=await page.evaluate(()=>document.body.innerText);
  const hits=["Nội dung ô","Đệm ô","Cỡ chữ ô","Màu chữ tiêu đề cột","Nền tiêu đề cột","Màu chữ chân cột","Đậm","Màu nền ô","Viền ô","Lồng","nested"].filter(k=>txt.includes(k));
  console.log("L29 HITS",JSON.stringify(hits)); await shot("l29-column-panel");
  step("L29 cell panel probe",hits.includes("Nội dung ô"),`hits=${JSON.stringify(hits)}`);
 } else step("L29 cell panel probe",false,"no table on canvas");
 // save
 const save=page.locator("button").filter({hasText:/^Lưu/}).first(); if(await save.count()){await save.click();await page.waitForTimeout(3000);step("save via UI",true);}
 await shot("t3-02-saved");
}catch(e){step("live exception",false,String(e).slice(0,400));await shot("t3-fail").catch(()=>{});}
console.log("PAGEERRORS",JSON.stringify(errors));
console.log("SUMMARY\n"+log.join("\n"));
await browser.close();
