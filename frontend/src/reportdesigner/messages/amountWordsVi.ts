/**
 * Vietnamese amount-in-words table for the designer sample preview.
 * Lives under messages/ because the words themselves are the
 * dictionary (i18n gate exempts message fragments); the rendered
 * output is server-authoritative (ReportMath.amountWordsVi).
 */
/** Sample-preview mirror of server ReportMath.amountWordsVi
 * (designer preview only; rendered output is server-authoritative). */
export function amountWordsViSample(value: unknown): string | null {
  const num = typeof value === "number" ? value : Number(value);
  if (value == null || value === "" || !Number.isFinite(num)) return null;
  let n = Math.round(Math.abs(num));
  if (n === 0) return "Không đồng";
  const digits = ["không", "một", "hai", "ba", "bốn", "năm", "sáu",
    "bảy", "tám", "chín"];
  const scales = ["", "nghìn", "triệu", "tỷ", "nghìn tỷ", "triệu tỷ",
    "tỷ tỷ"];
  const groups: number[] = [];
  while (n > 0) { groups.push(n % 1000); n = Math.floor(n / 1000); }
  if (groups.length > scales.length) return null;
  const groupWords = (group: number, leading: boolean): string => {
    const h = Math.floor(group / 100);
    const t = Math.floor((group % 100) / 10);
    const o = group % 10;
    let out = h > 0 ? `${digits[h]} trăm` : leading ? "" : "không trăm";
    if (t === 0) {
      if (o > 0) out += `${out ? " lẻ " : ""}${digits[o]}`;
    } else if (t === 1) {
      out += `${out ? " " : ""}mười`;
      if (o === 5) out += " lăm";
      else if (o > 0) out += ` ${digits[o]}`;
    } else {
      out += `${out ? " " : ""}${digits[t]} mươi`;
      if (o === 1) out += " mốt";
      else if (o === 5) out += " lăm";
      else if (o > 0) out += ` ${digits[o]}`;
    }
    return out;
  };
  const parts: string[] = [];
  for (let i = groups.length - 1; i >= 0; i--) {
    if (groups[i] === 0) continue;
    parts.push(groupWords(groups[i], i === groups.length - 1)
      + (scales[i] ? ` ${scales[i]}` : ""));
  }
  const words = parts.join(" ");
  const capped = words.charAt(0).toUpperCase() + words.slice(1) + " đồng";
  return num < 0
    ? `Âm ${capped.charAt(0).toLowerCase()}${capped.slice(1)}` : capped;
}

