/** S15 scalar function catalog labels (VI/EN). Kept in messages/
 * per the report designer i18n gate: no hard-coded Vietnamese
 * outside messages/. Mirrors the BE allowlist
 * (ReportExpressionAnalyzer.FUNCTIONS). */
/** S15 scalar functions (text/date/math/logic) mirrored from the BE
 * allowlist (ReportExpressionAnalyzer.FUNCTIONS). Labels live here
 * until designerModel/messages (outside this cluster) absorb them;
 * see patch-request in the S14/S15 report. */
export type ScalarFunction = {
  key: string; minArgs: number; maxArgs: number;
  label: { vi: string; en: string };
  description: { vi: string; en: string };
  type: { vi: string; en: string };
};
const TEXT = { vi: "Chữ", en: "Text" };
const NUM = { vi: "Số", en: "Number" };
export const SCALAR_FUNCTIONS: ScalarFunction[] = [
  { key: "CONCAT", minArgs: 2, maxArgs: 10, type: TEXT,
    label: { vi: "Nối chữ", en: "Concatenate" },
    description: { vi: "Nối nhiều giá trị thành một dòng chữ",
      en: "Joins values into one text" } },
  { key: "UPPER", minArgs: 1, maxArgs: 1, type: TEXT,
    label: { vi: "Chữ hoa", en: "Uppercase" },
    description: { vi: "Đổi chữ thành chữ hoa", en: "Uppercases text" } },
  { key: "LOWER", minArgs: 1, maxArgs: 1, type: TEXT,
    label: { vi: "Chữ thường", en: "Lowercase" },
    description: { vi: "Đổi chữ thành chữ thường",
      en: "Lowercases text" } },
  { key: "TRIM", minArgs: 1, maxArgs: 1, type: TEXT,
    label: { vi: "Cắt khoảng trắng", en: "Trim" },
    description: { vi: "Bỏ khoảng trắng hai đầu",
      en: "Removes leading/trailing spaces" } },
  { key: "LENGTH", minArgs: 1, maxArgs: 1, type: NUM,
    label: { vi: "Độ dài chữ", en: "Text length" },
    description: { vi: "Số ký tự của giá trị chữ",
      en: "Character count of text" } },
  { key: "YEAR", minArgs: 1, maxArgs: 1, type: NUM,
    label: { vi: "Năm", en: "Year" },
    description: { vi: "Năm của ngày", en: "Year of a date" } },
  { key: "MONTH", minArgs: 1, maxArgs: 1, type: NUM,
    label: { vi: "Tháng", en: "Month" },
    description: { vi: "Tháng của ngày", en: "Month of a date" } },
  { key: "DAY", minArgs: 1, maxArgs: 1, type: NUM,
    label: { vi: "Ngày trong tháng", en: "Day of month" },
    description: { vi: "Ngày của ngày", en: "Day of a date" } },
  { key: "FLOOR", minArgs: 1, maxArgs: 1, type: NUM,
    label: { vi: "Làm tròn xuống", en: "Floor" },
    description: { vi: "Số nguyên nhỏ hơn hoặc bằng",
      en: "Greatest integer not above the value" } },
  { key: "CEIL", minArgs: 1, maxArgs: 1, type: NUM,
    label: { vi: "Làm tròn lên", en: "Ceiling" },
    description: { vi: "Số nguyên lớn hơn hoặc bằng",
      en: "Smallest integer not below the value" } },
  { key: "MOD", minArgs: 2, maxArgs: 2, type: NUM,
    label: { vi: "Số dư", en: "Remainder" },
    description: { vi: "Phần dư của phép chia",
      en: "Remainder of a division" } },
  { key: "IS_NULL", minArgs: 1, maxArgs: 1,
    type: { vi: "Đúng/sai", en: "Yes/no" },
    label: { vi: "Trống?", en: "Is empty?" },
    description: { vi: "Đúng khi giá trị trống",
      en: "True when the value is empty" } },
];

