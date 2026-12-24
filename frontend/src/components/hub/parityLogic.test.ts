import { describe, expect, it } from 'vitest';
import {
  canWriteTenantVariables, displayName, healthTone, isTenantVarKey,
  isUnavailable, parseMockVariables, visiblePanels,
} from './parityLogic';
import { visibleHubSections } from './logic';

describe('hub parity logic', () => {
  it('tenant variable key theo hợp đồng', () => {
    expect(isTenantVarKey('sla.limit')).toBe(true);
    expect(isTenantVarKey('../x')).toBe(false);
    expect(isTenantVarKey('1abc')).toBe(false);
    expect(isTenantVarKey('a'.repeat(101))).toBe(false);
  });
  it('custom role chỉ thấy panel được cấp (P7)', () => {
    expect(visiblePanels('hub:panel:decisions:read'))
      .toEqual(['decisions']);
    expect(visibleHubSections('hub:panel:decisions:read'))
      .toEqual(['panels']);
    expect(visibleHubSections('hub:tenant-variable:read'))
      .toEqual(['tenant-variables']);
  });
  it('reader không ghi biến tổ chức, operator ghi được', () => {
    expect(canWriteTenantVariables('access-hub-readonly')).toBe(false);
    expect(canWriteTenantVariables('access-hub')).toBe(true);
    expect(canWriteTenantVariables('hub:tenant-variable:read'))
      .toBe(false);
  });
  it('degrade + không raw UUID + mock JSON', () => {
    expect(isUnavailable({ status: 404 })).toBe(true);
    expect(isUnavailable({ status: 500 })).toBe(false);
    expect(displayName('123e4567-e89b-12d3-a456-426614174000'))
      .toBe('—');
    expect(displayName('Hồ sơ A')).toBe('Hồ sơ A');
    expect(parseMockVariables('{"a":1}')).toEqual({ a: 1 });
    expect(parseMockVariables('[1]')).toBeNull();
    expect(parseMockVariables('')).toEqual({});
    expect(healthTone('UP')).toBe('ok');
    expect(healthTone(undefined)).toBe('unknown');
  });
});
