/**
 * Lõi thuần của cổng axe (dùng chung cho scripts/axe-gate.mjs chạy
 * Chromium thật và vitest src/stories/axeGate.test.ts).
 *
 * Luật miễn trừ (hợp đồng architect/QA mục 2.6 + seeded defect S14):
 * chỉ theo từng story, bắt buộc rule + lý do + issue + ngày hết hạn;
 * miễn trừ toàn cục, thiếu trường, hết hạn hoặc không còn dùng đều
 * làm cổng đỏ. Axe violation không có miễn trừ hợp lệ = fail.
 */

const REQUIRED_FIELDS = ['storyId', 'rule', 'reason', 'issue', 'expires'];

export function validateExemptions(exemptions, today = new Date()) {
  const problems = [];
  if (!Array.isArray(exemptions)) {
    return ['axe-exemptions.json phải là mảng'];
  }
  const seen = new Set();
  exemptions.forEach((exemption, index) => {
    const at = `exemptions[${index}]`;
    if (!exemption || typeof exemption !== 'object') {
      problems.push(`${at}: phải là object`);
      return;
    }
    for (const field of REQUIRED_FIELDS) {
      if (typeof exemption[field] !== 'string' || !exemption[field].trim()) {
        problems.push(`${at}: thiếu ${field}`);
      }
    }
    if (exemption.storyId === '*' || exemption.rule === '*') {
      problems.push(`${at}: cấm miễn trừ toàn cục (*)`);
    }
    const key = `${exemption.storyId}::${exemption.rule}`;
    if (seen.has(key)) problems.push(`${at}: trùng miễn trừ ${key}`);
    seen.add(key);
    if (exemption.expires) {
      const expiry = new Date(`${exemption.expires}T23:59:59Z`);
      if (Number.isNaN(expiry.getTime())) {
        problems.push(`${at}: expires không phải ngày YYYY-MM-DD`);
      } else if (expiry < today) {
        problems.push(`${at}: miễn trừ đã hết hạn ${exemption.expires}`);
      }
    }
  });
  return problems;
}

/**
 * Tách violation của một story thành blocking/exempted và đánh dấu
 * miễn trừ đã dùng để cổng bắt miễn trừ thừa (không còn violation
 * tương ứng thì phải xoá, không để danh sách phình lặng lẽ).
 */
export function applyExemptions(storyId, violations, exemptions, used) {
  const blocking = [];
  const exempted = [];
  for (const violation of violations) {
    const match = exemptions.find(
      (e) => e.storyId === storyId && e.rule === violation.id,
    );
    if (match) {
      exempted.push({ ...violation, exemption: match });
      used?.add(`${match.storyId}::${match.rule}`);
    } else {
      blocking.push(violation);
    }
  }
  return { blocking, exempted };
}

export function unusedExemptions(exemptions, used) {
  return exemptions.filter((e) => !used.has(`${e.storyId}::${e.rule}`));
}
