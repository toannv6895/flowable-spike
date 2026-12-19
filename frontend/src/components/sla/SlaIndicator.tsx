import { formatDateTime, t as tr } from '../../i18n';
import type { ReactNode } from 'react';
import { Tooltip } from 'antd';
import {
  CheckCircleOutlined, ClockCircleOutlined, FireOutlined,
  PauseCircleOutlined, WarningOutlined,
} from '@ant-design/icons';
import type { SlaWorkIndicator, SlaWorkStatus } from '../../api/types';
import {
  formatDurationSeconds, slaChipLabel, slaStatusOf, slaTooltipLines,
} from './slaIndicator';

const STATUS_ICON: Record<SlaWorkStatus, ReactNode> = {
  onTrack: <ClockCircleOutlined aria-hidden />,
  atRisk: <WarningOutlined aria-hidden />,
  breached: <FireOutlined aria-hidden />,
  suspended: <PauseCircleOutlined aria-hidden />,
  completed: <CheckCircleOutlined aria-hidden />,
};

/** Chip SLA gọn cho list card: icon + màu theo status, còn/quá bao lâu. */
export function SlaChip({ sla }: { sla?: SlaWorkIndicator | null }) {
  const status = slaStatusOf(sla);
  const label = slaChipLabel(sla);
  if (!sla || !status || !label) return null;
  const tooltip = slaTooltipLines(sla).join(' · ');
  return (
    <Tooltip title={tooltip}>
      <span className={`sla-chip ${status}`} role="img"
        aria-label={tooltip} title={tooltip}>
        {STATUS_ICON[status]} {label}
      </span>
    </Tooltip>
  );
}

const fmt = (value?: string | null): string => {
  if (!value) return '—';
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value : formatDateTime(date);
};

/** Khối SLA trong detail: chip + reaction/completion due + suspended. */
export function SlaDetail({ sla }: { sla?: SlaWorkIndicator | null }) {
  const status = slaStatusOf(sla);
  if (!sla || !status) return null;
  return (
    <div className="sla-detail" aria-label="SLA">
      <SlaChip sla={sla} />
      {sla.definitionKey && (
        <span className="muted">
          {sla.definitionKey}
          {sla.definitionVersion != null ? ` v${sla.definitionVersion}` : ''}
        </span>
      )}
      {sla.reactionDue && <span>{tr('sla.reaction')} {fmt(sla.reactionDue)}</span>}
      {sla.completionDue && <span>{tr('sla.completiond665')} {fmt(sla.completionDue)}</span>}
      {status === 'suspended' && sla.suspendedAt && (
        <span>{tr('sla.suspended')} {fmt(sla.suspendedAt)}</span>
      )}
      {sla.suspendedTotalSeconds ? (
        <span>{tr('sla.paused')} {formatDurationSeconds(sla.suspendedTotalSeconds)}</span>
      ) : null}
      {sla.timezone && <span className="muted">{sla.timezone}</span>}
    </div>
  );
}
