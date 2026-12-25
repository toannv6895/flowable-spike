// UI Gate properties-panel rule (desktop) — adapter DOM.
// Lõi thuần mirror frontend/src/uiGateProperties.ts (test seeded
// giữ hai bản không drift về rule id/ngưỡng). Inject vào trang
// thật rồi gọi window.UIGatePropertiesLint() -> findings[].
// Panel khai báo bằng data attribute:
//   [data-ui-gate-properties]            panel
//   [data-ui-gate-prop-identity]         header định danh đối tượng
//   [data-ui-gate-prop-search]           ô tìm kiếm thuộc tính
//   [data-ui-gate-prop-section="data"]   section (id taxonomy)
//   [data-ui-gate-prop="data.field"]     hàng thuộc tính
//   data-ui-gate-prop-changed/-marker/-reset/-expression/-fx
//   data-ui-gate-prop-field-type / -format-kind
//   data-ui-gate-prop-sync-duplicate     trùng control đồng bộ
//   [data-ui-gate-prop-format-preview]   xem trước mẫu định dạng
//   data-ui-gate-prop-fill               panel fill có chủ đích
(function () {
  var TAXONOMY = ['content', 'data', 'value-format', 'text',
    'appearance', 'border-fill', 'layout', 'visibility',
    'conditional', 'action', 'advanced'];
  var FORMAT_KINDS = {
    text: ['text'],
    number: ['number', 'percent', 'scientific', 'custom'],
    currency: ['currency', 'number', 'custom'],
    date: ['date', 'custom'],
    datetime: ['datetime', 'date', 'time', 'custom'],
    boolean: ['boolean', 'custom'],
  };
  var T = {
    searchRequiredProperties: 24, searchRequiredSections: 5,
    gridTolerancePx: 2, orphanHeadingMinSpacePx: 44,
    bottomVoidMaxPx: 96,
  };

  function evaluate(panel) {
    var findings = [];
    if (!panel.visible) return findings;
    var sel = panel.selector;
    function add(rule, severity, selector, measured, expected) {
      findings.push({ rule: rule, severity: severity,
        selector: selector, measured: measured, expected: expected });
    }
    var sections = panel.sections.filter(function (s) { return s.visible; });
    var props = panel.properties.filter(function (p) { return p.visible; });

    if (!panel.hasObjectIdentity) {
      add('properties-object-identity', 'error', sel,
        'header panel thiếu tên/loại đối tượng đang chọn',
        'header hiện tên + loại đối tượng (breadcrumb khi lồng cấp)');
    }

    var seen = {}, lastOrder = -1;
    sections.forEach(function (section) {
      if (seen[section.id]) {
        add('properties-section-taxonomy', 'error', sel,
          'section "' + section.id + '" xuất hiện hai lần',
          'mỗi section một lần duy nhất trong panel');
        return;
      }
      seen[section.id] = true;
      var idx = TAXONOMY.indexOf(section.id);
      if (idx === -1) {
        add('properties-section-taxonomy', 'warning', sel,
          'section "' + section.id + '" ngoài taxonomy chuẩn',
          'section thuộc taxonomy chuẩn hoặc khai báo extraSectionIds');
        return;
      }
      if (idx < lastOrder) {
        add('properties-section-taxonomy', 'warning', sel,
          'section "' + section.id + '" sai thứ tự taxonomy',
          'thứ tự: nội dung/dữ liệu → định dạng → trình bày'
            + ' → bố cục → điều kiện → hành động → nâng cao');
      }
      lastOrder = Math.max(lastOrder, idx);
    });

    if (!panel.hasSearch
      && (props.length > T.searchRequiredProperties
        || sections.length >= T.searchRequiredSections)) {
      add('properties-search-when-long', 'error', sel,
        props.length + ' thuộc tính / ' + sections.length
          + ' section mà không có ô tìm kiếm',
        'search bắt buộc khi > ' + T.searchRequiredProperties
          + ' thuộc tính hoặc >= ' + T.searchRequiredSections + ' section');
    }

    props.forEach(function (prop) {
      if (prop.changed && (!prop.hasChangedMarker || !prop.hasReset)) {
        add('properties-changed-marker-reset', 'error', sel,
          '"' + prop.id + '" đã đổi khỏi mặc định nhưng thiếu'
            + (prop.hasChangedMarker ? '' : ' marker')
            + (prop.hasReset ? '' : ' reset'),
          'thuộc tính đã đổi có marker nhìn thấy + reset về mặc định');
      }
      if (prop.expression && !prop.hasFxMarker) {
        add('properties-expression-marker', 'error', sel,
          '"' + prop.id + '" gắn biểu thức nhưng không có marker fx',
          'binding biểu thức có marker fx phân biệt với giá trị hằng');
      }
      if (prop.fieldType && prop.formatKind
        && FORMAT_KINDS[prop.fieldType]
        && FORMAT_KINDS[prop.fieldType].indexOf(prop.formatKind) === -1) {
        add('properties-type-driven-format', 'error', sel,
          'field kiểu ' + prop.fieldType + ' hiện định dạng "'
            + prop.formatKind + '"',
          'định dạng theo kiểu dữ liệu: '
            + FORMAT_KINDS[prop.fieldType].join('/'));
      }
    });

    sections.forEach(function (section) {
      var changed = props.some(function (p) {
        return p.sectionId === section.id && p.changed;
      });
      if (changed && !section.hasSectionReset) {
        add('properties-changed-marker-reset', 'warning', sel,
          'section "' + section.id + '" có thuộc tính đã đổi'
            + ' nhưng không reset được cả section',
          'reset theo cấp: thuộc tính / section / toàn panel');
      }
      if (section.headingVisible && section.visibleRows === 0
        && section.spaceBelowHeadingPx !== undefined
        && section.spaceBelowHeadingPx < T.orphanHeadingMinSpacePx) {
        add('properties-orphan-heading', 'warning', sel,
          'heading "' + section.id + '" ở đáy, dưới còn '
            + Math.round(section.spaceBelowHeadingPx) + 'px, 0 hàng',
          'heading không đứng một mình cuối vùng cuộn'
            + ' (sticky heading hoặc cuộn kèm hàng đầu)');
      }
    });

    var gridRows = props.filter(function (p) { return p.label && p.control; });
    if (gridRows.length > 1) {
      function spread(values) {
        return Math.max.apply(null, values) - Math.min.apply(null, values);
      }
      [['x label', gridRows.map(function (p) { return p.label.x; })],
       ['rộng label', gridRows.map(function (p) { return p.label.width; })],
       ['x control', gridRows.map(function (p) { return p.control.x; })],
       ['cao control', gridRows.map(function (p) { return p.control.height; })],
      ].forEach(function (check) {
        var value = spread(check[1]);
        if (value > T.gridTolerancePx) {
          add('properties-label-control-grid', 'warning', sel,
            check[0] + ' lệch ' + Math.round(value) + 'px giữa các hàng',
            'một lưới label/control duy nhất, lệch <= '
              + T.gridTolerancePx + 'px');
        }
      });
    }

    var byId = {};
    props.forEach(function (p) {
      byId[p.id] = (byId[p.id] || []).concat([p]);
    });
    Object.keys(byId).forEach(function (id) {
      var rows = byId[id];
      if (rows.length > 1
        && !rows.every(function (r) { return r.declaredSyncDuplicate; })) {
        add('properties-duplicate-control', 'error', sel,
          '"' + id + '" có ' + rows.length + ' control cùng hiện',
          'một thuộc tính một control; trùng quick/panel phải khai báo'
            + ' đồng bộ hai chiều');
      }
    });

    if (!panel.declaredFill
      && panel.lastRowBottom !== undefined
      && panel.panelContentBottom !== undefined) {
      var voidPx = panel.panelContentBottom - panel.lastRowBottom;
      if (voidPx > T.bottomVoidMaxPx) {
        add('properties-bottom-void', 'warning', sel,
          'trống đáy panel ' + Math.round(voidPx) + 'px sau hàng cuối',
          'trống đáy <= ' + T.bottomVoidMaxPx + 'px hoặc khai báo fill'
            + ' (section gập, footer neo, nội dung giãn có chủ đích)');
      }
    }

    (panel.iconButtons || []).forEach(function (button) {
      if (!button.ariaLabel || !button.tooltip) {
        add('properties-icon-affordance', 'error', button.selector,
          'nút icon thiếu' + (button.ariaLabel ? '' : ' aria-label')
            + (button.tooltip ? '' : ' tooltip'),
          'nút icon-only có aria-label + tooltip, nghĩa đoán được'
            + ' không cần hover');
      }
    });

    var hasFormat = sections.some(function (s) {
      return s.id === 'value-format';
    }) || props.some(function (p) { return p.formatKind; });
    if (hasFormat && !panel.hasFormatPreview) {
      add('properties-format-preview', 'warning', sel,
        'có định dạng giá trị nhưng không xem trước mẫu',
        'định dạng số/tiền/ngày kèm mẫu hiển thị cập nhật theo lựa chọn');
    }

    return findings;
  }

  function visible(el) {
    var rect = el.getBoundingClientRect();
    var style = window.getComputedStyle(el);
    return rect.width > 0 && rect.height > 0
      && style.display !== 'none' && style.visibility !== 'hidden';
  }

  function collect(panelEl) {
    var panelRect = panelEl.getBoundingClientRect();
    var sections = Array.prototype.map.call(
      panelEl.querySelectorAll('[data-ui-gate-prop-section]'),
      function (el) {
        var rows = el.querySelectorAll('[data-ui-gate-prop]');
        var visibleRows = Array.prototype.filter.call(rows, visible).length;
        var heading = el.querySelector(
          '[data-ui-gate-prop-section-heading]') || el.firstElementChild;
        var headingRect = heading ? heading.getBoundingClientRect() : null;
        return {
          id: el.getAttribute('data-ui-gate-prop-section'),
          title: heading ? heading.textContent.trim() : '',
          visible: visible(el),
          visibleRows: visibleRows,
          headingVisible: heading ? visible(heading) : false,
          spaceBelowHeadingPx: headingRect
            ? panelRect.bottom - headingRect.bottom : undefined,
          hasSectionReset: !!el.querySelector(
            '[data-ui-gate-prop-section-reset]'),
        };
      });
    var properties = Array.prototype.map.call(
      panelEl.querySelectorAll('[data-ui-gate-prop]'),
      function (el) {
        var sectionEl = el.closest('[data-ui-gate-prop-section]');
        var labelEl = el.querySelector('[data-ui-gate-prop-label]');
        var controlEl = el.querySelector('[data-ui-gate-prop-control]');
        var labelRect = labelEl ? labelEl.getBoundingClientRect() : null;
        var controlRect = controlEl
          ? controlEl.getBoundingClientRect() : null;
        return {
          id: el.getAttribute('data-ui-gate-prop'),
          sectionId: sectionEl
            ? sectionEl.getAttribute('data-ui-gate-prop-section') : '',
          visible: visible(el),
          changed: el.hasAttribute('data-ui-gate-prop-changed'),
          hasChangedMarker: !!el.querySelector(
            '[data-ui-gate-prop-marker]'),
          hasReset: !!el.querySelector('[data-ui-gate-prop-reset]'),
          expression: el.hasAttribute('data-ui-gate-prop-expression'),
          hasFxMarker: !!el.querySelector('[data-ui-gate-prop-fx]'),
          fieldType: el.getAttribute('data-ui-gate-prop-field-type')
            || undefined,
          formatKind: el.getAttribute('data-ui-gate-prop-format-kind')
            || undefined,
          declaredSyncDuplicate: el.hasAttribute(
            'data-ui-gate-prop-sync-duplicate'),
          label: labelRect
            ? { x: labelRect.x, width: labelRect.width } : undefined,
          control: controlRect
            ? { x: controlRect.x, height: controlRect.height } : undefined,
          bottom: el.getBoundingClientRect().bottom,
        };
      });
    var visibleProps = properties.filter(function (p) { return p.visible; });
    return {
      selector: '[data-ui-gate-properties]',
      visible: visible(panelEl),
      hasObjectIdentity: !!panelEl.querySelector(
        '[data-ui-gate-prop-identity]'),
      hasSearch: !!panelEl.querySelector('[data-ui-gate-prop-search]'),
      hasFormatPreview: !!panelEl.querySelector(
        '[data-ui-gate-prop-format-preview]'),
      declaredFill: panelEl.hasAttribute('data-ui-gate-prop-fill'),
      sections: sections,
      properties: properties,
      lastRowBottom: visibleProps.length
        ? Math.max.apply(null, visibleProps.map(function (p) {
            return p.bottom;
          })) : undefined,
      panelContentBottom: panelRect.bottom,
      iconButtons: Array.prototype.map.call(
        panelEl.querySelectorAll('button'),
        function (el) {
          var text = (el.textContent || '').trim();
          return {
            selector: el.className
              ? 'button.' + String(el.className).split(' ')[0] : 'button',
            ariaLabel: el.getAttribute('aria-label') || undefined,
            tooltip: el.getAttribute('title')
              || el.getAttribute('data-tooltip') || undefined,
            hasText: text.length > 0,
          };
        }).filter(function (b) { return !b.hasText; }),
    };
  }

  window.UIGatePropertiesLint = function () {
    var findings = [];
    document.querySelectorAll('[data-ui-gate-properties]')
      .forEach(function (panelEl) {
        findings = findings.concat(evaluate(collect(panelEl)));
      });
    return findings;
  };
  window.UIGatePropertiesEvaluate = evaluate;
})();
