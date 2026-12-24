// UI Gate deterministic rule: panel/listview fill viewport (desktop).
// Inject alongside linter-real.js; returns findings in the same shape.
// A side panel/listview must not stop >48px above the viewport bottom
// while sibling content continues below it (white dead space one side).
window.UIGatePanelFillLint = function () {
  var SELECTORS = [
    '.hub-sidebar', '.hub-rbac-list', '.hub-split .hub-list',
    '.hub-oauth-split > .hub-list', '.audit-list-col',
    '.work-sidebar-wrap', '.work-listcol',
    '.inspect-side',
    '.design-model-scroll', '.design-home-panel',
  ];
  var GAP = 48;
  var findings = [];
  if (innerWidth <= 900) return findings;
  var docBottom = Math.max(
    document.documentElement.scrollHeight,
    document.body ? document.body.scrollHeight : 0,
  );
  var seen = new Set();
  var usable = [];
  SELECTORS.forEach(function (selector) {
    document.querySelectorAll(selector).forEach(function (el) {
      if (seen.has(el)) return;
      seen.add(el);
      var r = el.getBoundingClientRect();
      var s = getComputedStyle(el);
      if (r.width <= 0 || r.height <= 120 || s.display === 'none'
        || s.visibility === 'hidden') return;
      if (r.top >= innerHeight - 120) return;
      // Tallest sibling/content column bottom in viewport coords.
      var contentBottom = r.bottom;
      var parent = el.parentElement;
      if (parent) {
        Array.prototype.forEach.call(parent.children, function (sib) {
          if (sib === el) return;
          contentBottom = Math.max(contentBottom,
            sib.getBoundingClientRect().bottom);
        });
      }
      // Page itself continuing below also counts as content continuing.
      var pageContinues = docBottom - scrollY > r.bottom + GAP;
      usable.push({ selector: selector, el: el, rect: r });
      var gapBelow = innerHeight - r.bottom;
      if (gapBelow > GAP && (contentBottom > r.bottom + GAP || pageContinues)) {
        findings.push({
          rule: 'panel-fill-viewport', severity: 'error',
          selector: selector,
          bbox: { x: Math.round(r.x), y: Math.round(r.y),
            w: Math.round(r.width), h: Math.round(r.height) },
          measured: 'bottom=' + Math.round(r.bottom)
            + ' gapBelow=' + Math.round(gapBelow) + 'px'
            + ' contentBottom=' + Math.round(contentBottom),
          expected: 'đáy panel/listview cách đáy viewport <= ' + GAP
            + 'px khi nội dung kề bên còn kéo dài',
          desc: 'Panel/listview dừng giữa màn, trắng đáy lệch một bên',
        });
      }
    });
  });
  if (usable.length > 1) {
    var bottoms = usable.map(function (u) {
      return Math.min(u.rect.bottom, innerHeight);
    });
    var max = Math.max.apply(null, bottoms);
    var min = Math.min.apply(null, bottoms);
    if (max - min > GAP && innerHeight - max <= GAP) {
      var shortest = usable.filter(function (u) {
        return Math.min(u.rect.bottom, innerHeight) === min;
      })[0];
      findings.push({
        rule: 'panel-bottom-asymmetry', severity: 'error',
        selector: shortest.selector,
        bbox: { x: Math.round(shortest.rect.x),
          y: Math.round(shortest.rect.y),
          w: Math.round(shortest.rect.width),
          h: Math.round(shortest.rect.height) },
        measured: 'bottom=' + Math.round(min) + ' lệch đáy cột cao nhất '
          + Math.round(max - min) + 'px',
        expected: 'đáy các panel/listview cùng hàng lệch nhau <= ' + GAP + 'px',
        desc: 'Đáy panel/listview lệch nhau, trắng một bên',
      });
    }
  }
  return findings;
};
