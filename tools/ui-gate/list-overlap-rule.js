// UI Gate deterministic rule: list item overlap / content overflow.
// Inject alongside linter-real.js; returns findings in the same shape.
// Rows in a column list must not overlap each other nor be flex-shrunk
// below their content height (text spills onto the next row).
window.UIGateListOverlapLint = function () {
  var SELECTORS = [
    '.inspect-list', '.hub-list', '.audit-list',
    '.reports-items', '.sla-instance-list', '.db-instance-list',
  ];
  var TOL = 1;
  var findings = [];
  SELECTORS.forEach(function (selector) {
    document.querySelectorAll(selector).forEach(function (list) {
      var items = Array.prototype.slice.call(list.children)
        .map(function (el) {
          var r = el.getBoundingClientRect();
          var s = getComputedStyle(el);
          return { el: el, rect: r, visible: r.width > 0 && r.height > 0
            && s.display !== 'none' && s.visibility !== 'hidden' };
        })
        .filter(function (i) { return i.visible; })
        .sort(function (a, b) { return a.rect.top - b.rect.top; });
      for (var idx = 1; idx < items.length; idx += 1) {
        var prev = items[idx - 1];
        var cur = items[idx];
        var overlap = prev.rect.bottom - cur.rect.top;
        if (overlap > TOL) {
          findings.push({
            rule: 'list-item-overlap', severity: 'error',
            selector: selector + ' > *',
            bbox: { x: Math.round(cur.rect.x), y: Math.round(cur.rect.y),
              w: Math.round(cur.rect.width), h: Math.round(cur.rect.height) },
            measured: 'hàng trước bottom=' + Math.round(prev.rect.bottom)
              + ' hàng này top=' + Math.round(cur.rect.top)
              + ' chồng ' + Math.round(overlap) + 'px',
            expected: 'hàng list không chồng nhau quá ' + TOL + 'px',
            desc: 'Hàng list chồng chéo items',
          });
        }
      }
      items.forEach(function (item) {
        var overflow = item.el.scrollHeight - item.el.clientHeight;
        if (overflow > TOL) {
          findings.push({
            rule: 'list-item-content-overflow', severity: 'error',
            selector: selector + ' > *',
            bbox: { x: Math.round(item.rect.x), y: Math.round(item.rect.y),
              w: Math.round(item.rect.width), h: Math.round(item.rect.height) },
            measured: 'scrollHeight=' + item.el.scrollHeight
              + ' clientHeight=' + item.el.clientHeight
              + ' tràn ' + overflow + 'px',
            expected: 'chiều cao hàng chứa trọn nội dung, không bị flex ép co',
            desc: 'Nội dung hàng list tràn khỏi hộp hàng',
          });
        }
      });
    });
  });
  return findings;
};
