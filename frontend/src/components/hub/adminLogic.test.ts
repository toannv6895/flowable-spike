import { describe, expect, it } from 'vitest';
import { hubItems } from './api';
import {
  canSeeSecurityPanel, canWriteSecurityPanel,
  hubApiPending, migrationTargets, visibleHubSections,
} from './logic';

// Hub admin 2026-12-24: section Quản trị, API chờ, migration target.

describe('hub admin', () => {
  it('section security: operator/grant thấy, reader ẩn', () => {
    expect(visibleHubSections('access-hub')).toContain('security');
    expect(visibleHubSections('admin')).toContain('security');
    expect(visibleHubSections('hub:secret:read')).toContain('security');
    expect(visibleHubSections('hub:oauth:write')).toContain('security');
    expect(visibleHubSections('access-hub-readonly'))
      .not.toContain('security');
    expect(visibleHubSections('hub:job:read'))
      .not.toContain('security');
    // Fine-grained chỉ thấy panel của mình; read không ghi.
    expect(canSeeSecurityPanel('hub:secret:read', 'secret')).toBe(true);
    expect(canSeeSecurityPanel('hub:secret:read', 'oauth')).toBe(false);
    expect(canWriteSecurityPanel('hub:secret:read', 'secret'))
      .toBe(false);
    expect(canWriteSecurityPanel('hub:oauth:write', 'oauth')).toBe(true);
    expect(canSeeSecurityPanel('access-hub-readonly', 'secret'))
      .toBe(false);
    // Reader vẫn thấy các section đọc thường.
    expect(visibleHubSections('access-hub-readonly'))
      .toContain('instances');
  });

  it('hubApiPending chỉ 404/503', () => {
    expect(hubApiPending({ status: 404 })).toBe(true);
    expect(hubApiPending({ status: 503 })).toBe(true);
    expect(hubApiPending({ status: 403 })).toBe(false);
    expect(hubApiPending(new Error('x'))).toBe(false);
    expect(hubApiPending(null)).toBe(false);
  });

  it('hubItems chịu {items} và mảng trần', () => {
    expect(hubItems({ items: [1, 2], total: 2 })).toEqual([1, 2]);
    expect(hubItems([3])).toEqual([3]);
    expect(hubItems({})).toEqual([]);
    expect(hubItems(null)).toEqual([]);
  });

  it('migrationTargets: cùng key/engine, khác bản hiện tại, mới trước', () => {
    const deployments = [
      {
        engine: 'bpmn',
        definitions: [
          { id: 'loan:1:a', key: 'loan', name: 'Vay', version: 1 },
          { id: 'loan:3:c', key: 'loan', name: 'Vay', version: 3 },
          { id: 'loan:2:b', key: 'loan', name: 'Vay', version: 2 },
          { id: 'other:1:x', key: 'other', version: 1 },
        ],
      },
      {
        engine: 'cmmn',
        definitions: [
          { id: 'loan:9:z', key: 'loan', version: 9 },
        ],
      },
    ];
    const targets = migrationTargets(deployments, {
      type: 'process', definitionId: 'loan:1:a',
      definitionKey: 'loan',
    });
    expect(targets.map((t) => t.version)).toEqual([3, 2]);
    expect(migrationTargets(deployments, {
      type: 'case', definitionId: 'loan:9:z', definitionKey: 'loan',
    })).toEqual([]);
  });

});
