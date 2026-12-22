import { describe, expect, it } from 'vitest';
import { bpmnValidateUsesStored } from './validateTarget';

describe('bpmnValidateUsesStored (bpmn-regression-ui-2)', () => {
  it('model đã lưu, không sửa: validate bản đã lưu như deploy', () => {
    expect(bpmnValidateUsesStored({
      dirty: false, version: 1, definitionHasXml: true,
    })).toBe(true);
  });

  it('đang sửa dở: validate graph hiện tại (bản save trong deploy)', () => {
    expect(bpmnValidateUsesStored({
      dirty: true, version: 1, definitionHasXml: true,
    })).toBe(false);
  });

  it('model mới chưa lưu: validate graph hiện tại', () => {
    expect(bpmnValidateUsesStored({
      dirty: false, version: null, definitionHasXml: false,
    })).toBe(false);
  });

  it('bản đã lưu thiếu XML (deploy sẽ save lại): validate graph hiện tại', () => {
    expect(bpmnValidateUsesStored({
      dirty: false, version: 2, definitionHasXml: false,
    })).toBe(false);
  });
});
