/** S14/S15 expression-builder validation messages (VI/EN).
 * In messages/ per the i18n gate. {0} is substituted by caller. */
export const EXPR_MESSAGES = {
  emptyOrDeep: { vi: "biểu thức trống hoặc lồng quá sâu",
    en: "empty or nested too deep" },
  unknownField: { vi: "trường không tồn tại: {0}",
    en: "unknown field: {0}" },
  unknownParameter: { vi: "tham số không tồn tại: {0}",
    en: "unknown parameter: {0}" },
  unknownVariable: { vi: "biến không tồn tại: {0}",
    en: "unknown variable: {0}" },
  aggregateVariable: { vi: "không tổng hợp trên biến đã tổng hợp",
    en: "cannot aggregate an aggregated variable" },
  functionNotAllowed: {
    vi: "hàm không thuộc danh sách cho phép: {0}",
    en: "function not allowed: {0}" },
  aggregateScope: {
    vi: "hàm tổng hợp chỉ dùng ở chân bảng hoặc biến",
    en: "aggregate functions belong in a footer or variable" },
  aggregateNest: {
    vi: "không lồng hàm tổng hợp trong hàm tổng hợp",
    en: "cannot nest an aggregate inside an aggregate" },
  arity: { vi: "hàm {0} cần {1} đối số",
    en: "{0} needs {1} arguments" },
  operator: { vi: "toán tử hoặc số vế không đúng",
    en: "invalid operator or operand count" },
  conditional: { vi: "điều kiện cần đúng 3 phần",
    en: "a condition needs exactly 3 parts" },
  kindNotAllowed: {
    vi: "loại biểu thức không thuộc danh sách cho phép",
    en: "expression kind not allowed" },
  amountWordsTotal: { vi: "Số tiền bằng chữ (tổng)",
    en: "Amount in words (total)" },
  typeMismatch: {
    vi: "{0} cần giá trị {1}, đang là {2}",
    en: "{0} needs a {1} value, got {2}" },
  typeNUMBER: { vi: "số", en: "number" },
  typeSTRING: { vi: "chữ", en: "text" },
  typeBOOLEAN: { vi: "đúng/sai", en: "yes/no" },
  typeDATE: { vi: "ngày", en: "date" },
  typeUNKNOWN: { vi: "chưa rõ", en: "unknown" },
} as const;

/** Authored suffix appended after amount-in-words on invoices. */
export const AMOUNT_WORDS_SUFFIX = " đồng";
