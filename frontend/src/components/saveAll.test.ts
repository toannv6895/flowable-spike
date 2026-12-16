import { describe, expect, it } from 'vitest';
import {
  hasSaveHandler, registerSaveHandler, saveAllDirty, saveAllDirtyIds,
} from './saveAll';

describe('saveAll registry', () => {
  it('lưu mọi tab dirty, lỗi một tab không chặn tab khác', async () => {
    const saved: string[] = [];
    let dirtyA = true;
    const offA = registerSaveHandler('form/a', {
      label: 'A', isDirty: () => dirtyA,
      save: async () => { saved.push('a'); dirtyA = false; },
    });
    const offB = registerSaveHandler('event/b', {
      label: 'B', isDirty: () => true,
      save: async () => { throw new Error('409 lock'); },
    });
    const offC = registerSaveHandler('sla/c', {
      label: 'C', isDirty: () => false,
      save: async () => { saved.push('c'); },
    });
    try {
      expect(saveAllDirtyIds().sort()).toEqual(['event/b', 'form/a']);
      expect(hasSaveHandler('sla/c')).toBe(true);
      expect(hasSaveHandler('service/x')).toBe(false);
      const result = await saveAllDirty();
      expect(result.saved).toEqual(['form/a']);
      expect(result.failed).toEqual([
        { id: 'event/b', label: 'B', message: '409 lock' },
      ]);
      expect(saved).toEqual(['a']);
      expect(saveAllDirtyIds()).toEqual(['event/b']);
    } finally {
      offA(); offB(); offC();
    }
    expect(hasSaveHandler('form/a')).toBe(false);
  });
});
