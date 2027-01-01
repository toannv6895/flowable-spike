import { describe, expect, it } from 'vitest';
import { mountPageInConfig } from '../components/workspaceapp/logic';
import type { WorkspaceAppConfig } from '../components/workspaceapp/api';

const config = {
  appKey: 'erp', appName: 'ERP', workspaceKey: 'ws', tenantId: 't',
  enabled: true, urlSegment: 'erp', icon: 'layout', theme: 'default',
  layout: {} as never, order: 1, usersAccess: [], groupsAccess: [],
  version: 3,
  pages: [{
    pageKey: 'homePage', urlSegment: 'home-page', label: 'Home',
    order: 10, accessPermissions: [],
  }],
} as WorkspaceAppConfig;

describe('L04 deploy -> mount menu', () => {
  it('gắn page mới vào cuối menu với urlSegment slug', () => {
    const result = mountPageInConfig(config, 'salesOrders', 'Đơn hàng');
    expect(result.added).toBe(true);
    expect(result.pageUrl).toBe('sales-orders');
    expect(result.config.pages).toHaveLength(2);
    expect(result.config.pages[1]).toMatchObject({
      pageKey: 'salesOrders', order: 20, hidden: false,
    });
    expect(config.pages).toHaveLength(1); // không mutate bản gốc
  });
  it('gắn lại là idempotent, không nhân đôi mục menu', () => {
    const once = mountPageInConfig(config, 'salesOrders', 'Đơn hàng');
    const twice = mountPageInConfig(once.config, 'salesOrders', 'Đơn hàng');
    expect(twice.added).toBe(false);
    expect(twice.config.pages).toHaveLength(2);
    expect(twice.pageUrl).toBe('sales-orders');
  });
  it('urlSegment trùng page khác thì thêm hậu tố duy nhất', () => {
    const result = mountPageInConfig(config, 'home-page', 'Trang chủ 2');
    expect(result.pageUrl).toBe('home-page-2');
  });
});
