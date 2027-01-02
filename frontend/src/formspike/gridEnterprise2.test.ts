import { describe, expect, it } from 'vitest';
import { applyOperatorFilters, buildTree, columnVirtualWindow, frozenRowIndexes, multiSortRowIndexes, pivotAggregate } from './gridEnterprise2';
const rows=[{id:1,parentId:null,city:'Hà Nội',name:'Bình',amount:200},{id:2,parentId:1,city:'Hà Nội',name:'An',amount:100},{id:3,parentId:1,city:'Huế',name:'An',amount:300}];
describe('grid enterprise round',()=>{
 it('multi-sort',()=>expect(multiSortRowIndexes(rows,[0,1,2],[{key:'name',direction:'asc'},{key:'amount',direction:'desc'}])).toEqual([2,1,0]));
 it('filter operators',()=>{expect(applyOperatorFilters(rows,[0,1,2],[{key:'city',operator:'contains',value:'ha noi'}])).toEqual([0,1]);expect(applyOperatorFilters(rows,[0,1,2],[{key:'amount',operator:'between',value:150,value2:300}])).toEqual([0,2]);});
 it('column virtualization',()=>expect(columnVirtualWindow([100,100,100,100],100,100,0)).toEqual({start:1,end:2,leftPad:100,rightPad:200}));
 it('frozen rows',()=>expect(frozenRowIndexes([1,2,3],1)).toEqual({frozen:[1],scrollable:[2,3]}));
 it('pivot',()=>expect(pivotAggregate(rows,'city','name','amount')).toContainEqual({row:'Hà Nội',column:'An',value:100,count:1}));
 it('tree',()=>expect(buildTree(rows)[0].children).toHaveLength(2));
});
