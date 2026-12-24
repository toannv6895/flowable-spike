import { describe, expect, it } from 'vitest';
import {
  designModelHash, parseDesignHash, recordTypeHash,
} from './designHash';

describe('designHash', () => {
  it('parses a model deep-link', () => {
    expect(parseDesignHash('#/design/cmmn/loanCase'))
      .toEqual({ type: 'cmmn', key: 'loanCase' });
  });

  it('round-trips keys that need encoding', () => {
    const hash = designModelHash('cmmn', 'army cmmn/1');
    expect(parseDesignHash(hash)).toEqual({ type: 'cmmn', key: 'army cmmn/1' });
  });

  it('round-trips a record type quick-open link', () => {
    expect(parseDesignHash(recordTypeHash('don hang/1')))
      .toEqual({ type: 'recordType', key: 'don hang/1' });
  });

  it('ignores other hashes', () => {
    expect(parseDesignHash('')).toBeNull();
    expect(parseDesignHash('#/tasks/open')).toBeNull();
    expect(parseDesignHash('#/design/cmmn')).toBeNull();
    expect(parseDesignHash('#/design/cmmn/%E0%A4%A')).toBeNull();
  });
});
