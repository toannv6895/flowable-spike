import { useMemo, useState } from "react";
import {
  inferSample,
  type SampleInference,
} from "./sampleInference";

/**
 * Standalone sample-data panel (catalog slice). Not wired into the
 * designer shell yet: the shell passes `onContract` to receive the
 * inferred dataset contract and keeps sample rows design-time only.
 * Sample JSON is never a real source and cannot export real data;
 * sample preview/export goes through the server sample path with a
 * forced watermark and audit sample=true.
 */
export function SampleDataPanel(props: {
  onContract?: (inference: SampleInference, rowsPath: string) => void;
}) {
  const [text, setText] = useState("");
  const [rowsPath, setRowsPath] = useState("$.data[*]");
  const [error, setError] = useState<string | null>(null);
  const [inference, setInference] = useState<SampleInference | null>(null);

  const canInfer = useMemo(() => text.trim().length > 0, [text]);

  const runInfer = () => {
    try {
      const parsed: unknown = JSON.parse(text);
      const result = inferSample(parsed, rowsPath.trim() || "$[*]");
      setInference(result);
      setError(null);
      props.onContract?.(result, result.rowsPath);
    } catch (e) {
      setInference(null);
      setError(e instanceof Error ? e.message : "JSON mẫu không hợp lệ");
    }
  };

  return (
    <section aria-label="Dữ liệu mẫu">
      <p>
        Dán JSON mẫu để suy ra cấu trúc trường. Không dán dữ liệu thật
        hoặc nhạy cảm; dữ liệu mẫu chỉ dùng khi thiết kế và xem trước
        bản mẫu có dấu “Dữ liệu mẫu”.
      </p>
      <label>
        Đường dẫn dòng
        <input
          value={rowsPath}
          onChange={(e) => setRowsPath(e.target.value)}
          placeholder="$.data[*]"
        />
      </label>
      <textarea
        aria-label="JSON mẫu"
        value={text}
        onChange={(e) => setText(e.target.value)}
        rows={10}
        spellCheck={false}
        placeholder={'{"data":[{"tenHang":"Gạch 60x60","soLuong":10}]}'}
      />
      <button type="button" disabled={!canInfer} onClick={runInfer}>
        Suy ra cấu trúc trường
      </button>
      {error ? <p role="alert">{error}</p> : null}
      {inference ? (
        <>
          <p>
            {inference.rowCount} dòng mẫu · {inference.fields.length} trường
            · Chưa nối nguồn thật
          </p>
          {inference.problems.map((problem) => (
            <p key={problem} role="alert">{problem}</p>
          ))}
          <table>
            <thead>
              <tr>
                <th>Trường</th>
                <th>Kiểu</th>
                <th>Trạng thái</th>
              </tr>
            </thead>
            <tbody>
              {inference.fields.map((field) => (
                <tr key={field.fieldId}>
                  <td>{field.label} ({field.fieldId})</td>
                  <td>{field.type}</td>
                  <td>
                    {field.conflict
                      ? "Xung đột kiểu"
                      : field.sensitiveHint
                        ? "Có thể nhạy cảm"
                        : field.nullable
                          ? "Có thể trống"
                          : "Đủ dữ liệu"}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </>
      ) : null}
    </section>
  );
}
