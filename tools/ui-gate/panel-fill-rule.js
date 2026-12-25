// UI Gate deterministic linter: panel-fill (desktop).
// Inject cùng linter-real.js; findings cùng shape
// {rule, severity, selector, bbox, measured, expected}.
// Lõi hình học thuần mirror frontend/src/uiGatePanelFill.ts
// (test parity seeded giữ hai bản không drift); phần dưới thu
// thập candidate từ DOM thật.
//
// Khai báo tường minh bằng data attribute khi cần:
//   data-ui-gate-fill="panel|listview|card"  panel phải fill
//   data-ui-gate-auto-height                 card auto-height (miễn fill)
//   data-ui-gate-auto-width                  miễn inline-dead-gap
//   data-ui-gate-row="id"                    nhóm cùng hàng
//   data-ui-gate-column                      biên cột chứa panel
//   data-ui-gate-gutter="16"                 gutter cột
//   data-ui-gate-bottom-inset="16"           inset đáy shell
//   data-ui-gate-nested-scroll               vùng cuộn lồng chủ đích
//   data-ui-gate-scroll-away                 header/toolbar/pager cuộn theo chủ đích
//   data-ui-gate-footer / -footer-flow       footer neo đáy / footer flow
//   data-ui-gate-dead-area="canvas|preview|empty"
//   data-ui-gate-dead-area-reason="..."      lý do dead area 15-25%
(function () {
  'use strict';
  var T = {
    deviationWarnPx: 8, hardGapPx: 48, panelAsymmetryPx: 8,
    cardAsymmetryPx: 2, inlineGapSlackPx: 8, defaultGutterPx: 16,
    defaultBottomInsetPx: 16, deadAreaWarnRatio: 0.15,
    deadAreaErrorRatio: 0.25, emptyCenterTolerancePx: 24,
  };
  var SELECTORS = [
    '.hub-sidebar', '.hub-rbac-list', '.hub-split .hub-list',
    '.hub-oauth-split > .hub-list', '.audit-list-col',
    '.work-sidebar-wrap', '.work-listcol',
    '.inspect-side',
    '.design-model-scroll', '.design-home-panel',
    '.workspace-app-menu', '[data-testid="p1s-side-panel"]',
    '.rd-panel', '.rd-canvas',
  ];
  var EMPTY_SELECTORS = [
    '.empty-state', '.hub-empty-state', '.work-empty-state',
    '.lifecycle-empty-state', '.mock-empty-data', '.ant-empty',
  ];

  function bboxOf(x, y, w, h) {
    if (x === undefined || w === undefined) return undefined;
    return {
      x: Math.round(x), y: Math.round(y),
      w: Math.round(w), h: Math.round(h),
    };
  }
  function isUsable(c, viewportHeight) {
    var min = c.kind === 'card' ? 40 : 120;
    return c.visible && c.height > min && c.top < viewportHeight - min;
  }
  function isAutoHeightExempt(c) {
    return c.kind === 'card' && c.autoHeightDeclared === true;
  }
  function resolveExpectedBottom(c, viewportHeight, options) {
    if (c.expectedBottom !== undefined) return c.expectedBottom;
    if (c.siblingBottom !== undefined && c.siblingBottom > c.bottom) {
      return c.siblingBottom;
    }
    return viewportHeight - (options.bottomInsetPx !== undefined
      ? options.bottomInsetPx : T.defaultBottomInsetPx);
  }
  function fillApplies(c, hardGapPx) {
    if (isAutoHeightExempt(c)) return false;
    if (c.fillExpected !== undefined) return c.fillExpected;
    return c.scrollable || c.contentBottom > c.bottom + hardGapPx;
  }

  function evaluatePanelFill(candidates, viewportHeight, options) {
    options = options || {};
    var hardGapPx = options.hardGapPx !== undefined
      ? options.hardGapPx : T.hardGapPx;
    var findings = [];
    var usable = candidates.filter(function (c) {
      return isUsable(c, viewportHeight);
    });
    usable.forEach(function (c) {
      if (!fillApplies(c, hardGapPx)) return;
      var expectedBottom = resolveExpectedBottom(c, viewportHeight, options);
      var deviation = expectedBottom - c.bottom;
      if (deviation <= T.deviationWarnPx) return;
      var gapBelow = viewportHeight - c.bottom;
      findings.push({
        rule: 'panel-fill-viewport',
        severity: gapBelow > hardGapPx ? 'error' : 'warning',
        selector: c.selector,
        bbox: bboxOf(c.x, c.top, c.width, c.height),
        measured: 'bottom=' + Math.round(c.bottom)
          + ' lệch đáy kỳ vọng ' + Math.round(deviation) + 'px'
          + ' gapBelow=' + Math.round(gapBelow) + 'px'
          + ' contentBottom=' + Math.round(c.contentBottom),
        expected: 'đáy panel/listview lệch đường đáy kỳ vọng <= '
          + T.deviationWarnPx + 'px (trống dưới > ' + hardGapPx
          + 'px là lỗi cứng, trừ card auto-height khai báo)',
      });
    });
    var rows = {};
    usable.forEach(function (c) {
      if (isAutoHeightExempt(c)) return;
      var rowId = c.rowId || 'default';
      if (!rows[rowId]) rows[rowId] = [];
      rows[rowId].push(c);
    });
    Object.keys(rows).forEach(function (rowId) {
      var row = rows[rowId];
      if (row.length < 2) return;
      var rowExpected = Math.max.apply(null, row.map(function (c) {
        return resolveExpectedBottom(c, viewportHeight, options);
      }));
      var bottoms = row.map(function (c) {
        return Math.min(c.bottom, rowExpected);
      });
      var max = Math.max.apply(null, bottoms);
      var allCards = row.every(function (c) { return c.kind === 'card'; });
      if (!allCards && max < rowExpected - T.deviationWarnPx) return;
      row.forEach(function (c, i) {
        var diff = max - bottoms[i];
        var tolerance = c.kind === 'card'
          ? T.cardAsymmetryPx : T.panelAsymmetryPx;
        if (diff <= tolerance) return;
        findings.push({
          rule: 'panel-bottom-asymmetry',
          severity: diff > hardGapPx ? 'error' : 'warning',
          selector: c.selector,
          bbox: bboxOf(c.x, c.top, c.width, c.height),
          measured: 'bottom=' + Math.round(bottoms[i])
            + ' lệch đáy ' + (c.kind === 'card' ? 'card' : 'panel')
            + ' cao nhất cùng hàng ' + Math.round(diff) + 'px',
          expected: 'đáy '
            + (c.kind === 'card' ? 'card cùng hàng' : 'panel kề nhau')
            + ' lệch nhau <= ' + tolerance + 'px',
        });
      });
    });
    return findings;
  }

  function evaluatePanelInlineDeadGap(candidates, options) {
    options = options || {};
    var findings = [];
    candidates.forEach(function (c) {
      if (!c.visible || c.autoWidthDeclared) return;
      if (c.x === undefined || c.width === undefined
        || c.columnLeft === undefined || c.columnRight === undefined) return;
      var gutter = c.gutterPx !== undefined ? c.gutterPx
        : (options.gutterPx !== undefined
          ? options.gutterPx : T.defaultGutterPx);
      var allowed = gutter + T.inlineGapSlackPx;
      var leftGap = c.x - c.columnLeft;
      var rightGap = c.columnRight - (c.x + c.width);
      var excess = Math.max(leftGap, rightGap) - allowed;
      if (excess <= 0) return;
      findings.push({
        rule: 'panel-inline-dead-gap',
        severity: excess > T.hardGapPx ? 'error' : 'warning',
        selector: c.selector,
        bbox: bboxOf(c.x, c.top, c.width, c.height),
        measured: 'gap trái=' + Math.round(leftGap) + 'px'
          + ' gap phải=' + Math.round(rightGap) + 'px'
          + ' gutter=' + gutter + 'px',
        expected: 'gap ngang mỗi bên <= gutter + '
          + T.inlineGapSlackPx + 'px (panel fill cột chứa nó)',
      });
    });
    return findings;
  }

  function evaluateScrollRegionOwnership(candidates) {
    var findings = [];
    candidates.forEach(function (c) {
      if (!c.visible) return;
      var scrollable = c.regions.filter(function (r) { return r.scrollable; });
      var mains = scrollable.filter(function (r) { return r.kind === 'main'; });
      var undeclared = scrollable.filter(function (r) {
        return !r.declaredNested && r.kind !== 'header'
          && r.kind !== 'toolbar' && r.kind !== 'pager'
          && r.kind !== 'footer';
      });
      if (mains.length > 1 || undeclared.length > 1) {
        var offenders = mains.length > 1 ? mains : undeclared;
        findings.push({
          rule: 'scroll-region-ownership', severity: 'error',
          selector: c.selector,
          measured: offenders.length + ' vùng cuộn chưa khai báo lồng: '
            + offenders.map(function (r) { return r.selector; }).join(', '),
          expected: 'một vùng cuộn chính/panel; vùng cuộn lồng'
            + ' khai báo data-ui-gate-nested-scroll',
        });
      } else if (c.contentOverflows && undeclared.length === 0) {
        findings.push({
          rule: 'scroll-region-ownership', severity: 'error',
          selector: c.selector,
          measured: 'nội dung tràn chiều cao nhưng không có vùng cuộn chính',
          expected: 'một vùng cuộn chính/panel khi nội dung tràn',
        });
      }
      c.regions.forEach(function (r) {
        if ((r.kind === 'header' || r.kind === 'toolbar'
          || r.kind === 'pager')
          && r.insideMainScroll && !r.declaredScrollAway) {
          findings.push({
            rule: 'scroll-region-ownership', severity: 'error',
            selector: r.selector,
            measured: r.kind + ' nằm trong vùng cuộn chính của ' + c.selector,
            expected: 'header/toolbar/pager đứng yên ngoài vùng cuộn chính',
          });
        }
      });
    });
    return findings;
  }

  function evaluateEmptyInFillRegion(candidates) {
    var findings = [];
    candidates.forEach(function (c) {
      if (!c.visible || !c.soleContent) return;
      var region = c.region;
      var empty = c.empty;
      if (region.width <= 0 || region.height < 120) return;
      var overflowX = Math.max(region.x - empty.x,
        (empty.x + empty.width) - (region.x + region.width));
      var overflowY = Math.max(region.y - empty.y,
        (empty.y + empty.height) - (region.y + region.height));
      if (overflowX > 1 || overflowY > 1) {
        findings.push({
          rule: 'empty-in-fill-region', severity: 'error',
          selector: c.selector,
          bbox: bboxOf(empty.x, empty.y, empty.width, empty.height),
          measured: 'tràn vùng fill x=' + Math.round(overflowX) + 'px'
            + ' y=' + Math.round(overflowY) + 'px',
          expected: 'empty state nằm trọn trong vùng fill',
        });
        return;
      }
      var dx = (empty.x + empty.width / 2) - (region.x + region.width / 2);
      var dy = (empty.y + empty.height / 2)
        - (region.y + region.height / 2);
      var tolX = Math.max(T.emptyCenterTolerancePx, region.width * 0.1);
      var tolY = Math.max(T.emptyCenterTolerancePx, region.height * 0.1);
      if (Math.abs(dx) > tolX || Math.abs(dy) > tolY) {
        findings.push({
          rule: 'empty-in-fill-region', severity: 'warning',
          selector: c.selector,
          bbox: bboxOf(empty.x, empty.y, empty.width, empty.height),
          measured: 'lệch tâm vùng fill dx=' + Math.round(dx) + 'px'
            + ' dy=' + Math.round(dy) + 'px'
            + ' vùng=' + Math.round(region.width) + 'x'
            + Math.round(region.height),
          expected: 'tâm empty state lệch tâm vùng fill <= max('
            + T.emptyCenterTolerancePx + 'px, 10% cạnh)',
        });
      }
    });
    return findings;
  }

  function evaluateFooterAnchor(candidates) {
    var findings = [];
    candidates.forEach(function (c) {
      if (!c.visible || c.flowDeclared) return;
      var expectedBottom = c.expectedBottom !== undefined
        ? c.expectedBottom : c.panelBottom;
      var gap = expectedBottom - c.footerBottom;
      var overflow = c.footerBottom - c.panelBottom;
      var problems = [];
      if (gap > T.deviationWarnPx) {
        problems.push('đáy footer cách đáy kỳ vọng '
          + Math.round(gap) + 'px');
      }
      if (overflow > 2) {
        problems.push('footer tràn khỏi panel '
          + Math.round(overflow) + 'px');
      }
      if (c.scrollsWithContent) problems.push('footer cuộn theo nội dung');
      if (problems.length === 0) return;
      findings.push({
        rule: 'footer-anchor',
        severity: gap > T.hardGapPx || overflow > 2
          || c.scrollsWithContent ? 'error' : 'warning',
        selector: c.selector,
        bbox: c.rect
          ? bboxOf(c.rect.x, c.rect.y, c.rect.width, c.rect.height)
          : undefined,
        measured: problems.join('; '),
        expected: 'footer neo đáy panel, lệch <= '
          + T.deviationWarnPx + 'px, không cuộn theo',
      });
    });
    return findings;
  }

  function evaluateDeadAreaBudget(candidates) {
    var findings = [];
    candidates.forEach(function (c) {
      if (!c.visible) return;
      var area = c.region.width * c.region.height;
      if (area <= 0) return;
      var ratio = c.deadAreaPx / area;
      var pct = (ratio * 100).toFixed(1) + '%';
      if (ratio > T.deadAreaErrorRatio) {
        if (c.exemptKind) return;
        findings.push({
          rule: 'dead-area-budget', severity: 'error',
          selector: c.selector,
          bbox: bboxOf(c.region.x, c.region.y,
            c.region.width, c.region.height),
          measured: 'dead area ' + pct + ' diện tích vùng',
          expected: 'dead area <= 25% trừ canvas/preview/empty chủ đích'
            + ' khai báo data-ui-gate-dead-area',
        });
      } else if (ratio > T.deadAreaWarnRatio) {
        if (c.declaredReason || c.exemptKind) return;
        findings.push({
          rule: 'dead-area-budget', severity: 'warning',
          selector: c.selector,
          bbox: bboxOf(c.region.x, c.region.y,
            c.region.width, c.region.height),
          measured: 'dead area ' + pct
            + ' diện tích vùng, chưa khai báo lý do',
          expected: 'dead area > 15% cần lý do khai báo'
            + ' data-ui-gate-dead-area-reason',
        });
      }
    });
    return findings;
  }

  function evaluatePanelLayout(candidates, viewportHeight, options) {
    var findings = evaluatePanelFill(candidates, viewportHeight, options)
      .concat(evaluatePanelInlineDeadGap(candidates, options));
    candidates.forEach(function (c) {
      if (c.scroll) {
        findings = findings.concat(evaluateScrollRegionOwnership([{
          selector: c.selector, visible: c.visible,
          contentOverflows: c.scroll.contentOverflows,
          regions: c.scroll.regions,
        }]));
      }
      if (c.footers) {
        findings = findings.concat(evaluateFooterAnchor(c.footers));
      }
      if (c.empties) {
        findings = findings.concat(evaluateEmptyInFillRegion(c.empties));
      }
      if (c.deadArea) {
        findings = findings.concat(evaluateDeadAreaBudget([{
          selector: c.selector, visible: c.visible,
          region: c.deadArea.region, deadAreaPx: c.deadArea.deadAreaPx,
          declaredReason: c.deadArea.declaredReason,
          exemptKind: c.deadArea.exemptKind,
        }]));
      }
    });
    return findings;
  }

  // ---- Thu thập candidate từ DOM thật ----
  function label(el) {
    var s = el.tagName ? el.tagName.toLowerCase() : 'element';
    if (el.id) s += '#' + el.id;
    if (el.className && typeof el.className === 'string') {
      var classes = el.className.trim().split(/\s+/).slice(0, 3);
      if (classes[0]) s += '.' + classes.join('.');
    }
    return s;
  }
  function isVisible(el, r) {
    var s = getComputedStyle(el);
    return r.width > 0 && r.height > 0 && s.display !== 'none'
      && s.visibility !== 'hidden';
  }
  function hasAttr(el, name) {
    return el.hasAttribute && el.hasAttribute(name)
      && el.getAttribute(name) !== 'false';
  }
  function numAttr(el, name) {
    if (!el.hasAttribute || !el.hasAttribute(name)) return undefined;
    var v = parseFloat(el.getAttribute(name));
    return isNaN(v) ? undefined : v;
  }
  function isScrollableY(el) {
    var s = getComputedStyle(el);
    return (s.overflowY === 'auto' || s.overflowY === 'scroll'
      || s.overflowY === 'overlay')
      && el.scrollHeight > el.clientHeight + 1;
  }
  function regionKind(el) {
    var declared = el.getAttribute
      && el.getAttribute('data-ui-gate-region');
    if (declared) return declared;
    var cls = typeof el.className === 'string' ? el.className : '';
    var tag = el.tagName ? el.tagName.toLowerCase() : '';
    if (tag === 'header' || /(^|[-_ ])header($|[-_ ])/.test(cls)) {
      return 'header';
    }
    if (/(^|[-_ ])(toolbar|command-?bar)($|[-_ ])/.test(cls)) {
      return 'toolbar';
    }
    if (/(pager|pagination)/.test(cls)) return 'pager';
    if (tag === 'footer' || /(^|[-_ ])footer($|[-_ ])/.test(cls)) {
      return 'footer';
    }
    return 'nested';
  }
  // Vùng cuộn dọc chứa el trong panel, tính cả chính panel:
  // header/footer con trực tiếp của panel tự cuộn vẫn cuộn theo
  // nội dung (sticky/fixed được miễn ở chỗ gọi qua staysPut).
  function scrollAncestorBetween(el, panel) {
    var node = el.parentElement;
    while (node) {
      if (isScrollableY(node)) return node;
      if (node === panel) break;
      node = node.parentElement;
    }
    return null;
  }
  function depthBelow(el, panel) {
    var depth = 0;
    var node = el;
    while (node && node !== panel) {
      depth += 1;
      node = node.parentElement;
    }
    return node === panel ? depth : Infinity;
  }
  function staysPut(el) {
    var pos = getComputedStyle(el).position;
    return pos === 'sticky' || pos === 'fixed';
  }

  function collectCandidates() {
    var docBottom = Math.max(
      document.documentElement.scrollHeight,
      document.body ? document.body.scrollHeight : 0,
    );
    var seen = new Set();
    var panels = [];
    SELECTORS.concat(['[data-ui-gate-fill]']).forEach(function (selector) {
      document.querySelectorAll(selector).forEach(function (el) {
        if (seen.has(el)) return;
        seen.add(el);
        panels.push({ el: el, selector: selector });
      });
    });
    var parentIds = [];
    function parentId(el) {
      var parent = el.parentElement;
      var idx = parentIds.indexOf(parent);
      if (idx < 0) {
        parentIds.push(parent);
        idx = parentIds.length - 1;
      }
      return 'parent-' + idx;
    }
    return panels.map(function (entry) {
      var el = entry.el;
      var r = el.getBoundingClientRect();
      var declaredKind = el.getAttribute
        && el.getAttribute('data-ui-gate-fill');
      var kind = declaredKind === 'card' || declaredKind === 'listview'
        || declaredKind === 'panel' ? declaredKind
        : (/list/.test(entry.selector) ? 'listview' : 'panel');
      var siblingBottom;
      var parent = el.parentElement;
      var visibleSiblings = 0;
      if (parent) {
        Array.prototype.forEach.call(parent.children, function (sib) {
          if (sib === el) return;
          var sr = sib.getBoundingClientRect();
          if (!isVisible(sib, sr)) return;
          visibleSiblings += 1;
          siblingBottom = siblingBottom === undefined
            ? sr.bottom : Math.max(siblingBottom, sr.bottom);
        });
      }
      var bottomInset = numAttr(el, 'data-ui-gate-bottom-inset');
      var candidate = {
        selector: entry.selector === '[data-ui-gate-fill]'
          ? label(el) : entry.selector,
        kind: kind,
        x: r.x, top: r.top, width: r.width, height: r.height,
        bottom: r.bottom,
        visible: isVisible(el, r),
        contentBottom: Math.max(
          siblingBottom || r.bottom, docBottom - scrollY),
        scrollable: isScrollableY(el),
        rowId: (el.getAttribute && el.getAttribute('data-ui-gate-row'))
          || (kind === 'card'
            ? parentId(el) + '@' + Math.round(r.top / 4)
            : parentId(el)),
        fillExpected: hasAttr(el, 'data-ui-gate-fill') ? true : undefined,
        autoHeightDeclared: hasAttr(el, 'data-ui-gate-auto-height'),
        autoWidthDeclared: hasAttr(el, 'data-ui-gate-auto-width'),
        expectedBottom: bottomInset !== undefined
          ? innerHeight - bottomInset : undefined,
        siblingBottom: siblingBottom !== undefined
          && siblingBottom <= innerHeight ? siblingBottom : undefined,
        gutterPx: numAttr(el, 'data-ui-gate-gutter'),
      };

      // Inline dead gap: chỉ khi đo được biên cột chắc chắn.
      var column = el.closest
        ? el.closest('[data-ui-gate-column]') : null;
      if (column && column !== el) {
        var cr = column.getBoundingClientRect();
        candidate.columnLeft = cr.left;
        candidate.columnRight = cr.right;
      } else if (parent && visibleSiblings === 0) {
        var pr = parent.getBoundingClientRect();
        var ps = getComputedStyle(parent);
        candidate.columnLeft = pr.left
          + (parseFloat(ps.borderLeftWidth) || 0);
        candidate.columnRight = pr.right
          - (parseFloat(ps.borderRightWidth) || 0);
        if (candidate.gutterPx === undefined) {
          var gap = parseFloat(ps.columnGap);
          if (!isNaN(gap)) candidate.gutterPx = gap;
        }
      }

      candidate.scroll = collectScroll(el, candidate);
      candidate.footers = collectFooters(el, r);
      candidate.empties = collectEmpties(el, r);
      candidate.deadArea = collectDeadArea(el, r);
      return candidate;
    });
  }

  function collectScroll(panel, candidate) {
    var regions = [];
    if (isScrollableY(panel)) {
      regions.push({
        selector: candidate.selector, kind: 'main', scrollable: true,
      });
    }
    var descendants = panel.querySelectorAll('*');
    var count = Math.min(descendants.length, 3000);
    for (var i = 0; i < count; i += 1) {
      var el = descendants[i];
      // Vùng thuộc panel lồng bên trong do panel đó tự xét.
      if (el.closest && el.closest('[data-ui-gate-fill]')
        && el.closest('[data-ui-gate-fill]') !== panel) continue;
      var kind = regionKind(el);
      if (isScrollableY(el)) {
        var r = el.getBoundingClientRect();
        if (!isVisible(el, r)) continue;
        regions.push({
          selector: label(el),
          kind: hasAttr(el, 'data-ui-gate-scroll-region')
            ? 'main' : (kind === 'nested' ? 'nested' : kind),
          scrollable: true,
          declaredNested: hasAttr(el, 'data-ui-gate-nested-scroll'),
        });
      } else if ((kind === 'header' || kind === 'toolbar'
        || kind === 'pager')
        && (hasAttr(el, 'data-ui-gate-region')
          || depthBelow(el, panel) <= 2)) {
        // Chỉ chrome của panel (con/cháu trực tiếp hoặc khai báo);
        // table-header/card-header sâu bên trong không phải chrome.
        var hr = el.getBoundingClientRect();
        if (!isVisible(el, hr)) continue;
        regions.push({
          selector: label(el), kind: kind, scrollable: false,
          insideMainScroll: !staysPut(el)
            && scrollAncestorBetween(el, panel) !== null,
          declaredScrollAway: hasAttr(el, 'data-ui-gate-scroll-away'),
        });
      }
    }
    return {
      contentOverflows: panel.scrollHeight > panel.clientHeight + 1
        || regions.some(function (x) { return x.scrollable; }),
      regions: regions,
    };
  }

  function collectFooters(panel, panelRect) {
    var footers = [];
    var seen = new Set();
    var style = getComputedStyle(panel);
    var expectedBottom = panelRect.bottom
      - (parseFloat(style.paddingBottom) || 0)
      - (parseFloat(style.borderBottomWidth) || 0);
    panel.querySelectorAll(
      '[data-ui-gate-footer], footer, [class*="-footer"],'
      + ' [class*="pager"], [class*="pagination"]',
    ).forEach(function (el) {
      if (seen.has(el)) return;
      seen.add(el);
      if (el.closest && el.closest('[data-ui-gate-fill]')
        && el.closest('[data-ui-gate-fill]') !== panel) return;
      if (!hasAttr(el, 'data-ui-gate-footer')
        && depthBelow(el, panel) > 2) return;
      var r = el.getBoundingClientRect();
      if (!isVisible(el, r)) return;
      footers.push({
        selector: label(el),
        visible: true,
        footerBottom: r.bottom,
        panelBottom: panelRect.bottom,
        expectedBottom: expectedBottom,
        scrollsWithContent: !staysPut(el)
          && scrollAncestorBetween(el, panel) !== null,
        flowDeclared: hasAttr(el, 'data-ui-gate-footer-flow'),
        rect: { x: r.x, y: r.y, width: r.width, height: r.height },
      });
    });
    return footers;
  }

  function collectEmpties(panel, panelRect) {
    var empties = [];
    var seen = new Set();
    EMPTY_SELECTORS.forEach(function (selector) {
      panel.querySelectorAll(selector).forEach(function (el) {
        if (seen.has(el)) return;
        seen.add(el);
        // Empty là con trực tiếp của panel đã có empty-in-grid xét
        // theo container cha; rule này xét empty trong wrapper con
        // so với cả vùng fill, tránh đếm trùng một lỗi hai rule.
        if (el.parentElement === panel) return;
        var ancestor = el.parentElement;
        var nestedCard = false;
        while (ancestor && ancestor !== panel) {
          var aCls = typeof ancestor.className === 'string'
            ? ancestor.className : '';
          if (/(^|[-_ ])card($|[-_ ])/.test(aCls)
            || hasAttr(ancestor, 'data-ui-gate-fill')) {
            nestedCard = true;
            break;
          }
          ancestor = ancestor.parentElement;
        }
        if (nestedCard) return;
        var r = el.getBoundingClientRect();
        if (!isVisible(el, r)) return;
        var sole = true;
        if (el.parentElement) {
          Array.prototype.forEach.call(
            el.parentElement.children, function (sib) {
              if (sib === el) return;
              if (isVisible(sib, sib.getBoundingClientRect())) {
                sole = false;
              }
            });
        }
        empties.push({
          selector: selector, visible: true, soleContent: sole,
          region: {
            x: panelRect.x, y: panelRect.y,
            width: panelRect.width, height: panelRect.height,
          },
          empty: { x: r.x, y: r.y, width: r.width, height: r.height },
        });
      });
    });
    return empties;
  }

  // Dead area DOM là ước lượng dải trống đáy: từ đáy nội dung thật
  // cuối cùng tới đáy content-box của panel. Nội dung cuộn được coi
  // như fill (dead area 0). Vùng nhỏ < 240x240 không xét ở adapter
  // vì padding chiếm tỉ lệ lớn; lõi thuần vẫn xét khi đo tường minh.
  function collectDeadArea(panel, panelRect) {
    if (panelRect.width < 240 || panelRect.height < 240) return undefined;
    var style = getComputedStyle(panel);
    var contentBottom = panelRect.bottom
      - (parseFloat(style.paddingBottom) || 0)
      - (parseFloat(style.borderBottomWidth) || 0);
    var contentWidth = panelRect.width
      - (parseFloat(style.paddingLeft) || 0)
      - (parseFloat(style.paddingRight) || 0);
    var region = {
      x: panelRect.x, y: panelRect.y,
      width: panelRect.width, height: panelRect.height,
    };
    var declared = panel.getAttribute
      && panel.getAttribute('data-ui-gate-dead-area');
    var exemptKind = declared === 'canvas' || declared === 'preview'
      || declared === 'empty' ? declared : undefined;
    var base = {
      region: region,
      declaredReason: panel.getAttribute
        && panel.getAttribute('data-ui-gate-dead-area-reason') || undefined,
      exemptKind: exemptKind,
    };
    if (isScrollableY(panel)) {
      base.deadAreaPx = 0;
      return base;
    }
    var descendants = panel.querySelectorAll('*');
    if (descendants.length > 3000) return undefined;
    var lastBottom = null;
    var hasEmpty = false;
    for (var i = 0; i < descendants.length; i += 1) {
      var el = descendants[i];
      var r = el.getBoundingClientRect();
      if (!isVisible(el, r)) continue;
      var tag = el.tagName ? el.tagName.toLowerCase() : '';
      if (tag === 'canvas' || hasAttr(el, 'data-ui-gate-canvas')) {
        if (r.width * r.height >= panelRect.width * panelRect.height * 0.5
          && !base.exemptKind) {
          base.exemptKind = 'canvas';
        }
      }
      var cls = typeof el.className === 'string' ? el.className : '';
      if (EMPTY_SELECTORS.some(function (s) {
        return cls.split(/\s+/).indexOf(s.slice(1)) >= 0;
      })) {
        hasEmpty = true;
        continue;
      }
      if (regionKind(el) === 'footer' || regionKind(el) === 'pager') {
        continue;
      }
      var ownText = Array.prototype.some.call(el.childNodes, function (n) {
        return n.nodeType === 3 && n.textContent.trim().length > 0;
      });
      var leaf = ownText || ['button', 'input', 'select', 'textarea',
        'img', 'canvas', 'svg', 'a'].indexOf(tag) >= 0;
      if (!leaf) continue;
      lastBottom = lastBottom === null
        ? r.bottom : Math.max(lastBottom, r.bottom);
    }
    if (hasEmpty && !base.exemptKind) {
      // Có empty state trong vùng: khoảng trống là empty chủ đích,
      // độ căn giữa do empty-in-fill-region xét riêng.
      base.exemptKind = 'empty';
    }
    var deadHeight = lastBottom === null
      ? contentBottom - panelRect.top
      : Math.max(0, contentBottom - lastBottom);
    base.deadAreaPx = deadHeight * Math.max(0, contentWidth);
    return base;
  }

  var api = {
    thresholds: T,
    selectors: SELECTORS,
    evaluatePanelFill: evaluatePanelFill,
    evaluatePanelInlineDeadGap: evaluatePanelInlineDeadGap,
    evaluateScrollRegionOwnership: evaluateScrollRegionOwnership,
    evaluateEmptyInFillRegion: evaluateEmptyInFillRegion,
    evaluateFooterAnchor: evaluateFooterAnchor,
    evaluateDeadAreaBudget: evaluateDeadAreaBudget,
    evaluatePanelLayout: evaluatePanelLayout,
    collectCandidates: collectCandidates,
  };
  if (typeof window !== 'undefined') {
    window.UIGatePanelFillEvaluate = api;
    window.UIGatePanelFillLint = function () {
      if (innerWidth <= 900) return [];
      return evaluatePanelLayout(collectCandidates(), innerHeight);
    };
  }
  if (typeof module !== 'undefined' && module.exports) {
    module.exports = api;
  }
})();
