// UI Gate deterministic rule: disabled primary/danger variant (desktop).
// Inject alongside linter-real.js; returns findings in the same shape.
// A disabled primary button must keep its primary identity (tinted
// primary background + primary text), not wash out to white/gray like
// a secondary button; same for danger. Otherwise two sibling actions
// (approve enabled vs approve disabled-self) read as different
// variants and the disabled reason is undiscoverable.
window.UIGateDisabledPrimaryLint = function () {
  var findings = [];
  function rgb(v) {
    var m = /rgba?\((\d+),\s*(\d+),\s*(\d+)(?:,\s*([\d.]+))?\)/
      .exec(v || '');
    if (!m) return null;
    return { r: +m[1], g: +m[2], b: +m[3],
      a: m[4] === undefined ? 1 : +m[4] };
  }
  // Near-neutral = channels within 12 of each other (white/gray).
  function neutral(c) {
    return c && Math.max(c.r, c.g, c.b) - Math.min(c.r, c.g, c.b) <= 12;
  }
  var groups = [
    { sel: '.ant-btn-primary:disabled, .ant-btn-primary.ant-btn-disabled,'
        + ' .ui-btn.primary:disabled, .btn.primary:disabled',
      rule: 'disabled-primary-variant', name: 'primary' },
    { sel: '.ant-btn-dangerous:disabled,'
        + ' .ant-btn-dangerous.ant-btn-disabled',
      rule: 'disabled-danger-variant', name: 'danger' },
  ];
  groups.forEach(function (g) {
    document.querySelectorAll(g.sel).forEach(function (el) {
      var r = el.getBoundingClientRect();
      var s = getComputedStyle(el);
      if (r.width <= 0 || s.display === 'none'
        || s.visibility === 'hidden') return;
      var bg = rgb(s.backgroundColor);
      var fg = rgb(s.color);
      if (bg && bg.a > 0 && neutral(bg) && neutral(fg)) {
        findings.push({
          rule: g.rule, severity: 'error',
          selector: g.sel,
          bbox: { x: Math.round(r.x), y: Math.round(r.y),
            w: Math.round(r.width), h: Math.round(r.height) },
          measured: 'bg=' + s.backgroundColor + ' color=' + s.color,
          expected: 'disabled ' + g.name
            + ' giữ tint + chữ màu ' + g.name
            + ', không trắng/xám như nút phụ',
          desc: 'Nút ' + g.name
            + ' disabled mất nhận diện variant',
        });
      }
    });
  });
  return findings;
};
