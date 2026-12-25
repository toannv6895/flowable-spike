import { useMemo, useState } from "react";
import {
  inferSample,
  type SampleInference,
} from "./sampleInference";
import { t, useLocale } from "../i18n";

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
  useLocale();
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
      setError(e instanceof Error ? e.message : t('reportDesigner.panels.sample.invalidJson' as never));
    }
  };

  return (
    <section aria-label={t('reportDesigner.panels.sample.title' as never)}>
      <p>{t('reportDesigner.panels.sample.intro' as never)}</p>
      <label>
        {t('reportDesigner.panels.sample.rowsPath' as never)}
        <input
          value={rowsPath}
          onChange={(e) => setRowsPath(e.target.value)}
          placeholder="$.data[*]"
        />
      </label>
      <textarea
        aria-label={t('reportDesigner.panels.sample.jsonLabel' as never)}
        value={text}
        onChange={(e) => setText(e.target.value)}
        rows={10}
        spellCheck={false}
        placeholder={t('reportDesigner.panels.sample.jsonPlaceholder' as never)}
      />
      <button type="button" disabled={!canInfer} onClick={runInfer}>
        {t('reportDesigner.panels.sample.infer' as never)}
      </button>
      {error ? <p role="alert">{error}</p> : null}
      {inference ? (
        <>
          <p>{t('reportDesigner.panels.sample.summary' as never, [inference.rowCount, inference.fields.length])}</p>
          {inference.problems.map((problem) => (
            <p key={problem} role="alert">{problem}</p>
          ))}
          <table>
            <thead>
              <tr>
                <th>{t('reportDesigner.panels.sample.colField' as never)}</th>
                <th>{t('reportDesigner.panels.sample.colType' as never)}</th>
                <th>{t('reportDesigner.panels.sample.colStatus' as never)}</th>
              </tr>
            </thead>
            <tbody>
              {inference.fields.map((field) => (
                <tr key={field.fieldId}>
                  <td>{field.label} ({field.fieldId})</td>
                  <td>{field.type}</td>
                  <td>
                    {field.conflict
                      ? t('reportDesigner.panels.sample.statusConflict' as never)
                      : field.sensitiveHint
                        ? t('reportDesigner.panels.sample.statusSensitive' as never)
                        : field.nullable
                          ? t('reportDesigner.panels.sample.statusNullable' as never)
                          : t('reportDesigner.panels.sample.statusOk' as never)}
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
