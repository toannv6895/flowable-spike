import {
  liveArray, modelT, type ModelMessageKey,
} from "./messages/modelT";
import type { ElementType } from "./reportTypes";

/** Palette catalog: the 24 element types in 5 groups
 * (text / data region / chart / code / page & layout). Every type
 * here has a server renderer on the canonical branch; do not add a
 * type without one, or users could design what cannot print. */

export type ElementGroup =
  | "text" | "data" | "chart" | "code" | "layout";

export type CatalogEntry = {
  type: ElementType;
  group: ElementGroup;
  /** Search aliases (Vietnamese, diacritics optional at match time). */
  keywords: string;
};

const GROUP_KEYS: Record<ElementGroup, ModelMessageKey> = {
  text: "reportDesigner.groupText",
  data: "reportDesigner.groupData",
  chart: "reportDesigner.elementChart",
  code: "reportDesigner.groupCode",
  layout: "reportDesigner.groupLayout",
};

export function elementGroupLabel(group: ElementGroup): string {
  return modelT(GROUP_KEYS[group]);
}

export function elementGroups(): { key: ElementGroup; label: string }[] {
  return (Object.keys(GROUP_KEYS) as ElementGroup[])
    .map((key) => ({ key, label: elementGroupLabel(key) }));
}

/** @deprecated Prefer elementGroups(); kept as a live array (labels
 * resolve at read time) for existing direct readers. */
export const ELEMENT_GROUPS: {
  key: ElementGroup; label: string;
}[] = liveArray(elementGroups);

export const ELEMENT_CATALOG: CatalogEntry[] = [
  { type: "TEXT", group: "text", keywords: "text label nhan chu tieu de" },
  { type: "RICH_TEXT", group: "text", keywords: "rich paragraph doan van dinh dang" },
  { type: "SIGNATURE", group: "text", keywords: "signature chu ky ky ten" },
  { type: "HYPERLINK", group: "text", keywords: "link hyperlink lien ket url" },
  { type: "DATE_TIME", group: "text", keywords: "date time ngay gio hom nay" },
  { type: "FIELD", group: "data", keywords: "field truong du lieu cot gia tri" },
  { type: "TABLE", group: "data", keywords: "table bang danh sach dong cot" },
  { type: "MATRIX", group: "data", keywords: "matrix crosstab ma tran bang cheo pivot" },
  { type: "CROSSTAB", group: "data", keywords: "crosstab bang cheo pivot tong hop" },
  { type: "CHECKBOX", group: "data", keywords: "checkbox o chon tick danh dau" },
  { type: "CHART", group: "chart", keywords: "chart bieu do cot duong tron 3d gantt tien do" },
  { type: "SPARKLINE", group: "chart", keywords: "sparkline xu huong mini duong nho" },
  { type: "GAUGE", group: "chart", keywords: "gauge muc do dong ho chi so" },
  { type: "MAP", group: "chart", keywords: "map ban do vi tri toa do" },
  { type: "BARCODE", group: "code", keywords: "barcode ma vach code39 code128 ean upc itf datamatrix" },
  { type: "QR_CODE", group: "code", keywords: "qr ma qr quet" },
  { type: "IMAGE", group: "code", keywords: "image anh hinh logo" },
  { type: "LINE", group: "layout", keywords: "line duong ke ngang phan cach" },
  { type: "SHAPE", group: "layout", keywords: "shape khung hinh hop vien" },
  { type: "CONTAINER", group: "layout", keywords: "container khung chua nhom hop" },
  { type: "PAGE_NUMBER", group: "layout", keywords: "page number so trang" },
  { type: "PAGE_BREAK", group: "layout", keywords: "page break ngat trang xuong trang" },
  { type: "TOC", group: "layout", keywords: "toc muc luc noi dung" },
  { type: "SUBREPORT", group: "layout", keywords: "subreport bao cao con nhung" },
  { type: "SPI", group: "data", keywords: "spi amount words so tien bang chu doc so" },
];

const strip = (s: string) =>
  s.toLowerCase().normalize("NFD").replace(/[\u0300-\u036f]/g, "")
    .replace(/đ/g, "d");

export function filterCatalog(
  query: string,
  labelOf: (type: ElementType) => string,
): CatalogEntry[] {
  const q = strip(query.trim());
  if (!q) return ELEMENT_CATALOG;
  return ELEMENT_CATALOG.filter((e) =>
    strip(labelOf(e.type)).includes(q) || e.keywords.includes(q));
}
