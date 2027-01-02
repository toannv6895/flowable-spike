import type { GridRow } from './gridEnterprise';
import type { GridSort } from './gridView';

export type FilterOperator = 'contains'|'startsWith'|'endsWith'|'equals'|'notEquals'|'gt'|'gte'|'lt'|'lte'|'between'|'isEmpty'|'isNotEmpty';
export interface OperatorFilter { key:string; operator:FilterOperator; value?:unknown; value2?:unknown }

const fold=(v:unknown)=>String(v??'').normalize('NFD').replace(/[\u0300-\u036f]/g,'').replace(/đ/g,'d').replace(/Đ/g,'D').toLowerCase();
const num=(v:unknown)=>typeof v==='number'?v:Number(String(v??'').replace(/,/g,''));

export function matchOperator(raw:unknown,f:OperatorFilter):boolean{
  const empty=raw===null||raw===undefined||raw==='';
  if(f.operator==='isEmpty')return empty;
  if(f.operator==='isNotEmpty')return !empty;
  if(empty)return false;
  const a=fold(raw),b=fold(f.value);
  switch(f.operator){
    case 'contains':return a.includes(b);
    case 'startsWith':return a.startsWith(b);
    case 'endsWith':return a.endsWith(b);
    case 'equals':return a===b||num(raw)===num(f.value);
    case 'notEquals':return a!==b;
    case 'gt':return num(raw)>num(f.value);
    case 'gte':return num(raw)>=num(f.value);
    case 'lt':return num(raw)<num(f.value);
    case 'lte':return num(raw)<=num(f.value);
    case 'between':return num(raw)>=num(f.value)&&num(raw)<=num(f.value2);
  }
}
export function applyOperatorFilters(rows:readonly GridRow[],indexes:readonly number[],filters:readonly OperatorFilter[]):number[]{
  return indexes.filter(i=>filters.every(f=>matchOperator(rows[i][f.key],f)));
}
export function multiSortRowIndexes(rows:readonly GridRow[],indexes:readonly number[],sorts:readonly GridSort[]):number[]{
  return [...indexes].sort((a,b)=>{
    for(const s of sorts){
      const av=rows[a][s.key],bv=rows[b][s.key];
      const ae=av==null||av==='',be=bv==null||bv==='';
      if(ae||be){if(ae!==be)return ae?1:-1;continue;}
      const c=(Number.isFinite(num(av))&&Number.isFinite(num(bv))&&/^-?[\d.,]+$/.test(String(av))&&/^-?[\d.,]+$/.test(String(bv)))
        ?num(av)-num(bv):String(av).localeCompare(String(bv),'vi',{numeric:true});
      if(c)return (s.direction==='desc'?-1:1)*c;
    }
    return a-b;
  });
}
export function columnVirtualWindow(widths:readonly number[],scrollLeft:number,viewport:number,overscan=2){
  let x=0,start=0,end=widths.length;
  for(let i=0;i<widths.length;i++){if(x+widths[i]<=scrollLeft)start=i+1;x+=widths[i];}
  x=0;for(let i=0;i<widths.length;i++){x+=widths[i];if(x>=scrollLeft+viewport){end=i+1;break;}}
  start=Math.max(0,start-overscan);end=Math.min(widths.length,end+overscan);
  const leftPad=widths.slice(0,start).reduce((s,w)=>s+w,0);
  const rightPad=widths.slice(end).reduce((s,w)=>s+w,0);
  return {start,end,leftPad,rightPad};
}
export function frozenRowIndexes(indexes:readonly number[],frozenCount:number){
  const n=Math.max(0,Math.min(frozenCount,indexes.length));
  return {frozen:indexes.slice(0,n),scrollable:indexes.slice(n)};
}
export interface PivotCell{row:string;column:string;value:number;count:number}
export function pivotAggregate(rows:readonly GridRow[],rowKey:string,columnKey:string,valueKey:string):PivotCell[]{
  const map=new Map<string,PivotCell>();
  for(const r of rows){
    const row=String(r[rowKey]??''),column=String(r[columnKey]??''),k=`${row}\0${column}`;
    const cell=map.get(k)??{row,column,value:0,count:0};
    cell.value+=num(r[valueKey])||0;cell.count++;map.set(k,cell);
  }
  return [...map.values()].sort((a,b)=>a.row.localeCompare(b.row,'vi')||a.column.localeCompare(b.column,'vi'));
}
export interface TreeNode{id:string;parentId?:string;children:TreeNode[];row:GridRow}
export function buildTree(rows:readonly GridRow[],idKey='id',parentKey='parentId'):TreeNode[]{
  const nodes=new Map<string,TreeNode>();
  for(const row of rows){const id=String(row[idKey]);nodes.set(id,{id,parentId:row[parentKey]==null?undefined:String(row[parentKey]),children:[],row});}
  const roots:TreeNode[]=[];
  for(const n of nodes.values()){
    const parent=n.parentId?nodes.get(n.parentId):undefined;
    if(parent&&parent!==n)parent.children.push(n);else roots.push(n);
  }
  return roots;
}
