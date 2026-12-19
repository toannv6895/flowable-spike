import { t as tr } from '../i18n';
import type { SlaDashboard } from '../api/types';

/** KPI cards for the SLA dashboard: short label + value, icon chosen by key. */
export interface SlaKpiCard {
  key: 'total' | 'active' | 'atRisk' | 'breached' | 'completed';
  label: string;
  value: number;
  tone: 'neutral' | 'ok' | 'warn' | 'danger';
}

export function slaKpiCards(dashboard: SlaDashboard): SlaKpiCard[] {
  const { kpis } = dashboard;
  return [
    { key: 'total', get label() { return tr('common.total'); }, value: kpis.total, tone: 'neutral' },
    { key: 'active', get label() { return tr('common.active'); }, value: kpis.active, tone: 'ok' },
    { key: 'atRisk', get label() { return tr('common.atRisk'); }, value: kpis.atRisk, tone: kpis.atRisk > 0 ? 'warn' : 'neutral' },
    { key: 'breached', get label() { return tr('common.breached'); }, value: kpis.breached, tone: kpis.breached > 0 ? 'danger' : 'neutral' },
    { key: 'completed', get label() { return tr('common.done'); }, value: kpis.completed, tone: 'neutral' },
  ];
}

/** Compact remaining-time label; negative means overdue. */
export function remainingLabel(minutesRemaining: number): string {
  const abs = Math.abs(Math.round(minutesRemaining));
  const text = abs < 60 ? `${abs}m` : abs < 60 * 24 ? `${Math.floor(abs / 60)}h${abs % 60 ? ` ${abs % 60}m` : ''}` : `${Math.floor(abs / (60 * 24))}d`;
  return minutesRemaining < 0 ? `-${text}` : text;
}
