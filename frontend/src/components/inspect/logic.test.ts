import { describe, expect, it } from 'vitest';
import { canAccessInspect, formatValue, layoutDiagram, parseVariableValue } from './logic';

describe('inspect logic', () => {
  it('gate access-inspect/access-design/admin', () => {
    expect(canAccessInspect('access-inspect')).toBe(true);
    expect(canAccessInspect('access-design,approvers')).toBe(true);
    expect(canAccessInspect('admin')).toBe(true);
    expect(canAccessInspect('access-forms,approvers')).toBe(false);
    expect(canAccessInspect('')).toBe(false);
  });

  it('parse variable value as JSON when possible', () => {
    expect(parseVariableValue('42')).toBe(42);
    expect(parseVariableValue('true')).toBe(true);
    expect(parseVariableValue('"x"')).toBe('x');
    expect(parseVariableValue('hello')).toBe('hello');
  });

  it('format value', () => {
    expect(formatValue(null)).toBe('—');
    expect(formatValue('a')).toBe('a');
    expect(formatValue({ a: 1 })).toBe('{"a":1}');
  });

  it('layout uses DI and normalises origin', () => {
    const { placed, width } = layoutDiagram([
      { id: 'a', name: 'A', elementType: 'UserTask', state: 'current', x: 100, y: 50, width: 120, height: 60 },
      { id: 'b', name: 'B', elementType: 'EndEvent', state: 'pending', x: 300, y: 50, width: 40, height: 40 },
    ]);
    expect(placed[0].px).toBe(8);
    expect(placed[1].px).toBe(208);
    expect(width).toBeGreaterThan(248);
  });

  it('layout falls back to grid without DI', () => {
    const { placed } = layoutDiagram([
      { id: 'a', name: 'A', elementType: 'Stage', state: 'current' },
      { id: 'b', name: 'B', elementType: 'HumanTask', state: 'pending' },
    ]);
    expect(placed[1].px).toBeGreaterThan(placed[0].px);
  });
});
