import { useMemo, useState } from "react";
import { Alert, Button, Input, Space } from "antd";
import {
  definitionSourceText, errorsByLine, needsOverwriteConfirm,
  type SourceError,
} from "./sourcePanelLogic";
import type { ReportDefinition } from "./reportTypes";

/**
 * Source tab panel (parity28-d D4). Structured definition text
 * with validate-before-apply, line-precise errors, and the H-9
 * overwrite confirmation. Shell mount point is team A's; the
 * panel is self-contained and driven by callbacks so it can be
 * mounted without shell changes beyond one mount line.
 */
export type SourcePanelProps = {
  definition: ReportDefinition;
  currentHash: string | null;
  onValidate: (text: string) => Promise<{
    valid: boolean;
    errors: SourceError[];
    contentHash: string | null;
  }>;
  onApply: (text: string, confirmOverwrite: boolean) => Promise<{
    definition: ReportDefinition;
    contentHash: string;
    notes: string[];
  }>;
  onApplied: (definition: ReportDefinition) => void;
};

export default function SourcePanel(props: SourcePanelProps) {
  const [text, setText] = useState(() =>
    definitionSourceText(props.definition));
  const [errors, setErrors] = useState<SourceError[]>([]);
  const [nextHash, setNextHash] = useState<string | null>(null);
  const [confirming, setConfirming] = useState(false);
  const [busy, setBusy] = useState(false);
  const [notes, setNotes] = useState<string[]>([]);
  const byLine = useMemo(() => errorsByLine(errors), [errors]);
  const overwrite = needsOverwriteConfirm(
    props.currentHash, nextHash);

  const validate = async () => {
    setBusy(true);
    try {
      const result = await props.onValidate(text);
      setErrors(result.errors);
      setNextHash(result.contentHash);
      return result;
    } finally {
      setBusy(false);
    }
  };

  const apply = async (confirmOverwrite: boolean) => {
    setBusy(true);
    try {
      const result = await props.onApply(text, confirmOverwrite);
      setNotes(result.notes);
      setConfirming(false);
      props.onApplied(result.definition);
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="rd-source-panel">
      <Space>
        <Button loading={busy} onClick={() => void validate()}>
          Kiểm tra
        </Button>
        <Button
          type="primary"
          loading={busy}
          disabled={errors.length > 0}
          onClick={() => {
            void validate().then((result) => {
              if (!result.valid) return;
              if (needsOverwriteConfirm(
                props.currentHash, result.contentHash)) {
                setConfirming(true);
              } else {
                void apply(false);
              }
            });
          }}
        >
          Áp dụng
        </Button>
        <Button onClick={() => {
          setText(definitionSourceText(props.definition));
          setErrors([]);
          setConfirming(false);
        }}>
          Đặt lại
        </Button>
      </Space>
      {confirming && overwrite && (
        <Alert
          type="warning"
          showIcon
          message="Áp dụng sẽ ghi đè định nghĩa đang mở"
          action={(
            <Button size="small" type="primary"
              onClick={() => void apply(true)}>
              Ghi đè
            </Button>
          )}
        />
      )}
      {[...byLine.entries()].map(([line, lineErrors]) => (
        <Alert
          key={line}
          type="error"
          showIcon
          message={`Dòng ${line}: ${lineErrors
            .map((e) => e.message).join("; ")}`}
        />
      ))}
      {notes.map((note) => (
        <Alert key={note} type="info" showIcon message={note} />
      ))}
      <Input.TextArea
        aria-label="Nguồn định nghĩa báo cáo"
        value={text}
        rows={24}
        spellCheck={false}
        onChange={(event) => {
          setText(event.target.value);
          setErrors([]);
          setConfirming(false);
        }}
      />
    </div>
  );
}
