import { describe, expect, it } from 'vitest';
import { gridContainerStyle, gridScrollStyle } from './gridContainer';

describe('gridContainerStyle (R123 dock/height designer)', () => {
  it('mặc định không ép chiều cao', () => {
    const style = gridContainerStyle(undefined);
    expect(style.height).toBeUndefined();
    expect(gridScrollStyle(undefined).maxHeight).toContain('560px');
  });
  it('height cố định px', () => {
    expect(gridContainerStyle({ heightMode: 'fixed', heightPx: 420 }).height)
      .toBe(420);
    expect(gridScrollStyle({ heightMode: 'fixed', heightPx: 420 }).flex)
      .toBe('1 1 auto');
  });
  it('height % form/page, clamp 5..100', () => {
    expect(gridContainerStyle({ heightMode: 'percent', heightPercent: 60 }).height)
      .toBe('60dvh');
    expect(gridContainerStyle({ heightMode: 'percent', heightPercent: 140 }).height)
      .toBe('100dvh');
  });
  it('dock fill chiếm toàn bộ phần còn lại', () => {
    const style = gridContainerStyle({ dock: 'fill' });
    expect(style.flex).toBe('1 1 auto');
    expect(style.height).toBe('100dvh');
    expect(style.width).toBe('100%');
  });
  it('dock top/bottom neo trên/dưới, width 100%', () => {
    expect(gridContainerStyle({ dock: 'top', heightMode: 'percent', heightPercent: 40 }))
      .toMatchObject({ width: '100%', height: '40dvh', marginBottom: 'auto' });
    expect(gridContainerStyle({ dock: 'bottom', heightMode: 'fixed', heightPx: 300 }))
      .toMatchObject({ width: '100%', height: 300, marginTop: 'auto' });
  });
  it('dock left/right theo % chiều rộng, cao 100%', () => {
    expect(gridContainerStyle({ dock: 'left', widthPercent: 35 }))
      .toMatchObject({ width: '35%', height: '100dvh', marginRight: 'auto' });
    expect(gridContainerStyle({ dock: 'right', widthPx: 480 }))
      .toMatchObject({ width: 480, height: '100dvh', marginLeft: 'auto' });
  });
});
