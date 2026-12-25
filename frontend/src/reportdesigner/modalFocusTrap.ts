import { useEffect } from "react";

/**
 * Focus trap cho modal báo cáo: antd/rc-dialog không giữ Tab trong
 * dialog (QA a11y 2026-12-25: Tab từ Huỷ nhảy ra toolbar sau modal),
 * nên khi modal mở, Tab/Shift+Tab chỉ xoay trong modal đang hiện
 * trên cùng. Esc vẫn do antd xử lý và trả focus về nút mở.
 */
export function trapTabWithinModal(event: KeyboardEvent): void {
  if (event.key !== "Tab") return;
  const wraps = Array.from(
    document.querySelectorAll<HTMLElement>(".ant-modal-wrap"))
    .filter((wrap) => wrap.offsetParent !== null
      || wrap.getClientRects().length > 0);
  const wrap = wraps[wraps.length - 1];
  if (!wrap) return;
  const focusables = Array.from(wrap.querySelectorAll<HTMLElement>(
    "button:not([disabled]), [href], input:not([disabled]),"
    + " select:not([disabled]), textarea:not([disabled]),"
    + " [tabindex]:not([tabindex='-1'])"))
    .filter((el) => el.offsetParent !== null
      || el.getClientRects().length > 0);
  if (focusables.length === 0) return;
  const first = focusables[0];
  const last = focusables[focusables.length - 1];
  const active = document.activeElement as HTMLElement | null;
  if (event.shiftKey && (active === first || !wrap.contains(active))) {
    event.preventDefault();
    last.focus();
  } else if (!event.shiftKey
    && (active === last || !wrap.contains(active))) {
    event.preventDefault();
    first.focus();
  }
}

/** Bật trap khi bất kỳ modal nào của surface đang mở. */
export function useModalFocusTrap(open: boolean): void {
  useEffect(() => {
    if (!open) return undefined;
    document.addEventListener("keydown", trapTabWithinModal, true);
    return () => document.removeEventListener(
      "keydown", trapTabWithinModal, true);
  }, [open]);
}
