import { afterEach, describe, expect, it } from 'vitest';
import { setLocale, t } from '../../i18n';
import { friendlyErrorText } from '../errorText';
import { problemText } from './problemText';
import { CmmnSimulation, renderSimLogNote } from './simulation';
import type { CmmnGraph } from './model';

// Wave-1b CMMN dev round 1 regressions: ui-1 (sim log locale),
// ui-2 (case-file toast wording),
// adversarial-1 (raw transport/parser text filtered).
describe('cmmn wave1b dev round1', () => {
  afterEach(() => setLocale('vi'));

  it('adversarial-1: transport internals become plain language', () => {
    const text = friendlyErrorText(
      'Call to customerService failed: HTTP/1.1 header parser '
      + 'received no bytes');
    expect(text).toBe(t('common.serviceUnreachable'));
    expect(text).not.toMatch(/HTTP|parser|bytes/);
  });

  it('adversarial-1: DOCTYPE parser URI never reaches the UI', () => {
    const text = friendlyErrorText(
      'DOCTYPE is disallowed when the feature '
      + '"http://apache.org/xml/features/disallow-doctype-decl" '
      + 'set to true.');
    expect(text).toBe(t('cmmn.xmlDoctypeNotAllowed'));
    expect(text).not.toContain('apache.org');
    expect(problemText({
      id: 'MODELING_XML_NOT_WELL_FORMED', severity: 'error',
      message: "XML is not well-formed: DOCTYPE is disallowed when "
        + "the feature 'http://apache.org/xml/features/"
        + "disallow-doctype-decl' set to true.",
    })).toBe(t('cmmn.xmlDoctypeNotAllowed'));
  });

  it('runtime-1: schema problem renders plain text with position', () => {
    const text = problemText({
      id: 'CMMN_XML_SCHEMA_INVALID', severity: 'error',
      message: 'CMMN XML does not match the CMMN schema at line 3, '
        + "column 45: Attribute 'bogusAttr' is not allowed",
    });
    expect(text).toContain('3');
    expect(text).toContain('45');
    expect(text).not.toMatch(/cvc-|bogusAttr/);
  });

  it('ui-2: case-file deploy toast has no engine name or mixed locale',
    () => {
      for (const locale of ['vi', 'en'] as const) {
        setLocale(locale);
        const text = t('cmmn.cannotDeployCaseFileItem', ['Hồ sơ'])
          + t('cmmn.isNotSupportedByTheOSSEngine');
        expect(text).not.toMatch(/OSS|engine|Save/);
      }
    });

  it('ui-1: simulation log re-languages on locale switch', () => {
    const graph = {
      nodes: [{
        id: 'stage', type: 'stage', label: 'Review', x: 0, y: 0,
        w: 600, h: 400, props: {},
      }],
      edges: [],
    } as unknown as CmmnGraph;
    setLocale('vi');
    const sim = new CmmnSimulation(graph, {});
    sim.reset();
    const entry = sim.state.log[0];
    expect(renderSimLogNote(entry)).toContain('Bắt đầu mô phỏng');
    setLocale('en');
    expect(renderSimLogNote(entry)).toContain('Start simulation');
    const running = sim.state.log.find(
      (item) => item.status === 'active');
    expect(running).toBeTruthy();
    expect(renderSimLogNote(running!)).toContain('Running');
    expect(renderSimLogNote(running!)).not.toContain('Đang chạy');
  });

});
