import { describe, expect, it } from 'vitest';
import {
  calendarEvents, calendarInitialView, calendarViews, eventOnDay,
  filterCards, kanbanBinding, resizeEvent, resourceLanes, shiftEvent,
  swimlaneGroups, weekDays, wipBlocksMove, wipState,
} from './kanbanCalendar';
import type { BoardRecord } from './recordBoard';

const rec = (id: string, status: string,
  data: Record<string, unknown>): BoardRecord => ({
  id, status, rowVersion: 1, data,
});

describe('kanban element logic', () => {
  it('adapter config -> recordBinding kanban', () => {
    expect(kanbanBinding({
      typeKey: 'deal', statusOrder: ['NEW', 'WON'], titleField: 'name',
      cardFields: ['amount'], sumField: 'amount',
    })).toEqual({
      view: 'kanban', typeKey: 'deal', statusOrder: ['NEW', 'WON'],
      statusLabels: undefined, titleField: 'name',
      cardFields: ['amount'], sumField: 'amount',
    });
  });

  it('WIP full/over chặn nhận thêm, cùng cột không chặn', () => {
    expect(wipState(2, 3)).toMatchObject({ full: false, over: false });
    expect(wipState(3, 3)).toMatchObject({ full: true, over: false });
    expect(wipState(4, 3)).toMatchObject({ full: true, over: true });
    expect(wipState(9, undefined).full).toBe(false);
    expect(wipState(9, 0).limit).toBeUndefined();
    const config = { wipLimits: { DOING: 2 } };
    expect(wipBlocksMove(config, 'NEW', 'DOING', 2)).toBe(true);
    expect(wipBlocksMove(config, 'NEW', 'DOING', 1)).toBe(false);
    expect(wipBlocksMove(config, 'DOING', 'DOING', 5)).toBe(false);
  });

  it('swimlane nhóm theo trường, chưa gán cuối', () => {
    const records = [
      rec('1', 'NEW', { owner: 'Lan' }),
      rec('2', 'NEW', {}),
      rec('3', 'WON', { owner: 'Minh' }),
      rec('4', 'NEW', { owner: 'Lan' }),
    ];
    expect(swimlaneGroups(records, 'owner').map((lane) => [
      lane.key, lane.records.map((item) => item.id),
    ])).toEqual([['Lan', ['1', '4']], ['Minh', ['3']], ['', ['2']]]);
    expect(swimlaneGroups(records, undefined)).toHaveLength(1);
  });

  it('tìm thẻ không phân biệt dấu', () => {
    const records = [
      rec('1', 'NEW', { name: 'Cơ hội Đà Nẵng', amount: 10 }),
      rec('2', 'WON', { name: 'Hợp đồng Hà Nội', amount: 20 }),
    ];
    expect(filterCards(records, 'da nang',
      { titleField: 'name' }).map((item) => item.id)).toEqual(['1']);
    expect(filterCards(records, '  ',
      { titleField: 'name' })).toHaveLength(2);
  });
});

describe('calendar element logic', () => {
  const config = {
    typeKey: 'booking', titleField: 'name', startField: 'startsAt',
    endField: 'endsAt', resourceField: 'room',
  };
  const records = [
    rec('1', 'NEW', {
      name: 'Họp A', startsAt: '2026-12-24T09:00',
      endsAt: '2026-12-24T10:30', room: 'P1',
    }),
    rec('2', 'NEW', { name: 'Nghỉ lễ', startsAt: '2026-12-25' }),
    rec('3', 'NEW', { name: 'Thiếu ngày', startsAt: 'không rõ' }),
    rec('4', 'NEW', {
      name: 'End sai', startsAt: '2026-12-24T11:00',
      endsAt: '2026-12-24T10:00', room: 'P2',
    }),
  ];

  it('bản ghi -> sự kiện, bỏ ngày không đọc được và end sai', () => {
    const events = calendarEvents(records, config);
    expect(events.map((event) => event.id)).toEqual(['1', '4', '2']);
    expect(events[0]).toMatchObject({
      title: 'Họp A', allDay: false, resource: 'P1',
      end: '2026-12-24T10:30',
    });
    expect(events[1].end).toBeUndefined();
    expect(events[2]).toMatchObject({ allDay: true, resource: undefined });
  });

  it('view hiệu dụng theo resourceField và khai tường minh', () => {
    expect(calendarViews(config)).toEqual(
      ['month', 'week', 'day', 'list', 'resource']);
    expect(calendarViews({ ...config, resourceField: undefined }))
      .not.toContain('resource');
    expect(calendarViews({ ...config, views: ['resource', 'week'] }))
      .toEqual(['resource', 'week']);
    expect(calendarInitialView({ ...config, view: 'resource' }))
      .toBe('resource');
    expect(calendarInitialView({
      ...config, resourceField: undefined, view: 'resource',
    })).toBe('month');
  });

  it('kéo sự kiện giữ thời lượng và dạng giá trị gốc', () => {
    const [event] = calendarEvents(records, config);
    expect(shiftEvent(event, new Date(2026, 11, 26, 13, 0), config))
      .toEqual({
        startsAt: '2026-12-26T13:00', endsAt: '2026-12-26T14:30',
      });
    const allDay = calendarEvents(records, config)[2];
    expect(shiftEvent(allDay, new Date(2026, 11, 28), config))
      .toEqual({ startsAt: '2026-12-28' });
    expect(resizeEvent(event, new Date(2026, 11, 24, 8, 0), config))
      .toBeNull();
    expect(resizeEvent(event, new Date(2026, 11, 24, 11, 0), config))
      .toEqual({ endsAt: '2026-12-24T11:00' });
  });

  it('hàng nguồn lực + tuần + sự kiện chạm ngày', () => {
    const events = calendarEvents(records, config);
    expect(resourceLanes(events).map((lane) => lane.resource))
      .toEqual(['P1', 'P2', '']);
    const days = weekDays(new Date(2026, 11, 24), 1);
    expect(days).toHaveLength(7);
    expect(days[0].getDay()).toBe(1);
    expect(eventOnDay(events[0], new Date(2026, 11, 24))).toBe(true);
    expect(eventOnDay(events[0], new Date(2026, 11, 25))).toBe(false);
    const allDay = events[2];
    expect(eventOnDay(allDay, new Date(2026, 11, 25))).toBe(true);
  });
});
