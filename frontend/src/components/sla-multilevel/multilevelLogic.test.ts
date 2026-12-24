import { describe, expect, it } from 'vitest';
import type { SlaClock } from '../../api/slaClient';
import {
  antiGamingPairs, breachedNowCount, breakdownLabel, canPause,
  canRequestOverride, canResume, clockDisplayName, clockTone,
  csatCaseClock, deadlinePassed, dedupeWarnings, designWarningLabel,
  groupClocksByLevel, hasOpenCaseClock, isOwnOverride, onTimeCell,
  displayPersonLabel, pauseReasonLabel, personNameLabel, sortClocks,
} from './multilevelLogic';

const clock = (patch: Partial<SlaClock>): SlaClock => ({
  id: 'c1', level: 'CASE', state: 'ACTIVE', ...patch,
});
const now = new Date('2026-12-22T12:00:00Z');

describe('multilevelLogic', () => {
  it('orders clocks case > stage > process > step, running first', () => {
    const sorted = sortClocks([
      clock({ id: 'step', level: 'STEP' }),
      clock({ id: 'stage-done', level: 'STAGE', state: 'COMPLETED' }),
      clock({ id: 'case', level: 'CASE' }),
      clock({ id: 'stage', level: 'STAGE', urgency: 10 }),
      clock({ id: 'process', level: 'PROCESS' }),
    ]);
    expect(sorted.map((c) => c.id)).toEqual([
      'case', 'stage', 'stage-done', 'process', 'step',
    ]);
    expect(groupClocksByLevel(sorted).map((g) => g.level))
      .toEqual(['CASE', 'STAGE', 'PROCESS', 'STEP']);
  });

  it('breaks urgency ties by nearest deadline', () => {
    const sorted = sortClocks([
      clock({ id: 'late', urgency: 50, deadlineAt: '2026-12-24T00:00:00Z' }),
      clock({ id: 'soon', urgency: 50, deadlineAt: '2026-12-23T00:00:00Z' }),
      clock({ id: 'hot', urgency: 90, deadlineAt: '2026-12-25T00:00:00Z' }),
    ]);
    expect(sorted.map((c) => c.id)).toEqual(['hot', 'soon', 'late']);
  });

  it('never shows a UUID instead of a name', () => {
    expect(clockDisplayName(clock({
      id: '9f2c-uuid', displayName: 'Thẩm định',
    }))).toBe('Thẩm định');
    expect(clockDisplayName(clock({ id: '9f2c-uuid', level: 'STAGE' })))
      .toBe('Giai đoạn');
    // displayName thô dạng step:<uuid> từ API: chỉ còn nhãn cấp.
    expect(clockDisplayName(clock({
      level: 'STEP',
      displayName: 'step:ddb2d8ab-ff2e-11f1-a15e-024286b2a110',
    }))).toBe('Bước');
    expect(clockDisplayName(clock({
      level: 'STEP',
      displayName: 'Thẩm định ddb2d8ab-ff2e-11f1-a15e-024286b2a110',
    }))).toBe('Thẩm định');
  });

  it('tones breached/deadline-passed danger, paused/goal warning', () => {
    expect(clockTone(clock({ breached: true }), now)).toBe('danger');
    expect(clockTone(clock({
      deadlineAt: '2026-12-22T11:00:00Z',
    }), now)).toBe('danger');
    expect(clockTone(clock({ state: 'PAUSED' }), now)).toBe('warning');
    expect(clockTone(clock({
      goalAt: '2026-12-22T11:00:00Z',
      deadlineAt: '2026-12-23T11:00:00Z',
    }), now)).toBe('warning');
    expect(clockTone(clock({ state: 'COMPLETED' }), now)).toBe('success');
    expect(deadlinePassed(clock({
      state: 'COMPLETED', deadlineAt: '2026-12-22T11:00:00Z',
    }), now)).toBe(false);
  });

  it('pause/resume/override availability follows clock state', () => {
    expect(canPause(clock({}))).toBe(true);
    expect(canResume(clock({}))).toBe(false);
    expect(canResume(clock({ state: 'PAUSED' }))).toBe(true);
    expect(canPause(clock({ state: 'COMPLETED' }))).toBe(false);
    expect(canRequestOverride(clock({}))).toBe(true);
    expect(canRequestOverride(clock({
      pendingOverride: { id: 'o1' },
    }))).toBe(false);
  });

  it('breakdown explains urgency without raw codes', () => {
    expect(breakdownLabel([
      { code: 'DUE_PROXIMITY', points: 10 },
      { code: 'COMPLETION_OVERDUE', points: 40 },
      { code: 'SOMETHING_NEW', points: 5 },
    ])).toBe('Quá hạn hoàn thành +40 · Sắp đến hạn +10 · Yếu tố khác +5');
    expect(breakdownLabel([])).toBeNull();
    expect(breakdownLabel(undefined)).toBeNull();
  });

  it('pause reasons are a closed, labelled set', () => {
    expect(pauseReasonLabel('WAITING_CUSTOMER_INFO')).toBe('Chờ khách bổ sung');
    expect(pauseReasonLabel('WHATEVER')).toBe('Yếu tố khác');
  });

  it('anti-gaming pairs always pair on-time with counterweights', () => {
    const pairs = antiGamingPairs({
      onTimePercent: 92.34, reopenRatePercent: 8,
      pauseRatePercent: 15, customerPerceivedMinutes: 150,
      nudgeCount: 3,
    });
    expect(pairs.map((p) => p.key)).toEqual([
      'onTime', 'reopen', 'pause', 'customerTime', 'nudges',
    ]);
    expect(pairs[0].label).toContain('lượt đã xong');
    expect(pairs[0].value).toBe('92.3%');
    expect(pairs[3].value).toContain('2 giờ');
    expect(antiGamingPairs({})[0].value).toBe('—');
  });
});

describe('multilevelLogic QA3/TR-SLA fix round', () => {
  it('CSAT only on a closed case clock', () => {
    const running = [clock({ id: 'case', state: 'RUNNING' })];
    expect(csatCaseClock(running)).toBeNull();
    expect(hasOpenCaseClock(running)).toBe(true);
    const closed = [clock({ id: 'case', state: 'COMPLETED' })];
    expect(csatCaseClock(closed)?.id).toBe('case');
    expect(hasOpenCaseClock(closed)).toBe(false);
  });

  it('own override is recognised so approve buttons can hide', () => {
    expect(isOwnOverride({ id: 'o1', requestedBy: 'olivia' }, 'olivia'))
      .toBe(true);
    expect(isOwnOverride({ id: 'o1', requestedBy: 'manager1' }, 'olivia'))
      .toBe(false);
    expect(isOwnOverride({ id: 'o1' }, 'olivia')).toBe(false);
    expect(isOwnOverride(null, 'olivia')).toBe(false);
  });

  it('recipient ids are hidden, person names shown', () => {
    expect(personNameLabel('olivia')).toBeNull();
    expect(personNameLabel('user-123')).toBeNull();
    expect(personNameLabel('a@b.example')).toBeNull();
    expect(personNameLabel('Nguyễn Văn A')).toBe('Nguyễn Văn A');
    expect(personNameLabel(null)).toBeNull();
  });

  it('display name wins; dotted username is humanized, codes hidden', () => {
    expect(displayPersonLabel('Lan Phạm', 'lan.pham')).toBe('Lan Phạm');
    expect(displayPersonLabel(null, 'lan.pham')).toBe('Lan Pham');
    expect(displayPersonLabel('minh_tran', null)).toBe('Minh Tran');
    expect(displayPersonLabel(null, 'olivia')).toBeNull();
    expect(displayPersonLabel(null, 'user-123')).toBeNull();
  });

  it('on-time cell states completed denominator, never 0% running', () => {
    expect(onTimeCell({
      level: 'CASE', total: 2, completed: 1, onTime: 1,
      breached: 1, onTimePercent: 100,
    })).toBe('1/1 lượt đã xong (100%)');
    expect(onTimeCell({
      level: 'PROCESS', total: 1, completed: 0, onTime: 0,
      breached: 0, onTimePercent: null,
    })).toBe('Chưa có lượt đã xong');
  });

  it('breached-now counts open clocks past deadline only', () => {
    const clocks = [
      clock({ id: 'a', deadlineAt: '2026-12-22T11:00:00Z' }),
      clock({ id: 'b', level: 'STAGE', breached: true }),
      clock({ id: 'c', state: 'COMPLETED', breached: true }),
      clock({ id: 'd', deadlineAt: '2026-12-23T11:00:00Z' }),
    ];
    expect(breachedNowCount(clocks, undefined, now)).toBe(2);
    expect(breachedNowCount(clocks, 'STAGE', now)).toBe(1);
  });

  it('anti-gaming shows denominator and currently breached', () => {
    const pairs = antiGamingPairs({
      onTimePercent: 100, completedRuns: 1, reopenRatePercent: 0,
    }, 3);
    expect(pairs[0].value).toBe('1/1 lượt đã xong (100%)');
    expect(pairs.find((x) => x.key === 'breachedNow')?.value).toBe('3');
    expect(antiGamingPairs({
      onTimePercent: null, completedRuns: 0,
    })[0].value).toBe('Chưa có lượt đã xong');
  });

  it('design warnings are translated, deduped, no negative budget', () => {
    const warning = {
      code: 'STAGE_EXCEEDS_CASE_REMAINING',
      displayName: 'Thẩm định',
      message: 'Stage deadline 90m exceeds the remaining case budget -65m',
    };
    expect(designWarningLabel(warning)).toBe(
      'Hạn giai đoạn 90 phút; hồ sơ đã quá ngân sách còn lại.');
    expect(dedupeWarnings([warning, { ...warning }])).toHaveLength(1);
    expect(designWarningLabel({
      code: 'SOMETHING_NEW', message: 'Raw server sentence',
    })).toBe('Cấu hình SLA cần xem lại.');
  });
});
