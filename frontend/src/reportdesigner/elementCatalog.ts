import {
  liveArray, modelT, type ModelMessageKey,
} from "./messages/modelT";
import type { ElementType } from "./reportTypes";

/** Palette catalog: root elements only (R71, BoldReports/
 * ActiveReportsJS/Jasper). Variant types MATRIX (crosstab mode),
 * CHECKBOX/SPI (field formats), HYPERLINK/DATE_TIME (text/field
 * variants) are hidden from the palette; legacy definitions still
 * render. Search keywords on the root tile surface them. */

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
  { type: "TEXT", group: "text", keywords: "text label nhan chu tieu de hyperlink link lien ket date time ngay gio" },
  { type: "RICH_TEXT", group: "text", keywords: "rich paragraph doan van dinh dang" },
  { type: "SIGNATURE", group: "text", keywords: "signature chu ky ky ten" },
  { type: "FIELD", group: "data", keywords: "field truong du lieu cot gia tri checkbox tick spi so tien bang chu date ngay" },
  { type: "TABLE", group: "data", keywords: "table bang danh sach dong cot matrix ma tran pivot" },
  { type: "CROSSTAB", group: "data", keywords: "crosstab bang cheo pivot tong hop" },
  { type: "CHART", group: "chart", keywords: "chart bieu do cot duong tron 3d gantt tien do sparkline gauge dong ho" },
  { type: "MAP", group: "chart", keywords: "map ban do vi tri toa do" },
  { type: "BARCODE", group: "code", keywords: "barcode ma vach qr code39 code128 ean upc itf datamatrix" },
  { type: "IMAGE", group: "code", keywords: "image anh hinh logo" },
  { type: "LINE", group: "layout", keywords: "line duong ke ngang phan cach" },
  { type: "SHAPE", group: "layout", keywords: "shape khung hinh hop vien" },
  { type: "CONTAINER", group: "layout", keywords: "container khung chua nhom hop" },
  { type: "PAGE_NUMBER", group: "layout", keywords: "page number so trang" },
  { type: "PAGE_BREAK", group: "layout", keywords: "page break ngat trang xuong trang" },
  { type: "TOC", group: "layout", keywords: "toc muc luc noi dung" },
  { type: "SUBREPORT", group: "layout", keywords: "subreport bao cao con nhung" },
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
