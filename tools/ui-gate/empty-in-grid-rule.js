// UI Gate deterministic rule: empty state trong container/lưới
// (desktop). Inject cùng linter-real.js; findings cùng shape.
// Empty duy nhất phải nằm trọn trong container và căn giữa;
// logic thuần tương ứng evaluateEmptyInGrid (uiGateLayoutRules.ts).
window.UIGateEmptyInGridLint = function () {
  var SELECTORS = [
    '.empty-state', '.hub-empty-state', '.work-empty-state',
    '.lifecycle-empty-state', '.mock-empty-data', '.ant-empty',
  ];
  var findings = [];
  if (innerWidth <= 900) return findings;
  var seen = new Set();
  SELECTORS.forEach(function (selector) {
    document.querySelectorAll(selector).forEach(function (el) {
      if (seen.has(el)) return;
      seen.add(el);
      var parent = el.parentElement;
      if (!parent) return;
      var r = el.getBoundingClientRect();
      var p = parent.getBoundingClientRect();
      var s = getComputedStyle(el);
      if (r.width <= 0 || r.height <= 0 || s.display === 'none'
        || s.visibility === 'hidden') return;
      if (p.width <= 0 || p.height <= 0) return;
      function push(rule, measured, expected, desc) {
        findings.push({
          rule: rule, severity: 'error', selector: selector,
          bbox: {
            x: Math.round(r.x), y: Math.round(r.y),
            w: Math.round(r.width), h: Math.round(r.height),
          },
          measured: measured, expected: expected, desc: desc,
        });
      }
      var overflowX = Math.max(p.x - r.x, (r.x + r.width) - (p.x + p.width));
      var overflowY = Math.max(p.y - r.y, (r.y + r.height) - (p.y + p.height));
      if (overflowX > 1 || overflowY > 1) {
        push('empty-overflow',
          'tràn x=' + Math.round(overflowX) + 'px y='
            + Math.round(overflowY) + 'px',
          'empty state nằm trọn trong container',
          'Empty state tràn khỏi khung chứa');
        return;
      }
      // Chỉ ép căn giữa khi empty là nội dung nhìn thấy duy nhất.
      var siblings = Array.prototype.filter.call(parent.children,
        function (sib) {
          if (sib === el) return false;
          var sr = sib.getBoundingClientRect();
          return sr.width > 0 && sr.height > 0
            && getComputedStyle(sib).display !== 'none';
        });
      if (siblings.length > 0) return;
      // Container thấp (mock/ô lưới nhỏ) không đủ chỗ căn giữa dọc.
      if (p.height < 120) return;
      var dx = (r.x + r.width / 2) - (p.x + p.width / 2);
      var dy = (r.y + r.height / 2) - (p.y + p.height / 2);
      var tolX = Math.max(24, p.width * 0.1);
      var tolY = Math.max(24, p.height * 0.1);
      if (Math.abs(dx) > tolX || Math.abs(dy) > tolY) {
        push('empty-not-centered',
          'lệch tâm dx=' + Math.round(dx) + 'px dy=' + Math.round(dy)
            + 'px container=' + Math.round(p.width) + 'x'
            + Math.round(p.height),
          'tâm empty state lệch tâm container <= max(24px, 10% cạnh)',
          'Empty state dính mép, không căn giữa khung');
      }
    });
  });
  return findings;
};
