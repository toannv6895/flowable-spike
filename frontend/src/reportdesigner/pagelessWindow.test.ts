import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { sampleValue } from "./designerModel";
import {
  appendPagelessRows, computePagelessWindow, filterSampleRows,
  formatPagelessCell, formatPagelessTotal, PAGELESS_ROW_HEIGHT,
  PAGELESS_ROW_OPTIONS, pagelessFooterValue, shouldLoadMorePageless,
} from "./pagelessWindow";
import type { DatasetField } from "./reportTypes";

/** Regression dữ liệu lớn Pageless 2026-12-25: trước fix viewer chỉ có
 * 12/24/48 dòng mẫu, render toàn bộ DOM (mô phỏng naive 100k = 600.027
 * node, ~14,5s, heap ~466MB), td nowrap làm bảng ugly rộng 2.811px
 * trong khung 806px, header sticky không dính khi cuộn giữa
 * (th top -792px), không có tfoot dù cột có footerExpression SUM. */

const FIELDS: DatasetField[] = [
  { key: "customer", label: "Khách hàng", type: "STRING" },
  { key: "code", label: "Mã chứng từ", type: "STRING" },
  { key: "amount", label: "Số tiền còn phải thu", type: "MONEY" },
];
const valueOf = (f: DatasetField, row: number) => sampleValue(f, row);
const VIEWPORT = 847;

describe("pageless window (dữ liệu lớn)", () => {
  it("trần lựa chọn khớp contract maxRows 100.000", () => {
    expect(PAGELESS_ROW_OPTIONS.map((o) => o.value))
      .toEqual([24, 1000, 10000, 100000]);
  });

  it.each([1000, 10000, 100000])(
    "%i dòng: DOM window bị chặn ở đầu/giữa/cuối, spacer khớp tổng",
    (total) => {
      const maxScroll = total * PAGELESS_ROW_HEIGHT;
      for (const top of [0, maxScroll / 2, maxScroll]) {
        const win = computePagelessWindow(total, top, VIEWPORT, 303);
        // Viewport 847px / 33px + overscan 2x16 => tối đa 59 dòng DOM.
        expect(win.end - win.start).toBeLessThanOrEqual(59);
        expect(win.topSpacer).toBe(win.start * PAGELESS_ROW_HEIGHT);
        expect(win.bottomSpacer)
          .toBe((total - win.end) * PAGELESS_ROW_HEIGHT);
        expect(win.start).toBeGreaterThanOrEqual(0);
        expect(win.end).toBeLessThanOrEqual(total);
      }
      const head = computePagelessWindow(total, 0, VIEWPORT, 303);
      expect(head.start).toBe(0);
      const tail = computePagelessWindow(total, maxScroll, VIEWPORT, 303);
      expect(tail.end).toBe(total);
      expect(tail.bottomSpacer).toBe(0);
      const mid = computePagelessWindow(
        total, maxScroll / 2, VIEWPORT, 303);
      expect(mid.start).toBeGreaterThan(total / 4);
      expect(mid.end).toBeLessThan((total * 3) / 4);
    });

  it("empty/one/many nhỏ không spacer thừa", () => {
    expect(computePagelessWindow(0, 0, VIEWPORT))
      .toEqual({ start: 0, end: 0, topSpacer: 0, bottomSpacer: 0 });
    const one = computePagelessWindow(1, 0, VIEWPORT);
    expect(one).toEqual(
      { start: 0, end: 1, topSpacer: 0, bottomSpacer: 0 });
    const many = computePagelessWindow(24, 0, VIEWPORT);
    expect(many.end - many.start).toBe(24);
    expect(many.bottomSpacer).toBe(0);
  });

  it("cuộn quá cuối vẫn kẹp về window cuối, không blank", () => {
    const win = computePagelessWindow(100000, 10 ** 9, VIEWPORT, 303);
    expect(win.end).toBe(100000);
    expect(win.end - win.start).toBeGreaterThan(0);
  });
});

describe("pageless filter + footer trên tập đã lọc", () => {
  it("100k: lọc đúng 1 dòng cuối, 0 dòng, và nhãn khớp = tất cả", () => {
    expect(filterSampleRows(100000, "Khách hàng 100000", FIELDS, valueOf))
      .toEqual([99999]);
    expect(filterSampleRows(100000, "khong-co-dong-nao", FIELDS, valueOf))
      .toEqual([]);
    expect(filterSampleRows(100000, "khách hàng", FIELDS, valueOf))
      .toHaveLength(100000);
    expect(filterSampleRows(100000, "", FIELDS, valueOf))
      .toHaveLength(100000);
  });

  it("footer SUM/COUNT/AVERAGE tính trên toàn bộ dòng đã lọc", () => {
    const sum = {
      kind: "FUNCTION" as const, function: "SUM",
      args: [{ kind: "FIELD" as const, ref: "amount" }],
    };
    // Chu kỳ tiền mẫu 5 giá trị: 1.250.000+860.000+2.400.000+475.000
    // +990.000 = 5.975.000 mỗi 5 dòng; 100.000 dòng = 20.000 chu kỳ.
    const all = filterSampleRows(100000, "", FIELDS, valueOf);
    expect(pagelessFooterValue(FIELDS, sum, all, valueOf))
      .toBe("119.500.000.000");
    expect(pagelessFooterValue(FIELDS,
      { ...sum, function: "COUNT" }, all, valueOf)).toBe("100.000");
    expect(pagelessFooterValue(FIELDS,
      { ...sum, function: "AVERAGE" }, [0, 1], valueOf))
      .toBe("1.055.000");
    expect(pagelessFooterValue(FIELDS, undefined, all, valueOf)).toBe("");
    expect(pagelessFooterValue(
      [{ ...FIELDS[2], sensitive: true }], sum, [0, 1],
      (f, row) => sampleValue(f, row))).toBe("•••");
    expect(pagelessFooterValue(FIELDS, sum, [], valueOf)).toBe("—");
  });
});

describe("pageless CSS wrap/sticky", () => {
  const css = readFileSync(
    "src/reportdesigner/reportDesigner.css", "utf8");
  const viewer = readFileSync(
    "src/reportdesigner/PagelessViewer.tsx", "utf8");

  it("ô bảng wrap theo từ (không break giữa từ) thay vì nowrap", () => {
    const cell = css.slice(css.indexOf(".rd-pl-table th, .rd-pl-table td {"),
      css.indexOf("}", css.indexOf(".rd-pl-table th, .rd-pl-table td {")));
    expect(cell).toContain("overflow-wrap: break-word");
    expect(cell).not.toContain("overflow-wrap: anywhere");
    expect(cell).not.toContain("white-space: nowrap");
    // overflow-x:auto trên wrap tạo scroll container riêng, làm
    // header sticky không dính theo vùng cuộn ngoài.
    expect(css).not.toContain(".rd-pl-table-wrap { overflow-x: auto; }");
    expect(css).toContain("table-layout: fixed");
  });

  it("header sticky, vùng cuộn focus được, rowindex cho window", () => {
    expect(css).toContain("position: sticky; top: 0; z-index: 3");
    expect(viewer).toContain("reportPanels.pagelessRegionLabel");
    expect(viewer).toContain("aria-rowcount={tTotalRows}");
    expect(viewer).toContain("aria-rowindex={rowIndex + 1}");
    expect(viewer).toContain("data-spacer");
  });
});

describe("pageless server feed format", () => {
  it("o that: so thap phan chuoi, ngay ISO, che, null", () => {
    const money = { key: "amount", label: "Số tiền",
      type: "MONEY" as const };
    expect(formatPagelessCell(money, "15000")).toBe("15.000");
    expect(formatPagelessCell(money, "1234.5")).toBe("1.234,5");
    expect(formatPagelessCell(money, "777000", true)).toBe("•••");
    expect(formatPagelessCell(money, null)).toBe("—");
    expect(formatPagelessCell(
      { key: "d", label: "Ngày", type: "DATE" }, "2026-12-05"))
      .toBe("05/12/2026");
    expect(formatPagelessCell(
      { key: "t", label: "Lúc", type: "DATETIME" },
      "2026-12-05T09:30:00")).toBe("05/12/2026 09:30");
    expect(formatPagelessCell(
      { key: "b", label: "Chọn", type: "BOOLEAN" }, true))
      .toBe("Có");
  });

  it("tong footer server: chuoi thap phan, dem, null khi bi cat", () => {
    expect(formatPagelessTotal("15000")).toBe("15.000");
    expect(formatPagelessTotal(5)).toBe("5");
    expect(formatPagelessTotal(null)).toBe("—");
  });

  it("viewer noi feed that + fallback mau co nhan", () => {
    const viewer = readFileSync(
      "src/reportdesigner/PagelessViewer.tsx", "utf8");
    expect(viewer).toContain("reportPanels.pagelessRealData");
    expect(viewer).toContain("reportPanels.pagelessSampleData");
    expect(viewer).toContain("includeTotals: true");
    expect(viewer).toContain("nextCursor");
  });
});

describe("pageless perf QA 2026-12-25", () => {
  it("so lon/thap phan dai giu nguyen, khong qua float", () => {
    const money = { key: "amount", label: "Số tiền",
      type: "MONEY" as const };
    expect(formatPagelessCell(money, "9999999999999999.99"))
      .toBe("9.999.999.999.999.999,99");
    expect(formatPagelessCell(money, "-1234567.8900"))
      .toBe("-1.234.567,89");
    expect(formatPagelessCell(money, "0.000001"))
      .toBe("0,000001");
    expect(formatPagelessTotal("119500000000"))
      .toBe("119.500.000.000");
    expect(formatPagelessTotal("500500.50")).toBe("500.500,5");
  });

  it("footer sticky duoi, loi tai them giu cursor + nut Thu lai",
      () => {
    const css = readFileSync(
      "src/reportdesigner/reportDesigner.css", "utf8");
    expect(css).toContain(
      ".rd-pl-table[data-footer-mode=\"PAGE\"] tfoot td {\n  position: sticky; bottom: 0;");
    const viewer = readFileSync(
      "src/reportdesigner/PagelessViewer.tsx", "utf8");
    expect(viewer).toContain("t('reportPanels.pagelessRetry'");
    expect(viewer).not.toContain(
      "nextCursor: null,\n        notice: \"Không tải thêm");
    expect(viewer).toContain("hasFooter && (tTotalRows > 0 || real)");
  });
});

describe("RG-PAG-001 load-more trigger (QA28-E-4 seeded)", () => {
  it("grouped 300/200 o day that: window uoc luong khong dat nguong cu nhung day that kich hoat", () => {
    // So do repro base f6fbada6: scrollHeight 5283 (chi 200 dong da
    // tai, grouped khong spacer), client 781, scrollTop max 4502,
    // tableTop 348. Dong that ~25px < PAGELESS_ROW_HEIGHT 33px.
    const win = computePagelessWindow(300, 4502, 781, 348);
    expect(win.end).toBeLessThan(200 - 20); // trigger cu: khong bao gio
    expect(shouldLoadMorePageless({
      hasNext: true, loading: false, loaded: 200,
      windowEnd: win.end, distanceToBottomPx: 0,
    })).toBe(true);
    // Chua cuon gan day + window xa: khong tai som.
    expect(shouldLoadMorePageless({
      hasNext: true, loading: false, loaded: 200,
      windowEnd: 57, distanceToBottomPx: 4502,
    })).toBe(false);
    // Flat/window prefetch van hoat dong khi window gan prefix.
    expect(shouldLoadMorePageless({
      hasNext: true, loading: false, loaded: 200,
      windowEnd: 190, distanceToBottomPx: 9000,
    })).toBe(true);
    // Het cursor / dang tai: khong tai trung.
    expect(shouldLoadMorePageless({
      hasNext: false, loading: false, loaded: 300,
      windowEnd: 300, distanceToBottomPx: 0,
    })).toBe(false);
    expect(shouldLoadMorePageless({
      hasNext: true, loading: true, loaded: 200,
      windowEnd: 200, distanceToBottomPx: 0,
    })).toBe(false);
  });

  it.each([0, 1, 200, 201, 300, 1000])(
    "total %i: cursor pages 200 append du, khong trung/mat, dung khi het",
    (total) => {
      const all = Array.from({ length: total }, (_, i) => i + 1);
      let rows: number[] = [];
      let cursor: string | null = "c0";
      let pageNo = 0;
      while (cursor !== null) {
        const pageRows = all.slice(pageNo * 200, (pageNo + 1) * 200);
        const next = (pageNo + 1) * 200 < total
          ? `c${pageNo + 1}` : null;
        rows = appendPagelessRows(rows, cursor, cursor, pageRows);
        // Duplicate in-flight page cho cung cursor: idempotent.
        const dup = appendPagelessRows(rows, next, cursor, pageRows);
        expect(dup).toEqual(rows);
        cursor = next;
        pageNo += 1;
        expect(pageNo).toBeLessThanOrEqual(6);
      }
      expect(rows).toEqual(all);
      expect(new Set(rows).size).toBe(total);
    });

  it("trang cu sau search/sort reset (cursor khong khop) bi bo, khong tron dong", () => {
    const fresh = [1, 2, 3];
    expect(appendPagelessRows(fresh, "new-cursor", "old-cursor",
      [201, 202])).toEqual(fresh);
  });

  it("viewer co nut Tai them ro + chi bao da tai/tong + disabled khi tai", () => {
    const viewer = readFileSync(
      "src/reportdesigner/PagelessViewer.tsx", "utf8");
    expect(viewer).toContain('data-load-more="true"');
    expect(viewer).toContain("t('form.loadMoredd5d'");
    expect(viewer).toContain("disabled={loadingMore}");
    expect(viewer).toContain("shouldLoadMorePageless");
    expect(viewer).toContain("distanceToBottomPx");
    // Fallback mau khi server tu choi (khong READ) giu nguyen.
    expect(viewer).toContain("pagelessNoExportPermission");
    expect(viewer).toContain("reportPanels.pagelessSampleData");
  });
});
