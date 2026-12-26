// UI Gate deterministic rule P0: quy chuẩn element (desktop).
// Inject cùng linter-real.js; trả findings cùng shape.
// Spec là oracle: hook data-ds-kind/data-ds-part/data-ds-mock-of/
// data-ds-state; runtime Ant Design map fallback theo class.
// Rules: control-part-inline-anchor, slot-order-visual-dom,
// icon-direction-state, state-geometry-stability, mock-runtime-parity.
window.UIGateElementConventionLint = function () {
  var SPEC = {
    'navigation-bar': [['value', 'value'], ['suffix', 'end']],
    'record-summary': [['prefix', 'start'], ['value', 'value']],
    'media-viewer': [['prefix', 'start'], ['value', 'value']],
    'operations-panel': [['handle', 'start'], ['value', 'value']],
    select: [['prefix', 'start'], ['value', 'value'], ['clear', 'end'],
      ['suffix', 'end', { closed: 'chevronDown', open: 'chevronUp' }]],
    'date-picker': [['value', 'value'], ['clear', 'end'],
      ['suffix', 'end', { closed: 'calendar' }]],
    number: [['value', 'value'], ['stepper', 'end']],
    password: [['value', 'value'],
      ['suffix', 'end', { closed: 'eye' }]],
    text: [['prefix', 'start'], ['value', 'value'], ['clear', 'end'],
      ['suffix', 'end']],
    checkbox: [['handle', 'start'], ['value', 'value']],
    switch: [['handle', 'start'], ['value', 'value']],
    radio: [['handle', 'start'], ['value', 'value']],
    slider: [['track', 'value'], ['handle', 'value']],
    file: [['prefix', 'start', { closed: 'upload' }], ['value', 'value']],
    link: [['value', 'value'], ['suffix', 'end', { closed: 'external' }]],
    alert: [['prefix', 'start'], ['value', 'value'], ['close', 'end']],
    progress: [['track', 'value'], ['value', 'end']],
    tree: [['caret', 'start',
      { closed: 'chevronRight', open: 'chevronDown' }], ['value', 'value']],
    savedView: [['prefix', 'start', { closed: 'filter' }],
      ['value', 'value'], ['clear', 'end'],
      ['suffix', 'end', { closed: 'chevronDown', open: 'chevronUp' }]],
    activityTimeline: [['prefix', 'start'], ['value', 'value']],
    approvalChecklist: [['handle', 'start'], ['value', 'value'],
      ['suffix', 'end']],
    importWizard: [['prefix', 'start', { closed: 'upload' }],
      ['value', 'value'],
      ['suffix', 'end', { closed: 'chevronRight' }]],
    auditDiff: [['prefix', 'start'], ['value', 'value'],
      ['suffix', 'end']],
    notificationCenter: [['prefix', 'start', { closed: 'bell' }],
      ['value', 'value'], ['suffix', 'end']],
    cardList: [['prefix', 'start'], ['value', 'value'],
      ['suffix', 'end']],
    smartInput: [['prefix', 'start'], ['value', 'value'],
      ['clear', 'end'], ['suffix', 'end']],
    barcode: [['value', 'value'], ['suffix', 'end']],
    mapPicker: [['value', 'value'],
      ['suffix', 'end', { closed: 'pin' }]],
    unitDuration: [['value', 'value'], ['suffix', 'end']],
    codeEditor: [['prefix', 'start'], ['value', 'value'],
      ['suffix', 'end']],
    miniChart: [['value', 'value'], ['suffix', 'end']],
    orgChart: [['caret', 'start',
      { closed: 'chevronRight', open: 'chevronDown' }],
      ['value', 'value']],
    chatThread: [['value', 'value'],
      ['suffix', 'end', { closed: 'send' }]],
    a11yToolbar: [['prefix', 'start', { closed: 'gear' }],
      ['value', 'value'], ['suffix', 'end']],
  };

  var END_GAP = 24;
  var findings = [];
  function push(rule, el, measured, expected, desc) {
    var r = el.getBoundingClientRect();
    findings.push({
      rule: rule, severity: 'error',
      selector: el.getAttribute('data-ds-kind') || el.className,
      bbox: { x: Math.round(r.x), y: Math.round(r.y),
        w: Math.round(r.width), h: Math.round(r.height) },
      measured: measured, expected: expected, desc: desc,
    });
  }
  function partsOf(host) {
    var hr = host.getBoundingClientRect();
    var out = [];
    host.querySelectorAll('[data-ds-part]').forEach(function (p) {
      var r = p.getBoundingClientRect();
      if (r.width <= 0 && r.height <= 0) return;
      out.push({
        part: p.getAttribute('data-ds-part'),
        centerX: r.x + r.width / 2 - hr.x,
        centerY: r.y + r.height / 2 - hr.y,
        width: r.width,
        icon: p.getAttribute('data-icon')
          || (p.querySelector('[data-icon]')
            ? p.querySelector('[data-icon]').getAttribute('data-icon')
            : null),
      });
    });
    return out;
  }
  var hosts = [];
  document.querySelectorAll('[data-ds-kind]').forEach(function (el) {
    hosts.push({
      el: el, kind: el.getAttribute('data-ds-kind'),
      mockOf: el.getAttribute('data-ds-mock-of'),
      state: el.getAttribute('data-ds-state') || 'closed',
      rect: el.getBoundingClientRect(), parts: partsOf(el),
    });
  });
  // Runtime fallback: Ant Design select/picker chưa gắn hook.
  document.querySelectorAll('.ant-select:not([data-ds-kind]),'
    + '.ant-picker:not([data-ds-kind])').forEach(function (el) {
    var kind = el.classList.contains('ant-picker')
      ? 'date-picker' : 'select';
    var hr = el.getBoundingClientRect();
    if (hr.width <= 0) return;
    var parts = [];
    var map = [['.ant-select-selection-search,.ant-select-selection-item,'
      + '.ant-picker-input', 'value'],
      ['.ant-select-clear,.ant-picker-clear', 'clear'],
      ['.ant-select-arrow,.ant-picker-suffix', 'suffix']];
    map.forEach(function (pair) {
      var p = el.querySelector(pair[0]);
      if (!p) return;
      var r = p.getBoundingClientRect();
      if (r.width <= 0) return;
      parts.push({ part: pair[1], centerX: r.x + r.width / 2 - hr.x,
        centerY: r.y + r.height / 2 - hr.y, width: r.width, icon: null });
    });
    hosts.push({ el: el, kind: kind, mockOf: null,
      state: el.classList.contains('ant-select-open') ? 'open' : 'closed',
      rect: hr, parts: parts });
  });
  hosts.forEach(function (h) {
    var spec = SPEC[h.mockOf || h.kind];
    if (!spec || h.el.hasAttribute('data-ds-exempt')) return;
    var idx = {};
    spec.forEach(function (s, i) { idx[s[0]] = i; });
    h.parts.forEach(function (p) {
      var slot = spec.filter(function (s) { return s[0] === p.part; })[0];
      if (!slot) return;
      if (slot[1] === 'end') {
        var gap = h.rect.width - (p.centerX + p.width / 2);
        var maxGap = p.part === 'clear' ? 48 : END_GAP;
        if (p.centerX < h.rect.width / 2 || gap > maxGap) {
          push('control-part-inline-anchor', h.el,
            p.part + ' centerX=' + Math.round(p.centerX)
              + ' gapEnd=' + Math.round(gap) + 'px hostW='
              + Math.round(h.rect.width),
            p.part + ' neo inline-end, gap <= ' + maxGap + 'px',
            'Part neo cuối nằm sai phía/gap (vd mũi tên dropdown trái)');
        }
      }
      if (slot[1] === 'start' && h.rect.width > 120
        && p.centerX > h.rect.width / 2) {
        push('control-part-inline-anchor', h.el,
          p.part + ' centerX=' + Math.round(p.centerX),
          p.part + ' neo inline-start', 'Part neo đầu nằm nửa cuối');
      }
      var want = slot[2] && (slot[2][h.state] || slot[2].closed);
      if (want && p.icon && p.icon !== want) {
        push('icon-direction-state', h.el,
          p.part + ' icon=' + p.icon + ' state=' + h.state,
          'icon=' + want, 'Icon sai hướng theo trạng thái');
      }
    });
    var ordered = h.parts.filter(function (p) { return p.part in idx; })
      .slice().sort(function (a, b) { return a.centerX - b.centerX; })
      .map(function (p) { return p.part; });
    var expected = ordered.slice()
      .sort(function (a, b) { return idx[a] - idx[b]; });
    if (ordered.join(',') !== expected.join(',')) {
      push('slot-order-visual-dom', h.el,
        'visual=' + ordered.join('>'), 'slot=' + expected.join('>'),
        'Thứ tự slot lệch quy chuẩn');
    }
  });
  // mock-runtime-parity
  hosts.filter(function (h) { return h.mockOf; }).forEach(function (mock) {
    var runtime = hosts.filter(function (h) {
      return !h.mockOf && h.kind === mock.mockOf && h.state === mock.state;
    })[0];
    if (!runtime) return;
    var seq = function (h) {
      return h.parts.slice()
        .sort(function (a, b) { return a.centerX - b.centerX; })
        .map(function (p) { return p.part; }).join(',');
    };
    if (seq(mock) !== seq(runtime)) {
      push('mock-runtime-parity', mock.el,
        'mock=' + seq(mock) + ' runtime=' + seq(runtime),
        'dãy slot mock khớp runtime', 'Mock canvas lệch runtime');
    }
  });
  return findings;
};
