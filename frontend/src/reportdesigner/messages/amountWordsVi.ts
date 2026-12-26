/** Vietnamese amount-in-words dictionary + reader (data output,
 * not UI text): mirror of server ReportMath.amountWordsVi. */
const DIGITS_VI = ["không", "một", "hai", "ba", "bốn", "năm", "sáu",
  "bảy", "tám", "chín"];
const SCALES_VI = ["", " nghìn", " triệu", " tỷ", " nghìn tỷ"];

/** Mirror of server ReportMath.amountWordsVi (hoá đơn/phiếu thu:
 * "Số tiền viết bằng chữ"). Null outside |value| < 1e15. */
export function amountWordsVi(value: number): string | null {
  if (!Number.isFinite(value) || Math.abs(value) >= 1e15) return null;
  const negative = value < 0;
  const abs = Math.abs(value);
  let whole = Math.floor(abs);
  let fraction = Math.round((abs - whole) * 100);
  if (fraction === 100) { whole += 1; fraction = 0; }
  const readGroup = (group: number, full: boolean): string => {
    const hundreds = Math.floor(group / 100);
    const tens = Math.floor((group % 100) / 10);
    const ones = group % 10;
    let out = "";
    if (hundreds > 0 || full) {
      out += DIGITS_VI[hundreds] + " trăm";
      if (tens === 0 && ones > 0) out += " linh";
    }
    if (tens > 1) {
      out += (out ? " " : "") + DIGITS_VI[tens] + " mươi";
      if (ones === 1) out += " mốt";
      else if (ones === 5) out += " lăm";
      else if (ones > 0) out += " " + DIGITS_VI[ones];
    } else if (tens === 1) {
      out += (out ? " " : "") + "mười";
      if (ones === 5) out += " lăm";
      else if (ones > 0) out += " " + DIGITS_VI[ones];
    } else if (ones > 0) {
      out += (out ? " " : "") + DIGITS_VI[ones];
    }
    return out.trim();
  };
  let words = DIGITS_VI[0];
  if (whole > 0) {
    const groups: number[] = [];
    let rest = whole;
    while (rest > 0) {
      groups.push(rest % 1000);
      rest = Math.floor(rest / 1000);
    }
    const parts: string[] = [];
    groups.forEach((group, scale) => {
      if (group === 0) return;
      const higherNonZero = groups.slice(scale + 1)
        .some((g) => g !== 0);
      parts.unshift(readGroup(group, higherNonZero)
        + SCALES_VI[scale]);
    });
    words = parts.join(" ");
  }
  if (fraction !== 0) {
    words += " phẩy" + String(fraction).padStart(2, "0")
      .replace(/0+$/, "").split("")
      .map((ch) => " " + DIGITS_VI[Number(ch)]).join("");
  }
  words = words.charAt(0).toUpperCase() + words.slice(1);
  return negative ? "Âm " + words.toLowerCase() : words;
}
