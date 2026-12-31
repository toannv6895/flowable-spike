import { useMemo, useState } from "react";
import {
  inferSample,
  type SampleInference,
} from "./sampleInference";
import { Tooltip } from "antd";
import { InfoCircleOutlined } from "@ant-design/icons";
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
      setError(e instanceof Error ? e.message : t('reportPanels.sampleInvalidJson'));
    }
  };

  return (
    <section aria-label={t('reportPanels.sampleTitle')}>
      <p>
        {t('reportPanels.sampleIntro')}{" "}
        <Tooltip title={t('reportPanels.sampleIntroDetail')} trigger={["hover", "focus"]}>
          <button type="button"
            aria-label={t('reportPanels.sampleIntroDetail')}
            title={t('reportPanels.sampleIntroDetail')}>
            <InfoCircleOutlined aria-hidden />
          </button>
        </Tooltip>
      </p>
      <label>
        {t('reportPanels.sampleRowsPath')}
        <input
          value={rowsPath}
          onChange={(e) => setRowsPath(e.target.value)}
          placeholder="$.data[*]"
        />
      </label>
      <textarea
        aria-label={t('reportPanels.sampleJsonLabel')}
        value={text}
        onChange={(e) => setText(e.target.value)}
        rows={10}
        spellCheck={false}
        placeholder={t('reportPanels.sampleJsonPlaceholder')}
      />
      <button type="button" disabled={!canInfer} onClick={runInfer}>
        {t('reportPanels.sampleInfer')}
      </button>
      {error ? <p role="alert">{error}</p> : null}
      {inference ? (
        <>
          <p>{t('reportPanels.sampleSummary', [inference.rowCount, inference.fields.length])}</p>
          {inference.problems.map((problem) => (
            <p key={problem} role="alert">{problem}</p>
          ))}
          <table>
            <thead>
              <tr>
                <th>{t('reportPanels.sampleColField')}</th>
                <th>{t('reportPanels.sampleColType')}</th>
                <th>{t('reportPanels.sampleColStatus')}</th>
              </tr>
            </thead>
            <tbody>
              {inference.fields.map((field) => (
                <tr key={field.fieldId}>
                  <td>{field.label} ({field.fieldId})</td>
                  <td>{field.type}</td>
                  <td>
                    {field.conflict
                      ? t('reportPanels.sampleStatusConflict')
                      : field.sensitiveHint
                        ? t('reportPanels.sampleStatusSensitive')
                        : field.nullable
                          ? t('reportPanels.sampleStatusNullable')
                          : t('reportPanels.sampleStatusOk')}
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
