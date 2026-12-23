import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

// Regression F6 form-builder (2026-12-23): scroll cue palette/thuộc
// tính nằm dưới fold, chrome builder tràn ngang mobile 390,
// breadcrumb thành phần bị cắt không title. Khóa pattern ở mức
// source như canvasOverflow.test; đo DOM thật bằng harness Chromium
// 1440/390 khi sửa (chip trong viewport, right<=390, ellipsis+title).
const builder = readFileSync(new URL('./FormBuilder.tsx', import.meta.url),
  'utf8');

describe('form builder F6: scroll cue / chrome mobile / breadcrumb', () => {
  it('palette + thuộc tính bounded theo viewport, chip/fade thấy được', () => {
    expect(builder).toContain('className="form-builder-root"');
    expect(builder).toContain(
      '.form-builder-root .builder-layout>.scroll-cue-wrap{\n'
      + '  max-height:max(240px,calc(100dvh - 176px))}');
    expect(builder).toContain(
      '.form-builder-root .builder-layout>.scroll-cue-wrap>.scroll-cue{\n'
      + '  flex:1 1 auto;min-height:0;max-height:none}');
    // Fade không phủ chip cuộn ở đáy wrap.
    expect(builder).toContain('has-more::after{\n  bottom:36px}');
    // Mobile giữ cap riêng palette/thuộc tính.
    expect(builder).toContain('max-height:40dvh');
    expect(builder).toContain('max-height:70dvh');
  });

  it('chrome builder mobile 390: tools wrap trong khung, ẩn separator', () => {
    expect(builder).toContain('@media (max-width:640px){');
    expect(builder).toContain(
      '.form-builder-root .builder-topbar-tools{\n'
      + '    flex:1 1 100%;min-width:0;gap:4px}');
    expect(builder).toContain(
      '.form-builder-root .builder-topbar-sep{display:none}');
    expect(builder).toContain(
      '.form-builder-root .builder-topbar .builder-deploy{\n'
      + '    order:1;flex:1 1 100%}');
  });

  it('breadcrumb cắt bằng ellipsis, nhãn đầy đủ ở title', () => {
    expect(builder).toContain('className="builder-crumb-seg"');
    expect(builder).toContain('className="builder-crumb-label"');
    expect(builder).toContain('title={crumbLabel}');
    expect(builder).toContain(
      '.form-builder-root .builder-crumb-label{\n'
      + '  min-width:0;overflow:hidden;text-overflow:ellipsis;'
      + 'white-space:nowrap}');
    expect(builder).toContain('flex-wrap:nowrap;min-width:0;max-width:100%');
  });
});
