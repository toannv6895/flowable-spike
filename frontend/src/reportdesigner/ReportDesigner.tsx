import { useMemo, useRef, useState } from "react";
import { Alert, Button, Input, InputNumber, Select, Space } from "antd";
import {
  addElement,
  defaultElement,
  moveElement,
  removeElement,
  updateElement,
  validateLocal,
} from "./designerModel";
import {
  mm,
  printableWidthMm,
  type ElementType,
  type ReportDefinition,
  type ReportElement,
} from "./reportTypes";

/**
 * Report designer: palette drag-drop onto bands, pointer drag to move
 * elements, property panel for the selection. Edits the canonical schema
 * only; preview/print/export are server calls supplied by the host screen
 * (PDF is the canonical preview). Dashboard/Tổng quan stays separate.
 */

const PX_PER_MM = 3.2;

const BAND_LABEL: Record<string, string> = {
  TITLE: "Tiêu đề",
  PAGE_HEADER: "Đầu trang",
  GROUP_HEADER: "Đầu nhóm",
  DETAIL: "Chi tiết",
  GROUP_FOOTER: "Cuối nhóm",
  SUMMARY: "Tổng kết",
  PAGE_FOOTER: "Chân trang",
  NO_DATA: "Không có dữ liệu",
};

const PALETTE: { type: ElementType; label: string }[] = [
  { type: "TEXT", label: "Nhãn chữ" },
  { type: "FIELD", label: "Trường dữ liệu" },
  { type: "TABLE", label: "Bảng" },
  { type: "LINE", label: "Đường kẻ" },
  { type: "PAGE_NUMBER", label: "Số trang" },
];

export type ReportDesignerProps = {
  value: ReportDefinition;
  onChange: (next: ReportDefinition) => void;
  onPreview?: (def: ReportDefinition) => void;
  onExport?: (def: ReportDefinition, format: "PDF" | "XLSX" | "DOCX") => void;
};

type Selection = { bandKey: string; elementKey: string } | null;

export default function ReportDesigner({
  value,
  onChange,
  onPreview,
  onExport,
}: ReportDesignerProps) {
  const [selection, setSelection] = useState<Selection>(null);
  const dragRef = useRef<{
    bandKey: string;
    elementKey: string;
    startX: number;
    startY: number;
    origX: number;
    origY: number;
  } | null>(null);

  const issues = useMemo(() => validateLocal(value), [value]);
  const printable = printableWidthMm(value);
  const selected: ReportElement | undefined = selection
    ? value.bands
        .find((b) => b.key === selection.bandKey)
        ?.elements.find((e) => e.key === selection.elementKey)
    : undefined;

  const addToBand = (bandKey: string, type: ElementType) => {
    const element = defaultElement(type, value, value.dataset.fields[0]?.key);
    onChange(addElement(value, bandKey, element));
    setSelection({ bandKey, elementKey: element.key });
  };

  const patchSelected = (patch: Partial<ReportElement>) => {
    if (!selection) return;
    onChange(updateElement(value, selection.bandKey, selection.elementKey, patch));
  };

  return (
    <div style={{ display: "flex", gap: 12, alignItems: "flex-start" }}>
      <div
        style={{
          width: 160,
          border: "1px solid var(--ds-border, #d9d9d9)",
          borderRadius: "var(--ds-radius, 6px)",
          padding: 8,
          background: "var(--ds-surface, #fff)",
        }}
      >
        <div style={{ fontWeight: 600, marginBottom: 8 }}>Phần tử</div>
        <Space direction="vertical" style={{ width: "100%" }}>
          {PALETTE.map((item) => (
            <Button
              key={item.type}
              block
              draggable
              onDragStart={(e) =>
                e.dataTransfer.setData("text/report-element", item.type)
              }
              onClick={() => addToBand("detail", item.type)}
            >
              {item.label}
            </Button>
          ))}
        </Space>
        <div style={{ fontWeight: 600, margin: "12px 0 8px" }}>Trường dữ liệu</div>
        {value.dataset.fields.length === 0 ? (
          <div style={{ color: "var(--ds-text-muted, #666)" }}>Chưa chọn nguồn dữ liệu</div>
        ) : (
          value.dataset.fields.map((f) => (
            <div key={f.key} style={{ padding: "2px 0" }}>
              {f.label}
              {f.sensitive ? " (nhạy cảm)" : ""}
            </div>
          ))
        )}
      </div>

      <div style={{ flexShrink: 0 }}>
        <Space style={{ marginBottom: 8 }}>
          <Button type="primary" onClick={() => onPreview?.(value)}>
            Xem trước
          </Button>
          <Button onClick={() => onExport?.(value, "PDF")}>In / PDF</Button>
          <Button onClick={() => onExport?.(value, "XLSX")}>Excel</Button>
          <Button onClick={() => onExport?.(value, "DOCX")}>Word</Button>
        </Space>
        {issues.map((issue) => (
          <Alert
            key={issue.code + issue.message}
            type="warning"
            showIcon
            message={issue.message}
            style={{ marginBottom: 8 }}
          />
        ))}
        <div
          style={{
            width: printable * PX_PER_MM,
            border: "1px solid var(--ds-border, #d9d9d9)",
            background: "var(--ds-surface, #fff)",
          }}
        >
          {value.bands.map((band) => (
            <div
              key={band.key}
              data-band={band.key}
              onDragOver={(e) => e.preventDefault()}
              onDrop={(e) => {
                const type = e.dataTransfer.getData(
                  "text/report-element",
                ) as ElementType;
                if (type) addToBand(band.key, type);
              }}
              style={{
                position: "relative",
                height: Math.max(28, band.height.value * PX_PER_MM),
                borderBottom: "1px dashed var(--ds-border, #d9d9d9)",
              }}
            >
              <span
                style={{
                  position: "absolute",
                  right: 4,
                  top: 2,
                  fontSize: 11,
                  color: "var(--ds-text-muted, #666)",
                  pointerEvents: "none",
                  zIndex: 2,
                  background: "var(--ds-surface, #fff)",
                  padding: "0 2px",
                }}
              >
                {BAND_LABEL[band.type] ?? band.type}
              </span>
              {band.elements.map((element) => {
                const isSelected =
                  selection?.bandKey === band.key &&
                  selection?.elementKey === element.key;
                return (
                  <div
                    key={element.key}
                    data-element={element.key}
                    onPointerDown={(e) => {
                      setSelection({ bandKey: band.key, elementKey: element.key });
                      dragRef.current = {
                        bandKey: band.key,
                        elementKey: element.key,
                        startX: e.clientX,
                        startY: e.clientY,
                        origX: element.x.value,
                        origY: element.y.value,
                      };
                      (e.target as HTMLElement).setPointerCapture(e.pointerId);
                    }}
                    onPointerMove={(e) => {
                      const drag = dragRef.current;
                      if (!drag || drag.elementKey !== element.key) return;
                      onChange(
                        moveElement(
                          value,
                          drag.bandKey,
                          drag.elementKey,
                          drag.origX + (e.clientX - drag.startX) / PX_PER_MM,
                          drag.origY + (e.clientY - drag.startY) / PX_PER_MM,
                        ),
                      );
                    }}
                    onPointerUp={() => (dragRef.current = null)}
                    style={{
                      position: "absolute",
                      left: element.x.value * PX_PER_MM,
                      top: element.y.value * PX_PER_MM,
                      width: element.width.value * PX_PER_MM,
                      height: Math.max(14, element.height.value * PX_PER_MM),
                      border: isSelected
                        ? "2px solid var(--ds-primary, #0e7490)"
                        : "1px solid var(--ds-border, #d9d9d9)",
                      background: "var(--ds-primary-tint, #ecfeff)",
                      fontSize: 12,
                      overflow: "hidden",
                      cursor: "move",
                      userSelect: "none",
                      padding: "1px 4px",
                      boxSizing: "border-box",
                    }}
                  >
                    {element.type === "TEXT" && (element.text ?? "Nhãn")}
                    {element.type === "FIELD" &&
                      `{${element.expression?.ref ?? "trường"}}`}
                    {element.type === "TABLE" &&
                      (element.table?.columns.map((c) => c.label).join(" | ") ??
                        "Bảng")}
                    {element.type === "PAGE_NUMBER" && "Trang {n}"}
                    {element.type === "LINE" && ""}
                  </div>
                );
              })}
            </div>
          ))}
        </div>
      </div>

      <div
        style={{
          width: 240,
          border: "1px solid var(--ds-border, #d9d9d9)",
          borderRadius: "var(--ds-radius, 6px)",
          padding: 8,
          background: "var(--ds-surface, #fff)",
        }}
      >
        <div style={{ fontWeight: 600, marginBottom: 8 }}>Thuộc tính</div>
        {!selected ? (
          <div style={{ color: "var(--ds-text-muted, #666)" }}>
            Chọn một phần tử trên trang
          </div>
        ) : (
          <Space direction="vertical" style={{ width: "100%" }}>
            {selected.type === "TEXT" && (
              <Input
                value={selected.text ?? ""}
                placeholder="Nội dung nhãn"
                onChange={(e) => patchSelected({ text: e.target.value })}
              />
            )}
            {selected.type === "FIELD" && (
              <Select
                style={{ width: "100%" }}
                value={selected.expression?.ref}
                placeholder="Trường dữ liệu"
                options={value.dataset.fields.map((f) => ({
                  value: f.key,
                  label: f.label,
                }))}
                onChange={(ref) =>
                  patchSelected({ expression: { kind: "FIELD", ref } })
                }
              />
            )}
            <Space>
              <span>X (mm)</span>
              <InputNumber
                value={selected.x.value}
                min={0}
                onChange={(v) => patchSelected({ x: mm(v ?? 0) })}
              />
              <span>Y (mm)</span>
              <InputNumber
                value={selected.y.value}
                min={0}
                onChange={(v) => patchSelected({ y: mm(v ?? 0) })}
              />
            </Space>
            <Space>
              <span>Rộng</span>
              <InputNumber
                value={selected.width.value}
                min={1}
                onChange={(v) => patchSelected({ width: mm(v ?? 1) })}
              />
              <span>Cao</span>
              <InputNumber
                value={selected.height.value}
                min={1}
                onChange={(v) => patchSelected({ height: mm(v ?? 1) })}
              />
            </Space>
            <Input
              value={selected.format ?? ""}
              placeholder="Định dạng, vd #,##0"
              onChange={(e) =>
                patchSelected({ format: e.target.value || undefined })
              }
            />
            <Button
              danger
              onClick={() => {
                if (!selection) return;
                onChange(
                  removeElement(value, selection.bandKey, selection.elementKey),
                );
                setSelection(null);
              }}
            >
              Xoá phần tử
            </Button>
          </Space>
        )}
      </div>
    </div>
  );
}
