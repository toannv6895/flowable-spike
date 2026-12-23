import { describe, expect, it } from 'vitest';
import type { Holiday } from '../../api/types';
import {
  definitionLabel, formatViDateTime, holidayDateLabel, holidayPickerYear,
  holidaysToImportContent, invalidHolidayRows, isRecurringHoliday,
  newHoliday, scopeLabel, slaStateLabel, withHolidayDate,
  withHolidayRecurring,
} from './slaDisplayLogic';

const UUID = '3f8a2c1e-9b4d-4e6f-8a1b-2c3d4e5f6a7b';

describe('formatViDateTime', () => {
  it('dd/MM/yyyy HH:mm, không kiểu Mỹ, không giây', () => {
    // Giờ local tường minh để không phụ thuộc timezone máy chạy test.
    const local = new Date(2026, 11, 5, 9, 7);
    expect(formatViDateTime(local.toISOString())).toBe('05/12/2026 09:07');
  });
  it('rỗng/sai -> gạch ngang', () => {
    expect(formatViDateTime(null)).toBe('—');
    expect(formatViDateTime(undefined)).toBe('—');
    expect(formatViDateTime('không phải ngày')).toBe('—');
  });
});

describe('scopeLabel / definitionLabel', () => {
  it('ẩn UUID thô, giữ id ngắn đọc được', () => {
    expect(scopeLabel('task', UUID)).toBe('Việc');
    expect(scopeLabel('case', UUID)).toBe('Hồ sơ');
    expect(scopeLabel('caseInstance', UUID)).toBe('Hồ sơ');
    expect(scopeLabel('processInstance', UUID)).toBe('Quy trình');
    expect(scopeLabel('task', 'task-42')).toBe('Việc · task-42');
    expect(scopeLabel('task', null)).toBe('Việc');
  });
  it('ưu tiên tên definition, không có thì key đọc được', () => {
    const defs = [
      { key: 'loanSLA', name: 'Loan Application SLA' },
      { key: 'bareSLA', name: null },
    ];
    expect(definitionLabel(defs, 'loanSLA')).toBe('Loan Application SLA');
    expect(definitionLabel(defs, 'bareSLA')).toBe('Bare SLA');
    expect(definitionLabel(defs, 'unknownSLA')).toBe('Unknown SLA');
    expect(definitionLabel(defs, 'cardOpeningSLA'))
      .toBe('Card Opening SLA');
  });
});

describe('holidays round-trip', () => {
  const tet: Holiday = {
    name: 'Tết Nguyên Đán, mùng 1', month: 1, day: 1,
    year: null, recurring: true, offStart: null, offEnd: null,
  };
  const halfDay: Holiday = {
    name: 'Nghỉ nửa ngày', month: 12, day: 24,
    year: 2026, recurring: false, offStart: '12:00', offEnd: '17:00',
  };

  it('recurring khớp backend: recurring=true hoặc year=null', () => {
    expect(isRecurringHoliday(tet)).toBe(true);
    expect(isRecurringHoliday({ ...tet, recurring: null })).toBe(true);
    expect(isRecurringHoliday(halfDay)).toBe(false);
    expect(holidayDateLabel(tet)).toBe('01/01');
    expect(holidayDateLabel(halfDay)).toBe('24/12/2026');
  });

  it('import JSON giữ nguyên từng field, kể cả dấu phẩy trong tên', () => {
    const parsed = JSON.parse(holidaysToImportContent([tet, halfDay]));
    expect(parsed).toEqual([tet, halfDay]);
  });

  it('đổi ngày lễ hằng năm không bịa năm; lễ một lần lấy năm đã chọn', () => {
    expect(withHolidayDate(tet, { year: 2030, month: 2, day: 10 }))
      .toEqual({ ...tet, month: 2, day: 10 });
    expect(withHolidayDate(halfDay, { year: 2027, month: 12, day: 25 }))
      .toEqual({ ...halfDay, month: 12, day: 25, year: 2027 });
  });

  it('bật hằng năm xoá năm, tắt chốt năm hiển thị, giờ nghỉ giữ nguyên', () => {
    const yearly = withHolidayRecurring(halfDay, true, 2026);
    expect(yearly).toEqual({ ...halfDay, recurring: true, year: null });
    expect(withHolidayRecurring(yearly, false, 2028))
      .toEqual({ ...halfDay, year: 2028 });
  });

  it('picker mượn năm nhuận cho 29/02 hằng năm', () => {
    const leap: Holiday = { ...tet, month: 2, day: 29 };
    expect(holidayPickerYear(leap, 2026)).toBe(2024);
    expect(holidayPickerYear(tet, 2026)).toBe(2026);
    expect(holidayPickerYear(halfDay, 2030)).toBe(2026);
  });

  it('hàng mới mặc định hôm nay một lần; hàng thiếu ngày bị chặn lưu', () => {
    const fresh = newHoliday(new Date(2026, 11, 18));
    expect(fresh).toMatchObject({ month: 12, day: 18, year: 2026, recurring: false });
    expect(invalidHolidayRows([tet, { ...halfDay, month: 0 }, halfDay]))
      .toEqual([1]);
    expect(invalidHolidayRows([{ ...halfDay, offStart: '12h' }])).toEqual([0]);
    expect(invalidHolidayRows([tet, halfDay])).toEqual([]);
  });
});

describe('slaStateLabel (F5-D)', () => {
  it('enum thô thành nhãn tiếng Việt, không render mã', () => {
    expect(slaStateLabel('ACTIVE')).toBe('Đang chạy');
    expect(slaStateLabel('RUNNING')).toBe('Đang chạy');
    expect(slaStateLabel('SUSPENDED')).toBe('Đã tạm dừng');
    expect(slaStateLabel('PAUSED')).toBe('Đã tạm dừng');
    expect(slaStateLabel('COMPLETED')).toBe('Đã hoàn thành');
    expect(slaStateLabel('BREACHED')).toBe('Đã vi phạm');
    expect(slaStateLabel('CANCELLED')).toBe('Đã hủy');
    expect(slaStateLabel('PENDING')).toBe('Đang chờ');
  });
  it('trạng thái lạ/rỗng thành câu trung tính, không lộ mã', () => {
    expect(slaStateLabel('SOME_NEW_STATE')).toBe('Chưa rõ trạng thái');
    expect(slaStateLabel('')).toBe('Chưa rõ trạng thái');
    expect(slaStateLabel(null)).toBe('Chưa rõ trạng thái');
    expect(slaStateLabel(undefined)).toBe('Chưa rõ trạng thái');
  });
});
