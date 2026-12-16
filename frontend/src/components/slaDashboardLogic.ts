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
    { key: 'total', label: 'Total', value: kpis.total, tone: 'neutral' },
    { key: 'active', label: 'Active', value: kpis.active, tone: 'ok' },
    { key: 'atRisk', label: 'At risk', value: kpis.atRisk, tone: kpis.atRisk > 0 ? 'warn' : 'neutral' },
    { key: 'breached', label: 'Breached', value: kpis.breached, tone: kpis.breached > 0 ? 'danger' : 'neutral' },
    { key: 'completed', label: 'Done', value: kpis.completed, tone: 'neutral' },
  ];
}

/** Compact remaining-time label; negative means overdue. */
export function remainingLabel(minutesRemaining: number): string {
  const abs = Math.abs(Math.round(minutesRemaining));
  const text = abs < 60 ? `${abs}m` : abs < 60 * 24 ? `${Math.floor(abs / 60)}h${abs % 60 ? ` ${abs % 60}m` : ''}` : `${Math.floor(abs / (60 * 24))}d`;
  return minutesRemaining < 0 ? `-${text}` : text;
}
