import { describe, expect, it } from 'vitest';
import {
  hasButtonPermission, hasGroupPermission, hasOutcomePermission,
  outcomeNeedsConfirm, simulatedGroups, viewAsBlocked,
} from './actions';
import { hasElementPermission } from './p0Grid';
import { tabPermitted } from './tabs';
import type { FormOutcome } from './schema';

// Wave B P0: mot check nhom dung chung FE (tab/field/button/outcome/
// dinh nghia), admin qua, xem theo vai tro chi mo phong hien thi.
describe('group permission shared check', () => {
  it('empty groups = everyone, declared = member or admin', () => {
    expect(hasGroupPermission(undefined, [])).toBe(true);
    expect(hasGroupPermission([], ['sales'])).toBe(true);
    expect(hasGroupPermission(['ke-toan'], ['sales'])).toBe(false);
    expect(hasGroupPermission(['ke-toan'], ['ke-toan'])).toBe(true);
    expect(hasGroupPermission(['ke-toan'], ['admin'])).toBe(true);
  });

  it('tab/field/button use the same semantics incl. admin', () => {
    expect(tabPermitted(
      { key: 't', label: 'T', permissionGroups: ['ke-toan'],
        components: [] }, ['admin'])).toBe(true);
    expect(hasElementPermission(['ke-toan'], ['admin'])).toBe(true);
    expect(hasButtonPermission(
      { id: 'b', type: 'button', label: 'Go',
        permissionGroups: ['ke-toan'] }, ['admin'])).toBe(true);
    expect(hasElementPermission(['ke-toan'], ['sales'])).toBe(false);
  });

  it('outcome permission hides protected outcome from outsider', () => {
    const approve: FormOutcome = {
      value: 'approve', label: 'Duyet', permissionGroups: ['ke-toan'],
    };
    const submit: FormOutcome = { value: 'submit', label: 'Gui' };
    expect(hasOutcomePermission(approve, ['sales'])).toBe(false);
    expect(hasOutcomePermission(approve, ['ke-toan'])).toBe(true);
    expect(hasOutcomePermission(approve, ['admin'])).toBe(true);
    expect(hasOutcomePermission(submit, [])).toBe(true);
  });

  it('confirm only when author enabled it', () => {
    expect(outcomeNeedsConfirm({ value: 'a', label: 'A' })).toBe(false);
    expect(outcomeNeedsConfirm(
      { value: 'a', label: 'A', confirm: false })).toBe(false);
    expect(outcomeNeedsConfirm(
      { value: 'a', label: 'A', confirm: true })).toBe(true);
    expect(outcomeNeedsConfirm(
      { value: 'a', label: 'A',
        confirm: { title: 'Chac chua?' } })).toBe(true);
  });

  it('view-as simulation is display-only and faithful', () => {
    expect(simulatedGroups('mine', 'access-forms,ke-toan', ''))
      .toEqual(['access-forms', 'ke-toan']);
    expect(simulatedGroups('admin', 'access-forms', ''))
      .toEqual(['admin']);
    expect(simulatedGroups('outsider', 'admin', '')).toEqual([]);
    expect(simulatedGroups('custom', 'admin', 'ke-toan, sales'))
      .toEqual(['ke-toan', 'sales']);
    // Simulating an outsider while really admin: blocked consequence
    // shows, the real admin right does not leak into the simulation.
    expect(viewAsBlocked(['ke-toan'],
      simulatedGroups('outsider', 'admin', ''))).toBe(true);
    expect(viewAsBlocked(['ke-toan'], ['ke-toan'])).toBe(false);
    expect(viewAsBlocked([], [])).toBe(false);
    expect(viewAsBlocked(undefined, [])).toBe(false);
  });
});
