import { describe, expect, it } from 'vitest';
import {
  PLUGIN_CATALOG, buildPluginSrcdoc, filterDataByPermissions,
  findPlugin, instantiatePlugin, upgradePluginInstance,
  validatePluginManifest,
} from './plugins';

describe('R51 plugin code prototype', () => {
  it('catalog Làm sẵn manifest hợp lệ, có plugin mẫu + plugin lỗi', () => {
    expect(PLUGIN_CATALOG.map((p) => p.id)).toEqual([
      'record-summary', 'broken-sample',
    ]);
    for (const plugin of PLUGIN_CATALOG) {
      expect(validatePluginManifest(plugin)).toEqual([]);
      expect(plugin.category).toBe('prebuilt');
    }
    const record = findPlugin('record-summary')!;
    expect(record.propsSchema.map((p) => p.type)).toEqual([
      'text', 'number', 'boolean', 'select',
    ]);
    expect(record.events.map((e) => e.type)).toEqual(['approve']);
    expect(record.dataPermissions).toEqual(['record.summary']);
  });

  it('validate bắt manifest sai: id, version, select thiếu options', () => {
    const errors = validatePluginManifest({
      id: 'Bad Id', version: 0, name: { vi: '', en: '' },
      propsSchema: [{ key: 'x', label: { vi: 'X', en: 'X' },
        type: 'select', default: 'a' }],
      events: [], dataPermissions: ['Bad Permission'],
      sampleData: {}, code: '',
    });
    expect(errors.length).toBeGreaterThanOrEqual(5);
  });

  it('data chỉ cấp theo quyền khai báo, secret bị lọc', () => {
    const record = findPlugin('record-summary')!;
    const filtered = filterDataByPermissions(
      record.sampleData, record.dataPermissions);
    expect(Object.keys(filtered)).toEqual(['record']);
    expect(JSON.stringify(filtered)).not.toContain('secret');
  });

  it('srcdoc có SDK onModel/emit/ready và bọc lỗi', () => {
    const srcdoc = buildPluginSrcdoc(findPlugin('record-summary')!);
    expect(srcdoc).toContain('PluginSDK');
    expect(srcdoc).toContain('plugin:model');
    expect(srcdoc).toContain('plugin:event');
    expect(srcdoc).toContain('plugin:error');
    expect(srcdoc).not.toContain('allow-same-origin');
  });

  it('instantiate pin pluginId+version+props mặc định, id không trùng', () => {
    const record = findPlugin('record-summary')!;
    const first = instantiatePlugin(record, []);
    const second = instantiatePlugin(record, [first]);
    expect(first.type).toBe('panel');
    expect(first.customBlock).toBe(true);
    expect(first.pluginRef).toEqual({
      pluginId: 'record-summary', version: 1,
      props: { title: 'Hồ sơ tóm tắt', maxRows: 4,
        showBadge: true, badgeText: 'Ưu tiên' },
    });
    expect(second.id).not.toBe(first.id);
  });

  it('nâng version tường minh giữ props đã đặt', () => {
    const record = findPlugin('record-summary')!;
    const instance = instantiatePlugin(record, []);
    instance.pluginRef!.props!.title = 'Hồ sơ của tôi';
    const upgraded = upgradePluginInstance(instance, record);
    expect(upgraded.pluginRef?.version).toBe(2);
    expect(upgraded.pluginRef?.props?.title).toBe('Hồ sơ của tôi');
    expect(instance.pluginRef?.version).toBe(1);
  });
});
