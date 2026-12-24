/**
 * Logic thuần của màn Excel (GĐ6 đội C): nhãn VI/EN cục bộ của
 * cụm (i18n dùng chung do integrator gắn), kiểm file phía client
 * trước khi tải lên, tóm tắt lỗi nhập theo dòng. Server vẫn là
 * nơi quyết định quyền/trần — kiểm ở đây chỉ để báo sớm.
 */

export type ExcelLocale = 'vi' | 'en';
export type ExcelImportMode = 'create' | 'update';

export const MAX_IMPORT_BYTES = 5 * 1024 * 1024;

const TEXT = {
  vi: {
    exportTitle: 'Xuất Excel',
    exportHint: 'Chỉ cột bạn được phép xem mới xuất được.',
    exportButton: 'Xuất Excel',
    exporting: 'Đang xuất…',
    download: 'Tải file',
    rows: 'dòng',
    truncated: 'File bị cắt ở trần dòng, thu hẹp bộ lọc để lấy đủ.',
    exportFailed: 'Xuất thất bại',
    importTitle: 'Nhập Excel',
    importHint:
      'Tải mẫu, điền dữ liệu, kiểm tra trước khi nhập. Dòng con lỗi báo riêng, dòng cha đã vào không bị xoá.',
    template: 'Tải mẫu',
    modeCreate: 'Tạo mới',
    modeUpdate: 'Cập nhật theo khoá nghiệp vụ',
    chooseFile: 'Chọn file .xlsx',
    preview: 'Kiểm tra file',
    previewing: 'Đang kiểm tra…',
    confirm: 'Nhập dữ liệu',
    confirming: 'Đang nhập…',
    validRows: 'dòng hợp lệ',
    errorRows: 'dòng lỗi',
    created: 'đã tạo',
    updated: 'đã cập nhật',
    replayed: 'đã có từ lần nhập trước',
    childCreated: 'dòng con đã tạo',
    sheet: 'Trang',
    row: 'Dòng',
    column: 'Cột',
    problem: 'Vấn đề',
    fileTooLarge: 'File quá 5MB, chia nhỏ file rồi nhập lại.',
    fileWrongType: 'Chỉ nhận file Excel .xlsx.',
    noFile: 'Chưa chọn file.',
    jobQueued: 'Đang chờ xuất',
    jobRunning: 'Đang xuất',
    jobDone: 'Xuất xong',
    jobFailed: 'Xuất thất bại',
    allColumns: 'Mọi cột được phép xem',
  },
  en: {
    exportTitle: 'Export to Excel',
    exportHint: 'Only columns you may view can be exported.',
    exportButton: 'Export to Excel',
    exporting: 'Exporting…',
    download: 'Download file',
    rows: 'rows',
    truncated: 'File was cut at the row limit; narrow the filter.',
    exportFailed: 'Export failed',
    importTitle: 'Import from Excel',
    importHint:
      'Download the template, fill it in, preview before importing. Child-row errors are reported separately; imported parents are kept.',
    template: 'Download template',
    modeCreate: 'Create new',
    modeUpdate: 'Update by business key',
    chooseFile: 'Choose .xlsx file',
    preview: 'Preview file',
    previewing: 'Checking…',
    confirm: 'Import data',
    confirming: 'Importing…',
    validRows: 'valid rows',
    errorRows: 'error rows',
    created: 'created',
    updated: 'updated',
    replayed: 'already imported earlier',
    childCreated: 'child rows created',
    sheet: 'Sheet',
    row: 'Row',
    column: 'Column',
    problem: 'Problem',
    fileTooLarge: 'File is over 5MB; split it and retry.',
    fileWrongType: 'Only .xlsx files are accepted.',
    noFile: 'No file chosen yet.',
    jobQueued: 'Waiting to export',
    jobRunning: 'Exporting',
    jobDone: 'Export done',
    jobFailed: 'Export failed',
    allColumns: 'All viewable columns',
  },
} as const;

export type ExcelTextKey = keyof (typeof TEXT)['vi'];

export function excelText(locale: ExcelLocale, key: ExcelTextKey): string {
  return TEXT[locale][key];
}

export function jobStatusLabel(locale: ExcelLocale, status: string): string {
  switch (status) {
    case 'QUEUED':
      return excelText(locale, 'jobQueued');
    case 'RUNNING':
      return excelText(locale, 'jobRunning');
    case 'DONE':
    case 'CONFIRMED':
      return excelText(locale, 'jobDone');
    default:
      return excelText(locale, 'jobFailed');
  }
}

export function isJobFinished(status: string): boolean {
  return status === 'DONE' || status === 'FAILED' || status === 'CONFIRMED';
}

/** Lỗi kiểm file phía client; null = qua được vòng đầu. */
export function validateImportFile(
  locale: ExcelLocale,
  file: { name: string; size: number } | null,
): string | null {
  if (!file) {
    return excelText(locale, 'noFile');
  }
  if (!file.name.toLowerCase().endsWith('.xlsx')) {
    return excelText(locale, 'fileWrongType');
  }
  if (file.size > MAX_IMPORT_BYTES) {
    return excelText(locale, 'fileTooLarge');
  }
  return null;
}

export interface ExcelRowErrorView {
  sheet: string;
  rowNumber: number;
  column: string;
  message: string;
}

/** Gom lỗi theo dòng để bảng lỗi đọc nhanh, giữ thứ tự dòng tăng. */
export function groupErrorsByRow(
  errors: ExcelRowErrorView[],
): { sheet: string; rowNumber: number; messages: string[] }[] {
  const groups = new Map<string, { sheet: string; rowNumber: number; messages: string[] }>();
  for (const error of errors) {
    const key = `${error.sheet}#${error.rowNumber}`;
    const group = groups.get(key) ?? {
      sheet: error.sheet,
      rowNumber: error.rowNumber,
      messages: [],
    };
    group.messages.push(
      error.column ? `${error.column}: ${error.message}` : error.message,
    );
    groups.set(key, group);
  }
  return [...groups.values()].sort((a, b) => a.rowNumber - b.rowNumber);
}
