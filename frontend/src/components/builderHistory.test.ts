import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import {
  clearBuilderHistory, createBuilderHistory, jsonEditorText,
  recordBuilderHistory, redoBuilderHistory, undoBuilderHistory,
} from './builderHistory';

// Wave A P0 A4/A5 (31/12/2026): seeded regression đỏ-trước.
// A4: create-new không được để undo hồi sinh schema cũ.
// A5: undo/redo ở JSON mode phải refresh editorText, phím gõ kế
// tiếp không ghi đè bản sau undo bằng text cũ.
const builder = readFileSync(new URL('./FormBuilder.tsx', import.meta.url),
  'utf8');

describe('A4 undo create-new xoá stack', () => {
  it('clear history: undo/redo đều rỗng, không hồi sinh schema cũ', () => {
    let h = createBuilderHistory<{ key: string }>();
    h = recordBuilderHistory(h, { key: 'old' }, 1_000);
    h = recordBuilderHistory(h, { key: 'edited' }, 2_000);
    expect(h.undo).toHaveLength(2);
    const cleared = clearBuilderHistory<{ key: string }>();
    expect(cleared.undo).toEqual([]);
    expect(cleared.redo).toEqual([]);
    expect(undoBuilderHistory(cleared, { key: 'brand-new' }).value)
      .toBeUndefined();
    expect(redoBuilderHistory(cleared, { key: 'brand-new' }).value)
      .toBeUndefined();
  });

  it('FormBuilder createNew xoá history + set schema trực tiếp, không qua applySchema', () => {
    const start = builder.indexOf('const createNew = () => {');
    const end = builder.indexOf('const validate = async () => {');
    const body = builder.slice(start, end);
    expect(body).toContain('historyRef.current = clearBuilderHistory()');
    expect(body).toContain('onSchemaChange(blank, { dirty: true })');
    expect(body).not.toContain('applySchema(blank)');
    // Combo A4xJSON: tạo mới khi đang JSON mode refresh text sang blank.
    expect(body).toContain('refreshJsonEditor(blank)');
  });
});

describe('A5 JSON undo/redo refresh editorText', () => {
  it('undo rồi gõ tiếp trên text đã refresh vẫn giữ bản sau undo', () => {
    const v1 = { key: 'a', name: 'một' };
    const v2 = { key: 'a', name: 'hai' };
    let h = createBuilderHistory<typeof v1>();
    h = recordBuilderHistory(h, v1, 1_000);
    const undone = undoBuilderHistory(h, v2);
    expect(undone.value).toEqual(v1);
    // Text JSON sau undo phải là v1; sửa một ký tự hợp lệ trên
    // text đó cho ra schema suy từ v1, không phải v2 cũ.
    const text = jsonEditorText(undone.value);
    expect(JSON.parse(text)).toEqual(v1);
    const typed = JSON.parse(text.replace('một', 'một!'));
    expect(typed).toEqual({ key: 'a', name: 'một!' });
    const redone = redoBuilderHistory(undone.history, v1);
    expect(redone.value).toEqual(v2);
    expect(JSON.parse(jsonEditorText(redone.value))).toEqual(v2);
  });

  it('FormBuilder undo/redo refresh editorText + xoá jsonError khi JSON mode', () => {
    for (const fn of ['const undo = useCallback', 'const redo = useCallback']) {
      const start = builder.indexOf(fn);
      const body = builder.slice(start, start + 900);
      expect(body).toContain("mode === 'json'");
      expect(body).toContain('setEditorText(jsonEditorText(');
      expect(body).toContain('setJsonError(null)');
    }
  });
});

describe('history regression: gộp gõ + cap + redo bị xoá khi sửa mới', () => {
  it('gõ liên tục <700ms gộp một bước, >=700ms bước mới', () => {
    let h = createBuilderHistory<number>();
    h = recordBuilderHistory(h, 1, 1_000);
    h = recordBuilderHistory(h, 2, 1_300);
    h = recordBuilderHistory(h, 3, 1_699);
    expect(h.undo).toEqual([1]);
    h = recordBuilderHistory(h, 4, 2_399);
    expect(h.undo).toEqual([1, 4]);
  });

  it('sửa mới sau undo xoá redo; cap 50 bước', () => {
    let h = createBuilderHistory<number>();
    for (let i = 0; i < 60; i += 1) {
      h = recordBuilderHistory(h, i, 1_000 + i * 1_000);
    }
    expect(h.undo).toHaveLength(50);
    expect(h.undo[0]).toBe(10);
    const undone = undoBuilderHistory(h, 999);
    expect(undone.history.redo).toEqual([999]);
    const edited = recordBuilderHistory(undone.history, 555, 999_000);
    expect(edited.redo).toEqual([]);
  });
});
