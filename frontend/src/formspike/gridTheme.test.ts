import { describe, expect, it } from 'vitest';
import {
  gridHeaderIcons, gridLineBorders, resolveGridTheme,
  resolveHeaderIconMode,
} from './gridTheme';

describe('gridTheme R130', () => {
  it('preset Syncfusion Material/Fluent và DevExpress khác nhau rõ', () => {
    const material = resolveGridTheme({ theme: 'syncfusionMaterial' });
    const fluent = resolveGridTheme({ theme: 'syncfusionFluent' });
    const dx = resolveGridTheme({ theme: 'devexpress' });
    expect(material.accentColor).toBe('#e3165b');
    expect(fluent.accentColor).toBe('#0f6cbd');
    expect(dx.selectedRowColor).toBe('#0072c6');
    expect(dx.selectedRowTextColor).toBe('#ffffff');
    expect(material.borderRadius).not.toBe(dx.borderRadius);
  });
  it('màu designer ghi đè preset, hex hỏng rơi về preset', () => {
    const theme = resolveGridTheme({
      theme: 'devexpress', selectedRowColor: '#9d174d',
      headerBackgroundColor: 'red;}</style><script>',
    });
    expect(theme.selectedRowColor).toBe('#9d174d');
    expect(theme.headerBackgroundColor).toBe('#f2f2f2');
  });
  it('không cấu hình = default teal hiện hành, số bị clamp', () => {
    const theme = resolveGridTheme({ borderRadius: 99, cellFontSize: 2 });
    expect(theme.preset).toBe('default');
    expect(theme.accentColor).toBe('#0f766e');
    expect(theme.borderRadius).toBe(16);
    expect(theme.cellFontSize).toBe(12);
    expect(theme.headerFontSize).toBe(14);
  });
  it('R136 gridLines mặc định both, designer chọn được, giá trị hỏng về both', () => {
    expect(resolveGridTheme(undefined).gridLines).toBe('both');
    expect(resolveGridTheme({ theme: 'syncfusionMaterial' }).gridLines)
      .toBe('both');
    expect(resolveGridTheme({ gridLines: 'horizontal' }).gridLines)
      .toBe('horizontal');
    expect(resolveGridTheme({ gridLines: 'none' }).gridLines).toBe('none');
    expect(resolveGridTheme({
      gridLines: 'bogus' as never }).gridLines).toBe('both');
    expect(gridLineBorders('both', '#c9d4da')).toEqual({
      borderRight: '1px solid #c9d4da',
      borderBottom: '1px solid #c9d4da' });
    expect(gridLineBorders('horizontal', '#c9d4da').borderRight)
      .toBe('none');
    expect(gridLineBorders('vertical', '#c9d4da').borderBottom)
      .toBe('none');
    expect(gridLineBorders('none', '#c9d4da')).toEqual({
      borderRight: 'none', borderBottom: 'none' });
  });
  it('R137 headerIconMode mặc định menu không trùng phễu/⋮', () => {
    expect(resolveGridTheme(undefined).headerIconMode).toBe('menu');
    expect(resolveHeaderIconMode(undefined)).toBe('menu');
    expect(resolveHeaderIconMode('bogus' as never)).toBe('menu');
    expect(gridHeaderIcons('menu'))
      .toEqual({ filter: false, menu: true, sort: false });
    expect(gridHeaderIcons('filterOnly'))
      .toEqual({ filter: true, menu: false, sort: false });
    expect(gridHeaderIcons('sortOnly'))
      .toEqual({ filter: false, menu: false, sort: true });
    expect(gridHeaderIcons('both'))
      .toEqual({ filter: true, menu: true, sort: false });
    expect(gridHeaderIcons('none'))
      .toEqual({ filter: false, menu: false, sort: false });
    expect(resolveGridTheme({ headerIconMode: 'sortOnly' })
      .headerIconMode).toBe('sortOnly');
  });
});
