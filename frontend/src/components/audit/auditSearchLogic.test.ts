import { describe, expect, it } from 'vitest';
import {
  actorLabel, auditQueryParams, dayLabel, indexDot, maskUuids,
  resourceLabel, topBuckets,
} from './auditSearchLogic';

const UUID = '550e8400-e29b-41d4-a716-446655440000';

describe('auditQueryParams', () => {
  it('gửi filter + range, không gửi tenant', () => {
    const now = new Date('2026-12-19T12:00:00Z');
    const params = auditQueryParams({
      q: ' loan ', category: 'HUB', action: 'rebuild', actor: 'admin',
      outcome: 'SUCCESS', range: '7d',
    }, 50, now);
    expect(params.get('q')).toBe('loan');
    expect(params.get('category')).toBe('HUB');
    expect(params.get('from')).toBe('2026-12-12T12:00:00.000Z');
    expect(params.get('to')).toBe('2026-12-19T12:00:00.000Z');
    expect(params.get('offset')).toBe('50');
    expect(params.has('tenant')).toBe(false);
    expect(params.has('tenantId')).toBe(false);
  });

  it('range all không gửi from/to, filter rỗng bị bỏ', () => {
    const params = auditQueryParams(
      { q: '', action: ' ', actor: '', range: 'all' }, 0);
    expect(params.has('from')).toBe(false);
    expect(params.has('q')).toBe(false);
    expect(params.has('action')).toBe(false);
  });
});

describe('nhãn không lộ UUID thô', () => {
  it('resource/actor UUID bị ẩn', () => {
    expect(resourceLabel({ resourceType: 'case', resourceId: UUID }))
      .toBe('case');
    expect(resourceLabel({ resourceType: 'case', resourceId: 'LN-1024' }))
      .toBe('case: LN-1024');
    expect(actorLabel({ actorId: UUID, actorType: 'user' })).toBe('user');
    expect(maskUuids(`case ${UUID} done`)).toBe('case … done');
  });
});

describe('bucket + index dot', () => {
  it('dayLabel nhận epoch ms và yyyy-MM-dd', () => {
    expect(dayLabel('2026-12-19')).toBe('19/12');
    expect(dayLabel(String(new Date(2026, 11, 19).getTime())))
      .toBe('19/12');
  });

  it('topBuckets xếp giảm dần', () => {
    expect(topBuckets(
      [{ key: 'a', count: 1 }, { key: 'b', count: 9 }], 1)[0].key)
      .toBe('b');
  });

  it('indexDot theo enabled/reachable/failed', () => {
    expect(indexDot(null)).toBe('unknown');
    expect(indexDot({ enabled: false, reachable: false })).toBe('off');
    expect(indexDot({ enabled: true, reachable: false })).toBe('warn');
    expect(indexDot({
      enabled: true, reachable: true,
      outbox: { pending: 0, sending: 0, failed: 2 },
    })).toBe('warn');
    expect(indexDot({ enabled: true, reachable: true })).toBe('ok');
  });
});
