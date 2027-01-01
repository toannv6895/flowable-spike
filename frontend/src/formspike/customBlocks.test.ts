import { describe, expect, it } from 'vitest';
import {
  applyExposedProp, countBlockElements, detachBlock, instantiateBlock,
  makeCustomBlock, STARTER_BLOCKS, suggestExposedProps,
} from './builder';
import { blockFromContract, blockToContract } from './customBlocks';

describe('R50 Custom declarative contract', () => {
  it('3 block Làm sẵn nhu cầu cao, đủ contract field', () => {
    expect(STARTER_BLOCKS.map((block) => block.id)).toEqual([
      'borrower-info', 'record-summary', 'task-list-basic',
    ]);
    for (const block of STARTER_BLOCKS) {
      expect(block.category).toBe('prebuilt');
      expect(block.version).toBe(1);
      expect(block.exposedProps.length).toBeGreaterThan(0);
      expect(countBlockElements(block)).toBeGreaterThan(1);
      const contract = blockToContract(block);
      expect(contract.definition.elements.length)
        .toBe(block.root.components?.length);
      const back = blockFromContract(contract);
      expect(back.root.components?.length)
        .toBe(block.root.components?.length);
      expect(back.exposedProps).toEqual(block.exposedProps);
    }
  });
  it('instantiate pin blockId+version, exposed sửa element con', () => {
    const instance = instantiateBlock(STARTER_BLOCKS[0], []);
    expect(instance.customBlockRef?.blockId).toBe('borrower-info');
    expect(instance.customBlockRef?.version).toBe(1);
    const prop = STARTER_BLOCKS[0].exposedProps[0];
    const changed = applyExposedProp(instance, prop, 'Số tiền đề nghị');
    const amount = changed.components?.find(
      (child) => child.variable === 'loanAmount');
    expect(amount?.label).toEqual({
      vi: 'Số tiền đề nghị', en: 'Số tiền đề nghị' });
    expect(changed.customBlockRef?.values?.amountLabel)
      .toBe('Số tiền đề nghị');
    const detached = detachBlock(changed);
    expect(detached.customBlockRef).toBeUndefined();
    expect(detached.customBlock).toBeUndefined();
    expect(detached.components?.length).toBe(4);
  });
  it('lưu nhóm: suggest exposed nhãn/bắt buộc từ element con', () => {
    const suggestions = suggestExposedProps(STARTER_BLOCKS[0].root);
    expect(suggestions.map((entry) => entry.prop.target))
      .toContain('borrowerName.label');
    expect(suggestions.map((entry) => entry.prop.target))
      .toContain('loanAmount.required');
    const saved = makeCustomBlock(STARTER_BLOCKS[0].root, 'Của tôi', {
      description: 'mô tả',
      exposedProps: [suggestions[0].prop],
    });
    expect(saved.category).toBe('mine');
    expect(saved.version).toBe(1);
    expect(saved.exposedProps).toHaveLength(1);
    expect(saved.permissions).toEqual({ scope: 'private', access: 'edit' });
  });
});
