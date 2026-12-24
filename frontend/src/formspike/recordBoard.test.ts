import { describe, expect, it } from 'vitest';
import {
  adjacentMove, columnSum, groupByStatus, kanbanStatuses,
  mergeTimeline, recordTitle, transitionToStatus,
  type BoardRecord, type BoardTransition,
} from './recordBoard';

const transitions: BoardTransition[] = [
  { name: 'qualify', fromStatuses: ['NEW'], toStatus: 'QUALIFIED' },
  { name: 'propose', fromStatuses: ['QUALIFIED'], toStatus: 'PROPOSAL' },
  { name: 'win', fromStatuses: ['NEW', 'QUALIFIED', 'PROPOSAL'],
    toStatus: 'WON' },
  { name: 'lose', fromStatuses: ['NEW', 'QUALIFIED', 'PROPOSAL'],
    toStatus: 'LOST' },
  { name: 'reopen', fromStatuses: ['WON', 'LOST'], toStatus: 'PROPOSAL' },
];
const rec = (id: string, status: string,
  data: Record<string, unknown> = {}): BoardRecord =>
  ({ id, status, rowVersion: 1, data });

describe('kanban pipeline', () => {
  it('cột theo initialStatus + transitions, trạng thái lạ xếp cuối', () => {
    expect(kanbanStatuses({}, 'NEW', transitions,
      [rec('1', 'NEW'), rec('2', 'ARCHIVED')]))
      .toEqual(['NEW', 'QUALIFIED', 'PROPOSAL', 'WON', 'LOST', 'ARCHIVED']);
    expect(kanbanStatuses(
      { statusOrder: ['NEW', 'WON'] }, 'NEW', transitions, []))
      .toEqual(['NEW', 'WON']);
  });

  it('chuyển cột chỉ qua transition đã khai', () => {
    expect(transitionToStatus(transitions, 'NEW', 'QUALIFIED')?.name)
      .toBe('qualify');
    expect(transitionToStatus(transitions, 'NEW', 'WON')?.name).toBe('win');
    expect(transitionToStatus(transitions, 'NEW', 'PROPOSAL'))
      .toBeUndefined();
    expect(transitionToStatus(transitions, 'NEW', 'NEW')).toBeUndefined();
    expect(transitionToStatus(transitions, 'WON', 'NEW')).toBeUndefined();
  });

  it('nút kề bỏ qua cột không có transition, dừng ở cột chuyển được', () => {
    const statuses = kanbanStatuses({}, 'NEW', transitions, []);
    expect(adjacentMove(statuses, transitions, rec('1', 'NEW'), 1)?.status)
      .toBe('QUALIFIED');
    expect(adjacentMove(statuses, transitions, rec('1', 'NEW'), -1))
      .toBeUndefined();
    // WON -> cột trước PROPOSAL có reopen; WON -> sau LOST không có.
    expect(adjacentMove(statuses, transitions, rec('1', 'WON'), -1)
      ?.transition.name).toBe('reopen');
    expect(adjacentMove(statuses, transitions, rec('1', 'WON'), 1))
      .toBeUndefined();
  });

  it('gom cột + tổng cột bỏ giá trị không phải số', () => {
    const records = [
      rec('1', 'NEW', { amount: '1500' }),
      rec('2', 'NEW', { amount: 500 }),
      rec('3', 'WON', { amount: 'x' }),
    ];
    const groups = groupByStatus(['NEW', 'WON'], records);
    expect(groups.get('NEW')).toHaveLength(2);
    expect(columnSum(groups.get('NEW')!, 'amount')).toBe(2000);
    expect(columnSum(groups.get('WON')!, 'amount')).toBeUndefined();
    expect(columnSum(records, undefined)).toBeUndefined();
  });

  it('tiêu đề thẻ không hiện id', () => {
    expect(recordTitle(rec('uuid-1', 'NEW', { name: ' An Phát ' }), undefined))
      .toBe('An Phát');
    expect(recordTitle(rec('uuid-1', 'NEW', { subject: 'Gọi điện' }), 'name'))
      .toBe('Gọi điện');
    expect(recordTitle(rec('uuid-1', 'NEW', {}), undefined)).toBe('—');
  });
});

describe('timeline hợp nhất', () => {
  it('gộp hoạt động + cơ hội, mới nhất trước, tôn trọng limit', () => {
    const activity = {
      typeKey: 'crm_activity', referenceField: 'customer',
      titleField: 'subject', dateField: 'dueOn',
    };
    const opportunity = {
      typeKey: 'crm_opportunity', referenceField: 'customer',
    };
    const items = mergeTimeline([
      { source: activity, records: [
        { ...rec('a1', 'OPEN', { dueOn: '2026-12-20' }),
          updatedAt: '2026-12-24T00:00:00Z' },
        { ...rec('a2', 'DONE', {}), updatedAt: '2026-12-23T00:00:00Z' },
      ] },
      { source: opportunity, records: [
        { ...rec('o1', 'NEW'), updatedAt: '2026-12-22T00:00:00Z' },
      ] },
    ], 2);
    expect(items.map((item) => item.record.id)).toEqual(['a2', 'o1']);
    expect(items[0].at).toBe('2026-12-23T00:00:00Z');
  });
});
