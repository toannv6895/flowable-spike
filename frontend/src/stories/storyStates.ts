/**
 * Ma trận state bắt buộc cho story/fixture (hợp đồng architect/QA
 * mục 4.1). Khi lát registry hợp nhất, danh sách này phải suy ra từ
 * `states` trong element-registry thay vì khai riêng ở đây; test
 * axeGate.test.ts khóa tập state để hai nguồn không lệch lặng lẽ
 * trong lúc chờ hợp nhất.
 */
export const STORY_STATES = [
  'empty',
  'one',
  'many',
  'ugly',
  'readonly',
  'disabled',
  'no-permission',
  'error',
  'loading',
  'vi',
  'en',
  'keyboard',
] as const;

export type StoryState = (typeof STORY_STATES)[number];

/** Dữ liệu xấu dùng chung: tên dài, số lớn, ngày biên. Dữ liệu giả,
 * không chứa dữ liệu bản ghi thật hay thông tin đăng nhập. */
export const UGLY = {
  longName:
    'Nguyễn Văn Toàn — Phòng Kinh doanh khu vực miền Trung và Tây Nguyên, '
    + 'chi nhánh Đà Nẵng (hồ sơ chờ bổ sung chứng từ gốc)',
  bigNumber: '1.234.567.890',
  edgeDate: '31/12/2026',
  longOption:
    'Đơn vị trực thuộc cấp hai có tên rất dài để kiểm tra tràn chữ '
    + 'trong danh sách chọn ở khổ desktop',
} as const;
