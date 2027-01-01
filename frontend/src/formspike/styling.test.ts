import { describe, expect, it } from 'vitest';
import {
  antdButtonProps, componentClassName, componentCssStyle, mockButtonClass,
  supportsStyle,
} from './styling';
import { normalizeUnifiedPageDefinition } from './normalize';

describe('component styling', () => {
  it('maps variant/size to antd button props, default stays white', () => {
    expect(antdButtonProps({})).toEqual({ type: 'default', size: 'middle' });
    expect(antdButtonProps({ variant: 'primary', size: 'large' }))
      .toEqual({ type: 'primary', size: 'large' });
    expect(antdButtonProps({ variant: 'danger' }))
      .toEqual({ type: 'primary', danger: true, size: 'middle' });
    expect(antdButtonProps({ variant: 'dashed', size: 'small' }))
      .toEqual({ type: 'dashed', size: 'small' });
  });

  it('canvas mock class matches runtime variant (no fake blue)', () => {
    expect(mockButtonClass({})).toContain('mock-button-default');
    expect(mockButtonClass({ variant: 'primary' }))
      .toContain('mock-button-primary');
    expect(mockButtonClass({ variant: 'danger', size: 'large' }))
      .toContain('mock-button-danger');
    expect(mockButtonClass({ variant: 'danger', size: 'large' }))
      .toContain('mock-button-large');
  });

  it('sanitizes style: hex only, bounded border, preset class only', () => {
    expect(componentCssStyle({
      background: '#1677ff', borderColor: '#0958d9', textColor: '#fff',
      borderWidth: 2, borderRadius: 12, align: 'center',
    })).toEqual({
      background: '#1677ff', color: '#fff', borderStyle: 'solid',
      borderWidth: 2, borderColor: '#0958d9', borderRadius: 12,
      textAlign: 'center',
    });
    expect(componentCssStyle({
      background: 'red; background:url(x)' as never,
      borderWidth: 99, borderRadius: -5,
    })).toEqual({ borderStyle: 'solid', borderWidth: 8, borderRadius: 0 });
    expect(componentClassName({ style: { styleClass: 'highlight' } }, 'x'))
      .toBe('x flw-style-highlight');
    expect(componentClassName(
      { style: { styleClass: 'evil' as never } }, 'x')).toBe('x');
  });

  it('supports style on buttons/containers/display, not plain inputs', () => {
    expect(supportsStyle('createInstanceButton')).toBe(true);
    expect(supportsStyle('panel')).toBe(true);
    expect(supportsStyle('datatable')).toBe(true);
    expect(supportsStyle('text')).toBe(true); // R57 style depth
    const deep = componentCssStyle({ fontSize: 99, fontWeight: 600,
      paddingTop: 8, paddingLeft: 12, marginBottom: 16, opacity: 2,
      shadow: 'md' });
    expect(deep.fontSize).toBe(32);
    expect(deep.paddingLeft).toBe(12);
    expect(deep.opacity).toBe(1);
    expect(deep.boxShadow).toContain('20px');
  });

  it('normalize keeps variant/style on unified page components', () => {
    const page = normalizeUnifiedPageDefinition({
      key: 'p', modelType: 'page', schemaVersion: 2, name: 'P',
      components: [{
        id: 'b1', type: 'createInstanceButton', label: 'Create',
        variant: 'primary', size: 'large',
        style: { background: '#1677ff', styleClass: 'rounded' },
      }],
    }, 'p');
    expect(page?.components[0].variant).toBe('primary');
    expect(page?.components[0].style?.background).toBe('#1677ff');
  });
});
