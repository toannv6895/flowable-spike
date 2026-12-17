import { describe, expect, it } from 'vitest';
import { remainingLabel, slaKpiCards } from './slaDashboardLogic';
import type { SlaDashboard } from '../api/types';

const dashboard: SlaDashboard = {
  tenantId: 'default',
  generatedAt: '2026-12-16T00:00:00Z',
  atRiskWithinHours: 4,
  kpis: { total: 10, active: 6, suspended: 1, completed: 3, breached: 2, atRisk: 1, breachRatePercent: 20 },
  byDefinition: [],
  byScope: [],
  atRisk: [],
  recentBreaches: [],
};

describe('sla dashboard logic', () => {
  it('maps KPIs to cards with tones', () => {
    const cards = slaKpiCards(dashboard);
    expect(cards.map((c) => [c.key, c.value])).toEqual([
      ['total', 10], ['active', 6], ['atRisk', 1], ['breached', 2], ['completed', 3],
    ]);
    expect(cards.find((c) => c.key === 'atRisk')?.tone).toBe('warn');
    expect(cards.find((c) => c.key === 'breached')?.tone).toBe('danger');
  });

  it('formats remaining time compactly, overdue negative', () => {
    expect(remainingLabel(45)).toBe('45m');
    expect(remainingLabel(90)).toBe('1h 30m');
    expect(remainingLabel(60 * 49)).toBe('2d');
    expect(remainingLabel(-30)).toBe('-30m');
  });
});
