/** Bilingual property-search synonyms (VI + EN in one string so
 *  search works in either language regardless of UI locale).
 *  Not visible UI text: these feed the sr-only search index.
 *  Kept under messages/ with the dictionaries (i18n gate). */
export const SEARCH_KEYWORDS = {
  freeze: "đóng băng freeze frozen sticky",
  columnAlign: "căn cột căn lề column align",
  headerBold: "chữ đậm cột bold column",
  headerItalic: "chữ nghiêng cột italic column",
  lineSpacing: "giãn dòng khoảng cách dòng line spacing",
  headerTitleBold: "tiêu đề đậm header bold",
  footerBold: "chân cột đậm footer bold",
  headerTitleItalic: "tiêu đề nghiêng header italic",
  headerBorder: "viền tiêu đề header border",
  groupColor: "màu nhóm group color",
  footerBorder: "viền chân bảng footer border",
} as const;

/** Currency suffixes recognised in authored number formats. */
export const DONG_SUFFIX = "đ";
export const DONG_SIGN = "₫";
