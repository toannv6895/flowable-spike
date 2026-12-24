import { describe, expect, it } from 'vitest';
import {
  groupErrorsByRow,
  isJobFinished,
  jobStatusLabel,
  validateImportFile,
} from './excelLogic';

describe('excelLogic', () => {
  it('kiểm file nhập phía client', () => {
    expect(validateImportFile('vi', null)).toContain('Chưa chọn');
    expect(validateImportFile('vi', { name: 'cu.xls', size: 10 }))
      .toContain('.xlsx');
    expect(
      validateImportFile('en', { name: 'big.xlsx', size: 6 * 1024 * 1024 }),
    ).toContain('5MB');
    expect(validateImportFile('vi', { name: 'ok.xlsx', size: 10 }))
      .toBeNull();
  });

  it('nhãn trạng thái job VI/EN', () => {
    expect(jobStatusLabel('vi', 'RUNNING')).toBe('Đang xuất');
    expect(jobStatusLabel('en', 'DONE')).toBe('Export done');
    expect(isJobFinished('DONE')).toBe(true);
    expect(isJobFinished('RUNNING')).toBe(false);
  });

  it('gom lỗi theo dòng tăng dần', () => {
    const groups = groupErrorsByRow([
      { sheet: 'Dữ liệu', rowNumber: 5, column: 'Tên', message: 'Thiếu' },
      { sheet: 'Dữ liệu', rowNumber: 2, column: '', message: 'Sai kiểu' },
      { sheet: 'Dữ liệu', rowNumber: 5, column: 'Số', message: 'Âm' },
    ]);
    expect(groups.map((g) => g.rowNumber)).toEqual([2, 5]);
    expect(groups[1].messages).toEqual(['Tên: Thiếu', 'Số: Âm']);
  });
});
