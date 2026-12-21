import { beforeEach, describe, expect, it } from 'vitest';
import {
  clearNoFormCacheForTest, isKnownNoFormTask, rememberNoFormTask,
} from './workFormNoFormCache';

// Regression wave1 runtime-2: task không form không được gọi lại
// endpoint form (404) ở các lần mount sau trong cùng phiên.
describe('workFormNoFormCache', () => {
  beforeEach(() => clearNoFormCacheForTest());

  it('chưa dò thì chưa biết, nhớ rồi thì biết chắc không form', () => {
    expect(isKnownNoFormTask('default', 't1')).toBe(false);
    rememberNoFormTask('default', 't1');
    expect(isKnownNoFormTask('default', 't1')).toBe(true);
  });

  it('cô lập theo tenant và task', () => {
    rememberNoFormTask('default', 't1');
    expect(isKnownNoFormTask('other', 't1')).toBe(false);
    expect(isKnownNoFormTask('default', 't2')).toBe(false);
  });
});
